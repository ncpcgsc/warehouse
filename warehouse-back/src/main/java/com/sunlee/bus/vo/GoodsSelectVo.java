package com.sunlee.bus.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 商品下拉选择专用精简视图对象（v1.7.5 性能优化新增）。
 *
 * <p><b>为什么需要</b>：{@code /goods/loadAllGoodsForSelect} 原先直接返回 {@code Goods} 实体全字段，
 * 实测 2775 个在售商品时响应体达 <b>1.05 MB</b>（每条约 380 字节，其中绝大部分是未使用字段的
 * 键名与 {@code null} 值，如 {@code "produceplace":null,"goodsimg":null,...}）。
 * 该接口被入库/出库/退库三个页面的下拉框调用，属高频读取路径。
 *
 * <p>前端（inport/outbound/outboundReturn 三处）实际只访问：
 * {@code id}、{@code goodsname}、{@code productcode}、{@code price}、{@code number}、
 * {@code providername}（另保留 {@code size}、{@code goodspackage} 供规格/单位展示）。
 * 故仅投影这些列，并用一次联表查询带回供应商名称（原有实现是「查商品 + 批量查供应商」两次往返）。
 *
 * <p>字段名与 {@code Goods} 保持一致，前端无需任何改动。
 *
 * <p>{@code @JsonInclude(NON_NULL)}：实测现场 2775 个在售商品的 {@code goodspackage} 全为 NULL，
 * 每个 {@code "goodspackage":null} 占 21 字节 —— 全量下发即为纯浪费。仅在<b>本 VO</b> 上关闭 null 输出，
 * 不触碰全局 Jackson 配置（避免影响其他接口的既有报文契约）。前端以属性访问方式使用这些字段，
 * 键缺失与值为 null 的表现一致（模板渲染均为空）。
 *
 * @author sunlee
 * @since 2026-10-07
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class GoodsSelectVo implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 商品ID（下拉的 value） */
    private Integer id;

    /** 商品名称（下拉的 label） */
    private String goodsname;

    /** 规格型号 */
    private String size;

    /** 包装单位 */
    private String goodspackage;

    /** 产品编码 */
    private String productcode;

    /** 商品单价 */
    private BigDecimal price;

    /** 当前库存数量（出库选货弹窗展示现有库存，见 v1.7.1） */
    private BigDecimal number;

    /** 供应商ID */
    private Integer providerid;

    /** 供应商名称（联表带回，避免二次查询） */
    private String providername;

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public String getGoodsname() {
        return goodsname;
    }

    public void setGoodsname(String goodsname) {
        this.goodsname = goodsname;
    }

    public String getSize() {
        return size;
    }

    public void setSize(String size) {
        this.size = size;
    }

    public String getGoodspackage() {
        return goodspackage;
    }

    public void setGoodspackage(String goodspackage) {
        this.goodspackage = goodspackage;
    }

    public String getProductcode() {
        return productcode;
    }

    public void setProductcode(String productcode) {
        this.productcode = productcode;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public BigDecimal getNumber() {
        return number;
    }

    public void setNumber(BigDecimal number) {
        this.number = number;
    }

    public Integer getProviderid() {
        return providerid;
    }

    public void setProviderid(Integer providerid) {
        this.providerid = providerid;
    }

    public String getProvidername() {
        return providername;
    }

    public void setProvidername(String providername) {
        this.providername = providername;
    }
}
