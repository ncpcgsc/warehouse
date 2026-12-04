package com.sunlee.sys.cache;

import com.github.benmanes.caffeine.cache.Caffeine;

import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * @Author: sunlee
 * @Date: 2026/03/100 18:05
 */
public class CachePool {

    /**
     * 所有的缓存数据放到这个 CACHE_CONTAINER，类似于 redis。
     * 使用 Caffeine 缓存（带 maximumSize 容量淘汰 + expireAfterWrite 30 分钟 TTL），
     * 替换原先无界的 ConcurrentHashMap，避免长期运行内存只增不减。
     * asMap() 返回 ConcurrentMap 视图，put/get/remove 行为不变，BusinessCacheAspect/CacheAspect 无需改动。
     *
     * <p><b>v1.8.60 / PERF-04 容量 1000 → 5000</b>：现场商品主键已到 3078~5851 段，
     * 原 1000 的容量意味着「商品缓存永远装不下全部商品」，热点商品反复被淘汰，
     * 命中率低而每次未命中都要回源 + 写缓存；同时切面每次命中/未命中都打 INFO 日志，
     * 缓存收益被日志开销抵消（日志已于本版降为 DEBUG）。容量按「商品 + 客户 + 部门 + 用户
     * 全部主数据可同时驻留」取值，条目为轻量实体副本，5000 条的内存占用可忽略。
     */
    private static final com.github.benmanes.caffeine.cache.Cache<String, Object> CACHE =
            Caffeine.newBuilder()
                    .maximumSize(5000)
                    .expireAfterWrite(30, TimeUnit.MINUTES)
                    .build();

    public static final Map<String, Object> CACHE_CONTAINER = CACHE.asMap();

    /**
     * v1.8.53 / C-01：业务主数据缓存前缀，与 BusinessCacheAspect 的
     * CACHE_CUSTOMER_PREFIX / CACHE_GOODS_PREFIX 逐字对齐；provider 前缀一并登记，
     * 防止将来新增 Provider 缓存时遗漏。sys 侧 dept:/user: 不在其中，避免误伤。
     */
    private static final String[] BUSINESS_PREFIXES = {"goods:", "customer:", "provider:"};

    /**
     * v1.8.53 / C-01：覆盖导入与选择性清库走裸 JDBC DELETE / UPDATE，且 saveBatch、
     * updateBatchById 不在缓存切面切点内 —— 这两类操作完成后 goods:{id}/customer:{id}
     * 会残留旧实体最长 30 分钟（覆盖导入还复用原 id，同 id 的名称/价格已变）。
     *
     * <p>本方法按前缀整体失效业务主数据缓存，并复用 CacheTxSupport 的 afterCommit 语义：
     * 在活跃事务中登记提交后回调（回滚不失效），无事务时立即失效。调用点应放在
     * 事务块内部、所有写操作之后。
     */
    public static void evictBusinessAfterCommit() {
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (String k : CACHE_CONTAINER.keySet()) {
            for (String p : BUSINESS_PREFIXES) {
                if (k.startsWith(p)) {
                    keys.add(k);
                    break;
                }
            }
        }
        CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, keys);
    }

    /**
     * v1.8.30：原 removeCacheByKey / removeAll / syncData 三个"手动维护缓存"的方法随
     * cache 管理模块整模块下线一并移除 —— 它们**唯一**的调用方是 CacheController
     * （该 Controller 已删除）。缓存失效现由两条自动路径保证：
     * ① Caffeine expireAfterWrite 30 分钟 TTL + maximumSize 1000 容量淘汰；
     * ② BusinessCacheAspect / CacheAspect 在写操作后按 key 精准失效。
     * 保留本类与 CACHE_CONTAINER（业务缓存仍在用），只删掉无调用方的手动维护入口。
     */

}
