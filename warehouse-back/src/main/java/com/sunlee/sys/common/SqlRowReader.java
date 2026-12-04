package com.sunlee.sys.common;

import java.math.BigDecimal;
import java.util.Map;

/**
 * {@code resultType=map} 查询结果的取值工具（v1.8.33）。
 *
 * <p><b>为什么需要它</b>：JDBC 列标签的大小写在驱动/版本间并不稳定
 * （历史教训：{@code goodsId} 与 {@code goodsid} 两种形态都出现过），
 * 直接 {@code row.get("goodsid")} 可能<b>静默取到 null</b> ——
 * 在"统计已退数量"这类场景里，null 会被当成 0，进而导致净额冲销<b>多冲</b>，
 * 而商品总数不变，恒等式① 根本查不出来。
 *
 * <p>取值策略：先精确命中，未命中再按 {@code equalsIgnoreCase} 兜底扫描。
 *
 * <p><b>v1.8.47 迁包（批次 3 / M1 高-2）</b>：原位于 {@code com.sunlee.bus.support}。
 * 本类是纯 JDK 的通用取值工具（无任何业务/域依赖），与 {@link BizAssert} 一并迁入
 * {@code sys.common} 横切工具层，配合打破 {@code sys → bus.support} 的包环依赖。
 */
public final class SqlRowReader {

    private SqlRowReader() {
    }

    /**
     * 大小写不敏感地取<b>原始值</b>（不做类型转换）；缺失返回 {@code null}。
     *
     * <p>v1.8.35 收敛：等价于历史上散落在 ReportController / GoodsServiceImpl /
     * StockFlowServiceImpl / TransferServiceImpl 四处的私有 {@code columnValue} 通用取值，
     * 现已统一到此单一实现源，调用方自行做类型转型（如 {@code (Number) get(...)}）。
     */
    public static Object get(Map<String, Object> row, String key) {
        return lookup(row, key);
    }

    /** 大小写不敏感地取字符串；缺失返回 {@code null} */
    public static String string(Map<String, Object> row, String key) {
        Object v = lookup(row, key);
        return v == null ? null : v.toString();
    }

    /**
     * 大小写不敏感地取金额/数量；缺失或空串返回 {@link BigDecimal#ZERO}。
     *
     * <p>经 {@code toString()} 转换而非强制转型：驱动可能返回
     * {@code BigDecimal} / {@code Double} / {@code Long} 中的任意一种，
     * 转型会抛 {@code ClassCastException}，而 {@code new BigDecimal(String)} 对三者都安全。
     */
    public static BigDecimal decimal(Map<String, Object> row, String key) {
        return decimalOf(lookup(row, key));
    }

    // ===================== 值级转换（v1.8.52 / E-02 收敛） =====================
    //
    // 背景：值级转换曾在四个类里各写一套（GoodsServiceImpl.toDecimal/toInteger/toLong、
    // StockFlowServiceImpl.toDecimal/toInteger、ProviderServiceImpl.toLong、
    // GoodsStatsSupport.intValue），共 7 个私有方法，且语义互相矛盾：
    //
    //   ① NULL 处置不一致：一处的 toDecimal 返回 null，另一处返回 ZERO；
    //   ② 数值分支不一致：其中两处走 ((Number) v).doubleValue() 中转 ——
    //      对 Long/BigInteger 这类大整数会**丢精度**（double 仅 15~17 位有效数字），
    //      而 decimal(12,6) 列的场景下这种丢失是静默的。
    //
    // 现统一到本类，全部采用「toString() → new BigDecimal(String)」路线：
    // 对 BigDecimal 原样保精度，对 Long/BigInteger 精确无损，对 Double/Float
    // 取最短可逆表示（与 BigDecimal.valueOf(double) 等价，且 Float 反而更准）。
    //
    // NULL 语义由调用方显式选择：decimalOf/integerOf/longOf 返回零值，
    // decimalOrNull/integerOrNull 返回 null（供「无数据」与「值为 0」需要区分的场景）。
    // =========================================================================

    /**
     * 值级转 {@link BigDecimal}；{@code null} / 空串 / 解析失败一律返回
     * {@link BigDecimal#ZERO}。
     *
     * <p>与 {@code ReportBuildSupport.decimalOf}（v1.8.51 / ARC-02）为同一实现——
     * 后者已改为委托本方法，不再是第二份副本。
     */
    public static BigDecimal decimalOf(Object v) {
        if (v instanceof BigDecimal bd) {
            return bd;
        }
        if (v == null) {
            return BigDecimal.ZERO;
        }
        String s = v.toString().trim();
        if (s.isEmpty()) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    /**
     * 值级转 {@link BigDecimal}，{@code null} 保留为 {@code null}（不折叠成 0）。
     *
     * <p>用于必须区分「该行没有这个值」与「该值确实是 0」的场景；
     * 若折叠成 0 会把「无数据」误算进汇总。
     */
    public static BigDecimal decimalOrNull(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof BigDecimal bd) {
            return bd;
        }
        String s = v.toString().trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 值级转 {@link Integer}；{@code null} 保留为 {@code null}，非法值返回 {@code null}。 */
    public static Integer integerOrNull(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.valueOf(v.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 值级转 {@code int}；{@code null} / 非法值返回 0。 */
    public static int integerOf(Object v) {
        Integer i = integerOrNull(v);
        return i == null ? 0 : i;
    }

    /**
     * 值级转 {@code long}；{@code null} / 非法值返回 0。
     *
     * <p>专门服务 {@code COUNT(*)} 一类结果——驱动可能返回
     * {@code Long} / {@code BigInteger}，也可能是 {@code null}。
     */
    public static long longOf(Object v) {
        if (v == null) {
            return 0L;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(v.toString().trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static Object lookup(Map<String, Object> row, String key) {
        if (row == null || key == null) {
            return null;
        }
        Object v = row.get(key);
        if (v != null) {
            return v;
        }
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }
}
