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
 * 部门结存库存（{@code bus_stock}）—— 按「商品 × 部门(客户)」维度的真实结存账。
 *
 * <p><b>设计定位</b>：本系统原采用「全局单一库存」模型，库存只存在于 {@code bus_goods.number}
 * （公司总量），部门间调拨（{@code bus_transfer}）因而只能登记台账、不能真实移动库存。
 * 本表是引入「部门级库存」后的<strong>唯一真实结存数据源</strong>，用于支撑
 * <b>真实库存调拨</b>：审核执行时从调出部门实时扣减、向调入部门实时增加。</ *
 *
 * <p><b>不变量（关键）</b>：
 * <ul>
 *   <li>{@code bus_goods.number} 仍是「公司总量」；部门间调拨是公司内部 custody 转移，
 *       不改变公司总量，因此调拨<strong>不修改</strong> {@code bus_goods.number}。</li>
 *   <li>任意时刻 {@code SUM(bus_stock.number) == bus_goods.number} 在初始灌数后靠
 *       「调拨为零和移库」维持；入库/出库等仍只改全局库存的模块属于后续双写迁移范围。</li>
 *   <li>「总库(中心仓)」为特殊部门（{@code bus_customer.id = 999999}），初始灌数时承载全部
 *       全局库存；调拨可从总库下拨到部门、部门间互转、或退回总库。</li>
 * </ul>
 *
 * <p><b>并发安全</b>：扣减走 {@code UPDATE ... WHERE number >= #{number}} 原子守卫，
 * 天然修正「盘点期间库存变动」类超额调拨——审核执行那一刻若实时余额不足则整单回滚。
 *
 * @author sunlee
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_stock")
public class BusStock implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 商品ID（bus_goods.id）
     */
    private Integer goodsId;

    /**
     * 部门(客户)ID（bus_customer.id）；999999 为「总库(中心仓)」保留值
     */
    private Integer customerId;

    /**
     * 该部门该商品的结存数量（NOT NULL DEFAULT 0）
     */
    private BigDecimal number;
}
