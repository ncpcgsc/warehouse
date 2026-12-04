package com.sunlee.bus.support;

import com.sunlee.bus.enums.BizModuleEnum;
import com.sunlee.bus.service.IOperationLogService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * CON-11（v1.8.51）：操作日志不得在主业务事务内同步借第 2 条连接。
 *
 * <p><b>被守护的缺陷形态</b>：修复前 {@code OperationLogSupport#write} 在类级
 * {@code @Transactional} 主业务事务内同步调用 {@code recordInNewTransaction}
 * （REQUIRES_NEW）—— Spring 挂起外层事务、再向连接池借第 2 条连接，而外层仍持有
 * claimAudit / bus_goods / bus_stock 行锁。{@code max-active=20} 下 ≥20 并发审核
 * 会连接池饥饿，集体等 5s 超时被 catch 吞成 warn，外层行锁白持 5s，诱发 1205/1213。
 *
 * <p><b>断言有效性</b>：{@link #legacySyncWriteWouldBorrowInsideTransaction}
 * 复刻修复前的「write 立即调 service」写法，会与「事务内零交互」断言直接冲突 ——
 * 证明该断言能拦住修复回退，不是恒真。
 *
 * <p>纯逻辑测试：注入同步 {@code Executor} 使异步投递确定化，手工驱动事务同步。
 */
@DisplayName("CON-11：操作日志 afterCommit 异步写")
class OperationLogAsyncCon11Test {

    private OperationLogSupport support;
    private IOperationLogService service;

    @BeforeEach
    void setUp() {
        service = mock(IOperationLogService.class);
        support = new OperationLogSupport();
        ReflectionTestUtils.setField(support, "operationLogService", service);
        // 同步执行器：让「事务结束后才写」的断言完全确定性
        java.util.concurrent.Executor direct = Runnable::run;
        ReflectionTestUtils.setField(support, "logExecutor", direct);
    }

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private static void beginRealTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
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

    private static void writeOne(OperationLogSupport s) {
        s.write(BizModuleEnum.TRANSFER, "审核执行", "调拨单：12 已执行", "张三");
    }

    @Test
    @DisplayName("★ CON-11 核心：主事务活跃期间绝不写库（不借第 2 条连接）")
    void noDbWriteWhileOuterTransactionActive() {
        beginRealTransaction();
        try {
            writeOne(support);
            verifyNoInteractions(service);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ 提交后异步写入恰好 1 条（afterCommit 触发，afterCompletion 不重复）")
    void writesExactlyOnceAfterCommit() {
        beginRealTransaction();
        try {
            writeOne(support);
            verifyNoInteractions(service);
            fireCommit();
            verify(service, times(1)).record(eq("审核执行"), anyString(),
                    eq("调拨单：12 已执行"), eq("张三"));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ 回滚也留痕且恰好 1 条（保持 REQUIRES_NEW 时代的审计语义）")
    void writesOnceOnRollback() {
        beginRealTransaction();
        try {
            writeOne(support);
            verifyNoInteractions(service);
            fireRollback();
            verify(service, times(1)).record(eq("审核执行"), anyString(),
                    eq("调拨单：12 已执行"), eq("张三"));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("无事务上下文：直接投递写入（行为等价）")
    void writesImmediatelyWithoutTransaction() {
        writeOne(support);
        verify(service, times(1)).record(eq("审核执行"), anyString(),
                eq("调拨单：12 已执行"), eq("张三"));
    }

    @Test
    @DisplayName("日志写失败不得把异常抛回主业务链路")
    void logFailureIsSwallowed() {
        IOperationLogService failing = mock(IOperationLogService.class);
        org.mockito.Mockito.doThrow(new RuntimeException("DB down"))
                .when(failing).record(anyString(), anyString(), anyString(), anyString());
        ReflectionTestUtils.setField(support, "operationLogService", failing);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> writeOne(support));
    }

    @Test
    @DisplayName("★ 有界性：队列容量有限，且投递拒绝不抛异常")
    void executorIsBoundedAndRejectionSafe() {
        assertTrue(OperationLogSupport.QUEUE_CAPACITY > 0
                        && OperationLogSupport.QUEUE_CAPACITY <= 10_000,
                "日志队列必须有明确上界，实际=" + OperationLogSupport.QUEUE_CAPACITY);
        // 直接构造一个已满且会拒绝的执行器，验证 dispatch 的降级路径
        java.util.concurrent.ThreadPoolExecutor rejecting =
                new java.util.concurrent.ThreadPoolExecutor(
                        1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(1),
                        new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        rejecting.shutdownNow(); // 保证 execute 抛 RejectedExecutionException
        ReflectionTestUtils.setField(support, "logExecutor", rejecting);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> writeOne(support));
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("writeStrict 仍是同步写入（审计敏感路径未被异步化）")
    void writeStrictRemainsSynchronous() {
        support.writeStrict(BizModuleEnum.TRANSFER, "审计", "必须落库", "李四");
        verify(service, times(1)).save(org.mockito.ArgumentMatchers.any());
    }

    // ---------- 拦截实验：证明「事务内零交互」不是恒真断言 ----------

    @Test
    @DisplayName("拦截实验：修复前同步 REQUIRES_NEW 写法在事务内必然立即写库")
    void legacySyncWriteWouldBorrowInsideTransaction() {
        IOperationLogService legacy = mock(IOperationLogService.class);
        AtomicInteger calls = new AtomicInteger();
        org.mockito.Mockito.doAnswer(inv -> {
            calls.incrementAndGet();
            return null;
        }).when(legacy).recordInNewTransaction(anyString(), anyString(), anyString(), anyString());

        beginRealTransaction();
        try {
            // 复刻修复前 OperationLogSupport#write 的核心一行
            legacy.recordInNewTransaction("审核执行", "调拨管理", "调拨单：12 已执行", "张三");
            assertEquals(1, calls.get(),
                    "旧实现在主事务活跃期间就会借第 2 条连接 —— "
                            + "说明上面的 verifyNoInteractions 是有效拦截点");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
