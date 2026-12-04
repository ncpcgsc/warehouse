package com.sunlee.sys.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 请求关联标识（traceId）过滤器（v1.8.52 / O-01）。
 *
 * <p><b>解决的问题</b>：改造前全项目 <b>0 处</b> MDC / traceId —— 日志量足够
 * （{@code log.warn} 覆盖 27 个类、{@code log.error} 覆盖 31 个类），但<b>缺串联键</b>。
 * 典型场景：现场日志出现 2 次 {@code 1020 ER_CHECKREAD}，要判定属于哪一笔单据、
 * 哪个用户的哪次请求，只能靠时间戳切片人工对齐。
 *
 * <p>现在每个请求进入时分配 {@code rid}（若上游已带 {@code X-Request-Id} 则沿用，
 * 便于在反向代理/前端埋点串联），写入 MDC，并回写到响应头，前端可在报错时展示该 ID，
 * 用户截图即等于故障定位凭证。
 *
 * <p><b>优先级</b>：{@code HIGHEST_PRECEDENCE}——必须排在 SaToken 拦截器与限流、
 * 操作日志切面之前，保证这些组件输出的日志都带 rid。
 *
 * <p><b>清理纪律</b>：{@code finally} 中 {@link MDC#remove}，绝不 {@code MDC.clear()} ——
 * Tomcat 线程复用，clear 会误删其它框架（如 Druid）可能放置的键。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    /** MDC 键名，与 application.yml 的 logging.pattern 中 %X{rid} 必须一致 */
    public static final String MDC_RID = "rid";

    /** 上游传入关联 ID 的请求头名 */
    public static final String HEADER_REQUEST_ID = "X-Request-Id";

    /** 回写给调用方的响应头名（与请求头同名，便于双向核对） */
    public static final String HEADER_TRACE_ID = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String rid = request.getHeader(HEADER_REQUEST_ID);
        if (rid == null || rid.isBlank() || rid.length() > 64) {
            // 过长或为空的入参一律忽略：避免外部注入超长串污染日志与响应头
            rid = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        MDC.put(MDC_RID, rid);
        // 暴露给响应头：前端报错弹窗可展示，用户截图即含定位信息
        response.setHeader(HEADER_TRACE_ID, rid);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_RID);
        }
    }

    /**
     * 静态资源不过滤：{@code /assets/**} 与常见静态后缀请求量大且不涉及业务日志，
     * 给它们分配 rid 只会放大日志体积。
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return false;
        }
        if (uri.startsWith("/assets/") || uri.startsWith("/resources/")) {
            return true;
        }
        return uri.endsWith(".js") || uri.endsWith(".css") || uri.endsWith(".ico")
                || uri.endsWith(".png") || uri.endsWith(".svg") || uri.endsWith(".map");
    }

    /** 便于测试断言的常量（避免测试里硬编码字符串） */
    public static String currentRid() {
        return MDC.get(MDC_RID);
    }
}
