package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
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
 * @since 2026-04-20
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_sales")
public class Outbound implements Serializable {

    private static final long serialVersionUID=1L;

    /**
     * 单据ID（v1.7.3 改为业务编码：CK + yyyyMMddHHmmss + 秒内序号，如 CK20261004203608001）。
     * 由 {@code BusNoGenerator#next} 在落库前生成；历史数据仍为自增数字字符串。
     */
    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    private Integer customerid;

    private String paytype;

    private Date salestime;

    private String operateperson;

    private BigDecimal number;

    private String remark;

    private BigDecimal saleprice;

    private Integer goodsid;

    @TableLogic
    private Integer isdelete;

    /**
     * 所属月份（v1.8.33 新增，{@code yyyyMM}，如 {@code 202604}）。
     *
     * <p><b>取值口径</b>：导入列优先，为空则由 {@link #salestime} 自动推导
     * （推导逻辑见 {@code BizMonthUtils#resolve}）。
     *
     * <p><b>用途</b>：①「按月份导入」的分组口径 —— 导入前先清空<strong>本次涉及月份</strong>
     * 的全部出库单据（软删 + 净额冲销库存），再写入新数据，保证重复导入同一月份不会翻倍；
     * ②列表/报表的月份维度查询。
     *
     * <p><b>冲销时的 deptid 同源要求</b>：清空该月份多张出库单时，冲销必须按单据各自的
     * {@link #deptid} 分组回加（v1.8.31 C-01 教训）—— 统一走「中心仓优先级联」会让
     * 原单指定仓位扣减的货被加回中心仓，部门结存永久少记而商品总数不变，恒等式① 查不出。
     */
    @TableField("`month`")
    private String month;

    /**
     * 发货仓位（{@code bus_stock.customer_id} 维度，即 {@code bus_customer.id}；总库=999999）。
     *
     * <p><b>为什么需要它</b>：出库在账面上是"公司层面"的减量，若不记录发货仓位，
     * 就回答不了"这批货是哪个部门发的"，部门成本核算无从谈起。
     *
     * <p><b>取值语义</b>：
     * <ul>
     *   <li>{@code NULL} —— 自动分配：扣减时中心仓优先，不足则按持有量级联其它仓位
     *       （历史行为，同时兼容升级前的老单据）；</li>
     *   <li>指定值 —— 严格从该仓位扣减，结存不足直接报错，
     *       保证账面真实反映发货部门，不做静默改换。</li>
     * </ul>
     */
    private Integer deptid;

    /**
     * 批量出库批次号（v1.8.10）：同一张批量出库单的多行明细共享
     * {@code CB + yyyyMMddHHmmss + 序号}；单条出库/导入/领料不写，保持 NULL。
     *
     * <p><b>与 {@link #batchNo}（FIFO 入库批次溯源，v1.8.0 起只读）严格区分</b>：
     * 两列语义无关、互不影响；本字段为 v1.8.10 新增列 {@code bus_sales.batchno}。
     */
    private String batchno;

    // ===================== v1.7.0 FIFO 批次拆分遗留字段（v1.8.0 起只读） =====================
    //
    // 说明：FIFO 批次分批出库已于 v1.8.0 移除，业务不再写入以下四列。
    // 它们保留在实体中，仅为让历史拆分单据的批次溯源信息仍能随列表接口返回，
    // 便于对账时回溯"这行当时消耗的是哪个入库批次、成本多少"。
    // 数据库中这四列与其数据同样保留（未做 DROP），新单据一律为 NULL。
    //
    // 读隔离：四个字段统一标注 insertStrategy/updateStrategy = NEVER，
    // 从 MyBatis-Plus 层面阻断写入 —— 无论上层代码是否误赋值，生成的 SQL 里都不会出现这四列。
    // 四列在库中均可空且默认 NULL，排除写入与写入 NULL 等价，故该加固不改变既有行为。

    /**
     * 出库批次（{@code bus_stock_batch.id}）。<b>v1.8.0 起不再写入</b>，仅历史数据有值。
     */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Integer batchId;

    /**
     * 批次号（冗余自 {@code bus_stock_batch.batch_no}）。<b>v1.8.0 起不再写入</b>，仅历史数据有值。
     */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String batchNo;

    /**
     * 批次成本价（该行实际消耗批次的入库单价）。<b>v1.8.0 起不再写入</b>，仅历史数据有值。
     *
     * <p>与 {@link #saleprice}（售价，取档案价）严格分工，历史行上两者不可混用。
     */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private BigDecimal costPrice;

    /**
     * 分组号：FIFO 拆行时同一次出库的多条明细共享同一值。<b>v1.8.0 起不再写入</b>，仅历史数据有值。
     *
     * <p>取消分批后"一行 = 一单"语义恢复，删除/改单均按单行处理，不再需要分组定位。
     */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String groupNo;

    /**
     * 客户名称
     */
    @TableField(exist = false)
    private String customername;

    /**
     * 发货仓位名称（非持久化，列表展示用）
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
