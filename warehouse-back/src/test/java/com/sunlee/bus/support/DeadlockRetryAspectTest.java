package com.sunlee.bus.support;

import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.QueryTimeoutException;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 死锁整笔重放单测（v1.8.52 / C-01）。
 *
 * <p><b>覆盖三条契约</b>：
 * <ol>
 *   <li><b>只认 1213 / 1205</b>：这两个错误码会让 InnoDB 回滚<b>整笔事务</b>，
 *       只有开新事务从头再来才能成功；</li>
 *   <li><b>必须排除 1020</b>：{@code ER_CHECKREAD} 是语句级乐观冲突，事务仍然存活，
 *       由 {@code adjustStock} 内层立即重试。若把它放进整笔重放，
 *       等于为一个语句的冲突丢弃整笔已完成的工作；</li>
 *   <li><b>次数上限与最终抛出</b>：重放耗尽后必须原样抛出最后一次异常，
 *       不能吞掉变成「静默成功」。</li>
 * </ol>
 *
 * <p><b>防恒真设计</b>：第 2 条是负向断言（1020 不得重试），
 * 因此同时提供第 1 条正向断言证明扫描器确实在工作——若 {@code isWholeTransactionRetryable}
 * 被改成恒返回 false，第 1 条会立刻失败；若被改成恒返回 true，第 2 条会失败。
 */
@DisplayName("DeadlockRetryAspect 整笔事务重放（C-01）")
class DeadlockRetryAspectTest {

    private static SQLException sql(int code, String state) {
        return new SQLException("simulated", state, code);
    }

    private static DeadlockRetry annotation(int maxAttempts) {
        DeadlockRetry a = mock(DeadlockRetry.class);
        when(a.maxAttempts()).thenReturn(maxAttempts);
        when(a.initialBackoffMillis()).thenReturn(0L);   // 测试不退避
        return a;
    }


    /** 极简 Signature 桩：切面只用它拼日志前缀，不需要真实连接点 */
    private static org.aspectj.lang.Signature stubSignature() {
        org.aspectj.lang.Signature sig = mock(org.aspectj.lang.Signature.class);
        when(sig.getDeclaringType()).thenReturn(DeadlockRetryAspectTest.class);
        when(sig.getName()).thenReturn("writeEntryPoint");
        return sig;
    }

    // ===================== 错误码分类 =====================

    @Test
    @DisplayName("C01-01 1213 死锁 → 可整笔重放")
    void deadlockIsRetryable() {
        assertTrue(DeadlockRetryAspect.isWholeTransactionRetryable(sql(1213, "40001")));
    }

    @Test
    @DisplayName("C01-02 1205 锁等待超时 → 可整笔重放")
    void lockWaitTimeoutIsRetryable() {
        assertTrue(DeadlockRetryAspect.isWholeTransactionRetryable(sql(1205, "HY000")));
    }

    @Test
    @DisplayName("C01-03 1020 ER_CHECKREAD → 不可整笔重放（语句级，事务仍存活）")
    void checkReadIsNotRetryable() {
        assertFalse(DeadlockRetryAspect.isWholeTransactionRetryable(sql(1020, "HY000")),
                "1020 必须由 adjustStock 内层立即重试，禁止进入整笔重放");
    }

    @Test
    @DisplayName("C01-04 无关 SQL 错误（1062 唯一键冲突）→ 不可重放")
    void unrelatedSqlErrorIsNotRetryable() {
        assertFalse(DeadlockRetryAspect.isWholeTransactionRetryable(sql(1062, "23000")));
    }

    @Test
    @DisplayName("C01-05 嵌套在 Spring 异常链里的 1213 也能识别")
    void nestedDeadlockIsRetryable() {
        Throwable wrapped = new RuntimeException("service layer",
                new DeadlockLoserDataAccessException("deadlock",
                        sql(1213, "40001")));
        assertTrue(DeadlockRetryAspect.isWholeTransactionRetryable(wrapped));
    }

    @Test
    @DisplayName("C01-06 业务异常（无 SQL 原因）→ 不重放，直接上抛")
    void businessExceptionIsNotRetryable() {
        assertFalse(DeadlockRetryAspect.isWholeTransactionRetryable(
                new com.sunlee.sys.exception.BusinessException("库存不足，无法完成操作")));
    }

    // ===================== 切面重放次数 =====================

    @Test
    @DisplayName("C01-07 前两次 1213、第三次成功 → 共调用 3 次并返回结果")
    void retryUntilSuccess() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        // 注意：must 先构造桩再 when(...)。若写成 when(pjp.getSignature()).thenReturn(stubSignature())，
        // stubSignature() 内部的 mock()/when() 会在外层 when 尚未收尾时执行 → Mockito 报 UnfinishedStubbing。
        org.aspectj.lang.Signature sig = stubSignature();
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenAnswer(inv -> {
            int n = calls.incrementAndGet();
            if (n < 3) {
                throw new DeadlockLoserDataAccessException("deadlock", sql(1213, "40001"));
            }
            return "OK";
        });

        Object r = new DeadlockRetryAspect().around(pjp, annotation(3));
        assertEquals("OK", r);
        assertEquals(3, calls.get(), "应重放 2 次后成功（共 3 次调用）");
    }

    @Test
    @DisplayName("C01-08 始终 1213 → 达上限后原样抛出，不吞异常")
    void exhaustAttemptsAndRethrow() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        // 注意：must 先构造桩再 when(...)。若写成 when(pjp.getSignature()).thenReturn(stubSignature())，
        // stubSignature() 内部的 mock()/when() 会在外层 when 尚未收尾时执行 → Mockito 报 UnfinishedStubbing。
        org.aspectj.lang.Signature sig = stubSignature();
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenAnswer(inv -> {
            calls.incrementAndGet();
            throw new DeadlockLoserDataAccessException("deadlock", sql(1213, "40001"));
        });

        Throwable thrown = assertThrows(Throwable.class,
                () -> new DeadlockRetryAspect().around(pjp, annotation(3)));
        assertTrue(thrown instanceof DeadlockLoserDataAccessException);
        assertEquals(3, calls.get(), "maxAttempts=3 应恰好尝试 3 次");
    }

    @Test
    @DisplayName("C01-09 1020 冲突 → 不重放，第一次就抛出（防止为语句级冲突丢弃整笔工作）")
    void noRetryForCheckRead() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        // 注意：must 先构造桩再 when(...)。若写成 when(pjp.getSignature()).thenReturn(stubSignature())，
        // stubSignature() 内部的 mock()/when() 会在外层 when 尚未收尾时执行 → Mockito 报 UnfinishedStubbing。
        org.aspectj.lang.Signature sig = stubSignature();
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenAnswer(inv -> {
            calls.incrementAndGet();
            throw new QueryTimeoutException("record changed", sql(1020, "HY000"));
        });

        assertThrows(Throwable.class,
                () -> new DeadlockRetryAspect().around(pjp, annotation(3)));
        assertEquals(1, calls.get(), "1020 不得触发整笔重放");
    }

    @Test
    @DisplayName("C01-10 非 SQL 业务异常 → 不重放，异常对象原样透出")
    void noRetryForBusinessException() throws Throwable {
        RuntimeException biz = new com.sunlee.sys.exception.BusinessException("库存不足");
        AtomicInteger calls = new AtomicInteger();
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        // 注意：must 先构造桩再 when(...)。若写成 when(pjp.getSignature()).thenReturn(stubSignature())，
        // stubSignature() 内部的 mock()/when() 会在外层 when 尚未收尾时执行 → Mockito 报 UnfinishedStubbing。
        org.aspectj.lang.Signature sig = stubSignature();
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenAnswer(inv -> {
            calls.incrementAndGet();
            throw biz;
        });

        Throwable thrown = assertThrows(Throwable.class,
                () -> new DeadlockRetryAspect().around(pjp, annotation(3)));
        assertSame(biz, thrown);
        assertEquals(1, calls.get());
    }
}
