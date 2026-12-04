package com.sunlee.bus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.InventorySnapshot;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

public interface InventorySnapshotMapper extends BaseMapper<InventorySnapshot> {

    List<String> selectDistinctDates();

    /**
     * 按快照日期聚合的月度摘要（v1.8.21 管理页列表）。
     *
     * <p>v1.8.52 / Q-02：WHERE 由 {@code LEFT(snapshot_date,7) = month} 改为
     * sargable 半开区间 {@code [CONCAT(month,'-01'), DATE_ADD(..., INTERVAL 1 MONTH))}。
     * 原写法把索引列包进函数，使本表唯一可用的 idx_snapshot_date 失效，
     * 查询退化为全表扫 + 临时表 GROUP BY。
     *
     * <p>入参仍为 {@code yyyy-MM}，非法格式由 DB 侧 CAST 判定（与改造前一致：
     * 命中 0 行而非报错）。
     *
     * @param month 月份筛选（yyyy-MM，可空 = 全部）
     */
    List<Map<String, Object>> selectMonthSummaries(@Param("month") String month);

    /**
     * 删除指定日期的既有快照行，供「生成快照」实现同事务内先删后插，使生成动作幂等。
     *
     * @param snapshotDate 快照日期（yyyy-MM-dd）
     * @return 删除行数
     */
    int deleteBySnapshotDate(@Param("snapshotDate") String snapshotDate);

    void generateSnapshot(@Param("snapshotDate") String snapshotDate);

    /**
     * 尝试获取 MariaDB 命名锁（DB 级串行化），供「生成快照」实现并发幂等：
     * 手动触发与月底定时任务两个入口都在同一事务内先抢锁，同日期的并发生成被串行化，
     * 避免「T1 删 → T2 删 → T1 插 → T2 插」交错产生重复快照行。
     *
     * @param lockName 锁名（带快照日期，不同日期互不阻塞）
     * @return 1=拿到锁；0=15 秒超时未拿到；null=出错
     */
    @Select("SELECT GET_LOCK(#{lockName}, 15)")
    Integer trySnapshotLock(@Param("lockName") String lockName);

    /**
     * 显式统计某日期的快照行数（v1.8.6 补生成存在性判定）。
     *
     * <p><b>为什么不用 LambdaQueryWrapper#selectCount</b>：v1.8.6 首次部署时
     * 启动补检用 Wrapper 判定 2026-09-30「缺失」（该日实际有 2774 行），
     * 触发了一次无谓的先删后重建——Wrapper 在启动早期阶段的列名解析不可靠，
     * 统计类判定一律用显式 SQL，不做隐式解析。
     */
    @Select("SELECT COUNT(*) FROM bus_inventory_snapshot WHERE snapshot_date = #{snapshotDate}")
    long countBySnapshotDate(@Param("snapshotDate") String snapshotDate);

    /**
     * 释放命名锁，必须与 trySnapshotLock 成对（try/finally）调用——
     * 命名锁随连接持有，漏释放会让复用该连接的后续请求长期阻塞。
     */
    @Select("SELECT RELEASE_LOCK(#{lockName})")
    Integer releaseSnapshotLock(@Param("lockName") String lockName);
}
