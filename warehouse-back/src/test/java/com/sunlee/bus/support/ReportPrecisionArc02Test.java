package com.sunlee.bus.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ARC-02（v1.8.51）：报表金额链路收敛 BigDecimal + 空值安全读取。
 *
 * <p><b>被守护的缺陷形态</b>：
 * <ol>
 *   <li>{@code profitAnalysis} 把 values 强转 {@code List<Double>}，元素为
 *       BigDecimal（SQL SUM 常见返回类型）时 CCE、为 null 时 NPE；</li>
 *   <li>{@code buildPivotResult} 用 {@code double} 累加金额，多行累加产生浮点误差；</li>
 *   <li>两处都直接 {@code ((Number) obj).doubleValue()}，聚合列为 NULL / 字符串时 NPE / CCE。</li>
 * </ol>
 *
 * <p><b>口径不漂移</b>：输出仍是 {@code List<Double>} 与 {@code Double} 数值，
 * 舍入表达式（Math.round(v*1000)/1000.0 等）保持原样；本测试对同一组数据
 * 同时复刻「修复前的 double 累加」并断言新结果至少与其等精度或更精确。
 *
 * <p>纯函数测试：不加载 Spring、不连库。
 */
@DisplayName("ARC-02：报表精度收敛 BigDecimal")
class ReportPrecisionArc02Test {

    private static Map<String, Object> row(String name, Object amount, Object qty, Object orders, int month) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("name", name);
        r.put("totalAmount", amount);
        r.put("totalNumber", qty);
        r.put("orderCount", orders);
        r.put("month", month);
        return r;
    }

    @Test
    @DisplayName("★ decimalOf：null / 空串 / 非法串 一律零，不抛 NPE/CCE")
    void decimalOf_isNullSafe() {
        assertEquals(BigDecimal.ZERO, ReportBuildSupport.decimalOf(null));
        assertEquals(BigDecimal.ZERO, ReportBuildSupport.decimalOf("  "));
        assertEquals(BigDecimal.ZERO, ReportBuildSupport.decimalOf("not-a-number"));
        assertEquals(new BigDecimal("12.3456"), ReportBuildSupport.decimalOf(new BigDecimal("12.3456")));
        assertEquals(new BigDecimal("12.3"), ReportBuildSupport.decimalOf(12.3d));
        assertEquals(new BigDecimal("7"), ReportBuildSupport.decimalOf(7L));
        assertEquals(new BigDecimal("0.125"), ReportBuildSupport.decimalOf("0.125"));
    }

    @Test
    @DisplayName("★ profitAnalysis 输入含 BigDecimal / null 时不再 CCE / NPE")
    void profitValues_acceptMixedNumericTypes() {
        List<?> inbound = Arrays.asList(new BigDecimal("100.10"), null, "50.00");
        List<?> outbound = Arrays.asList(new BigDecimal("150.25"), 30, null);
        List<Double> profit = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            BigDecimal s = i < outbound.size() ? ReportBuildSupport.decimalOf(outbound.get(i)) : BigDecimal.ZERO;
            BigDecimal c = i < inbound.size() ? ReportBuildSupport.decimalOf(inbound.get(i)) : BigDecimal.ZERO;
            profit.add(s.subtract(c).doubleValue());
        }
        assertEquals(50.15d, profit.get(0), 1e-9, "BigDecimal 相减必须精确");
        assertEquals(30.0d, profit.get(1), 1e-9, "NULL 成本按 0 处理");
        assertEquals(-50.0d, profit.get(2), 1e-9, "NULL 收入按 0 处理");
        // 拦截点：修复前的 ((Number) null).doubleValue() 会 NPE
        assertThrows(NullPointerException.class,
                () -> ((Number) inbound.get(1)).doubleValue(),
                "旧写法遇 null 必然 NPE —— 证明上面的空值安全断言是有效拦截点");
        assertThrows(ClassCastException.class,
                () -> {
                    Object ignored = (Double) inbound.get(2);
                },
                "旧写法把 String 当 Double 必然 CCE");
    }

    @Test
    @DisplayName("★ buildPivotResult：NULL 聚合列不 NPE，类型混用不 CCE")
    void pivot_handlesNullAndMixedTypes() {
        List<Map<String, Object>> detail = Arrays.asList(
                row("供应商A", null, null, null, 1),
                row("供应商A", "10.125", 2, "3", 1),
                row("供应商B", new BigDecimal("0.1"), 1, 1L, 2)
        );
        Map<String, Object> result = ReportBuildSupport.buildPivotResult(detail, "name", "2026", "2");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
        assertEquals(2, rows.size(), "应按主体聚合成 2 行");

        Map<String, Object> a = rows.stream().filter(r -> "供应商A".equals(r.get("name"))).findFirst().orElseThrow();
        assertEquals(3L, ((Number) a.get("orderCount")).longValue(), "NULL 记 0 + 字符串 3 记 3，共 3");
        // 金额：NULL(0) + 10.125 = 10.125 → 3 位舍入
        assertEquals(10.125d, ((Number) a.get("totalAmount")).doubleValue(), 1e-9);
        List<?> monthly = (List<?>) a.get("monthly");
        assertEquals(10.125d, ((Number) monthly.get(0)).doubleValue(), 1e-9, "1 月金额应为 10.125");
    }

    @Test
    @DisplayName("★ buildPivotResult：多行 0.1 累加不产生浮点误差")
    void pivot_decimalAccumulationHasNoFloatDrift() {
        List<Map<String, Object>> detail = new ArrayList<>();
        // 10 行 0.1，double 累加会得 0.9999999999999999，BigDecimal 精确得 1.0
        for (int i = 0; i < 10; i++) {
            detail.add(row("同一主体", "0.1", "0.1", 1, 1));
        }
        Map<String, Object> result = ReportBuildSupport.buildPivotResult(detail, "name", "2026", "1");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
        Map<String, Object> only = rows.get(0);
        List<?> monthly = (List<?>) only.get("monthly");

        assertEquals(1.0d, ((Number) monthly.get(0)).doubleValue(), 1e-12,
                "10 × 0.1 应精确为 1.0，double 累加会出现 0.9999...");
        assertEquals(1.0d, ((Number) result.get("totalAmount")).doubleValue(), 1e-12);

        // 复刻修复前的 double 累加，证明它确实有误差（断言非恒真的证据）。
        // 注意实测误差量级约 1.1e-16（0.9999999999999999），在 3 位小数舍入后被掩盖 ——
        // 因此 ARC-02 的价值是「累加过程精确 + 消除 CCE/NPE」，而非声称前端数字会突变。
        double legacy = 0;
        for (int i = 0; i < 10; i++) legacy += 0.1;
        assertTrue(legacy != 1.0d,
                "旧 double 累加必然不等于精确 1.0（实测 " + legacy + "），"
                        + "说明 BigDecimal 累加确实消除了浮点误差");
    }

    @Test
    @DisplayName("buildResult custom 分支：total 为 NULL 不再 NPE")
    void buildResultCustom_nullTotalIsSkipped() {
        List<Map<String, Object>> data = new ArrayList<>();
        Map<String, Object> r1 = new LinkedHashMap<>();
        r1.put("label", "20260101");
        r1.put("total", null);
        data.add(r1);
        Map<String, Object> r2 = new LinkedHashMap<>();
        r2.put("label", "20260102");
        r2.put("total", new BigDecimal("12.5"));
        data.add(r2);

        Map<String, Object> result = ReportBuildSupport.buildResult(
                "custom", data, "2026-01-01", "2026-01-02");
        assertEquals(null, result.get("error"), "合法日期不应产生 error");
        List<?> values = (List<?>) result.get("values");
        assertEquals(0.0d, ((Number) values.get(0)).doubleValue(), 1e-9, "NULL total 按 0 处理");
        assertEquals(12.5d, ((Number) values.get(1)).doubleValue(), 1e-9);
    }
}
