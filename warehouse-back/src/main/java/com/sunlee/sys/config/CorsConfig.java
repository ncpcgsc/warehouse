package com.sunlee.sys.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * CORS 跨域配置（v1.8.64 / SEC-02：默认关闭）。
 *
 * <p>前端已随 jar 内嵌、由同源 8081 直接提供，生产环境<b>完全不需要 CORS</b>。
 * 原实现无条件注册 {@code localhost:* / 127.0.0.1:*} + {@code allowCredentials(true)}，
 * 意味着本机任意端口上的其他 Web 应用（含随手起的测试页）都能携带 Sa-Token Cookie
 * 调用本系统接口。现改为显式开关，默认 false —— 不注册任何 CORS 映射。
 *
 * <p>开发环境也不依赖它：vite 的 {@code /api} 代理在 Node 侧转发到 8081，浏览器看到的是同源。
 * 只有确实需要跨端口直连时，才用 {@code -Dapp.cors.enabled=true} 显式打开，
 * 并在此处登记具体来源。
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    /** 是否注册 CORS 映射；默认关闭（生产同源，无需跨域）。 */
    @Value("${app.cors.enabled:false}")
    private boolean corsEnabled;

    /** 允许的源（白名单）。需要新增域名时在此处追加，切勿使用 http:*:* 或 https:*:* 通配符。 */
    private static final String[] ALLOWED_ORIGINS = {
        "http://localhost:*",
        "http://127.0.0.1:*",
        // 生产环境示例: "https://warehouse.yourcompany.com"
    };

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (!corsEnabled) {
            return;
        }
        registry.addMapping("/**")
                .allowedOriginPatterns(ALLOWED_ORIGINS)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
