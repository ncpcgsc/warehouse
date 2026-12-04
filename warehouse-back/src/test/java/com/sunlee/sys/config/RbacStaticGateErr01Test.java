package com.sunlee.sys.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.condition.PathPatternsRequestCondition;
import org.springframework.web.servlet.mvc.condition.RequestMethodsRequestCondition;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ERR-01（v1.8.51 / 批次 4）RBAC 启动期静态门禁增强回归。
 *
 * <p>本批次<b>只收紧启动期自检</b>，不改运行时放行语义，因此必须锁死两件事：
 * ① 公开路径清单被抽成单一真源后，内容与抽取前逐项一致；
 * ② 生产 application.yml 的硬门禁确实已开启（此前仅 test profile 有）。
 *
 * <p>纯逻辑测试，不加载 Spring、不连数据库。
 */
@DisplayName("ERR-01 RBAC 启动期静态门禁增强")
class RbacStaticGateErr01Test {

    private static RbacCoverageRunner runnerWith(Map<RequestMappingInfo, ?> mappings) {
        RequestMappingHandlerMapping hm = mock(RequestMappingHandlerMapping.class);
        when(hm.getHandlerMethods()).thenReturn((Map) mappings);
        return new RbacCoverageRunner(hm, new SaTokenConfigure());
    }

    private static RbacCoverageRunner emptyRunner() {
        return runnerWith(Map.of());
    }

    @Test
    @DisplayName("ERR-01-01 公开路径单一真源：自检清单与 notMatch 是同一个对象")
    void publicPathsSingleSource() {
        assertSame(SaTokenConfigure.PUBLIC_PATHS, RbacCoverageRunner.PUBLIC_PATH_PREFIXES,
                "两处清单必须共用同一常量，否则人工同步漂移会重新出现");
        assertEquals(16, SaTokenConfigure.PUBLIC_PATHS.size());
    }

    @Test
    @DisplayName("ERR-01-02 抽取后清单与原 notMatch 逐项一致（运行时放行语义零变更）")
    void publicPathsContentUnchanged() {
        List<String> expected = List.of(
                "/", "/error", "/login/login", "/login/logout", "/login/currentUser",
                "/index.html", "/favicon.ico", "/assets/**",
                "/*.js", "/*.css", "/*.ico", "/*.png", "/*.svg",
                "/sys/toLogin*", "/resources/**", "/file/showImageByPath*");
        assertEquals(expected, SaTokenConfigure.PUBLIC_PATHS,
                "若确实要新增放行项，必须在断言里同步登记并走评审，禁止悄悄扩大公开面");
    }

    @Test
    @DisplayName("ERR-01-03 当前静态豁免清单零漂移，硬门禁开启也不误伤")
    void exemptionListsHaveNoDrift() {
        RbacCoverageRunner runner = emptyRunner();
        runner.failOnUncovered = true;
        assertTrue(runner.checkExemptionLists().isEmpty());
        assertDoesNotThrow(() -> runner.run(null));
    }

    @Test
    @DisplayName("ERR-01-04 每个 admin-only 前缀都被管理限定模式覆盖，且不被判为公开/漏配")
    void adminOnlyPrefixesCovered() {
        RbacCoverageRunner runner = emptyRunner();
        for (String prefix : SaTokenConfigure.ADMIN_ONLY_PREFIXES) {
            RbacCoverageRunner.ScanResult r = runner.classify(Set.of(prefix));
            assertEquals(1, r.adminOnlyPaths().size(), prefix + " 必须进入管理限定桶");
            assertTrue(r.uncoveredPaths().isEmpty(), prefix + " 不得被当成漏配");
            assertTrue(r.publicPaths().isEmpty(), prefix + " 不得被当成公开放行");
        }
        // 点后缀 / 子路径变体同样必须命中（v1.8.49 尾斜杠漏网回归）
        RbacCoverageRunner.ScanResult variants = runner.classify(Set.of(
                "/v3/api-docs.yaml", "/swagger-ui.html", "/druid/index.html"));
        assertEquals(3, variants.adminOnlyPaths().size());
    }

    @Test
    @DisplayName("ERR-01-05 登录级豁免端点不得落进公开放行清单")
    void loginOnlyNotPublic() {
        RbacCoverageRunner runner = emptyRunner();
        for (String concrete : List.of("/file/uploadFile", "/file/parseExcel")) {
            assertFalse(SaTokenConfigure.PUBLIC_PATHS.contains(concrete));
            RbacCoverageRunner.ScanResult r = runner.classify(Set.of(concrete));
            assertEquals(1, r.loginOnlyPaths().size(), concrete + " 应进登录豁免桶");
            assertTrue(r.publicPaths().isEmpty(), concrete + " 绝不能公开免登录");
        }
    }

    @Test
    @DisplayName("ERR-01-06 写端点识别：写动词或未限定方法保守计为可写，纯读动词不算")
    void writeMappingClassification() {
        assertTrue(RbacCoverageRunner.isWriteMapping(Set.of("POST")));
        assertTrue(RbacCoverageRunner.isWriteMapping(Set.of("GET", "DELETE")));
        assertTrue(RbacCoverageRunner.isWriteMapping(Set.of("PUT")));
        assertTrue(RbacCoverageRunner.isWriteMapping(Set.of("PATCH")));
        assertTrue(RbacCoverageRunner.isWriteMapping(Set.of()), "@RequestMapping 未限定方法按可写保守处理");
        assertTrue(RbacCoverageRunner.isWriteMapping(null), "条件不可读时按可写保守处理");
        assertFalse(RbacCoverageRunner.isWriteMapping(Set.of("GET", "HEAD")));
        assertFalse(RbacCoverageRunner.isWriteMapping(Set.of("OPTIONS", "TRACE")));
    }

    @Test
    @DisplayName("ERR-01-07 collectHttpMethods 能读到 Boot3 映射的 HTTP 方法")
    void collectHttpMethodsReadsMethodsCondition() {
        PathPatternsRequestCondition paths = mock(PathPatternsRequestCondition.class);
        when(paths.getPatternValues()).thenReturn(Set.of("/widget/saveWidget"));
        RequestMethodsRequestCondition methods = mock(RequestMethodsRequestCondition.class);
        when(methods.getMethods()).thenReturn(Set.of(org.springframework.web.bind.annotation.RequestMethod.POST));
        RequestMappingInfo info = mock(RequestMappingInfo.class);
        when(info.getPathPatternsCondition()).thenReturn(paths);
        when(info.getMethodsCondition()).thenReturn(methods);

        Map<RequestMappingInfo, Object> mappings = new LinkedHashMap<>();
        mappings.put(info, new Object());
        RbacCoverageRunner runner = runnerWith(mappings);

        Map<String, Set<String>> got = runner.collectHttpMethods();
        assertEquals(Set.of("/widget/saveWidget"), got.keySet());
        assertTrue(got.get("/widget/saveWidget").contains("POST"));
        assertEquals(Set.of("/widget/saveWidget"), runner.collectPatterns());
    }

    @Test
    @DisplayName("ERR-01-08 生产 application.yml 已开启 fail-on-uncovered（补齐生产无兜底）")
    void productionHardGateEnabled() throws Exception {
        String yml;
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("application.yml")) {
            assertFalse(in == null, "application.yml 必须存在");
            yml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(yml.contains("fail-on-uncovered: true"),
                "ERR-01：生产必须开启启动期 RBAC 硬门禁，否则新增漏配端点仍会 fail-open 且无兜底");
        assertTrue(yml.contains("rbac:"), "配置段必须存在");
    }
}
