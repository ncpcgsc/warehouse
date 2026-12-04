package com.sunlee.bus.support;

import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.springframework.stereotype.Component;

/**
 * 当前操作人支撑组件：解析登录用户姓名，并在无 HTTP 上下文时回退到默认称谓。
 *
 * <p><b>抽取动机</b>：原各 Controller 中散落了 30+ 处如下样板代码：
 * <pre>
 *   User user = WebUtils.currentUserOrNull();
 *   String operator = user != null ? user.getName() : "库管员";
 * </pre>
 * 且默认值不统一（"库管员"/"盘点人"/"未知用户"），导致操作日志里同一类操作出现不同署名。
 *
 * <p><b>为什么必须用 {@link WebUtils#currentUserOrNull()} 而不是直接取</b>：
 * 定时任务、MQ 消费、单元测试等非 HTTP 上下文下没有 RequestContextHolder，
 * 直接取会 NPE（项目历史缺陷之一）。该组件统一在这一处做空值防护。
 *
 * @author sunlee
 */
@Component
public class CurrentOperatorSupport {

    /** 无登录态时的通用兜底称谓 */
    private static final String DEFAULT_NAME = "未知用户";

    /**
     * 取当前登录用户姓名。
     *
     * @param defaultName 无登录态/无 HTTP 上下文时的兜底称谓，如"库管员"、"盘点人"
     * @return 用户姓名；取不到时返回 defaultName
     */
    public String currentName(String defaultName) {
        User user = WebUtils.currentUserOrNull();
        if (user == null || user.getName() == null || user.getName().trim().isEmpty()) {
            return defaultName == null ? DEFAULT_NAME : defaultName;
        }
        return user.getName();
    }

    /**
     * 取当前登录用户姓名，兜底为"未知用户"。
     *
     * @return 用户姓名或"未知用户"
     */
    public String currentName() {
        return currentName(DEFAULT_NAME);
    }

    /**
     * 取当前登录用户对象，无登录态时返回 null。
     *
     * @return 当前用户，可能为 null
     */
    public User currentUser() {
        return WebUtils.currentUserOrNull();
    }

    /**
     * 是否存在登录态。
     *
     * @return 已登录返回 true
     */
    public boolean isLoggedIn() {
        return WebUtils.currentUserOrNull() != null;
    }
}
