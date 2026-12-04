package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.Transfer;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

/**
 * 调拨单 Mapper（{@code bus_transfer}）。
 *
 * <p>除 MyBatis-Plus 通用 CRUD 外，只暴露两个"原子抢占"型状态流转 SQL
 * （{@link #claimExecute} / {@link #claimReject}）。调用约定见
 * {@link com.sunlee.bus.service.ITransferService}：状态流转禁止"先查后改"。
 *
 * @see com.sunlee.bus.enums.TransferStatusEnum
 */
public interface TransferMapper extends BaseMapper<Transfer> {

    /**
     * 原子抢占「审核执行」：仅当 status=0 时将其置为 1。
     * 返回受影响行数（0 表示该单已被其它线程处理），
     * 与 RequisitionMapper.claimConfirm 相同的并发防双审模式。
     */
    @Update("UPDATE bus_transfer SET status = 1, operateperson = #{operateperson}, confirmtime = #{confirmtime} " +
            "WHERE id = #{id} AND status = 0")
    int claimExecute(@Param("id") Integer id,
                     @Param("operateperson") String operateperson,
                     @Param("confirmtime") Date confirmtime);

    /**
     * 原子抢占「驳回」：仅当 status=0 时将其置为 2。
     */
    @Update("UPDATE bus_transfer SET status = 2, operateperson = #{operateperson}, " +
            "rejectreason = #{rejectreason}, confirmtime = #{confirmtime} " +
            "WHERE id = #{id} AND status = 0")
    int claimReject(@Param("id") Integer id,
                    @Param("operateperson") String operateperson,
                    @Param("rejectreason") String rejectreason,
                    @Param("confirmtime") Date confirmtime);

    /**
     * 原子抢占「删除」（v1.8.29）：仅当 status=0（待审核）时物理删除。
     *
     * <p>原实现是 {@code getById} 校验状态后 {@code removeById}，两步之间
     * 审核执行（{@link #claimExecute} 会真实移库）可能提交，导致
     * 「单据已删、库存已按调拨调整」的账实不符。改成一条带状态条件的
     * DELETE 后，抢占失败（返回 0）即说明该单已被并发处理，不再级联删明细。
     *
     * <p>本表无 {@code @TableLogic}，删除为物理 DELETE。
     *
     * @param id 调拨单ID
     * @return 受影响行数（0 = 不存在 / 已执行 / 已驳回 / 已被并发删除）
     */
    @Delete("DELETE FROM bus_transfer WHERE id = #{id} AND status = 0")
    int claimDelete(@Param("id") Integer id);
}
