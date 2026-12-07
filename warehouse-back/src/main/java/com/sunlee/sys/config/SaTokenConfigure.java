package com.sunlee.sys.config;


import lombok.extern.slf4j.Slf4j;
import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.router.SaRouter;
import cn.dev33.satoken.stp.StpUtil;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.exception.ForbiddenException;
import com.sunlee.sys.service.SessionRevocationSupport;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * SA-Token 配置 — 注册拦截器
 *
 * <p><b>v1.8.60 / Nit-2 拆分</b>：原类 658 行同时承担「拦截器注册 + 路径清单 + percode 映射表」三件事。
 * 现把<b>纯映射数据与推导算法</b>抽到同包 {@link RbacPercodeMapping}（无 Spring / Servlet 依赖），
 * 本类只保留运行时鉴权职责：拦截器注册、会话权限判定、三份路径清单的<b>单一真源</b>、
 * deny-by-default 开关。
 *
 * <p><b>拆分不改行为</b>：{@link #deriveRequiredPercode(String, String)} 仍作为包级实例方法存在
 * （{@code RbacCoverageRunner} 与 {@code SaTokenConfigurePercodeTest} 的调用方式零改动），
 * 方法体整体委派 {@link RbacPercodeMapping#derive(String, String)}；
 * {@link #PUBLIC_PATHS} / {@link #LOGIN_ONLY_PATHS} 仍是 {@code RbacCoverageRunner} 引用的同一对象。
 *
 * @Author: sunlee
 * @Date: 2026/01/15 21:01
 */
@Configuration
@Slf4j
public class SaTokenConfigure implements WebMvcConfigurer {

    /**
     * 未识别 entity 的告警去重缓存：每个漏配的 entity 只在第一次访问时打 WARN，
     * 避免日志被刷爆。
     */
    private static final Set<String> WARNED_UNMAPPED_ENTITIES =
            ConcurrentHashMap.newKeySet();

    /**
     * 仅超级管理员可访问的敏感资源（前缀不带尾斜杠，命中规则见
     * {@link #adminOnlyMatch}：等于 / 前缀+{@code /} 子路径 / 前缀+{@code .} 变体）。
     *
     * <p><b>v1.8.49（批次 5 · T4）修复</b>：原列表带尾斜杠（{@code "/v3/api-docs/"}）且用
     * {@code startsWith} 判定，导致 {@code /v3/api-docs}、{@code /v3/api-docs.yaml}、
     * {@code /swagger-ui.html} 三个文档端点漏出 admin-only 语义、落到 fail-open。
     * 现按边界匹配，与「Druid / Swagger / OpenAPI 仅超管」的声明一致。
     */
    static final List<String> ADMIN_ONLY_PREFIXES = Arrays.asList(
            "/druid", "/swagger-ui", "/v3/api-docs", "/swagger-resources",
            // v1.8.52 / O-02：Actuator 指标端点。与 Druid/Swagger 同权——仅超管。
            //
            // ★ 实测更正（2026-11-21）：仅靠这条前缀**保护不住** actuator 的已暴露端点。
            //   Actuator 由 Boot 自己的 WebMvcEndpointHandlerMapping 提供服务，
            //   不经过本类注册到 MVC 的 SaInterceptor。三身份实测（未登录 / qa_dept1 / admin）：
            //     /actuator、/actuator/health、/actuator/metrics → 全部 HTTP 200 真实返回；
            //     /actuator/env、/actuator/beans（未暴露）→ 落到 MVC，被本类正常拒绝。
            //   说明拦截器本身没问题，问题在映射层级。
            //   真正的闸门已改为「管理端口 8082 + 仅绑 127.0.0.1」（见 application.yml）。
            //   此处保留登记作为**防御纵深**：若日后有人把 management.server.port 去掉、
            //   让 /actuator 回到 8081，这条判定才会真正生效，届时务必同步实测确认。
            "/actuator");

    /**
     * v1.8.51 / ERR-01：<b>公开路径单一真源</b>。
     *
     * <p>此前这份清单同时以字面量存在于 {@code addInterceptors().notMatch(...)} 与
     * {@link RbacCoverageRunner#PUBLIC_PATH_PREFIXES}，靠 Javadoc 里的「维护纪律」人工同步。
     * 一旦漂移：① 运行时已放行、自检清单没跟上 → 生产开启 fail-on-uncovered 后启动被
     * 假阳性拦下；② 自检清单标成公开、运行时却没放行 → 漏配端点被自检隐身。
     * 现两处共用本常量，漂移在结构上不可能发生。
     *
     * <p>包级可见仅供同包 {@link RbacCoverageRunner} 引用；内容与原 notMatch 逐项一致，
     * <b>运行时放行语义零变更</b>。
     */
    static final List<String> PUBLIC_PATHS = Collections.unmodifiableList(Arrays.asList(
            "/",
            "/error",
            "/login/login",
            "/login/logout",
            "/login/currentUser",   // 2026-09-02 B4: 放行未登录探测登录态，由 Controller 内部返回"未登录"友好提示
            "/index.html",
            "/favicon.ico",
            "/assets/**",
            "/*.js",
            "/*.css",
            "/*.ico",
            "/*.png",
            "/*.svg",
            "/sys/toLogin*",
            "/resources/**",
            "/file/showImageByPath*"
    ));

    /**
     * v1.8.52 / E-01：<b>登录级豁免单一真源</b>。
     *
     * <p>这些端点<b>仍走 SaToken 登录校验</b>（不在 {@link #PUBLIC_PATHS} 里），
     * 但<b>不推导实体 percode</b>——它们是登录后即可用的工具端点：
     * <ul>
     *   <li>{@code /file/uploadFile}（商品图片上传，配合 {@code goods:save/update} 使用，
     *       库中无独立 {@code file:*} 权限码）；</li>
     *   <li>{@code /file/parseExcel}（Excel 导入预解析，只读不落库；真正的写入由
     *       {@code importGoods} 等带 {@code *:import} 权限码的端点把守）。</li>
     * </ul>
     *
     * <p>此前这份清单只存在于 {@code RbacCoverageRunner}（启动期自检），
     * 运行期的 {@code enforcePermission} 并不知道它们——一旦切换 deny-by-default，
     * 这两个端点会被误拒。<b>现两处共用本常量</b>，与 {@link #PUBLIC_PATHS} 同一做法。
     */
    static final List<String> LOGIN_ONLY_PATHS = Collections.unmodifiableList(Arrays.asList(
            "/file/uploadFile*",
            "/file/parseExcel*"
    ));

    /** Ant 风格匹配器（与 RbacCoverageRunner 同语义，避免两处匹配规则漂移） */
    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    /**
     * v1.8.52 / E-01：未登记端点的<b>运行时</b>默认拒绝开关。
     *
     * <p>v1.8.51 的 ERR-01 只增强了<b>启动期</b>静态门禁（{@code fail-on-uncovered}），
     * 运行时语义仍是 fail-open——新端点若没登记，只要开发者忽略了启动告警，
     * 它依然对任意登录用户放行。本开关把方向反转：
     *
     * <ul>
     *   <li>{@code true}（默认）——未登记且非公开/非登录豁免的路径一律拒绝（403 语义），
     *       并记 ERROR；</li>
     *   <li>{@code false}——回退到 v1.8.51 行为（WARN + 放行），仅作应急开关。</li>
     * </ul>
     *
     * <p><b>可安全打开的依据</b>：{@code RbacCoverageRunner} 的 5 桶分类与运行期的
     * {@code deriveRequiredPercode == null} 判定是同一套实体白名单，启动期实测
     * 「漏配 0 条」即意味着运行时不会有任何路径落进拒绝分支。两套清单
     * （{@link #PUBLIC_PATHS}、{@link #LOGIN_ONLY_PATHS}）现均为单一真源，
     * 漂移在结构上不可能。
     */
    @Value("${rbac.deny-by-default:true}")
    private boolean denyByDefault;

    /**
     * 演练模式（{@code rbac.deny-dry-run=true}）：只记 ERROR 不拒绝。
     *
     * <p>用于灰度切换期——先观察「哪些端点会被拒」，确认无误后再关掉演练真正生效。
     */
    @Value("${rbac.deny-dry-run:false}")
    private boolean denyDryRun;

    /**
     * v1.8.73 / P1-3：账号状态兜底校验。
     *
     * <p>登录时写入会话的 user / permissions 是快照；管理动作会主动 kickout，
     * 但绕过系统直接改库停用账号时快照仍有效。本组件在每次鉴权时以 30 秒
     * 短 TTL 缓存校验账号仍启用，兜住这一路径。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SessionRevocationSupport sessionRevocationSupport;

    /**
     * admin-only 前缀命中：边界感知（不得把 {@code /druidology} 误判进 {@code /druid}）。
     * 三条规则：完全相等、{@code prefix/} 子路径、{@code prefix.} 后缀变体
     * （兼容 {@code /swagger-ui.html}、{@code /v3/api-docs.yaml} 这类点后缀文档路径）。
     * 包级可见供单测锁死。
     */
    static boolean adminOnlyMatch(String uri, String prefix) {
        return uri.equals(prefix)
                || uri.startsWith(prefix + "/")
                || uri.startsWith(prefix + ".");
    }

    /**
     * v1.8.52 / E-01：按 Ant 风格清单匹配请求 URI（与 {@code RbacCoverageRunner} 同语义）。
     *
     * <p>用 {@link AntPathMatcher} 而不是 {@code startsWith}，是为了让
     * {@code "/file/uploadFile*"} 这类带通配的登记项在两处行为完全一致——
     * 若运行期用前缀、启动期用 Ant，一旦有人登记 {@code "/a/*"}，两边结论就会分叉。
     */
    static boolean matchesAnyPath(List<String> patterns, String uri) {
        for (String p : patterns) {
            if (PATH_MATCHER.match(p, uri)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SaInterceptor(handle -> {
            SaRouter.match("/**")
                    // v1.8.51 / ERR-01：与 RbacCoverageRunner 共用 PUBLIC_PATHS 单一真源
                    .notMatch(PUBLIC_PATHS.toArray(new String[0]))
                    .check(r -> {
                        // 1) 必须登录
                        StpUtil.checkLogin();
                        // 2) v1.8.73 / P1-3：账号仍启用（兜底绕过系统的直接改库）
                        if (sessionRevocationSupport != null) {
                            sessionRevocationSupport.assertActive();
                        }
                        // 3) 接口级 RBAC 校验
                        enforcePermission(WebUtils.getRequest());
                    });
        })).addPathPatterns("/**");
    }

    /**
     * 接口级权限校验：
     * - Druid / Swagger / OpenAPI 等敏感资源仅超级管理员（*:*）可访问；
     * - 受保护实体接口根据 URL 推导所需 percode（<entity>:<action>），校验用户是否持有；
     * - 未纳入白名单的实体接口放行（v1.8.30 起 cache 已整模块下线，不再有
     *   "未配置 percode 的工具接口"这一豁免场景）。
     */
    private void enforcePermission(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String ctx = request.getContextPath();
        if (ctx != null && uri.startsWith(ctx)) {
            uri = uri.substring(ctx.length());
        }

        // 敏感监控/文档资源：仅超级管理员（v1.8.49：边界匹配，覆盖 /v3/api-docs 等点/无后缀变体）
        for (String prefix : ADMIN_ONLY_PREFIXES) {
            if (adminOnlyMatch(uri, prefix)) {
                if (!hasPermission(StpUtil.getSession().get("permissions"), "*:*")) {
                    throw new ForbiddenException("权限不足：该资源仅超级管理员可访问");
                }
                return;
            }
        }

        String required = deriveRequiredPercode(uri, request.getMethod());
        if (required == null) {
            // v1.8.52 / E-01：先判「登录级豁免」——与 RbacCoverageRunner 共用
            // LOGIN_ONLY_PATHS 单一真源。这些工具端点本就不该推导 percode，
            // 切换 deny-by-default 后必须显式放行，否则会被误拒。
            if (matchesAnyPath(LOGIN_ONLY_PATHS, uri)) {
                return;
            }
            String segEntity = firstNonEmptySeg(uri);
            if (denyByDefault) {
                // v1.8.52 / E-01：deny-by-default（默认）。未登记端点一律拒绝，
                // 把「漏配 → 裸奔」改为「漏配 → 显式拒绝 + 显眼日志」。
                if (denyDryRun) {
                    log.error("[RBAC 演练] 未登记端点将在强制模式下被拒绝：{} {}（当前 dry-run，仍放行）",
                            request.getMethod(), uri);
                    return;
                }
                log.error("[RBAC] 拒绝未登记端点：{} {}（实体 {} 未纳入白名单 PERMISSIONED_ENTITIES；"
                                + "deny-by-default=true）。如需放行，请更新白名单并补充 sys_permission 权限码，"
                                + "或在 SaTokenConfigure.PUBLIC_PATHS / LOGIN_ONLY_PATHS 登记并说明理由。",
                        request.getMethod(), uri, segEntity);
                throw new ForbiddenException("权限不足：该接口未纳入 RBAC 权限登记，已按默认拒绝策略拦截");
            }
            // 2026-08-07: 改为 WARN 提示替代静默放行，便于发现漏配的实体
            // v1.8.52：本分支现仅在 rbac.deny-by-default=false 的应急回退下生效
            if (WARNED_UNMAPPED_ENTITIES.add(segEntity)) {
                log.warn("[RBAC] 实体 {} 未纳入白名单 PERMISSIONED_ENTITIES，"
                        + "该路径 {} 默认放行（如需校验，请更新白名单并补充 sys_permission 权限码）",
                        segEntity, uri);
            }
            return;
        }
        if (!hasPermission(StpUtil.getSession().get("permissions"), required)) {
            throw new ForbiddenException("权限不足，禁止访问该接口");
        }
    }

    private String firstNonEmptySeg(String uri) {
        for (String seg : uri.split("/")) {
            if (!seg.isEmpty()) {
                return seg.toLowerCase();
            }
        }
        return "<root>";
    }

    private boolean hasPermission(Object permsObj, String required) {
        if (!(permsObj instanceof List)) {
            return false;
        }
        @SuppressWarnings("unchecked")
        List<String> perms = (List<String>) permsObj;
        // 性能优化：鉴权为每请求高频调用，原实现最多对 List 做 3 次线性扫描（3×O(n)）。
        // 先构建 HashSet（O(n)），其后 contains 均为 O(1)，显著降低高频鉴权的查找成本（判定语义不变）。
        Set<String> permSet = new HashSet<>(perms);
        if (permSet.contains("*:*")) {
            return true;
        }
        if (permSet.contains(required)) {
            return true;
        }
        // 支持实体级通配，如持有 user:* 可通过 user:create
        int idx = required.indexOf(':');
        if (idx > 0 && permSet.contains(required.substring(0, idx) + ":*")) {
            return true;
        }
        return false;
    }

    /**
     * 由请求路径推导所需 percode（格式：<entity>:<action>）。
     *
     * <p><b>v1.8.60 / Nit-2</b>：映射数据与推导算法已抽到 {@link RbacPercodeMapping}，
     * 本方法整体委派，<b>行为逐行同构、零语义变化</b>。保留包级实例方法的原因：
     * {@code RbacCoverageRunner#classify} 与 {@code SaTokenConfigurePercodeTest} 都以
     * {@code new SaTokenConfigure().deriveRequiredPercode(...)} 的方式调用，
     * 拆成静态工具类会迫使这两处（以及它们背后的静态门禁）一并改写。
     *
     * <p>该映射是接口级鉴权的唯一依据，推导错位会同时产生"越权"与"功能不可用"两类缺陷，
     * 必须有测试锁死（见 {@code SaTokenConfigurePercodeTest}、{@code Nit2SplitV1860Test}）。
     *
     * @param uri    请求路径（可带查询串，内部会截断）
     * @param method HTTP 方法
     * @return 所需 percode；实体未纳入 RBAC 时返回 null
     */
    String deriveRequiredPercode(String uri, String method) {
        return RbacPercodeMapping.derive(uri, method);
    }
}
