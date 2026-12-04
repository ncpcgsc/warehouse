package com.sunlee.bus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.util.Date;
import java.util.List;

/**
 * 出库申请单主表
 * status: 0=待确认 1=已出库 2=已驳回
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("bus_requisition")
public class Requisition implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    /**
     * 领用部门（bus_customer.id）
     */
    private Integer customerid;

    /**
     * 申请人姓名
     */
    private String applyuser;

    /**
     * 申请时间
     */
    private Date applytime;

    /**
     * 状态：0待确认 1已出库 2已驳回
     */
    private Integer status;

    /**
     * 确认/驳回人（库管员）
     */
    private String operateperson;

    /**
     * 确认/驳回时间
     */
    private Date confirmtime;

    /**
     * 驳回原因
     */
    private String rejectreason;

    private String remark;

    @TableField(exist = false)
    private String customername;

    @TableField(exist = false)
    private List<RequisitionItem> items;

}
