package com.sunlee.bus.cache;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.sys.cache.CacheAspect;
import com.sunlee.sys.cache.CachePool;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.User;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 · 批次 2 / C-03：缓存写入侧副本隔离。
 *
 * <p><b>被守护的缺陷</b>：两侧缓存切面的 hit 分支（v1.5.3）与 sys 侧 miss 分支
 * （CON-05）都做了防御性拷贝，但 ADD 与 bus 侧 miss 回填放进容器的仍是
 * <b>调用方入参 / DB 原对象</b>。调用方在 {@code save(entity)} 之后继续改这个 entity，
 * 或 MyBatis 一级缓存复用同一实例，都会直接改脏缓存，后续 getById 全部拿到脏数据。
 *
 * <p><b>断言有效性</b>：{@link #legacyImmediatePutWouldBePolluted} 复刻旧写法
 * （{@code cache.put(key, original)}），同样操作下缓存必然被改脏 ——
 * 证明「修改入参后缓存不变」不是恒真断言。
 *
 * <p>纯逻辑测试：手工 mock 连接点，不连数据库；键前缀 991xx 与既有测试隔离。
 */
@DisplayName("v1.8.53 / C-03：缓存容器不得持有外部可变引用")
class CacheCopyIsolationV1853Test {

    private final BusinessCacheAspect busAspect = new BusinessCacheAspect();
    private final CacheAspect sysAspect = new CacheAspect();
    private final Map<String, Object> cache = CachePool.CACHE_CONTAINER;

    private static final String[] KEYS = {
            "goods:99101", "customer:99102", "dept:99103", "user:99104",
            "goods:99105", "customer:99106", "goods:99109", "dept:99110"
    };

    @AfterEach
    void cleanup() {
        for (String k : KEYS) {
            cache.remove(k);
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private static ProceedingJoinPoint addJp(Object entity) throws Throwable {
        ProceedingJoinPoint jp = mock(ProceedingJoinPoint.class);
        when(jp.getArgs()).thenReturn(new Object[]{entity});
        when(jp.proceed()).thenReturn(true);
        return jp;
    }

    private static ProceedingJoinPoint getJp(int id, Object row) throws Throwable {
        ProceedingJoinPoint jp = mock(ProceedingJoinPoint.class);
        when(jp.getArgs()).thenReturn(new Object[]{id});
        when(jp.proceed()).thenReturn(row);
        return jp;
    }

    // ---------- bus 侧 ADD ----------

    @Test
    @DisplayName("★ C03-01 商品 ADD：调用方改脏入参不得污染缓存，equals 语义不变")
    void goodsAddStoresDefensiveCopy() throws Throwable {
        Goods g = new Goods();
        g.setId(99101);
        g.setGoodsname("原始商品");

        busAspect.cacheGoodsAdd(addJp(g));

        Goods cached = (Goods) cache.get("goods:99101");
        assertNotNull(cached);
        assertNotSame(g, cached, "容器不得持有调用方入参引用");
        assertEquals(g, cached, "Lombok @Data 逐字段 equals 语义必须保持");
        g.setGoodsname("调用方改脏");
        assertEquals("原始商品", cached.getGoodsname(), "★ 修改入参不得污染缓存");
        assertEquals(99101, cached.getId(), "id 回填后必须被完整复制");
    }

    @Test
    @DisplayName("★ C03-02 客户 ADD：同样隔离")
    void customerAddStoresDefensiveCopy() throws Throwable {
        Customer c = new Customer();
        c.setId(99102);
        c.setCustomername("原始客户");

        busAspect.cacheCustomerAdd(addJp(c));

        Customer cached = (Customer) cache.get("customer:99102");
        assertNotNull(cached);
        assertNotSame(c, cached);
        assertEquals(c, cached);
        c.setCustomername("调用方改脏");
        assertEquals("原始客户", cached.getCustomername());
    }

    // ---------- sys 侧 ADD ----------

    @Test
    @DisplayName("★ C03-03 部门 ADD：sys 侧同样隔离（原 CON-05 只修了 miss 分支）")
    void deptAddStoresDefensiveCopy() throws Throwable {
        Dept d = new Dept();
        d.setId(99103);
        d.setName("原始部门");

        sysAspect.cacheDeptAdd(addJp(d));

        Dept cached = (Dept) cache.get("dept:99103");
        assertNotNull(cached);
        assertNotSame(d, cached);
        assertEquals(d, cached);
        d.setName("调用方改脏");
        assertEquals("原始部门", cached.getName());
    }

    @Test
    @DisplayName("★ C03-04 用户 ADD：sys 侧同样隔离")
    void userAddStoresDefensiveCopy() throws Throwable {
        User u = new User();
        u.setId(99104);
        u.setName("原始用户");

        sysAspect.cacheUserAdd(addJp(u));

        User cached = (User) cache.get("user:99104");
        assertNotNull(cached);
        assertNotSame(u, cached);
        assertEquals(u, cached);
        u.setName("调用方改脏");
        assertEquals("原始用户", cached.getName());
    }

    // ---------- bus 侧 miss 回填 ----------

    @Test
    @DisplayName("★ C03-05 商品 miss：缓存副本、返回副本、DB 原对象三者互不共享")
    void goodsMissStoresAndReturnsTwoDistinctCopies() throws Throwable {
        Goods db = new Goods();
        db.setId(99105);
        db.setGoodsname("原始商品");

        Object ret = busAspect.cacheGoodsGet(getJp(99105, db));

        Goods cached = (Goods) cache.get("goods:99105");
        assertNotNull(cached);
        assertNotSame(db, cached, "容器不得持有 DB 原对象");
        assertNotSame(ret, cached, "返回值与容器必须是两个不同副本");
        ((Goods) ret).setGoodsname("改返回值");
        assertEquals("原始商品", cached.getGoodsname(), "改返回值不得污染缓存");
        db.setGoodsname("改 DB 对象");
        assertEquals("原始商品", cached.getGoodsname(), "改 DB 原对象不得污染缓存");
    }

    @Test
    @DisplayName("★ C03-06 客户 miss：同样三者隔离")
    void customerMissStoresAndReturnsTwoDistinctCopies() throws Throwable {
        Customer db = new Customer();
        db.setId(99106);
        db.setCustomername("原始客户");

        Object ret = busAspect.cacheCustomerGet(getJp(99106, db));

        Customer cached = (Customer) cache.get("customer:99106");
        assertNotNull(cached);
        assertNotSame(db, cached);
        assertNotSame(ret, cached);
        ((Customer) ret).setCustomername("改返回值");
        assertEquals("原始客户", cached.getCustomername());
    }

    @Test
    @DisplayName("C03-07 sys 侧 miss 的既有副本隔离（CON-05 正例）未被本轮破坏")
    void sysMissIsolationStillHolds() throws Throwable {
        Dept db = new Dept();
        db.setId(99110);
        db.setName("原始部门");

        Object ret = sysAspect.cacheDeptGet(getJp(99110, db));

        Dept cached = (Dept) cache.get("dept:99110");
        assertNotNull(cached);
        assertNotSame(ret, cached, "既有 CON-05 契约必须保持");
        ((Dept) ret).setName("被改脏");
        assertEquals("原始部门", cached.getName());
    }

    // ---------- 静态门禁 ----------

    @Test
    @DisplayName("★ C03-08 两侧全部 8 处 putAfterCommit 写入都必须是副本")
    void allPutAfterCommitSitesStoreCopies() throws IOException {
        int busPuts = 0;
        int busCopyPuts = 0;
        int sysPuts = 0;
        int sysCopyPuts = 0;
        for (String line : stripComments(readMain("com/sunlee/bus/cache/BusinessCacheAspect.java")).split("\n")) {
            if (line.contains("putAfterCommit(")) {
                busPuts++;
                if (line.contains("copy(")) {
                    busCopyPuts++;
                }
            }
        }
        for (String line : stripComments(readMain("com/sunlee/sys/cache/CacheAspect.java")).split("\n")) {
            if (line.contains("putAfterCommit(")) {
                sysPuts++;
                if (line.contains("copy")) {
                    sysCopyPuts++;
                }
            }
        }
        assertEquals(4, busPuts, "bus 侧应有 2 ADD + 2 miss 共 4 处写入");
        assertEquals(4, sysPuts, "sys 侧应有 2 ADD + 2 miss 共 4 处写入");
        assertEquals(busPuts, busCopyPuts, "bus 侧存在未做副本隔离的写入点");
        assertEquals(sysPuts, sysCopyPuts, "sys 侧存在未做副本隔离的写入点");
    }

    private static String readMain(String rel) throws IOException {
        return Files.readString(Paths.get("src/main/java").resolve(rel), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
    }

    private static String stripComments(String src) {
        String t = src.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    // ---------- 拦截实验（活性反证） ----------

    @Test
    @DisplayName("拦截实验：旧写法（直接 put 原对象）在同样操作下必然被改脏")
    void legacyImmediatePutWouldBePolluted() {
        Goods g = new Goods();
        g.setId(99109);
        g.setGoodsname("原始商品");
        // 复刻修复前 cacheGoodsAdd 的 putAfterCommit(..., object)
        cache.put("goods:99109", g);
        g.setGoodsname("调用方改脏");
        assertEquals("调用方改脏", ((Goods) cache.get("goods:99109")).getGoodsname(),
                "旧实现确实会被改脏 —— 证明上面的 assertEquals(原始商品) 是有效拦截点");
        // 反向活性：确认本测试的读路径本身没问题
        assertTrue(cache.containsKey("goods:99109"));
    }
}
