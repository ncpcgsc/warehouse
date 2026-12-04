package com.sunlee.sys.cache;

import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.User;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CON-05：sys 侧缓存切面 miss 分支不得返回共享活引用（v1.8.51）。
 *
 * <p><b>断言有效性</b>：修复前 miss 分支是
 * {@code CACHE_CONTAINER.put(key, res2); return res2;}，
 * 此时 {@code assertNotSame(ret, cached)} 必然 FAIL —— 能拦住回退。
 * 同时保留 v1.5.3 的 hit 分支拷贝断言，确保既有断言只增不减。
 */
class CacheAspectDefensiveCopyTest {

    private final CacheAspect aspect = new CacheAspect();
    private final Map<String, Object> cache = CachePool.CACHE_CONTAINER;

    private static final String[] KEYS = {
            "dept:77001", "user:77002", "dept:77003", "user:77004"
    };

    @AfterEach
    void cleanup() {
        for (String k : KEYS) {
            cache.remove(k);
        }
    }

    @Test
    @DisplayName("★ CON-05：部门 miss 分支不得把缓存活引用交给调用方")
    void deptMissIsNotLiveReference() throws Throwable {
        Dept dbRow = new Dept();
        dbRow.setId(77001);
        dbRow.setName("原始部门");

        ProceedingJoinPoint jp = mock(ProceedingJoinPoint.class);
        when(jp.getArgs()).thenReturn(new Object[]{77001});
        when(jp.proceed()).thenReturn(dbRow);

        Object ret = aspect.cacheDeptGet(jp);
        Object cached = cache.get("dept:77001");
        assertNotNull(cached, "miss 分支应回填缓存");
        assertNotSame(ret, cached, "返回对象与缓存对象不得是同一引用");

        ((Dept) ret).setName("被改脏");
        assertEquals("原始部门", ((Dept) cached).getName(), "修改返回对象不得污染缓存");
    }

    @Test
    @DisplayName("★ CON-05：用户 miss 分支同样隔离")
    void userMissIsNotLiveReference() throws Throwable {
        User dbRow = new User();
        dbRow.setId(77002);
        dbRow.setName("原始用户");

        ProceedingJoinPoint jp = mock(ProceedingJoinPoint.class);
        when(jp.getArgs()).thenReturn(new Object[]{77002});
        when(jp.proceed()).thenReturn(dbRow);

        Object ret = aspect.cacheUserGet(jp);
        Object cached = cache.get("user:77002");
        assertNotNull(cached);
        assertNotSame(ret, cached, "返回对象与缓存对象不得是同一引用");

        ((User) ret).setName("被改脏");
        assertEquals("原始用户", ((User) cached).getName(), "修改返回对象不得污染缓存");
    }

    @Test
    @DisplayName("hit 分支仍返回防御性拷贝且不回源（v1.5.3 既有断言保留）")
    void hitBranchStillReturnsCopy() throws Throwable {
        Dept stored = new Dept();
        stored.setId(77003);
        stored.setName("缓存中的部门");
        cache.put("dept:77003", stored);

        ProceedingJoinPoint jp = mock(ProceedingJoinPoint.class);
        when(jp.getArgs()).thenReturn(new Object[]{77003});

        Object ret = aspect.cacheDeptGet(jp);
        assertNotSame(stored, ret, "命中分支也必须返回拷贝");
        assertEquals("缓存中的部门", ((Dept) ret).getName());
        verify(jp, never()).proceed();
    }
}
