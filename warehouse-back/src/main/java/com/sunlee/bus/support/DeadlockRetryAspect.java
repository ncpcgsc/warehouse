package com.sunlee.bus.support;


import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;

/**
 * {@link DeadlockRetry} 的执行切面：把「事务级」SQL 冲突（1213 死锁 / 1205 锁等待超时）
 * 提升为<b>整笔业务重放</b>（v1.8.52 / C-01）。
 *
 * <h2>为什么切面必须排在事务拦截器之外</h2>
 * 死锁发生时 InnoDB 会回滚<b>整个事务</b>。若重试发生在事务内部（切面排在
 * {@code TransactionInterceptor} 之内），重跑只是把语句重新发到一条<b>已被判定为
 * 回滚</b>的连接上——要么继续报错，要么写成半截脏数据。
 * 因此本切面用 {@code @Order(Ordered.LOWEST_PRECEDENCE - 100)}：
 * Spring 的 {@code TransactionInterceptor} 默认顺序是 {@code LOWEST_PRECEDENCE}（数值最大），
 * 数值更小的切面<b>更靠外</b>，先于事务开启、后于事务结束。每次重放都拿到
 * 一个全新事务，上一次的写入已被 InnoDB 完整回滚。
 *
 * <h2>为什么排除 1020</h2>
 * 1020 {@code ER_CHECKREAD}（"Record has changed since last read"）是<b>语句级</b>
 * 乐观冲突：只有该语句被回滚，事务仍存活且仍持有其它行锁。把它放到外层整笔重放，
 * 等于为了一个语句的冲突丢弃整笔已完成的工作，纯属浪费。它由
 * {@code GoodsServiceImpl#adjustStock} 的内层循环立即处理（见 CON-01 止血）。
 *
 * <h2>嵌套保护</h2>
 * 若进入切面时已有活动事务（`isActualTransactionActive()` 为真），说明本方法是被
 * 另一个事务方法内部调用的（或调用方自己开了事务）。此时外层事务未提交也未回滚，
 * 「重放」并不成立，故直接透传不重试。这条判断同时保证了把注解加在
 * {@code save}/{@code updateById} 这类会被内部复用的方法上时不会产生嵌套重试。
 *
 * <h2>v1.8.53 候选 / T-01：重放窗口与审计日志</h2>
 * 事务回滚时 {@link OperationLogSupport} 的 {@code afterCompletion(ROLLED_BACK)} 会写一条
 * 「回滚留痕」；重放成功后 {@code afterCommit} 又写一条字面相同的日志，审计上像是同一审核
 * 执行了两次。本切面现在在进入循环前 {@link ReplayContext#begin()}，每次尝试结束做终态决策：
 * 还会重放 → 抑制非终态留痕；最终失败或直接成功 → 保留/正常投递。
 * 全程 {@code try/finally} 清理 ThreadLocal（红线 68）。
 *
 * @see DeadlockRetry
 * @see ReplayContext
 */
@Aspect
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 100)
@Slf4j
public class DeadlockRetryAspect {

    /** MySQL/MariaDB 错误码：死锁 */
    private static final int ER_LOCK_DEADLOCK = 1213;
    /** MySQL/MariaDB 错误码：锁等待超时 */
    private static final int ER_LOCK_WAIT_TIMEOUT = 1205;

    @Around("@annotation(deadlockRetry)")
    public Object around(ProceedingJoinPoint pjp, DeadlockRetry deadlockRetry) throws Throwable {
        int maxAttempts = Math.max(1, deadlockRetry.maxAttempts());
        long backoff = Math.max(0L, deadlockRetry.initialBackoffMillis());

        // 已在事务内 → 不是整笔重放的合适位置，透传
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return pjp.proceed();
        }

        String target = pjp.getSignature().getDeclaringType().getSimpleName()
                + "#" + pjp.getSignature().getName();
        // v1.8.53 / T-01：整笔业务共用一个重放关联 ID；窗口内的回滚留痕先挂起，
        // 由每次尝试的终态决策决定抑制或投递，避免「一次审核两条日志」。
        String replayId = ReplayContext.begin();
        log.debug("[整笔重放] {} 进入重放窗口 replay={}", target, replayId);
        Throwable last = null;
        try {
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                ReplayContext.beginAttempt(attempt, maxAttempts);
                try {
                    return pjp.proceed();
                } catch (Throwable t) {
                    boolean retryable = isWholeTransactionRetryable(t);
                    boolean willRetry = retryable && attempt < maxAttempts;
                    // afterCompletion 已在异常传出事务拦截器前把留痕挂起；此处做终态决策。
                    ReplayContext.finishAttempt(willRetry);
                    if (!retryable) {
                        throw t;
                    }
                    last = t;
                    if (attempt >= maxAttempts) {
                        log.error("[整笔重放] {} 第 {}/{} 次仍为事务级冲突，放弃重放并抛出: {}",
                                target, attempt, maxAttempts, t.getMessage());
                        throw t;
                    }
                    long sleepMs = backoff * (1L << (attempt - 1));   // 40 → 80 → 160 ...
                    log.warn("[整笔重放] {} 遇到事务级 SQL 冲突（{}），第 {}/{} 次尝试失败，"
                                    + "{}ms 后重放整笔事务",
                            target, t.getMessage(), attempt, maxAttempts, sleepMs);
                    if (sleepMs > 0) {
                        try {
                            Thread.sleep(sleepMs);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw t;
                        }
                    }
                } finally {
                    // 幂等兜底：成功路径、以及任何未预料到的提前退出，都清空挂起。
                    // 已由上面的 finishAttempt 处理过时，pending 已空，不会重复投递。
                    ReplayContext.finishAttempt(false);
                }
            }
            // 理论不可达：循环内要么 return 要么 throw
            throw last != null ? last : new IllegalStateException("整笔重放异常终止");
        } finally {
            // 红线 68：无论成功、失败、被中断，都必须清理 ThreadLocal
            ReplayContext.clear();
        }
    }

    /**
     * 判断异常是否属于「整笔事务已回滚、可安全从头重放」的 SQL 冲突。
     *
     * <p>只认 1213 / 1205。<b>显式排除 1020</b>——那是语句级冲突，事务未回滚，
     * 由 adjustStock 的内层循环处理；若在此处整笔重放，会把已经成功的写入无谓丢弃。
     *
     * <p>遍历整条 cause 链：Spring 的异常转译层数不固定
     * （可能是 {@code DeadlockLoserDataAccessException} 直包，也可能经
     * {@code DataAccessException → ... → SQLException} 多层嵌套）。
     */
    static boolean isWholeTransactionRetryable(Throwable t) {
        Throwable cur = t;
        int guard = 0;
        while (cur != null && guard++ < 32) {
            if (cur instanceof SQLException sql) {
                int code = sql.getErrorCode();
                if (code == ER_LOCK_DEADLOCK || code == ER_LOCK_WAIT_TIMEOUT) {
                    return true;
                }
            }
            // 有些驱动/转译层把错误码留在 vendor code 或异常类上
            if (cur instanceof PessimisticLockingFailureException
                    && cur.getClass().getSimpleName().contains("Deadlock")) {
                return true;
            }
            if (cur instanceof DataAccessException dae) {
                String msg = dae.getMessage();
                if (msg != null && (msg.contains("Deadlock found")
                        || msg.contains("Lock wait timeout"))) {
                    return true;
                }
            }
            cur = cur.getCause();
        }
        return false;
    }
}
