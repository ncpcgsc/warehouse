package com.sunlee.sys.handler;

import cn.dev33.satoken.exception.NotLoginException;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.exception.ForbiddenException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.64 / ERR-02：错误响应语义化门禁。
 *
 * <p>修复前所有异常一律 HTTP 200 + code=-1，前端 request.ts 的 401 分支永远不可达 ——
 * 会话过期后用户只能看到反复弹出的「未登录，请先登录」提示而无法自动跳登录页。
 * 本测试锁死三类状态码，并做<b>反向断言</b>：业务校验失败与兜底异常仍必须是 200，
 * 防止后续有人把全部异常改成 4xx 而破坏 109 个页面沿用的 200+code 协议。
 */
class GlobalExceptionHandlerV1864Test {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("未登录 → HTTP 401，响应体仍为 ResultObj")
    void notLoginReturns401() {
        ResponseEntity<?> resp = handler.handleNotLogin(
                new NotLoginException("未登录", "NOT_TOKEN", ""));
        assertEquals(HttpStatus.UNAUTHORIZED, resp.getStatusCode());
        assertBusinessBody(resp, "未登录，请先登录");
    }

    @Test
    @DisplayName("权限不足 → HTTP 403，且保持 BusinessException 事务语义")
    void forbiddenReturns403() {
        ForbiddenException ex = new ForbiddenException("权限不足，禁止访问该接口");
        assertInstanceOf(BusinessException.class, ex,
                "ForbiddenException 必须继承 BusinessException，否则 @Transactional 回滚语义丢失");

        ResponseEntity<?> resp = handler.handleForbidden(ex);
        assertEquals(HttpStatus.FORBIDDEN, resp.getStatusCode());
        assertBusinessBody(resp, "权限不足，禁止访问该接口");
    }

    @Test
    @DisplayName("参数/状态类异常 → HTTP 400")
    void argumentErrorsReturn400() {
        ResponseEntity<?> illegal = handler.handleIllegalArgumentOrState(
                new IllegalArgumentException("日期格式不正确"));
        assertEquals(HttpStatus.BAD_REQUEST, illegal.getStatusCode());
        assertBusinessBody(illegal, "日期格式不正确");

        ResponseEntity<?> missing = handler.handleMissingParam(
                new MissingServletRequestParameterException("page", "Integer", true));
        assertEquals(HttpStatus.BAD_REQUEST, missing.getStatusCode());
        assertTrue(bodyMsg(missing).contains("page"),
                "缺少参数提示必须带参数名，便于用户定位");
    }

    @Test
    @DisplayName("反向断言：业务校验仍 200 + code=-1；兜底异常改 500（v1.8.83-fix R2-3）")
    void businessStays200AndFallbackIs500() {
        com.sunlee.sys.common.ResultObj business = handler.handleBusinessException(
                new BusinessException("库存不足"));
        assertEquals(-1, business.getCode());
        assertEquals("库存不足", business.getMsg());

        // v1.8.83-fix / R2-3：兜底由裸 ResultObj(200) 改为 ResponseEntity<ResultObj>(500)。
        // 原有两条文案/错误码断言原样保留，只把取值路径改为 getBody()，并增加状态码断言。
        ResponseEntity<?> resp = handler.handleException(new RuntimeException("boom"));
        assertEquals(org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR, resp.getStatusCode());
        assertTrue(resp.getBody() instanceof com.sunlee.sys.common.ResultObj,
                "响应体必须仍是 ResultObj，前端 request.ts 才能显示服务端 msg");
        com.sunlee.sys.common.ResultObj fallback = (com.sunlee.sys.common.ResultObj) resp.getBody();
        assertEquals(-1, fallback.getCode());
        assertEquals("系统繁忙，请稍后重试或联系管理员", fallback.getMsg());
    }

    private static void assertBusinessBody(ResponseEntity<?> resp, String expectedMsg) {
        assertEquals(-1, bodyCode(resp), "ResultObj.code 必须为 -1（Constast.ERROR）");
        assertEquals(expectedMsg, bodyMsg(resp));
    }

    private static Object body(ResponseEntity<?> resp) {
        Object body = resp.getBody();
        assertTrue(body instanceof com.sunlee.sys.common.ResultObj,
                "响应体必须仍是 ResultObj，禁止改成裸 Map 破坏前端解析");
        return body;
    }

    private static int bodyCode(ResponseEntity<?> resp) {
        return ((com.sunlee.sys.common.ResultObj) body(resp)).getCode();
    }

    private static String bodyMsg(ResponseEntity<?> resp) {
        return ((com.sunlee.sys.common.ResultObj) body(resp)).getMsg();
    }
}
