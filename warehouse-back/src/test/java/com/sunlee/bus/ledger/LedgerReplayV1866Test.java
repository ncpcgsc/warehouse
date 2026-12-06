package com.sunlee.bus.ledger;

import com.sunlee.bus.enums.StockChangeTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.66 / H-02 阶段 1：事件回放器纯逻辑门禁。
 *
 * <p><b>为什么是纯逻辑测试</b>：{@link LedgerReplay} 不依赖 Spring 与数据库，
 * 投影规则的正确性可以在内存里用少量事件精确验证；若等数据库集成测试才发现
 * 「领料被重复扣减」「调拨改动了公司总量」这类缺陷，排查成本高一个数量级。
 *
 * <p><b>防恒真</b>：每条断言都给出独立期望值（手工推演的余额），
 * 不使用「用被测代码算出的结果去断言被测代码」的自证写法。
 *
 * @author sunlee
 */
@DisplayName("v1.8.66 账本事件回放器门禁")
class LedgerReplayV1866Test {

    private static final LocalDateTime T1 = LocalDateTime.of(2026, 1, 1, 10, 0, 0);
    private static final LocalDateTime T2 = LocalDateTime.of(2026, 1, 2, 10, 0, 0);
    private static final LocalDateTime T3 = LocalDateTime.of(2026, 1, 3, 10, 0, 0);

    private static LedgerEvent inport(String key, int goodsId, String qty, LocalDateTime t) {
        BigDecimal q = new BigDecimal(qty);
        return LedgerEvent.builder().eventKey(key)
                .sourceType(StockChangeTypeEnum.INPORT).sourceId("RK-" + key).goodsId(goodsId)
                .globalDelta(q).custody(LedgerReplay.CENTER_CUSTOMER_ID, q)
                .eventTime(t).operator("测试").build();
    }

    private static LedgerEvent outbound(String key, int goodsId, String qty, LocalDateTime t) {
        BigDecimal q = new BigDecimal(qty);
        return LedgerEvent.builder().eventKey(key)
                .sourceType(StockChangeTypeEnum.OUTBOUND).sourceId("CK-" + key).goodsId(goodsId)
                .globalDelta(q.negate()).custody(LedgerReplay.CENTER_CUSTOMER_ID, q.negate())
                .eventTime(t).operator("测试").build();
    }

    private static LedgerEvent transfer(String key, int goodsId, int from, int to,
                                        String qty, LocalDateTime t, boolean outLeg) {
        BigDecimal q = new BigDecimal(qty);
        return LedgerEvent.builder().eventKey(key)
                .sourceType(StockChangeTypeEnum.TRANSFER).sourceId("DB-" + key).goodsId(goodsId)
                .globalDelta(BigDecimal.ZERO)
                .custody(outLeg ? from : to, outLeg ? q.negate() : q)
                .eventTime(t).operator("测试").build();
    }

    // ===================== 基础回放 =====================

    @Test
    @DisplayName("R-01 入库 100 + 出库 30 → 全局终态 70，逐笔 after 余额连续")
    void basicInOutReplay() {
        LedgerReplay.Result r = LedgerReplay.replay(List.of(
                inport("e1", 1, "100", T1),
                outbound("e2", 1, "30", T2)));

        assertEquals(0, new BigDecimal("70").compareTo(r.getGlobalFinal().get(1)),
                "终态应为 70（100−30），实际=" + r.getGlobalFinal().get(1));
        assertEquals(0, new BigDecimal("70").compareTo(
                        r.getCustodyFinal().get(new LedgerReplay.CustodyKey(1, LedgerReplay.CENTER_CUSTOMER_ID))),
                "中心仓终态应为 70");

        List<LedgerReplay.ReplayedEvent> evs = r.getEvents();
        assertEquals(2, evs.size());
        assertEquals(0, new BigDecimal("100").compareTo(evs.get(0).getGlobalAfter()), "第 1 笔 after 应为 100");
        assertEquals(0, new BigDecimal("70").compareTo(evs.get(1).getGlobalAfter()), "第 2 笔 after 应为 70");
        assertEquals(1, evs.get(0).getSeqNo(), "seq_no 从 1 开始");
        assertEquals(2, evs.get(1).getSeqNo(), "seq_no 递增");
        assertTrue(r.getFinalNegative().isEmpty(), "终态无负余额");
    }

    @Test
    @DisplayName("R-02 事件顺序与传入顺序无关：乱序传入仍按事件时间回放")
    void orderIsDeterministicRegardlessOfInput() {
        List<LedgerEvent> ordered = List.of(
                inport("e1", 1, "100", T1),
                outbound("e2", 1, "30", T2),
                inport("e3", 1, "5", T3));
        List<LedgerEvent> shuffled = new ArrayList<>(ordered);
        java.util.Collections.reverse(shuffled);

        LedgerReplay.Result a = LedgerReplay.replay(ordered);
        LedgerReplay.Result b = LedgerReplay.replay(shuffled);

        assertEquals(a.getEvents().size(), b.getEvents().size());
        for (int i = 0; i < a.getEvents().size(); i++) {
            assertEquals(a.getEvents().get(i).getEvent().getEventKey(),
                    b.getEvents().get(i).getEvent().getEventKey(),
                    "第 " + i + " 笔事件顺序不一致：排序不是确定性的");
            assertEquals(0, a.getEvents().get(i).getGlobalAfter()
                    .compareTo(b.getEvents().get(i).getGlobalAfter()), "after 余额不一致");
        }
        assertEquals(0, new BigDecimal("75").compareTo(a.getGlobalFinal().get(1)),
                "100−30+5=75");
    }

    @Test
    @DisplayName("R-03 同一秒内多来源：入库先于出库（同秒歧义靠类型优先级消除）")
    void sameSecondOrdersByTypePriority() {
        // 故意把出库放在列表前面；若排序失效，会出现「先扣成负数再补回」
        List<LedgerEvent> evs = List.of(
                outbound("out", 1, "30", T1),
                inport("in", 1, "100", T1));

        LedgerReplay.Result r = LedgerReplay.replay(evs);
        assertEquals("in", r.getEvents().get(0).getEvent().getEventKey(),
                "同秒应先回放入库（优先级 INPORT < OUTBOUND）");
        assertEquals("out", r.getEvents().get(1).getEvent().getEventKey());
        assertTrue(r.getTransientNegativeNotes().isEmpty(),
                "按类型优先级回放不应出现中间负余额");
    }

    // ===================== 调拨 =====================

    @Test
    @DisplayName("R-04 调拨是仓位零和转移：全局不变，仓位一减一增")
    void transferIsZeroSumForGlobal() {
        List<LedgerEvent> evs = List.of(
                inport("in", 1, "100", T1),
                transfer("t-out", 1, LedgerReplay.CENTER_CUSTOMER_ID, 2001, "40", T2, true),
                transfer("t-in", 1, LedgerReplay.CENTER_CUSTOMER_ID, 2001, "40", T2, false));

        LedgerReplay.Result r = LedgerReplay.replay(evs);
        assertEquals(0, new BigDecimal("100").compareTo(r.getGlobalFinal().get(1)),
                "调拨不得改变公司总量，仍应为 100");
        assertEquals(0, new BigDecimal("60").compareTo(r.getCustodyFinal()
                .get(new LedgerReplay.CustodyKey(1, LedgerReplay.CENTER_CUSTOMER_ID))), "中心仓 100−40=60");
        assertEquals(0, new BigDecimal("40").compareTo(r.getCustodyFinal()
                .get(new LedgerReplay.CustodyKey(1, 2001))), "调入部门 +40");
        assertEquals(0, r.globalNetTotal().compareTo(r.custodyNetTotal()),
                "全局净额必须等于仓位合计（账本自洽）");
    }

    @Test
    @DisplayName("R-05 全局净额与仓位合计恒等（含调拨/盘点混合）")
    void globalEqualsCustodyTotal() {
        List<LedgerEvent> evs = List.of(
                inport("in", 1, "100", T1),
                outbound("out", 1, "30", T2),
                transfer("t-out", 1, LedgerReplay.CENTER_CUSTOMER_ID, 2001, "25", T3, true),
                transfer("t-in", 1, LedgerReplay.CENTER_CUSTOMER_ID, 2001, "25", T3, false),
                LedgerEvent.builder().eventKey("st").sourceType(StockChangeTypeEnum.STOCKTAKE)
                        .sourceId("PD-1").goodsId(1).globalDelta(new BigDecimal("-3"))
                        .custody(LedgerReplay.CENTER_CUSTOMER_ID, new BigDecimal("-3"))
                        .eventTime(T3).operator("测试").build());

        LedgerReplay.Result r = LedgerReplay.replay(evs);
        assertEquals(0, r.globalNetTotal().compareTo(r.custodyNetTotal()),
                "全局=" + r.globalNetTotal() + " 仓位=" + r.custodyNetTotal());
        assertEquals(0, new BigDecimal("67").compareTo(r.getGlobalFinal().get(1)),
                "100−30−3=67（调拨不计入全局）");
    }

    // ===================== 幂等与 fail-closed =====================

    @Test
    @DisplayName("R-06 事件键重复必须抛异常（重建幂等性被破坏时 fail-closed）")
    void duplicateEventKeyFailsClosed() {
        List<LedgerEvent> evs = List.of(
                inport("dup", 1, "100", T1),
                inport("dup", 1, "100", T1));
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> LedgerReplay.replay(evs));
        assertTrue(ex.getMessage().contains("事件键重复"), "实际=" + ex.getMessage());
    }

    @Test
    @DisplayName("R-07 中间负余额允许（补录历史单据），终态负余额必须拒绝")
    void transientNegativeAllowedButFinalRejected() {
        // 先出库后入库：按业务时间回放会出现中间负余额
        LedgerReplay.Result transientOk = LedgerReplay.replay(List.of(
                outbound("out", 1, "30", T1),
                inport("in", 1, "100", T2)));
        assertFalse(transientOk.getTransientNegativeNotes().isEmpty(),
                "应记录中间负余额提示");
        assertTrue(transientOk.getFinalNegative().isEmpty(), "终态为正，不阻断");
        assertEquals(0, new BigDecimal("70").compareTo(transientOk.getGlobalFinal().get(1)));

        // 终态为负：必须进 finalNegative
        LedgerReplay.Result finalNeg = LedgerReplay.replay(List.of(
                inport("in", 1, "10", T1),
                outbound("out", 1, "30", T2)));
        assertFalse(finalNeg.getFinalNegative().isEmpty(), "终态 −20 必须被识别为阻断项");
        assertTrue(finalNeg.getFinalNegative().get(0).contains("终态公司总量为负"),
                "实际=" + finalNeg.getFinalNegative().get(0));
    }

    @Test
    @DisplayName("R-08 空事件列表回放得到全零结果，不抛异常")
    void emptyReplayIsSafe() {
        LedgerReplay.Result r = LedgerReplay.replay(List.of());
        assertTrue(r.getEvents().isEmpty());
        assertTrue(r.getGlobalFinal().isEmpty());
        assertEquals(0, BigDecimal.ZERO.compareTo(r.globalNetTotal()));
    }

    @Test
    @DisplayName("R-09 回放不修改入参列表（预检需并排比对原始顺序）")
    void replayDoesNotMutateInput() {
        List<LedgerEvent> input = new ArrayList<>(List.of(
                outbound("out", 1, "30", T2),
                inport("in", 1, "100", T1)));
        String firstKeyBefore = input.get(0).getEventKey();
        LedgerReplay.replay(input);
        assertEquals(firstKeyBefore, input.get(0).getEventKey(), "入参顺序被修改");
        assertEquals("out", input.get(0).getEventKey(), "入参首元素应保持原样");
    }

    // ===================== 事件构造的 fail-closed =====================

    @Test
    @DisplayName("R-10 事件缺 eventKey / sourceId / eventTime / goodsId 任一项即拒绝构造")
    void builderRejectsIncompleteEvents() {
        assertThrows(IllegalStateException.class, () -> LedgerEvent.builder()
                .sourceType(StockChangeTypeEnum.INPORT).sourceId("RK-1").goodsId(1)
                .globalDelta(BigDecimal.ONE).eventTime(T1).build(),
                "缺 eventKey 必须拒绝");
        assertThrows(IllegalStateException.class, () -> LedgerEvent.builder()
                .eventKey("k").sourceType(StockChangeTypeEnum.INPORT).goodsId(1)
                .globalDelta(BigDecimal.ONE).eventTime(T1).build(),
                "缺 sourceId 必须拒绝（不得写泛化名称）");
        assertThrows(IllegalStateException.class, () -> LedgerEvent.builder()
                .eventKey("k").sourceType(StockChangeTypeEnum.INPORT).sourceId("RK-1").goodsId(1)
                .globalDelta(BigDecimal.ONE).build(),
                "缺 eventTime 必须拒绝（无法确定性排序）");
        assertThrows(IllegalStateException.class, () -> LedgerEvent.builder()
                .eventKey("k").sourceType(StockChangeTypeEnum.INPORT).sourceId("RK-1")
                .globalDelta(BigDecimal.ONE).eventTime(T1).build(),
                "缺 goodsId 必须拒绝");
        assertThrows(IllegalStateException.class, () -> LedgerEvent.builder()
                .eventKey("k").sourceType(StockChangeTypeEnum.INPORT).sourceId("RK-1").goodsId(1)
                .globalDelta(BigDecimal.ONE).custody(null, BigDecimal.ONE).eventTime(T1).build(),
                "仓位变动非零但未指定仓位必须拒绝");
    }

    // ===================== 多商品隔离 =====================

    @Test
    @DisplayName("R-11 多商品余额互不串号")
    void multipleGoodsAreIsolated() {
        LedgerReplay.Result r = LedgerReplay.replay(List.of(
                inport("a1", 1, "100", T1),
                inport("b1", 2, "50", T1),
                outbound("a2", 1, "20", T2)));

        Map<Integer, BigDecimal> g = r.getGlobalFinal();
        assertEquals(0, new BigDecimal("80").compareTo(g.get(1)), "商品 1 应为 80");
        assertEquals(0, new BigDecimal("50").compareTo(g.get(2)), "商品 2 应为 50（未受商品 1 出库影响）");
        assertNotEquals(g.get(1), g.get(2), "两个商品余额不应相同");
    }
}
