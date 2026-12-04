package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.common.PayTypeConst;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 出库 Excel 批量导入支撑类。
 *
 * <p>v1.8.42 L1：把原 OutboundController 中 270+ 行的导入解析/校验/预查逻辑抽到本类，
 * Controller 只负责接收文件、调用支撑类解析、执行业务落库与包装响应，保持单一职责。
 *
 * <p>解析流程：
 *   1) 读取 Excel 为原始行；
 *   2) 必填项/数量初筛；
 *   3) 批量预查客户（按部门名称）与商品（按产品编码）；
 *   4) 校验存在性并构建待落库 {@link Outbound} 实体、解析月份。
 *
 * <p>落库动作仍由调用方通过 {@code OutboundService#importReplaceByMonths} 完成，
 * 以便在 Controller 层统一处理事务回滚后的响应与操作日志。
 *
 * <p><b>v1.8.47（批次 3 / Q3）</b>：读行循环、错误收集/计数（{@link ImportParseTemplate.Counters}）、
 * 批量预查（{@link ImportParseTemplate#preloadByKey}）收敛到 {@link ImportParseTemplate}，
 * 本类只保留字段映射与业务校验。行为零改动。
 */
@Component
public class OutboundImportSupport {

    private final ICustomerService customerService;
    private final IGoodsService goodsService;
    /** v1.8.60 / PRICE-01：默认单价唯一解析入口（加权平均入库价 → 档案价）。 */
    private final PriceResolver priceResolver;

    @Autowired
    public OutboundImportSupport(ICustomerService customerService, IGoodsService goodsService,
                                 PriceResolver priceResolver) {
        this.customerService = customerService;
        this.goodsService = goodsService;
        this.priceResolver = priceResolver;
    }

    /**
     * 解析出库导入 Excel，返回待落库实体、月份集合与失败计数。
     *
     * @param file     上传的 Excel 文件
     * @param operator 操作人
     * @param errors   出参：行级错误信息（调用方需准备空集合）
     * @return 解析结果（含待落库列表、涉及月份、失败计数）
     * @throws IOException Excel 读取失败时抛出，由调用方捕获并返回可读提示
     */
    public OutboundParseResult parse(MultipartFile file, String operator, List<String> errors) throws IOException {
        ImportParseTemplate.Counters c = new ImportParseTemplate.Counters();
        List<SalesRow> rawRows;
        rawRows = ImportParseTemplate.readTypedRows(file, errors, c, (lineNo, cells) -> new SalesRow(
                lineNo,
                ExcelUtils.cellStr(cells, 0),
                ExcelUtils.cellStr(cells, 1),
                ExcelUtils.cellQuantity(cells, 2),
                ExcelUtils.cellBigDecimal(cells, 3),
                ExcelUtils.cellStr(cells, 4),
                ExcelUtils.cellDate(cells, 5),
                ExcelUtils.cellStr(cells, 6),
                ExcelUtils.cellStr(cells, 7)));

        SalesValidation v = firstPassValidate(rawRows, errors, c);
        if (v.validRows().isEmpty()) {
            return new OutboundParseResult(Collections.emptyList(), Collections.emptySet(), c.getFail());
        }

        Map<String, Customer> customerMap = preloadCustomers(v.customerNames());
        Map<String, Goods> goodsMap = preloadGoods(v.productCodes());

        List<Outbound> pending = new ArrayList<>();
        Set<String> months = new LinkedHashSet<>();
        // v1.8.60 / PRICE-01：整批预取默认单价（加权平均入库价 → 档案价），消除逐行查询。
        // 此前只回落商品档案价字段，现场该字段全为 NULL，导入行单价为空、金额静默记 0。
        Map<Integer, BigDecimal> priceMap = priceResolver.resolveMap(
                goodsMap.values().stream().map(Goods::getId).collect(Collectors.toList()));
        buildPending(v.validRows(), customerMap, goodsMap, priceMap, operator, errors, c, pending, months);

        return new OutboundParseResult(pending, months, c.getFail());
    }

    /**
     * 第一阶段校验：必填项与数量，返回有效行与去重的 customer/product 名称集合。
     */
    private SalesValidation firstPassValidate(List<SalesRow> rawRows, List<String> errors,
                                              ImportParseTemplate.Counters c) {
        List<SalesRow> validRows = new ArrayList<>();
        Set<String> customerNames = new LinkedHashSet<>();
        Set<String> productCodes = new LinkedHashSet<>();
        for (SalesRow r : rawRows) {
            if (r.customerName().isEmpty() || r.productcode().isEmpty()) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo() + "行：部门名称或产品编码为空，已跳过");
                continue;
            }
            if (r.number().signum() <= 0) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo() + "行：数量必须大于0，已跳过");
                continue;
            }
            customerNames.add(r.customerName());
            productCodes.add(r.productcode());
            validRows.add(r);
        }
        return new SalesValidation(validRows, customerNames, productCodes);
    }

    /** 批量预查 customer（按名称 IN 查询），返回 name -> Customer map；空集合返回空 map。 */
    private Map<String, Customer> preloadCustomers(Set<String> names) {
        return ImportParseTemplate.preloadByKey(names,
                () -> customerService.list(new QueryWrapper<Customer>().in("customername", names)),
                Customer::getCustomername);
    }

    /** 批量预查 goods（按 productcode IN 查询），返回 code -> Goods map；空集合返回空 map。 */
    private Map<String, Goods> preloadGoods(Set<String> codes) {
        return ImportParseTemplate.preloadByKey(codes,
                () -> goodsService.list(new QueryWrapper<Goods>().in("productcode", codes)),
                Goods::getProductcode);
    }

    /**
     * 第二阶段：校验 customer/goods 存在并构建待落库实体。
     *
     * <p>注意：库存调整由 {@code OutboundServiceImpl.save} 内的 adjustStock 完成，此处不重复操作。
     */
    private void buildPending(List<SalesRow> validRows, Map<String, Customer> customerMap, Map<String, Goods> goodsMap,
                              Map<Integer, BigDecimal> priceMap,
                              String operator, List<String> errors, ImportParseTemplate.Counters c,
                              List<Outbound> pending, Set<String> months) {
        for (SalesRow r : validRows) {
            Customer customer = customerMap.get(r.customerName());
            if (customer == null) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo() + "行：部门[" + r.customerName() + "]不存在，已跳过");
                continue;
            }
            Goods goods = goodsMap.get(r.productcode());
            if (goods == null) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo() + "行：产品编码[" + r.productcode() + "]对应的备品备件不存在，已跳过");
                continue;
            }
            // v1.8.53 / E-01：与 InportImportSupport 同口径，禁止用「当前时间」推导月份。
            Date bizTime = r.salestime();
            String month = BizMonthUtils.resolve(r.month(), bizTime);
            if (month == null) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo() + "行：月份[" + r.month() + "]不合法（应为 yyyyMM，如 202604，或填写合法日期列），已跳过");
                continue;
            }
            if (bizTime == null) {
                bizTime = new Date();
            }
            BigDecimal saleprice = r.saleprice();
            // v1.8.60 / PRICE-01：Excel 未填价（或填了 0）时取统一口径默认单价。
            // 仍无任何价格来源时保持 null（<b>不跳过该行</b>）—— 行的取舍属于导入语义，
            // 本次只统一价格来源；若要改为 fail-closed 需业务确认（会改变库存数量账本）。
            if (saleprice == null || saleprice.signum() <= 0) {
                BigDecimal resolved = priceMap.get(goods.getId());
                if (resolved != null) {
                    saleprice = resolved;
                }
            }
            Outbound item = new Outbound();
            item.setCustomerid(customer.getId());
            item.setGoodsid(goods.getId());
            item.setNumber(r.number());
            item.setSaleprice(saleprice);
            item.setPaytype(r.paytype().isEmpty() ? PayTypeConst.DEFAULT : r.paytype());
            item.setSalestime(bizTime);
            item.setOperateperson(operator);
            item.setRemark(r.remark());
            item.setMonth(month);
            pending.add(item);
            months.add(month);
        }
    }

    /**
     * 出库 Excel 单行原始数据（解析阶段用）。
     *
     * <p>v1.8.33：末位 {@code month} 为第 8 列「月份」（{@code yyyyMM}，如 {@code 202604}）；
     * 留空则按出库时间自动推导。
     */
    private static record SalesRow(int lineNo, String customerName, String productcode, BigDecimal number,
                                     BigDecimal saleprice, String paytype, Date salestime, String remark, String month) {}

    /** 第一阶段校验产物：有效行 + 去重的 customer/product 名称集合（供批量预查）。 */
    private static record SalesValidation(List<SalesRow> validRows, Set<String> customerNames, Set<String> productCodes) {}

    /**
     * 出库导入解析结果。
     */
    public static class OutboundParseResult {
        private final List<Outbound> pending;
        private final Set<String> months;
        private final int failCount;

        public OutboundParseResult(List<Outbound> pending, Set<String> months, int failCount) {
            this.pending = pending != null ? pending : Collections.emptyList();
            this.months = months != null ? months : Collections.emptySet();
            this.failCount = failCount;
        }

        /** 待落库的出库实体列表。 */
        public List<Outbound> getPending() { return pending; }

        /** 本次涉及的月份集合。 */
        public Set<String> getMonths() { return months; }

        /** 解析/校验阶段失败的行数。 */
        public int getFailCount() { return failCount; }
    }
}
