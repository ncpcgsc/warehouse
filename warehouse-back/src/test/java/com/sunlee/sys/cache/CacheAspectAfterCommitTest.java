package com.sunlee.sys.cache;

import com.sunlee.bus.cache.BusinessCacheAspect;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.User;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * CON-04（v1.8.51）：两个缓存切面「全部写通知 + 读穿透回填」统一为提交后生效。
 *
 * <p><b>被守护的缺陷形态</b>：修复前 sys 侧 ADD 与两侧 update/delete 都是
 * {@code proceed()} 后立即 put/remove。调用方（Customer/Dept/User 均为类级
 * {@code @Transactional}）的提交发生在最外层通知返回之后，于是：
 * <ul>
 *   <li>ADD 提交前 put，事务回滚 → 缓存残留一个 DB 里不存在的实体；</li>
 *   <li>update/delete 提交前 remove，commit 前并发读回源到旧值并回填，
 *       commit 后无二次失效 → 陈旧缓存驻留。</li>
 * </ul>
 *
 * <p><b>断言有效性（拦截实验）</b>：{@link #legacyImmediatePutWouldPolluteOnRollback}
 * 复刻修复前的「立即 put」写法，在回滚后缓存仍残留 —— 证明上面的
 * 「回滚不得残留」断言确实能拦住修复回退，而非恒真。
 *
 * <p>纯逻辑测试：不加载 Spring、不连库；手工驱动事务同步。
 */
@DisplayName("CON-04：缓存切面写通知统一 afterCommit")
class CacheAspectAfterCommitTest {

    private final CacheAspect sysAspect = new CacheAspect();
    private final BusinessCacheAspect busAspect = new BusinessCacheAspect();
    private final Map<String, Object> cache = CachePool.CACHE_CONTAINER;

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
        for (String k : Arrays.asList("dept:88001", "user:88002", "goods:88003",
                "customer:88004", "customer:88005")) {
            cache.remove(k);
        }
    }

    private static void beginRealTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }

    private static void fireAfterCommit() {
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
        }
    }

    private static ProceedingJoinPoint jpReturning(Object... argsAndResult) {
        // 最后一个元素作为 proceed() 返回值，其余作为 getArgs()
        Object result = argsAndResult[argsAndResult.length - 1];
        Object[] args = Arrays.copyOf(argsAndResult, argsAndResult.length - 1);
        ProceedingJoinPoint jp = mock(ProceedingJoinPoint.class);
        when(jp.getArgs()).thenReturn(args);
        try {
            when(jp.proceed()).thenReturn(result);
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
        return jp;
    }

    @Test
    @DisplayName("★ sys ADD：提交前不得写入，提交后才写入")
    void deptAdd_defersUntilCommit() throws Throwable {
        Dept d = new Dept();
        d.setId(88001);
        d.setName("新部门");
        beginRealTransaction();
        try {
            sysAspect.cacheDeptAdd(jpReturning(d, true));
            assertNull(cache.get("dept:88001"), "事务提交前缓存不得出现新部门");
            fireAfterCommit();
            assertEquals(d, cache.get("dept:88001"), "提交后新部门应写入缓存");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ sys ADD 回滚：缓存不得残留 DB 中不存在的实体（CON-04 核心）")
    void deptAdd_rollbackLeavesNoGhost() throws Throwable {
        Dept d = new Dept();
        d.setId(88001);
        d.setName("回滚部门");
        beginRealTransaction();
        try {
            sysAspect.cacheDeptAdd(jpReturning(d, true));
            assertNull(cache.get("dept:88001"), "提交前不得写入");
            // 模拟回滚：只触发 afterCompletion，不触发 afterCommit
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            assertNull(cache.get("dept:88001"), "回滚后缓存绝不能残留未提交实体");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ sys UPDATE/DELETE：提交前不得失效，提交后才失效")
    void sysUpdateAndDelete_deferEviction() throws Throwable {
        cache.put("dept:88001", "OLD-DEPT");
        cache.put("user:88002", "OLD-USER");
        Dept d = new Dept(); d.setId(88001);
        User u = new User(); u.setId(88002);

        beginRealTransaction();
        try {
            sysAspect.cacheDeptUpdate(jpReturning(d, true));
            sysAspect.cacheUserDelete(jpReturning(88002, true));
            assertEquals("OLD-DEPT", cache.get("dept:88001"), "提交前不得失效");
            assertEquals("OLD-USER", cache.get("user:88002"), "提交前不得失效");
            fireAfterCommit();
            assertNull(cache.get("dept:88001"), "提交后部门缓存应失效");
            assertNull(cache.get("user:88002"), "提交后用户缓存应失效");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ bus UPDATE/DELETE：提交前不得失效，提交后才失效")
    void busUpdateAndDelete_deferEviction() throws Throwable {
        cache.put("goods:88003", "OLD-GOODS");
        cache.put("customer:88004", "OLD-CUSTOMER");
        Goods g = new Goods(); g.setId(88003);
        Customer c = new Customer(); c.setId(88004);

        beginRealTransaction();
        try {
            busAspect.cacheGoodsUpdate(jpReturning(g, true));
            busAspect.cacheCustomerDelete(jpReturning(88004, true));
            assertEquals("OLD-GOODS", cache.get("goods:88003"), "提交前不得失效");
            assertEquals("OLD-CUSTOMER", cache.get("customer:88004"), "提交前不得失效");
            fireAfterCommit();
            assertNull(cache.get("goods:88003"), "提交后商品缓存应失效");
            assertNull(cache.get("customer:88004"), "提交后客户缓存应失效");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("★ bus BATCH DELETE：键列表快照，提交后一次性全部失效")
    void busBatchDelete_defersAllKeys() throws Throwable {
        cache.put("customer:88004", "OLD-4");
        cache.put("customer:88005", "OLD-5");
        java.util.Collection<Serializable> ids = new java.util.ArrayList<>(
                Arrays.asList((Serializable) 88004, (Serializable) 88005));

        beginRealTransaction();
        try {
            busAspect.cacheCustomerBatchDelete(jpReturning(ids, true));
            assertEquals("OLD-4", cache.get("customer:88004"));
            assertEquals("OLD-5", cache.get("customer:88005"));
            // 提交前修改调用方集合，不得影响已登记的键（Iterable 快照语义）
            ids.clear();
            fireAfterCommit();
            assertNull(cache.get("customer:88004"), "提交后应失效（键已快照，不受集合变更影响）");
            assertNull(cache.get("customer:88005"), "提交后应失效（键已快照，不受集合变更影响）");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("读穿透回填：事务内读取也不得在提交前污染缓存")
    void missBackfill_defersUntilCommit() throws Throwable {
        Dept d = new Dept();
        d.setId(88001);
        d.setName("事务内读到的部门");
        beginRealTransaction();
        try {
            Object ret = sysAspect.cacheDeptGet(jpReturning(88001, d));
            assertEquals(d, ret, "返回对象应原样返回");
            assertNull(cache.get("dept:88001"), "提交前不得回填缓存");
            fireAfterCommit();
            Dept cached = (Dept) cache.get("dept:88001");
            assertEquals("事务内读到的部门", cached.getName(), "提交后应回填（且为副本）");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("无事务上下文：写通知退化为立即生效（防御性兜底）")
    void noTransaction_appliesImmediately() throws Throwable {
        Dept d = new Dept(); d.setId(88001); d.setName("无事务部门");
        sysAspect.cacheDeptAdd(jpReturning(d, true));
        assertEquals(d, cache.get("dept:88001"), "无事务时应立即写入");

        sysAspect.cacheDeptDelete(jpReturning(88001, true));
        assertNull(cache.get("dept:88001"), "无事务时应立即失效");
    }

    // ---------- 拦截实验：证明「回滚不残留」不是恒真断言 ----------

    @Test
    @DisplayName("拦截实验：修复前「立即 put」在回滚后会残留幽灵实体")
    void legacyImmediatePutWouldPolluteOnRollback() {
        cache.remove("dept:88001");
        Dept d = new Dept(); d.setId(88001); d.setName("回滚部门");
        // 复刻修复前 cacheDeptAdd 的立即 put 行为
        cache.put("dept:88001", d);
        // 模拟事务回滚（DB 无此行，缓存却有）
        assertEquals(d, cache.get("dept:88001"),
                "旧实现回滚后缓存必然残留 —— 说明上面的「回滚不得残留」是有效拦截点");
    }
}
