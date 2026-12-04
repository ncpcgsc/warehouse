package com.sunlee.bus.mapper;

import com.sunlee.bus.entity.Customer;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * <p>
 * InnoDB free: 9216 kB Mapper 接口
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
public interface CustomerMapper extends BaseMapper<Customer> {

    /**
     * 统计某部门（customer_id）在部门结存表 {@code bus_stock} 中的非零结存行数。
     *
     * <p>删除部门前校验：结存行是"该部门实际持有多少库存"的唯一依据，
     * 部门被删而结存行残留会变成永远无人可查的孤儿库存（账实不符）。
     *
     * @param customerid 部门ID（总库=999999）
     * @return 非零结存行数
     */
    @Select("SELECT COUNT(*) FROM bus_stock WHERE customer_id = #{customerid} AND number <> 0")
    long countNonZeroStockByCustomerId(@Param("customerid") Integer customerid);

    /**
     * 统计引用某部门的出库申请单数量。
     */
    @Select("SELECT COUNT(*) FROM bus_requisition WHERE customerid = #{customerid}")
    long countRequisitionByCustomerId(@Param("customerid") Integer customerid);

    /**
     * 统计涉及某部门的调拨单数量（作为调出方或调入方）。
     */
    @Select("SELECT COUNT(*) FROM bus_transfer "
            + "WHERE fromcustomerid = #{customerid} OR tocustomerid = #{customerid}")
    long countTransferByCustomerId(@Param("customerid") Integer customerid);

    /**
     * 统计引用某部门的<b>全部历史单据</b>（出库单 + 退库单，含已软删行）。
     *
     * <p>v1.8.20 BUG-04(P2)：bus_customer 无 isdelete 列，部门删除是<b>物理 DELETE</b>，
     * 而单据是 @TableLogic 逻辑删。此前守卫只校验「未软删」的出库流水，于是：
     * 部门被物理删后，那些<b>已被业务员软删</b>的 bus_sales / bus_salesback 行
     * customerid 指向一个不存在的部门——LEFT JOIN 得到空部门名，形成悬空引用。
     * 界面上因为软删行不显示而无感，但任何回溯/审计/数据修复都会踩到它。
     *
     * <p>部门改为逻辑删需要加列 + 迁移三处双写，属于结构性变更；本版先以
     * 「存在历史单据即拒绝删除」堵住悬空，行为保守且无需 schema 变更。
     *
     * @param customerid 部门ID
     * @return 历史单据条数（含软删）
     */
    @Select("SELECT (SELECT COUNT(*) FROM bus_sales WHERE customerid = #{customerid} OR deptid = #{customerid})"
            + " + (SELECT COUNT(*) FROM bus_salesback WHERE customerid = #{customerid})")
    long countHistoryDocByCustomerId(@Param("customerid") Integer customerid);
}
