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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.57 报表 Excel 导出纯函数回归测试。
 *
 * <p>期望值全部是<b>独立于实现写死的常量</b>：合计口径、列序、过滤结果、状态标签
 * 均按页面 {@code getSummary} / {@code filteredData} 的既有规则人工推导，
 * 禁止用被测方法自己的输出反算期望值（自证恒真）。
 */
class ReportExportSupportV1857Test {

    private static Map<String, Object> monthlyRow(String ym, String purchase,
                                                  String outbound, String inventory) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("yearMonth", ym);
        m.put("purchaseAmount", new BigDecimal(purchase));
        m.put("outboundAmount", new BigDecimal(outbound));
        m.put("inventoryAmount", new BigDecimal(inventory));
        m.put("opening", "期初".equals(ym));
        return m;
    }

    private static void assertDec(String expected, Object actual) {
        assertTrue(actual instanceof BigDecimal, "应为 BigDecimal，实际=" + actual);
        assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual),
                "期望 " + expected + "，实际 " + actual);
    }

    @Test
    @DisplayName("月度汇总：列序固定、期初行保留、合计行入库含期初且库存金额取期末值")
    void monthlyRowsKeepsOpeningAndUsesEndingInventory() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("data", Arrays.asList(
                monthlyRow("期初", "2908367.314", "0", "2908367.31"),
                monthlyRow("2026-01", "930873.600", "100.000", "3839140.91")));
        summary.put("totalInventory", 3839140.91);

        List<Map<String, Object>> rows = ReportExportSupport.monthlyRows(summary);

        assertEquals(3, rows.size());
        assertEquals(Arrays.asList("年月", "入库金额", "出库金额", "库存金额"),
                new ArrayList<>(rows.get(0).keySet()), "列序必须与页面表格一致");
        assertEquals("期初", rows.get(0).get("年月"));
        assertDec("2908367.314", rows.get(0).get("入库金额"));
        assertDec("3839140.91", rows.get(1).get("库存金额"));

        Map<String, Object> total = rows.get(2);
        assertEquals("合计", total.get("年月"));
        // 2908367.314 + 930873.600 = 3839240.914（期初行计入入库合计，与页面一致）
        assertDec("3839240.914", total.get("入库金额"));
        assertDec("100.000", total.get("出库金额"));
        // 库存金额是滚动累计，合计 = 期末在库 3839140.91，而非 2908367.31+3839140.91
        assertDec("3839140.91", total.get("库存金额"));
    }

    @Test
    @DisplayName("月度汇总：空结果仍输出表头齐全的合计行，不抛异常")
    void monthlyRowsHandlesEmptyData() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("data", new ArrayList<>());
        summary.put("totalInventory", 0.0);
        List<Map<String, Object>> rows = ReportExportSupport.monthlyRows(summary);
        assertEquals(1, rows.size());
        assertEquals(4, rows.get(0).size());
        assertDec("0.000", rows.get(0).get("入库金额"));
        assertDec("0.00", rows.get(0).get("库存金额"));
    }

    @Test
    @DisplayName("透视导出：首列标题由参数决定、12 个月逐列求和、合计金额独立累加")
    void pivotRowsUsesGivenFirstColumnAndSumsPerMonth() {
        Map<String, Object> pivot = new LinkedHashMap<>();
        Map<String, Object> row2 = new LinkedHashMap<>();
        row2.put("name", "乙部门");
        row2.put("monthly", Arrays.asList(1.5, 3.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
        row2.put("totalAmount", 4.5);
        Map<String, Object> row1 = new LinkedHashMap<>();
        row1.put("name", "甲部门");
        row1.put("monthly", Arrays.asList(10.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 2.25));
        row1.put("totalAmount", 12.75);
        pivot.put("rows", Arrays.asList(row1, row2));

        List<Map<String, Object>> rows = ReportExportSupport.pivotRows(pivot, "部门");
        assertEquals(3, rows.size());
        assertEquals(14, rows.get(0).size(), "首列 + 12 个月 + 合计金额");
        assertTrue(rows.get(0).containsKey("部门"));
        assertFalse(rows.get(0).containsKey("供应商"), "首列标题必须随参数变化，不能写死");
        assertEquals("甲部门", rows.get(0).get("部门"));
        assertDec("10.500", rows.get(0).get("1月"));
        assertDec("2.250", rows.get(0).get("12月"));

        Map<String, Object> total = rows.get(2);
        assertEquals("合计", total.get("部门"));
        assertDec("12.000", total.get("1月"));
        assertDec("3.000", total.get("2月"));
        assertDec("2.250", total.get("12月"));
        assertDec("17.250", total.get("合计金额"));
        assertTrue(ReportExportSupport.pivotRows(pivot, "供应商").get(0).containsKey("供应商"));
    }

    private static Map<String, Object> goodsRow(String code, String name, String provider,
                                                String number, String price, String value,
                                                Object danger) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("productcode", code);
        m.put("goodsname", name);
        m.put("size", "M8");
        m.put("goodspackage", "个");
        m.put("number", new BigDecimal(number));
        m.put("price", new BigDecimal(price));
        m.put("stockValue", new BigDecimal(value));
        m.put("providername", provider);
        m.put("dangerNum", danger);
        return m;
    }

    @Test
    @DisplayName("库存导出：keyword 大小写不敏感、状态标签与页面一致、合计只统计命中行")
    void inventoryRowsFiltersByKeywordAndSumsOnlyMatches() {
        List<Map<String, Object>> data = Arrays.asList(
                goodsRow("ABC-001", "螺栓", "甲供应商", "10", "2.5", "25.00", 5),
                goodsRow("XYZ-002", "螺母", "乙供应商", "0", "1.0", "0.00", 0),
                goodsRow("ABC-003", "垫片", "甲供应商", "2", "3.0", "6.00", 10));

        List<Map<String, Object>> rows = ReportExportSupport.inventoryRows(data, "abc");
        assertEquals(3, rows.size(), "2 条命中 + 1 条合计");
        assertEquals(1, rows.get(0).get("序号"));
        assertEquals("ABC-001", rows.get(0).get("产品编码"));
        assertEquals("正常", rows.get(0).get("库存状态"));
        assertEquals("低库存", rows.get(1).get("库存状态"), "2 <= 安全库存 10");
        assertDec("12.0000", rows.get(2).get("库存数量"));
        assertDec("31.00", rows.get(2).get("库存金额(¥)"));

        // 大写关键字等价、供应商名同样可命中
        assertEquals(3, ReportExportSupport.inventoryRows(data, "ABC").size());
        assertEquals(3, ReportExportSupport.inventoryRows(data, "甲供应商").size(),
                "2 条命中 + 1 条合计 = 3");
    }

    @Test
    @DisplayName("库存导出：零结存判缺货、空值兜底为 0、无关键字时输出全量")
    void inventoryRowsHandlesZeroStockAndNullValues() {
        List<Map<String, Object>> data = Arrays.asList(
                goodsRow("P-1", "缺货件", "甲", "0", "1.0", "0.00", null),
                goodsRow("P-2", "正常件", "乙", "20", "1.0", "20.00", null));
        List<Map<String, Object>> rows = ReportExportSupport.inventoryRows(data, null);
        assertEquals(3, rows.size());
        assertEquals("缺货", rows.get(0).get("库存状态"));
        assertEquals("正常", rows.get(1).get("库存状态"));
        assertEquals("", rows.get(0).get("安全库存"), "null 安全库存应留空而非写 0");
        assertDec("20.00", rows.get(2).get("库存金额(¥)"));
    }
}
