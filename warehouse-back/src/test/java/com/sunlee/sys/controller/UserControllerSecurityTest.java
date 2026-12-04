package com.sunlee.sys.controller;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.vo.UserVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批次 1 安全加固（H-1 提权收敛 / H-2 超管守卫）的回归测试。
 *
 * <p><b>为什么用 Mockito 而非 {@code @SpringBootTest}</b>：H-1/H-2 的核心是 Controller 层的
 * 越权守卫逻辑（「type/available 以库中原值为准」「超管拒绝修改/删除/重置」），
 * 这些分支用真实 DB 反而难断言——{@code updateById} 后测试事务回滚，无法观察「是否被强制覆盖」；
 * 而 Mockito 可精确控制 {@code userService.getById} 返回的超管/普通用户夹具，
 * 直接捕获传给 {@code updateById} 的实参断言覆盖结果。不依赖 DB、更快、断言更精准。
 *
 * <p><b>覆盖点（5 条）</b>：
 * <ol>
 *   <li>T-01 updateUser 请求体篡改 {@code type=SUPER} 提权 → 被库中原值覆盖，落库仍为普通用户；</li>
 *   <li>T-02 updateUser 请求体篡改 {@code available=0} 停用 → 被库中原值覆盖，落库仍为可用；</li>
 *   <li>T-03 updateUser 目标本身是超管 → 直接拒绝，不调用 updateById；</li>
 *   <li>T-04 deleteUser 删除超管 → 拒绝，不调用 removeById；</li>
 *   <li>T-05 resetPwd 重置超管密码 → 拒绝，不调用 updateById。</li>
 * </ol>
 *
 * @author sunlee
 */
@DisplayName("UserController 越权守卫回归 (批次1 H-1/H-2)")
class UserControllerSecurityTest {

    private UserController controller;
    private IUserService userService;

    @BeforeEach
    void setUp() {
        userService = mock(IUserService.class);
        controller = new UserController();
        // 通过反射注入 mock（Controller 字段为 @Autowired private，无 setter）
        injectField(controller, "userService", userService);
    }

    private void injectField(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new RuntimeException("注入 mock 失败: " + field, e);
        }
    }

    /** 构造一个普通用户（type=1, available=1） */
    private User normalUser() {
        return new User().setId(100).setLoginname("qa_normal").setName("普通用户")
                .setType(Constast.USER_TYPE_NORMAL).setAvailable(Constast.AVAILABLE_TRUE);
    }

    /** 构造一个超管用户（type=0） */
    private User superUser() {
        return new User().setId(1).setLoginname("admin").setName("超级管理员")
                .setType(Constast.USER_TYPE_SUPER).setAvailable(Constast.AVAILABLE_TRUE);
    }

    @Test
    @DisplayName("T-01 updateUser 篡改 type 提权 → 被库中原值覆盖，落库仍为普通用户")
    void updateUser_escalateType_forcedBackToOriginal() {
        User existing = normalUser();
        when(userService.getById(100)).thenReturn(existing);

        UserVo vo = new UserVo();
        vo.setId(100);
        vo.setType(Constast.USER_TYPE_SUPER);   // 攻击者试图提权为超管
        vo.setAvailable(Constast.AVAILABLE_TRUE);
        vo.setName("改名");

        ResultObj r = controller.updateUser(vo);

        assertEquals(Constast.OK, r.getCode(), "普通用户正常修改应成功");
        // 捕获传给 updateById 的实参，断言 type 被强制还原为普通用户、available 保持可用
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).updateById(captor.capture());
        User persisted = captor.getValue();
        assertEquals(Constast.USER_TYPE_NORMAL, persisted.getType(), "type 必须被库中原值覆盖，禁止提权");
        assertEquals(Constast.AVAILABLE_TRUE, persisted.getAvailable(), "available 必须被库中原值覆盖");
        assertNull(persisted.getPwd(), "pwd 必须置空，防篡改密码字段");
    }

    @Test
    @DisplayName("T-02 updateUser 篡改 available 停用 → 被库中原值覆盖，落库仍为可用")
    void updateUser_escalateAvailable_forcedBackToOriginal() {
        User existing = normalUser();
        when(userService.getById(100)).thenReturn(existing);

        UserVo vo = new UserVo();
        vo.setId(100);
        vo.setType(Constast.USER_TYPE_NORMAL);
        vo.setAvailable(Constast.AVAILABLE_FALSE);       // 攻击者试图把目标用户停用（篡改启用状态）
        vo.setName("改名");

        ResultObj r = controller.updateUser(vo);

        assertEquals(Constast.OK, r.getCode());
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).updateById(captor.capture());
        User persisted = captor.getValue();
        assertEquals(Constast.USER_TYPE_NORMAL, persisted.getType(), "type 必须还原");
        assertEquals(Constast.AVAILABLE_TRUE, persisted.getAvailable(), "available 必须还原为库中原值(可用)，禁止请求体停用他人");
    }

    @Test
    @DisplayName("T-03 updateUser 目标本身是超管 → 直接拒绝，不调用 updateById")
    void updateUser_superAdminTarget_rejected() {
        User existing = superUser();
        when(userService.getById(1)).thenReturn(existing);

        UserVo vo = new UserVo();
        vo.setId(1);
        vo.setType(Constast.USER_TYPE_NORMAL);  // 试图把超管降级，同样禁止
        vo.setAvailable(Constast.AVAILABLE_TRUE);

        ResultObj r = controller.updateUser(vo);

        assertEquals(Constast.ERROR, r.getCode(), "超管账号必须拒绝修改");
        assertNotNull(r.getMsg());
        verify(userService, never()).updateById(any());
    }

    @Test
    @DisplayName("T-04 deleteUser 删除超管 → 拒绝，不调用 removeById")
    void deleteUser_superAdmin_rejected() {
        User target = superUser();
        when(userService.getById(1)).thenReturn(target);

        ResultObj r = controller.deleteUser(1);

        assertEquals(Constast.ERROR, r.getCode(), "超管账号必须拒绝删除");
        assertNotNull(r.getMsg());
        verify(userService, never()).removeById(any());
    }

    @Test
    @DisplayName("T-05 resetPwd 重置超管密码 → 拒绝，不调用 updateById")
    void resetPwd_superAdmin_rejected() {
        User target = superUser();
        when(userService.getById(1)).thenReturn(target);

        ResultObj r = controller.resetPwd(1);

        assertEquals(Constast.ERROR, r.getCode(), "超管账号必须拒绝重置密码");
        assertNotNull(r.getMsg());
        verify(userService, never()).updateById(any());
    }
}
