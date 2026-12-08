package com.sunlee.sys.controller;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.DataExcelService;
import com.sunlee.sys.service.OneTimeCodeService;
import com.sunlee.sys.service.PasswordVerifyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** E2：Excel 覆盖导入必须经过服务端一次性确认码闸门。 */
class DataExcelControllerSecurityTest {

    private DataExcelController controller;
    private DataExcelService dataExcelService;
    private OneTimeCodeService oneTimeCodeService;
    private PasswordVerifyService passwordVerifyService;

    @BeforeEach
    void setUp() {
        controller = new DataExcelController();
        dataExcelService = mock(DataExcelService.class);
        oneTimeCodeService = mock(OneTimeCodeService.class);
        passwordVerifyService = mock(PasswordVerifyService.class);
        ReflectionTestUtils.setField(controller, "dataExcelService", dataExcelService);
        ReflectionTestUtils.setField(controller, "oneTimeCodeService", oneTimeCodeService);
        ReflectionTestUtils.setField(controller, "passwordVerifyService", passwordVerifyService);
    }

    private User superAdmin() {
        return new User().setId(7).setType(Constast.USER_TYPE_SUPER).setLoginname("admin");
    }

    @Test
    @DisplayName("T-E2-01 密码验证通过才签发 import scope 确认码")
    void importPlanIssuesScopedCodeAfterPasswordVerification() {
        when(passwordVerifyService.matchesCurrentUser("pw")).thenReturn(true);
        when(oneTimeCodeService.issue(OneTimeCodeService.SCOPE_IMPORT, 7)).thenReturn("123456");
        try (MockedStatic<WebUtils> webUtils = mockStatic(WebUtils.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            webUtils.when(WebUtils::currentUserOrNull).thenReturn(superAdmin());
            ResultObj result = controller.importPlan("pw");
            assertEquals(Constast.OK, result.getCode());
            assertEquals("123456", ((Map<?, ?>) result.getData()).get("confirmCode"));
        }
        verify(passwordVerifyService).matchesCurrentUser("pw");
        verify(oneTimeCodeService).issue(OneTimeCodeService.SCOPE_IMPORT, 7);
    }

    /**
     * v1.8.53 / S-02：确认码消费已移入维护闸门的临界区，Controller 改为把消费动作
     * 作为回调传给服务层；只有服务层真正拿到锁才会执行它。
     */
    @Test
    @DisplayName("T-E2-02 导入把确认码消费作为锁内回调传入，回调执行时才消费")
    void importPassesConsumeAsLockScopedCallback() {
        when(dataExcelService.importData(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();   // 模拟服务层拿到维护锁后执行回调
            return Map.<String, Object>of("bus_goods", 2);
        });
        try (MockedStatic<WebUtils> webUtils = mockStatic(WebUtils.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            webUtils.when(WebUtils::currentUserOrNull).thenReturn(superAdmin());
            ResultObj result = controller.importData("123456");
            assertEquals(Constast.OK, result.getCode());
        }
        verify(dataExcelService).importData(any(Runnable.class));
        verify(dataExcelService, never()).importData();
        verify(oneTimeCodeService).consume(OneTimeCodeService.SCOPE_IMPORT, 7, "123456");
    }

    @Test
    @DisplayName("T-E2-02b 抢锁失败（回调未执行）时确认码不被白白消费")
    void consumeNotExecutedWhenCallbackIsNotInvoked() {
        when(dataExcelService.importData(any(Runnable.class)))
                .thenThrow(new BusinessException("系统正在执行数据维护，请稍后重试"));
        try (MockedStatic<WebUtils> webUtils = mockStatic(WebUtils.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            webUtils.when(WebUtils::currentUserOrNull).thenReturn(superAdmin());
            assertThrows(BusinessException.class, () -> controller.importData("123456"));
        }
        verify(oneTimeCodeService, never()).consume(eq(OneTimeCodeService.SCOPE_IMPORT), eq(7), eq("123456"));
    }

    @Test
    @DisplayName("T-E2-03 确认码错误时由锁内回调抛出，导入主体零执行（防重放/防绕过）")
    void invalidCodeFailsInsideLockScopedCallback() {
        doThrow(new BusinessException("确认码不正确"))
                .when(oneTimeCodeService).consume(OneTimeCodeService.SCOPE_IMPORT, 7, "bad");
        AtomicBoolean importBodyReached = new AtomicBoolean(false);
        when(dataExcelService.importData(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();   // 回调抛异常，下面一行不应到达
            importBodyReached.set(true);
            return Map.<String, Object>of();
        });
        try (MockedStatic<WebUtils> webUtils = mockStatic(WebUtils.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            webUtils.when(WebUtils::currentUserOrNull).thenReturn(superAdmin());
            assertThrows(BusinessException.class, () -> controller.importData("bad"));
        }
        assertFalse(importBodyReached.get(), "确认码校验失败后不得进入导入主体");
        verify(oneTimeCodeService).consume(eq(OneTimeCodeService.SCOPE_IMPORT), eq(7), eq("bad"));
        verify(dataExcelService).importData(any(Runnable.class));
    }
}
