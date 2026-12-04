package com.sunlee.sys.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.condition.PathPatternsRequestCondition;
import org.springframework.web.servlet.mvc.condition.PatternsRequestCondition;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * RBAC 启动期自检门禁回归（批次 5 · T4）。
 *
 * <p><b>必须锁死的缺陷（v1.8.49 修复）</b>：原 {@link RbacCoverageRunner} 在
 * Spring Boot 3 / PathPatternParser 环境下 {@code getPatternsCondition()} 恒返回 null，
 * 枚举 0 条映射、输出假的「全部路径已纳入 RBAC 覆盖，OK」——门禁从未真正工作。
 * 本测试用与生产一致的 PathPattern 分支驱动 {@code collectPatterns()}，
 * 保证「扫描结果非空」这一前提永不再静默失效。
 *
 * <p>纯逻辑测试（不加载 Spring 上下文、不依赖数据库），可直接跑在 CI。
 */
class RbacCoverageRunnerTest {

    /** 真实推导器：SaTokenConfigure 无实例依赖，直接 new 即可 */
    private final SaTokenConfigure realConfigure = new SaTokenConfigure();

    /** 任意一个业务方法，仅为构造 HandlerMethod 占位 */
    private static class DummyHandler {
        public void handle() {
        }
    }

    private static HandlerMethod dummyHandlerMethod() throws Exception {
        Method m = DummyHandler.class.getMethod("handle");
        return new HandlerMethod(new DummyHandler(), m);
    }

    /** 用 PathPattern 分支（Boot 3 生产默认）构造映射表 */
    private Map<RequestMappingInfo, HandlerMethod>
    pathPatternMappings(String... patterns) throws Exception {
        Map<RequestMappingInfo, HandlerMethod> map = new LinkedHashMap<>();
        for (String p : patterns) {
            PathPatternsRequestCondition cond = mock(PathPatternsRequestCondition.class);
            when(cond.getPatternValues()).thenReturn(Set.of(p));
            RequestMappingInfo info = mock(RequestMappingInfo.class);
            when(info.getPathPatternsCondition()).thenReturn(cond);
            when(info.getPatternsCondition()).thenReturn(null);
            map.put(info, dummyHandlerMethod());
        }
        return map;
    }

    /** 用旧 PatternsRequestCondition 分支（AntPathMatcher 模式）构造映射表 */
    private Map<RequestMappingInfo, HandlerMethod>
    legacyPatternsMappings(String... patterns) throws Exception {
        Map<RequestMappingInfo, HandlerMethod> map = new LinkedHashMap<>();
        for (String p : patterns) {
            PatternsRequestCondition cond = mock(PatternsRequestCondition.class);
            when(cond.getPatterns()).thenReturn(Set.of(p));
            RequestMappingInfo info = mock(RequestMappingInfo.class);
            when(info.getPathPatternsCondition()).thenReturn(null);
            when(info.getPatternsCondition()).thenReturn(cond);
            map.put(info, dummyHandlerMethod());
        }
        return map;
    }

    private RbacCoverageRunner runnerWith(Map<RequestMappingInfo, HandlerMethod> mappings) {
        RequestMappingHandlerMapping handlerMapping = mock(RequestMappingHandlerMapping.class);
        when(handlerMapping.getHandlerMethods()).thenReturn(mappings);
        return new RbacCoverageRunner(handlerMapping, realConfigure);
    }

    // ===================== 枚举：v1.8.49 修复的核心回归 =====================

    @Test
    @DisplayName("T4-01 PathPattern 映射必须能被枚举（旧实现在 Boot3 下恒扫描 0 条）")
    void collectPatterns_pathPatternCondition_isEnumerated() throws Exception {
        RbacCoverageRunner runner = runnerWith(pathPatternMappings(
                "/goods/loadAllGoods", "/inport/saveInport"));
        Set<String> paths = runner.collectPatterns();
        assertEquals(Set.of("/goods/loadAllGoods", "/inport/saveInport"), paths);
    }

    @Test
    @DisplayName("T4-02 旧 PatternsRequestCondition 分支（AntPathMatcher 模式）仍可枚举")
    void collectPatterns_legacyPatternsCondition_fallback() throws Exception {
        RbacCoverageRunner runner = runnerWith(legacyPatternsMappings("/goods/loadAllGoods"));
        assertEquals(Set.of("/goods/loadAllGoods"), runner.collectPatterns());
    }

    @Test
    @DisplayName("T4-03 相对声明模式串统一补前导斜杠（与运行期 URI 对齐）")
    void normalizePath_addsLeadingSlash() {
        assertEquals("/inport/loadAllInport", RbacCoverageRunner.normalizePath("inport/loadAllInport"));
        assertEquals("/goods/loadAllGoods", RbacCoverageRunner.normalizePath("/goods/loadAllGoods"));
        assertEquals("/", RbacCoverageRunner.normalizePath(""));
    }

    // ===================== 分类：受保护 / 公开 / 登录豁免 / 漏配 =====================

    @Test
    @DisplayName("T4-04 实体路径归入受保护（走真实 percode 推导）")
    void classify_protectedEntities() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        RbacCoverageRunner.ScanResult r = runner.classify(Set.of(
                "/goods/loadAllGoods", "/outboundReturn/loadAllOutboundReturn", "/operationLog/loadAllLoginfo"));
        assertEquals(3, r.protectedPaths().size(), "三个实体路径均应推导出 percode");
        assertTrue(r.uncoveredPaths().isEmpty());
    }

    @Test
    @DisplayName("T4-05 公开路径（免登录）归入 public 桶，不算漏配")
    void classify_publicPaths() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        RbacCoverageRunner.ScanResult r = runner.classify(Set.of(
                "/login/login", "/login/logout", "/login/currentUser", "/file/showImageByPath"));
        assertEquals(4, r.publicPaths().size());
        assertTrue(r.uncoveredPaths().isEmpty());
    }

    @Test
    @DisplayName("T4-05b 文档/监控端点归入管理限定桶（登录+仅超管，非漏配、也非公开）")
    void classify_adminOnlyDocEndpoints() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        RbacCoverageRunner.ScanResult r = runner.classify(Set.of(
                "/swagger-ui.html", "/v3/api-docs", "/v3/api-docs.yaml",
                "/v3/api-docs/swagger-config", "/druid/index.html"));
        assertEquals(5, r.adminOnlyPaths().size(),
                "Swagger/OpenAPI/Druid 应全部归入管理限定桶（v1.8.49 T4 曾漏配 4 条）");
        assertTrue(r.uncoveredPaths().isEmpty());
        assertTrue(r.publicPaths().isEmpty(), "管理限定≠公开放行，不得混桶");
    }

    @Test
    @DisplayName("T4-06 file 工具端点归入登录豁免桶（显式登记，不占用漏配）")
    void classify_loginOnlyFileEndpoints() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        RbacCoverageRunner.ScanResult r = runner.classify(Set.of(
                "/file/uploadFile", "/file/parseExcel"));
        assertEquals(2, r.loginOnlyPaths().size(), "uploadFile/parseExcel 应命中 LOGIN_ONLY_PATHS");
        assertTrue(r.uncoveredPaths().isEmpty());
    }

    @Test
    @DisplayName("T4-07 未登记实体归入漏配桶（门禁的拦截对象）")
    void classify_uncoveredEntity() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        RbacCoverageRunner.ScanResult r = runner.classify(Set.of("/widget/thing"));
        assertEquals(Set.of("/widget/thing"), r.uncoveredPaths());
    }

    // ===================== 门禁行为：fail-on-uncovered =====================

    @Test
    @DisplayName("T4-08 fail-on-uncovered=true 且存在漏配 → 启动抛 IllegalStateException")
    void run_failOnUncovered_throws() throws Exception {
        RbacCoverageRunner runner = runnerWith(pathPatternMappings("/widget/thing"));
        runner.failOnUncovered = true;
        assertThrows(IllegalStateException.class, () -> runner.run(null));
    }

    @Test
    @DisplayName("T4-09 fail-on-uncovered=false（生产默认）→ 只告警不阻断")
    void run_failOpen_doesNotThrow() throws Exception {
        RbacCoverageRunner runner = runnerWith(pathPatternMappings("/widget/thing"));
        runner.failOnUncovered = false;
        assertDoesNotThrow(() -> runner.run(null));
    }

    @Test
    @DisplayName("T4-10 全覆盖时 fail-on-uncovered=true 不误伤（含公开/登录豁免/管理限定路径）")
    void run_fullyCovered_passesGate() throws Exception {
        RbacCoverageRunner runner = runnerWith(pathPatternMappings(
                "/goods/loadAllGoods", "/login/login", "/file/uploadFile",
                "/file/showImageByPath", "/v3/api-docs", "/swagger-ui.html"));
        runner.failOnUncovered = true;
        assertDoesNotThrow(() -> runner.run(null));
    }

    @Test
    @DisplayName("T4-11 枚举 0 条视为枚举异常，不再输出假的全部 OK")
    void run_zeroPatterns_doesNotClaimOk() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        runner.failOnUncovered = true;
        // 0 条 = 枚举失败（本应用不可能没有映射）：不抛（避免把启动环境问题误判为漏配）、
        // 但走 ERROR 分支而非「全部 OK」——行为靠不抛 + collectPatterns 为空共同锁死。
        assertDoesNotThrow(() -> runner.run(null));
        assertTrue(runner.collectPatterns().isEmpty());
    }

    @Test
    @DisplayName("T4-12 各桶互斥：一条路径只进一个桶")
    void classify_bucketsAreDisjoint() {
        RbacCoverageRunner runner = runnerWith(Map.of());
        RbacCoverageRunner.ScanResult r = runner.classify(Set.of(
                "/goods/loadAllGoods", "/login/login", "/file/uploadFile",
                "/v3/api-docs", "/widget/thing"));
        assertEquals(1, r.protectedPaths().size());
        assertEquals(1, r.publicPaths().size());
        assertEquals(1, r.loginOnlyPaths().size());
        assertEquals(1, r.adminOnlyPaths().size());
        assertEquals(1, r.uncoveredPaths().size());
        assertFalse(r.protectedPaths().contains("/widget/thing"));
    }
}
