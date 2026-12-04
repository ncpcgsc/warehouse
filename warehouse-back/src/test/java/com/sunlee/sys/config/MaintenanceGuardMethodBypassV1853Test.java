package com.sunlee.sys.config;

import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.MaintenanceGate;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 / S-01：维护闸门不得再按 HTTP method 放行写端点。
 *
 * <p>核心验收：维护窗口内（tryEnterWrite=false）用 GET 调写接口也必须被拒绝。
 * 修复前 preHandle 命中 READ_METHODS 直接 return true，本测试第一条必然 FAIL。
 */
class MaintenanceGuardMethodBypassV1853Test {

    private MaintenanceGuardInterceptor interceptor(MaintenanceGate gate) {
        return new MaintenanceGuardInterceptor(gate);
    }

    private MockHttpServletRequest req(String method, String uri) {
        return new MockHttpServletRequest(method, uri);
    }

    private void assertRejected(String method, String uri) {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        when(gate.tryEnterWrite()).thenReturn(false);
        when(gate.currentOperation()).thenReturn("Excel 覆盖导入");

        BusinessException ex = assertThrows(BusinessException.class,
                () -> interceptor(gate).preHandle(req(method, uri), new MockHttpServletResponse(), new Object()));
        assertTrue(ex.getMessage().contains("数据维护"), "拒绝原因应可读");
        verify(gate, times(1)).tryEnterWrite();
    }

    @Test
    void getToWriteEndpointIsNoLongerBypassed() {
        assertRejected("GET", "/inport/addInport");
        assertRejected("GET", "/outbound/addOutbound");
        assertRejected("GET", "/transfer/execute");
    }

    @Test
    void headAndTraceToWriteEndpointAreNotBypassed() {
        // HEAD/TRACE 与 GET 一样会路由到未限定 method 的 @RequestMapping handler
        assertRejected("HEAD", "/inport/addInport");
        assertRejected("TRACE", "/outbound/addOutbound");
    }

    @Test
    void postWriteEndpointStillRejected() {
        assertRejected("POST", "/goods/deleteGoods");
    }

    @Test
    void optionsPreflightIsAllowedWithoutEnteringGate() {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        assertTrue(interceptor(gate).preHandle(req("OPTIONS", "/inport/addInport"),
                new MockHttpServletResponse(), new Object()));
        verify(gate, never()).tryEnterWrite();
    }

    @Test
    void staticResourcesAndIndexAreAllowed() {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        for (String uri : new String[]{"/", "/index.html", "/assets/index-BKizmX0b.js",
                "/assets/style.css?v=1", "/favicon.ico", "/logo.svg"}) {
            assertTrue(interceptor(gate).preHandle(req("GET", uri),
                    new MockHttpServletResponse(), new Object()), "应放行：" + uri);
        }
        verify(gate, never()).tryEnterWrite();
        assertTrue(MaintenanceGuardInterceptor.isStaticResource("/assets/x.js"));
        assertFalse(MaintenanceGuardInterceptor.isStaticResource("/inport/addInport"),
                "活性对照：业务端点不能被判成静态资源");
    }

    @Test
    void exemptLoginAndMaintenanceEndpointsAreAllowed() {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        for (String uri : new String[]{"/api/login/login", "/login/currentUser",
                "/sys/excel/import", "/sys/purge/execute", "/sys/backup/restore"}) {
            assertTrue(interceptor(gate).preHandle(req("GET", uri),
                    new MockHttpServletResponse(), new Object()), "应放行：" + uri);
        }
        verify(gate, never()).tryEnterWrite();
    }

    @Test
    void successfulEnterIsPairedWithExitOnAfterCompletion() {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        when(gate.tryEnterWrite()).thenReturn(true);
        MaintenanceGuardInterceptor interceptor = interceptor(gate);
        MockHttpServletRequest request = req("GET", "/inport/loadAllInport");

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()),
                "正常态下读请求也应成功进入计数（不改变可用性）");
        interceptor.afterCompletion(request, new MockHttpServletResponse(), new Object(), null);
        verify(gate, times(1)).exitWrite();
    }

    @Test
    void staticGate_readMethodShortcutMustNotReturn() throws Exception {
        // 若有人恢复「按 method 直接放行」，上面的行为断言会 FAIL；这里再钉死源码形态，
        // 避免用「放宽白名单」的方式假装修复。
        String src = Files.readString(
                Paths.get("src/main/java/com/sunlee/sys/config/MaintenanceGuardInterceptor.java"),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertFalse(src.contains("READ_METHODS.contains"), "不得再按 HTTP method 快捷放行");
        assertTrue(src.contains("isStaticResource(uri)"), "静态资源判定必须接入 preHandle");
        assertTrue(src.contains("tryEnterWrite()"), "业务端点必须真正进入闸门");
    }
}
