package com.sunlee.bus.enums;

import lombok.Getter;

import java.util.Arrays;
import java.util.Objects;

/**
 * 盘点单状态枚举（对应 {@code bus_stocktaking.status}）
 *
 * <p>状态流转：
 * <pre>
 *   0 草稿 ──提交──&gt; 1 待审核 ──审核（按盈亏调账）──&gt; 2 已审核（终态）
 *     │                │
 *     └────作废────────┘──&gt; 3 已作废（终态，不调整库存）
 * </pre>
 *
 * <p><b>业务语义说明</b>：盘点是本系统中<strong>唯一会真实调整全局库存</strong>的账实核对流程。
 * 建单时对全部商品（<b>含 0 库存商品</b>，因此能发现盘盈）做账面数量快照 {@code booknumber}，
 * 录入实盘数 {@code realnumber} 后提交，库管员审核时按 {@code diff = real - book} 原子调账。
 *
 * @see com.sunlee.bus.entity.Stocktaking
 */
@Getter
public enum StocktakingStatusEnum {

    /** 草稿：建单后已完成账面快照，正在录入实盘数量 */
    DRAFT(0, "草稿"),

    /** 待审核：全部明细已录入实盘数并提交，等待库管员审核调账 */
    SUBMITTED(1, "待审核"),

    /** 已审核：审核通过且盈亏已调账（终态，不可再作废/删除） */
    AUDITED(2, "已审核"),

    /** 已作废：放弃本次盘点，不调整库存（终态） */
    VOID(3, "已作废"),
    ;

    /** 数据库存储值 */
    private final Integer code;

    /** 前端展示文案 */
    private final String desc;

    StocktakingStatusEnum(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    /**
     * 按数据库存储值解析枚举；未命中时返回 {@code null}。
     *
     * @param code 数据库状态值，可为 null
     * @return 对应枚举，未命中返回 null
     */
    public static StocktakingStatusEnum of(Integer code) {
        if (code == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(e -> Objects.equals(e.code, code))
                .findFirst()
                .orElse(null);
    }

    /**
     * 解析枚举，未命中时抛业务异常。
     *
     * @param code 数据库状态值
     * @return 对应枚举
     * @throws com.sunlee.sys.exception.BusinessException 状态值非法
     */
    public static StocktakingStatusEnum require(Integer code) {
        StocktakingStatusEnum status = of(code);
        if (status == null) {
            throw new com.sunlee.sys.exception.BusinessException("非法的盘点单状态：" + code);
        }
        return status;
    }

    /**
     * 按展示文案解析枚举。
     *
     * @param desc 状态文案
     * @return 对应枚举，未命中返回 null
     */
    public static StocktakingStatusEnum ofDesc(String desc) {
        if (desc == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(e -> e.desc.equals(desc))
                .findFirst()
                .orElse(null);
    }

    /** 是否为草稿状态（仅此状态允许录入实盘数与删除） */
    public boolean isDraft() {
        return this == DRAFT;
    }

    /** 是否为待审核状态（仅此状态允许审核调账；此状态仍可作废） */
    public boolean isSubmitted() {
        return this == SUBMITTED;
    }

    /**
     * 是否允许作废：仅草稿与待审核可作废。
     *
     * <p>已审核(2)的单据已完成调账，作废会导致账面与流水对不上，因此禁止；
     * 如需修正应新建一次盘点（见设计指南"复盘"章节）。
     */
    public boolean canVoid() {
        return this == DRAFT || this == SUBMITTED;
    }

    /** 是否为终态 */
    public boolean isFinal() {
        return this == AUDITED || this == VOID;
    }

    /**
     * 判断给定状态值是否等于本枚举（常量前置比较，避免 Integer 拆箱 NPE）。
     *
     * @param code 数据库状态值，可为 null
     * @return 相等返回 true
     */
    public boolean matches(Integer code) {
        return Objects.equals(this.code, code);
    }
}
