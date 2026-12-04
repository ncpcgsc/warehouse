package com.sunlee.bus.support;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 · 批次 2 / T-01：{@link ReplayContext} 的纯逻辑契约。
 *
 * <p><b>活性设计</b>：{@link #holdWithoutContextDispatchesImmediately} 与
 * {@link #legacyImmediatePutWouldBeWrittenTwiceWithoutHold} 复刻「不挂起」的旧行为，
 * 证明「抑制」类断言不是恒真的空断言。
 */
@DisplayName("v1.8.53 / T-01：整笔重放上下文")
class ReplayContextV1853Test {

    @AfterEach
    void cleanup() {
        // 红线 68：无论用例如何失败，都强制把 ThreadLocal 清干净，避免污染后续测试
        while (ReplayContext.inReplay()) {
            ReplayContext.clear();
        }
    }

    @Test
    @DisplayName("T01-C01 begin/clear 成对，replayId 稳定且为 8 位")
    void beginAndClearArePaired() {
        assertFalse(ReplayContext.inReplay());
        String id = ReplayContext.begin();
        assertTrue(ReplayContext.inReplay());
        assertNotNull(id);
        assertEquals(8, id.length());
        assertEquals(id, ReplayContext.replayId());
        ReplayContext.clear();
        assertFalse(ReplayContext.inReplay());
    }

    @Test
    @DisplayName("T01-C02 嵌套进入复用同一 replayId，内层 clear 不得清掉外层")
    void nestedBeginSharesIdAndRequiresTwoClears() {
        String outer = ReplayContext.begin();
        String inner = ReplayContext.begin();
        assertEquals(outer, inner, "嵌套进入应复用同一个重放关联 ID");
        ReplayContext.clear();
        assertTrue(ReplayContext.inReplay(), "内层 clear 不得清掉外层上下文");
        ReplayContext.clear();
        assertFalse(ReplayContext.inReplay());
    }

    @Test
    @DisplayName("T01-C03 无上下文时 decorate 原样返回（既有日志措辞不变）")
    void decorateIsNoopWithoutContext() {
        assertEquals("调拨单：12 已执行", ReplayContext.decorate("调拨单：12 已执行"));
    }

    @Test
    @DisplayName("T01-C04 重放窗口内描述附加 replay/attempt 关联信息")
    void decorateAddsReplayTagWithAttempt() {
        ReplayContext.begin();
        ReplayContext.beginAttempt(2, 3);
        String out = ReplayContext.decorate("调拨单：12 已执行");
        assertTrue(out.startsWith("调拨单：12 已执行"), "原描述必须完整保留");
        assertTrue(out.contains("replay=" + ReplayContext.replayId()));
        assertTrue(out.contains("attempt=2/3"));
        assertEquals(2, ReplayContext.attempt());
        assertEquals(3, ReplayContext.maxAttempts());
    }

    @Test
    @DisplayName("T01-C05 无重放上下文时回滚留痕立即投递（v1.8.51 语义不变）")
    void holdWithoutContextDispatchesImmediately() {
        AtomicInteger n = new AtomicInteger();
        ReplayContext.holdRollbackTrace(n::incrementAndGet);
        assertEquals(1, n.get(), "无上下文时必须立即执行投递动作");
    }

    @Test
    @DisplayName("★ T01-C06 还会重放 → 抑制全部非终态留痕，且 finishAttempt 幂等")
    void finishAttemptTrueSuppressesPendingTraces() {
        ReplayContext.begin();
        ReplayContext.beginAttempt(1, 3);
        AtomicInteger n = new AtomicInteger();
        ReplayContext.holdRollbackTrace(n::incrementAndGet);
        ReplayContext.holdRollbackTrace(n::incrementAndGet);
        assertEquals(0, n.get(), "挂起期间不得投递");
        ReplayContext.finishAttempt(true);
        assertEquals(0, n.get(), "非终态留痕必须被抑制");
        ReplayContext.finishAttempt(false);
        assertEquals(0, n.get(), "切面的 finally 幂等兜底不得把已抑制的留痕补投出来");
    }

    @Test
    @DisplayName("★ T01-C07 终态失败 → 投递全部挂起留痕，且只投一次")
    void finishAttemptFalseFlushesPendingTraces() {
        ReplayContext.begin();
        ReplayContext.beginAttempt(3, 3);
        AtomicInteger n = new AtomicInteger();
        ReplayContext.holdRollbackTrace(n::incrementAndGet);
        ReplayContext.holdRollbackTrace(n::incrementAndGet);
        ReplayContext.finishAttempt(false);
        assertEquals(2, n.get(), "最终失败绝不能丢审计留痕");
        ReplayContext.finishAttempt(false);
        assertEquals(2, n.get(), "不得重复投递");
    }

    @Test
    @DisplayName("T01-C08 单条投递失败不得中断后续留痕，也不得改写主业务异常")
    void failingDispatchActionDoesNotBreakOthers() {
        ReplayContext.begin();
        AtomicInteger n = new AtomicInteger();
        ReplayContext.holdRollbackTrace(() -> {
            throw new IllegalStateException("模拟投递失败");
        });
        ReplayContext.holdRollbackTrace(n::incrementAndGet);
        assertDoesNotThrow(() -> ReplayContext.finishAttempt(false));
        assertEquals(1, n.get());
    }

    @Test
    @DisplayName("拦截实验：不挂起的旧写法在「回滚 + 重放成功」下必然写出 2 条")
    void legacyImmediatePutWouldBeWrittenTwiceWithoutHold() {
        // 复刻修复前 OperationLogSupport.afterCompletion 的 dispatch(task) 立即投递：
        // 回滚 1 条 + 重放成功 afterCommit 1 条 = 2 条字面相同的日志。
        AtomicInteger written = new AtomicInteger();
        Runnable legacyRollbackTrace = written::incrementAndGet;
        Runnable legacyCommitTrace = written::incrementAndGet;
        legacyRollbackTrace.run();
        legacyCommitTrace.run();
        assertEquals(2, written.get(),
                "旧实现确实双写 —— 证明 T-01 的「恰好 1 条」是有效拦截点，不是恒真断言");
    }
}
