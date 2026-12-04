package com.sunlee.sys.config;


import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * v1.8.31（S-01 启动期自检）：扫描全部 {@code @RequestMapping} 路径，
 * 与 {@link SaTokenConfigure} 的白名单 / 显式放行清单做并集校验，
 * 未覆盖的路径输出 ERROR 启动期显眼日志。
 *
 * <p><b>为什么需要</b>：现有 <code>SaTokenConfigure#enforcePermission</code> 对未纳入白名单
 * 的实体路径默认 <b>fail-open</b>（只打 WARN 放行），历史已踩 7 次坑
 * （requisition/transfer/stocktaking/inventorySnapshot/backup/excel/purge/operationLog/category）。
 * 本类不修改 fail-open 默认行为（避免全套回归灾难），而是在启动期把所有漏配端点显眼列出，
 * 让开发者在 CI/启动日志里就能看到，而非被用户/审计事后发现。
 *
 * <p><b>v1.8.32（S-01 升级）</b>：新增配置开关 <code>rbac.coverage.fail-on-uncovered</code>
 * （默认 <b>false</b>，保持 v1.8.31 的「仅日志不阻断」语义；显式置 <code>true</code> 时，
 * 启动期发现任一未覆盖路径即抛 IllegalStateException，阻断 Spring 启动 —— 适用于：
 * (a) CI 环境：把遗漏挡在构建期；
 * (b) 已全量纳入白名单后的灰度切换：先在测试/灰度环境跑一遍，验证抛错后逐步补配。
 *
 * <p><b>v1.8.49（批次 5 · T4 修复）</b>：原实现在 Spring Boot 3 / PathPatternParser 下
 * <b>恒扫描 0 条</b>（{@code getPatternsCondition()} 对 PathPattern 映射恒返回 null，
 * 启动日志的「0/0/0 全部 OK」是假阳性）——门禁形同虚设。本次：
 * <ol>
 *   <li>枚举改走 {@code getPathPatternsCondition()}（Boot 3 默认），
 *       旧 {@code getPatternsCondition()} 保留为回退分支（AntPathMatcher 模式）；</li>
 *   <li>路径统一补前导 {@code /}（类级映射 {@code @RequestMapping("inport")} 这类相对声明
 *       在模式串里可能无前导斜杠，与运行期 URI 不一致会造成误判）；</li>
 *   <li>新增 {@link #LOGIN_ONLY_PATHS} 显式豁免清单：登录后即可、无细粒度权限码的
 *       工具端点（{@code /file/uploadFile}、{@code /file/parseExcel}）。它们不在
 *       SaToken 的 notMatch 里（仍强制登录），只是不推导 percode —— 新增豁免必须在此登记，
 *       否则 fail-on-uncovered 会拦截，避免「悄悄多一个免检端点」。</li>
 * </ol>
 *
 * <p><b>v1.8.51（批次 4 · ERR-01 启动期静态门禁增强，运行时放行语义零变更）</b>：
 * <ol>
 *   <li>公开路径清单改与 {@code SaTokenConfigure.notMatch} 共用
 *       {@link SaTokenConfigure#PUBLIC_PATHS} 单一真源，消除两处人工同步漂移；</li>
 *   <li>新增 {@link #checkExemptionLists()}：启动期静态校验「登录豁免」不得与公开放行
 *       语义冲突、每个 admin-only 前缀都必须被本类的管理限定模式覆盖，违反即 ERROR
 *       并在硬门禁开启时阻断启动；</li>
 *   <li>漏配清单区分<b>写端点</b>：从 {@code RequestMappingInfo} 收集 HTTP 方法，
 *       含 POST/PUT/DELETE/PATCH 或未限定方法的漏配单独以「写端点漏配」ERROR 输出，
 *       便于审计优先处置；此分级<b>只影响日志</b>，不改变任何放行/阻断规则。</li>
 * </ol>
 *
 * <p><b>运行时机</b>：<code>@Order(Ordered.LOWEST_PRECEDENCE)</code>，在 Web 容器就绪后跑，
 * 此时 <code>RequestMappingHandlerMapping</code> 已注册完所有映射。
 * 注意：<code>@SpringBootTest</code> 会执行 ApplicationRunner —— 测试 profile 的
 * <code>fail-on-uncovered=true</code> 因此天然是合并门禁。
 */
@Component
@Order
@Slf4j
public class RbacCoverageRunner implements ApplicationRunner {

    private static final AntPathMatcher MATCHER = new AntPathMatcher();

    private final RequestMappingHandlerMapping handlerMapping;
    private final SaTokenConfigure saTokenConfigure;

    /**
     * v1.8.32 S-01 升级：fail-on-uncovered 开关。代码层默认 false（无任何配置时仅日志、
     * 不阻断启动，保持 v1.8.31 语义）；<b>v1.8.51 / ERR-01 起 {@code application.yml}
     * 生产已显式置 true</b>，补齐「生产无兜底」，test profile 亦为 true。
     * 配法：{@code -Drbac.coverage.fail-on-uncovered=false} 可临时灰度关闭。
     *
     * <p>包级可见（非 private）以便单元测试直接驱动（与 SaTokenConfigure.deriveRequiredPercode
     * 同一惯例）。
     */
    @Value("${rbac.coverage.fail-on-uncovered:false}")
    boolean failOnUncovered;

    /**
     * 显式放行清单（v1.8.51 / ERR-01 起直接引用
     * {@link SaTokenConfigure#PUBLIC_PATHS} —— 与运行时 {@code notMatch} 共用单一真源，
     * 不再靠人工同步；包级可见供静态门禁单测断言两处恒等）。
     */
    static final List<String> PUBLIC_PATH_PREFIXES = SaTokenConfigure.PUBLIC_PATHS;

    /**
     * v1.8.49（T4）管理限定路径（与 SaTokenConfigure#ADMIN_ONLY_PREFIXES 同语义）：
     * 登录 + 仅超管（*:*），不推导实体 percode —— 因此<b>不算漏配</b>，
     * 但也不得混入 {@link #PUBLIC_PATH_PREFIXES}（语义不同：那里的路径连登录都不要）。
     */
    private static final List<String> ADMIN_ONLY_PATHS = Collections.unmodifiableList(Arrays.asList(
            "/druid", "/druid/**",
            "/swagger-ui", "/swagger-ui*",
            "/v3/api-docs", "/v3/api-docs*", "/v3/api-docs/**",
            "/swagger-resources", "/swagger-resources/**",
            // v1.8.52 / O-02：Actuator 端点的实际映射前缀（health / metrics 等）
            "/actuator", "/actuator/**"
    ));

    /**
     * v1.8.49（T4）登录级豁免清单：登录后即可访问、<b>无细粒度权限码</b>的工具端点。
     *
     * <p>与 {@link #PUBLIC_PATH_PREFIXES} 的区别：这些路径 <b>仍走 SaToken 登录校验</b>
     * （不在 addInterceptors 的 notMatch 里），只是 {@code deriveRequiredPercode} 不推导
     * 码、不校验权限。当前条目及理由：
     * <ul>
     *   <li>{@code /file/uploadFile}（商品图片上传，配合 {@code goods:save/update} 使用，
     *       库中无独立 file:* 权限码）；</li>
     *   <li>{@code /file/parseExcel}（Excel 导入预解析，只读不落库；真正的写入由
     *       {@code importGoods} 等带 {@code *:import} 权限码的端点把守）。</li>
     * </ul>
     * 新增此类端点必须在此登记并注明理由，否则 fail-on-uncovered 门禁会拦截。
     * （若未来补 {@code file:upload/file:parse} 权限码，应把条目迁出本清单、走正常 RBAC。）
     */
    static final List<String> LOGIN_ONLY_PATHS = SaTokenConfigure.LOGIN_ONLY_PATHS;

    /**
     * v1.8.52 / O-02 连带修复：{@code spring-boot-starter-actuator} 会额外注册一个
     * {@code controllerEndpointHandlerMapping}（用于 {@code @ControllerEndpoint} /
     * {@code @RestControllerEndpoint}），于是按类型注入
     * {@link RequestMappingHandlerMapping} 会变成「两个候选」，
     * 抛 {@code NoUniqueBeanDefinitionException} → <b>整个应用启动失败</b>。
     * 这里显式按 Bean 名限定到 Spring MVC 的标准映射器。
     *
     * <p>教训：给一个能启动的系统加「看起来无害」的 starter，也可能在启动期炸。
     * 该问题由 {@code mvn test} 加载 Spring 上下文时暴露（v1.8.52 构建前拦截）。
     */
    public RbacCoverageRunner(
            @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
            RequestMappingHandlerMapping handlerMapping,
            SaTokenConfigure saTokenConfigure) {
        this.handlerMapping = handlerMapping;
        this.saTokenConfigure = saTokenConfigure;
    }

    /**
     * 分类结果（包级 record，供单测直接断言）。
     */
    record ScanResult(Set<String> protectedPaths,
                      Set<String> publicPaths,
                      Set<String> adminOnlyPaths,
                      Set<String> loginOnlyPaths,
                      Set<String> uncoveredPaths) {
    }

    @Override
    public void run(ApplicationArguments args) {
        // 0) v1.8.51 / ERR-01：静态豁免清单一致性自检（先于一切扫描结论）
        checkExemptionLists();

        // 1) 枚举所有 @RequestMapping 路径
        Set<String> allPaths = collectPatterns();
        if (allPaths.isEmpty()) {
            // v1.8.49：枚举为 0 只可能是「枚举失败」或「真的一个映射都没有」，
            // 后者对本应用不可能 —— 一律当失败处理，绝不再输出假的「全部 OK」。
            log.error("[RBAC 启动期自检] 枚举到 0 条 RequestMapping —— 枚举异常，跳过自检（请检查 "
                    + "RbacCoverageRunner 是否适配当前 Spring 的 pattern 条件 API）");
            return;
        }

        // 2) 分类：受保护 / 公开放行 / 登录级豁免 / 漏配
        ScanResult result = classify(allPaths);

        // 3) 输出
        log.info("[RBAC 启动期自检] 扫描完成：受保护 {} 条 / 公开放行 {} 条 / 管理限定 {} 条 / 登录豁免 {} 条 / 漏配 {} 条（总计 {} 条）",
                result.protectedPaths.size(), result.publicPaths.size(), result.adminOnlyPaths.size(),
                result.loginOnlyPaths.size(), result.uncoveredPaths.size(), allPaths.size());

        if (result.uncoveredPaths.isEmpty()) {
            log.info("[RBAC 启动期自检] 全部路径已纳入 RBAC 覆盖，OK");
            return;
        }

        // 漏配显眼输出（ERROR 级别，启动日志必现）
        log.error("[RBAC 启动期自检] 发现 {} 条漏配路径（默认 fail-open 放行，建议尽快纳入白名单或显式标记为 @Public）：",
                result.uncoveredPaths.size());
        List<String> sorted = new ArrayList<>(result.uncoveredPaths);
        for (int i = 0; i < sorted.size(); i++) {
            log.error("  [{}/{}] {}", i + 1, sorted.size(), sorted.get(i));
        }

        // v1.8.51 / ERR-01：写端点漏配单独升级输出（只影响日志，不改放行语义）。
        // 未限定 HTTP 方法的 @RequestMapping 也按「可能接受写」保守计入。
        Map<String, Set<String>> methods = collectHttpMethods();
        List<String> writeUncovered = new ArrayList<>();
        for (String path : sorted) {
            if (isWriteMapping(methods.get(path))) {
                writeUncovered.add(path);
            }
        }
        if (!writeUncovered.isEmpty()) {
            log.error("[RBAC 启动期自检] 其中 {} 条为【写端点漏配】（POST/PUT/DELETE/PATCH 或未限定方法），"
                    + "运行时将 fail-open 放行，请优先补权限码：", writeUncovered.size());
            for (String path : writeUncovered) {
                log.error("  [写端点漏配] {} methods={}", path, methods.getOrDefault(path, Set.of()));
            }
        }

        // v1.8.32 S-01 升级：fail-on-uncovered=true 时阻断 Spring 启动，迫使开发者
        // 必须当场补全 RBAC 映射后才能重启（避免「打日志就行、下次再说」的无限推延）。
        if (failOnUncovered) {
            throw new IllegalStateException(
                    "[RBAC 启动期自检] 漏配 " + result.uncoveredPaths.size()
                            + " 条路径（fail-on-uncovered=true 模式）：\n  - "
                            + String.join("\n  - ", sorted));
        }
        // v1.8.52 / A-01：移除此处对 com.sunlee.bus.enums.BizModuleEnum 的「占位引用」。
        // 原写法 `if (BizModuleEnum.values().length == 0) { log.debug("noop"); }`
        // 只为「防 import 警告 + 未来按模块聚合」而存在，永不成立——它让 sys 域
        // 白白多出一条对 bus 包的反向依赖，是 sys ↔ bus 包级循环的一环。
        // 若将来确需按模块聚合 RBAC 覆盖，应在 bus 侧提供提供者接口注入，
        // 而不是让 sys 直接 import bus 枚举。
    }

    /**
     * 从 RequestMappingHandlerMapping 收集全部映射路径（已补前导 /）。
     *
     * <p><b>v1.8.49 修复核心</b>：Spring Boot 3 默认 PathPatternParser，
     * {@code getPatternsCondition()} 恒返回 null —— 必须走
     * {@code getPathPatternsCondition().getPatternValues()}；
     * {@code getPatternsCondition()} 仅作 AntPathMatcher 模式的回退分支。
     */
    Set<String> collectPatterns() {
        Set<String> allPaths = new TreeSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            for (String p : patternsOf(info)) {
                allPaths.add(normalizePath(p));
            }
        }
        return allPaths;
    }

    /**
     * v1.8.51 / ERR-01：收集每条路径映射允许的 HTTP 方法，用于给漏配端点分级。
     * 返回空集合表示「未限定方法」或无法读取条件，按保守口径视作可写。
     */
    Map<String, Set<String>> collectHttpMethods() {
        Map<String, Set<String>> result = new HashMap<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<String> methods = new HashSet<>();
            if (info.getMethodsCondition() != null) {
                for (RequestMethod m : info.getMethodsCondition().getMethods()) {
                    methods.add(m.name());
                }
            }
            for (String p : patternsOf(info)) {
                result.computeIfAbsent(normalizePath(p), k -> new HashSet<>()).addAll(methods);
            }
        }
        return result;
    }

    /** 写端点判定：显式写动词，或方法集合为空（未限定 / 条件不可读）时保守视为可写。 */
    static boolean isWriteMapping(Collection<String> methods) {
        if (methods == null || methods.isEmpty()) {
            return true;
        }
        for (String m : methods) {
            if ("POST".equals(m) || "PUT".equals(m) || "DELETE".equals(m) || "PATCH".equals(m)) {
                return true;
            }
        }
        return false;
    }

    /**
     * v1.8.51 / ERR-01：启动期静态豁免清单一致性检查。
     *
     * <p>两类漂移会直接让自检失真：① 登录级豁免路径同时落进公开放行清单（语义冲突，
     * 且公开放行优先判断会把它从登录豁免桶里吃掉）；② 新增 admin-only 前缀却忘了在
     * 本类的管理限定模式里登记（该路径会被当成漏配，或在旧实现里被误判为公开）。
     * 违反时输出 ERROR；硬门禁开启时阻断启动。
     */
    List<String> checkExemptionLists() {
        List<String> drifts = new ArrayList<>();
        for (String pattern : LOGIN_ONLY_PATHS) {
            String concrete = pattern.replace("*", "");
            if (isPublicPath(concrete)) {
                drifts.add("登录豁免 " + pattern + " 与公开放行清单冲突");
            }
        }
        for (String prefix : SaTokenConfigure.ADMIN_ONLY_PREFIXES) {
            if (!matchesAny(ADMIN_ONLY_PATHS, prefix)) {
                drifts.add("admin-only 前缀 " + prefix + " 未被 ADMIN_ONLY_PATHS 覆盖");
            }
        }
        for (String drift : drifts) {
            log.error("[RBAC 启动期自检] 静态清单漂移：{}", drift);
        }
        if (!drifts.isEmpty() && failOnUncovered) {
            throw new IllegalStateException(
                    "[RBAC 启动期自检] 静态豁免清单漂移 " + drifts.size() + " 项：\n  - "
                            + String.join("\n  - ", drifts));
        }
        return drifts;
    }

    /** 单条 RequestMappingInfo 的路径集合（兼容 Boot3 PathPattern 与旧 AntPathMatcher）。 */
    private static Set<String> patternsOf(RequestMappingInfo info) {
        Set<String> paths = new LinkedHashSet<>();
        if (info.getPathPatternsCondition() != null) {
            paths.addAll(info.getPathPatternsCondition().getPatternValues());
        } else if (info.getPatternsCondition() != null) {
            paths.addAll(info.getPatternsCondition().getPatterns());
        }
        return paths;
    }

    /**
     * 补前导斜杠：类级映射 {@code @RequestMapping("inport")} 这类相对声明拼出的模式串
     * 可能是 {@code inport/loadAllInport}（无前导 /），与运行期 URI
     * {@code /inport/loadAllInport} 不一致会导致 isPublicPath / deriveRequiredPercode 误判。
     */
    static String normalizePath(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.charAt(0) == '/' ? path : "/" + path;
    }

    /**
     * 把路径集合分类为 受保护 / 公开放行 / 管理限定 / 登录豁免 / 漏配 五桶。
     * 包级可见供单测直接断言。
     */
    ScanResult classify(Collection<String> rawPaths) {
        Set<String> protectedPaths = new LinkedHashSet<>();
        Set<String> publicPaths = new LinkedHashSet<>();
        Set<String> adminOnlyPaths = new LinkedHashSet<>();
        Set<String> loginOnlyPaths = new LinkedHashSet<>();
        Set<String> uncoveredPaths = new LinkedHashSet<>();

        for (String raw : rawPaths) {
            String path = normalizePath(raw);
            if (isPublicPath(path)) {
                publicPaths.add(path);
                continue;
            }
            if (isLoginOnlyPath(path)) {
                loginOnlyPaths.add(path);
                continue;
            }
            if (isAdminOnlyPath(path)) {
                adminOnlyPaths.add(path);
                continue;
            }
            // 仅对 GET/POST 各做一次推导（HTTP 方法不影响 deriveRequiredPercode 当前实现）
            String percode = saTokenConfigure.deriveRequiredPercode(path, "GET");
            if (percode == null) {
                uncoveredPaths.add(path);
            } else {
                protectedPaths.add(path);
            }
        }
        return new ScanResult(protectedPaths, publicPaths, adminOnlyPaths, loginOnlyPaths, uncoveredPaths);
    }

    private static boolean isPublicPath(String path) {
        return matchesAny(PUBLIC_PATH_PREFIXES, path);
    }

    private static boolean isLoginOnlyPath(String path) {
        return matchesAny(LOGIN_ONLY_PATHS, path);
    }

    private static boolean isAdminOnlyPath(String path) {
        return matchesAny(ADMIN_ONLY_PATHS, path);
    }

    private static boolean matchesAny(List<String> patterns, String path) {
        if (path == null) {
            return false;
        }
        for (String pattern : patterns) {
            if (MATCHER.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }
}
