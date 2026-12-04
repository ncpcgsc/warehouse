package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Date;

/**
 * <p>
 * InnoDB free: 9216 kB
 * </p>
 *
 * @author sunlee
 * @since 2026-05-01
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_salesback")
public class OutboundReturn implements Serializable {

    private static final long serialVersionUID=1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private Integer customerid;

    private String paytype;

    /** 退库时间；DB 列名 salesbacktime（保持兼容历史数据） */
    @TableField("salesbacktime")
    private Date outboundReturnTime;

    private BigDecimal salebackprice;

    private String operateperson;

    private BigDecimal number;

    private String remark;

    private Integer goodsid;

    /** 来源出库单ID（bus_sales.id，v1.7.3 起为 CK 编码字符串） */
    private String salesid;

    @TableLogic
    private Integer isdelete;

    /**
     * 退货回仓仓位（{@code bus_stock.customer_id} 维度，即 {@code bus_customer.id}；总库=999999）。
     *
     * <p><b>与出库对称</b>：出库指定发货仓位后，退货应退回<b>原发货仓位</b>，
     * 否则会出现"从 A 部门扣的货、退到了 B 部门"，部门结存被逐步转移而无人察觉。
     *
     * <p><b>取值语义</b>：{@code NULL} = 退回中心仓（历史行为）；
     * 指定值 = 严格回加该仓位（不做级联，回加方向不存在"放不下"的问题）。
     */
    private Integer deptid;

    /**
     * 客户姓名
     */
    @TableField(exist = false)
    private String customername;

    /**
     * 回仓仓位名称（非持久化，列表展示用）
     */
    @TableField(exist = false)
    private String deptname;

    /**
     * 商品名称
     */
    @TableField(exist = false)
    private String goodsname;

    /**
     * 商品规格
     */
    @TableField(exist = false)
    private String size;

}
