package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.mapper.OutboundMapper;
import com.sunlee.bus.mapper.OutboundReturnMapper;
import com.sunlee.bus.mapper.OutportMapper;
import com.sunlee.bus.mapper.ReportMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.common.SqlRowReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * 报表数据装配支撑（v1.8.38 L1 渐进拆分）。
 *
 * <p>把 {@code ReportController} 中 mapper 密集的三个数据装配端点抽到本组件：
 * {@link #monthlySummary}（年度月度汇总，BigDecimal 滚动累计）、{@link #unifiedQuery}
 * （入库/出库流水合并万能查询）、{@link #inventoryReport}（现有库存报表）。
 * Controller 仅保留 {@code @RequestMapping} 端点与入参解析，负责响应包裹与委托。
 *
 * <p><b>行为零改动</b>：仅搬移，不调整 BigDecimal 精度口径、分页上限收紧、
 * 供应商预加载去 N+1、舍入精度（金额 3 位 / 库存 2 位 / 数量 4 位）与日志口径。
 */
@Component
public class ReportQuerySupport {

    @Autowired
    private InportMapper inportMapper;
    @Autowired
    private OutboundMapper outboundMapper;
    @Autowired
    private ReportMapper reportMapper;
    @Autowired
    private OutportMapper outportMapper;
    @Autowired
    private OutboundReturnMapper outboundReturnMapper;
    @Autowired
    private IGoodsService goodsService;
    @Autowired
    private IProviderService providerService;
    /**
     * v1.8.60 / PRICE-01：默认单价唯一解析入口。
     *
     * <p>现有库存报表此前用「数量 × 商品档案价」算库存金额，而现场档案价全为 NULL，
     * 金额列恒为 0；现改为与出库/领料一致的统一口径（加权平均入库价 → 档案价）。
     */
    @Autowired
    private PriceResolver priceResolver;

    /**
     * 按年度月份汇总：采购金额、出库金额、库存金额（月末在库价值）。
     * v1.5.9: 与台账口径对齐——
     * ① 期初（paytype='期初'）单据单独成行（期初入库金额 / 出库 0 / 累计库存金额 = 期初金额）；
     * ② 月度入库金额不含期初单据；
     * ③ 累计库存金额改为「金额滚动」：期初金额 + Σ(入库 − 出库 − 退货(退供应商) + 退库(部门退回))，
     *    不再按「数量 × 当前单价」重估。
     * v1.8.36（复查 L8）：退供（queryMonthlyOutportAmount）/退库（queryMonthlyReturnAmount）
     *    增加 year 过滤，与入/出库口径对齐，消除跨年月份混入滚动累计的缺陷。
     */
    public Map<String, Object> monthlySummary(String year) {
        // v1.8.34（审查 P2-12）：四类月度金额的累加从 double 改为 BigDecimal，
        // 消除万级数据累加的 0.01 级精度漂移（账本层已是全 BigDecimal）。
        // Map 值在构建时一次性转 BigDecimal；出参仍为 double，保持前端兼容。
        // 期初金额（paytype='期初'，指定年份时取该年期初）
        BigDecimal openingAmount = inportMapper.queryOpeningAmount(year);

        // 月度金额（ym -> 金额）；入库不含期初
        Map<String, BigDecimal> purchaseMap = new HashMap<>();
        for (Map<String, Object> row : inportMapper.queryMonthlyPurchaseSummary(year)) {
            purchaseMap.put(SqlRowReader.get(row, "year") + "-" + SqlRowReader.get(row, "month"),
                    BigDecimal.valueOf(((Number) SqlRowReader.get(row, "totalAmount")).doubleValue()));
        }
        Map<String, BigDecimal> outboundMap = new HashMap<>();
        for (Map<String, Object> row : outboundMapper.queryMonthlySalesSummary(year)) {
            outboundMap.put(SqlRowReader.get(row, "year") + "-" + SqlRowReader.get(row, "month"),
                    BigDecimal.valueOf(((Number) SqlRowReader.get(row, "totalAmount")).doubleValue()));
        }
        Map<String, BigDecimal> outportAmountMap = new HashMap<>();
        for (Map<String, Object> row : outportMapper.queryMonthlyOutportAmount(year)) {
            outportAmountMap.put(String.valueOf(SqlRowReader.get(row, "ym")),
                    BigDecimal.valueOf(((Number) SqlRowReader.get(row, "totalAmount")).doubleValue()));
        }
        Map<String, BigDecimal> returnAmountMap = new HashMap<>();
        for (Map<String, Object> row : outboundReturnMapper.queryMonthlyReturnAmount(year)) {
            returnAmountMap.put(String.valueOf(SqlRowReader.get(row, "ym")),
                    BigDecimal.valueOf(((Number) SqlRowReader.get(row, "totalAmount")).doubleValue()));
        }

        // 月份并集（四类金额 map 的 key；v1.8.36 起指定年份时四类金额均按年过滤，
        // 跨年月份不再混入滚动累计，展示与累计口径一致）
        TreeSet<String> ymSet = new TreeSet<>();
        ymSet.addAll(purchaseMap.keySet());
        ymSet.addAll(outboundMap.keySet());
        ymSet.addAll(outportAmountMap.keySet());
        ymSet.addAll(returnAmountMap.keySet());

        // 逐月金额滚动：累计库存金额 = 期初 + Σ(入 − 出 − 退货 + 退库)
        List<Map<String, Object>> dataList = new ArrayList<>();
        BigDecimal totalPurchase = BigDecimal.ZERO, totalOutbound = BigDecimal.ZERO;
        BigDecimal invTotal = openingAmount; // 期初金额为滚动起点
        boolean openingRowAdded = false;
        for (String ym : ymSet) {
            BigDecimal delta = purchaseMap.getOrDefault(ym, BigDecimal.ZERO)
                    .subtract(outboundMap.getOrDefault(ym, BigDecimal.ZERO))
                    .subtract(outportAmountMap.getOrDefault(ym, BigDecimal.ZERO))
                    .add(returnAmountMap.getOrDefault(ym, BigDecimal.ZERO));
            invTotal = invTotal.add(delta);
            // 指定年份时仅展示该年月份；但累计需涵盖全部月份以保证连续
            if (year == null || year.isEmpty() || ym.startsWith(year + "-")) {
                // 期初行插在展示范围首行之前（仅一次）
                if (!openingRowAdded) {
                    Map<String, Object> openingRow = new LinkedHashMap<>();
                    openingRow.put("year", "期初");
                    openingRow.put("month", "");
                    openingRow.put("yearMonth", "期初");
                    openingRow.put("purchaseAmount", openingAmount.setScale(3, RoundingMode.HALF_UP));
                    openingRow.put("outboundAmount", BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP));
                    openingRow.put("inventoryAmount", openingAmount.setScale(2, RoundingMode.HALF_UP));
                    openingRow.put("opening", true);
                    dataList.add(openingRow);
                    openingRowAdded = true;
                }
                BigDecimal pa = purchaseMap.getOrDefault(ym, BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
                BigDecimal sa = outboundMap.getOrDefault(ym, BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
                totalPurchase = totalPurchase.add(pa);
                totalOutbound = totalOutbound.add(sa);
                Map<String, Object> item = new LinkedHashMap<>();
                String[] parts = ym.split("-");
                item.put("year", parts[0]);
                item.put("month", parts[1]);
                item.put("yearMonth", ym);
                item.put("purchaseAmount", pa.doubleValue());
                item.put("outboundAmount", sa.doubleValue());
                item.put("inventoryAmount", invTotal.setScale(2, RoundingMode.HALF_UP));
                dataList.add(item);
            }
        }
        // 该年仅有期初、无任何月度单据时也补期初行（避免期初金额凭空消失）
        if (!openingRowAdded && openingAmount.signum() != 0) {
            Map<String, Object> openingRow = new LinkedHashMap<>();
            openingRow.put("year", "期初");
            openingRow.put("month", "");
            openingRow.put("yearMonth", "期初");
            openingRow.put("purchaseAmount", openingAmount.setScale(3, RoundingMode.HALF_UP));
            openingRow.put("outboundAmount", BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP));
            openingRow.put("inventoryAmount", openingAmount.setScale(2, RoundingMode.HALF_UP));
            openingRow.put("opening", true);
            dataList.add(0, openingRow);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("data", dataList);
        // 合计入库金额 = 期初 + Σ月度（与表格「合计」行口径一致）
        BigDecimal openingScaled = openingAmount.setScale(3, RoundingMode.HALF_UP);
        BigDecimal totalPurchaseFinal = (openingRowAdded || !dataList.isEmpty())
                ? totalPurchase.add(openingScaled) : totalPurchase;
        result.put("totalPurchase", totalPurchaseFinal.setScale(3, RoundingMode.HALF_UP).doubleValue());
        result.put("totalOutbound", totalOutbound.setScale(3, RoundingMode.HALF_UP).doubleValue());
        // 库存金额：展示范围内最后一个月的期末累计（无月度行时期初即期末）
        result.put("totalInventory",
                dataList.isEmpty() ? 0.0 : ((Number) dataList.get(dataList.size() - 1).get("inventoryAmount")).doubleValue());
        return result;
    }

    /**
     * 统一万能查询：入库与出库流水合并展示。
     * 支持按 商品(goodsid)、供应商(providerid,仅入库)、部门(customerid,仅出库)、日期区间(startTime/endTime)、类型(type: in/out/all/null) 过滤。
     * 结果按单据时间倒序，并做简单内存分页。
     */
    public DataGridView unifiedQuery(Integer goodsid, Integer providerid, Integer customerid,
                                     String startTime, String endTime, String type,
                                     Integer page, Integer limit) {
        // v1.8.60 / PERF-03：分支取舍改由 Java 判定后传给 SQL（<if> 拼分支），
        // 不再让优化器去扫描被 type 排除的那张表。
        boolean includeIn = type == null || type.isEmpty() || "all".equals(type) || "in".equals(type);
        boolean includeOut = type == null || type.isEmpty() || "all".equals(type) || "out".equals(type);
        // v1.8.60 / PERF-03：两个分支都不拼时派生表会是空括号（SQL 语法错误），
        // 而旧实现靠 OR 条件让两个分支都返回 0 行。非法 type 必须在这里短路成空结果，保持行为不变。
        if (!includeIn && !includeOut) {
            return new DataGridView(0L, new ArrayList<Map<String, Object>>());
        }
        // 计算总数（按类型分拆计数，避免复杂的 UNION ALL COUNT）
        long total = 0;
        if (includeIn) {
            total += reportMapper.countInportUnified(goodsid, providerid, startTime, endTime);
        }
        if (includeOut) {
            total += reportMapper.countSalesUnified(goodsid, customerid, startTime, endTime);
        }
        // SQL 分页查询
        // 2026-08-07: SQL 直传 limit 无 MybatisPlusConfig.setMaxLimit 保护，需手动收紧上限，
        //             否则攻击者传 limit=100000 即可一次拉爆数据库
        int safeLimit = PaginationUtil.safeLimit(limit, 10);
        int safePage = PaginationUtil.safePage(page);
        // v1.8.60：offset 用 long 计算再夹到 int，避免 (page-1)*limit 在极端页号下整数溢出
        // （原先 int 乘法溢出成负数，会生成非法 LIMIT）。
        long offsetLong = (long) (safePage - 1) * safeLimit;
        int offset = (int) Math.min(offsetLong, Integer.MAX_VALUE);
        // v1.8.60 / PERF-03：每个分支各自「按索引有序取前 offset+limit 行」，
        // 外层只对最多 2×fetch 行归并排序 —— 全局 Top(offset+limit) 必然落在各分支 Top(offset+limit) 内，
        // 结果集与原先「全量物化 + 外层 filesort」完全一致。
        int fetch = (int) Math.min((long) offset + safeLimit, Integer.MAX_VALUE);
        List<Map<String, Object>> pageData = reportMapper.queryUnifiedTransactions(
                goodsid, providerid, customerid, startTime, endTime, includeIn, includeOut, offset, safeLimit, fetch);
        // v1.6.0: 入库/出库金额 3 位小数、库存金额 2 位、数量 4 位小数
        for (Map<String, Object> row : pageData) {
            Object amt = SqlRowReader.get(row, "amount");
            if (amt instanceof Number) {
                row.put("amount", Math.round(((Number) amt).doubleValue() * 1000.0) / 1000.0);
            }
            Object num = SqlRowReader.get(row, "number");
            if (num instanceof Number) {
                row.put("number", Math.round(((Number) num).doubleValue() * 10000.0) / 10000.0);
            }
        }
        return new DataGridView(total, pageData);
    }

    /**
     * 现有库存报表
     */
    public DataGridView inventoryReport(Integer page, Integer limit) {
        // 默认返回全部；若前端传入合法的 page/limit 则走分页。前端现有调用不传参，行为保持「返回全部」。
        //
        // v1.8.1：修复「只返回 500 条却报告 count=2774」的静默截断。
        // MybatisPlusConfig 里分页插件设了 maxLimit=500，因此 new Page<>(1, 5000) 会被
        // 插件静默改成 limit 500 —— 结果集只有 500 行，但 page.getTotal() 仍是正确的 2774。
        // 前端拿到 total=2774 却只渲染 500 条，用户以为看全了实际缺 2274 条（导出同样不完整）。
        // 改为按页大小 500 循环取完，既尊重插件上限，又真正拿到全量。
        int pageSize = PaginationUtil.safeLimit(limit, 500);
        int safePage = PaginationUtil.safePage(page);
        List<Goods> goodsList;
        long total;
        if (limit == null || limit <= 0) {
            // v1.8.34（审查 P1-9）：原实现为绕过分页插件 maxLimit=500 而按页循环取全量，
            // 2774 行商品要 6 轮 count+select 共 12+ 条串行 SQL。改为一条不分页的 list()
            // 查询（@TableLogic 自动带 isdelete=0，与原分页语义一致），SQL 数 12+ → 1，
            // 同时消除对 axios 15s 超时的逼近风险。
            goodsList = goodsService.list((Wrapper<Goods>) null);
            total = goodsList.size();
        } else {
            IPage<Goods> pr = goodsService.page(new Page<>(safePage, pageSize), null);
            total = pr.getTotal();
            goodsList = pr.getRecords();
        }
        // 批量预加载供应商，消除逐行 getById 的 N+1 查询
        Map<Integer, Provider> providerMap = new HashMap<>();
        Set<Integer> providerIds = goodsList.stream()
                .map(Goods::getProviderid)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!providerIds.isEmpty()) {
            for (Provider p : providerService.listByIds(providerIds)) {
                providerMap.put(p.getId(), p);
            }
        }
        // v1.8.60 / PRICE-01：整批预取统一口径单价（加权平均入库价 → 档案价），避免逐行查询。
        // 「单价」列的语义随之从「商品档案价」变为「默认单价（加权平均入库价优先）」，
        // 与出库/领料/导入的默认价一致；导出列名「单价(¥)」不变。
        Map<Integer, BigDecimal> priceMap = priceResolver.resolveMap(
                goodsList.stream().map(Goods::getId).collect(Collectors.toList()));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Goods g : goodsList) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", g.getId());
            item.put("productcode", g.getProductcode());
            item.put("goodsname", g.getGoodsname());
            item.put("size", g.getSize());
            item.put("goodspackage", g.getGoodspackage());
            item.put("number", g.getNumber() != null ? g.getNumber() : BigDecimal.ZERO);
            BigDecimal unitPrice = priceMap.get(g.getId());
            item.put("price", unitPrice);
            BigDecimal stockValue = (g.getNumber() != null ? g.getNumber() : BigDecimal.ZERO)
                    .multiply(unitPrice != null ? unitPrice : BigDecimal.ZERO)
                    .setScale(2, RoundingMode.HALF_UP);
            item.put("stockValue", stockValue);
            // 供应商名称（来自预加载 Map，避免 N+1）
            Provider p = g.getProviderid() != null ? providerMap.get(g.getProviderid()) : null;
            item.put("providername", p != null ? p.getProvidername() : "");
            item.put("dangerNum", g.getDangernum());
            result.add(item);
        }
        // v1.8.1：用循环累计得到的真实 total，而非被插件截断的单页结果
        return new DataGridView(total, result);
    }

    // ===================== 报表分析端点数据入口（v1.8.52 / A-02） =====================
    //
    // 背景：ReportController 此前**直接 @Autowired 了 InportMapper 与 OutboundMapper**，
    // 是全库 14 个 Controller 中唯一越过 Service/Support 直连数据层的一处。
    // 后果有二：① 报表 SQL 无法在 Service 层被单测覆盖（mock 面变成 Mapper）；
    // ② 同一个类里既有「该下沉的 Support」又有「不该出现的 Mapper」，职责表述自相矛盾。
    //
    // 现统一由本组件承接这 8 个查询入口，Controller 只保留入参解析与响应包裹。
    // 纯粹搬移：方法名、参数、返回值、底层 SQL 与执行顺序均未变更。
    // =============================================================================

    /** 入库分析（按日/月/年聚合） */
    public List<Map<String, Object>> queryInportAnalysis(String type, String startDate, String endDate) {
        return inportMapper.queryInportAnalysis(type, startDate, endDate);
    }

    /** 出库分析（按日/月/年聚合） */
    public List<Map<String, Object>> querySalesAnalysis(String type, String startDate, String endDate) {
        return outboundMapper.querySalesAnalysis(type, startDate, endDate);
    }

    /** 商品入库分析 Top N（D-05：Java 侧夹紧上限，Mapper 侧另有缺省 LIMIT 双保险） */
    public List<Map<String, Object>> queryInportGoodsAnalysis(String type, String startDate, String endDate, Integer limit) {
        return inportMapper.queryInportGoodsAnalysis(type, startDate, endDate,
                PaginationUtil.safeLimit(limit, PaginationUtil.MAX_LIMIT));
    }

    /** 商品出库分析 Top N（D-05：同 queryInportGoodsAnalysis） */
    public List<Map<String, Object>> querySalesGoodsAnalysis(String type, String startDate, String endDate, Integer limit) {
        return outboundMapper.querySalesGoodsAnalysis(type, startDate, endDate,
                PaginationUtil.safeLimit(limit, PaginationUtil.MAX_LIMIT));
    }

    /** 采购成本趋势（利润分析左轴） */
    public List<Map<String, Object>> queryInportCostAnalysis(String type, String startDate, String endDate) {
        return inportMapper.queryInportCostAnalysis(type, startDate, endDate);
    }

    /** 销售收入趋势（利润分析右轴） */
    public List<Map<String, Object>> querySalesRevenueAnalysis(String type, String startDate, String endDate) {
        return outboundMapper.querySalesRevenueAnalysis(type, startDate, endDate);
    }

    /** 供应商采购汇总明细 */
    public List<Map<String, Object>> queryProviderPurchaseSummary(String startDate, String endDate, String year, String month) {
        return inportMapper.queryProviderPurchaseSummary(startDate, endDate, year, month);
    }

    /** 部门销售汇总明细 */
    public List<Map<String, Object>> queryDeptSalesSummary(String startDate, String endDate, String year, String month) {
        return outboundMapper.queryDeptSalesSummary(startDate, endDate, year, month);
    }
}
