package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.Stocktaking;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

/**
 * 盘点单 Mapper（{@code bus_stocktaking}）。
 *
 * <p>除 MyBatis-Plus 通用 CRUD 外，只暴露三个"原子抢占"型状态流转 SQL
 * （{@link #claimSubmit} / {@link #claimAudit} / {@link #claimVoid}）。
 * <b>注意</b>：{@link #claimAudit} 必须原子——并发双审核会导致库存重复调账，
 * 调用约定见 {@link com.sunlee.bus.service.IStocktakingService}。
 *
 * @see com.sunlee.bus.enums.StocktakingStatusEnum
 */
public interface StocktakingMapper extends BaseMapper<Stocktaking> {

    /**
     * 原子抢占「提交」：仅当 status=0（草稿）时置为 1（待审核）。
     *
     * <p><b>v1.4.7 行为变更</b>：不再覆盖 {@code stocktime}（建单时刻），
     * 改为写 {@code submittime}（实盘数冻结时刻）。原因是盘点期间变动冲销需要
     * 一个稳定且语义唯一的"建单时刻"作为窗口左端 —— 原实现把建单时间冲掉后，
     * 窗口左端只能退化成提交时刻，导致"建单→提交"这段期间的变动被永久漏算，
     * 正常出入库会被当成盘盈盘亏二次入账。
     *
     * @param id         盘点单ID
     * @param stockuser  提交人（同时作为盘点人）
     * @param submittime 实盘数冻结时刻，写入 submittime 列
     */
    @Update("UPDATE bus_stocktaking SET status = 1, stockuser = #{stockuser}, submittime = #{submittime} " +
            "WHERE id = #{id} AND status = 0")
    int claimSubmit(@Param("id") Integer id,
                    @Param("stockuser") String stockuser,
                    @Param("submittime") Date submittime);

    /**
     * 原子抢占「审核」：仅当 status=1（待审核）时置为 2（已审核），
     * 防止并发双审核导致的库存重复调账。
     */
    @Update("UPDATE bus_stocktaking SET status = 2, operateperson = #{operateperson}, confirmtime = #{confirmtime} " +
            "WHERE id = #{id} AND status = 1")
    int claimAudit(@Param("id") Integer id,
                   @Param("operateperson") String operateperson,
                   @Param("confirmtime") Date confirmtime);

    /**
     * 原子抢占「作废」：仅当 status IN (0,1)（草稿/待审核）时置为 3。
     * 已审核(2)的单据已调过账，不允许作废。
     */
    @Update("UPDATE bus_stocktaking SET status = 3, operateperson = #{operateperson}, confirmtime = #{confirmtime} " +
            "WHERE id = #{id} AND status IN (0, 1)")
    int claimVoid(@Param("id") Integer id,
                  @Param("operateperson") String operateperson,
                  @Param("confirmtime") Date confirmtime);

    /**
     * 未盘明细按账面数量填充（v1.7.1：「实盘数量默认为账面数量」）。
     *
     * <p>仅填充 {@code realnumber IS NULL} 的明细（用户已手工录入的行保持不动），
     * 一条 SQL 完成全部默认值持久化 —— 服务层先校验草稿状态再调用，
     * 避免对已提交/已审核单据写实盘数。
     *
     * @param id 盘点单ID
     * @return 受影响行数（本次被默认填充的明细数）
     */
    @Update("UPDATE bus_stocktaking_item SET realnumber = booknumber " +
            "WHERE stocktakingid = #{id} AND realnumber IS NULL")
    int fillRealByBook(@Param("id") Integer id);

    /**
     * 原子抢占「删除」（v1.8.29）：仅当 status=0（草稿）时物理删除。
     *
     * <p>原实现 {@code getById} 校验草稿后 {@code removeById}，两步之间
     * {@link #claimSubmit} 可能已把单据推进到「待审核」，此时删单会与
     * 后续审核调账交错。改成一条带状态条件的 DELETE 后，
     * 抢占失败（返回 0）即不再级联删明细与水位行。
     *
     * <p>本表无 {@code @TableLogic}，删除为物理 DELETE。
     *
     * @param id 盘点单ID
     * @return 受影响行数（0 = 不存在 / 非草稿 / 已被并发删除）
     */
    @Delete("DELETE FROM bus_stocktaking WHERE id = #{id} AND status = 0")
    int claimDelete(@Param("id") Integer id);
}
