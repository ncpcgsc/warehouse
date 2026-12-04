package com.sunlee.sys.service;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.controller.LoginController;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.vo.UserVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.60 Major-1：LoginController 接入防爆破守卫的接线测试。
 *
 * <p><b>为什么放在 service 包</b>：需要用 {@code LoginAttemptGuard} 的包级构造器注入假时钟。
 * Controller 私有字段用反射注入 mock，与包无关。
 *
 * <p><b>关键断言</b>：锁定期间<b>不得再查库</b>（{@code getByLoginname} 调用次数不再增长），
 * 账号不存在与密码错误返回同一文案，成功路径必须先清零计数。
 */
@DisplayName("LoginController 防爆破接线 (v1.8.60 Major-1)")
class LoginControllerLockV1860Test {

    private static final String LOGINNAME = "qa_lock_user";
    private static final String RIGHT_PWD = "Right#Pwd1";
    private static final String WRONG_PWD = "wrong";

    private LoginController controller;
    private IUserService userService;
    private LoginAttemptGuard guard;
    private long now;

    @BeforeEach
    void setUp() {
        userService = mock(IUserService.class);
        controller = new LoginController();
        inject(controller, "userService", userService);
        inject(controller, "loginfoService", mock(ILoginfoService.class));
        inject(controller, "permissionService", mock(IPermissionService.class));
        inject(controller, "roleService", mock(IRoleService.class));
        now = 1_700_000_000_000L;
        guard = new LoginAttemptGuard(() -> now);
        inject(controller, "loginAttemptGuard", guard);
    }

    private static void inject(Object target, String field, Object value) {
        try {
            Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException("注入失败: " + field, e);
        }
    }

    private UserVo vo(String pwd) {
        UserVo v = new UserVo();
        v.setLoginname(LOGINNAME);
        v.setPwd(pwd);
        return v;
    }

    private User existingUser() {
        return new User().setId(9).setLoginname(LOGINNAME).setName("QA")
                .setType(Constast.USER_TYPE_NORMAL).setAvailable(Constast.AVAILABLE_TRUE)
                .setSalt("SALT").setPwd(PasswordUtil.hash(RIGHT_PWD));
    }

    @Test
    @DisplayName("T-01 连续 5 次密码错误后锁定：即使密码正确也拒绝，且不再查库")
    void lockedAfterThreshold_evenWithCorrectPassword_andNoMoreDbHits() {
        when(userService.getByLoginname(LOGINNAME)).thenReturn(existingUser());

        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            ResultObj r = controller.login(vo(WRONG_PWD));
            assertEquals(Constast.ERROR, r.getCode(), "密码错误必须失败");
        }
        // 第 6 次：密码正确，但仍应被锁定拒绝
        ResultObj locked = controller.login(vo(RIGHT_PWD));
        assertEquals(Constast.ERROR, locked.getCode(), "锁定期间即使密码正确也必须拒绝");
        assertTrue(locked.getMsg() != null && locked.getMsg().contains("秒后再试"),
                "锁定提示应含剩余秒数，实际=" + locked.getMsg());
        // 5 次失败各查库 1 次；被锁定的第 6 次不得再查库
        verify(userService, times(LoginAttemptGuard.MAX_ATTEMPTS)).getByLoginname(anyString());
    }

    @Test
    @DisplayName("T-02 账号不存在同样计入失败次数，且文案与密码错误完全一致（防枚举）")
    void unknownAccount_countsAndSameMessage() {
        when(userService.getByLoginname(LOGINNAME)).thenReturn(null);

        ResultObj first = controller.login(vo(WRONG_PWD));
        assertEquals(Constast.ERROR, first.getCode());
        assertEquals("用户名或密码错误", first.getMsg(), "账号不存在不得暴露「用户不存在」");

        for (int i = 1; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            controller.login(vo(WRONG_PWD));
        }
        ResultObj locked = controller.login(vo(WRONG_PWD));
        assertTrue(locked.getMsg() != null && locked.getMsg().contains("秒后再试"),
                "账号枚举同样应被锁定，实际=" + locked.getMsg());
        verify(userService, times(LoginAttemptGuard.MAX_ATTEMPTS)).getByLoginname(anyString());
    }

    @Test
    @DisplayName("T-03 锁定到期后恢复正常校验")
    void lockExpires_resumesNormalCheck() {
        when(userService.getByLoginname(LOGINNAME)).thenReturn(existingUser());
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            controller.login(vo(WRONG_PWD));
        }
        now += LoginAttemptGuard.LOCK_SECONDS * 1000L;

        ResultObj r = controller.login(vo(WRONG_PWD));
        assertEquals("用户名或密码错误", r.getMsg(), "到期后应回到普通密码错误，而非锁定提示");
        verify(userService, times(LoginAttemptGuard.MAX_ATTEMPTS + 1)).getByLoginname(anyString());
    }

    @Test
    @DisplayName("T-04 密码正确时先清零失败计数（后续步骤抛异常不影响清零）")
    void successPath_resetsCounterBeforeSessionWork() {
        when(userService.getByLoginname(LOGINNAME)).thenReturn(existingUser());
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS - 1; i++) {
            controller.login(vo(WRONG_PWD));
        }
        // 单测无 Sa-Token 上下文 / 无 HttpServletRequest，成功路径必然在 StpUtil.login 或
        // WebUtils.getRequest() 处抛异常；reset 必须发生在这之前。
        assertThrows(Throwable.class, () -> controller.login(vo(RIGHT_PWD)));
        assertEquals(0L, guard.remainingLockSeconds(LOGINNAME), "成功必须清零失败计数");
    }

    @Test
    @DisplayName("T-05 空账号/空密码不查库、不计数")
    void blankInput_noDbNoCount() {
        UserVo blankName = new UserVo();
        blankName.setLoginname("");
        blankName.setPwd("x");
        UserVo blankPwd = new UserVo();
        blankPwd.setLoginname(LOGINNAME);
        blankPwd.setPwd("");

        assertEquals(Constast.ERROR, controller.login(blankName).getCode());
        assertEquals(Constast.ERROR, controller.login(blankPwd).getCode());
        verify(userService, times(0)).getByLoginname(anyString());
        assertEquals(0L, guard.remainingLockSeconds(LOGINNAME), "空输入不应消耗失败额度");
    }
}
