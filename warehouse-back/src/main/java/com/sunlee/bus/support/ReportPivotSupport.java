package com.sunlee.bus.support;

import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.SqlRowReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报表透视结构构建（B1 / God class 拆分第一批，2026-12-15）。
 *
 * <p>自 {@link ReportBuildSupport#buildPivotResult} 原样提取：「明细行(含 year/month)
 * → 主体 × 12 个月」透视结构。行为逐字不变：累加仍走 BigDecimal、舍入表达式仍为
 * {@code Math.round(v*1000)/1000.0} 等，日志文案与非法月份跳过规则原样保留。
 *
 * <p>{@code ReportBuildSupport.buildPivotResult} 保留签名并薄委托到本类。
 */
@Slf4j
public final class ReportPivotSupport {

    private ReportPivotSupport() {
    }

    /**
     * 将明细行(含 year/month)透视成「主体 × 12 个月」结构，便于前端渲染年度/月度报表。
     */
    public static Map<String, Object> buildPivotResult(List<Map<String, Object>> detail, String nameKey, String year, String month) {
        Map<String, Map<String, Object>> partyMap = new LinkedHashMap<>();
        // ARC-02（v1.8.51）：金额/数量累加从 double 改为 BigDecimal。
        // 注意：输出仍沿用原有 Math.round(v*1000)/1000.0 等表达式（对 BigDecimal.doubleValue()
        // 求值），以保证既有报表数字口径不漂移 —— 本改动只消除「累加过程中的浮点误差」与
        // 「聚合列为 NULL/字符串时的 NPE/CCE」，不改变舍入规则与返回类型。
        BigDecimal grandTotal = BigDecimal.ZERO;
        for (Map<String, Object> row : detail) {
            Object nameObj = SqlRowReader.get(row, nameKey);
            // 防御 name 为 null 时 String.valueOf 生成 "null" 分类
            String name = nameObj != null ? String.valueOf(nameObj) : "";
            if (name.isEmpty()) {
                continue;
            }
            BigDecimal amount = SqlRowReader.decimalOf(SqlRowReader.get(row, "totalAmount"));
            BigDecimal qty = SqlRowReader.decimalOf(SqlRowReader.get(row, "totalNumber"));
            long orderCnt = SqlRowReader.decimalOf(SqlRowReader.get(row, "orderCount")).longValue();
            // month 可能来自 DATE_FORMAT(返回 String) 或 MONTH()(返回 Number)，统一健壮解析
            Object monthObj = SqlRowReader.get(row, "month");
            int m;
            if (monthObj instanceof Number) {
                m = ((Number) monthObj).intValue();
            } else {
                try {
                    m = Integer.parseInt(String.valueOf(monthObj).trim());
                } catch (Exception e) {
                    m = 0;
                }
            }
            // v1.5.3: 非法/解析失败的月份不再静默计入 1 月（报表错账且难察觉）——跳过该行并留痕
            if (m < 1 || m > 12) {
                log.warn("月度透视发现非法月份值：{}，该行已跳过", monthObj);
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> party = (Map<String, Object>) partyMap.get(name);
            if (party == null) {
                party = new LinkedHashMap<>();
                party.put("name", name);
                BigDecimal[] zeroMonths = new BigDecimal[12];
                java.util.Arrays.fill(zeroMonths, BigDecimal.ZERO);
                party.put("monthly", zeroMonths);
                party.put("totalNumber", BigDecimal.ZERO);
                party.put("totalAmount", BigDecimal.ZERO);
                party.put("orderCount", 0L);
                partyMap.put(name, party);
            }
            // 局部变量累计，减少 Map 反复 get/put 与 Number 拆装箱（全程精确十进制累加）
            BigDecimal[] monthly = (BigDecimal[]) party.get("monthly");
            monthly[m - 1] = monthly[m - 1].add(amount);
            BigDecimal totalNumber = ((BigDecimal) party.get("totalNumber")).add(qty);
            BigDecimal totalAmount = ((BigDecimal) party.get("totalAmount")).add(amount);
            long orderCount = ((Number) party.get("orderCount")).longValue() + orderCnt;
            party.put("totalNumber", totalNumber);
            party.put("totalAmount", totalAmount);
            party.put("orderCount", orderCount);
            grandTotal = grandTotal.add(amount);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> party : partyMap.values()) {
            BigDecimal[] monthly = (BigDecimal[]) party.get("monthly");
            List<Double> monthlyList = new ArrayList<>();
            // v1.6.0: 入库/出库金额 3 位小数、库存金额 2 位、数量 4 位小数
            // ARC-02：累加走 BigDecimal，舍入表达式与修复前完全一致（对 doubleValue 求值）
            for (BigDecimal v : monthly) monthlyList.add(Math.round(v.doubleValue() * 1000.0) / 1000.0);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("name", party.get("name"));
            r.put("monthly", monthlyList);
            r.put("totalNumber", Math.round(((BigDecimal) party.get("totalNumber")).doubleValue() * 10000.0) / 10000.0);
            r.put("totalAmount", Math.round(((BigDecimal) party.get("totalAmount")).doubleValue() * 1000.0) / 1000.0);
            r.put("orderCount", party.get("orderCount"));
            rows.add(r);
        }
        // 按年度总金额降序
        rows.sort((a, b) -> Double.compare(((Number) b.get("totalAmount")).doubleValue(), ((Number) a.get("totalAmount")).doubleValue()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("year", year);
        result.put("month", month);
        result.put("rows", rows);
        result.put("totalAmount", Math.round(grandTotal.doubleValue() * 1000.0) / 1000.0);
        return result;
    }
}
