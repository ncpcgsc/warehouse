package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.sunlee.bus.enums.StocktakingStatusEnum;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 库存盘点单主表（{@code bus_stocktaking}）—— 账实核对流程。
 *
 * <p><b>业务语义</b>：盘点是本系统中<strong>唯一会真实调整全局库存</strong>的功能。
 * 流程为：新建（对全部商品做账面数量快照）→ 录入实盘数量 → 提交 →
 * 库管员审核（按 {@code 盈亏差额 = 实盘 - 账面} 逐个商品原子调账）。
 *
 * <p><b>状态</b>：见 {@link StocktakingStatusEnum}
 * （0 草稿 → 1 待审核 → 2 已审核(已调账)，或 0/1 → 3 已作废）。
 *
 * <p><b>并发约定</b>：状态流转一律通过 {@code StocktakingMapper#claimSubmit} /
 * {@code claimAudit} / {@code claimVoid} 的 {@code UPDATE ... WHERE id=? AND status=?}
 * 原子抢占实现，尤其 {@code claimAudit} 必须原子，否则并发双审核会导致库存重复调账。
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_stocktaking")
public class Stocktaking implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 盘点名称（如"2026年9月月度盘点"）
     */
    private String title;

    /**
     * 盘点人姓名
     */
    private String stockuser;

    /**
     * 盘点时间（<b>建单时刻</b>，不再被提交动作覆盖）
     *
     * <p>盘点期间变动窗口的<b>左端</b>：该时刻完成的账面快照写入各明细的
     * {@code booknumber}，此后的库存变动才需要作为"期间净变动"另行补偿。
     *
     * <p>历史行为说明：v1.4.7 之前 {@code claimSubmit} 会把本字段覆盖为提交时刻，
     * 导致建单时间永久丢失、窗口左端缺失。现已拆分为 {@code stocktime}（建单）+
     * {@link #submittime}（提交）两个字段。
     */
    private Date stocktime;

    /**
     * 实盘数冻结（提交）时刻 —— 盘点期间变动窗口的<b>右端</b>。
     *
     * <p>为什么以"提交"为界：提交前明细处于草稿、实盘数可反复修改，提交后
     * {@code updateRealNumber} 即拒绝写入（仅草稿可录入），实盘数自此固定。
     * 换句话说，提交时刻之后发生的库存变动都不应再影响本次盘点的盈亏判定。
     *
     * <p>为 null 时的兼容回退：v1.4.7 之前提交的老单本字段为空，此时退回使用
     * {@code stocktime}（老单的 stocktime 恰是被覆盖后的提交时刻，语义正好吻合），
     * 不因升级导致历史单据无法审核。
     */
    private Date submittime;

    /**
     * 状态：0草稿 1待审核 2已审核(已调账) 3已作废，见 {@link StocktakingStatusEnum}
     */
    private Integer status;

    /**
     * 审核/作废人（库管员）
     */
    private String operateperson;

    /**
     * 审核/作废时间
     */
    private Date confirmtime;

    /**
     * 备注
     */
    private String remark;

    /**
     * 明细（详情查询时填充）。
     *
     * <p><b>必须标注 {@code @TableField(exist = false)}</b>：该字段在 {@code bus_stocktaking} 表中
     * 不存在对应列，若不标注，MyBatis-Plus 会把它当作真实列拼进 INSERT/SELECT 语句导致 SQL 报错。
     * 此处与 {@link com.sunlee.bus.entity.Requisition#getItems()} 的既有写法保持一致。
     */
    @TableField(exist = false)
    private List<StocktakingItem> items;
}
