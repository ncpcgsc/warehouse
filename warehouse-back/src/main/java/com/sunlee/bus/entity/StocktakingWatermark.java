package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.io.Serializable;

/**
 * 盘点单流水水位（v1.7.3）——「盘点期间净变动」窗口的精确边界。
 *
 * <p><b>为什么需要这张表</b>：period_delta 原以秒级时间窗 {@code (stocktime, submittime]}
 * 从 {@code bus_stock_flow} 聚合，但 DATETIME 秒级精度无法区分同一秒内
 * "快照前 / 快照后"的先后——左开漏补偿、左闭重复补偿（v1.7.3 回归实测建单同秒
 * 入库 100 被多扣）。流水主键 id 由 InnoDB 自增分配、与提交先后一致，
 * 以 id 为边界即<b>精确无歧义</b>：
 * <ul>
 *   <li>{@code snapFlowId}：建单时（账面快照查询之前）打的 MAX(id) 水位，
 *       id 更大的流水必然不在 booknumber 快照里，属于"期间变动"；</li>
 *   <li>{@code submitFlowId}：提交（实盘冻结）时回填的 MAX(id) 水位，
 *       id 不大于它的变动都发生在实盘数确定之前，理应补偿。</li>
 * </ul>
 *
 * <p><b>兼容性</b>：水位表是 v1.7.3 新增，历史盘点单没有对应行——
 * 审核时回退为旧的时间窗算法（左开右闭），行为与升级前一致。
 */
@TableName("bus_stocktaking_watermark")
public class StocktakingWatermark implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 盘点单ID（主键，与 bus_stocktaking.id 一对一） */
    @TableId(value = "stocktakingid", type = IdType.INPUT)
    private Integer stocktakingid;

    /** 建单快照时刻的流水水位（建单前 MAX(bus_stock_flow.id)） */
    private Long snapFlowId;

    /** 提交时刻的流水水位（提交前 MAX(bus_stock_flow.id)，提交时回填；未提交为 null） */
    private Long submitFlowId;

    public Integer getStocktakingid() {
        return stocktakingid;
    }

    public void setStocktakingid(Integer stocktakingid) {
        this.stocktakingid = stocktakingid;
    }

    public Long getSnapFlowId() {
        return snapFlowId;
    }

    public void setSnapFlowId(Long snapFlowId) {
        this.snapFlowId = snapFlowId;
    }

    public Long getSubmitFlowId() {
        return submitFlowId;
    }

    public void setSubmitFlowId(Long submitFlowId) {
        this.submitFlowId = submitFlowId;
    }
}
