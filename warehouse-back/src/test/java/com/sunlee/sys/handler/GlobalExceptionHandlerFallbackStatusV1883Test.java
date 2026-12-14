package com.sunlee.sys.handler;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * v1.8.83-fix / 第 3 批 R2-3：兜底异常必须是 HTTP 500，不能再是 200 + code=-1。
 *
 * <p>背景：{@code GlobalExceptionHandler#handleException} 返回裸 {@link ResultObj}，
 * Spring 默认给 200；前端 {@code request.ts} 只能靠 {@code code === -1} 在成功拦截器里
 * 判失败，监控/网关/浏览器 Network 面板一律看成「成功请求」。改 500 后由非 2xx
 * 拦截器统一展示 {@code response.data.msg}，用户可读文案不变，但服务端可观测性与
 * 「HTTP 200 ≠ 成功」纪律一致。
 *
 * <p>既有断言只增不减：{@code GlobalExceptionHandlerV1864Test} 的通用文案断言保留
 * （改由 {@code getBody()} 取值），本类新增状态/脱敏/静态三重断言。
 */
@DisplayName("v1.8.83-fix R2-3 兜底异常 HTTP 500 契约")
class GlobalExceptionHandlerFallbackStatusV1883Test {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    /** 反射调用：让本测试在修复前也能编译，以便用「行为 FAIL」而非「编译错误」证明断言有效。 */
    @SuppressWarnings("unchecked")
    private ResponseEntity<ResultObj> fallback(Exception e) throws Exception {
        java.lang.reflect.Method m =
                GlobalExceptionHandler.class.getDeclaredMethod("handleException", Exception.class);
        Object result = m.invoke(handler, e);
        assertTrue(result instanceof ResponseEntity,
                "兜底 handler 返回裸 ResultObj —— Spring 会当成 HTTP 200，必须改 ResponseEntity + 500");
        return (ResponseEntity<ResultObj>) result;
    }

    @Test
    @DisplayName("R2-3-01 兜底异常返回 500，而不是默认 200")
    void fallbackReturnsInternalServerError() throws Exception {
        ResponseEntity<ResultObj> response = fallback(new RuntimeException("内部细节 boom"));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode(),
                "兜底异常必须 HTTP 500，禁止静默 200 + code=-1");
        assertNotNull(response.getBody());
        assertEquals(Constast.ERROR, response.getBody().getCode());
        assertEquals("系统繁忙，请稍后重试或联系管理员", response.getBody().getMsg());
    }

    @Test
    @DisplayName("R2-3-02 响应体不含异常消息/堆栈，脱敏语义不回退")
    void fallbackDoesNotLeakExceptionDetail() throws Exception {
        ResponseEntity<ResultObj> response = fallback(
                new RuntimeException("jdbc:mysql://prod/warehouse SECRET_STACK_LINE"));
        String body = response.getBody() == null ? "" : response.getBody().getMsg();
        assertFalse(body.contains("jdbc:mysql"), "响应体泄露内部连接信息");
        assertFalse(body.contains("SECRET_STACK_LINE"), "响应体泄露异常明文");
        assertEquals("系统繁忙，请稍后重试或联系管理员", body);
    }

    @Test
    @DisplayName("R2-3-03 静态门禁：源码不得退回裸 ResultObj 返回类型")
    void sourceDeclaresResponseEntity() throws Exception {
        Path p = Path.of("src/main/java/com/sunlee/sys/handler/GlobalExceptionHandler.java");
        assertTrue(Files.isRegularFile(p), "找不到 GlobalExceptionHandler 源码");
        String src = Files.readString(p, StandardCharsets.UTF_8);
        assertTrue(src.contains("public ResponseEntity<ResultObj> handleException"),
                "兜底 handler 必须返回 ResponseEntity<ResultObj>（否则又变 HTTP 200）");
        assertTrue(src.contains("HttpStatus.INTERNAL_SERVER_ERROR"),
                "兜底 handler 必须显式指定 500");
        // 参数/状态异常仍保持 400（400 是 v1.8.64 已建立的语义，不能被本轮 500 顺带改掉）
        assertTrue(src.contains("HttpStatus.BAD_REQUEST"), "IllegalArgument/State 仍须 400");
    }
}
