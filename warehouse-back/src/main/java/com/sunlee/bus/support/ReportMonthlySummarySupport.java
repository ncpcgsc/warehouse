package com.sunlee.bus.support;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 月度汇总报表纯计算支撑（B1 / God class 拆分第一批，2026-12-15）。
 *
 * <p>自 {@link ReportQuerySupport#monthlySummary} 原样提取后半段「金额滚动累计 +
 * 期初行构造 + 合计行口径」的计算逻辑，不持有任何 mapper 依赖，便于单独做纯函数单测。
 * 金额口径逐字不变：采购/出库 3 位、库存 2 位、期初行仅一次。
 *
 * <p>{@code ReportQuerySupport#monthlySummary} 保留原签名与 mapper 查询，计算部分薄委托到本类。
 */
public final class ReportMonthlySummarySupport {

    private ReportMonthlySummarySupport() {
    }

    /**
     * 按「期初 + 四类月度金额」滚动累计，返回 {@code {data, totalPurchase, totalOutbound, totalInventory}}。
     *
     * @param year            年份过滤（null/空串表示不过滤展示范围，但累计仍涵盖全部月份）
     * @param openingAmount   期初金额（paytype='期初'）
     * @param purchaseMap     yyyy-MM → 入库金额（不含期初）
     * @param outboundMap     yyyy-MM → 出库金额
     * @param outportAmountMap yyyy-MM → 退供金额
     * @param returnAmountMap yyyy-MM → 退库金额
     */
    public static Map<String, Object> assemble(String year, BigDecimal openingAmount,
                                               Map<String, BigDecimal> purchaseMap,
                                               Map<String, BigDecimal> outboundMap,
                                               Map<String, BigDecimal> outportAmountMap,
                                               Map<String, BigDecimal> returnAmountMap) {
        // 月份并集（四类金额 map 的 key；v1.8.36 起指定年份时四类金额均按年过滤，
        // 跨年月份不再混入滚动累计，展示与累计口径一致）
        TreeSet<String> ymSet = new TreeSet<>();
        ymSet.addAll(purchaseMap.keySet());
        ymSet.addAll(outboundMap.keySet());
        ymSet.addAll(outportAmountMap.keySet());
        ymSet.addAll(returnAmountMap.keySet());

        // 逐月金额滚动：累计库存金额 = 期初 + Σ(入 − 出 − 退货 + 退库)
        List<Map<String, Object>> dataList = new ArrayList<>();
        BigDecimal totalPurchase = BigDecimal.ZERO, totalOutbound = BigDecimal.ZERO;
        BigDecimal invTotal = openingAmount; // 期初金额为滚动起点
        boolean openingRowAdded = false;
        for (String ym : ymSet) {
            BigDecimal delta = purchaseMap.getOrDefault(ym, BigDecimal.ZERO)
                    .subtract(outboundMap.getOrDefault(ym, BigDecimal.ZERO))
                    .subtract(outportAmountMap.getOrDefault(ym, BigDecimal.ZERO))
                    .add(returnAmountMap.getOrDefault(ym, BigDecimal.ZERO));
            invTotal = invTotal.add(delta);
            // 指定年份时仅展示该年月份；但累计需涵盖全部月份以保证连续
            if (year == null || year.isEmpty() || ym.startsWith(year + "-")) {
                // 期初行插在展示范围首行之前（仅一次）
                if (!openingRowAdded) {
                    dataList.add(buildOpeningRow(openingAmount));
                    openingRowAdded = true;
                }
                BigDecimal pa = purchaseMap.getOrDefault(ym, BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
                BigDecimal sa = outboundMap.getOrDefault(ym, BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
                totalPurchase = totalPurchase.add(pa);
                totalOutbound = totalOutbound.add(sa);
                Map<String, Object> item = new LinkedHashMap<>();
                String[] parts = ym.split("-");
                item.put("year", parts[0]);
                item.put("month", parts[1]);
                item.put("yearMonth", ym);
                item.put("purchaseAmount", pa.doubleValue());
                item.put("outboundAmount", sa.doubleValue());
                item.put("inventoryAmount", invTotal.setScale(2, RoundingMode.HALF_UP));
                dataList.add(item);
            }
        }
        // 该年仅有期初、无任何月度单据时也补期初行（避免期初金额凭空消失）
        if (!openingRowAdded && openingAmount.signum() != 0) {
            dataList.add(0, buildOpeningRow(openingAmount));
        }

        Map<String, Object> result = new HashMap<>();
        result.put("data", dataList);
        // 合计入库金额 = 期初 + Σ月度（与表格「合计」行口径一致）
        BigDecimal openingScaled = openingAmount.setScale(3, RoundingMode.HALF_UP);
        BigDecimal totalPurchaseFinal = (openingRowAdded || !dataList.isEmpty())
                ? totalPurchase.add(openingScaled) : totalPurchase;
        result.put("totalPurchase", totalPurchaseFinal.setScale(3, RoundingMode.HALF_UP).doubleValue());
        result.put("totalOutbound", totalOutbound.setScale(3, RoundingMode.HALF_UP).doubleValue());
        // 库存金额：展示范围内最后一个月的期末累计（无月度行时期初即期末）
        result.put("totalInventory",
                dataList.isEmpty() ? 0.0 : ((Number) dataList.get(dataList.size() - 1).get("inventoryAmount")).doubleValue());
        return result;
    }

    /**
     * 构造期初行（原方法内两处完全同构的构造块收敛至此）。
     *
     * <p>两处分别是「展示范围首行之前插入」与「全年仅有期初时补行」，字段与精度完全一致：
     * 采购金额 3 位、出库金额 3 位（恒 0）、库存金额 2 位、{@code opening=true}。
     */
    private static Map<String, Object> buildOpeningRow(BigDecimal openingAmount) {
        Map<String, Object> openingRow = new LinkedHashMap<>();
        openingRow.put("year", "期初");
        openingRow.put("month", "");
        openingRow.put("yearMonth", "期初");
        openingRow.put("purchaseAmount", openingAmount.setScale(3, RoundingMode.HALF_UP));
        openingRow.put("outboundAmount", BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP));
        openingRow.put("inventoryAmount", openingAmount.setScale(2, RoundingMode.HALF_UP));
        openingRow.put("opening", true);
        return openingRow;
    }
}
