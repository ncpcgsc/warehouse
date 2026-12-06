package com.sunlee.bus.ledger;

import com.sunlee.bus.enums.StockChangeTypeEnum;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 单条库存事件（v1.8.66 / H-02 阶段 1）——「凭证 → 事件」投影的最小单元。
 *
 * <p><b>为什么需要它</b>：现有 {@code StockRecomputeService} 直接用
 * {@code Σbus_inport − Σbus_sales} 得到余额，跳过了「事件」这一层，
 * 因而无法表达退货出库、退库、盘点调账、部门调拨，也无从产生可审计流水。
 * 完整事件口径要求先由全部有效凭证投影出事件序列，再由事件序列回放出余额。
 *
 * <p><b>一条事件同时携带两套账的变动量</b>：
 * <ul>
 *   <li>{@link #globalDelta} —— 公司总量 {@code bus_goods.number} 的变动；</li>
 *   <li>{@link #custodyDelta} + {@link #custodyCustomerId} —— 某仓位
 *       {@code bus_stock(goods_id, customer_id)} 的变动。</li>
 * </ul>
 * 部门调拨是仓位间的零和转移，因此它的 {@code globalDelta} 为 0，
 * 而两条仓位腿各带一个 {@code custodyDelta}。为保持「一条事件一条仓位腿」，
 * 调拨会投影成<b>两条</b>事件（调出腿 / 调入腿），{@code eventKey} 以
 * {@code :OUT} / {@code :IN} 区分。
 *
 * <p><b>不可变性</b>：本类字段全部 final，回放过程只读不写，
 * 避免「投影阶段悄悄改了事件」这类难以追溯的缺陷。
 *
 * @author sunlee
 */
public final class LedgerEvent {

    private final String eventKey;
    private final StockChangeTypeEnum sourceType;
    private final String sourceId;
    private final Integer goodsId;
    private final BigDecimal globalDelta;
    private final Integer custodyCustomerId;
    private final BigDecimal custodyDelta;
    private final LocalDateTime eventTime;
    private final String operator;
    private final String remark;
    /** 明细行主键（无明细的单据取 0），仅用于同一事件时间内的确定性排序 */
    private final long detailId;

    private LedgerEvent(Builder b) {
        this.eventKey = b.eventKey;
        this.sourceType = b.sourceType;
        this.sourceId = b.sourceId;
        this.goodsId = b.goodsId;
        this.globalDelta = b.globalDelta;
        this.custodyCustomerId = b.custodyCustomerId;
        this.custodyDelta = b.custodyDelta;
        this.eventTime = b.eventTime;
        this.operator = b.operator;
        this.remark = b.remark;
        this.detailId = b.detailId;
    }

    public String getEventKey() {
        return eventKey;
    }

    public StockChangeTypeEnum getSourceType() {
        return sourceType;
    }

    public String getSourceId() {
        return sourceId;
    }

    public Integer getGoodsId() {
        return goodsId;
    }

    /** 公司总量变动量（带符号）；调拨为 0 */
    public BigDecimal getGlobalDelta() {
        return globalDelta;
    }

    /** 仓位 ID；999999 为中心仓 */
    public Integer getCustodyCustomerId() {
        return custodyCustomerId;
    }

    /** 该仓位的变动量（带符号） */
    public BigDecimal getCustodyDelta() {
        return custodyDelta;
    }

    public LocalDateTime getEventTime() {
        return eventTime;
    }

    public String getOperator() {
        return operator;
    }

    public String getRemark() {
        return remark;
    }

    public long getDetailId() {
        return detailId;
    }

    @Override
    public String toString() {
        return "LedgerEvent{" + eventKey + ", goods=" + goodsId
                + ", global=" + globalDelta + ", custody=" + custodyCustomerId + ":" + custodyDelta
                + ", at=" + eventTime + '}';
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 事件构造器。必填项在 {@link #build()} 中统一 fail-closed 校验。 */
    public static final class Builder {
        private String eventKey;
        private StockChangeTypeEnum sourceType;
        private String sourceId;
        private Integer goodsId;
        private BigDecimal globalDelta = BigDecimal.ZERO;
        private Integer custodyCustomerId;
        private BigDecimal custodyDelta = BigDecimal.ZERO;
        private LocalDateTime eventTime;
        private String operator;
        private String remark;
        private long detailId;

        public Builder eventKey(String v) {
            this.eventKey = v;
            return this;
        }

        public Builder sourceType(StockChangeTypeEnum v) {
            this.sourceType = v;
            return this;
        }

        public Builder sourceId(String v) {
            this.sourceId = v;
            return this;
        }

        public Builder goodsId(Integer v) {
            this.goodsId = v;
            return this;
        }

        public Builder globalDelta(BigDecimal v) {
            this.globalDelta = v;
            return this;
        }

        public Builder custody(Integer customerId, BigDecimal delta) {
            this.custodyCustomerId = customerId;
            this.custodyDelta = delta;
            return this;
        }

        public Builder eventTime(LocalDateTime v) {
            this.eventTime = v;
            return this;
        }

        public Builder operator(String v) {
            this.operator = v;
            return this;
        }

        public Builder remark(String v) {
            this.remark = v;
            return this;
        }

        public Builder detailId(long v) {
            this.detailId = v;
            return this;
        }

        /**
         * 构造事件；任一必填项缺失即抛 {@link IllegalStateException}。
         *
         * <p>刻意<b>不</b>静默补默认值：事件键、来源类型、凭证 ID、商品 ID、
         * 事件时间缺一不可 —— 缺了任何一项，这条事件就无法回溯到凭证，
         * 账本会失去自证能力。
         */
        public LedgerEvent build() {
            require(eventKey != null && !eventKey.isBlank(), "eventKey 不能为空");
            require(sourceType != null, "sourceType 不能为空");
            require(sourceId != null && !sourceId.isBlank(), "sourceId 不能为空（必须写真实凭证ID）");
            require(goodsId != null, "goodsId 不能为空");
            require(eventTime != null, "eventTime 不能为空");
            require(globalDelta != null, "globalDelta 不能为空");
            require(custodyDelta != null, "custodyDelta 不能为空");
            if (custodyDelta.compareTo(BigDecimal.ZERO) != 0) {
                require(custodyCustomerId != null, "custodyDelta 非零时 custodyCustomerId 不能为空");
            }
            return new LedgerEvent(this);
        }

        private static void require(boolean ok, String msg) {
            if (!ok) {
                throw new IllegalStateException(msg);
            }
        }
    }
}
