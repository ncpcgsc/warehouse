package com.sunlee.bus.support;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 整笔重放上下文（v1.8.53 候选 · 批次 2 / T-01）。
 *
 * <p><b>被守护的缺陷形态</b>：{@link DeadlockRetryAspect} 遇到 1213/1205 会回滚整笔事务并重放。
 * 第 1 次尝试回滚时 {@link OperationLogSupport} 的 {@code afterCompletion(ROLLED_BACK)}
 * 会投递一条「回滚留痕」；重放成功后 {@code afterCommit} 再投递一条内容完全相同的日志。
 * 审计上表现为「同一审核执行了两次」；调拨审核在循环内逐明细写日志，N 条明细可放大为 2N+2 条。
 *
 * <p><b>处置（纯代码，不动表结构）</b>：
 * <ol>
 *   <li>切面进入重放窗口时 {@link #begin()}，整笔业务共用一个 8 位 {@code replayId}；</li>
 *   <li>重放窗口内的回滚留痕<b>先挂起</b>，不立即投递；</li>
 *   <li>切面在每次尝试结束时 {@link #finishAttempt(boolean)} 做终态决策：
 *       还会重放 → 丢弃挂起（非终态噪音）；不再重放 / 最终失败 / 普通业务异常 → 投递挂起
 *       （保留 REQUIRES_NEW 时代的审计语义，绝不丢痕）；</li>
 *   <li>提交路径由 {@code afterCommit} 正常投递，不受挂起影响 ⇒ 一次业务操作只留 1 条终态日志；</li>
 *   <li>重放窗口内的日志描述附加 {@code [replay=id attempt=n/max]} 关联信息，
 *       既不新增字段、也不需要 SQL 迁移，审计仍能看出本次操作经历过重放。</li>
 * </ol>
 *
 * <p><b>线程模型</b>：{@code TransactionSynchronization} 回调与切面在同一请求线程同步执行，
 * 因此 ThreadLocal 在 {@code afterCommit}/{@code afterCompletion} 时必定可读。
 * 投递到 {@code oplog-writer} 的只是已快照好字符串的 Runnable，不依赖 ThreadLocal。
 *
 * <p><b>清理</b>：{@link #clear()} 必须由切面放在 {@code finally} 中调用（红线 68）。
 * 嵌套进入时用 depth 计数，只有最外层离开才真正 remove，避免内层切面清掉外层上下文。
 *
 * @see DeadlockRetryAspect
 * @see OperationLogSupport
 */
@Slf4j
public final class ReplayContext {

    private ReplayContext() {
    }

    private static final ThreadLocal<State> STATE = new ThreadLocal<>();

    private static final class State {
        final String replayId;
        int attempt;
        int maxAttempts;
        int depth = 1;
        /** 挂起的「投递动作」（不是写库动作），终态决策后再交给有界线程池 */
        final List<Runnable> pending = new ArrayList<>();

        State(String replayId) {
            this.replayId = replayId;
        }
    }

    /**
     * 进入整笔重放窗口。外层已在窗口内时复用同一个 replayId 并加深计数。
     *
     * @return 本次整笔业务的重放关联 ID（8 位）
     */
    public static String begin() {
        State s = STATE.get();
        if (s != null) {
            s.depth++;
            return s.replayId;
        }
        String id = UUID.randomUUID().toString().substring(0, 8);
        STATE.set(new State(id));
        return id;
    }

    /** 记录当前是第几次尝试，供日志描述的 {@code attempt=n/max} 使用。 */
    public static void beginAttempt(int attempt, int maxAttempts) {
        State s = STATE.get();
        if (s == null) {
            return;
        }
        s.attempt = attempt;
        s.maxAttempts = maxAttempts;
    }

    public static boolean inReplay() {
        return STATE.get() != null;
    }

    public static String replayId() {
        State s = STATE.get();
        return s == null ? null : s.replayId;
    }

    public static int attempt() {
        State s = STATE.get();
        return s == null ? 0 : s.attempt;
    }

    public static int maxAttempts() {
        State s = STATE.get();
        return s == null ? 0 : s.maxAttempts;
    }

    /**
     * 挂起一条回滚留痕的「投递动作」。
     * 无重放上下文时立即执行，保持 v1.8.51 的「失败也留痕」语义不变。
     */
    public static void holdRollbackTrace(Runnable dispatchAction) {
        State s = STATE.get();
        if (s == null) {
            dispatchAction.run();
            return;
        }
        s.pending.add(dispatchAction);
    }

    /**
     * 一次尝试结束的终态决策。幂等：重复调用时挂起列表已清空，不会重复投递。
     *
     * @param willRetry 本次失败后是否还会重放；true 表示这是非终态噪音，抑制留痕
     */
    public static void finishAttempt(boolean willRetry) {
        State s = STATE.get();
        if (s == null) {
            return;
        }
        List<Runnable> snapshot = new ArrayList<>(s.pending);
        s.pending.clear();
        if (willRetry) {
            if (!snapshot.isEmpty()) {
                log.debug("[整笔重放] replay={} attempt={}/{} 非终态，抑制 {} 条回滚留痕",
                        s.replayId, s.attempt, s.maxAttempts, snapshot.size());
            }
            return;
        }
        for (Runnable action : snapshot) {
            try {
                action.run();
            } catch (RuntimeException e) {
                // 日志是旁路：投递失败绝不能改写主业务异常，也不能中断后续留痕
                log.warn("[整笔重放] 回滚留痕投递失败: reason={}", e.getMessage());
            }
        }
    }

    /** 给日志描述附加重放关联信息；无重放上下文时原样返回。 */
    public static String decorate(String desc) {
        State s = STATE.get();
        if (s == null) {
            return desc;
        }
        String tag = " [replay=" + s.replayId + " attempt=" + s.attempt + "/" + s.maxAttempts + "]";
        return desc == null ? tag : desc + tag;
    }

    /** 离开重放窗口；必须与 {@link #begin()} 成对且放在 finally 中。 */
    public static void clear() {
        State s = STATE.get();
        if (s == null) {
            return;
        }
        if (--s.depth <= 0) {
            STATE.remove();
        }
    }
}
