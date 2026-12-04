package com.sunlee.bus.enums;

import lombok.Getter;

import java.util.Arrays;
import java.util.Objects;

/**
 * 调拨单状态枚举（对应 {@code bus_transfer.status}）
 *
 * <p>状态流转：
 * <pre>
 *   0 待审核 ──审核执行──&gt; 1 已执行（终态）
 *           └─驳回──────&gt; 2 已驳回（终态）
 * </pre>
 *
 * <p><b>业务语义说明</b>：调拨现基于部门结存表 {@code bus_stock} 做<strong>真实库存移库</strong>——
 * 审核执行时从调出部门实时扣减、向调入部门实时增加（零和移库、并发安全）。
 * 该动作是公司内部 custody 转移，<strong>不改变公司总量</strong> {@code bus_goods.number}，
 * 故与「全局单一库存」模型自洽；仅当调出方实时余额不足时整单回滚，可修正后重审。
 *
 * @see com.sunlee.bus.entity.Transfer
 */
@Getter
public enum TransferStatusEnum {

    /** 待审核：已发起，等待库管员处理 */
    PENDING(0, "待审核"),

    /** 已执行：库管员审核通过，台账登记完成 */
    EXECUTED(1, "已执行"),

    /** 已驳回：库管员驳回，需填写驳回原因 */
    REJECTED(2, "已驳回"),
    ;

    /** 数据库存储值 */
    private final Integer code;

    /** 前端展示文案 */
    private final String desc;

    TransferStatusEnum(Integer code, String desc) {
        this.code = code;
        this.desc = desc;
    }

    /**
     * 按数据库存储值解析枚举；未命中时返回 {@code null}（不做静默兜底，由调用方决定如何处理脏数据）。
     *
     * @param code 数据库状态值，可为 null
     * @return 对应枚举，未命中返回 null
     */
    public static TransferStatusEnum of(Integer code) {
        if (code == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(e -> Objects.equals(e.code, code))
                .findFirst()
                .orElse(null);
    }

    /**
     * 解析枚举，未命中时抛业务异常——用于"状态必须是已知值"的强校验场景。
     *
     * @param code 数据库状态值
     * @return 对应枚举
     * @throws com.sunlee.sys.exception.BusinessException 状态值非法
     */
    public static TransferStatusEnum require(Integer code) {
        TransferStatusEnum status = of(code);
        if (status == null) {
            throw new com.sunlee.sys.exception.BusinessException("非法的调拨单状态：" + code);
        }
        return status;
    }

    /**
     * 按展示文案解析枚举（用于前端下拉/表格筛选的文本反查）。
     *
     * @param desc 状态文案
     * @return 对应枚举，未命中返回 null
     */
    public static TransferStatusEnum ofDesc(String desc) {
        if (desc == null) {
            return null;
        }
        return Arrays.stream(values())
                .filter(e -> e.desc.equals(desc))
                .findFirst()
                .orElse(null);
    }

    /** 是否为待审核状态 */
    public boolean isPending() {
        return this == PENDING;
    }

    /** 是否为终态（已执行 / 已驳回，不可再流转） */
    public boolean isFinal() {
        return this == EXECUTED || this == REJECTED;
    }

    /**
     * 判断给定状态值是否等于本枚举。
     *
     * <p><b>约定</b>：本系统 {@code bus_*} 表大量字段为 {@code int DEFAULT NULL}，
     * Java 侧为 {@code Integer}，直接与 {@code int} 比较或算术运算会触发拆箱 NPE
     * （项目历史缺陷的高频来源）。此处统一用 {@link Objects#equals} 做常量前置比较。
     *
     * @param code 数据库状态值，可为 null
     * @return 相等返回 true
     */
    public boolean matches(Integer code) {
        return Objects.equals(this.code, code);
    }
}
