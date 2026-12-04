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
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`); (`goo
 * </p>
 *
 * @author sunlee
 * @since 2026-04-01
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_inport")
public class Inport implements Serializable {

    private static final long serialVersionUID=1L;

    /**
     * 单据ID（v1.7.3 改为业务编码：RK + yyyyMMddHHmmss + 秒内序号，如 RK20261004203608001）。
     * 由 {@code BusNoGenerator#next} 在落库前生成；历史数据仍为自增数字字符串。
     */
    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    private String paytype;

    private Date inporttime;

    private String operateperson;

    private BigDecimal number;

    private String remark;

    /** v1.8.9 多商品入库批次号（PC+时间戳+序号）；单商品入库/Excel 导入为 NULL */
    private String batchno;

    private BigDecimal inportprice;

    private Integer providerid;

    private Integer goodsid;

    @TableLogic
    private Integer isdelete;

    /**
     * 所属月份（v1.8.33 新增，{@code yyyyMM}，如 {@code 202604}）。
     *
     * <p><b>取值口径</b>：导入列优先，为空则由 {@link #inporttime} 自动推导
     * （推导逻辑见 {@code BizMonthUtils#resolve}）。
     *
     * <p><b>用途</b>：①「按月份导入」的分组口径 —— 导入前先清空<strong>本次涉及月份</strong>
     * 的全部入库单据（软删 + 净额冲销库存），再写入新数据，保证重复导入同一月份不会翻倍；
     * ②列表/报表的月份维度查询。
     *
     * <p><b>为什么与 inporttime 并存</b>：业务上存在「10 月补录 9 月账」的场景，
     * 此时单据时间与归属月份不一致；若只按时间推导，这类单据会被归到错误月份，
     * 进而在下一次"按月份导入"时被误清空。
     */
    @TableField("`month`")
    private String month;

    /**
     * 供应商姓名
     */
    @TableField(exist = false)
    private String providername;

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
