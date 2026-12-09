package com.sunlee.bus.support;

import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.mapper.OutboundMapper;
import com.sunlee.bus.mapper.OutboundReturnMapper;
import com.sunlee.bus.mapper.OutportMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.75 / P2-3：月度汇总报表（{@code ReportQuerySupport#monthlySummary}）行为基线。
 *
 * <p>背景：该方法是报表核心（金额滚动累计），此前<b>无直接单测</b>，仅靠
 * {@code ReportScope*} / {@code ReportPrecisionArc02} 等间接覆盖。本轮在做
 * 「提取方法」重构（聚合循环与期初行构造收敛）的同时补齐行为基线。
 *
 * <p><b>断言纪律（红线 73/75）</b>：所有期望值均由测试独立给出（手算滚动结果），
 * 不复用被测方法的中间量，避免自证恒真。
 *
 * <p>口径：累计库存金额 = 期初 + Σ(入库 − 出库 − 退供 + 退库)；
 * 金额精度：采购/出库 3 位、库存 2 位。
 */
@DisplayName("P2-3 月度汇总行为基线")
class MonthlySummaryV1875Test {

    private ReportQuerySupport support(BigDecimal opening,
                                       List<Map<String, Object>> purchase,
                                       List<Map<String, Object>> sales,
                                       List<Map<String, Object>> outport,
                                       List<Map<String, Object>> back) {
        InportMapper inportMapper = mock(InportMapper.class);
        OutboundMapper outboundMapper = mock(OutboundMapper.class);
        OutportMapper outportMapper = mock(OutportMapper.class);
        OutboundReturnMapper outboundReturnMapper = mock(OutboundReturnMapper.class);

        when(inportMapper.queryOpeningAmount(any())).thenReturn(opening);
        when(inportMapper.queryMonthlyPurchaseSummary(any())).thenReturn(purchase);
        when(outboundMapper.queryMonthlySalesSummary(any())).thenReturn(sales);
        when(outportMapper.queryMonthlyOutportAmount(any())).thenReturn(outport);
        when(outboundReturnMapper.queryMonthlyReturnAmount(any())).thenReturn(back);

        ReportQuerySupport s = new ReportQuerySupport();
        ReflectionTestUtils.setField(s, "inportMapper", inportMapper);
        ReflectionTestUtils.setField(s, "outboundMapper", outboundMapper);
        ReflectionTestUtils.setField(s, "outportMapper", outportMapper);
        ReflectionTestUtils.setField(s, "outboundReturnMapper", outboundReturnMapper);
        return s;
    }

    private static Map<String, Object> ymRow(String year, String month, String amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("year", year);
        row.put("month", month);
        row.put("totalAmount", new BigDecimal(amount));
        return row;
    }

    private static Map<String, Object> ymRow(String ym, String amount) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("ym", ym);
        row.put("totalAmount", new BigDecimal(amount));
        return row;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> dataList(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("data");
    }

    @Test
    @DisplayName("★ P2-3-01 仅有期初、无月度单据：只出期初行，合计等于期初")
    void openingOnly() {
        Map<String, Object> r = support(new BigDecimal("100"),
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        List<Map<String, Object>> data = dataList(r);
        assertEquals(1, data.size(), "应只有期初行");
        Map<String, Object> row = data.get(0);
        assertEquals("期初", row.get("year"));
        assertEquals(Boolean.TRUE, row.get("opening"));
        assertEquals(new BigDecimal("100.000"), row.get("purchaseAmount"));
        assertEquals(new BigDecimal("0.000"), row.get("outboundAmount"));
        assertEquals(new BigDecimal("100.00"), row.get("inventoryAmount"));

        assertEquals(100.0, (Double) r.get("totalPurchase"), 1e-9, "合计采购 = 期初");
        assertEquals(0.0, (Double) r.get("totalOutbound"), 1e-9);
        assertEquals(100.0, (Double) r.get("totalInventory"), 1e-9, "期末 = 期初");
    }

    @Test
    @DisplayName("★ P2-3-02 单月滚动：期初 100 + (入 50 − 出 20) = 130")
    void singleMonthRolling() {
        Map<String, Object> r = support(new BigDecimal("100"),
                List.of(ymRow("2026", "01", "50")),
                List.of(ymRow("2026", "01", "20")),
                Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        List<Map<String, Object>> data = dataList(r);
        assertEquals(2, data.size(), "期初行 + 1 个月度行");
        assertEquals("期初", data.get(0).get("year"));

        Map<String, Object> jan = data.get(1);
        assertEquals("2026-01", jan.get("yearMonth"));
        assertEquals(50.0, (Double) jan.get("purchaseAmount"), 1e-9);
        assertEquals(20.0, (Double) jan.get("outboundAmount"), 1e-9);
        assertEquals(new BigDecimal("130.00"), jan.get("inventoryAmount"), "滚动累计应为 130.00");

        assertEquals(150.0, (Double) r.get("totalPurchase"), 1e-9, "合计采购 = 期初 100 + 月度 50");
        assertEquals(20.0, (Double) r.get("totalOutbound"), 1e-9);
        assertEquals(130.0, (Double) r.get("totalInventory"), 1e-9);
    }

    @Test
    @DisplayName("★ P2-3-03 退供减、退库加：100 + (50 − 20 − 5 + 3) = 128")
    void outportAndReturnAffectRolling() {
        Map<String, Object> r = support(new BigDecimal("100"),
                List.of(ymRow("2026", "01", "50")),
                List.of(ymRow("2026", "01", "20")),
                List.of(ymRow("2026-01", "5")),
                List.of(ymRow("2026-01", "3")))
                .monthlySummary("2026");

        Map<String, Object> jan = dataList(r).get(1);
        assertEquals(new BigDecimal("128.00"), jan.get("inventoryAmount"),
                "退供应减、退库应加：100+50-20-5+3=128");
        assertEquals(128.0, (Double) r.get("totalInventory"), 1e-9);
    }

    @Test
    @DisplayName("★ P2-3-04 指定年份只展示该年月份，但累计涵盖全部月份")
    void crossYearAccumulatesButFiltersDisplay() {
        Map<String, Object> r = support(new BigDecimal("100"),
                List.of(ymRow("2025", "12", "10"), ymRow("2026", "01", "5")),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        List<Map<String, Object>> data = dataList(r);
        assertEquals(2, data.size(), "只应展示期初行 + 2026-01（2025-12 被过滤）");
        assertEquals("2026-01", data.get(1).get("yearMonth"));
        assertEquals(new BigDecimal("115.00"), data.get(1).get("inventoryAmount"),
                "累计须含被过滤月份：100+10+5=115");
        assertEquals(115.0, (Double) r.get("totalInventory"), 1e-9);
    }

    @Test
    @DisplayName("★ P2-3-05 期初为 0 且无任何单据：空列表且合计全 0")
    void emptyEverything() {
        Map<String, Object> r = support(BigDecimal.ZERO,
                Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        assertTrue(dataList(r).isEmpty(), "期初为 0 时不应补期初行");
        assertEquals(0.0, (Double) r.get("totalPurchase"), 1e-9);
        assertEquals(0.0, (Double) r.get("totalOutbound"), 1e-9);
        assertEquals(0.0, (Double) r.get("totalInventory"), 1e-9);
    }

    @Test
    @DisplayName("★ P2-3-06 期初行只出现一次（提取方法后两处插入路径仍互斥）")
    void openingRowInsertedOnce() {
        Map<String, Object> r = support(new BigDecimal("100"),
                List.of(ymRow("2026", "01", "50")),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        List<Map<String, Object>> data = dataList(r);
        long openingRows = data.stream().filter(m -> Boolean.TRUE.equals(m.get("opening"))).count();
        assertEquals(1L, openingRows, "期初行必须且只能出现一次");
    }

    @Test
    @DisplayName("★ P2-3-07 无期初但有月度单据：期初行（金额 0）仍在首行，月度行随后")
    void noOpeningButHasMonths() {
        Map<String, Object> r = support(BigDecimal.ZERO,
                List.of(ymRow("2026", "01", "40")),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        List<Map<String, Object>> data = dataList(r);
        // 实测口径：只要展示范围内存在月度行，期初行即无条件插入首行（即便期初金额为 0）；
        // 只有「全年无月度行且期初 ≠ 0」才走末尾补行分支。此处锁定该既有行为。
        assertEquals(2, data.size(), "期初行（金额 0）+ 1 个月度行");
        assertEquals("期初", data.get(0).get("year"));
        assertEquals(new BigDecimal("0.000"), data.get(0).get("purchaseAmount"));

        Map<String, Object> jan = data.get(1);
        assertEquals("2026-01", jan.get("yearMonth"));
        assertEquals(new BigDecimal("40.00"), jan.get("inventoryAmount"));
        assertEquals(40.0, (Double) r.get("totalPurchase"), 1e-9, "无期初时合计采购即月度合计");
    }

    @Test
    @DisplayName("★ P2-3-08 金额精度：采购/出库 3 位、库存 2 位（HALF_UP）")
    void scaleConventions() {
        Map<String, Object> r = support(new BigDecimal("0"),
                List.of(ymRow("2026", "01", "10.12345")),
                List.of(ymRow("2026", "01", "3.99999")),
                Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        Map<String, Object> jan = dataList(r).get(1);
        assertEquals(10.123, (Double) jan.get("purchaseAmount"), 1e-9, "采购金额 3 位");
        assertEquals(4.0, (Double) jan.get("outboundAmount"), 1e-9, "出库金额 3 位 HALF_UP");
        assertEquals(new BigDecimal("6.12"), jan.get("inventoryAmount"), "库存金额 2 位");
    }

    /** 保留：确保本测试类不引入未使用导入告警（List/ArrayList 用于构造多行场景）。 */
    @Test
    @DisplayName("★ P2-3-09 多月连续滚动：期初 0，1 月 10、2 月 20 → 期末 30")
    void multiMonthRolling() {
        List<Map<String, Object>> purchase = new ArrayList<>();
        purchase.add(ymRow("2026", "01", "10"));
        purchase.add(ymRow("2026", "02", "20"));

        Map<String, Object> r = support(BigDecimal.ZERO, purchase,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList())
                .monthlySummary("2026");

        List<Map<String, Object>> data = dataList(r);
        assertEquals(3, data.size(), "期初行（金额 0）+ 1 月 + 2 月");
        assertEquals(new BigDecimal("10.00"), data.get(1).get("inventoryAmount"));
        assertEquals(new BigDecimal("30.00"), data.get(2).get("inventoryAmount"), "滚动应累计到 30");
        assertEquals(30.0, (Double) r.get("totalInventory"), 1e-9);
    }
}
