package com.sunlee.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.ForbiddenException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * v1.8.75 / P1-3：会话校验 fail-open 收敛为「读放行、写收紧」。
 *
 * <p>原语义：查询账号状态失败（DB 抖动）一律保守放行。问题在于 DB 持续故障期间，
 * 已停用/已删除账号仍可调用写端点（出库、盘点、清数据）—— 故障窗口即权限撤销失效窗口。
 *
 * <p>新语义：{@code isActive} 保持 fail-open（读路径不受影响），但记录连续失败次数；
 * 连续失败达阈值且当前请求为写请求时，{@code assertActive} 改为拒绝。
 *
 * <p>覆盖：① 计数累加与成功清零；② 阈值以下不收紧；③ 写请求达阈值拒绝；
 * ④ 读请求达阈值仍放行；⑤ 无请求上下文不收紧；⑥ 账号停用仍按原语义拒绝。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("v1.8.75 / P1-3：写请求 fail-closed")
class SessionFailClosedV1875Test {

    @Mock
    private IUserService userService;

    @InjectMocks
    private SessionRevocationSupport support;

    @AfterEach
    void clearRequestContext() {
        RequestContextHolder.resetRequestAttributes();
        support.clearCache();
    }

    private void bindRequest(String method) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod(method);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /**
     * 连续触发 n 次查库失败。
     *
     * <p>用 {@code doThrow} 而非 {@code when(...).thenThrow(...)}：后者在 stubbing 阶段
     * 会真实调用一次 mock 方法，若该参数此前已被 stub 为抛异常，会直接把异常抛在 stubbing 行
     * （Mockito 经典陷阱）。userId 从 {@code idBase} 起递增，避免命中状态缓存。
     */
    private void failTimes(int n, int idBase) {
        for (int i = 0; i < n; i++) {
            int id = idBase + i;
            doThrow(new RuntimeException("db down")).when(userService).getById(id);
            assertTrue(support.isActive(id), "查询失败仍须保守放行（读路径语义不变）");
        }
    }

    private void failTimes(int n) {
        failTimes(n, 1);
    }

    @Test
    @DisplayName("★ T-01 查库失败累加连续计数，成功后清零")
    void failuresAccumulateAndResetOnSuccess() {
        failTimes(2);
        assertEquals(2, support.consecutiveFailures(), "连续失败应计数");

        User ok = new User().setId(99).setAvailable(Constast.AVAILABLE_TRUE);
        when(userService.getById(99)).thenReturn(ok);
        assertTrue(support.isActive(99));
        assertEquals(0, support.consecutiveFailures(), "任一次成功须清零");
    }

    @Test
    @DisplayName("★ T-02 阈值以下不收紧：写请求仍放行")
    void belowThresholdStillOpen() {
        // assertActive 内部还会再查一次库（loginId=1），故此处只预置「阈值 - 2」次失败，
        // 使进入 assertActive 时的累计失败数恰为「阈值 - 1」。
        failTimes(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD - 2, 100);
        assertEquals(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD - 2, support.consecutiveFailures());

        bindRequest("POST");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getLoginIdAsInt).thenReturn(1);
            doThrow(new RuntimeException("db down")).when(userService).getById(1);
            support.assertActive();
        }
        assertEquals(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD - 1, support.consecutiveFailures(),
                "assertActive 内再失败一次后仍应低于阈值");
    }

    @Test
    @DisplayName("★ T-03 写请求达阈值：fail-closed 拒绝")
    void writeRequestRejectedAtThreshold() {
        failTimes(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD);
        assertEquals(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD, support.consecutiveFailures());

        bindRequest("POST");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getLoginIdAsInt).thenReturn(1);
            ForbiddenException ex = assertThrows(ForbiddenException.class, () -> support.assertActive());
            assertTrue(ex.getMessage().contains("账号状态校验失败"), ex.getMessage());
        }
    }

    @Test
    @DisplayName("★ T-04 读请求达阈值仍放行（DB 抖动不得让查询页全 403）")
    void readRequestStaysOpenAtThreshold() {
        failTimes(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD);

        bindRequest("GET");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getLoginIdAsInt).thenReturn(1);
            support.assertActive();
        }
    }

    @Test
    @DisplayName("★ T-05 无请求上下文（定时任务 / 单测直调）不收紧")
    void noRequestContextStaysOpen() {
        failTimes(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD);
        RequestContextHolder.resetRequestAttributes();

        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getLoginIdAsInt).thenReturn(1);
            support.assertActive();
        }
    }

    @Test
    @DisplayName("★ T-06 账号停用仍按原语义拒绝（收紧不得改变既有判定）")
    void disabledUserStillRejected() {
        User disabled = new User().setId(7).setAvailable(Constast.AVAILABLE_FALSE);
        when(userService.getById(7)).thenReturn(disabled);

        bindRequest("GET");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(true);
            stp.when(StpUtil::getLoginIdAsInt).thenReturn(7);
            ForbiddenException ex = assertThrows(ForbiddenException.class, () -> support.assertActive());
            assertTrue(ex.getMessage().contains("账号已停用"), ex.getMessage());
        }
        assertEquals(0, support.consecutiveFailures(), "正常查库不得计入失败计数");
    }

    @Test
    @DisplayName("★ T-07 未登录请求不进入状态校验（保持既有短路）")
    void anonymousRequestSkipsCheck() {
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::isLogin).thenReturn(false);
            support.assertActive();
        }
        assertFalse(support.consecutiveFailures() > 0, "未登录不得触发查库");
    }

    @Test
    @DisplayName("★ T-08 DELETE / PUT 同样按写请求收紧")
    void deleteAndPutAreWriteRequests() {
        int idBase = 200;
        for (String method : new String[]{"DELETE", "PUT"}) {
            support.clearCache();
            failTimes(SessionRevocationSupport.FAIL_CLOSED_THRESHOLD, idBase);
            bindRequest(method);
            try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
                stp.when(StpUtil::isLogin).thenReturn(true);
                stp.when(StpUtil::getLoginIdAsInt).thenReturn(idBase);
                assertThrows(ForbiddenException.class, () -> support.assertActive(),
                        method + " 应按写请求收紧");
            }
            RequestContextHolder.resetRequestAttributes();
            idBase += 10;
        }
    }
}
