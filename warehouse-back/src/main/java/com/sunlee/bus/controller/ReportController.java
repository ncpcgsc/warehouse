package com.sunlee.bus.controller;

import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import com.sunlee.bus.support.ReportBuildSupport;
import com.sunlee.bus.support.ReportExportSupport;
import com.sunlee.bus.support.ReportQuerySupport;
import com.sunlee.bus.support.ReportScopeGuard;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.exception.BusinessException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报表管理
 *
 * <p>v1.8.38（L1 渐进拆分）：纯报表塑形逻辑（标签填充/透视/日期校验/总数剥离）收敛到
 * {@link ReportBuildSupport}，mapper 密集的数据装配（月度汇总/万能查询/库存报表）收敛到
 * {@link ReportQuerySupport}。本 Controller 由 703 行瘦身至 ~200 行，仅保留端点、
 * 入参解析与响应包裹。行为零改动。
 */
@RestController
@RequestMapping("/report")
public class ReportController {

    // v1.8.37（复查 L6）：商品分析报表 Top N 截断上限。业务定位是「看金额头部商品」，
    // 全量返回 2772 商品聚合行属无谓开销；Top 500 已覆盖绝大多数有意义的商品。
    private static final int GOODS_ANALYSIS_LIMIT = 500;

    @Autowired
    private ReportQuerySupport reportQuerySupport;

    /**
     * v1.8.53 候选 / D-01：区间闸门用显式时间源（v1.8.52 / T-02 口径）。
     * 与 InventorySnapshotController 同写法：字段初值保证被直接 new 出来做纯单测时不 NPE，
     * 有 Spring 容器时覆盖为 ClockConfig#systemClock。
     */
    @Autowired
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @RequestMapping("inportAnalysis")
    public Map<String, Object> inportAnalysis(String type, String startDate, String endDate) {
        if (type == null || type.isBlank()) type = "month";
        // v1.8.20 BUG-08(P3)：两个日期都为空时 SQL 侧 STR_TO_DATE(NULL) 命中 0 行，
        // 接口静默返回空图表，调用方无法区分「本月没业务」与「压根没传日期」。
        // 统一兜底为「本月 1 日 ~ 今天」，与报表页默认区间一致。
        String[] range = ReportBuildSupport.defaultMonthRange(startDate, endDate);
        startDate = range[0];
        endDate = range[1];
        List<Map<String, Object>> data = reportQuerySupport.queryInportAnalysis(type, startDate, endDate);
        return ReportBuildSupport.buildResult(type, data, startDate, endDate);
    }

    @RequestMapping("outboundAnalysis")
    public Map<String, Object> outboundAnalysis(String type, String startDate, String endDate) {
        if (type == null || type.isBlank()) type = "month";
        String[] range = ReportBuildSupport.defaultMonthRange(startDate, endDate);
        startDate = range[0];
        endDate = range[1];
        List<Map<String, Object>> data = reportQuerySupport.querySalesAnalysis(type, startDate, endDate);
        return ReportBuildSupport.buildResult(type, data, startDate, endDate);
    }

    @RequestMapping("inportGoodsAnalysis")
    public DataGridView inportGoodsAnalysis(String type, String startDate, String endDate) {
        // v1.8.34（审查 P1-4）：此前无任何日期兜底，缺省时对全历史 bus_inport 做商品维度聚合，
        // 且随数据量增长响应越来越慢。与其他报表端点对齐：都为空时兜底「本月 1 日 ~ 今天」；
        // 只传其一且格式非法时给出可读异常（GlobalExceptionHandler 统一转错误响应）。
        String[] range = ReportBuildSupport.defaultMonthRange(startDate, endDate);
        String dateError = ReportBuildSupport.validateDateRange(range[0], range[1]);
        if (dateError != null) {
            throw new BusinessException(dateError);
        }
        List<Map<String, Object>> data = reportQuerySupport.queryInportGoodsAnalysis(type, range[0], range[1], GOODS_ANALYSIS_LIMIT);
        // v1.8.37（复查 L6）：SQL 用 COUNT(*) OVER() 携带总商品数，此处剥离并返回真实 count，
        // 前端据此显示「共 N 个商品（仅展示金额前 500 名）」。
        long total = ReportBuildSupport.extractTotalCount(data);
        return new DataGridView(total, data);
    }

    @RequestMapping("outboundGoodsAnalysis")
    public DataGridView outboundGoodsAnalysis(String type, String startDate, String endDate) {
        // v1.8.34（审查 P1-4）：同 inportGoodsAnalysis，补日期兜底与校验
        String[] range = ReportBuildSupport.defaultMonthRange(startDate, endDate);
        String dateError = ReportBuildSupport.validateDateRange(range[0], range[1]);
        if (dateError != null) {
            throw new BusinessException(dateError);
        }
        List<Map<String, Object>> data = reportQuerySupport.querySalesGoodsAnalysis(type, range[0], range[1], GOODS_ANALYSIS_LIMIT);
        long total = ReportBuildSupport.extractTotalCount(data);
        return new DataGridView(total, data);
    }

    @RequestMapping("profitAnalysis")
    public Map<String, Object> profitAnalysis(String type, String startDate, String endDate) {
        if (type == null || type.isBlank()) type = "month";
        // v1.8.20 BUG-08(P3)：同 inportAnalysis，两个日期都为空时兜底为本月区间，
        // 不再静默返回全 0 的利润曲线。
        String[] range = ReportBuildSupport.defaultMonthRange(startDate, endDate);
        startDate = range[0];
        endDate = range[1];
        Map<String, Object> inportResult = ReportBuildSupport.buildResult(type, reportQuerySupport.queryInportCostAnalysis(type, startDate, endDate), startDate, endDate);
        Map<String, Object> outboundResult = ReportBuildSupport.buildResult(type, reportQuerySupport.querySalesRevenueAnalysis(type, startDate, endDate), startDate, endDate);

        // v1.8.34（审查 P1-3）：buildResult 在日期参数非法时返回 {error, labels, values}，
        // 本端点此前只取 labels/values 拼装，error 被静默丢弃 —— 前端拿到空图表却不知道
        // 是日期写错了。这里把 error 原样透传，与 inportAnalysis/outboundAnalysis 行为一致。
        Object dateError = inportResult.get("error");
        if (dateError == null) {
            dateError = outboundResult.get("error");
        }
        if (dateError != null) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", dateError);
            err.put("labels", new ArrayList<>());
            err.put("inportValues", new ArrayList<>());
            err.put("outboundValues", new ArrayList<>());
            err.put("profitValues", new ArrayList<>());
            return err;
        }

        List<String> labels = (List<String>) inportResult.get("labels");
        // ARC-02（v1.8.51）：不再把 values 强转为 List<Double> —— buildResult 返回的
        // List<?> 若元素是 BigDecimal（SQL SUM 常见）或 null，强转/拆箱会 CCE / NPE，
        // 整个利润曲线接口 500。统一走 ReportBuildSupport.decimalOf 空值安全读取，
        // 并用 BigDecimal 做减法消除浮点误差；对外仍保持 List<Double> 数值形态不变。
        List<?> inportValues = (List<?>) inportResult.get("values");
        List<?> outboundValues = (List<?>) outboundResult.get("values");
        List<Double> profitValues = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            java.math.BigDecimal s = i < outboundValues.size()
                    ? ReportBuildSupport.decimalOf(outboundValues.get(i)) : java.math.BigDecimal.ZERO;
            java.math.BigDecimal c = i < inportValues.size()
                    ? ReportBuildSupport.decimalOf(inportValues.get(i)) : java.math.BigDecimal.ZERO;
            profitValues.add(s.subtract(c).doubleValue());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("labels", labels);
        result.put("inportValues", inportValues);
        result.put("outboundValues", outboundValues);
        result.put("profitValues", profitValues);
        return result;
    }

    /**
     * 供应商采购汇总报表（按年度/月度维度）
     *
     * <p>v1.8.53 候选 / D-01：仅当 startDate/endDate/year/month <b>四者全空</b> 时兜底本月区间。
     * 前端 purchase-summary 页始终传 year，故不会命中兜底 —— 若无条件注入本月，
     * 会与 year 取交集导致「查往年返回空」。响应回显 {@code effectiveRange} 便于排查口径。
     */
    @RequestMapping("providerPurchaseSummary")
    public Map<String, Object> providerPurchaseSummary(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String month) {
        return buildPivotSummary(startDate, endDate, year, month, "providerName",
                range -> reportQuerySupport.queryProviderPurchaseSummary(range[0], range[1], year, month));
    }

    /**
     * 部门出库汇总报表（按年度/月度维度）
     *
     * <p>v1.8.53 候选 / D-01：同 providerPurchaseSummary，四参数全空才兜底。
     */
    @RequestMapping("deptOutboundSummary")
    public Map<String, Object> deptOutboundSummary(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String month) {
        return buildPivotSummary(startDate, endDate, year, month, "deptName",
                range -> reportQuerySupport.queryDeptSalesSummary(range[0], range[1], year, month));
    }

    /**
     * v1.8.84 / P2：透视类汇总端点的公共脚手架（原 providerPurchaseSummary / deptOutboundSummary
     * 各写一遍，12 行逐字相同）：解析生效区间 → 校验日期 → 取明细 → 透视 → 回显 effectiveRange。
     * 四参数全空时兜底本月的口径不变。
     *
     * @param nameKey 明细行中作为行标签的键（providerName / deptName）
     * @param query   以生效区间取明细的查询函数
     */
    private Map<String, Object> buildPivotSummary(String startDate, String endDate, String year, String month,
                                                  String nameKey,
                                                  java.util.function.Function<String[], List<Map<String, Object>>> query) {
        boolean defaulted = !ReportScopeGuard.hasScope(startDate, endDate, year, month);
        String[] range = ReportScopeGuard.summary(startDate, endDate, year, month, clock);
        String dateError = ReportBuildSupport.validateDateRange(range[0], range[1]);
        if (dateError != null) {
            throw new BusinessException(dateError);
        }
        List<Map<String, Object>> detail = query.apply(range);
        Map<String, Object> result = ReportBuildSupport.buildPivotResult(detail, nameKey, year, month);
        result.put(ReportScopeGuard.ECHO_KEY,
                ReportScopeGuard.echo(range[0], range[1], year, month, defaulted));
        return result;
    }

    /**
     * 按年度月份汇总：采购金额、出库金额、库存金额（月末在库价值）。
     */
    @RequestMapping("monthlySummary")
    public Map<String, Object> monthlySummary(@RequestParam(required = false) String year) {
        return reportQuerySupport.monthlySummary(year);
    }

    /**
     * 统一万能查询：入库与出库流水合并展示。
     *
     * <p>v1.8.53 候选 / D-01：<b>保留「不传日期=全历史」</b>（unified-query 页默认加载、
     * 重置及图表汇总请求均依赖此口径），只补日期格式/先后校验与 {@code effectiveRange}
     * 回显。响应由 {@link DataGridView} 展开为同形状的 Map（code/msg/count/data 一字节不改）
     * 并追加回显键，前端读 {@code res.data / res.count} 不受影响。
     */
    @RequestMapping("unifiedQuery")
    public Map<String, Object> unifiedQuery(@RequestParam(required = false) Integer goodsid,
                                            @RequestParam(required = false) Integer providerid,
                                            @RequestParam(required = false) Integer customerid,
                                            @RequestParam(required = false) String startTime,
                                            @RequestParam(required = false) String endTime,
                                            @RequestParam(required = false) String type,
                                            @RequestParam(defaultValue = "1") Integer page,
                                            @RequestParam(defaultValue = "10") Integer limit) {
        String[] range = ReportScopeGuard.query(startTime, endTime);
        DataGridView grid = reportQuerySupport.unifiedQuery(
                goodsid, providerid, customerid, range[0], range[1], type, page, limit);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", grid.getCode());
        result.put("msg", grid.getMsg());
        result.put("count", grid.getCount());
        result.put("data", grid.getData());
        result.put(ReportScopeGuard.ECHO_KEY, ReportScopeGuard.echo(range[0], range[1], false));
        return result;
    }

    /**
     * 现有库存报表
     */
    @RequestMapping("inventoryReport")
    public DataGridView inventoryReport(@RequestParam(defaultValue = "1") Integer page,
                                        @RequestParam(defaultValue = "0") Integer limit) {
        return reportQuerySupport.inventoryReport(page, limit);
    }

    // ==================== v1.8.57：4 张二维报表的 Excel 导出 ====================
    //
    // 设计：复用查询端点已塑形好的结果，由 ReportExportSupport 转成有序列，不重写业务口径、
    // 不新增 SQL、不新增权限码（库中仅有 report:view，导出与查看同权，已在
    // SaTokenConfigure.SPECIAL_ACTIONS 中显式声明 export→view）。全部为只读端点。

    /**
     * 月度金额汇总导出：直接调用查询端点取已塑形结果（year 可空 = 全部年份），
     * 避免复制任何取数/舍进口径，保证「页面看到什么就导出什么」。
     */
    @RequestMapping("exportMonthlySummary")
    public void exportMonthlySummary(@RequestParam(required = false) String year,
                                     HttpServletResponse response) throws IOException {
        writeReportExcel(response, "月度金额汇总",
                ReportExportSupport.monthlyRows(monthlySummary(year)));
    }

    /** 供应商采购汇总导出：复用查询端点的区间闸门与透视结果。 */
    @RequestMapping("exportProviderPurchaseSummary")
    public void exportProviderPurchaseSummary(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String month,
            HttpServletResponse response) throws IOException {
        writeReportExcel(response, "供应商采购汇总",
                ReportExportSupport.pivotRows(
                        providerPurchaseSummary(startDate, endDate, year, month), "供应商"));
    }

    /** 部门出库汇总导出：复用查询端点的区间闸门与透视结果。 */
    @RequestMapping("exportDeptOutboundSummary")
    public void exportDeptOutboundSummary(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            @RequestParam(required = false) String year,
            @RequestParam(required = false) String month,
            HttpServletResponse response) throws IOException {
        writeReportExcel(response, "部门出库汇总",
                ReportExportSupport.pivotRows(
                        deptOutboundSummary(startDate, endDate, year, month), "部门"));
    }

    /**
     * 现有库存报表导出：复用 inventoryReport(1, 0) 的全量结果（不受分页截断影响）。
     * keyword 对应页面搜索框，后端按同一口径过滤，保证导出内容与页面所见一致。
     */
    @RequestMapping("exportInventoryReport")
    public void exportInventoryReport(@RequestParam(required = false) String keyword,
                                      HttpServletResponse response) throws IOException {
        writeReportExcel(response, "现有库存报表",
                ReportExportSupport.inventoryRows(inventoryReport(1, 0).getData(), keyword));
    }

    /** 统一写出：与 InportController.exportInport 同一套响应头与 xlsx writer。 */
    private void writeReportExcel(HttpServletResponse response, String fileName,
                                  List<Map<String, Object>> rows) throws IOException {
        ExcelUtils.setExcelResponseHeader(response, fileName);
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.write(rows, true);
            writer.flush(response.getOutputStream());
        }
    }
}
