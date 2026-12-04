package com.sunlee.bus.service.impl;

import com.sunlee.bus.mapper.InventorySnapshotMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * C-04 方案决策实测（红线 67）：在<b>真实提交路径</b>上验证
 * 「afterCommit 内经 MyBatis mapper 调 RELEASE_LOCK」是否命中持有 GET_LOCK 的同一连接。
 *
 * <p>与「手动 triggerAfterCommit」不同，这里用 {@link TransactionTemplate} 真实开启并提交事务，
 * Spring 在 processCommit 中于连接归还<b>之前</b>触发 afterCommit —— 与生产路径完全一致。
 *
 * <p>实测三证据：① 加/解锁的 CONNECTION_ID 相同；② RELEASE_LOCK 返回 1；
 * ③ 另一连接立即 GET_LOCK 同名成功（锁确实已释放）。任一失败 ⇒ afterCommit 方案不可行，
 * 必须改用 DB 唯一约束兜底。
 *
 * <p>零副作用：只操作命名锁（用完释放），不写任何业务表；连 warehouse_test（物理隔离）。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("C-04 时序探针：afterCommit 释放命名锁的连接归属")
class C04TimingProbeTest {

    @Autowired private PlatformTransactionManager txManager;
    @Autowired private InventorySnapshotMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @Test
    @DisplayName("★ 探针：afterCommit 中 RELEASE_LOCK 复用同一连接并成功释放")
    void afterCommitReleasesOnSameConnection() {
        String schema = jdbc.queryForObject("SELECT DATABASE()", String.class);
        assertFalse("warehouse".equalsIgnoreCase(schema), "探针连到生产库，拒绝执行");

        String lock = "c04_timing_probe_" + System.nanoTime();
        AtomicLong lockConn = new AtomicLong(-1);
        AtomicLong releaseConn = new AtomicLong(-1);
        AtomicReference<Integer> released = new AtomicReference<>(-1);

        TransactionTemplate tt = new TransactionTemplate(txManager);
        tt.execute(status -> {
            Integer got = mapper.trySnapshotLock(lock);
            assertEquals(1, got, "前置：必须先拿到命名锁");
            lockConn.set(jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    releaseConn.set(jdbc.queryForObject("SELECT CONNECTION_ID()", Long.class));
                    released.set(mapper.releaseSnapshotLock(lock));
                }
            });
            return null;
        });   // ← 真实提交，触发 afterCommit

        assertEquals(lockConn.get(), releaseConn.get(),
                "afterCommit 必须复用持有 GET_LOCK 的同一连接；实际 lock=" + lockConn.get()
                        + " release=" + releaseConn.get());
        assertEquals(1, released.get(),
                "afterCommit 中 RELEASE_LOCK 必须返回 1；实际=" + released.get());

        // 另一连接立即抢同名锁：能拿到 ⇒ 锁确实已释放（对照「早于 COMMIT 释放」的窗口实验）
        Integer reget = jdbc.queryForObject("SELECT GET_LOCK(?, 1)", Integer.class, lock);
        assertEquals(1, reget, "锁应已被释放，另一连接须能立即拿到");
        jdbc.execute("SELECT RELEASE_LOCK('" + lock + "')");
    }
}
