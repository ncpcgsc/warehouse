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

    /**
     * 商品档案价（v1.8.75 / P3-2 语义标注）。
     *
     * <p><b>现场该列全为 NULL</b>，且自 v1.8.58 起「默认单价 / 库存金额」的权威口径已改为
     * <b>有效入库单的加权平均价</b> {@code Σ(inportprice × number) / Σ(number)}，
     * 无有效入库单时才回落本字段（见 {@code com.sunlee.bus.support.PriceResolver}）。
     *
     * <p><b>因此不要把本字段当作权威价格直接读取</b>：v1.8.60 之前有 4 处路径直接回落本字段，
     * 导致单价退化为空或 0、金额列恒为 0（详见 {@code PriceResolver} 类注释）。
     * 需要默认单价时一律调用 {@code PriceResolver}，不要自行 {@code getPrice()} 兜底。
     *
     * <p>本字段是否仍有业务用途待确认（见项目记忆「待业务确认」）；在结论明确前保留列与读写，
     * 不做物理删除。
     */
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
