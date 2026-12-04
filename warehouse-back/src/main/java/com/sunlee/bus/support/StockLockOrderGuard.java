package com.sunlee.bus.support;


import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 库存加锁顺序契约守卫（v1.8.52 / C-02）。
 *
 * <p><b>为什么需要它</b>：{@code GoodsServiceImpl#adjustStock} 每次只对<b>一行</b>
 * {@code bus_goods} 加写锁，因此「两个请求调整同一个商品」不存在死锁。
 * 死锁只会来自<b>一张单据内对多个商品按不同顺序取锁</b>：
 *
 * <pre>
 *   调拨单 A（明细 商品1, 商品2）        出库单 B（明细 商品2, 商品1）
 *     t1: 锁 商品1  ──────┐                t1: 锁 商品2  ──────┐
 *     t2: 等 商品2  ←─────┼── 已被 B 持有   t2: 等 商品1  ←─────┼── 已被 A 持有
 *                          └─ 环路 ────────────────────────────┘
 * </pre>
 *
 * <p>v1.8.51 已在 {@code TransferServiceImpl} 内部按 {@code goodsid} 排序（局部止血），
 * 但那只是<b>单张单据内</b>的有序；跨单据类型（调拨 × 出库 × 盘点）仍可能交叉。
 * 本类把「同一事务内必须按 {@code goodsId} 升序取锁」提升为<b>可运行时验证的契约</b>。
 *
 * <p><b>语义</b>：本类<b>不改变任何业务行为</b>。它按事务记录已取锁的 {@code goodsId} 序列，
 * 一旦发现降序（新 goodsId 小于上一个）即记 ERROR 并累加计数器；仅当
 * {@code stock.lock-order.strict=true} 时才抛异常（默认关闭，供 test profile 与排查期开启）。
 * 真正的修复在调用方——各单据已按 {@code goodsId} 升序处理明细。
 *
 * <p><b>ThreadLocal 清理</b>：序列绑定在<b>事务</b>上，通过 {@code afterCompletion} 回调清除，
 * 避免线程复用（Tomcat 线程池）把上一个事务的序列带进下一个事务造成误报。
 * 无事务上下文（如直接单测调用）时退化为「本次调用自成一序列」，不做跨调用比较。
 */
@Component
@Slf4j
public class StockLockOrderGuard {

    /** 当前线程当前事务内「上一个被加锁的商品 ID」 */
    private static final ThreadLocal<Integer> LAST_LOCKED_GOODS_ID = new ThreadLocal<>();

    /**
     * 当前线程是否已为<b>本事务</b>登记过清理回调。
     *
     * <p>v1.8.60 新增：用于「首次进入事务」判定。原先只在 {@code prev == null} 时登记回调，
     * 一旦游标来自无事务路径的残留，后续事务内就再也不会登记清理，游标将长期滞留在线程上。
     */
    private static final ThreadLocal<Boolean> CLEANUP_BOUND = new ThreadLocal<>();

    /** 违规累计次数（进程级，供运维观测与回归脚本断言） */
    private final AtomicLong violationCount = new AtomicLong();

    /**
     * 严格模式：违规时抛 {@code BusinessException} 而非仅告警。
     *
     * <p>默认 <b>false</b>——生产环境宁可告警也不阻断业务；test profile 置 true，
     * 让违规在回归时立刻暴露，而不是等生产上真的死锁。
     */
    @Value("${stock.lock-order.strict:false}")
    private boolean strict;

    /**
     * 登记一次库存加锁，并校验事务内的加锁序是否单调递增。
     *
     * @param goodsId 即将被加锁的商品 ID（{@code null} 直接忽略）
     */
    public void check(Integer goodsId) {
        if (goodsId == null) {
            return;
        }
        // v1.8.60：本线程首次在事务内登记时，丢弃「无事务期残留」的陈旧基准。
        // 原实现下，若某条无事务路径（如纯查询）调用过 check()，游标会跨请求滞留在
        // Tomcat 复用线程上；下一个事务请求会拿上一个请求的 goodsId 作基准比较，
        // 产生跨请求误报，且因 prev != null 永远不再登记清理，游标长期不释放。
        // 注意：无事务上下文的行为刻意保持不变（仍按调用序列判定），
        // 否则依赖该语义的单测与排查脚本会失效。
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && !Boolean.TRUE.equals(CLEANUP_BOUND.get())) {
            LAST_LOCKED_GOODS_ID.remove();
            CLEANUP_BOUND.set(Boolean.TRUE);
            bindCleanupToTransaction();
        }

        Integer prev = LAST_LOCKED_GOODS_ID.get();
        if (prev == null) {
            LAST_LOCKED_GOODS_ID.set(goodsId);
            return;
        }
        // 先更新游标再判定：保证每步都比较「相邻两次」，违规后不会持续用陈旧基准误报
        LAST_LOCKED_GOODS_ID.set(goodsId);
        if (goodsId < prev) {
            long n = violationCount.incrementAndGet();
            log.error("[库存加锁序违规] 商品 {} < 上一商品 {}（同一事务内第 {} 次违规）："
                            + "库存加锁必须按 goodsId 升序，否则与其它单据交叉取锁时可能形成死锁环路。"
                            + "调用方应对明细按 goodsId 升序排序后再逐条 adjustStock。",
                    goodsId, prev, n);
            if (strict) {
                throw new com.sunlee.sys.exception.BusinessException(
                        "内部错误：库存加锁顺序违规（同一事务内应按 goodsId 升序取锁）");
            }
        }
    }

    /** 违规累计次数（测试与运维观测用） */
    public long violationCount() {
        return violationCount.get();
    }

    /** 当前严格模式开关状态 */
    public boolean isStrict() {
        return strict;
    }

    /**
     * 把 ThreadLocal 的清理挂到当前事务的完成回调上。
     *
     * <p>无活动事务同步时（例如被直接 new 出来单测调用）不注册，
     * 此时序列随调用方线程存活——已知且可接受，因为脱离事务后单条 UPDATE
     * 的锁在语句结束即释放，不存在跨语句加锁序问题。
     *
     * <p>v1.8.60：回调同时清除 {@link #CLEANUP_BOUND}，保证下一个事务会重新走
     * 「首次进入事务」的登记与陈旧基准清理。
     */
    private void bindCleanupToTransaction() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                LAST_LOCKED_GOODS_ID.remove();
                CLEANUP_BOUND.remove();
            }
        });
    }
}
