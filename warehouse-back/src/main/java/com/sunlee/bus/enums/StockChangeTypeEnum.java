package com.sunlee.bus.enums;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 库存变动类型（写入 {@code bus_stock_flow.change_type}）。
 *
 * <p><b>为什么需要这个枚举</b>：全局库存 {@code bus_goods.number} 的每一次变动
 * 都经由 {@code GoodsServiceImpl#adjustStock} 唯一收口，但该方法原本只拿到一个
 * 带符号的 {@code delta}，不知道"为什么变"。而盘点期间的变动冲销需要按类型过滤 ——
 * 只有能区分"正常业务变动"与"盘点自身的调账"，才能算出正确的期间净变动。
 *
 * <p><b>核心语义</b>：{@link #isPeriodDeltaExcluded()} 为 {@code true} 的类型
 * <b>不参与</b>盘点期间净变动的聚合。原因是盘点调账本身就是 {@code auditStocktaking}
 * 在审核时写入的，若把它算进"期间变动"，会形成自我引用（审核改一次账，
 * 下次聚合又把这次改动当成业务变动），导致反复重算。
 *
 * @author sunlee
 */
public enum StockChangeTypeEnum {

    /** 入库单 */
    INPORT("INPORT", "入库", false),

    /** 出库单（直接出库，非领料流程） */
    OUTBOUND("OUTBOUND", "出库", false),

    /** 领料出库（出库申请确认时生成的出库记录） */
    REQUISITION("REQUISITION", "领料出库", false),

    /** 退库（出库退回，加库存） */
    OUTBOUND_RETURN("OUTBOUND_RETURN", "退库", false),

    /** 退货出库（采购退货，减库存） */
    OUTPORT("OUTPORT", "退货出库", false),

    /** 盘点审核调账 —— 排除在期间净变动之外，见类注释 */
    STOCKTAKE("STOCKTAKE", "盘点调账", true),

    /**
     * 部门调拨（v1.8.66 / H-02）—— <b>仅用于部门仓位账 {@code bus_custody_flow}</b>。
     *
     * <p>调拨是仓位间的零和转移：公司总量不变，因此它<b>不写</b>全局流水
     * {@code bus_stock_flow}（全局变动量为 0 的事件在落库时跳过），
     * 只在仓位账上留下调出腿与调入腿两条记录。
     *
     * <p>{@code periodDeltaExcluded=false}：调拨不是「由盘点自身产生」的变动，
     * 不参与期间变动排除规则的语义；由于它本就不进全局流水，
     * 该标记对 {@link #periodDeltaExcludedCodes()} 的现有查询结果零影响。
     */
    TRANSFER("TRANSFER", "部门调拨", false),

    /** 其它/未标注来源的库存调整（如强制作废回滚） */
    OTHER("OTHER", "其它", false);

    private final String code;
    private final String desc;
    private final boolean periodDeltaExcluded;

    StockChangeTypeEnum(String code, String desc, boolean periodDeltaExcluded) {
        this.code = code;
        this.desc = desc;
        this.periodDeltaExcluded = periodDeltaExcluded;
    }

    public String getCode() {
        return code;
    }

    public String getDesc() {
        return desc;
    }

    /**
     * 是否排除在"盘点期间净变动"聚合之外。
     *
     * @return true 表示该类型的变动不计入盘点期间净变动（当前仅 {@link #STOCKTAKE}）
     */
    public boolean isPeriodDeltaExcluded() {
        return periodDeltaExcluded;
    }

    /**
     * 需要排除在期间变动聚合之外的类型码集合，供 SQL {@code change_type NOT IN (...)} 使用。
     *
     * <p>之所以做成集合而不是单值：后续若新增其它"由盘点自身产生"的变动类型
     * （如复盘调整），无需改动查询语句。
     */
    public static Set<String> periodDeltaExcludedCodes() {
        Set<String> set = new HashSet<>();
        for (StockChangeTypeEnum t : values()) {
            if (t.periodDeltaExcluded) {
                set.add(t.code);
            }
        }
        return Collections.unmodifiableSet(set);
    }

    /**
     * 由类型码反查枚举；未匹配返回 {@link #OTHER}（历史/外部写入的未知码不应导致异常）。
     */
    public static StockChangeTypeEnum of(String code) {
        return Arrays.stream(values())
                .filter(t -> t.code.equals(code))
                .findFirst()
                .orElse(OTHER);
    }
}
