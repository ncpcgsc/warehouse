package com.sunlee.sys.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 值级转换收敛单测（v1.8.52 / E-02）。
 *
 * <p><b>为什么需要</b>：改造前项目里有 7 个私有转换方法分处 4 个类
 * （{@code GoodsServiceImpl.toDecimal/toInteger/toLong}、
 * {@code StockFlowServiceImpl.toDecimal/toInteger}、
 * {@code ProviderServiceImpl.toLong}、{@code GoodsStatsSupport.intValue}），
 * 且语义互相矛盾：
 * <ul>
 *   <li>NULL 处置不一致——一处返回 {@code null}，另一处返回 {@code ZERO}；</li>
 *   <li>其中两处走 {@code ((Number) v).doubleValue()} 中转，对 {@code Long} /
 *       {@code BigInteger} 这类大整数<b>静默丢精度</b>（double 仅 15~17 位有效数字），
 *       而 bus 表的数量列是 {@code decimal(12,4)}、金额列 {@code decimal(12,2)}，
 *       这种丢失在汇总口径里查不出来。</li>
 * </ul>
 *
 * <p>现统一到 {@link SqlRowReader} 的值级方法。本类锁死三条契约：
 * <ol>
 *   <li>NULL 语义由方法名区分：{@code xxxOf} → 零值，{@code xxxOrNull} → null；</li>
 *   <li>一律经 {@code toString()} 走 {@code new BigDecimal(String)}，不经 double 中间值；</li>
 *   <li>非法输入不抛异常（返回零值 / null），因为调用方多在报表汇总路径上，
 *       抛异常会让整个报表接口 500。</li>
 * </ol>
 */
@DisplayName("SqlRowReader 值级转换（E-02 收敛）")
class SqlRowReaderValueConvertTest {

    // ===================== decimalOf：NULL → ZERO =====================

    @Test
    @DisplayName("decimalOf：null / 空串 / 非法 → ZERO，不抛异常")
    void decimalOfNullSafe() {
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOf(null));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOf(""));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOf("   "));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOf("abc"));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOf("1.2.3"));
    }

    @Test
    @DisplayName("decimalOf：BigDecimal 原样返回（引用相等，不做任何重建）")
    void decimalOfKeepsBigDecimalIdentity() {
        BigDecimal v = new BigDecimal("12.5000");
        assertEquals(v, SqlRowReader.decimalOf(v));
        // 小数位不被规范化：12.5000 不得变成 12.5 —— 报表按 scale 展示，改 scale 会改输出
        assertEquals(4, SqlRowReader.decimalOf(v).scale());
    }

    @Test
    @DisplayName("decimalOf：Long 大整数不丢精度（旧 doubleValue() 路线会丢）")
    void decimalOfKeepsLongPrecision() {
        // 这个值超出 double 的 53 位有效位，doubleValue() 中转会被舍入
        long big = 9007199254740993L;      // 2^53 + 1
        BigDecimal got = SqlRowReader.decimalOf(big);
        assertEquals(new BigDecimal("9007199254740993"), got);
        // 反证：旧实现 BigDecimal.valueOf(((Number) v).doubleValue()) 会得到 ...992
        assertEquals(new BigDecimal("9007199254740992"),
                BigDecimal.valueOf((double) big),
                "对照组：证明 double 路线确实丢精度，本改造不是无意义重构");
    }

    @Test
    @DisplayName("decimalOf：字符串带前导/尾随空格仍可解析")
    void decimalOfTrims() {
        assertEquals(new BigDecimal("42.5"), SqlRowReader.decimalOf("  42.5  "));
    }

    // ===================== decimalOrNull：NULL → null =====================

    @Test
    @DisplayName("decimalOrNull：null / 空串 / 非法 → null（保留「无数据」与「值为 0」的区别）")
    void decimalOrNullKeepsNull() {
        assertNull(SqlRowReader.decimalOrNull(null));
        assertNull(SqlRowReader.decimalOrNull(""));
        assertNull(SqlRowReader.decimalOrNull("  "));
        assertNull(SqlRowReader.decimalOrNull("N/A"));
        // 关键对照：真正的 0 必须返回 0，不能被折叠成 null
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOrNull("0"));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOrNull(0));
    }

    @Test
    @DisplayName("decimalOrNull 与 decimalOf 的唯一差异是 NULL 分支")
    void decimalOrNullVsDecimalOfDifference() {
        Object[] same = {new BigDecimal("1.2345"), 7, 7L, "8.5", 0};
        for (Object v : same) {
            assertEquals(SqlRowReader.decimalOf(v), SqlRowReader.decimalOrNull(v),
                    "非 NULL 输入两者必须等价：" + v);
        }
        assertNull(SqlRowReader.decimalOrNull(null));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimalOf(null));
    }

    // ===================== integerOrNull / integerOf =====================

    @Test
    @DisplayName("integerOrNull：Number 走 intValue，字符串解析，非法 → null")
    void integerOrNull() {
        assertEquals(5, SqlRowReader.integerOrNull(5));
        assertEquals(5, SqlRowReader.integerOrNull(5L));
        assertEquals(5, SqlRowReader.integerOrNull("5"));
        assertEquals(5, SqlRowReader.integerOrNull("  5 "));
        assertNull(SqlRowReader.integerOrNull(null));
        assertNull(SqlRowReader.integerOrNull(""));
        assertNull(SqlRowReader.integerOrNull("x"));
        // BigDecimal → intValue 截断（与旧实现一致，不做四舍五入）
        assertEquals(3, SqlRowReader.integerOrNull(new BigDecimal("3.9")));
    }

    @Test
    @DisplayName("integerOf：null / 非法 → 0")
    void integerOf() {
        assertEquals(0, SqlRowReader.integerOf(null));
        assertEquals(0, SqlRowReader.integerOf("abc"));
        assertEquals(9, SqlRowReader.integerOf("9"));
    }

    // ===================== longOf：COUNT(*) 场景 =====================

    @Test
    @DisplayName("longOf：COUNT(*) 可能返回 Long / BigInteger / null，一律安全")
    void longOf() {
        assertEquals(0L, SqlRowReader.longOf(null));
        assertEquals(0L, SqlRowReader.longOf(""));
        assertEquals(0L, SqlRowReader.longOf("abc"));
        assertEquals(12L, SqlRowReader.longOf(12L));
        assertEquals(12L, SqlRowReader.longOf(12));
        assertEquals(12L, SqlRowReader.longOf("12"));
        // BigInteger：MySQL COUNT(*) 在极大表上可能返回 BigInteger
        assertEquals(9007199254740993L,
                SqlRowReader.longOf(new java.math.BigInteger("9007199254740993")));
    }

    // ===================== 防恒真：确认方法确实被调到 =====================

    @Test
    @DisplayName("防空转：签名与返回值契约存在（若方法被删/改签名，本用例编译失败即暴露）")
    void contractExists() {
        BigDecimal a = SqlRowReader.decimalOf(1);
        BigDecimal b = SqlRowReader.decimalOrNull(1);
        Integer c = SqlRowReader.integerOrNull(1);
        long d = SqlRowReader.longOf(1);
        int e = SqlRowReader.integerOf(1);
        assertEquals(0, a.compareTo(BigDecimal.ONE));
        assertEquals(0, b.compareTo(BigDecimal.ONE));
        assertEquals(1, c);
        assertEquals(1L, d);
        assertEquals(1, e);
    }
}
