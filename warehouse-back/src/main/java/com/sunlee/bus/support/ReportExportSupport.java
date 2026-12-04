package com.sunlee.bus.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报表 Excel 导出的纯函数支撑（v1.8.57）。
 *
 * <p>把查询端点<strong>已经塑形好的结果</strong>转成有序行（{@link LinkedHashMap} 保证列序），
 * 不重新查库、不复制业务口径：金额精度、合计行语义、期初行处理、透视排序全部沿用页面现有规则。
 * 无任何 Spring 依赖，便于 Controller 薄封装与 Mockito 单测。
 *
 * <p>合计行口径与对应页面 {@code getSummary} 一致：
 * <ul>
 *   <li>月度金额汇总：入库/出库金额逐行求和（含期初行），库存金额取 {@code totalInventory}
 *       （月末在库价值，<b>不可</b>逐行求和）；</li>
 *   <li>供应商/部门透视：12 个月逐列求和，合计金额列逐行求和；</li>
 *   <li>现有库存报表：库存数量与库存金额求和，其余列留空。</li>
 * </ul>
 */
public final class ReportExportSupport {

    private ReportExportSupport() {}

    /** 月度金额汇总结果 → Excel 行（含合计行）。 */
    public static List<Map<String, Object>> monthlyRows(Map<String, Object> summary) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<?> data = asList(summary == null ? null : summary.get("data"));
        BigDecimal sumPurchase = BigDecimal.ZERO;
        BigDecimal sumOutbound = BigDecimal.ZERO;
        for (Object o : data) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) o;
            BigDecimal pa = dec(m.get("purchaseAmount"));
            BigDecimal sa = dec(m.get("outboundAmount"));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("年月", str(m.get("yearMonth")));
            r.put("入库金额", pa.setScale(3, RoundingMode.HALF_UP));
            r.put("出库金额", sa.setScale(3, RoundingMode.HALF_UP));
            r.put("库存金额", dec(m.get("inventoryAmount")).setScale(2, RoundingMode.HALF_UP));
            rows.add(r);
            sumPurchase = sumPurchase.add(pa);
            sumOutbound = sumOutbound.add(sa);
        }
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("年月", "合计");
        total.put("入库金额", sumPurchase.setScale(3, RoundingMode.HALF_UP));
        total.put("出库金额", sumOutbound.setScale(3, RoundingMode.HALF_UP));
        // 库存金额是滚动累计值，合计 = 展示范围最后一月的期末在库价值
        total.put("库存金额", dec(summary == null ? null : summary.get("totalInventory"))
                .setScale(2, RoundingMode.HALF_UP));
        rows.add(total);
        return rows;
    }

    /**
     * 透视结果（{@code buildPivotResult} 返回）→ Excel 行（含合计行）。
     *
     * @param pivot      透视结果，取其中的 {@code rows}
     * @param firstColumn 首列标题，如「供应商」「部门」
     */
    public static List<Map<String, Object>> pivotRows(Map<String, Object> pivot, String firstColumn) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<?> src = asList(pivot == null ? null : pivot.get("rows"));
        BigDecimal[] monthlyTotals = new BigDecimal[12];
        Arrays.fill(monthlyTotals, BigDecimal.ZERO);
        BigDecimal grand = BigDecimal.ZERO;
        for (Object o : src) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) o;
            List<?> monthly = asList(m.get("monthly"));
            Map<String, Object> r = new LinkedHashMap<>();
            r.put(firstColumn, str(m.get("name")));
            for (int i = 0; i < 12; i++) {
                BigDecimal v = i < monthly.size() ? dec(monthly.get(i)) : BigDecimal.ZERO;
                r.put((i + 1) + "月", v.setScale(3, RoundingMode.HALF_UP));
                monthlyTotals[i] = monthlyTotals[i].add(v);
            }
            BigDecimal t = dec(m.get("totalAmount")).setScale(3, RoundingMode.HALF_UP);
            r.put("合计金额", t);
            grand = grand.add(t);
            rows.add(r);
        }
        Map<String, Object> total = new LinkedHashMap<>();
        total.put(firstColumn, "合计");
        for (int i = 0; i < 12; i++) {
            total.put((i + 1) + "月", monthlyTotals[i].setScale(3, RoundingMode.HALF_UP));
        }
        total.put("合计金额", grand.setScale(3, RoundingMode.HALF_UP));
        rows.add(total);
        return rows;
    }

    /**
     * 现有库存报表 → Excel 行（含合计行）。
     *
     * <p>{@code keyword} 与页面搜索框口径一致：产品编码 / 名称 / 供应商，大小写不敏感的子串匹配。
     * 后端做过滤而非前端传已过滤数据，保证「页面看到什么就导出什么」且不受分页截断影响。
     *
     * @param dataObj {@code DataGridView.getData()}，实际为 {@code List<Map<String,Object>>}
     */
    public static List<Map<String, Object>> inventoryRows(Object dataObj, String keyword) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase();
        List<Map<String, Object>> rows = new ArrayList<>();
        BigDecimal totalNumber = BigDecimal.ZERO;
        BigDecimal totalValue = BigDecimal.ZERO;
        int idx = 1;
        for (Object o : asList(dataObj)) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<?, ?> m = (Map<?, ?>) o;
            String code = str(m.get("productcode"));
            String name = str(m.get("goodsname"));
            String provider = str(m.get("providername"));
            if (!kw.isEmpty() && !(code.toLowerCase().contains(kw)
                    || name.toLowerCase().contains(kw)
                    || provider.toLowerCase().contains(kw))) {
                continue;
            }
            BigDecimal number = dec(m.get("number"));
            BigDecimal price = dec(m.get("price"));
            BigDecimal danger = dec(m.get("dangerNum"));
            BigDecimal value = dec(m.get("stockValue")).setScale(2, RoundingMode.HALF_UP);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("序号", idx++);
            r.put("产品编码", code);
            r.put("备品备件名称", name);
            r.put("规格型号", str(m.get("size")));
            r.put("单位", str(m.get("goodspackage")));
            r.put("库存数量", number.setScale(4, RoundingMode.HALF_UP));
            r.put("单价(¥)", price.setScale(4, RoundingMode.HALF_UP));
            r.put("库存金额(¥)", value);
            r.put("供应商", provider);
            r.put("安全库存", m.get("dangerNum") == null ? "" : danger.stripTrailingZeros().toPlainString());
            r.put("库存状态", statusOf(number, danger));
            rows.add(r);
            totalNumber = totalNumber.add(number);
            totalValue = totalValue.add(value);
        }
        Map<String, Object> total = new LinkedHashMap<>();
        total.put("序号", "合计");
        total.put("产品编码", "");
        total.put("备品备件名称", "");
        total.put("规格型号", "");
        total.put("单位", "");
        total.put("库存数量", totalNumber.setScale(4, RoundingMode.HALF_UP));
        total.put("单价(¥)", "");
        total.put("库存金额(¥)", totalValue.setScale(2, RoundingMode.HALF_UP));
        total.put("供应商", "");
        total.put("安全库存", "");
        total.put("库存状态", "");
        rows.add(total);
        return rows;
    }

    /** 与页面标签逻辑一致：0 → 缺货；≤ 安全库存（安全库存 &gt; 0 时）→ 低库存；否则正常。 */
    private static String statusOf(BigDecimal number, BigDecimal danger) {
        if (number.signum() == 0) {
            return "缺货";
        }
        if (danger.signum() > 0 && number.compareTo(danger) <= 0) {
            return "低库存";
        }
        return "正常";
    }

    private static List<?> asList(Object o) {
        return o instanceof List ? (List<?>) o : Collections.emptyList();
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 兼容 BigDecimal / Number / 字符串，空值与非数值一律按 0 处理（与报表出参兜底一致）。 */
    private static BigDecimal dec(Object o) {
        if (o == null) {
            return BigDecimal.ZERO;
        }
        if (o instanceof BigDecimal) {
            return (BigDecimal) o;
        }
        if (o instanceof Number) {
            return BigDecimal.valueOf(((Number) o).doubleValue());
        }
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }
}
