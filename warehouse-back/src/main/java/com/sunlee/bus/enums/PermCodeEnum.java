package com.sunlee.bus.enums;

import lombok.Getter;

/**
 * 业务权限码枚举（对应 {@code sys_permission.percode}）
 *
 * <p>用途：统一"库管员/审核人"这类跨模块复用的权限判定常量，
 * 消除各 Service 中散落的 {@code private static final String PERM_XXX = "..."}。
 *
 * <p><b>注意</b>：{@code percode} 在库中可能同时存在于菜单行与权限行，
 * 判定时只查 {@code id} 列即可（见 {@code PrivilegeSupport}）。
 */
@Getter
public enum PermCodeEnum {

    /** 调拨审核执行权限（库管员） */
    TRANSFER_EXECUTE("transfer:execute"),

    /** 出库申请确认权限（库管员） */
    REQUISITION_CONFIRM("requisition:confirm"),

    /** 盘点审核调账权限（库管员） */
    STOCKTAKING_ADJUST("stocktaking:adjust"),
    ;

    /** 权限码 */
    private final String code;

    PermCodeEnum(String code) {
        this.code = code;
    }
}
