package com.sunlee.bus.mapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 / T-03：Dashboard 排序断言的「假绿」活性回归。
 *
 * <p>{@code DashboardMapperDat01Test.unionQueryShape} 原先只在
 * {@code opTime instanceof java.sql.Timestamp} 时比较倒序，且没有「至少识别一行」的检查。
 * 只要 JDBC 类型漂移成 LocalDateTime / Date / String，断言一次都不执行却依然 PASS。
 *
 * <p>本类用<b>纯内存夹具、零 DB</b>证明两件事：
 * <ol>
 *   <li>倒序守卫真的会拦住乱序（活性，不能恒真）；</li>
 *   <li>换成其它常见时间类型后，乱序<b>仍然</b>会 FAIL，不再假绿。</li>
 * </ol>
 */
@DisplayName("T-03 Dashboard 排序断言：类型漂移不得假绿")
class DashboardTimeGuardV1853Test {

    private static Map<String, Object> row(Object opTime) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("opTime", opTime);
        return r;
    }

    private static List<Map<String, Object>> rows(Object... times) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Object t : times) {
            list.add(row(t));
        }
        return list;
    }

    private static java.sql.Timestamp ts(int day) {
        return java.sql.Timestamp.valueOf(LocalDateTime.of(2026, 1, day, 10, 0));
    }

    private static LocalDateTime ldt(int day) {
        return LocalDateTime.of(2026, 1, day, 10, 0);
    }

    private static String str(int day) {
        return String.format("2026-01-%02d 10:00:00", day);
    }

    // ── 正例：受支持类型、真正倒序 ──────────────────────────────────────

    @Test
    @DisplayName("T-03-01 Timestamp 倒序通过，且识别出全部行")
    void timestampDescendingPasses() {
        assertEquals(3, DashboardMapperDat01Test.assertDescending(rows(ts(3), ts(2), ts(1))));
    }

    @Test
    @DisplayName("T-03-02 LocalDateTime 倒序被识别（不再因类型不匹配跳过）")
    void localDateTimeDescendingRecognized() {
        assertEquals(3, DashboardMapperDat01Test.assertDescending(rows(ldt(3), ldt(2), ldt(1))));
    }

    @Test
    @DisplayName("T-03-03 java.util.Date 倒序被识别")
    void utilDateDescendingRecognized() {
        assertEquals(3, DashboardMapperDat01Test.assertDescending(rows(
                new java.util.Date(ts(3).getTime()),
                new java.util.Date(ts(2).getTime()),
                new java.util.Date(ts(1).getTime()))));
    }

    @Test
    @DisplayName("T-03-04 java.sql.Date 不得因 toInstant 覆写而抛 UnsupportedOperationException")
    void sqlDateDoesNotBlowUp() {
        assertEquals(2, DashboardMapperDat01Test.assertDescending(rows(
                java.sql.Date.valueOf(LocalDate.of(2026, 1, 3)),
                java.sql.Date.valueOf(LocalDate.of(2026, 1, 2)))));
    }

    @Test
    @DisplayName("T-03-05 字符串时间倒序被识别（含大小写 key 兼容）")
    void stringTimeDescendingRecognized() {
        assertEquals(3, DashboardMapperDat01Test.assertDescending(rows(str(3), str(2), str(1))));
        Map<String, Object> upperKey = new LinkedHashMap<>();
        upperKey.put("OPTIME", str(3));
        Map<String, Object> upperKey2 = new LinkedHashMap<>();
        upperKey2.put("OPTIME", str(2));
        assertEquals(2, DashboardMapperDat01Test.assertDescending(List.of(upperKey, upperKey2)));
    }

    @Test
    @DisplayName("T-03-06 混合时间类型倒序仍可比较")
    void mixedTypesDescendingRecognized() {
        assertEquals(3, DashboardMapperDat01Test.assertDescending(rows(ts(3), ldt(2), str(1))));
    }

    @Test
    @DisplayName("T-03-07 NULL 时间行跳过，其余行照常参与比较")
    void nullTimeRowsAreSkipped() {
        assertEquals(2, DashboardMapperDat01Test.assertDescending(rows(ts(3), null, ts(1))));
    }

    @Test
    @DisplayName("T-03-08 Instant / ZonedDateTime 归一化可用")
    void instantAndZonedSupported() {
        assertEquals(Instant.parse("2026-01-03T10:00:00Z"),
                DashboardMapperDat01Test.assertSupportedTime(Instant.parse("2026-01-03T10:00:00Z")));
        ZonedDateTime z = ZonedDateTime.of(ldt(3), ZoneId.systemDefault());
        assertNotNull(DashboardMapperDat01Test.assertSupportedTime(z));
    }

    // ── 反例：这些必须 FAIL，否则说明断言恒真 ──────────────────────────

    @Test
    @DisplayName("★ T-03-09 Timestamp 乱序必须 FAIL（活性）")
    void timestampAscendingFails() {
        assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(rows(ts(1), ts(2), ts(3))));
    }

    @Test
    @DisplayName("★ T-03-10 LocalDateTime 乱序也必须 FAIL（核心：类型漂移不再假绿）")
    void localDateTimeAscendingStillFails() {
        assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(rows(ldt(1), ldt(2), ldt(3))));
    }

    @Test
    @DisplayName("★ T-03-11 字符串时间乱序也必须 FAIL")
    void stringTimeAscendingStillFails() {
        assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(rows(str(1), str(2), str(3))));
    }

    @Test
    @DisplayName("★ T-03-12 未知类型（Integer）显式失败，不得静默跳过")
    void unknownTypeFails() {
        AssertionFailedError err = assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(rows(123, 456)));
        assertTrue(err.getMessage().contains("类型漂移"), "失败信息应指出类型漂移，实际：" + err.getMessage());
    }

    @Test
    @DisplayName("★ T-03-13 全 NULL 时间视为夹具失效，不得假绿通过")
    void allNullFailsAsFixtureInvalid() {
        AssertionFailedError err = assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(rows(null, null)));
        assertTrue(err.getMessage().contains("夹具失效"), "失败信息应指出夹具失效，实际：" + err.getMessage());
    }

    @Test
    @DisplayName("★ T-03-14 空 / null 结果集视为夹具失效")
    void emptyRowsFail() {
        assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(List.of()));
        assertThrows(AssertionFailedError.class,
                () -> DashboardMapperDat01Test.assertDescending(null));
    }
}
