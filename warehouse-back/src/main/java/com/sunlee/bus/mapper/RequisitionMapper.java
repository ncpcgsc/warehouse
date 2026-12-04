package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.Requisition;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

public interface RequisitionMapper extends BaseMapper<Requisition> {

    /**
     * 原子抢占「确认出库」：仅当 status=0 时将其置为 1。
     * 返回受影响行数（0 表示该单已被其它线程处理）。
     * 用 UPDATE ... WHERE status=0 取代「先 getById 读 status 再 updateById」的
     * check-then-act，彻底消除并发双确认导致的重复出库与库存多扣。
     */
    @Update("UPDATE bus_requisition SET status = 1, operateperson = #{operateperson}, confirmtime = #{confirmtime} " +
            "WHERE id = #{id} AND status = 0")
    int claimConfirm(@Param("id") Integer id,
                     @Param("operateperson") String operateperson,
                     @Param("confirmtime") Date confirmtime);

    /**
     * 原子抢占「驳回」：仅当 status=0 时将其置为 2。
     */
    @Update("UPDATE bus_requisition SET status = 2, operateperson = #{operateperson}, " +
            "rejectreason = #{rejectreason}, confirmtime = #{confirmtime} " +
            "WHERE id = #{id} AND status = 0")
    int claimReject(@Param("id") Integer id,
                    @Param("operateperson") String operateperson,
                    @Param("rejectreason") String rejectreason,
                    @Param("confirmtime") Date confirmtime);

    /**
     * 原子抢占「删除」（v1.8.29）：仅当 status IN (0,2)（待确认 / 已驳回）时物理删除。
     *
     * <p>原实现 {@code getById} 校验状态后 {@code removeById}，两步之间
     * {@link #claimConfirm} 可能已确认出库并扣减库存，导致
     * 「申请单已删、库存已扣」的账实不符。改成一条带状态条件的 DELETE 后，
     * 抢占失败（返回 0）即说明该单已被并发确认，不再级联删明细。
     *
     * <p>本表无 {@code @TableLogic}，删除为物理 DELETE。
     *
     * @param id 申请单ID
     * @return 受影响行数（0 = 不存在 / 已出库 / 已被并发删除）
     */
    @Delete("DELETE FROM bus_requisition WHERE id = #{id} AND status IN (0, 2)")
    int claimDelete(@Param("id") Integer id);
}
