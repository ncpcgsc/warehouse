package com.sunlee.sys.service;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.vo.UserVo;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 4（I-4）：UserCredentialSupport（从 UserController 机械提取的改密/资料/当前用户协作者）行为单测。
 * 用例由 UserControllerBehaviorTest 平移而来，断言逐条保持，证提取前后等价。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserCredentialSupport：改密分支 / 资料提权收敛 / getNowUser 副本")
class UserCredentialSupportTest {

    @Mock
    private IUserService userService;
    @Mock
    private SessionRevocationSupport sessionRevocationSupport;

    @InjectMocks
    private UserCredentialSupport support;

    private static User user(int id, String name) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setLoginname("login" + id);
        return u;
    }

    @Test
    void changePassword_rejectsBlankInputs() {
        assertSame(ResultObj.UPDATE_ERROR, support.changePassword(null, "a", "a"));
        assertSame(ResultObj.UPDATE_ERROR, support.changePassword("old", " ", " "));
        assertSame(ResultObj.UPDATE_ERROR, support.changePassword("old", "a", ""));
    }

    @Test
    void changePassword_requiresLoginAndExistingUser() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            assertEquals("会话已过期，请重新登录", support.changePassword("old", "new", "new").getMsg());
        }
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "甲"));
            when(userService.getById(1)).thenReturn(null);
            assertEquals("用户不存在", support.changePassword("old", "new", "new").getMsg());
        }
    }

    @Test
    void changePassword_rejectsWrongOldOrMismatchedNew() {
        String stored = PasswordUtil.hash("RightOld1");
        User dbUser = user(1, "甲");
        dbUser.setPwd(stored);
        when(userService.getById(1)).thenReturn(dbUser);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "甲"));
            assertSame(ResultObj.UPDATE_ERROR, support.changePassword("WrongOld", "a", "a"));
            assertSame(ResultObj.UPDATE_ERROR, support.changePassword("RightOld1", "a", "b"));
        }
        verify(userService, never()).updateById(any());
    }

    @Test
    void changePassword_successRehashesAndRevokes() {
        String stored = PasswordUtil.hash("RightOld1");
        User dbUser = user(1, "甲");
        dbUser.setPwd(stored);
        when(userService.getById(1)).thenReturn(dbUser);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "甲"));
            assertSame(ResultObj.UPDATE_SUCCESS, support.changePassword("RightOld1", "NewPass1", "NewPass1"));
        }
        assertNotEquals(stored, dbUser.getPwd());
        verify(userService).updateById(dbUser);
        verify(sessionRevocationSupport).revoke(1);
    }

    @Test
    void getNowUser_returnsDefensiveCopyWithoutSecrets() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            assertNull(support.getNowUser());
        }
        User sessionUser = user(1, "甲");
        sessionUser.setPwd("hash");
        sessionUser.setSalt("salt");
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(sessionUser);
            User copy = support.getNowUser();

            assertNotNull(copy);
            assertNull(copy.getPwd());
            assertNull(copy.getSalt());
            assertEquals("hash", sessionUser.getPwd(), "不得清空会话中共享对象的密码字段");
        }
    }

    @Test
    void updateUserInfo_rejectsMissing_andForcesFieldsOnSuccess() {
        UserVo ghost = new UserVo();
        ghost.setId(99);
        assertEquals("用户不存在或ID为空", support.updateUserInfo(ghost).getMsg());
        assertEquals("用户不存在或ID为空", support.updateUserInfo(new UserVo()).getMsg());

        User existing = user(7, "甲");
        existing.setType(Constast.USER_TYPE_NORMAL);
        existing.setAvailable(Constast.AVAILABLE_TRUE);
        when(userService.getById(7)).thenReturn(existing);
        UserVo vo = new UserVo();
        vo.setId(7);
        vo.setType(Constast.USER_TYPE_SUPER);
        vo.setAvailable(Constast.AVAILABLE_FALSE);
        vo.setPwd("hacked");
        vo.setImgpath("/img/a.png");

        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            User sessionUser = user(7, "甲");
            HttpSession session = mock(HttpSession.class);
            web.when(WebUtils::currentUserOrNull).thenReturn(sessionUser);
            web.when(WebUtils::getSession).thenReturn(session);

            assertSame(ResultObj.UPDATE_SUCCESS, support.updateUserInfo(vo));

            assertEquals(Constast.USER_TYPE_NORMAL, vo.getType());
            assertEquals(Constast.AVAILABLE_TRUE, vo.getAvailable());
            assertNull(vo.getPwd());
            assertEquals("/img/a.png", sessionUser.getImgpath());
            verify(userService).updateUserInfo(vo);
            verify(session).setAttribute("user", sessionUser);
        }
    }
}
