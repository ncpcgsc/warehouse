package com.sunlee.bus.entity;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;

/**
 * 库存盘点单明细（{@code bus_stocktaking_item}）。
 *
 * <p><b>三个数量字段的含义</b>：
 * <ul>
 *   <li>{@code booknumber} —— 建单瞬间对 {@code bus_goods.number} 拍下的<strong>账面快照</strong>，
 *       建单后永不修改。有了它，审核时的差额才不受"建单到审核期间库存变动"的干扰。</li>
 *   <li>{@code realnumber} —— 盘点人录入的<strong>实盘数量</strong>，{@code null} 表示该行尚未录入。</li>
 *   <li>{@code diffnumber} —— 审核时计算的<strong>盈亏数量</strong>
 *       {@code = realnumber - booknumber}，正数盘盈、负数盘亏，据此原子调整库存。</li>
 * </ul>
 *
 * <p><b>已知限制（后续优化项）</b>：当前 {@code diff = real - book} 未计入
 * "快照时刻到审核时刻之间已过账的库存变动" {@code period_delta}，
 * 若盘点期间发生出入库，调账后账面会与实盘不符。
 * 正确公式为 {@code adjust = real - (book + period_delta)}，详见《调拨与盘点管理设计指南》。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_stocktaking_item")
public class StocktakingItem implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 盘点单ID（bus_stocktaking.id）
     */
    private Integer stocktakingid;

    /**
     * 商品ID（bus_goods.id）
     */
    private Integer goodsid;

    /**
     * 商品编码快照
     */
    private String productcode;

    /**
     * 商品名称快照
     */
    private String goodsname;

    /**
     * 规格型号快照
     */
    private String size;

    /**
     * 账面数量（建单时快照）
     */
    private BigDecimal booknumber;

    /**
     * 实盘数量（盘点录入）
     */
    private BigDecimal realnumber;

    /**
     * 盈亏数量（审核时计算 实盘-账面）
     */
    private BigDecimal diffnumber;

    /**
     * 备注
     */
    private String remark;
}
