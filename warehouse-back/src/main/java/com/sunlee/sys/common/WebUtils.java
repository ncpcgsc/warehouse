package com.sunlee.sys.common;

import cn.dev33.satoken.stp.StpUtil;
import com.sunlee.sys.entity.User;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * @Author: sunlee
 * @Date: 2026/01/15 21:43
 */
public class WebUtils {

    /**
     * 得到request
     */
    public static HttpServletRequest getRequest(){
        ServletRequestAttributes requestAttributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        HttpServletRequest request = requestAttributes.getRequest();
        return request;
    }

    /**
     * 得到session — 使用 SA-Token 适配器，兼容原有 getAttribute/setAttribute 调用
     */
    public static HttpSession getSession(){
        return new SaSessionAdapter();
    }

    public static ServletRequestAttributes getServletRequestAttributes() {
        return (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
    }

    /**
     * 得到当前线程的请求对象
     */
    public static HttpServletRequest getHttpServletRequest() {
        return getServletRequestAttributes().getRequest();
    }

    /**
     * 得到session对象
     */
    public static HttpSession getHttpSession() {
        return getHttpServletRequest().getSession();
    }

    /**
     * 2026-08-07: 统一获取当前登录用户 —— 不存在时返回 null，避免业务代码 NPE。
     *
     * 用法：
     *   User user = WebUtils.currentUserOrNull();
     *   if (user == null || user.getType() == null) { ... }
     *
     * 取代 ~18 处「(User) WebUtils.getSession().getAttribute("user")」后立即 user.getXxx() 的不安全写法。
     */
    public static User currentUserOrNull() {
        try {
            // 1) 未登录直接返回 null（避免抛 NotLoginException 污染日志）
            if (!StpUtil.isLogin()) {
                return null;
            }
            Object u = StpUtil.getSession().get("user");
            return u instanceof User ? (User) u : null;
        } catch (Exception ignore) {
            return null;
        }
    }
}
