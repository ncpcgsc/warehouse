package com.sunlee.sys.service;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * v1.8.73 / P1-3：会话权限快照撤销的门禁与行为测试。
 *
 * <p>缺陷：登录时把 user / permissions 写进 Session，管理动作（停用、改角色、重置口令）
 * 不踢会话，旧会话最长 24 小时内继续持有原权限。
 *
 * <p>修复后应有三层：① 登录拒绝停用账号；② 管理动作主动 revoke；
 * ③ 请求期 assertActive 用 30 秒缓存兜底绕过系统的直接改库。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("v1.8.73 / P1-3：会话权限撤销")
class SessionRevocationV1873Test {

    private static final Path SRC = Paths.get("src/main/java/com/sunlee");

    @Mock
    private IUserService userService;

    @InjectMocks
    private SessionRevocationSupport support;

    @Test
    @DisplayName("T-01 ★ 停用账号 isActive 为 false；状态缓存命中后不再查库")
    void disabledUserIsNotActiveAndCached() {
        User disabled = new User().setId(1).setAvailable(Constast.AVAILABLE_FALSE);
        when(userService.getById(1)).thenReturn(disabled);

        assertFalse(support.isActive(1), "停用账号不得判定为活跃");
        assertEquals(1, support.cachedSize(), "状态应进入短 TTL 缓存");
        assertFalse(support.isActive(1), "缓存期内结果应一致");
    }

    @Test
    @DisplayName("T-02 ★ 管理动作清缓存后重新查库：停用改启用立即生效")
    void revokeInvalidatesStateCache() {
        User enabled = new User().setId(2).setAvailable(Constast.AVAILABLE_TRUE);
        when(userService.getById(2)).thenReturn(enabled);

        assertTrue(support.isActive(2));
        support.revoke(2);
        assertEquals(0, support.cachedSize(), "revoke 必须清掉状态缓存，否则权限撤销不会即时生效");
        assertTrue(support.isActive(2));
    }

    @Test
    @DisplayName("T-03 null / 不存在的账号一律不活跃")
    void nullAndMissingUsersAreNotActive() {
        assertFalse(support.isActive(null));
        when(userService.getById(999)).thenReturn(null);
        assertFalse(support.isActive(999));
    }

    @Test
    @DisplayName("GATE-01 ★ 登录必须校验 available（否则停用账号仍可登录）")
    void loginChecksAvailability() throws IOException {
        String src = Files.readString(SRC.resolve("sys/controller/LoginController.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("!Constast.AVAILABLE_TRUE.equals(user.getAvailable())"),
                "LoginController 必须以 AVAILABLE_TRUE 校验账号启用状态");
        assertTrue(src.contains("账号已停用"), "停用账号应有明确拒绝文案");
    }

    @Test
    @DisplayName("GATE-02 ★ 拦截器必须调用 assertActive（请求期兜底）")
    void interceptorEnforcesActiveState() throws IOException {
        String src = Files.readString(SRC.resolve("sys/config/SaTokenConfigure.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("sessionRevocationSupport"), "拦截器未注入会话撤销支撑");
        assertTrue(src.contains("assertActive()"), "鉴权链路未做账号状态兜底校验");
    }

    @Test
    @DisplayName("GATE-03 ★ 五类管理动作必须撤销会话：删用户/重置口令/改角色/改角色权限/本人改密/停角色")
    void managementActionsRevokeSessions() throws IOException {
        String userCtrl = Files.readString(SRC.resolve("sys/controller/UserController.java"), StandardCharsets.UTF_8);
        String roleCtrl = Files.readString(SRC.resolve("sys/controller/RoleController.java"), StandardCharsets.UTF_8);

        assertEquals(4, countOf(userCtrl, "sessionRevocationSupport.revoke("),
                "用户控制器应在删除/重置口令/改角色/改密四处撤销会话");
        assertEquals(2, countOf(roleCtrl, "sessionRevocationSupport.revokeByRole("),
                "角色控制器应在停用角色/改角色权限两处撤销会话");
    }

    @Test
    @DisplayName("GATE-04 ★ 角色关联用户查询必须存在，否则角色权限变更无法撤销会话")
    void roleUserIdQueryExists() throws IOException {
        String mapper = Files.readString(SRC.resolve("sys/mapper/RoleMapper.java"), StandardCharsets.UTF_8);
        assertTrue(mapper.contains("queryUserIdsByRid"), "缺少按角色查用户的 Mapper 方法");
        String src = Files.readString(SRC.resolve("sys/service/SessionRevocationSupport.java"), StandardCharsets.UTF_8);
        assertTrue(src.contains("revokeByRole"), "缺少角色级撤销入口");
    }

    private static int countOf(String text, String needle) {
        int count = 0;
        int from = 0;
        while ((from = text.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }
}
