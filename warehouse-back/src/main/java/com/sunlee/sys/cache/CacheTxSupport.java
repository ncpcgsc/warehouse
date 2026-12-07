package com.sunlee.sys.cache;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 缓存与事务的一致性支撑（v1.8.51 · CON-04 / CON-05 / CON-06）。
 *
 * <p><b>为什么需要它</b>：v1.8.50 的 C2 只给「商品/客户新增」加了
 * {@code putAfterCommit}，v1.8.48 的 C3 只给 {@code adjustStock} 加了提交后失效；
 * 但两个缓存切面里的 update / delete / batchDelete 仍是 {@code proceed()} 之后
 * <b>立即</b> put/remove。而 Customer / Dept / User 都是类级 {@code @Transactional}，
 * 提交发生在最外层通知返回之后 —— 这些缓存动作全部落在 commit <b>之前</b>：
 * <ul>
 *   <li>提交前 remove、commit 前的并发读回源看到旧值并回填，commit 后无二次失效
 *       → 陈旧缓存最长驻留到 TTL 到期；</li>
 *   <li>提交前 put，事务随后回滚 → 缓存残留一个数据库里根本不存在的实体。</li>
 * </ul>
 *
 * <p><b>统一语义</b>：处在活跃事务中时，把 put / remove 登记为
 * {@link TransactionSynchronization#afterCommit()} 回调；回滚时不触发，缓存与 DB
 * 一起保持旧值。无事务时（直接调用、未进 Spring 事务）退化为立即执行。
 *
 * <p><b>双判定的原因</b>：仅判断 {@code isSynchronizationActive()} 会在
 * 「有同步但无真实事务」的场景误登记回调（该回调可能永远不触发），
 * 必须同时要求 {@code isActualTransactionActive()}。
 *
 * <p>本类是纯 JDK + Spring 事务 API 的横切工具，不依赖任何业务域，
 * 放在 {@code sys.cache} 供 {@code sys} 与 {@code bus} 两侧切面共用，不引入包环。
 */
public final class CacheTxSupport {

    private CacheTxSupport() {
    }

    /** 当前线程是否处于「真实活跃且已开启同步」的事务中 */
    public static boolean inActiveTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive();
    }

    /** 事务提交后写入缓存；无事务时立即写入 */
    public static void putAfterCommit(Map<String, Object> cache, String key, Object value) {
        if (inActiveTransaction()) {
            afterCommit(() -> cache.put(key, value));
        } else {
            cache.put(key, value);
        }
    }

    /** 事务提交后失效单个缓存键；无事务时立即失效 */
    public static void evictAfterCommit(Map<String, Object> cache, String key) {
        if (inActiveTransaction()) {
            afterCommit(() -> cache.remove(key));
        } else {
            cache.remove(key);
        }
    }

    /** 事务提交后执行副作用；无事务时立即执行。图片重命名/删除等磁盘动作复用同一语义。 */
    public static void runAfterCommit(Runnable action) {
        if (inActiveTransaction()) {
            afterCommit(action);
        } else {
            action.run();
        }
    }

    /**
     * 事务提交后批量失效；无事务时立即失效。
     *
     * <p>先快照键列表：{@code afterCommit} 是延迟回调，若直接持有调用方传入的可变
     * {@code Iterable}，回调执行时内容可能已变化，导致漏失效。
     */
    public static void evictAfterCommit(Map<String, Object> cache, Iterable<String> keys) {
        List<String> snapshot = new ArrayList<>();
        keys.forEach(snapshot::add);
        if (inActiveTransaction()) {
            afterCommit(() -> snapshot.forEach(cache::remove));
        } else {
            snapshot.forEach(cache::remove);
        }
    }

    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
