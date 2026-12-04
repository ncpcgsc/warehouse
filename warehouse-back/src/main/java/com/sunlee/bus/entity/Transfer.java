package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sunlee.bus.enums.TransferStatusEnum;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 库存调拨单主表（{@code bus_transfer}）—— 部门间备件<strong>真实移库</strong>。
 *
 * <p><b>业务语义</b>：调拨现基于部门结存表 {@code bus_stock} 做<strong>真实库存移库</strong>——
 * 审核执行时从调出部门实时扣减、向调入部门实时增加（零和移库、并发安全）。
 * 该动作是公司内部 custody 转移，<strong>不改变公司总量</strong> {@code bus_goods.number}。
 *
 * <p><b>状态</b>：见 {@link TransferStatusEnum}（0 待审核 → 1 已执行 / 2 已驳回）。
 *
 * <p><b>并发约定</b>：状态流转一律通过 {@code TransferMapper#claimExecute} /
 * {@code claimReject} 的 {@code UPDATE ... WHERE id=? AND status=?} 原子抢占实现，
 * 禁止"先查后改"，否则会出现重复审核。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_transfer")
public class Transfer implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 调出部门（bus_customer.id）
     */
    private Integer fromcustomerid;

    /**
     * 调入部门（bus_customer.id）
     */
    private Integer tocustomerid;

    /**
     * 申请人姓名
     */
    private String applyuser;

    /**
     * 申请时间
     */
    private Date applytime;

    /**
     * 状态：0待审核 1已执行 2已驳回，见 {@link TransferStatusEnum}
     */
    private Integer status;

    /**
     * 审核人（库管员）
     */
    private String operateperson;

    /**
     * 审核时间
     */
    private Date confirmtime;

    /**
     * 驳回原因
     */
    private String rejectreason;

    /**
     * 备注
     */
    private String remark;

    /**
     * 调出部门名称（查询时填充，非表字段）
     */
    @TableField(exist = false)
    private String fromcustomername;

    /**
     * 调入部门名称（查询时填充，非表字段）
     */
    @TableField(exist = false)
    private String tocustomername;

    /**
     * 明细（新增时随主表提交 / 详情查询时填充）。
     *
     * <p><b>必须标注 {@code @TableField(exist = false)}</b>：该字段在 {@code bus_transfer} 表中
     * 不存在对应列，若不标注，MyBatis-Plus 会把它当作真实列拼进 INSERT/SELECT 语句导致 SQL 报错。
     * 此处与 {@link com.sunlee.bus.entity.Requisition#getItems()} 的既有写法保持一致。
     */
    @TableField(exist = false)
    private List<TransferItem> items;
}
