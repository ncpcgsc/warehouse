package com.sunlee.sys.service.impl;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.controller.UserController;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.vo.UserVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.60 Major-2：初始/重置口令不再固定为 "123456"。
 *
 * <p>覆盖点：
 * <ol>
 *   <li>固定默认口令常量已从 {@code Constast} 移除（防回归）；</li>
 *   <li>{@code randomInitialPwd()} 长度、字符集（剔除易混淆字符）、随机性；</li>
 *   <li>{@code resetPwd} 落库哈希与返回的临时口令匹配，且不等于 "123456"；</li>
 *   <li>{@code createUser} 显式传密码则采用（不回显），未传则随机并返回。</li>
 * </ol>
 *
 * <p><b>不覆盖</b>：本项目刻意<b>不做</b>「首次登录强制改密」，因此没有相关断言。
 */
@DisplayName("初始/重置口令随机化 (v1.8.60 Major-2)")
class InitialPasswordRandomV1860Test {

    private static final String FIXED_LEGACY_PWD = "123456";

    private static void inject(Object target, String field, Object value) {
        try {
            Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException("注入失败: " + field, e);
        }
    }

    @Test
    @DisplayName("T-01 固定默认口令常量 USER_DEFAULT_PWD 已彻底移除（防回归）")
    void fixedDefaultPwdConstantRemoved() {
        assertThrows(NoSuchFieldException.class,
                () -> Constast.class.getField("USER_DEFAULT_PWD"),
                "固定默认口令常量不得被重新引入");
    }

    @Test
    @DisplayName("T-02 randomInitialPwd：10 位、剔除易混淆字符、非固定值")
    void randomInitialPwd_formatAndEntropy() {
        Set<String> samples = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            String pwd = Constast.randomInitialPwd();
            assertNotNull(pwd);
            assertEquals(10, pwd.length(), "长度应为 10");
            assertFalse(pwd.contains("0") || pwd.contains("O") || pwd.contains("1")
                            || pwd.contains("l") || pwd.contains("I"),
                    "必须剔除易混淆字符 0/O/1/l/I，实际=" + pwd);
            assertTrue(pwd.matches("[ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789]{10}"),
                    "字符必须落在受控字符集内，实际=" + pwd);
            assertFalse(FIXED_LEGACY_PWD.equals(pwd));
            samples.add(pwd);
        }
        assertTrue(samples.size() > 40, "50 次采样应几乎全部不同，实际不同数=" + samples.size());
    }

    @Test
    @DisplayName("T-03 resetPwd：落库哈希匹配返回的临时口令，且不再等于 123456")
    void resetPwd_usesRandomTempPassword() {
        IUserService userService = mock(IUserService.class);
        UserController controller = new UserController();
        inject(controller, "userService", userService);

        User target = new User().setId(100).setLoginname("qa_normal").setName("普通用户")
                .setType(Constast.USER_TYPE_NORMAL).setAvailable(Constast.AVAILABLE_TRUE);
        when(userService.getById(100)).thenReturn(target);

        ResultObj r = controller.resetPwd(100);

        assertEquals(Constast.OK, r.getCode(), "普通用户重置应成功");
        assertNotNull(r.getData(), "必须一次性返回临时口令明文");
        String tempPwd = String.valueOf(r.getData());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).updateById(captor.capture());
        String stored = captor.getValue().getPwd();
        assertTrue(PasswordUtil.matches(tempPwd, stored), "落库哈希必须与返回的临时口令匹配");
        assertFalse(PasswordUtil.matches(FIXED_LEGACY_PWD, stored), "不得再重置为固定口令 123456");
        assertFalse(PasswordUtil.isLegacy(stored), "必须使用 PBKDF2 而非旧 MD5");
    }

    @Test
    @DisplayName("T-04 createUser：显式传密码则采用该密码且不回显")
    void createUser_explicitPasswordHonored() {
        UserServiceImpl svc = spy(new UserServiceImpl());
        doReturn(0L).when(svc).count(any());
        doReturn(true).when(svc).save(any(User.class));

        UserVo vo = new UserVo();
        vo.setLoginname("qa_explicit");
        vo.setName("显式口令用户");
        vo.setPwd("MyOwn#Pwd1");

        String returned = svc.createUser(vo);

        assertNull(returned, "显式传密码时不应回显临时口令");
        assertTrue(PasswordUtil.matches("MyOwn#Pwd1", vo.getPwd()), "必须采用管理员指定的密码");
    }

    @Test
    @DisplayName("T-05 createUser：未传密码则生成随机初始口令并返回，且不等于 123456")
    void createUser_randomWhenNoPassword() {
        UserServiceImpl svc = spy(new UserServiceImpl());
        doReturn(0L).when(svc).count(any());
        doReturn(true).when(svc).save(any(User.class));

        UserVo vo = new UserVo();
        vo.setLoginname("qa_random");
        vo.setName("随机口令用户");
        vo.setPwd(null);

        String returned = svc.createUser(vo);

        assertNotNull(returned, "未传密码时必须返回随机初始口令");
        assertEquals(10, returned.length());
        assertTrue(PasswordUtil.matches(returned, vo.getPwd()), "落库哈希必须与返回的初始口令匹配");
        assertFalse(PasswordUtil.matches(FIXED_LEGACY_PWD, vo.getPwd()), "不得再使用固定口令 123456");
    }

    @Test
    @DisplayName("T-06 createUser：空串密码按未传处理（不落空口令）")
    void createUser_blankPasswordTreatedAsAbsent() {
        UserServiceImpl svc = spy(new UserServiceImpl());
        doReturn(0L).when(svc).count(any());
        doReturn(true).when(svc).save(any(User.class));

        UserVo vo = new UserVo();
        vo.setLoginname("qa_blank");
        vo.setName("空口令用户");
        vo.setPwd("   ");

        String returned = svc.createUser(vo);

        assertNotNull(returned, "空白密码必须视为未传，转为随机初始口令");
        assertTrue(PasswordUtil.matches(returned, vo.getPwd()));
    }
}
