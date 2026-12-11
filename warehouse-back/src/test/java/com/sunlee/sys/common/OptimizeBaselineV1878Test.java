package com.sunlee.sys.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * v1.8.78 纯内部优化的行为基线：改造前后跑同一组断言，证明输入输出零变化。
 *
 * <p>覆盖三项优化：
 * <ol>
 *   <li>WebUtils.getRequest()/getHttpServletRequest() 去重（后者委托前者）；
 *       两方法必须保持 public static、无参、返回类型一致。</li>
 *   <li>CollectUtils.toNameMap 容量计算加溢出保护；null/空/null 键/null 值/重复键
 *       五类边界的返回语义必须不变。</li>
 *   <li>SnapshotRestoreService.dumpFailureReason 改为逐行读日志；
 *       私有方法签名必须保持，避免破坏既有结构门禁。</li>
 * </ol>
 */
@DisplayName("v1.8.78 纯内部优化行为基线")
class OptimizeBaselineV1878Test {

    @Test
    @DisplayName("O-01 getRequest 与 getHttpServletRequest 签名一致（public static 无参）")
    void webUtilsSignatures() throws Exception {
        Method a = WebUtils.class.getMethod("getRequest");
        Method b = WebUtils.class.getMethod("getHttpServletRequest");
        assertEquals(a.getReturnType(), b.getReturnType(), "返回类型必须一致");
        assertTrue(Modifier.isStatic(a.getModifiers()), "getRequest 须为 static");
        assertTrue(Modifier.isStatic(b.getModifiers()), "getHttpServletRequest 须为 static");
        assertTrue(Modifier.isPublic(a.getModifiers()));
        assertTrue(Modifier.isPublic(b.getModifiers()));
        assertEquals(0, a.getParameterCount(), "getRequest 须无参");
        assertEquals(0, b.getParameterCount(), "getHttpServletRequest 须无参");
    }

    @Test
    @DisplayName("O-02 toNameMap：null / 空 / null键 / null值 / 重复键 行为基线")
    void toNameMapBoundaries() {
        assertTrue(CollectUtils.toNameMap(null, String::length, s -> s).isEmpty(),
                "null 集合返回空 Map");
        assertTrue(CollectUtils.toNameMap(Collections.emptyList(), String::length, s -> s).isEmpty(),
                "空集合返回空 Map");

        // 输入 aa(键2)/null/b(键1)/cc(键2覆盖aa) → {2=CC, 1=B}
        Map<Integer, String> m = CollectUtils.toNameMap(
                Arrays.asList("aa", null, "b", "cc"),
                s -> s == null ? null : s.length(),
                s -> s == null ? null : s.toUpperCase());
        assertEquals(2, m.size(), "null 元素与 null 键被跳过，重复键覆盖");
        assertEquals("CC", m.get(2), "重复键后者覆盖前者");
        assertEquals("B", m.get(1), "保留非重复键");

        // null 名称兜底空串
        Map<Integer, String> nullName = CollectUtils.toNameMap(
                Collections.singletonList("x"), s -> 1, s -> null);
        assertEquals("", nullName.get(1), "null 名称兜底为空串");
    }

    @Test
    @DisplayName("O-03 dumpFailureReason 私有方法签名保持")
    void dumpFailureReasonSignatureKept() throws Exception {
        Class<?> cls = Class.forName("com.sunlee.sys.service.SnapshotRestoreService");
        Method m = cls.getDeclaredMethod("dumpFailureReason", File.class);
        assertEquals(String.class, m.getReturnType(), "返回类型须为 String");
        assertTrue(Modifier.isPrivate(m.getModifiers()), "须保持 private");
    }
}
