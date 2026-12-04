package com.sunlee.sys.cache;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CacheTxSupport 事务一致性断言（v1.8.51 · CON-04 / CON-06）。
 *
 * <p>手工驱动 Spring 事务同步，不依赖 Spring 上下文与数据库：
 * 「提交前不写、提交后写、回滚后不残留」三条语义必须同时成立。
 */
class CacheTxSupportTest {

    private final Map<String, Object> cache = new HashMap<>();

    @AfterEach
    void clearTx() {
        TransactionSynchronizationManager.clear();
    }

    private void beginTx() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private void commitTx() {
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
        }
        TransactionSynchronizationManager.clear();
    }

    @Test
    @DisplayName("★ CON-04：事务内 put 必须延迟到 afterCommit，提交前不得可见")
    void putIsDeferredUntilCommit() {
        beginTx();
        CacheTxSupport.putAfterCommit(cache, "goods:1", "NEW");
        assertFalse(cache.containsKey("goods:1"), "提交前就写入缓存 = 事务回滚后残留幽灵实体");
        commitTx();
        assertEquals("NEW", cache.get("goods:1"));
    }

    @Test
    @DisplayName("★ CON-04：事务回滚（只走 afterCompletion）时 put 不落缓存")
    void putDoesNotSurviveRollback() {
        beginTx();
        CacheTxSupport.putAfterCommit(cache, "dept:2", "NEW");
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
        TransactionSynchronizationManager.clear();
        assertFalse(cache.containsKey("dept:2"), "回滚后缓存不得残留未提交实体");
    }

    @Test
    @DisplayName("★ CON-06：事务内 evict 延迟到提交；回滚时不白清缓存")
    void evictIsDeferredUntilCommit() {
        cache.put("customer:3", "OLD");
        beginTx();
        CacheTxSupport.evictAfterCommit(cache, "customer:3");
        assertEquals("OLD", cache.get("customer:3"), "提交前不得提前失效");
        commitTx();
        assertFalse(cache.containsKey("customer:3"));
    }

    @Test
    @DisplayName("★ CON-06：批量 evict 在提交前快照键列表，回调执行时不会漏失效")
    void batchEvictSnapshotsKeys() {
        cache.put("customer:4", "A");
        cache.put("customer:5", "B");
        beginTx();
        CacheTxSupport.evictAfterCommit(cache, java.util.Arrays.asList("customer:4", "customer:5"));
        assertTrue(cache.containsKey("customer:4"));
        commitTx();
        assertFalse(cache.containsKey("customer:4"));
        assertFalse(cache.containsKey("customer:5"));
    }

    @Test
    @DisplayName("无真实事务时退化为立即执行（防御性兜底，不吞掉失效动作）")
    void noTransactionFallsBackToImmediate() {
        CacheTxSupport.putAfterCommit(cache, "k", "v");
        assertEquals("v", cache.get("k"));
        CacheTxSupport.evictAfterCommit(cache, "k");
        assertFalse(cache.containsKey("k"));
    }

    @Test
    @DisplayName("只有同步、无真实事务时不得登记回调（双判定）")
    void synchronizationWithoutRealTxIsImmediate() {
        TransactionSynchronizationManager.initSynchronization();
        assertFalse(CacheTxSupport.inActiveTransaction());
        CacheTxSupport.putAfterCommit(cache, "k", "v");
        assertEquals("v", cache.get("k"), "若误登记 afterCommit 回调，缓存将永远不写入");
    }
}
