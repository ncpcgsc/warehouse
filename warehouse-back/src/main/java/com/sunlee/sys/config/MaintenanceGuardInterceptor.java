package com.sunlee.sys.config;

import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.MaintenanceGate;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;
import java.util.Set;

/**
 * 维护模式写请求守卫（v1.8.51 · CON-09）。
 *
 * <p>与 {@link MaintenanceGate} 配对：闸门开启维护模式后，
 * ① 新的业务写请求被明确拒绝（而不是排队到清库之后静默提交）；
 * ② 已经进入的写请求通过 {@code tryEnterWrite/exitWrite} 计数，
 *    由闸门在快照开始前等待排空。
 *
 * <p><b>正常运行时零影响</b>：{@code maintenance=false} 时只做一次 volatile 读 +
 * 一次 CAS，不改变任何响应；只有维护窗口内才拒绝。
 *
 * <p><b>放行范围</b>：只读方法（GET/HEAD/OPTIONS/TRACE）、登录域
 * （{@code /login/*}，否则维护期间连重新登录都会被拒）、以及维护操作自身的端点。
 * 维护端点由闸门 {@code tryLock} 二次串行化，不会被本拦截器误放行成并发执行。
 */
@Component
public class MaintenanceGuardInterceptor implements HandlerInterceptor {

    static final String ATTR_ENTERED = "MAINTENANCE_GUARD_WRITE_ENTERED";

    /**
     * v1.8.53 / S-01：不再按 HTTP method 区分读写。
     *
     * <p>原实现把 GET/HEAD/OPTIONS/TRACE 直接 return true，理由是「这些是读方法」。
     * 但本项目 26 个 Controller、191 处 {@code @RequestMapping} 中仅 1 处显式限定 method，
     * 其余端点对任意 HTTP method 开放 —— 维护窗口内用 GET 调用 {@code /inport/addInport}
     * 等写接口既能绕过拒绝，也不会计入在途写，{@code drainInflightWrites} 的
     * 「等待在途写排空」前提随之失效。
     *
     * <p><b>处置</b>：反转默认值 —— 除静态资源、登录/维护端点与 OPTIONS 预检外，
     * 一律进入 {@code tryEnterWrite()}。无法从 method 区分读写时，宁可把读也当作
     * 「潜在写」计入（正常态 tryEnterWrite 恒成功，行为不变；维护窗口很短，
     * 期间业务请求统一给出可读拒绝提示，比留下一个静默绕过更安全）。
     */
    private static final Set<String> STATIC_EXTENSIONS = Set.of(
            ".js", ".css", ".html", ".htm", ".ico", ".png", ".jpg", ".jpeg",
            ".gif", ".svg", ".woff", ".woff2", ".ttf", ".map");

    /**
     * 用 URI 后缀匹配而非完整路径：现场可能挂在 /api 等 context-path 下，
     * 完整路径白名单会因前缀不同而失效。
     */
    private static final List<String> EXEMPT_SUFFIXES = List.of(
            "/login/login", "/login/logout", "/login/currentUser",
            "/sys/excel/import", "/sys/excel/import-plan",
            "/sys/purge/execute",
            "/sys/backup/restore", "/sys/backup/restore-execute", "/sys/backup/restore-plan"
    );

    private final MaintenanceGate gate;

    public MaintenanceGuardInterceptor(MaintenanceGate gate) {
        this.gate = gate;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // OPTIONS 是 CORS 预检，不映射到业务 handler；放行以免维护窗口内前端预检失败
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        if (uri == null || isExempt(uri) || isStaticResource(uri)) {
            return true;
        }
        if (!gate.tryEnterWrite()) {
            throw new BusinessException("系统正在执行「" + gate.currentOperation()
                    + "」数据维护，业务请求已暂时拒绝，请稍后重试");
        }
        request.setAttribute(ATTR_ENTERED, Boolean.TRUE);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        if (Boolean.TRUE.equals(request.getAttribute(ATTR_ENTERED))) {
            gate.exitWrite();
            request.removeAttribute(ATTR_ENTERED);
        }
    }

    /** 包级可见，便于单测直接核对静态资源判定。 */
    static boolean isStaticResource(String uri) {
        String path = uri;
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        // 首页 / 目录路径（前端 hash 路由不发送到服务端，requestURI 通常为 "/"）
        if (path.equals("/") || path.endsWith("/")) {
            return true;
        }
        int dot = path.lastIndexOf('.');
        return dot >= 0 && STATIC_EXTENSIONS.contains(path.substring(dot).toLowerCase());
    }

    /** 包级可见，便于单测直接核对白名单 */
    static boolean isExempt(String uri) {
        for (String suffix : EXEMPT_SUFFIXES) {
            if (uri.equals(suffix) || uri.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }
}
