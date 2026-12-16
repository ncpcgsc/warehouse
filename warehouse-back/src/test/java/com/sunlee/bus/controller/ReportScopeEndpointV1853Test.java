package com.sunlee.bus.controller;

import com.sunlee.bus.support.ReportQuerySupport;
import com.sunlee.bus.support.ReportScopeGuard;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 · 批次 3 / D-01：三个报表端点的行为与静态门禁。
 *
 * <p>行为断言直接 new Controller + Mockito 注入（不启 Spring / 不连 DB），
 * 用固定 Clock 钉死兜底区间；静态门禁防止后来者把区间闸门删掉。
 */
@DisplayName("v1.8.53 / D-01：三端点区间闸门与生效区间回显")
class ReportScopeEndpointV1853Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Clock FIXED =
            Clock.fixed(Instant.parse("2026-03-17T02:00:00Z"), ZoneId.of("UTC"));

    private ReportController controller;
    private ReportQuerySupport support;

    @BeforeEach
    void setUp() throws Exception {
        controller = new ReportController();
        support = mock(ReportQuerySupport.class);
        when(support.queryProviderPurchaseSummary(any(), any(), any(), any())).thenReturn(new ArrayList<>());
        when(support.queryDeptSalesSummary(any(), any(), any(), any())).thenReturn(new ArrayList<>());
        when(support.unifiedQuery(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new DataGridView(7L, List.of("row")));
        inject("reportQuerySupport", support);
        inject("clock", FIXED);
    }

    private void inject(String name, Object value) throws Exception {
        Field f = ReportController.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(controller, value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> echo(Map<String, Object> response) {
        return (Map<String, Object>) response.get(ReportScopeGuard.ECHO_KEY);
    }

    @Test
    @DisplayName("★ T-D01-E01 传 year=2025 时绝不注入本月日期（核心回归防线）")
    void summaryWithYearPassesNullDates() {
        Map<String, Object> r = controller.providerPurchaseSummary(null, null, "2025", null);
        verify(support).queryProviderPurchaseSummary(null, null, "2025", null);
        assertEquals("yearMonth", echo(r).get("scope"));
        assertEquals(false, echo(r).get("defaulted"));
        assertTrue(r.containsKey("rows"), "透视结果原有键不得丢失");
    }

    @Test
    @DisplayName("★ T-D01-E02 部门汇总同样保留 year 口径")
    void deptSummaryWithYearPassesNullDates() {
        Map<String, Object> r = controller.deptOutboundSummary(null, null, "2024", "03");
        verify(support).queryDeptSalesSummary(null, null, "2024", "03");
        assertEquals("yearMonth", echo(r).get("scope"));
    }

    @Test
    @DisplayName("T-D01-E03 两个汇总端点四参数全空 → 兜底本月并回显 defaulted=true")
    void bothSummariesDefaultWhenTotallyBlank() {
        Map<String, Object> a = controller.providerPurchaseSummary(null, null, null, null);
        Map<String, Object> b = controller.deptOutboundSummary("", "  ", "", "");
        verify(support).queryProviderPurchaseSummary("2026-03-01", "2026-03-17", null, null);
        verify(support).queryDeptSalesSummary("2026-03-01", "2026-03-17", "", "");
        assertEquals("defaultMonth", echo(a).get("scope"));
        assertEquals(true, echo(a).get("defaulted"));
        assertEquals("2026-03-01", echo(b).get("start"));
    }

    @Test
    @DisplayName("T-D01-E04 汇总端点非法日期给可读异常，不落 SQL")
    void summaryRejectsInvalidRange() {
        assertThrows(BusinessException.class,
                () -> controller.providerPurchaseSummary("2026-03-10", "2026-03-01", null, null));
        verify(support, times(0)).queryProviderPurchaseSummary(any(), any(), any(), any());
    }

    @Test
    @DisplayName("★ T-D01-E05 unifiedQuery 不传日期仍走全历史，响应形状不变且回显 all")
    void unifiedQueryKeepsFullHistory() {
        Map<String, Object> r = controller.unifiedQuery(null, null, null, null, null, null, 1, 10);
        verify(support).unifiedQuery(null, null, null, null, null, null, 1, 10);
        assertEquals(0, r.get("code"), "DataGridView 成功码为 0（红线：不是 200）");
        assertEquals("", r.get("msg"));
        assertEquals(7L, r.get("count"));
        assertEquals(List.of("row"), r.get("data"));
        assertEquals("all", echo(r).get("scope"));
        assertNull(echo(r).get("start"));
    }

    @Test
    @DisplayName("T-D01-E06 unifiedQuery 自定义区间原样透传；非法日期被拦截")
    void unifiedQueryCustomRangeAndValidation() {
        Map<String, Object> r = controller.unifiedQuery(null, null, null, "2026-01-01", "2026-02-01", "in", 2, 20);
        verify(support).unifiedQuery(null, null, null, "2026-01-01", "2026-02-01", "in", 2, 20);
        assertEquals("customRange", echo(r).get("scope"));

        assertThrows(BusinessException.class,
                () -> controller.unifiedQuery(null, null, null, "2026/01/01", null, null, 1, 10));
    }

    @Test
    @DisplayName("T-D01-E07 静态门禁：三个端点都接入区间闸门并回显")
    void endpointsAreWired() throws IOException {
        String code = code(MAIN_JAVA.resolve("com/sunlee/bus/controller/ReportController.java"));
        // v1.8.84 / P2：两个透视汇总端点共用 buildPivotSummary 脚手架，summary 闸门收敛为 1 处
        assertEquals(1, count(code, "ReportScopeGuard.summary("),
                "透视汇总的 summary 闸门应只存在于公共脚手架");
        assertEquals(2, count(code, "buildPivotSummary(startDate, endDate, year, month,"),
                "两个透视汇总端点必须各接入一次公共脚手架");
        assertEquals(1, count(code, "ReportScopeGuard.query("),
                "万能查询必须接一次 query 闸门");
        assertEquals(2, count(code, "ReportScopeGuard.ECHO_KEY"),
                "回显收敛为公共脚手架 1 处 + 万能查询 1 处");
        assertEquals(2, count(code, "ReportScopeGuard.echo("),
                "公共脚手架与万能查询各保留一次回显调用");
        assertTrue(code.contains("public Map<String, Object> unifiedQuery("),
                "万能查询响应需为可追加回显键的 Map");
    }

    @Test
    @DisplayName("★ v1.8.57 静态门禁：4 个导出端点复用查询端点，不复制区间口径")
    void exportEndpointsReuseQueryEndpoints() throws IOException {
        String code = code(MAIN_JAVA.resolve("com/sunlee/bus/controller/ReportController.java"));
        assertEquals(1, count(code, "ReportScopeGuard.summary("),
                "区间闸门仍只存在于公共脚手架；导出端点若复制会导致口径漂移");
        assertEquals(4, count(code, "@RequestMapping(\"export"),
                "4 张二维表各一个导出端点");
        assertTrue(code.contains("ReportExportSupport.monthlyRows(monthlySummary(year))"));
        assertTrue(code.contains("providerPurchaseSummary(startDate, endDate, year, month)"));
        assertTrue(code.contains("deptOutboundSummary(startDate, endDate, year, month)"));
        assertTrue(code.contains("ReportExportSupport.inventoryRows(inventoryReport(1, 0).getData(), keyword)"));
    }

    @Test
    @DisplayName("★ 活性锚点：扫描器能读到 Controller 里真实存在的 defaultMonthRange")
    void scannerIsAlive() throws IOException {
        String code = code(MAIN_JAVA.resolve("com/sunlee/bus/controller/ReportController.java"));
        assertTrue(code.contains("ReportBuildSupport.defaultMonthRange("),
                "其它报表端点确实在用 defaultMonthRange；读不到说明路径/剥离逻辑不可信");
        assertTrue(count(code, "ReportBuildSupport.defaultMonthRange(") >= 4,
                "inportAnalysis/outboundAnalysis/inportGoodsAnalysis/outboundGoodsAnalysis/profitAnalysis 均在用");
        assertTrue(code.contains("inportAnalysis"));
    }

    private static String code(Path p) throws IOException {
        String t = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
        t = t.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    private static int count(String text, String needle) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }
}
