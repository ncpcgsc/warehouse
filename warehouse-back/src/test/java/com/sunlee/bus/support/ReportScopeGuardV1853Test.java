package com.sunlee.bus.support;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 · 批次 3 / D-01：报表区间闸门纯逻辑契约。
 *
 * <p>核心防线：{@code summary} 必须在<b>四参数全空</b>时才兜底。
 * 前端两个透视页始终传 year，若误用「无条件 defaultMonthRange」会与 year 取交集，
 * 查往年直接返回空 —— 本类 T-D01-03 是这条回归的断言。
 */
@DisplayName("v1.8.53 / D-01：ReportScopeGuard 区间闸门")
class ReportScopeGuardV1853Test {

    private static final Clock FIXED =
            Clock.fixed(Instant.parse("2026-03-17T02:00:00Z"), ZoneId.of("UTC"));

    @Test
    @DisplayName("T-D01-01 hasScope：空/空白一律视为未限定，任一非空即视为已限定")
    void hasScopeDetectsAnyDimension() {
        assertFalse(ReportScopeGuard.hasScope(null, "", "  ", null));
        assertTrue(ReportScopeGuard.hasScope(null, "2025", null, null));
        assertTrue(ReportScopeGuard.hasScope("2026-01-01", null, null, null));
        assertTrue(ReportScopeGuard.hasScope(null, null, null, "03"));
    }

    @Test
    @DisplayName("T-D01-02 四参数全空 → 兜底「本月 1 日 ~ 今天」（固定时钟可断言）")
    void summaryAllBlankDefaultsToMonth() {
        String[] range = ReportScopeGuard.summary(null, null, null, null, FIXED);
        assertArrayEquals(new String[]{"2026-03-01", "2026-03-17"}, range);
    }

    @Test
    @DisplayName("★ T-D01-03 仅传 year → 绝不注入日期（防止查往年变空）")
    void summaryWithYearDoesNotInjectDates() {
        String[] range = ReportScopeGuard.summary(null, null, "2025", null, FIXED);
        assertNull(range[0], "year 已限定范围，startDate 必须保持 null");
        assertNull(range[1], "year 已限定范围，endDate 必须保持 null");
    }

    @Test
    @DisplayName("★ T-D01-04 仅传 month / 仅传 startDate → 原样返回，不改写入参")
    void summaryWithOtherScopeKeepsOriginal() {
        assertArrayEquals(new String[]{"2026-01-01", null},
                ReportScopeGuard.summary("2026-01-01", null, null, null, FIXED));
        assertArrayEquals(new String[]{null, null},
                ReportScopeGuard.summary(null, null, null, "03", FIXED));
        assertArrayEquals(new String[]{"2026-02-01", "2026-02-28"},
                ReportScopeGuard.summary("2026-02-01", "2026-02-28", "2026", null, FIXED));
    }

    @Test
    @DisplayName("T-D01-05 query：两日期都空是合法的「全历史」口径，不注入默认值")
    void queryBlankKeepsFullHistory() {
        assertArrayEquals(new String[]{null, null}, ReportScopeGuard.query(null, null));
        assertArrayEquals(new String[]{"", ""}, ReportScopeGuard.query("", ""));
    }

    @Test
    @DisplayName("T-D01-06 query：非法日期给可读异常，不再静默产出 0 行")
    void queryRejectsInvalidDate() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> ReportScopeGuard.query("2026/13/01", null));
        assertTrue(e.getMessage().contains("日期格式不正确"));
    }

    @Test
    @DisplayName("T-D01-07 query：起始晚于结束被拒绝")
    void queryRejectsReverseRange() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> ReportScopeGuard.query("2026-03-10", "2026-03-01"));
        assertTrue(e.getMessage().contains("起始日期不能晚于结束日期"));
    }

    @Test
    @DisplayName("T-D01-08 echo：defaultMonth / yearMonth / customRange / all 四种口径可区分")
    void echoDistinguishesScopes() {
        Map<String, Object> def = ReportScopeGuard.echo("2026-03-01", "2026-03-17", null, null, true);
        assertEquals("defaultMonth", def.get("scope"));
        assertEquals(true, def.get("defaulted"));

        Map<String, Object> ym = ReportScopeGuard.echo(null, null, "2025", null, false);
        assertEquals("yearMonth", ym.get("scope"));
        assertEquals("2025", ym.get("year"));

        Map<String, Object> custom = ReportScopeGuard.echo("2026-01-01", "2026-02-01", false);
        assertEquals("customRange", custom.get("scope"));

        Map<String, Object> all = ReportScopeGuard.echo(null, null, false);
        assertEquals("all", all.get("scope"));
        assertEquals(false, all.get("defaulted"));
    }

    @Test
    @DisplayName("★ 活性反证：无条件的 defaultMonthRange 确实会在 year 有值时产出本月区间")
    void naiveDefaultWouldBreakYearScope() {
        // 证明 T-D01-03 不是恒真断言：若把原报告的「一律兜底」实现搬回来，
        // 这里会拿到非空日期；四参数联合判定正是为阻断这条路径。
        String[] naive = ReportBuildSupport.defaultMonthRange(null, null, FIXED);
        assertNotNull(naive[0]);
        assertEquals("2026-03-01", naive[0]);
        assertEquals("2026-03-17", naive[1]);
        assertArrayEquals(new String[]{null, null},
                ReportScopeGuard.summary(null, null, "2025", null, FIXED));
    }
}
