package com.sunlee.bus.cache;

import com.sunlee.bus.entity.Goods;
import com.sunlee.sys.cache.CachePool;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** C2：新增缓存不得早于事务提交写入，避免回滚后残留未提交实体。 */
class BusinessCacheAspectTest {

    private final BusinessCacheAspect aspect = new BusinessCacheAspect();

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
        CachePool.CACHE_CONTAINER.remove("goods:99001");
    }

    @Test
    @DisplayName("T-C2-01 无事务：新增成功后立即写缓存")
    void writesImmediatelyWithoutTransaction() throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        Goods goods = new Goods();
        goods.setId(99001);
        when(joinPoint.getArgs()).thenReturn(new Object[]{goods});
        when(joinPoint.proceed()).thenReturn(true);

        aspect.cacheGoodsAdd(joinPoint);

        assertEquals(goods, CachePool.CACHE_CONTAINER.get("goods:99001"));
    }

    @Test
    @DisplayName("T-C2-02 有事务：提交前不写缓存，afterCommit 后才写")
    void writesOnlyAfterCommit() throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        Goods goods = new Goods();
        goods.setId(99001);
        when(joinPoint.getArgs()).thenReturn(new Object[]{goods});
        when(joinPoint.proceed()).thenReturn(true);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();

        aspect.cacheGoodsAdd(joinPoint);
        assertNull(CachePool.CACHE_CONTAINER.get("goods:99001"), "提交前不得暴露未提交缓存");
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit();
        }
        assertEquals(goods, CachePool.CACHE_CONTAINER.get("goods:99001"));
    }

    @Test
    @DisplayName("T-C2-03 回滚：不得留下新增实体缓存")
    void rollbackDoesNotWriteCache() throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        Goods goods = new Goods();
        goods.setId(99001);
        when(joinPoint.getArgs()).thenReturn(new Object[]{goods});
        when(joinPoint.proceed()).thenReturn(true);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();

        aspect.cacheGoodsAdd(joinPoint);
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
        assertNull(CachePool.CACHE_CONTAINER.get("goods:99001"));
    }
}
