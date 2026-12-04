package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

@Data
@Accessors(chain = true)
@TableName("bus_inventory_snapshot")
public class InventorySnapshot implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private String snapshotDate;

    private Integer goodsid;

    private String productcode;

    private String goodsname;

    private String size;

    private String goodspackage;

    private BigDecimal stockQuantity;

    private BigDecimal price;

    private BigDecimal stockAmount;

    private String providername;

    private Date createTime;
}
