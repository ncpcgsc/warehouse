package com.sunlee.bus.support;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 库存加锁顺序契约单测（v1.8.52 / C-02）。
 *
 * <p><b>覆盖的行为</b>：
 * <ol>
 *   <li>同一事务内按 goodsId 升序调用 → 零违规；</li>
 *   <li>升序中夹一次降序 → 违规计数 +1（默认非严格模式只告警不阻断）；</li>
 *   <li>严格模式（test profile 打开）→ 降序直接抛 {@link BusinessException}；</li>
 *   <li>相等 goodsId 不算违规（同一商品多次调整是合法业务：拆行、分批）；</li>
 *   <li>{@code null} 不参与判定（调用方在 adjustStock 里已先做非空校验）。</li>
 * </ol>
 *
 * <p><b>为什么这条断言重要</b>：死锁只可能来自「一张单据内按不同顺序取多个商品的行锁」
 * （单商品的两次 adjustStock 串行持同一行锁，不可能死锁）。本守卫是这条架构约束的
 * 唯一可执行检查点——没有它，"按 goodsId 升序"就只是注释里的口头约定。
 *
 * <p><b>ThreadLocal 清理</b>：本测试直接调用 {@code check}，未进入 Spring 事务，
 * 因此不会注册 afterCompletion 回调。每个用例后用反射清空 ThreadLocal，
 * 避免 JUnit 在同一线程内复用状态造成用例间污染（否则第 2 条会被前一条的游标带偏）。
 */
@DisplayName("StockLockOrderGuard 库存加锁顺序契约")
class StockLockOrderGuardTest {

    @AfterEach
    void clearThreadLocal() {
        // 不清理会让下一个用例继承上一个用例最后一个 goodsId，违规判定完全失真
        ThreadLocal<Integer> tl = (ThreadLocal<Integer>)
                ReflectionTestUtils.getField(StockLockOrderGuard.class, "LAST_LOCKED_GOODS_ID");
        if (tl != null) {
            tl.remove();
        }
    }

    @Test
    @DisplayName("C02-01 升序取锁：零违规")
    void ascendingNoViolation() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);
        assertDoesNotThrow(() -> {
            guard.check(1);
            guard.check(2);
            guard.check(3);
            guard.check(100);
        });
        assertEquals(0L, guard.violationCount());
    }

    @Test
    @DisplayName("C02-02 降序取锁：违规计数递增，非严格模式不阻断业务")
    void descendingCountsViolation() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);
        assertDoesNotThrow(() -> {
            guard.check(5);
            guard.check(3);     // ← 降序：第 1 次违规
            guard.check(1);     // ← 降序：第 2 次违规
        });
        assertEquals(2L, guard.violationCount());
    }

    @Test
    @DisplayName("C02-03 严格模式：降序直接抛 BusinessException（回归期即暴露，不必等生产死锁）")
    void strictModeThrows() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", true);
        assertDoesNotThrow(() -> guard.check(10));
        BusinessException ex = assertThrows(BusinessException.class, () -> guard.check(9));
        assertEquals(true, ex.getMessage().contains("加锁顺序"));
    }

    @Test
    @DisplayName("C02-04 相同 goodsId 不算违规（同一商品拆多行/分批调整是合法业务）")
    void equalGoodsIdIsLegal() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", true);
        assertDoesNotThrow(() -> {
            guard.check(7);
            guard.check(7);
            guard.check(7);
        });
        assertEquals(0L, guard.violationCount());
    }

    @Test
    @DisplayName("C02-05 null 不参与判定，也不写入游标")
    void nullIgnored() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", true);
        assertDoesNotThrow(() -> {
            guard.check(null);
            guard.check(4);
            guard.check(null);
            guard.check(6);     // 与 4 构成升序 → 无违规
        });
        assertEquals(0L, guard.violationCount());
    }

    @Test
    @DisplayName("C02-06 混合序列：升→降→升，只统计真正的降序步")
    void mixedSequence() {
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);
        guard.check(2);
        guard.check(9);     // 升
        guard.check(5);     // 降 → 第 1 次
        guard.check(8);     // 升（游标已更新为 5，故 8 > 5 不算违规）
        guard.check(8);     // 等
        assertEquals(1L, guard.violationCount());
    }

    @Test
    @DisplayName("C02-07 无事务上下文时不注册同步回调，也不抛异常")
    void noTransactionContextIsSafe() {
        // 保证单测/脚本直接调用（无 Spring 事务）不会因 registerSynchronization 抛 IllegalState
        assertEquals(false, TransactionSynchronizationManager.isSynchronizationActive());
        StockLockOrderGuard guard = new StockLockOrderGuard();
        ReflectionTestUtils.setField(guard, "strict", false);
        assertDoesNotThrow(() -> guard.check(1));
        assertEquals(0L, guard.violationCount());
    }
}
