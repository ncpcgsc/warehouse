package com.sunlee.bus.enums;

import lombok.Getter;

/**
 * 业务模块枚举（对应 {@code bus_operation_log.module}）
 *
 * <p>用途：统一操作日志的模块名称，消除各 Service 中散落的硬编码字符串
 * （原 {@code TransferServiceImpl} / {@code StocktakingServiceImpl} / {@code RequisitionServiceImpl}
 * 各写了一份 {@code opLog.setModule("库存调拨"/"库存盘点"/"出库申请")}）。
 *
 * @see com.sunlee.bus.entity.OperationLog
 */
@Getter
public enum BizModuleEnum {

    /** 库存调拨：部门间备件真实移库（基于 bus_stock 部门结存，零和转移） */
    TRANSFER("库存调拨"),

    /** 库存盘点：手工发起的账实核对单据流（建单 → 录入 → 提交 → 审核调账） */
    STOCKTAKING("库存盘点"),

    /**
     * 月度盘存（v1.8.6 已随模块下线移除本枚举常量）。
     *
     * <p><b>历史说明</b>：v1.6.1~v1.8.5 期间本枚举用于把月度盘存的操作日志与
     * 「库存盘点」区分开；模块下线后<b>存量日志行仍保留</b> module='月度盘存'
     * 字符串（bus_operation_log 存的是字符串值，不依赖枚举），按模块审计仍可查。
     * 不要为存量日志恢复本常量——常量仅用于「写」，历史值是「读」。
     */

    /** 出库申请：部门领用/出库申请确认 */
    REQUISITION("出库申请"),
    ;

    /** 写入 bus_operation_log.module 的模块名 */
    private final String module;

    BizModuleEnum(String module) {
        this.module = module;
    }
}
