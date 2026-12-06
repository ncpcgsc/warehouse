package com.sunlee.bus.ledger;

import com.sunlee.bus.enums.StockChangeTypeEnum;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 事件序列回放器（v1.8.66 / H-02 阶段 1）—— <b>纯函数，不依赖 Spring / 数据库</b>。
 *
 * <p><b>职责</b>：把 {@link LedgerEvent} 序列按确定性顺序回放，
 * 逐笔算出全局库存与部门仓位结存的「变动后余额」，并给出终态余额。
 *
 * <p><b>为什么必须确定性排序</b>：同一秒内可能有多笔事件（例如同一分钟内的
 * 入库与出库）。若依赖数据库返回顺序，重建结果会随执行计划漂移，
 * 两次重建得到的 {@code after_number} 不同 —— 账本就失去了可复核性。
 * 排序键固定为「事件时间 → 来源类型优先级 → 凭证 ID → 明细 ID → 事件键」，
 * 五级全序，保证任意两次重建逐行一致。
 *
 * <p><b>排序优先级不代表历史真实顺序</b>：它只是让投影可复现。
 * 重建出的流水必须标记 {@code is_rebuilt=1}，文档与界面注明「按现存凭证重建」，
 * 不得伪装成从未中断的原始流水（历史改单、取消、原始提交顺序均无法还原）。
 *
 * <p><b>中间负余额允许、终态负余额拒绝</b>：系统支持补录历史单据，
 * 按业务时间重放完全可能出现「先出库后入库」的暂时性负余额，
 * 那是数据录入顺序问题而非账本损坏；但终态为负必须 fail-closed，
 * 因为它意味着现存凭证本身自相矛盾。
 *
 * @author sunlee
 */
public final class LedgerReplay {

    /** 中心仓（总库）ID，与 {@code ExcelDataSchema.CENTER_CUSTOMER_ID} 一致 */
    public static final int CENTER_CUSTOMER_ID = 999999;

    /**
     * 同秒事件的来源类型优先级（数值小者先回放）。
     *
     * <p>顺序依据：先入库后出库 → 先出库后退货 → 盘点调账最后。
     * 这样在同秒场景下，余额轨迹最贴近业务直觉，也便于人工核对。
     */
    private static int typePriority(StockChangeTypeEnum t) {
        return switch (t) {
            case INPORT -> 10;
            case OUTBOUND -> 20;
            case REQUISITION -> 25;
            case OUTPORT -> 30;
            case OUTBOUND_RETURN -> 40;
            case TRANSFER -> 50;
            case STOCKTAKE -> 60;
            case OTHER -> 90;
        };
    }

    /** 回放结果。 */
    public static final class Result {
        /** 按回放顺序排列的事件（已补齐 afterNumber 语义，可直接落库） */
        private final List<ReplayedEvent> events;
        /** 商品ID → 终态公司总量 */
        private final Map<Integer, BigDecimal> globalFinal;
        /** (商品ID, 仓位ID) → 终态仓位结存 */
        private final Map<CustodyKey, BigDecimal> custodyFinal;
        /** 回放过程中出现过负余额的 (商品, 仓位) 轨迹（仅提示，不阻断） */
        private final List<String> transientNegativeNotes;
        /** 终态为负的条目（必须 fail-closed） */
        private final List<String> finalNegative;

        Result(List<ReplayedEvent> events,
               Map<Integer, BigDecimal> globalFinal,
               Map<CustodyKey, BigDecimal> custodyFinal,
               List<String> transientNegativeNotes,
               List<String> finalNegative) {
            this.events = events;
            this.globalFinal = globalFinal;
            this.custodyFinal = custodyFinal;
            this.transientNegativeNotes = transientNegativeNotes;
            this.finalNegative = finalNegative;
        }

        public List<ReplayedEvent> getEvents() {
            return events;
        }

        public Map<Integer, BigDecimal> getGlobalFinal() {
            return globalFinal;
        }

        public Map<CustodyKey, BigDecimal> getCustodyFinal() {
            return custodyFinal;
        }

        public List<String> getTransientNegativeNotes() {
            return transientNegativeNotes;
        }

        public List<String> getFinalNegative() {
            return finalNegative;
        }

        /** 全部事件的全局净额合计 */
        public BigDecimal globalNetTotal() {
            BigDecimal sum = BigDecimal.ZERO;
            for (BigDecimal v : globalFinal.values()) {
                sum = sum.add(v);
            }
            return sum;
        }

        /** 全部仓位的结存合计（应与 {@link #globalNetTotal()} 相等） */
        public BigDecimal custodyNetTotal() {
            BigDecimal sum = BigDecimal.ZERO;
            for (BigDecimal v : custodyFinal.values()) {
                sum = sum.add(v);
            }
            return sum;
        }
    }

    /** 回放后的事件：附带两套账各自的「变动后余额」。 */
    public static final class ReplayedEvent {
        private final LedgerEvent event;
        private final BigDecimal globalAfter;
        private final BigDecimal custodyAfter;
        private final int seqNo;

        ReplayedEvent(LedgerEvent event, BigDecimal globalAfter, BigDecimal custodyAfter, int seqNo) {
            this.event = event;
            this.globalAfter = globalAfter;
            this.custodyAfter = custodyAfter;
            this.seqNo = seqNo;
        }

        public LedgerEvent getEvent() {
            return event;
        }

        public BigDecimal getGlobalAfter() {
            return globalAfter;
        }

        public BigDecimal getCustodyAfter() {
            return custodyAfter;
        }

        public int getSeqNo() {
            return seqNo;
        }
    }

    /** 仓位键（商品 × 仓位）。 */
    public static final class CustodyKey implements Comparable<CustodyKey> {
        private final int goodsId;
        private final int customerId;

        public CustodyKey(int goodsId, int customerId) {
            this.goodsId = goodsId;
            this.customerId = customerId;
        }

        public int getGoodsId() {
            return goodsId;
        }

        public int getCustomerId() {
            return customerId;
        }

        @Override
        public int compareTo(CustodyKey o) {
            int c = Integer.compare(this.goodsId, o.goodsId);
            return c != 0 ? c : Integer.compare(this.customerId, o.customerId);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof CustodyKey other)) {
                return false;
            }
            return goodsId == other.goodsId && customerId == other.customerId;
        }

        @Override
        public int hashCode() {
            return 31 * goodsId + customerId;
        }

        @Override
        public String toString() {
            return "goods=" + goodsId + ",pos=" + customerId;
        }
    }

    /** 确定性全序比较器（五级排序键）。 */
    private static final Comparator<LedgerEvent> DETERMINISTIC_ORDER = Comparator
            .comparing(LedgerEvent::getEventTime)
            .thenComparingInt(e -> typePriority(e.getSourceType()))
            .thenComparing(LedgerEvent::getSourceId)
            .thenComparingLong(LedgerEvent::getDetailId)
            .thenComparing(LedgerEvent::getEventKey);

    private LedgerReplay() {
        throw new AssertionError("工具类，禁止实例化");
    }

    /**
     * 回放事件序列。
     *
     * <p><b>不修改入参</b>：先复制再排序，调用方传入的列表顺序保持不变
     * （便于预检把「数据库原始顺序」与「回放顺序」并排比对）。
     *
     * @param events 事件列表；允许为空（返回全零结果）
     * @return 回放结果，含逐笔 after 余额与终态
     * @throws IllegalStateException 事件键重复时抛出（幂等性被破坏，必须 fail-closed）
     */
    public static Result replay(List<LedgerEvent> events) {
        List<LedgerEvent> ordered = new ArrayList<>(events == null ? List.of() : events);
        ordered.sort(DETERMINISTIC_ORDER);

        Map<String, LedgerEvent> seenKeys = new HashMap<>(Math.max(16, ordered.size() * 2));
        Map<Integer, BigDecimal> global = new TreeMap<>();
        Map<CustodyKey, BigDecimal> custody = new TreeMap<>();
        List<ReplayedEvent> out = new ArrayList<>(ordered.size());
        List<String> transientNotes = new ArrayList<>();

        int seq = 0;
        for (LedgerEvent e : ordered) {
            LedgerEvent dup = seenKeys.put(e.getEventKey(), e);
            if (dup != null) {
                // 事件键是重建幂等的唯一依据；重复意味着投影规则或凭证数据有缺陷，
                // 静默去重会让「少记一笔」与「多记一笔」变得不可区分。
                throw new IllegalStateException("事件键重复，重建不幂等：" + e.getEventKey());
            }
            seq++;

            BigDecimal g = global.getOrDefault(e.getGoodsId(), BigDecimal.ZERO)
                    .add(e.getGlobalDelta());
            global.put(e.getGoodsId(), g);

            BigDecimal cAfter = null;
            if (e.getCustodyCustomerId() != null) {
                CustodyKey key = new CustodyKey(e.getGoodsId(), e.getCustodyCustomerId());
                cAfter = custody.getOrDefault(key, BigDecimal.ZERO).add(e.getCustodyDelta());
                custody.put(key, cAfter);
                if (cAfter.compareTo(BigDecimal.ZERO) < 0 && transientNotes.size() < 50) {
                    transientNotes.add("回放途中仓位余额为负（允许，终态为准）：" + e.getEventKey()
                            + " → " + key + " = " + cAfter);
                }
            }
            out.add(new ReplayedEvent(e, g, cAfter, seq));
        }

        List<String> finalNegative = new ArrayList<>();
        for (Map.Entry<Integer, BigDecimal> en : global.entrySet()) {
            if (en.getValue().compareTo(BigDecimal.ZERO) < 0) {
                finalNegative.add("终态公司总量为负：goods=" + en.getKey() + " = " + en.getValue());
            }
        }
        for (Map.Entry<CustodyKey, BigDecimal> en : custody.entrySet()) {
            if (en.getValue().compareTo(BigDecimal.ZERO) < 0) {
                finalNegative.add("终态仓位结存为负：" + en.getKey() + " = " + en.getValue());
            }
        }

        return new Result(out, new LinkedHashMap<>(global), new LinkedHashMap<>(custody),
                transientNotes, finalNegative);
    }
}
