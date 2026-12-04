package com.sunlee.sys.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.concurrent.TimeUnit;

/**
 * SPA 静态资源缓存策略：
 * - /assets/** 为带内容 hash 的文件名（如 index-abc123.js），可永久缓存（immutable），提升性能；
 * - 入口 index.html 及其它非 hash 资源设 no-cache，保证重部署后浏览器必定重新拉取新包，
 *   避免旧 index.html 引用已不存在的旧 chunk 文件名导致“白屏”。
 */
@Configuration
public class StaticCacheConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 1) 带 hash 的静态资源：长期缓存
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).immutable());

        // 2) 入口及非 hash 资源（index.html 等）：不缓存，每次校验
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .setCacheControl(CacheControl.noCache());
    }
}
