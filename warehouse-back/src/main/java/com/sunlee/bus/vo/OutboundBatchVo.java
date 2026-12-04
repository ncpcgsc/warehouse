package com.sunlee.bus.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 批量出库（多商品出库）批次提交体（v1.8.10）。
 *
 * <p>同一领用部门一次性出库多种商品：领用部门/发货仓位/付款方式/出库时间/备注整单一份，
 * 商品明细逐行填写（商品、数量、出库价）。后端在同一事务内逐行落
 * {@code bus_sales}（每行一张 CK 单，逐行复用既有校验 + adjustStock 扣减），
 * 行间共享 {@code batchno} 批次号。
 *
 * <p><b>发货仓位口径</b>：{@code deptid} 为空 = 自动分配（中心仓优先级联，历史行为）；
 * 指定 = 严格从该仓位扣减、不足整批报错（与单条出库 save 同口径）。
 */
@Data
public class OutboundBatchVo {

    /** 领用部门（整单共用，必填；save 内校验存在性） */
    private Integer customerid;

    /** 发货仓位（整单共用，可空 = 自动分配：中心仓优先级联） */
    private Integer deptid;

    /** 付款方式（整单共用，空则取 PayTypeConst.DEFAULT） */
    private String paytype;

    /** 出库时间（整单共用，空则取当前时间） */
    private Date salestime;

    /** 整单备注（写入每行的 remark，行级备注可覆盖） */
    private String remark;

    /** 商品明细（1~100 行） */
    private List<Item> items;

    @Data
    public static class Item {

        /** 商品 ID（必填，商品必须存在） */
        private Integer goodsid;

        /** 数量（必填，&gt;0） */
        private BigDecimal number;

        /** 出库单价（可空：v1.8.58 起取加权平均入库价兜底，无入库单时回落商品档案价；不得为负） */
        private BigDecimal saleprice;

        /** 行级备注（为空则用整单备注） */
        private String remark;
    }
}
