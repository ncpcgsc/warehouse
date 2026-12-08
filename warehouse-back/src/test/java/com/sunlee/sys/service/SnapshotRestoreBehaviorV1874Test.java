package com.sunlee.sys.service;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.74 / P1-3：SnapshotRestoreService 行为测试（此前仅有结构测试）。
 *
 * <p>聚焦 buildPlan 的安全闸门：口令校验失败必须抛异常且<b>不得签发确认码</b>；
 * 空口令必须被拒。这是恢复流程的第一道闸门，行为正确性直接决定后续覆盖写库是否被误放行。
 *
 * @author sunlee
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("v1.8.74：快照恢复计划行为测试")
class SnapshotRestoreBehaviorV1874Test {

    @Mock
    private PasswordVerifyService passwordVerifyService;
    @Mock
    private OneTimeCodeService oneTimeCodeService;

    @InjectMocks
    private SnapshotRestoreService service;

    private static User superAdmin() {
        return new User().setId(7).setType(Constast.USER_TYPE_SUPER).setLoginname("admin");
    }

    @Test
    @DisplayName("T-01 ★ 口令错误抛 BusinessException 且不签发确认码")
    void wrongPasswordRejectsAndNoCodeIssued() {
        when(passwordVerifyService.matchesCurrentUser("wrong")).thenReturn(false);
        try (MockedStatic<WebUtils> w = mockStatic(WebUtils.class)) {
            w.when(WebUtils::currentUserOrNull).thenReturn(superAdmin());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.buildPlan("wrong", "snapshot.xlsx"));
            assertEquals("登录密码不正确，请重新输入", ex.getMessage());
            verify(oneTimeCodeService, never()).issue(any(), any());
        }
    }

    @Test
    @DisplayName("T-02 ★ 空口令被拒且不签发确认码")
    void emptyPasswordRejected() {
        try (MockedStatic<WebUtils> w = mockStatic(WebUtils.class)) {
            w.when(WebUtils::currentUserOrNull).thenReturn(superAdmin());

            BusinessException ex = assertThrows(BusinessException.class,
                    () -> service.buildPlan("", "snapshot.xlsx"));
            assertEquals("请输入登录密码", ex.getMessage());
            verify(oneTimeCodeService, never()).issue(any(), any());
        }
    }

    @Test
    @DisplayName("T-03 ★ 未登录时 buildPlan 直接拒绝（fail-closed）")
    void noLoginRejected() {
        try (MockedStatic<WebUtils> w = mockStatic(WebUtils.class)) {
            w.when(WebUtils::currentUserOrNull).thenReturn(null);

            assertThrows(BusinessException.class,
                    () -> service.buildPlan("pw", "snapshot.xlsx"));
            verify(passwordVerifyService, never()).matchesCurrentUser(any());
        }
    }
}
