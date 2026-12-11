package com.sunlee.sys.handler;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * v1.8.79 / P0：异常日志的请求上下文必须对敏感 query 参数脱敏。
 *
 * <p>修复前 requestContext() 把 getQueryString() 原文拼进日志；恢复接口的密码与确认码
 * 曾放在 query 上，凭据会随任何异常落盘。本测试用独立期望值验证：
 * ① 敏感值变 ***；② 普通参数保持原样（不破坏排障）；③ 脱敏确实被 requestContext 调用
 * （反射触发私有方法，防止只加了一个没人用的工具方法形成恒真断言）。
 */
class GlobalExceptionHandlerRedactionV1879Test {

    @Test
    @DisplayName("敏感参数脱敏：密码 / 确认码 / token / key 均替换为 ***")
    void sanitizesSensitiveParams() {
        assertEquals("password=***&file=a.sql",
                GlobalExceptionHandler.sanitizeQuery("password=SuperSecret123&file=a.sql"));
        assertEquals("file=a.sql&code=***",
                GlobalExceptionHandler.sanitizeQuery("file=a.sql&code=123456"));
        assertEquals("PWD=***&token=***&api_key=***&secret=***",
                GlobalExceptionHandler.sanitizeQuery("PWD=p&token=t&api_key=k&secret=s"));
        assertEquals("oldPassword=***&newPwd=***",
                GlobalExceptionHandler.sanitizeQuery("oldPassword=old&newPwd=new"));
    }

    @Test
    @DisplayName("反向断言：普通参数与空值保持原样，null 不抛异常")
    void keepsOrdinaryParams() {
        assertEquals("file=a.sql&ackRisk=true",
                GlobalExceptionHandler.sanitizeQuery("file=a.sql&ackRisk=true"));
        assertEquals(null, GlobalExceptionHandler.sanitizeQuery(null));
        assertEquals("", GlobalExceptionHandler.sanitizeQuery(""));
        // 非敏感参数值不能被误改（防止过度脱敏吞掉排障信息）
        String plain = GlobalExceptionHandler.sanitizeQuery("month=期初&number=12.5");
        assertTrue(plain.contains("month=期初"), plain);
        assertTrue(plain.contains("number=12.5"), plain);
    }

    @Test
    @DisplayName("机制证明：Spring 能从 form-urlencoded 请求体绑定同名 String 形参（后端签名无需改动）")
    void springBindsParamsFromFormBody() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new BindingProbeController()).build();
        mvc.perform(post("/probe")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("password=p%40ss&file=a.sql&ackRisk=true"))
                .andExpect(status().isOk())
                .andExpect(content().string("p@ss|a.sql|true"));
    }

    /** 与 DataBackupController.restorePlan/restoreExecute 完全相同的形参形态。 */
    @org.springframework.web.bind.annotation.RestController
    public static class BindingProbeController {
        @PostMapping("/probe")
        public String probe(String password, String file, Boolean ackRisk) {
            return password + "|" + file + "|" + ackRisk;
        }
    }

    @Test
    @DisplayName("requestContext 实际调用脱敏：日志串中不含明文密码")
    void requestContextUsesSanitizer() throws Exception {
        MockHttpServletRequest request =
                new MockHttpServletRequest("POST", "/sys/backup/restore-plan");
        request.setQueryString("password=PlainTextPwd123&code=654321&file=a.sql");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            Method m = GlobalExceptionHandler.class.getDeclaredMethod("requestContext");
            m.setAccessible(true);
            String ctx = (String) m.invoke(new GlobalExceptionHandler());

            assertTrue(ctx.contains("POST /sys/backup/restore-plan"), ctx);
            assertTrue(ctx.contains("password=***"), ctx);
            assertTrue(ctx.contains("code=***"), ctx);
            assertTrue(ctx.contains("file=a.sql"), ctx);
            assertFalse(ctx.contains("PlainTextPwd123"), "日志不得出现明文密码：" + ctx);
            assertFalse(ctx.contains("654321"), "日志不得出现明文确认码：" + ctx);
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
