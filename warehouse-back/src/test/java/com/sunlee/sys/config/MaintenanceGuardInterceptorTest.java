package com.sunlee.sys.config;

import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.MaintenanceGate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 维护模式写守卫断言（v1.8.51 · CON-09）。
 *
 * <p>核心：维护窗口内业务请求必须被<b>明确拒绝</b>（而不是放行后静默提交）。
 *
 * <p><b>v1.8.53 / S-01 语义变更</b>：本项目端点几乎都不限定 HTTP method，
 * 无法从 GET/POST 区分读写，原「GET 一律放行」会被 GET 调写接口绕过。
 * 现改为反转默认：静态资源、登录/维护端点、OPTIONS 预检放行，其余业务端点
 * （含 GET 读接口）统一进入闸门。正常模式零副作用且登记/释放成对。
 */
class MaintenanceGuardInterceptorTest {

    private final MaintenanceGate gate = new MaintenanceGate();
    private final MaintenanceGuardInterceptor interceptor = new MaintenanceGuardInterceptor(gate);

    private MockHttpServletRequest post(String uri) {
        return new MockHttpServletRequest("POST", uri);
    }

    @Test
    @DisplayName("★ CON-09：正常模式写请求放行并登记，afterCompletion 成对释放")
    void normalModeRegistersAndReleasesInflight() {
        MockHttpServletRequest req = post("/goods/addGoods");
        assertTrue(interceptor.preHandle(req, new MockHttpServletResponse(), new Object()));
        assertEquals(1, gate.inflightWrites());
        interceptor.afterCompletion(req, new MockHttpServletResponse(), new Object(), null);
        assertEquals(0, gate.inflightWrites());
    }

    @Test
    @DisplayName("★ CON-09：afterCompletion 在异常路径同样释放（含抛异常的请求）")
    void releasesOnExceptionPath() {
        MockHttpServletRequest req = post("/outbound/addOutbound");
        assertTrue(interceptor.preHandle(req, new MockHttpServletResponse(), new Object()));
        interceptor.afterCompletion(req, new MockHttpServletResponse(),
                new Object(), new IllegalStateException("boom"));
        assertEquals(0, gate.inflightWrites(), "异常路径漏释放会让后续维护操作永久排空超时");
    }

    @Test
    @DisplayName("★ CON-09 / S-01：维护窗口内业务端点统一被拒（含 GET），静态/登录/维护端点放行")
    void maintenanceModeRejectsAllBusinessRequests() {
        String result = gate.runExclusive("Excel 覆盖导入", () -> {
            // 写端点（POST）被拒
            BusinessException ex = assertThrows(BusinessException.class, () ->
                    interceptor.preHandle(post("/goods/addGoods"),
                            new MockHttpServletResponse(), new Object()));
            assertTrue(ex.getMessage().contains("业务请求已暂时拒绝"), ex.getMessage());
            assertTrue(ex.getMessage().contains("Excel 覆盖导入"), "拒绝文案应带当前操作名");

            // v1.8.53 / S-01：GET 业务端点不再按 method 放行，否则可绕过闸门
            BusinessException getEx = assertThrows(BusinessException.class, () ->
                    interceptor.preHandle(new MockHttpServletRequest("GET", "/goods/loadAll"),
                            new MockHttpServletResponse(), new Object()));
            assertTrue(getEx.getMessage().contains("数据维护"), "GET 读接口也应给出可读拒绝提示");

            // 静态资源与首页仍可用，保证维护期间页面外壳可打开
            assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/index.html"),
                    new MockHttpServletResponse(), new Object()));
            assertTrue(interceptor.preHandle(new MockHttpServletRequest("GET", "/assets/app.js"),
                    new MockHttpServletResponse(), new Object()));
            // 登录域必须可用，否则维护期间连重新登录都会被拒
            assertTrue(interceptor.preHandle(post("/login/login"),
                    new MockHttpServletResponse(), new Object()));
            // 维护端点自身放行（由闸门 tryLock 二次串行化）
            assertTrue(interceptor.preHandle(post("/api/sys/excel/import"),
                    new MockHttpServletResponse(), new Object()));
            return "ok";
        });
        assertEquals("ok", result);
        assertEquals(0, gate.inflightWrites(), "放行的静态/白名单请求不得计入在途写");
        assertFalse(gate.isMaintenance());
    }

    @Test
    @DisplayName("白名单按 URI 后缀匹配，兼容 /api 等 context-path 前缀")
    void exemptSuffixesAreContextPathSafe() {
        assertTrue(MaintenanceGuardInterceptor.isExempt("/sys/excel/import"));
        assertTrue(MaintenanceGuardInterceptor.isExempt("/api/sys/excel/import"));
        assertTrue(MaintenanceGuardInterceptor.isExempt("/api/sys/purge/execute"));
        assertTrue(MaintenanceGuardInterceptor.isExempt("/api/sys/backup/restore-execute"));
        assertFalse(MaintenanceGuardInterceptor.isExempt("/sys/backup/snapshot-delete"),
                "快照整理是写操作，维护期间不得放行");
        assertFalse(MaintenanceGuardInterceptor.isExempt("/goods/addGoods"));
    }
}
