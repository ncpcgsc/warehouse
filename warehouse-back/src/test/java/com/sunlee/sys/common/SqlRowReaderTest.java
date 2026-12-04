package com.sunlee.sys.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link SqlRowReader} 单测（v1.8.33）。
 *
 * <p>动机：JDBC 列标签大小写不稳定（{@code goodsid} / {@code goodsId} 都出现过），
 * 直接 {@code row.get("returned")} 可能静默取到 null。在"统计已退数量"场景里，
 * null 被当成 0 会让净额冲销<strong>多冲</strong>，而商品总数不变、恒等式① 查不出。
 */
@DisplayName("resultType=map 行读取 SqlRowReader")
class SqlRowReaderTest {

    private static Map<String, Object> row(String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, value);
        return m;
    }

    @Test
    @DisplayName("精确命中")
    void exactHit() {
        assertEquals("202604", SqlRowReader.string(row("month", "202604"), "month"));
        assertEquals(new BigDecimal("12.5000"), SqlRowReader.decimal(row("returned", new BigDecimal("12.5000")), "returned"));
    }

    @Test
    @DisplayName("大小写不敏感兜底：列标签为 inportId 时用 inportid 也能取到")
    void caseInsensitiveFallback() {
        assertEquals("RK001", SqlRowReader.string(row("inportId", "RK001"), "inportid"));
        assertEquals("RK001", SqlRowReader.string(row("INPORTID", "RK001"), "inportid"));
        assertEquals(new BigDecimal("3"), SqlRowReader.decimal(row("Returned", "3"), "returned"));
    }

    @Test
    @DisplayName("缺失键：string → null，decimal → ZERO（不得抛异常）")
    void missingKey() {
        assertNull(SqlRowReader.string(row("other", "x"), "inportid"));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimal(row("other", "x"), "returned"));
        assertNull(SqlRowReader.string(null, "inportid"));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimal(null, "returned"));
    }

    @Test
    @DisplayName("驱动返回不同类型（BigDecimal / Double / Long / 字符串）都能安全转 BigDecimal")
    void mixedNumericTypes() {
        // 强制转型会抛 ClassCastException；走 toString() 转换对三者都安全
        assertEquals(new BigDecimal("5"), SqlRowReader.decimal(row("returned", 5L), "returned"));
        assertEquals(new BigDecimal("5.5"), SqlRowReader.decimal(row("returned", 5.5d), "returned"));
        assertEquals(new BigDecimal("5.5"), SqlRowReader.decimal(row("returned", "5.5"), "returned"));
    }

    @Test
    @DisplayName("脏值兜底：空串视为 0，非数字字符串也返回 0（不抛异常打断导入）")
    void dirtyValues() {
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimal(row("returned", "  "), "returned"));
        assertEquals(BigDecimal.ZERO, SqlRowReader.decimal(row("returned", "N/A"), "returned"));
    }
}
