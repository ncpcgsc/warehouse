package com.sunlee.sys.handler;

import cn.dev33.satoken.exception.NotLoginException;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.exception.ForbiddenException;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.regex.Pattern;

/**
 * 全局异常处理器：把业务异常与系统异常统一翻译为 ResultObj JSON，
 * 避免前端收到 HTML 500 错误页，并保证异常能沿 @Transactional 边界传播以触发回滚。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Log log = LogFactory.getLog(GlobalExceptionHandler.class);

    /**
     * v1.8.79 / P0：日志请求上下文里的敏感 query 参数脱敏。
     *
     * <p>背景：此前恢复类接口把登录密码、一次性确认码放在 URL query 上，而异常日志会原文
     * 记录 query string，凭据随异常落盘。本版前端已把凭据移到 POST 表单体，本正则作为
     * 纵深防御：即使将来某个接口误把敏感字段放 query，日志里也只保留参数名、值替换为 ***。
     *
     * <p>匹配规则：参数名包含 password/passwd/pwd/code/token/secret/key（忽略大小写）即脱敏，
     * 采用「宁可多脱敏」策略；普通参数（如 file/ackRisk）保持原样，不影响排障。
     */
    private static final Pattern SENSITIVE_QUERY_PARAM =
            Pattern.compile("(?i)(^|&)([^=&]*(?:password|passwd|pwd|code|token|secret|key)[^=&]*)(=[^&]*)?");

    /** 把敏感 query 参数值替换为 ***；null / 空串原样返回。包内可见以便独立断言。 */
    static String sanitizeQuery(String query) {
        if (query == null || query.isEmpty()) {
            return query;
        }
        return SENSITIVE_QUERY_PARAM.matcher(query).replaceAll("$1$2=***");
    }

    /**
     * 业务校验类异常：直接返回可读的业务提示（不记录 ERROR，避免日志噪音）。
     */
    @ExceptionHandler(BusinessException.class)
    public ResultObj handleBusinessException(BusinessException e) {
        return new ResultObj(Constast.ERROR, e.getMessage());
    }

    /**
     * 业务校验类异常的子类：权限不足（v1.8.64 / ERR-02）。
     *
     * <p>必须声明在 {@link #handleBusinessException(BusinessException)} 之前以便阅读；
     * Spring 按异常最具体匹配，ForbiddenException 会命中本处理器而非父类处理器。
     * 返回 HTTP 403 + 原 ResultObj 结构，前端 request.ts 可直接按状态码识别越权，
     * 不必再解析中文 msg。
     */
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<ResultObj> handleForbidden(ForbiddenException e) {
        log.warn("权限不足被拦截（" + requestContext() + "）：" + e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(new ResultObj(Constast.ERROR, e.getMessage()));
    }

    /**
     * 未登录/会话过期（Sa-Token 拦截器 checkLogin 抛出）：
     * 2026-09-02 B4 新增 — 此前被 Exception 兜底翻译成"系统繁忙"，误导用户以为是系统故障。
     * 这里返回明确的"未登录"提示，前端据此跳转登录页。仅记录 WARN，避免未登录探测刷 ERROR 日志。
     *
     * <p>v1.8.64 / ERR-02：由 HTTP 200 + code=-1 改为 <b>HTTP 401</b> + 同一 ResultObj。
     * 原方案下前端 401 分支永不触发，会话过期后用户在页面内操作只会反复弹「未登录」
     * 而不跳转登录页（叠加 v1.8.60 闲置 30 分钟超时后尤为明显）。
     */
    @ExceptionHandler(NotLoginException.class)
    public ResponseEntity<ResultObj> handleNotLogin(NotLoginException e) {
        log.warn("未登录访问被拦截: " + e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new ResultObj(Constast.ERROR, "未登录，请先登录"));
    }

    /**
     * 数据库访问异常（连不上/死锁/约束冲突）：通用提示 + 记录 ERROR 堆栈。
     */
    @ExceptionHandler(DataAccessException.class)
    public ResultObj handleDataAccess(DataAccessException e) {
        // 带上请求上下文（URI / 方法 / 操作人），否则日志里只有堆栈，
        // 事后无法判断是哪一个接口、哪一位用户的操作触发的。
        log.error("数据库访问异常（" + requestContext() + "）", e);
        return new ResultObj(Constast.ERROR, "数据库操作失败，请稍后重试");
    }

    /**
     * 静态资源 404（2026-09-02 v1.4.0 新增）：Spring Boot 3.2+ ResourceHttpRequestHandler
     * 找不到静态资源会抛 NoResourceFoundException，被 Exception 兜底翻译成"系统繁忙"且刷 ERROR 堆栈。
     * 主要是浏览器自动请求 /favicon.ico。每次浏览器访问都触发一次，严重污染日志。
     * 这里静默返回 HTTP 404 空体（HTTP 语义正确 + 浏览器忽略 + 不打 ERROR）。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Void> handleNoResourceFound(NoResourceFoundException e) {
        return ResponseEntity.notFound().build();
    }

    /**
     * 客户端请求错误族（v1.4.9 新增）：请求体无法解析（非法 JSON）、Content-Type 不受支持。
     *
     * <p>此前这两类异常落到下面的 {@link Exception} 兜底，用户看到 "系统繁忙，请稍后重试或联系管理员" ——
     * 把"你的请求发错了"误导成"系统坏了"：用户会反复重试做无用功，运维则去日志里翻一个并不存在的故障。
     * 它们 100% 由客户端请求本身引起，服务端代码没有缺陷，因此只记 WARN 一行摘要（不再打 ERROR 堆栈）。
     *
     * <p>v1.8.64 / ERR-02：由 HTTP 200 改为 400，同时仍返回同一 ResultObj 结构。
     * 前端 request.ts 的非 2xx 分支已改为优先读取响应体 msg，因此这条可读提示不会丢失。
     */
    @ExceptionHandler({HttpMessageNotReadableException.class,
            HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<ResultObj> handleUnreadableRequest(Exception e) {
        String msg = (e instanceof HttpMediaTypeNotSupportedException)
                ? "请求格式不受支持（Content-Type 与接口要求不一致），请刷新页面后重试"
                : "请求数据格式不正确，无法解析提交的内容";
        log.warn("请求格式错误（" + requestContext() + "）：" + e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ResultObj(Constast.ERROR, msg));
    }

    /**
     * 参数类型不符（v1.4.9 新增）：如把 {@code id=abc} 传给 {@code Integer id} 形参。
     * 特化后提示里带上出错的具体参数名与期望类型，便于直接定位（原先只返回"系统繁忙"）。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ResultObj> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        Class<?> required = e.getRequiredType();
        String need = "正确格式";
        if (required != null) {
            if (Number.class.isAssignableFrom(required)) {
                need = "数字";
            } else if (required == String.class) {
                need = "文本";
            } else {
                need = required.getSimpleName();
            }
        }
        log.warn("参数类型错误（" + requestContext() + "）：参数 " + e.getName() + " 需要 " + need
                + "，实际值 " + e.getValue());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ResultObj(Constast.ERROR, "参数「" + e.getName() + "」格式不正确，应为" + need));
    }

    /**
     * 缺少必需的请求参数（v1.4.9 新增）：如分页接口未传 {@code page}/{@code limit}。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ResultObj> handleMissingParam(MissingServletRequestParameterException e) {
        log.warn("缺少必需参数（" + requestContext() + "）：" + e.getParameterName());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ResultObj(Constast.ERROR, "缺少必需的参数「" + e.getParameterName() + "」"));
    }

    /**
     * HTTP 方法不支持（v1.4.9 新增）：如对仅支持 POST 的接口发 GET。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ResultObj> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持（" + requestContext() + "）：" + e.getMethod());
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(new ResultObj(Constast.ERROR,
                        "请求方式不正确（" + e.getMethod() + " 不被支持），请刷新页面后重试"));
    }

    /**
     * 参数/状态类编程异常（v1.8.48 E3 新增）：{@code IllegalArgumentException} /
     * {@code IllegalStateException} 通常是入口参数校验或状态前置检查主动抛出的，
     * 消息本身就是可读的错误说明（如「日期格式不正确」「单据已审核不能修改」）。
     *
     * <p>此前落到 {@link Exception} 兜底被翻译成"系统繁忙，请稍后重试或联系管理员"——
     * 把「你的输入不对」误导成「系统坏了」：用户反复重试做无用功，运维翻日志找不存在的故障。
     * 特化后直接透出异常消息（消息为空时给通用文案），只记 WARN 不刷 ERROR 堆栈。
     *
     * <p>注意：本 handler 排在 {@link Exception} 兜底之前即可被 Spring 选中
     * （Spring 按异常类型最具体匹配，与声明顺序无关）。
     */
    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<ResultObj> handleIllegalArgumentOrState(RuntimeException e) {
        log.warn("参数/状态异常（" + requestContext() + "）：" + e.getMessage());
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            msg = (e instanceof IllegalArgumentException)
                    ? "参数不正确，请检查输入后重试"
                    : "当前状态不允许该操作，请刷新页面后重试";
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ResultObj(Constast.ERROR, msg));
    }

    /**
     * 兜底异常处理：记录详细日志，但只向用户返回通用错误信息，避免泄露
     * SQL、堆栈、内部路径等敏感实现细节。
     *
     * <p>v1.8.83-fix / R2-3：由裸 {@link ResultObj} 改为
     * {@code ResponseEntity<ResultObj>} 并显式 {@link HttpStatus#INTERNAL_SERVER_ERROR}。
     * 此前 Spring 给默认 200，网关/监控/浏览器 Network 都把系统异常记成「成功请求」，
     * 只有前端 {@code request.ts} 靠 {@code code === -1} 在成功拦截器里判失败。
     * 改 500 后仍返回同一份 ResultObj JSON，非 2xx 拦截器优先取
     * {@code response.data.msg} 展示，用户可读文案不变；业务校验异常
     * （{@link #handleBusinessException(BusinessException)}）仍保持 200 + code=-1，语义不变。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ResultObj> handleException(Exception e) {
        log.error("系统异常（" + requestContext() + "）", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ResultObj(Constast.ERROR, "系统繁忙，请稍后重试或联系管理员"));
    }

    /**
     * 组装异常发生时的请求上下文，用于日志定位。
     *
     * <p>原先兜底日志只有堆栈，没有 URI 与操作人，线上排查只能靠时间猜测是哪个接口。
     * 这里补充：请求方法、URI、查询串（v1.8.79 起敏感参数值脱敏，不含请求体）、当前登录人。
     *
     * <p>注意：定时任务/异步线程等非 HTTP 上下文 {@code RequestContextHolder} 返回 null，
     * {@code WebUtils.currentUserOrNull()} 也已做非 HTTP 兜底，故整体不会抛异常。
     *
     * @return 形如 {@code POST /goods/addGoods?x=1, user=admin} 的描述串
     */
    private String requestContext() {
        try {
            org.springframework.web.context.request.ServletRequestAttributes attrs =
                    (org.springframework.web.context.request.ServletRequestAttributes)
                            org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs == null) {
                return "非HTTP上下文";
            }
            jakarta.servlet.http.HttpServletRequest request = attrs.getRequest();
            String uri = request.getRequestURI();
            String query = sanitizeQuery(request.getQueryString());
            String user = "未登录";
            User currentUser = WebUtils.currentUserOrNull();
            if (currentUser != null && currentUser.getLoginname() != null) {
                user = currentUser.getLoginname();
            }
            return request.getMethod() + " " + uri + (query == null ? "" : "?" + query) + ", user=" + user;
        } catch (Exception ignore) {
            // 取上下文失败绝不能影响异常本身的记录
            return "上下文获取失败";
        }
    }
}
