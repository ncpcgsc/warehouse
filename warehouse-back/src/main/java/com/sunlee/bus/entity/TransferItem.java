package com.sunlee.bus.entity;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sunlee.bus.support.GoodsInfoAware;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;

/**
 * 库存调拨单明细（{@code bus_transfer_item}）。
 *
 * <p>实现 {@link GoodsInfoAware} 契约后，可由
 * {@link com.sunlee.bus.support.GoodsBatchSupport#fillGoodsInfo(java.util.List)}
 * 批量回填商品名称/编码/规格，无需在本类或 Service 里重复写循环。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_transfer_item")
public class TransferItem implements Serializable, GoodsInfoAware<TransferItem> {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 调拨单ID（bus_transfer.id）
     */
    private Integer transferid;

    /**
     * 商品ID（bus_goods.id）
     */
    private Integer goodsid;

    /**
     * 调拨数量
     */
    private BigDecimal number;

    /**
     * 建单时调出部门的「部门结存(bus_stock)」余额快照。
     *
     * <p>用途：与盘点 {@code bus_stocktaking_item.booknumber} 对称——记录建单那一刻调出部门的真实结存，
     * 在审核执行时用于识别「建单→执行期间」的库存变动（由其它出入库业务引起），并写操作日志冲销记录，
     * 实现可追溯。该字段固定为建单时的值，不参与后续实时扣减；执行期仍按 {@code bus_stock} 实时余额做零和移库。
     */
    private BigDecimal bookstock;

    /**
     * 备注
     */
    private String remark;

    /**
     * 商品名称（查询时填充，非表字段）
     */
    @TableField(exist = false)
    private String goodsname;

    /**
     * 商品编码（查询时填充，非表字段）
     */
    @TableField(exist = false)
    private String productcode;

    /**
     * 规格型号（查询时填充，非表字段）
     */
    @TableField(exist = false)
    private String size;
}
