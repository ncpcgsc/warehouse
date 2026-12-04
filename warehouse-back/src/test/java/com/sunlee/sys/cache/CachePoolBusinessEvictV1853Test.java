package com.sunlee.sys.cache;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 / C-01：覆盖导入与选择性清库后的业务主数据缓存失效。
 *
 * <p><b>为什么不用真实 DB 事务</b>：这里要验证的是「失效动作相对 commit 的时序」，
 * 用 TransactionSynchronizationManager 手工模拟活跃事务并显式触发回调，
 * 比拉起 Spring 上下文更精确，也不触碰现场库（红线 64 夹具纪律）。
 */
class CachePoolBusinessEvictV1853Test {

    private final Map<String, Object> cache = CachePool.CACHE_CONTAINER;

    @AfterEach
    void cleanUp() {
        TransactionSynchronizationManager.clear();
        TransactionSynchronizationManager.setActualTransactionActive(false);
        cache.clear();
    }

    private void seed() {
        cache.put("goods:1", new Object());
        cache.put("goods:2", new Object());
        cache.put("customer:7", new Object());
        cache.put("provider:9", new Object());
        cache.put("dept:3", new Object());
        cache.put("user:5", new Object());
    }

    private void assertBusinessCleared() {
        assertFalse(cache.containsKey("goods:1"), "goods 前缀必须失效");
        assertFalse(cache.containsKey("goods:2"), "goods 前缀必须失效（不止一个键）");
        assertFalse(cache.containsKey("customer:7"), "customer 前缀必须失效");
        assertFalse(cache.containsKey("provider:9"), "provider 前缀必须失效");
    }

    private void assertSystemSideUntouched() {
        // 活性对照：如果实现退化成 cache.clear()，这两条会 FAIL —— 证明断言不是恒真。
        assertTrue(cache.containsKey("dept:3"), "sys 侧 dept 缓存不得被误伤");
        assertTrue(cache.containsKey("user:5"), "sys 侧 user 缓存不得被误伤");
    }

    @Test
    @DisplayName("无事务时立即失效，且只失效业务前缀")
    void evictsImmediatelyWithoutTransaction() {
        seed();
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        CachePool.evictBusinessAfterCommit();

        assertBusinessCleared();
        assertSystemSideUntouched();
    }

    @Test
    @DisplayName("活跃事务中延迟到 afterCommit，提交前缓存保持原值")
    void defersToAfterCommit() {
        seed();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertTrue(CacheTxSupport.inActiveTransaction(), "夹具必须真的处于活跃事务，否则本测试会假绿");

        CachePool.evictBusinessAfterCommit();

        assertTrue(cache.containsKey("goods:1"), "commit 之前不得提前失效（回滚时白清）");
        assertTrue(cache.containsKey("customer:7"), "commit 之前不得提前失效");

        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
        }

        assertBusinessCleared();
        assertSystemSideUntouched();
    }

    @Test
    @DisplayName("回滚路径不触发 afterCommit，缓存保持原值")
    void doesNotEvictOnRollback() {
        seed();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        CachePool.evictBusinessAfterCommit();
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }

        assertTrue(cache.containsKey("goods:1"), "回滚后缓存应与 DB 一起保持旧值");
        assertTrue(cache.containsKey("customer:7"), "回滚后缓存应与 DB 一起保持旧值");
        assertSystemSideUntouched();
    }

    @Test
    @DisplayName("键列表在登记时快照，之后新增的业务键不会被误删")
    void snapshotsKeysAtRegistration() {
        seed();
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);

        CachePool.evictBusinessAfterCommit();
        cache.put("goods:99", new Object());   // 模拟回调执行前并发回填的新键

        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
        }

        assertFalse(cache.containsKey("goods:1"), "登记时快照的键应被失效");
        assertTrue(cache.containsKey("goods:99"), "登记后新增的键不应被这次回调删掉");
        assertSystemSideUntouched();
    }
}
