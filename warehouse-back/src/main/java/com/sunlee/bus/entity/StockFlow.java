package com.sunlee.bus.entity;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.util.Date;

/**
 * 库存变动流水账（{@code bus_stock_flow}）—— 全局库存 {@code bus_goods.number} 的账本。
 *
 * <p><b>存在意义</b>：本系统此前<b>没有任何库存流水表</b>，只保存各商品的当前余额
 * （{@code bus_goods.number}）与部门分布（{@code bus_stock.number}）。
 * 这带来两个无法回避的问题：
 * <ul>
 *   <li><b>盘点期间变动无法区分</b>：盘点按 {@code 实盘 − 建单快照} 调账，
 *       而建单到实盘冻结之间发生的正常入库/出库会被当成盘盈盘亏二次入账
 *       （详见 {@code StocktakingServiceImpl#auditStocktaking}）；</li>
 *   <li><b>余额异常无法追溯</b>：库存对不上时，没有账本可以回答"这 60 件是哪一笔业务动的"。</li>
 * </ul>
 * 本表即为弥补此缺口的最小账本：只记"谁在什么时刻动了多少"，不冗余业务明细
 * （明细仍由各自的业务单据承载，通过 {@link #sourceNo} 关联）。
 *
 * <p><b>写入约定</b>：全部由 {@code GoodsServiceImpl#adjustStock} 在<b>同一事务内</b>
 * 写入，业务模块无需、也不应各自埋点。任何绕过 {@code adjustStock} 直接
 * {@code UPDATE bus_goods SET number=...} 的写法都会让账本出现缺口。
 *
 * <p><b>不变量</b>：对任一商品，{@code 当前余额 == 初始余额 + SUM(change_number)}。
 * 该式可用于账实核对，也是识别"绕过 adjustStock 改库存"的探针。
 *
 * @see StockChangeTypeEnum 变动类型与期间变动排除规则
 * @author sunlee
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_stock_flow")
public class StockFlow implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 商品ID（{@code bus_goods.id}）
     */
    private Integer goodsId;

    /**
     * 变动类型码，取值见 {@link StockChangeTypeEnum#getCode()}
     */
    private String changeType;

    /**
     * 变动数量（带符号：正为增加、负为减少）
     */
    private BigDecimal changeNumber;

    /**
     * 本次变动后的余额 {@code bus_goods.number}。
     *
     * <p>不存变动前余额：可由 {@code afterNumber − changeNumber} 推出，
     * 少一列可降低每笔出入库的写入放大。
     */
    private BigDecimal afterNumber;

    /**
     * 来源单号或单据ID，用于把流水回溯到具体业务单据（如"出库单 1024"）
     */
    private String sourceNo;

    /**
     * 操作人姓名
     */
    private String operateperson;

    /**
     * 变动时刻 —— 盘点期间变动窗口判定的唯一时间基准
     */
    private Date operatetime;

    /**
     * 备注
     */
    private String remark;
}
