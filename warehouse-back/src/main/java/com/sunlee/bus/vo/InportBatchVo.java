package com.sunlee.bus.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

/**
 * 多商品入库批次提交体（v1.8.9）。
 *
 * <p>同一供应商一次性入库多种商品：供应商/付款方式/入库时间/备注整单一份，
 * 商品明细逐行填写（商品、数量、入库价）。后端在同一事务内逐行落
 * {@code bus_inport}（每行一张 RK 单），行间共享 {@code batchno} 批次号。
 */
@Data
public class InportBatchVo {

    /** 供应商（整单共用，必填） */
    private Integer providerid;

    /** 付款方式（整单共用，空则取 PayTypeConst.DEFAULT） */
    private String paytype;

    /** 入库时间（整单共用，空则取当前时间） */
    private Date inporttime;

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

        /** 入库单价（可为空；不得为负，0 表示赠品） */
        private BigDecimal inportprice;

        /** 行级备注（为空则用整单备注） */
        private String remark;
    }
}
