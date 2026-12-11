package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.80 / O2：BusinessCacheAspect 日志句柄的结构不变量（优化后新增）。
 *
 * <p>日志句柄全类共享且不可变：避免每个切面实例重复持有 LogFactory 查表结果。
 * <b>拦截实验</b>：把字段临时改回 {@code private Log log = ...}（非 static final），
 * 本测试必须 FAIL，否则说明断言恒真、优化无效。
 */
@DisplayName("v1.8.80 / O2 日志字段结构不变量")
class OptimizeStructureV1880Test {

    @Test
    @DisplayName("O2：BusinessCacheAspect.log 为 static final")
    void logFieldIsStaticFinal() throws Exception {
        Field f = Class.forName("com.sunlee.bus.cache.BusinessCacheAspect").getDeclaredField("log");
        int m = f.getModifiers();
        assertTrue(Modifier.isStatic(m), "log 应为 static（全类共享一份）");
        assertTrue(Modifier.isFinal(m), "log 应为 final（句柄不可变）");
    }
}
