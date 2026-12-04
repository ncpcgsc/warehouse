package com.sunlee.bus.support;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * v1.8.60：加锁序守卫的「无事务残留不得跨事务误报」。
 *
 * <p><b>断言有效性</b>：{@code staleCursorNotCarriedIntoTransaction} 是真正的拦截点——
 * 修复前游标由无事务路径写入后不会登记清理，下一个事务请求会拿它作基准比较：
 * {@code check(100)} 之后在事务内 {@code check(1)} 会被判为降序违规（1 < 100），
 * 计数变 1，本用例必然 FAIL。修复后首次进入事务即丢弃陈旧基准。
 *
 * <p><b>为什么无事务语义刻意不变</b>：{@code StockLockOrderGuardTest} 的 C02-02/03/06
 * 均在无事务上下文断言违规计数与严格模式抛异常，改动无事务行为会让这些既有断言失效。
 */
@DisplayName("v1.8.60 加锁序守卫跨事务残留")
class StockLockOrderGuardTxV1860Test {

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        ThreadLocal<?> cursor = (ThreadLocal<?>)
                ReflectionTestUtils.getField(StockLockOrderGuard.class, "LAST_LOCKED_GOODS_ID");
        if (cursor != null) {
            cursor.remove();
        }
        ThreadLocal<?> bound = (ThreadLocal<?>)
                ReflectionTestUtils.getField(StockLockOrderGuard.class, "CLEANUP_BOUND");
        if (bound != null) {
            bound.remove();
        }
    }

    @Test
    @DisplayName("★ 无事务残留游标不得带入下一个事务（修复前会误报违规）")
    void staleCursorNotCarriedIntoTransaction() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);

        // ① 无事务路径留下游标 100（模拟纯查询/报表等无事务调用）
        guard.check(100);
        assertEquals(0L, guard.violationCount());

        // ② 下一个事务请求从 1 开始：修复前 1 < 100 会误报 +1
        TransactionSynchronizationManager.initSynchronization();
        try {
            guard.check(1);
            assertEquals(0L, guard.violationCount(), "跨请求陈旧基准不应产生误报");

            // ③ 同一事务内真正的降序仍必须被捕获（守卫价值未削弱）
            guard.check(5);
            guard.check(3);
            assertEquals(1L, guard.violationCount(), "事务内真实降序必须计数");
        } finally {
            completeSynchronizations();
        }
    }

    @Test
    @DisplayName("★ 事务完成后游标与登记标记都被清除")
    void cursorAndFlagClearedAfterTransaction() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);

        TransactionSynchronizationManager.initSynchronization();
        try {
            guard.check(9);
        } finally {
            completeSynchronizations();
        }

        ThreadLocal<?> cursor = (ThreadLocal<?>)
                ReflectionTestUtils.getField(StockLockOrderGuard.class, "LAST_LOCKED_GOODS_ID");
        assertNull(cursor.get(), "事务结束后游标必须清除");
        ThreadLocal<?> bound = (ThreadLocal<?>)
                ReflectionTestUtils.getField(StockLockOrderGuard.class, "CLEANUP_BOUND");
        assertNull(bound.get(), "登记标记必须清除，否则下一个事务不会重新登记清理");
    }

    @Test
    @DisplayName("★ 无事务上下文行为保持不变（既有语义未回归）")
    void noTransactionBehaviourUnchanged() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);
        guard.check(5);
        guard.check(3);
        assertEquals(1L, guard.violationCount());
    }

    /** 模拟事务完成：触发 afterCompletion 后清理同步状态 */
    private void completeSynchronizations() {
        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        for (TransactionSynchronization s : syncs) {
            s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        }
        TransactionSynchronizationManager.clearSynchronization();
    }
}
