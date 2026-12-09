package com.sunlee.sys.service;

import cn.dev33.satoken.stp.StpUtil;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.ForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 会话撤销与请求期账号状态兜底（v1.8.73 / P1-3）。
 *
 * <p><b>问题</b>：登录时把 {@code user} 与 {@code permissions} 写进 Sa-Token Session，
 * 之后每请求只读这两份快照。用户被停用、删除或改角色后，旧会话最长 24 小时内仍持有
 * 原权限 —— 对持有出库 / 盘点权限的账号，这是权限撤销延迟。
 *
 * <p><b>双层防护</b>：
 * <ol>
 *   <li><b>主动撤销</b>：管理动作（删除用户、重置口令、改用户角色、改角色权限、本人改密）
 *       成功后调用 {@link #revoke(Integer)}，立即 kickout 对应用户会话并清除状态缓存；</li>
 *   <li><b>请求期兜底</b>：{@link #assertActive()} 在每次鉴权时校验账号仍启用。
 *       状态用 30 秒短 TTL 缓存，避免每请求查库；管理动作会同步清缓存，
 *       因此经过系统的变更是即时的，绕过系统直接改库最多延迟 30 秒。</li>
 * </ol>
 *
 * <p><b>为什么不复用 CachePool</b>：业务缓存 30 分钟 TTL、5000 容量且 key 为字符串，
 * 账号状态要求 30 秒内收敛，且与业务主数据缓存的失效语义不同，独立缓存避免相互污染。
 *
 * <p><b>失败开放约束</b>：查询账号状态失败（DB 抖动）时<b>保守放行</b>并记 WARN，
 * 不把临时故障变成全站不可用；主动撤销失败也必须记 ERROR 但不回滚管理动作
 * （会话会在下一次状态校验时收敛）。
 *
 * <p><b>v1.8.75 / P1-3 收紧</b>：纯 fail-open 在 DB 持续故障期间会让已停用账号
 * 继续持有写权限（故障窗口 = 权限撤销失效窗口）。现改为<b>分级</b>：
 * 读请求保持放行；写请求（POST/PUT/DELETE）在<b>连续</b>失败达
 * {@link #FAIL_CLOSED_THRESHOLD} 次后 fail-closed 拒绝。单次抖动不受影响。
 */
@Component
@Slf4j
public class SessionRevocationSupport {

    /** 账号启用状态缓存：短 TTL，管理动作主动失效 */
    private final Cache<Integer, Boolean> activeCache = Caffeine.newBuilder()
            .maximumSize(5000)
            .expireAfterWrite(30, TimeUnit.SECONDS)
            .build();

    /**
     * v1.8.75 / P1-3：连续查库失败计数（任一次成功即清零）。
     *
     * <p>原实现「查询失败即保守放行」在 DB 持续故障期间会让<b>已停用/已删除</b>的账号
     * 继续持有写权限（出库、盘点、清数据），故障窗口等于权限撤销失效窗口。
     * 现保留读路径的 fail-open（避免 DB 抖动导致全站不可用），
     * 仅在<b>连续</b>失败达 {@link #FAIL_CLOSED_THRESHOLD} 且当前请求为写请求时改为拒绝。
     */
    private final AtomicInteger consecutiveStatusFailures = new AtomicInteger();

    /** 连续查库失败达到该阈值后，写请求不再保守放行。 */
    static final int FAIL_CLOSED_THRESHOLD = 3;

    @Autowired
    private IUserService userService;

    @Autowired(required = false)
    private IRoleService roleService;

    /** 管理动作后撤销指定用户的所有会话，并清除状态缓存 */
    public void revoke(Integer userId) {
        if (userId == null) {
            return;
        }
        activeCache.invalidate(userId);
        try {
            StpUtil.kickout(userId);
        } catch (Exception e) {
            // 无 Sa-Token 上下文（定时任务 / 单测直调）时 kickout 会抛异常，
            // 不影响管理动作本身；状态缓存已清，下一次请求会重新读库判定。
            log.error("[会话撤销] kickout 用户 {} 失败，状态缓存已清除: {}", userId, e.getMessage());
        }
    }

    /** 角色权限变更后撤销该角色下所有用户的会话 */
    public void revokeByRole(Integer roleId) {
        if (roleId == null || roleService == null) {
            return;
        }
        List<Integer> userIds;
        try {
            userIds = roleService.queryUserIdsByRid(roleId);
        } catch (Exception e) {
            log.error("[会话撤销] 查询角色 {} 的关联用户失败: {}", roleId, e.getMessage());
            return;
        }
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        for (Integer userId : userIds) {
            revoke(userId);
        }
        log.warn("[会话撤销] 角色 {} 权限变更，已撤销 {} 个用户会话", roleId, userIds.size());
    }

    /**
     * 请求期账号状态校验；账号不存在或已停用时踢出当前会话并拒绝。
     *
     * <p>只做状态校验，不重新加载权限 —— 权限变更已由主动撤销强制重新登录。
     */
    public void assertActive() {
        Integer loginId;
        try {
            if (!StpUtil.isLogin()) {
                return;
            }
            loginId = StpUtil.getLoginIdAsInt();
        } catch (Exception e) {
            // 非登录请求（公开端点 / 匿名探测）不进入状态校验
            return;
        }
        if (!Boolean.TRUE.equals(isActive(loginId))) {
            try {
                StpUtil.logout();
            } catch (Exception ignored) {
                // 会话可能已失效，忽略
            }
            throw new ForbiddenException("账号已停用或不存在，请重新登录");
        }
        // v1.8.75 / P1-3：账号状态连续查库失败达阈值时，写请求不再保守放行。
        // 读请求仍放行 —— DB 抖动不应让查询类页面全部 403。
        if (consecutiveStatusFailures.get() >= FAIL_CLOSED_THRESHOLD && isWriteRequest()) {
            log.error("[会话校验] 账号状态连续 {} 次查询失败，写请求 fail-closed 拒绝（userId={}）",
                    consecutiveStatusFailures.get(), loginId);
            throw new ForbiddenException("账号状态校验失败，请稍后重试");
        }
    }

    /**
     * 当前请求是否为写请求（POST / PUT / DELETE）。
     *
     * <p>v1.8.71 起写端点已统一收紧为 POST，故方法判定即可覆盖出库、盘点、清数据等
     * 所有会改动账本的动作。无请求上下文（定时任务 / 单测直调）一律返回 false，不收紧。
     */
    private boolean isWriteRequest() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) {
                return false;
            }
            HttpServletRequest request = attrs.getRequest();
            if (request == null) {
                return false;
            }
            String method = request.getMethod();
            return "POST".equalsIgnoreCase(method)
                    || "PUT".equalsIgnoreCase(method)
                    || "DELETE".equalsIgnoreCase(method);
        } catch (Exception e) {
            return false;
        }
    }

    /** 读账号启用状态（带 30 秒缓存）；DB 异常时保守放行并累加连续失败计数 */
    public boolean isActive(Integer userId) {
        if (userId == null) {
            return false;
        }
        try {
            boolean active = Boolean.TRUE.equals(activeCache.get(userId, id -> {
                User user = userService.getById(id);
                return user != null && Constast.AVAILABLE_TRUE.equals(user.getAvailable());
            }));
            consecutiveStatusFailures.set(0);
            return active;
        } catch (Exception e) {
            int n = consecutiveStatusFailures.incrementAndGet();
            log.warn("[会话校验] 查询用户 {} 状态失败（连续第 {} 次），本次保守放行: {}", userId, n, e.getMessage());
            return true;
        }
    }

    /** 当前连续查库失败次数（测试观测用） */
    public int consecutiveFailures() {
        return consecutiveStatusFailures.get();
    }

    /** 当前缓存条目数（测试观测用） */
    public long cachedSize() {
        return activeCache.estimatedSize();
    }

    /** 仅供测试：清空状态缓存 */
    public void clearCache() {
        activeCache.invalidateAll();
    }
}
