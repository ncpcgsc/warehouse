package com.sunlee.bus.support;

import cn.hutool.poi.excel.ExcelWriter;
import cn.hutool.poi.excel.ExcelUtil;
import com.sunlee.bus.entity.Category;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.service.ICategoryService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 商品 Excel 批量导入 / 模板下载支撑组件（v1.8.38 L1 渐进拆分）。
 *
 * <p>把 {@code GoodsController} 里约 200 行的商品导入链路 —— 名称/编码映射预加载、
 * 单行校验、实体构建、分块落库、操作日志 —— 连同模板下载整体收敛到本组件，
 * 与既有 {@link ImportBatchSupport}（通用分块落库）形成「Controller 只做入参解析与响应包裹、
 * 业务交给 support」的分层。Controller 由 813 行瘦身至 ~600 行。
 *
 * <p><b>行为零改动</b>：仅搬移，不调整任何校验文案、校验顺序、落库策略与日志口径。
 */
@Component
public class GoodsImportSupport {

    @Autowired
    private IGoodsService goodsService;
    @Autowired
    private ICategoryService categoryService;
    @Autowired
    private IProviderService providerService;
    @Autowired
    private IOperationLogService operationLogService;
    @Autowired
    private ImportBatchSupport importBatchSupport;
    @Autowired
    private GoodsMapper goodsMapper;

    /**
     * 商品导入：模板列 = 备品备件名称(必填)、产品编码(可空自动生成)、分类名称、供应商名称、
     * 单价、库存、单位、规格型号。校验：名称必填、编码唯一（已有或同批重复则报错）、
     * 分类/供应商名称必须已存在、单价/库存必须为数字。失败行不影响成功行入库。
     *
     * @param rows     二维行数据（每行 8 列，与模板表头一致）
     * @param operator 操作人姓名（用于操作日志；未知时为「未知用户」）
     * @return {@code {success, fail, errors}}；errors 为「Excel 行号 → 原因」清单
     */
    public Map<String, Object> importRows(List<List<String>> rows, String operator) {
        // 预加载名称映射与已存在编码（循环外一次查库，避免 N+1）
        Map<String, Integer> categoryMap = categoryNameMap();
        Map<String, Integer> providerMap = providerNameMap();
        Set<String> existingCodes = existingProductCodes();
        Set<String> batchSeen = new HashSet<>();

        int success = 0;
        ImportParseTemplate.Counters c = new ImportParseTemplate.Counters();
        List<Map<String, Object>> errors = new ArrayList<>();
        // 通过校验、待落库的实体（与 Excel 行号一一对应），循环结束后统一分块批量写入
        List<Goods> pending = new ArrayList<>();
        List<Integer> pendingRows = new ArrayList<>();

        for (int i = 0; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            int excelRow = i + 2;
            String goodsname = ExcelUtils.cellStr(r, 0);
            String productcode = ExcelUtils.cellStr(r, 1);
            String categoryName = ExcelUtils.cellStr(r, 2);
            String providerName = ExcelUtils.cellStr(r, 3);
            String priceStr = ExcelUtils.cellStr(r, 4);
            String numberStr = ExcelUtils.cellStr(r, 5);
            String goodspackage = ExcelUtils.cellStr(r, 6);
            String size = ExcelUtils.cellStr(r, 7);

            // 单行校验：返回错误信息（null 表示通过），失败行不影响后续行
            String err = validateImportRow(goodsname, productcode, categoryName, providerName,
                    priceStr, numberStr, categoryMap, providerMap, existingCodes, batchSeen);
            if (err != null) {
                ImportParseTemplate.addError(c, errors, ExcelUtils.errorEntry(excelRow, err));
                continue;
            }

            try {
                Goods g = buildImportGoods(goodsname, productcode, categoryName, providerName,
                        priceStr, numberStr, goodspackage, size, categoryMap, providerMap, existingCodes, batchSeen);
                // 入队即登记编码：同批后续行据此判「编码已存在」、自动编码也据此避让，
                // 判定时机与原先「save 成功后登记」保持一致（仅在写入失败这一极少数情形下更早生效）
                existingCodes.add(g.getProductcode());
                batchSeen.add(g.getProductcode());
                pending.add(g);
                pendingRows.add(excelRow);
            } catch (Exception ex) {
                ImportParseTemplate.addError(c, errors, ExcelUtils.errorEntry(excelRow, "写入失败：" + ex.getMessage()));
            }
        }

        // 分块批量落库（失败自动退化为逐行，错误定位精度与优化前完全相同）
        ImportBatchSupport.Outcome outcome = importBatchSupport.saveInChunks(
                pending, pendingRows,
                chunk -> goodsService.saveBatch(chunk),
                (entity, row) -> goodsService.save(entity));
        success += outcome.getSuccess();
        for (ImportBatchSupport.RowError rowError : outcome.getErrors()) {
            ImportParseTemplate.addError(c, errors, ExcelUtils.errorEntry(rowError.getRow(), rowError.getMessage()));
        }

        if (success > 0) {
            operationLogService.record("导入", "商品管理", "Excel 导入商品，成功 " + success + " 条，失败 " + c.getFail() + " 条", operator);
        }

        // v1.8.76：data 的 {success,fail,errors} 结构改由 ExcelUtils.buildImportResult 统一拼装
        // （与供应商导入、出入库导入同一出口），消除第三份逐字相同的手写实现。
        // data 字段顺序仍为 success → fail → errors，与改造前一致。
        Map<String, Object> built = ExcelUtils.buildImportResult(new LinkedHashMap<>(), success, c.getFail(), errors);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) built.get("data");
        return data;
    }

    /** 预加载分类名称 -> id 映射（循环外一次查询，避免 N+1） */
    private Map<String, Integer> categoryNameMap() {
        return categoryService.list().stream()
                .filter(c -> c.getCatename() != null)
                .collect(Collectors.toMap(Category::getCatename, Category::getId, (a, b) -> a));
    }

    /** 预加载供应商名称 -> id 映射（循环外一次查询，避免 N+1） */
    private Map<String, Integer> providerNameMap() {
        return providerService.list().stream()
                .filter(p -> p.getProvidername() != null)
                .collect(Collectors.toMap(Provider::getProvidername, Provider::getId, (a, b) -> a));
    }

    /**
     * 已存在商品编码集合（用于库内查重）。
     * 性能优化：仅查询 productcode 单列，避免全表字段加载带来的内存与 IO 开销（商品数据量大时收益显著）。
     */
    private Set<String> existingProductCodes() {
        // v1.8.20 BUG-05(P3)：改为「含逻辑删行」的编码全集，与 uk_productcode 对齐。
        // 原实现只查在用编码，撞上逻辑删行占用的编码时行级校验放行、落库被唯一索引拒绝，
        // 用户只看到「写入失败」而拿不到真因；现在会在行级给出「产品编码【X】已存在」。
        return new HashSet<>(goodsMapper.listAllProductCodesIncludeDeleted());
    }

    /**
     * 单行导入校验，返回错误信息（null 表示通过）。
     * 校验链：名称必填 → 分类/供应商存在 → 单价格式 → 库存格式 → 编码唯一（库内/同批）。
     */
    private String validateImportRow(String goodsname, String productcode, String categoryName, String providerName,
                                     String priceStr, String numberStr, Map<String, Integer> categoryMap,
                                     Map<String, Integer> providerMap, Set<String> existingCodes, Set<String> batchSeen) {
        if (goodsname.isEmpty()) {
            return "备品备件名称不能为空";
        }
        if (!categoryName.isEmpty() && !categoryMap.containsKey(categoryName)) {
            return "分类【" + categoryName + "】不存在，请先在分类管理中创建";
        }
        if (!providerName.isEmpty() && !providerMap.containsKey(providerName)) {
            return "供应商【" + providerName + "】不存在，请先在供应商管理中创建";
        }
        if (!priceStr.isEmpty() && !priceStr.matches("^\\d+(\\.\\d{1,4})?$")) {
            return "单价格式不正确：" + priceStr;
        }
        // v1.5.1: 10 位数字可超 Integer.MAX（如 9999999999），parseInt 会抛 NumberFormatException
        // 被行级 catch 吞成"写入失败"且文案不含真因；收紧为 9 位（库存量级足够且恒在 int 范围内）
        if (!numberStr.isEmpty() && !numberStr.matches("^\\d{1,9}$")) {
            return "库存格式不正确：" + numberStr;
        }
        // v1.8.20 BUG-03(P1)：Excel「库存」列此前被直写 bus_goods.number，
        // 既不经 adjustStock 也不落 bus_stock/库存流水，直接打破恒等式①
        // （Σbus_stock == Σbus_goods）。实证：导入 100 后 Σgoods 比 Σstock 多 100，
        // 且该差额在后续所有库存校验中都会被算作"凭空多出来的库存"。
        // 库存唯一写入口是 adjustStock，故此处拒收 >0 的库存值并给出可操作指引：
        // 建账请走【入库管理 → 期初入库】，由入库单正规入账。
        if (!numberStr.isEmpty()) {
            BigDecimal n = new BigDecimal(numberStr);
            if (n.compareTo(BigDecimal.ZERO) > 0) {
                return "不支持通过商品导入直接填写库存（" + numberStr + "）："
                        + "初始库存请通过【入库管理 → 期初入库】录入，导入时请将该列留空";
            }
        }
        if (!productcode.isEmpty() && (existingCodes.contains(productcode) || batchSeen.contains(productcode))) {
            return "产品编码【" + productcode + "】已存在";
        }
        return null;
    }

    /**
     * 构建待入库商品实体：编码用户输入优先，空则自动生成（名称-规格-单位），冲突时追加序号。
     */
    private Goods buildImportGoods(String goodsname, String productcode, String categoryName, String providerName,
                                   String priceStr, String numberStr, String goodspackage, String size,
                                   Map<String, Integer> categoryMap, Map<String, Integer> providerMap,
                                   Set<String> existingCodes, Set<String> batchSeen) {
        Goods g = new Goods();
        g.setGoodsname(goodsname);
        String code = productcode;
        if (code.isEmpty()) {
            String base = (goodsname + "-" + size + "-" + goodspackage);
            code = base;
            int seq = 1;
            while (existingCodes.contains(code) || batchSeen.contains(code)) {
                code = base + "_" + (seq++);
            }
        }
        g.setProductcode(code);
        g.setSize(size);
        g.setGoodspackage(goodspackage);
        if (!categoryName.isEmpty()) g.setCategoryid(categoryMap.get(categoryName));
        if (!providerName.isEmpty()) g.setProviderid(providerMap.get(providerName));
        g.setPrice(priceStr.isEmpty() ? null : new BigDecimal(priceStr));
        g.setNumber(numberStr.isEmpty() ? BigDecimal.ZERO : new BigDecimal(numberStr));
        g.setAvailable((Integer) Constast.AVAILABLE_TRUE);
        if (g.getGoodsimg() == null) g.setGoodsimg(Constast.DEFAULT_IMG_GOODS);
        return g;
    }

    /**
     * 商品 Excel 导入模板下载。
     */
    public void exportTemplate(HttpServletResponse response) throws IOException {
        ExcelUtils.setExcelResponseHeader(response, "商品导入模板");
        List<String> headers = Arrays.asList("备品备件名称", "产品编码", "分类名称", "供应商名称", "单价", "库存", "单位", "规格型号");
        // try-with-resources：确保 writeRow/flush 抛异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.writeRow(headers, true);
            writer.flush(response.getOutputStream());
        }
    }
}
