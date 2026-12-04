package com.sunlee.bus.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.text.SimpleDateFormat;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link BizMonthUtils} 纯函数单测（v1.8.33）。
 *
 * <p>月份是「按月份导入」的<strong>清空范围口径</strong>：一旦解析出错，
 * 后果不是"某行数据错了"，而是"整批单据被误清空"。因此边界必须逐条锁死。
 *
 * <p>不依赖 Spring 上下文，可独立运行。
 */
@DisplayName("业务月份解析 BizMonthUtils")
class BizMonthUtilsTest {

    private static Date date(String yyyyMMdd) throws Exception {
        return new SimpleDateFormat("yyyyMMdd").parse(yyyyMMdd);
    }

    // ---------- isValid ----------

    @Test
    @DisplayName("合法月份：202604 / 202601 / 202512 均通过")
    void isValidAccept() {
        assertTrue(BizMonthUtils.isValid("202604"));
        assertTrue(BizMonthUtils.isValid("202601"));
        assertTrue(BizMonthUtils.isValid("202512"));
    }

    @Test
    @DisplayName("非法月份：13 月 / 00 月 / 5 位 / 7 位 / 非数字 / null 全部拒绝")
    void isValidReject() {
        assertFalse(BizMonthUtils.isValid("202613"), "13 月必须拒绝：否则清空范围永远匹配不到行");
        assertFalse(BizMonthUtils.isValid("202600"), "00 月必须拒绝");
        assertFalse(BizMonthUtils.isValid("20264"), "5 位必须拒绝");
        assertFalse(BizMonthUtils.isValid("2026041"), "7 位必须拒绝");
        assertFalse(BizMonthUtils.isValid("2026-04"), "带分隔符的日期格式必须拒绝（这是最容易误填的形态）");
        assertFalse(BizMonthUtils.isValid("abc123"));
        assertFalse(BizMonthUtils.isValid(""));
        assertFalse(BizMonthUtils.isValid(null));
    }

    // ---------- stripNumericTail ----------

    @Test
    @DisplayName("数值型单元格尾缀：202604.0 → 202604（Excel 数字列必须解）")
    void stripNumericTail() {
        assertEquals("202604", BizMonthUtils.stripNumericTail("202604.0"));
        assertEquals("202604", BizMonthUtils.stripNumericTail("202604.00"));
        // 非全 0 小数尾不动（真的小数，不是数值尾缀）
        assertEquals("12.5", BizMonthUtils.stripNumericTail("12.5"));
        assertEquals("2026-04", BizMonthUtils.stripNumericTail("2026-04"));
        assertNull(BizMonthUtils.stripNumericTail(null));
    }

    // ---------- normalize ----------

    @Test
    @DisplayName("归一化：空串/空白 → null（表示未填写）")
    void normalize() {
        assertNull(BizMonthUtils.normalize(""));
        assertNull(BizMonthUtils.normalize("   "));
        assertNull(BizMonthUtils.normalize(null));
        assertEquals("202604", BizMonthUtils.normalize(" 202604 "));
        assertEquals("202604", BizMonthUtils.normalize("202604.0"));
    }

    // ---------- derive ----------

    @Test
    @DisplayName("按日期推导月份；null 日期返回 null")
    void derive() throws Exception {
        assertEquals("202604", BizMonthUtils.derive(date("20260415")));
        assertEquals("202601", BizMonthUtils.derive(date("20260101")));
        assertEquals("202612", BizMonthUtils.derive(date("20261231")));
        assertNull(BizMonthUtils.derive(null));
    }

    // ---------- resolve ----------

    @Test
    @DisplayName("显式值优先：填了合法月份就以它为准，哪怕与单据时间不同月（跨月补录）")
    void resolveExplicitWins() throws Exception {
        // 10 月录入 9 月的账：月份列填 202609，单据时间是 2026-10-08
        assertEquals("202609", BizMonthUtils.resolve("202609", date("20261008")));
    }

    @Test
    @DisplayName("留空则按单据时间推导")
    void resolveFallbackToDate() throws Exception {
        assertEquals("202604", BizMonthUtils.resolve("", date("20260415")));
        assertEquals("202604", BizMonthUtils.resolve(null, date("20260415")));
        assertEquals("202604", BizMonthUtils.resolve("   ", date("20260415")));
        assertEquals("202604", BizMonthUtils.resolve("202604.0", date("20261015")));
    }

    @Test
    @DisplayName("填了非法值 / 两者都不可用 → 返回 null（调用方须报错，禁止兜底成当前月）")
    void resolveReturnsNullWhenUndeterminable() throws Exception {
        assertNull(BizMonthUtils.resolve("202613", date("20260415")), "填了非法月份必须返回 null");
        assertNull(BizMonthUtils.resolve("2026-04-01", date("20260415")), "日期串不是合法月份");
        assertNull(BizMonthUtils.resolve("", null), "既没填月份也没时间 → null");
        // 关键：不允许兜底成"当前月"——那会让该行被归到另一个月份，
        // 进而在下一次按月份导入时被误清空。
        assertNull(BizMonthUtils.resolve("xx", date("20260415")));
    }

    @Test
    @DisplayName("清空月份数上限闸门常量 = 12（与 Controller 共用同一常量）")
    void maxPurgeMonths() {
        assertEquals(12, BizMonthUtils.MAX_PURGE_MONTHS);
    }

    // ---------- 期初（v1.8.44）----------

    @Test
    @DisplayName("期初供应商判定：仅「期初」命中，null/空串/其它名均不命中")
    void isOpeningProvider() {
        assertTrue(BizMonthUtils.isOpeningProvider("期初"));
        assertFalse(BizMonthUtils.isOpeningProvider(null));
        assertFalse(BizMonthUtils.isOpeningProvider(""));
        assertFalse(BizMonthUtils.isOpeningProvider("现金"));
        assertFalse(BizMonthUtils.isOpeningProvider("某供应商"));
    }

    @Test
    @DisplayName("期初月份判定：「期初」命中，yyyyMM / null 不命中")
    void isOpeningMonth() {
        assertTrue(BizMonthUtils.isOpeningMonth("期初"));
        assertFalse(BizMonthUtils.isOpeningMonth("202601"));
        assertFalse(BizMonthUtils.isOpeningMonth(null));
    }

    @Test
    @DisplayName("期初月份不是 yyyyMM：isValid 对「期初」返回 false（确保其不参与按月份清空匹配）")
    void openingMonthIsNotValidYyyyMM() {
        assertFalse(BizMonthUtils.isValid("期初"),
                "「期初」不是 yyyyMM，必须被 isValid 拒绝，否则会被 month IN(...) 误匹配清空");
    }

    @Test
    @DisplayName("resolveInportMonth：期初供应商 → 返回「期初」，无视显式月份与日期")
    void resolveInportMonthOpeningWins() throws Exception {
        // 期初供应商：即便月份列填了 202601、日期也有值，也必须落「期初」
        assertEquals("期初",
                BizMonthUtils.resolveInportMonth("202601", date("20260101"), "期初"));
        assertEquals("期初",
                BizMonthUtils.resolveInportMonth("", date("20260101"), "期初"));
        assertEquals("期初",
                BizMonthUtils.resolveInportMonth(null, null, "期初"));
    }

    @Test
    @DisplayName("resolveInportMonth：非期初供应商 → 走原 resolve 逻辑（显式优先、日期推导）")
    void resolveInportMonthNonOpening() throws Exception {
        assertEquals("202609",
                BizMonthUtils.resolveInportMonth("202609", date("20261008"), "某供应商"));
        assertEquals("202604",
                BizMonthUtils.resolveInportMonth("", date("20260415"), "某供应商"));
        assertNull(BizMonthUtils.resolveInportMonth("202613", date("20260415"), "某供应商"),
                "非期初且月份非法仍须返回 null");
        assertNull(BizMonthUtils.resolveInportMonth(null, null, "某供应商"));
    }
}
