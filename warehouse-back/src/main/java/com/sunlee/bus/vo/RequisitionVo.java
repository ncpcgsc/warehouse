package com.sunlee.bus.vo;

import com.sunlee.bus.entity.Requisition;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.util.Date;

/**
 * 出库申请单查询条件
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class RequisitionVo extends Requisition {

    private Integer page = 1;

    private Integer limit = 10;

    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private Date startTime;

    @DateTimeFormat(pattern = "yyyy-MM-dd")
    private Date endTime;

}
