package com.sunlee.sys.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.controller.MenuController;
import com.sunlee.sys.controller.PermissionController;
import com.sunlee.sys.controller.UserController;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.service.IUserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.75 / P2-4：菜单 / 权限 / 用户三处「最大排序码」查询条件下沉。
 *
 * <p>背景：三处 Controller 各自拼 {@code orderByDesc("ordernum") + page(1,1)} 并做
 * NULL 兜底，实现完全同构（{@code DeptController} 已在 v1.8.53 下沉到
 * {@code IDeptService#nextOrderNum}）。本轮把其余三处统一到同一范式：
 * 查询条件归 Service，Controller 只保留异常兜底。
 *
 * <p>三组断言：① Controller 行为（委托 + 异常回落 1）；② Service 纯函数语义
 * （空表 → 1、NULL 列 → 1、max=7 → 8，与旧 Controller 口径逐项等价）；
 * ③ 静态门禁（Controller 方法体内不得再出现 QueryWrapper 拼装，防回退）。
 * 全部零 DB 写入。
 */
@DisplayName("P2-4 排序码查询条件下沉")
class OrderNumLayerV1875Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static String read(String rel) throws IOException {
        return Files.readString(MAIN_JAVA.resolve(rel), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 剥注释前先屏蔽字符串字面量，避免注释/文案里的关键字造成误判（红线 80）。 */
    private static String stripForGate(String src) {
        String s = src.replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\"");
        s = s.replaceAll("'.'", "''");
        s = s.replaceAll("/\\*.*?\\*/", "");
        s = s.replaceAll("//[^\\n]*", "");
        return s;
    }

    /** 截取指定方法体（从签名到其后第一个「行首右花括号」）。 */
    private static String methodBody(String src, String signature) {
        int start = src.indexOf(signature);
        if (start < 0) {
            throw new IllegalStateException("未找到方法签名：" + signature);
        }
        int end = src.indexOf("\n    }", start);
        return src.substring(start, end < 0 ? src.length() : end);
    }

    private static MenuController menuController(IPermissionService ps) {
        MenuController c = new MenuController();
        ReflectionTestUtils.setField(c, "permissionService", ps);
        return c;
    }

    private static PermissionController permissionController(IPermissionService ps) {
        PermissionController c = new PermissionController();
        ReflectionTestUtils.setField(c, "permissionService", ps);
        return c;
    }

    private static UserController userController(IUserService us) {
        UserController c = new UserController();
        ReflectionTestUtils.setField(c, "userService", us);
        return c;
    }

    // ── ① Controller 行为 ───────────────────────────────────────────────

    @Test
    @DisplayName("★ P2-4-01 loadMenuMaxOrderNum 委托 Service，异常时仍兜底为 1")
    void menuDelegatesAndFallsBack() {
        IPermissionService ok = mock(IPermissionService.class);
        when(ok.nextOrderNum()).thenReturn(7);
        assertEquals(7, menuController(ok).loadMenuMaxOrderNum().getValue());
        verify(ok).nextOrderNum();

        IPermissionService broken = mock(IPermissionService.class);
        when(broken.nextOrderNum()).thenThrow(new RuntimeException("db down"));
        assertEquals(1, menuController(broken).loadMenuMaxOrderNum().getValue());
    }

    @Test
    @DisplayName("★ P2-4-02 loadPermissionMaxOrderNum 委托 Service，异常时仍兜底为 1")
    void permissionDelegatesAndFallsBack() {
        IPermissionService ok = mock(IPermissionService.class);
        when(ok.nextOrderNum()).thenReturn(12);
        assertEquals(12, permissionController(ok).loadPermissionMaxOrderNum().getValue());
        verify(ok).nextOrderNum();

        IPermissionService broken = mock(IPermissionService.class);
        when(broken.nextOrderNum()).thenThrow(new RuntimeException("db down"));
        assertEquals(1, permissionController(broken).loadPermissionMaxOrderNum().getValue());
    }

    @Test
    @DisplayName("★ P2-4-03 loadUserMaxOrderNum 委托 Service，异常时仍兜底为 1")
    void userDelegatesAndFallsBack() {
        IUserService ok = mock(IUserService.class);
        when(ok.nextOrderNum()).thenReturn(3);
        assertEquals(3, userController(ok).loadUserMaxOrderNum().getValue());
        verify(ok).nextOrderNum();

        IUserService broken = mock(IUserService.class);
        when(broken.nextOrderNum()).thenThrow(new RuntimeException("db down"));
        assertEquals(1, userController(broken).loadUserMaxOrderNum().getValue());
    }

    // ── ② Service 语义与旧口径等价 ──────────────────────────────────────

    @Test
    @DisplayName("★ P2-4-04 PermissionServiceImpl.nextOrderNum：空表/NULL 列 → 1，max=7 → 8")
    void permissionNextOrderNumSemantics() {
        PermissionServiceImpl svc = spy(new PermissionServiceImpl());

        Page<Permission> empty = new Page<>(1, 1);
        empty.setRecords(Collections.emptyList());
        doReturn(empty).when(svc).page(any(IPage.class), any(Wrapper.class));
        assertEquals(1, svc.nextOrderNum(), "空表应回落 1");

        Permission nullOrder = new Permission();
        nullOrder.setOrdernum(null);
        Page<Permission> nullPage = new Page<>(1, 1);
        nullPage.setRecords(List.of(nullOrder));
        doReturn(nullPage).when(svc).page(any(IPage.class), any(Wrapper.class));
        assertEquals(1, svc.nextOrderNum(), "ordernum 为 NULL 时应回落 1（v1.1.10 拆箱 NPE 防护）");

        Permission p = new Permission();
        p.setOrdernum(7);
        Page<Permission> page = new Page<>(1, 1);
        page.setRecords(List.of(p));
        doReturn(page).when(svc).page(any(IPage.class), any(Wrapper.class));
        assertEquals(8, svc.nextOrderNum(), "max=7 应返回 8");
    }

    @Test
    @DisplayName("★ P2-4-05 UserServiceImpl.nextOrderNum：空表/NULL 列 → 1，max=7 → 8")
    void userNextOrderNumSemantics() {
        UserServiceImpl svc = spy(new UserServiceImpl());

        Page<User> empty = new Page<>(1, 1);
        empty.setRecords(Collections.emptyList());
        doReturn(empty).when(svc).page(any(IPage.class), any(Wrapper.class));
        assertEquals(1, svc.nextOrderNum(), "空表应回落 1");

        User nullOrder = new User();
        nullOrder.setOrdernum(null);
        Page<User> nullPage = new Page<>(1, 1);
        nullPage.setRecords(List.of(nullOrder));
        doReturn(nullPage).when(svc).page(any(IPage.class), any(Wrapper.class));
        assertEquals(1, svc.nextOrderNum(), "ordernum 为 NULL 时应回落 1（v1.1.10 拆箱 NPE 防护）");

        User u = new User();
        u.setOrdernum(7);
        Page<User> page = new Page<>(1, 1);
        page.setRecords(List.of(u));
        doReturn(page).when(svc).page(any(IPage.class), any(Wrapper.class));
        assertEquals(8, svc.nextOrderNum(), "max=7 应返回 8");
    }

    // ── ③ 静态门禁：防回退 ─────────────────────────────────────────────

    @Test
    @DisplayName("★ P2-4-06 三处排序码方法体内不得再拼 QueryWrapper")
    void controllersNoLongerBuildQueryWrapper() throws IOException {
        String[][] targets = {
                {"com/sunlee/sys/controller/MenuController.java", "public ValueResult<Integer> loadMenuMaxOrderNum()"},
                {"com/sunlee/sys/controller/PermissionController.java", "public ValueResult<Integer> loadPermissionMaxOrderNum()"},
                {"com/sunlee/sys/controller/UserController.java", "public ValueResult<Integer> loadUserMaxOrderNum()"},
        };
        for (String[] t : targets) {
            String body = stripForGate(methodBody(read(t[0]), t[1]));
            assertFalse(body.contains("QueryWrapper"), t[0] + " 排序码方法不得再拼 QueryWrapper：" + body);
            assertFalse(body.contains("orderByDesc"), t[0] + " 排序码方法不得再自行排序：" + body);
            assertFalse(body.contains(".page("), t[0] + " 排序码方法不得再自行分页查询：" + body);
        }
    }

    @Test
    @DisplayName("★ P2-4-07 两个 Service 接口均声明 nextOrderNum（防止实现与契约漂移）")
    void serviceInterfacesDeclareNextOrderNum() throws IOException {
        String perm = read("com/sunlee/sys/service/IPermissionService.java");
        String user = read("com/sunlee/sys/service/IUserService.java");
        assertTrue(perm.contains("Integer nextOrderNum();"), "IPermissionService 须声明 nextOrderNum");
        assertTrue(user.contains("Integer nextOrderNum();"), "IUserService 须声明 nextOrderNum");
    }
}
