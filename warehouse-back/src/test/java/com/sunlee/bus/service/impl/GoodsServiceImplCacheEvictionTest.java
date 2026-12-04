package com.sunlee.bus.service.impl;

import com.sunlee.sys.cache.CachePool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * C3（v1.8.48）：商品缓存失效必须推迟到事务提交后。
 *
 * <p><b>被守护的缺陷形态</b>：原实现在库存 UPDATE 成功后立即
 * {@code CachePool.CACHE_CONTAINER.remove("goods:"+id)}，若同事务后续记账/结存同步失败
 * 触发回滚 —— DB 回到旧值而缓存已被清。此时并发 {@code getById} 把旧值回填缓存，
 * 但「清空→回填」窗口内还可能被更早的并发请求以 UPDATE 后的中间值回填，
 * 回滚结束后缓存与 DB 不一致，且不一致会一直保留到下一次恰好失效。
 *
 * <p>修正语义：
 * <ul>
 *   <li>有事务 → 只登记 {@code afterCommit} 回调，提交后才失效；回滚则缓存零动作
 *       （DB 没变，缓存旧值本来就正确）；</li>
 *   <li>无事务 → 立即失效（防御性兜底，正常业务链路必在事务内）。</li>
 * </ul>
 *
 * <p>纯逻辑测试：不加载 Spring 上下文、不连数据库 —— 直接驱动
 * {@link GoodsServiceImpl#invalidateGoodsCacheAfterCommit} 的事务同步语义。
 */
class GoodsServiceImplCacheEvictionTest {

    private static final Integer GID = 999001;
    private static final String KEY = "goods:" + GID;

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
        CachePool.CACHE_CONTAINER.remove(KEY);
    }

    /** v1.8.51 / CON-04：真实事务必须同时开启同步并置 actualTransactionActive。 */
    private static void beginRealTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    @Test
    @DisplayName("无事务上下文：立即失效（防御性兜底路径）")
    void evictsImmediatelyWithoutTransaction() {
        CachePool.CACHE_CONTAINER.put(KEY, "STALE");
        GoodsServiceImpl.invalidateGoodsCacheAfterCommit(GID);
        assertNull(CachePool.CACHE_CONTAINER.get(KEY),
                "无事务同步时必须立即失效，否则缓存永久陈旧");
    }

    @Test
    @DisplayName("★ CON-04：只有同步、无真实事务时不得登记永不触发的回调，必须立即失效")
    void synchronizationWithoutRealTransaction_evictsImmediately() {
        CachePool.CACHE_CONTAINER.put(KEY, "STALE");
        TransactionSynchronizationManager.initSynchronization();
        try {
            // 注意：这里刻意不调用 setActualTransactionActive(true)
            GoodsServiceImpl.invalidateGoodsCacheAfterCommit(GID);
            assertNull(CachePool.CACHE_CONTAINER.get(KEY),
                    "双判定必须识别「有同步但无真实事务」并立即失效，"
                            + "否则 afterCommit 永不触发，缓存陈旧值将长期驻留");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ 有事务：方法返回时缓存不得失效，afterCommit 后才失效（C3 核心契约）")
    void defersEvictionUntilAfterCommit() {
        CachePool.CACHE_CONTAINER.put(KEY, "STALE");
        beginRealTransaction();
        try {
            GoodsServiceImpl.invalidateGoodsCacheAfterCommit(GID);

            // ① 登记后、提交前 —— 缓存必须原样保留
            assertEquals("STALE", CachePool.CACHE_CONTAINER.get(KEY),
                    "事务提交前缓存不得失效——回滚场景下缓存旧值就是正确值");

            // ② 模拟事务提交：逐个触发 afterCommit
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCommit();
            }
            assertNull(CachePool.CACHE_CONTAINER.get(KEY),
                    "afterCommit 后缓存必须失效，否则并发读会一直拿到旧库存");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ 有事务回滚：缓存零动作（不得白清一次）")
    void doesNotEvictOnRollback() {
        CachePool.CACHE_CONTAINER.put(KEY, "STALE");
        beginRealTransaction();
        try {
            GoodsServiceImpl.invalidateGoodsCacheAfterCommit(GID);

            // 模拟回滚：只触发 afterCompletion(ROLLED_BACK)，不触发 afterCommit
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            assertEquals("STALE", CachePool.CACHE_CONTAINER.get(KEY),
                    "回滚后缓存必须原样保留——DB 没变，白清只会扩大并发回填窗口");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("同一事务多次调整同一商品：多次登记不报错，提交后一次性失效")
    void repeatedRegistrationsInSameTransaction() {
        CachePool.CACHE_CONTAINER.put(KEY, "STALE");
        beginRealTransaction();
        try {
            GoodsServiceImpl.invalidateGoodsCacheAfterCommit(GID);
            GoodsServiceImpl.invalidateGoodsCacheAfterCommit(GID);
            assertNotNull(CachePool.CACHE_CONTAINER.get(KEY), "提交前不得失效");
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCommit();
            }
            assertNull(CachePool.CACHE_CONTAINER.get(KEY));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
