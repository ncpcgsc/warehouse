package com.sunlee.bus.support;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 / E-03 + A-02：报表类型白名单与分支拆分等价性。
 *
 * <p>E-03：非法 type 原先静默返回空图表，现抛可读业务异常；
 * A-02：switch 装配抽成 {@link ReportBuildSupport#fillSeriesByType}，七种类型的
 * 标签/取值序列必须与拆分前逐项一致（含 quarter 按窗口填月份的历史修复）。
 */
@DisplayName("E-03/A-02 报表 type 白名单与序列装配等价性")
class ReportTypeGuardV1853Test {

    private static final List<Map<String, Object>> EMPTY = List.of();
    private static final String START = "2026-01-01";
    private static final String END = "2026-01-31";

    private static List<?> labels(Map<String, Object> r) {
        return (List<?>) r.get("labels");
    }

    private static List<?> values(Map<String, Object> r) {
        return (List<?>) r.get("values");
    }

    // ── E-03：非法 type 必须显式拒绝 ────────────────────────────────────

    @Test
    @DisplayName("★ E-03-01 非法 type 抛 BusinessException，且信息含可用取值")
    void illegalTypeRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> ReportBuildSupport.buildResult("bogus", EMPTY, START, END));
        assertTrue(e.getMessage().contains("不支持的报表类型"), e.getMessage());
        assertTrue(e.getMessage().contains("custom"), e.getMessage());
    }

    @Test
    @DisplayName("★ E-03-02 type 为 null 也拒绝（不得静默出空图）")
    void nullTypeRejected() {
        assertThrows(BusinessException.class,
                () -> ReportBuildSupport.buildResult(null, EMPTY, START, END));
    }

    @Test
    @DisplayName("★ E-03-03 大小写敏感：Month 不是合法 type")
    void typeIsCaseSensitive() {
        assertThrows(BusinessException.class,
                () -> ReportBuildSupport.buildResult("Month", EMPTY, START, END));
    }

    @Test
    @DisplayName("★ E-03-04 第二道闸门：直接调 fillSeriesByType 传非法 type 也拒绝")
    void fillSeriesRejectsIllegalType() {
        assertThrows(BusinessException.class,
                () -> ReportBuildSupport.fillSeriesByType("bogus",
                        new ArrayList<>(), new ArrayList<>(), new LinkedHashMap<>(), START, END));
    }

    // ── A-02：七种合法类型的序列形状与拆分前一致 ────────────────────────

    @Test
    @DisplayName("A-02-01 today / yesterday 均为 24 小时刻度")
    void hourSeries() {
        assertEquals(24, labels(ReportBuildSupport.buildResult("today", EMPTY, START, END)).size());
        assertEquals(24, labels(ReportBuildSupport.buildResult("yesterday", EMPTY, START, END)).size());
        assertEquals("0时", labels(ReportBuildSupport.buildResult("today", EMPTY, START, END)).get(0));
    }

    @Test
    @DisplayName("A-02-02 week 为 7 个星期刻度")
    void weekSeries() {
        List<?> l = labels(ReportBuildSupport.buildResult("week", EMPTY, START, END));
        assertEquals(7, l.size());
        assertEquals("周日", l.get(0));
    }

    @Test
    @DisplayName("A-02-03 month 为当月天数刻度，labels 与 values 等长")
    void monthSeries() {
        Map<String, Object> r = ReportBuildSupport.buildResult("month", EMPTY, START, END);
        int expected = Calendar.getInstance().getActualMaximum(Calendar.DAY_OF_MONTH);
        assertEquals(expected, labels(r).size());
        assertEquals(labels(r).size(), values(r).size());
    }

    @Test
    @DisplayName("A-02-04 quarter 按查询窗口填月份（历史季度不得再错位）")
    void quarterUsesWindowMonths() {
        Map<String, Object> r = ReportBuildSupport.buildResult(
                "quarter", EMPTY, "2026-04-01", "2026-06-30");
        assertEquals(List.of("4月", "5月", "6月"), labels(r));
        assertEquals(3, values(r).size());
    }

    @Test
    @DisplayName("A-02-05 year 为 12 个月刻度")
    void yearSeries() {
        List<?> l = labels(ReportBuildSupport.buildResult("year", EMPTY, START, END));
        assertEquals(12, l.size());
        assertEquals("1月", l.get(0));
        assertEquals("12月", l.get(11));
    }

    @Test
    @DisplayName("A-02-06 custom 仍按日期逐日展开，且不因白名单被破坏")
    void customStillExpandsByDay() {
        Map<String, Object> r = ReportBuildSupport.buildResult("custom", EMPTY, "2026-01-01", "2026-01-02");
        assertEquals(List.of("1月1日", "1月2日"), labels(r));
        assertEquals(List.of(0.0, 0.0), values(r));
    }

    @Test
    @DisplayName("★ A-02-07 拆分等价性：与独立写死的期望序列比对（非自证）")
    void yearSeriesMatchesIndependentExpectation() {
        // 红线 66：首版写成「buildResult 结果 == fillSeriesByType 结果」，而 buildResult
        // 内部正是调用 fillSeriesByType —— 一旦装配被破坏两边会一起变，断言恒真。
        // 改为与独立写死的 12 个月标签 + 期望取值比对，破坏装配即 FAIL。
        Map<String, Object> dataRow = new LinkedHashMap<>();
        dataRow.put("label", 3);
        dataRow.put("total", 12.5);
        Map<String, Object> r = ReportBuildSupport.buildResult(
                "year", List.of(dataRow), START, END);

        List<String> expectedLabels = List.of("1月", "2月", "3月", "4月", "5月", "6月",
                "7月", "8月", "9月", "10月", "11月", "12月");
        List<Double> expectedValues = new ArrayList<>(java.util.Collections.nCopies(12, 0.0));
        expectedValues.set(2, 12.5);
        assertEquals(expectedLabels, labels(r));
        assertEquals(expectedValues, values(r));
    }

    @Test
    @DisplayName("A-02-07b 直接调用 fillSeriesByType 也能装配出完整序列")
    void fillSeriesCanBeCalledDirectly() {
        List<String> l = new ArrayList<>();
        List<Double> v = new ArrayList<>();
        ReportBuildSupport.fillSeriesByType("week", l, v, new LinkedHashMap<>(), START, END);
        assertEquals(7, l.size());
        assertEquals("周日", l.get(0));
        assertEquals(7, v.size());
    }

    @Test
    @DisplayName("A-02-08 所有合法 type 均产出等长且非空的 labels/values")
    void everyAllowedTypeProducesNonEmptySeries() {
        for (String t : List.of("today", "yesterday", "week", "month", "quarter", "year", "custom")) {
            Map<String, Object> r = ReportBuildSupport.buildResult(t, EMPTY, START, END);
            assertNotNull(labels(r), t + " labels 不得为 null");
            assertFalse(labels(r).isEmpty(), t + " labels 不得为空");
            assertEquals(labels(r).size(), values(r).size(), t + " labels/values 必须等长");
        }
    }

    // ── 边界：白名单不得吞掉原有日期校验 ────────────────────────────────

    @Test
    @DisplayName("E-03-05 非法日期仍按原契约返回 error 字段（不因白名单提前抛异常）")
    void invalidDateStillReturnsError() {
        Map<String, Object> r = ReportBuildSupport.buildResult("week", EMPTY, "2026-13-01", "2026-01-31");
        assertNotNull(r.get("error"), "日期错误应通过 error 字段回显给前端");
        assertTrue(labels(r).isEmpty());
    }

    @Test
    @DisplayName("E-03-06 custom 日期区间反转仍按原契约回显 error（validateDateRange 先于 custom 分支）")
    void customReversedRangeStillReportsError() {
        // 红线 66：逐点回读后确认 validateDateRange 已在 custom 分流之前拦下区间反转，
        // 因此这里返回 {error,...} 而非抛 BusinessException；custom 分支里的
        // start.isAfter(end) 抛错在现行调用顺序下不可达，本次不做行为变更。
        Map<String, Object> r = ReportBuildSupport.buildResult(
                "custom", EMPTY, "2026-01-05", "2026-01-01");
        assertNotNull(r.get("error"));
        assertTrue(String.valueOf(r.get("error")).contains("起始日期不能晚于结束日期"));
    }
}
