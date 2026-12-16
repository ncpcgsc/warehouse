package com.sunlee.sys.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.ValueResult;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.IDeptService;
import com.sunlee.sys.service.IRoleService;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.service.SessionRevocationSupport;
import com.sunlee.sys.vo.UserVo;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：UserController 端点行为直连单测。
 * 重点：越权提权收敛（type/available 强制取库值、pwd 置空）、删/改密守卫（超管禁删禁改、禁止自删）、
 * 会话撤销、审计日志、旧密码校验各分支。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserController：提权收敛 / 删改密守卫 / 会话撤销 / 改密分支")
class UserControllerBehaviorTest {

    @Mock
    private IUserService userService;
    @Mock
    private IDeptService deptService;
    @Mock
    private IRoleService roleService;
    @Mock
    private SessionRevocationSupport sessionRevocationSupport;

    @InjectMocks
    private UserController controller;

    private static User user(int id, String name) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setLoginname("login" + id);
        return u;
    }

    @Test
    void loadAllUser_fillsDeptAndLeaderNamesInBatch() {
        User u1 = user(1, "甲");
        u1.setDeptid(10);
        u1.setMgr(20);
        User u2 = user(2, "乙");
        u2.setDeptid(10);
        u2.setMgr(0);
        Page<User> page = new Page<>(1, 10);
        page.setTotal(2L);
        page.setRecords(List.of(u1, u2));
        when(userService.pageByCondition(anyLong(), anyLong(), any(UserVo.class))).thenReturn(page);
        Dept d = new Dept();
        d.setId(10);
        d.setName("生产部");
        when(deptService.listByIds(anyCollection())).thenReturn(List.of(d));
        User leader = user(20, "领导A");
        when(userService.listByIds(anyCollection())).thenReturn(List.of(leader));

        var view = controller.loadAllUser(new UserVo());

        assertEquals(2L, view.getCount());
        assertEquals("生产部", u1.getDeptname());
        assertEquals("生产部", u2.getDeptname());
        assertEquals("领导A", u1.getLeadername());
        assertNull(u2.getLeadername());
    }

    @Test
    void loadAllUser_emptyPageSkipsLookups() {
        Page<User> page = new Page<>(1, 10);
        page.setTotal(0L);
        when(userService.pageByCondition(anyLong(), anyLong(), any(UserVo.class))).thenReturn(page);

        assertEquals(0L, controller.loadAllUser(new UserVo()).getCount());
        verify(deptService, never()).listByIds(anyCollection());
    }

    @Test
    void loadUserMaxOrderNum_returnsValueOrFallbackOnError() {
        when(userService.nextOrderNum()).thenReturn(12);
        ValueResult<Integer> ok = controller.loadUserMaxOrderNum();
        assertEquals(12, ok.getValue());

        when(userService.nextOrderNum()).thenThrow(new RuntimeException("db down"));
        assertEquals(1, controller.loadUserMaxOrderNum().getValue());
    }

    @Test
    void loadUsersByDeptId_delegates() {
        when(userService.list(any(QueryWrapper.class))).thenReturn(List.of(user(1, "甲")));
        assertEquals(1, ((List<?>) controller.loadUsersByDeptIp(10).getData()).size());
    }

    @Test
    void changeChineseToPinyin_handlesNullAndText() {
        assertEquals("", controller.changeChineseToPinyin(null).getValue());
        String py = controller.changeChineseToPinyin("张三").getValue();
        assertNotNull(py);
        assertTrue(py.toLowerCase().contains("zhang"));
    }

    @Test
    void addUser_returnsOneTimeTempPasswordWithoutTouchingSharedConstant() {
        UserVo vo = new UserVo();
        vo.setLoginname("newbie");
        when(userService.createUser(vo)).thenReturn("Tmp#123");
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            ResultObj r = controller.addUser(vo);
            assertEquals(Constast.OK, r.getCode());
            assertEquals("添加成功", r.getMsg());
            assertEquals("Tmp#123", r.getData());
            assertNull(ResultObj.ADD_SUCCESS.getData());
        }
    }

    @Test
    void addUser_withoutTempPasswordReturnsAddSuccess() {
        UserVo vo = new UserVo();
        when(userService.createUser(vo)).thenReturn(null);
        assertSame(ResultObj.ADD_SUCCESS, controller.addUser(vo));
    }

    @Test
    void loadUserById_returnsEntity() {
        User u = user(3, "丙");
        when(userService.getById(3)).thenReturn(u);
        assertSame(u, controller.loadUserById(3).getData());
    }

    @Test
    void updateUser_rejectsMissingAndSuperAdminTargets() {
        UserVo noId = new UserVo();
        assertEquals("用户不存在或ID为空", controller.updateUser(noId).getMsg());

        UserVo superTarget = new UserVo();
        superTarget.setId(1);
        User sup = user(1, "超管");
        sup.setType(Constast.USER_TYPE_SUPER);
        when(userService.getById(1)).thenReturn(sup);
        assertEquals("超级管理员账号不允许通过此接口修改", controller.updateUser(superTarget).getMsg());
        verify(userService, never()).updateById(any());
    }

    @Test
    void updateUser_forcesTypeAvailableFromDbAndClearsPwd() {
        UserVo vo = new UserVo();
        vo.setId(8);
        vo.setType(Constast.USER_TYPE_SUPER);
        vo.setAvailable(Constast.AVAILABLE_FALSE);
        vo.setPwd("hacked");
        User existing = user(8, "普通用户");
        existing.setType(Constast.USER_TYPE_NORMAL);
        existing.setAvailable(Constast.AVAILABLE_TRUE);
        when(userService.getById(8)).thenReturn(existing);

        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateUser(vo));

        assertEquals(Constast.USER_TYPE_NORMAL, vo.getType());
        assertEquals(Constast.AVAILABLE_TRUE, vo.getAvailable());
        assertNull(vo.getPwd());
        verify(userService).updateById(vo);
    }

    @Test
    void deleteUser_missingTargetReturnsDeleteError() {
        when(userService.getById(5)).thenReturn(null);
        assertSame(ResultObj.DELETE_ERROR, controller.deleteUser(5));
        verify(userService, never()).removeById(any());
    }

    @Test
    void deleteUser_rejectsSuperAdminAndSelfDelete() {
        User sup = user(1, "超管");
        sup.setType(Constast.USER_TYPE_SUPER);
        when(userService.getById(1)).thenReturn(sup);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(9, "管理员"));
            assertEquals("超级管理员账号不允许删除", controller.deleteUser(1).getMsg());
        }

        User normal = user(5, "普通");
        normal.setType(Constast.USER_TYPE_NORMAL);
        when(userService.getById(5)).thenReturn(normal);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(5, "普通"));
            assertEquals("不允许删除当前登录账号", controller.deleteUser(5).getMsg());
        }
        verify(userService, never()).removeById(any());
    }

    @Test
    void deleteUser_successRemovesAndRevokesSession() {
        User normal = user(6, "普通");
        normal.setType(Constast.USER_TYPE_NORMAL);
        when(userService.getById(6)).thenReturn(normal);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(9, "管理员"));

            assertSame(ResultObj.DELETE_SUCCESS, controller.deleteUser(6));
        }
        verify(userService).removeById(6);
        verify(sessionRevocationSupport).revoke(6);
    }

    @Test
    void resetPwd_guardsAndSuccessFlow() {
        assertSame(ResultObj.UPDATE_ERROR, controller.resetPwd(404));

        User sup = user(1, "超管");
        sup.setType(Constast.USER_TYPE_SUPER);
        when(userService.getById(1)).thenReturn(sup);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            assertEquals("超级管理员账号密码不允许在此重置", controller.resetPwd(1).getMsg());
        }

        User normal = user(5, "普通");
        normal.setType(Constast.USER_TYPE_NORMAL);
        normal.setPwd("old-hash");
        when(userService.getById(5)).thenReturn(normal);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            ResultObj r = controller.resetPwd(5);

            assertEquals(Constast.OK, r.getCode());
            assertEquals("密码已重置", r.getMsg());
            String tempPwd = (String) r.getData();
            assertNotNull(tempPwd);
            assertNotEquals("old-hash", normal.getPwd());
            assertNotEquals(tempPwd, normal.getPwd(), "响应中的临时口令必须是明文而非哈希");
            verify(userService).updateById(normal);
            verify(sessionRevocationSupport).revoke(5);
        }
    }

    @Test
    void queryMgrByUserId_mapsTrueAndFalse() {
        when(userService.queryMgrByUserId(1)).thenReturn(true);
        when(userService.queryMgrByUserId(2)).thenReturn(false);

        assertSame(ResultObj.DELETE_ERROR_NEWS, controller.queryMgrByUserId(1));
        assertSame(ResultObj.DELETE_QUERY, controller.queryMgrByUserId(2));
    }

    @Test
    void initRoleByUserId_marksCheckedRolesToleratingNullIds() {
        List<Map<String, Object>> maps = new ArrayList<>();
        Map<String, Object> m1 = new HashMap<>();
        m1.put("id", 1);
        Map<String, Object> m2 = new HashMap<>();
        m2.put("id", 2);
        maps.add(m1);
        maps.add(m2);
        when(roleService.listMaps(any(QueryWrapper.class))).thenReturn(maps);
        when(roleService.queryUserRoleIdsByUid(7)).thenReturn(new ArrayList<>(Arrays.asList(2, null)));

        var view = controller.initRoleByUserId(7);

        assertEquals(2L, view.getCount());
        assertEquals(Boolean.FALSE, m1.get("LAY_CHECKED"));
        assertEquals(Boolean.TRUE, m2.get("LAY_CHECKED"));
    }

    @Test
    void saveUserRole_delegatesAndRevokes() {
        assertSame(ResultObj.DISPATCH_SUCCESS, controller.saveUserRole(3, new Integer[]{1}));
        verify(userService).saveUserRole(3, new Integer[]{1});
        verify(sessionRevocationSupport).revoke(3);
    }

    @Test
    void changePassword_rejectsBlankInputs() {
        assertSame(ResultObj.UPDATE_ERROR, controller.changePassword(null, "a", "a"));
        assertSame(ResultObj.UPDATE_ERROR, controller.changePassword("old", " ", " "));
        assertSame(ResultObj.UPDATE_ERROR, controller.changePassword("old", "a", ""));
    }

    @Test
    void changePassword_requiresLoginAndExistingUser() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            assertEquals("会话已过期，请重新登录", controller.changePassword("old", "new", "new").getMsg());
        }
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "甲"));
            when(userService.getById(1)).thenReturn(null);
            assertEquals("用户不存在", controller.changePassword("old", "new", "new").getMsg());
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
            assertSame(ResultObj.UPDATE_ERROR, controller.changePassword("WrongOld", "a", "a"));
            assertSame(ResultObj.UPDATE_ERROR, controller.changePassword("RightOld1", "a", "b"));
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

            assertSame(ResultObj.UPDATE_SUCCESS, controller.changePassword("RightOld1", "NewPass1", "NewPass1"));
        }
        assertNotEquals(stored, dbUser.getPwd());
        verify(userService).updateById(dbUser);
        verify(sessionRevocationSupport).revoke(1);
    }

    @Test
    void getNowUser_returnsDefensiveCopyWithoutSecrets() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);
            assertNull(controller.getNowUser());
        }
        User sessionUser = user(1, "甲");
        sessionUser.setPwd("hash");
        sessionUser.setSalt("salt");
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(sessionUser);
            User copy = controller.getNowUser();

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
        assertEquals("用户不存在或ID为空", controller.updateUserInfo(ghost).getMsg());
        assertEquals("用户不存在或ID为空", controller.updateUserInfo(new UserVo()).getMsg());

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

            assertSame(ResultObj.UPDATE_SUCCESS, controller.updateUserInfo(vo));

            assertEquals(Constast.USER_TYPE_NORMAL, vo.getType());
            assertEquals(Constast.AVAILABLE_TRUE, vo.getAvailable());
            assertNull(vo.getPwd());
            assertEquals("/img/a.png", sessionUser.getImgpath());
            verify(userService).updateUserInfo(vo);
            verify(session).setAttribute("user", sessionUser);
        }
    }
}
