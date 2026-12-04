package com.sunlee.sys.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 维护模式守卫注册（v1.8.51 · CON-09）。
 *
 * <p>单独建配置类而非改 {@link SaTokenConfigure}：后者是 RBAC 核心（512 行、
 * 权限白名单与规则推导敏感），把无关的维护守卫塞进去会扩大回归面。
 * 多个 {@link WebMvcConfigurer} 由 Spring 合并，互不影响。
 *
 * <p>设为最高优先级：维护模式下应尽早拒绝写请求，避免先走完鉴权、
 * 参数绑定甚至开启事务后才被拒。
 */
@Configuration
public class MaintenanceWebConfig implements WebMvcConfigurer {

    private final MaintenanceGuardInterceptor guard;

    public MaintenanceWebConfig(MaintenanceGuardInterceptor guard) {
        this.guard = guard;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(guard)
                .addPathPatterns("/**")
                .order(Ordered.HIGHEST_PRECEDENCE);
    }
}
