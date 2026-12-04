package com.sunlee.sys.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.64 / SEC-02：CORS 默认关闭门禁。
 *
 * <p>前端已内嵌在 jar 中由同源 8081 提供，生产不需要任何跨域映射。
 * 此前无条件注册 localhost:* + allowCredentials(true)，本机任意端口的 Web 页面
 * 都可携带 Sa-Token Cookie 调用本系统接口。本测试锁死「默认零映射」这一安全基线，
 * 并要求显式开启时仍只能使用白名单 originPatterns（不得退化成 "*"）。
 */
class CorsConfigV1864Test {

    @Test
    @DisplayName("默认不注册任何 CORS 映射")
    void corsDisabledByDefault() {
        CorsConfig config = new CorsConfig();
        InspectableCorsRegistry registry = new InspectableCorsRegistry();
        config.addCorsMappings(registry);
        assertTrue(registry.configs().isEmpty(),
                "生产同源部署必须零 CORS 映射；如需跨域须显式 app.cors.enabled=true");
    }

    @Test
    @DisplayName("显式开启后仍只允许白名单 originPatterns，禁止通配符")
    void explicitEnableKeepsWhitelist() {
        CorsConfig config = new CorsConfig();
        ReflectionTestUtils.setField(config, "corsEnabled", true);
        InspectableCorsRegistry registry = new InspectableCorsRegistry();
        config.addCorsMappings(registry);

        Map<String, CorsConfiguration> configs = registry.configs();
        assertEquals(1, configs.size());
        CorsConfiguration cc = configs.get("/**");
        assertNotNull(cc);
        assertEquals(2, cc.getAllowedOriginPatterns().size());
        assertTrue(cc.getAllowedOriginPatterns().contains("http://localhost:*"));
        assertTrue(cc.getAllowedOriginPatterns().contains("http://127.0.0.1:*"));
        assertTrue(cc.getAllowedOriginPatterns().stream().noneMatch(o -> o.equals("*")),
                "禁止 origin=* 与 allowCredentials(true) 组合");
        assertTrue(cc.getAllowCredentials());
    }

    /** 暴露 CorsRegistry 的 protected 读取方法，便于纯单元测试断言。 */
    private static final class InspectableCorsRegistry extends CorsRegistry {
        Map<String, CorsConfiguration> configs() {
            return getCorsConfigurations();
        }
    }
}
