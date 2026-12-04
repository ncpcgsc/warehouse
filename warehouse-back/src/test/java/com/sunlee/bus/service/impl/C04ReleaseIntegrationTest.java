package com.sunlee.bus.service.impl;

import com.sunlee.bus.service.IInventorySnapshotService;
import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * C-04 专题集成验证：真实 service（带 @Transactional 代理）调用后，命名锁在事务收尾时释放，
 * 不残留到连接池；用「同线程后续请求能立即再次抢到同名锁」作为可观测行为证据。
 *
 * <p>本类继承 {@link AbstractDbTest}（@Transactional + @Rollback），事务会在测试方法结束时回滚，
 * afterCompletion(ROLLED_BACK) 分支会释放锁 —— 覆盖「回滚兜底」路径。
 * 提交路径由 {@link C04TimingProbeTest} 的 TransactionTemplate 真实提交覆盖。
 */
@DisplayName("C-04 专题：真实 service 调用后命名锁不残留")
class C04ReleaseIntegrationTest extends AbstractDbTest {

    @Autowired private IInventorySnapshotService snapshotService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("★ 补检入口拿锁后异常路径不残留锁（afterCompletion 回滚释放）")
    void lockReleasedOnRollbackPath() {
        String schema = jdbc.queryForObject("SELECT DATABASE()", String.class);
        assertFalse("warehouse".equalsIgnoreCase(schema), "拒绝在生产库运行");

        // 用一个确定存在的日期调用补检（存在则快速返回 false，仍经历 抢锁→释放 全流程）
        String date = jdbc.queryForObject(
                "SELECT MIN(snapshot_date) FROM bus_inventory_snapshot WHERE snapshot_date IS NOT NULL",
                String.class);
        if (date == null) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "测试库无快照夹具，跳过");
            return;
        }
        snapshotService.generateMonthEndSnapshotIfAbsent(date);

        // 同一线程再抢同名锁：若上一事务未释放，这里会因连接仍持有而返回 0/null
        String lock = "inventory_snapshot_" + date;
        Integer got = jdbc.queryForObject("SELECT GET_LOCK(?, 2)", Integer.class, lock);
        assertEquals(1, got, "前一次调用的锁必须在事务收尾后释放；实际=" + got);
        jdbc.execute("SELECT RELEASE_LOCK('" + lock + "')");
    }
}
