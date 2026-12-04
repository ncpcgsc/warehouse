package com.sunlee.bus.vo;

import lombok.Data;

/**
 * A-01 第二批：库存快照管理页（{@code /inventorySnapshot/loadAll}）查询条件载体。
 *
 * <p>该端点历史上使用 5 个散参数而非 VO；page/limit 仍由 Controller 夹紧后单独传入，
 * 本 VO 只承载 snapshotDate / month / keyword 三个查询条件。
 */
@Data
public class InventorySnapshotVo {

    private String snapshotDate;
    private String month;
    private String keyword;
}
