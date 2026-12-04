package com.sunlee.sys.config;

import cn.dev33.satoken.config.SaTokenConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.64 / SEC-02：Cookie 安全属性必须真正被 Sa-Token 绑定。
 *
 * <p>只 grep yml 文本无法发现属性名写错（如 sameSite / same_site / same-site 的差异）
 * 或 Sa-Token 版本不支持该键。这里用 Spring Boot Binder 以真实 application.yml
 * 绑定 SaTokenConfig，断言运行时对象上的取值——避免「配置写了但没生效」的假通过。
 */
class CookieConfigV1864Test {

    @Test
    @DisplayName("application.yml 的 sa-token.cookie 被真实绑定到 SaTokenConfig")
    void cookieAttributesAreBound() throws Exception {
        ConfigurableEnvironment env = new StandardEnvironment();
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(env.getPropertySources()::addLast);

        SaTokenConfig config = Binder.get(env)
                .bind("sa-token", SaTokenConfig.class)
                .orElseThrow(() -> new AssertionError("sa-token 配置块未能绑定"));

        assertEquals("Lax", config.getCookie().getSameSite(),
                "SameSite 必须显式为 Lax，禁止依赖浏览器默认值");
        assertTrue(config.getCookie().getHttpOnly(), "会话 Cookie 必须 HttpOnly");
        assertFalse(config.getCookie().getSecure(), "现场为 HTTP 部署，secure 必须为 false");
        assertTrue(config.getIsReadCookie(), "Sa-Token 仍从 Cookie 读取令牌（前端 withCredentials）");
    }
}
