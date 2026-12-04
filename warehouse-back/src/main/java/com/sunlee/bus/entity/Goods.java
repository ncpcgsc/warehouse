package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`)
 * </p>
 *
 * @author sunlee
 * @since 2026-03-20
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_goods")
@ToString
public class Goods implements Serializable {

    private static final long serialVersionUID=1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private String goodsname;

    private String produceplace;

    private String size;

    private String goodspackage;

    /**
     * 存放位置（材料库 / 闲置库 / 劳保库）。
     *
     * <p>2026-10-08 新增：此前该信息被塞在 {@code description}
     * （导入脚本 import_xlsx_2026.py 的注释：「产品单位/存放位置：bus_goods 无对应字段，
     * 记入 description」），现独立成列，由
     * {@code mysql/backfill_goods_location_2026.sql} 从导入源回填。
     */
    private String stocklocation;

    private String productcode;

    private String promitcode;

    private String description;

    private BigDecimal price;

    private BigDecimal number;

    private Integer dangernum;

    private String goodsimg;

    private Integer available;

    private String attribute;

    private Integer providerid;

    @TableField(exist = false)
    private String providername;

    private Integer categoryid;

    @TableLogic
    private Integer isdelete;

    @TableField(exist = false)
    private String categoryname;


}
