package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sunlee.bus.support.GoodsInfoAware;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 出库申请单明细（{@code bus_requisition_item}）。
 *
 * <p>实现 {@link GoodsInfoAware} 契约后，可由
 * {@link com.sunlee.bus.support.GoodsBatchSupport#fillGoodsInfo(java.util.List)}
 * 批量回填商品名称/编码/规格。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_requisition_item")
public class RequisitionItem implements Serializable, GoodsInfoAware<RequisitionItem> {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private Integer requisitionid;

    private Integer goodsid;

    private BigDecimal number;

    private BigDecimal saleprice;

    private String remark;

    @TableField(exist = false)
    private String goodsname;

    @TableField(exist = false)
    private String size;

    @TableField(exist = false)
    private String productcode;

}
