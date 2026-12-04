package com.sunlee.bus.support;

import com.sunlee.bus.enums.BizModuleEnum;
import com.sunlee.bus.service.IOperationLogService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.Signature;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 · 批次 2 / T-01：把 {@link OperationLogSupport} 与真实
 * {@link DeadlockRetryAspect} 串起来，用「日志条数」而非代码形态验证修复。
 *
 * <p><b>被守护的缺陷</b>：1213 回滚整笔 → afterCompletion 写 1 条「回滚留痕」；
 * 重放成功 → afterCommit 再写 1 条字面相同的日志。调拨审核在循环内逐明细写日志，
 * N 条明细可放大成 2N+2 条，审计上像「同一审核执行了两次」。
 *
 * <p><b>断言有效性</b>：{@link #legacyImmediateDispatchWouldWriteTwice} 在<b>无重放上下文</b>
 * 下复刻旧行为，同样场景必须写出 2 条 —— 证明「恰好 1 条」不是恒真断言。
 *
 * <p>纯逻辑测试：手工驱动 Spring 事务同步 + 同步 Executor，不连数据库。
 */
@DisplayName("v1.8.53 / T-01：重放窗口内审计日志条数")
class OperationLogReplayTraceV1853Test {

    private OperationLogSupport support;
    private List<String> recorded;

    @BeforeEach
    void setUp() {
        recorded = new ArrayList<>();
        IOperationLogService service = mock(IOperationLogService.class);
        doAnswer(inv -> {
            recorded.add(inv.getArgument(2));
            return null;
        }).when(service).record(anyString(), anyString(), anyString(), anyString());
        support = new OperationLogSupport();
        ReflectionTestUtils.setField(support, "operationLogService", service);
        ReflectionTestUtils.setField(support, "logExecutor", (Executor) Runnable::run);
    }

    @AfterEach
    void cleanup() {
        resetTransaction();
        while (ReplayContext.inReplay()) {
            ReplayContext.clear();
        }
    }

    // ---------- 事务同步桩 ----------

    private static void beginRealTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private static void resetTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private static void fireCommit() {
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
            s.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
        }
    }

    private static void fireRollback() {
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
        }
    }

    private void writeOne() {
        support.write(BizModuleEnum.TRANSFER, "审核执行", "调拨单：12 已执行", "张三");
    }

    // ---------- 核心场景 ----------

    @Test
    @DisplayName("★ T01-I01 一次 1213 重放成功：恰好 1 条终态日志，且带 replay/attempt")
    void replaySuccessWritesExactlyOneLog() {
        String id = ReplayContext.begin();

        // 第 1 次尝试：事务回滚（调拨审核还会在循环内写 N 条，这里用 2 条模拟放大效应）
        ReplayContext.beginAttempt(1, 3);
        beginRealTransaction();
        writeOne();
        writeOne();
        fireRollback();
        resetTransaction();
        assertEquals(0, recorded.size(), "重放窗口内的回滚留痕必须先挂起");
        ReplayContext.finishAttempt(true);   // 切面判定「还会重放」
        assertEquals(0, recorded.size(), "非终态留痕必须抑制");

        // 第 2 次尝试：提交成功
        ReplayContext.beginAttempt(2, 3);
        beginRealTransaction();
        writeOne();
        writeOne();
        fireCommit();
        resetTransaction();
        ReplayContext.finishAttempt(false);

        assertEquals(2, recorded.size(),
                "2 条明细 × 1 次终态 = 2 条；旧实现会是 2(回滚)+2(提交)=4 条");
        assertTrue(recorded.get(0).contains("replay=" + id));
        assertTrue(recorded.get(0).contains("attempt=2/3"));
        assertTrue(recorded.get(0).startsWith("调拨单：12 已执行"), "原描述不得被截断");
        ReplayContext.clear();
    }

    @Test
    @DisplayName("★ T01-I02 重放耗尽仍失败：保留最后 1 次回滚留痕，不放大也不丢痕")
    void replayExhaustedKeepsOneRollbackTrace() {
        String id = ReplayContext.begin();

        ReplayContext.beginAttempt(1, 3);
        beginRealTransaction();
        writeOne();
        fireRollback();
        resetTransaction();
        ReplayContext.finishAttempt(true);

        ReplayContext.beginAttempt(2, 3);
        beginRealTransaction();
        writeOne();
        fireRollback();
        resetTransaction();
        ReplayContext.finishAttempt(true);

        ReplayContext.beginAttempt(3, 3);
        beginRealTransaction();
        writeOne();
        fireRollback();
        resetTransaction();
        ReplayContext.finishAttempt(false);   // 终态失败

        assertEquals(1, recorded.size(), "只保留最后一次失败的留痕");
        assertTrue(recorded.get(0).contains("replay=" + id));
        assertTrue(recorded.get(0).contains("attempt=3/3"));
        ReplayContext.clear();
    }

    @Test
    @DisplayName("★ T01-I03 无重放上下文的普通回滚：仍立即留痕 1 条（原语义不变）")
    void ordinaryRollbackStillWritesImmediately() {
        beginRealTransaction();
        writeOne();
        fireRollback();
        resetTransaction();
        assertEquals(1, recorded.size());
        assertEquals("调拨单：12 已执行", recorded.get(0), "无重放上下文时描述不得被改写");
    }

    @Test
    @DisplayName("★ T01-I04 端到端：真实切面 1213 → 重放成功，日志恰好 1 条且 ThreadLocal 已清理")
    void aspectIntegrationWritesOneLog() throws Throwable {
        AtomicInteger calls = new AtomicInteger();
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        Signature sig = mock(Signature.class);
        when(sig.getDeclaringType()).thenReturn(OperationLogReplayTraceV1853Test.class);
        when(sig.getName()).thenReturn("executeTransfer");
        when(pjp.getSignature()).thenReturn(sig);
        when(pjp.proceed()).thenAnswer(inv -> {
            int n = calls.incrementAndGet();
            beginRealTransaction();
            writeOne();
            if (n == 1) {
                fireRollback();
                resetTransaction();
                throw new DeadlockLoserDataAccessException("deadlock",
                        new SQLException("simulated", "40001", 1213));
            }
            fireCommit();
            resetTransaction();
            return "OK";
        });

        DeadlockRetry annotation = mock(DeadlockRetry.class);
        when(annotation.maxAttempts()).thenReturn(3);
        when(annotation.initialBackoffMillis()).thenReturn(0L);

        Object r = new DeadlockRetryAspect().around(pjp, annotation);
        assertEquals("OK", r);
        assertEquals(2, calls.get(), "应重放 1 次后成功");
        assertEquals(1, recorded.size(), "★ 一次审核只留 1 条终态日志（旧实现 2 条）");
        assertTrue(recorded.get(0).contains("attempt=2/3"));
        assertFalse(ReplayContext.inReplay(), "切面必须在 finally 中清理 ThreadLocal");
    }

    @Test
    @DisplayName("★ T01-I05 不可重试的业务异常：不重放，且回滚留痕保留（不误抑制）")
    void businessExceptionKeepsRollbackTrace() throws Throwable {
        ProceedingJoinPoint pjp = mock(ProceedingJoinPoint.class);
        Signature sig = mock(Signature.class);
        when(sig.getDeclaringType()).thenReturn(OperationLogReplayTraceV1853Test.class);
        when(sig.getName()).thenReturn("executeTransfer");
        when(pjp.getSignature()).thenReturn(sig);
        RuntimeException biz = new com.sunlee.sys.exception.BusinessException("库存不足");
        when(pjp.proceed()).thenAnswer(inv -> {
            beginRealTransaction();
            writeOne();
            fireRollback();
            resetTransaction();
            throw biz;
        });
        DeadlockRetry annotation = mock(DeadlockRetry.class);
        when(annotation.maxAttempts()).thenReturn(3);
        when(annotation.initialBackoffMillis()).thenReturn(0L);

        assertThrows(RuntimeException.class, () -> new DeadlockRetryAspect().around(pjp, annotation));
        assertEquals(1, recorded.size(), "普通业务失败绝不能因重放窗口而被误抑制");
        assertFalse(ReplayContext.inReplay());
    }

    // ---------- 拦截实验（活性反证） ----------

    @Test
    @DisplayName("拦截实验：不挂起的旧实现在同样「回滚 + 重放成功」下必然写 2 条")
    void legacyImmediateDispatchWouldWriteTwice() {
        // 无 ReplayContext.begin() = 修复前的 OperationLogSupport 行为
        beginRealTransaction();
        writeOne();
        fireRollback();
        resetTransaction();

        beginRealTransaction();
        writeOne();
        fireCommit();
        resetTransaction();

        assertEquals(2, recorded.size(),
                "旧实现回滚 1 条 + 提交 1 条 = 2 条 —— 证明上面的「恰好 1 条」是有效拦截点");
    }
}
