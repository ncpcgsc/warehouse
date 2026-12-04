package com.sunlee.sys.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 登录失败计数与临时锁定守卫（v1.8.60 Major-1）。
 *
 * <p><b>解决什么</b>：原登录入口从判空到 {@code StpUtil.login()} 全程无失败计数、
 * 无锁定、无验证码，局域网内任意设备可对 {@code POST /login/login} 无限次尝试；
 * 叠加固定初始口令时，账号枚举与爆破成本趋近于零。
 *
 * <p><b>设计取舍</b>：
 * <ul>
 *   <li><b>纯内存</b>：不引入 Redis，符合当前单机部署形态；代价是服务重启后计数清零
 *       （可接受——重启本身需要运维权限）。</li>
 *   <li><b>按登录名计数，不按 IP</b>：局域网内多设备共用出口/NAT 时，IP 维度会把
 *       「一个人手滑锁死全办公室」。需要更强防护时应叠加 IP 维度，而非替换。</li>
 *   <li><b>键统一小写</b>：{@code Admin} 与 {@code admin} 共用同一计数，避免用大小写
 *       变体把尝试次数放大 N 倍绕过阈值。</li>
 *   <li><b>锁定判断必须前置到查库之前</b>（由调用方保证）：锁定期间的高频请求不应
 *       再消耗数据库连接。</li>
 *   <li><b>锁定到期即清零</b>：不会永久锁死合法用户；到期后重新获得完整 5 次机会。</li>
 *   <li><b>内存有界</b>：条目超过 {@link #MAX_TRACKED_NAMES} 时淘汰「已闲置且未锁定」的
 *       条目；<b>正在锁定中的条目永不因洪泛被淘汰</b>，否则攻击者可用大量伪造登录名
 *       把真实账号的锁定挤掉。</li>
 * </ul>
 *
 * <p>线程安全：全部状态在 {@link ConcurrentHashMap} 中，计数更新用 {@code compute} 原子完成。
 *
 * @author sunlee
 */
@Component
public class LoginAttemptGuard {

    /** 触发锁定的连续失败次数 */
    public static final int MAX_ATTEMPTS = 5;

    /** 锁定时长（秒） */
    public static final long LOCK_SECONDS = 300L;

    /** 跟踪的登录名条目上限，超过后触发淘汰 */
    static final int MAX_TRACKED_NAMES = 5000;

    /** 闲置多久的未锁定条目可被淘汰（毫秒） */
    static final long IDLE_EVICT_MILLIS = 30 * 60 * 1000L;

    /**
     * 单个登录名的失败状态。
     *
     * @param count             当前连续失败次数
     * @param lockUntilEpochMs  锁定截止时间戳；0 表示未锁定
     * @param lastFailureEpochMs 最近一次失败时间戳（淘汰判定用）
     */
    private record Attempt(int count, long lockUntilEpochMs, long lastFailureEpochMs) {
    }

    private final ConcurrentHashMap<String, Attempt> attempts = new ConcurrentHashMap<>();

    /** 时钟；测试用包级构造器注入固定/可推进时钟，避免真实 sleep */
    private final LongSupplier clock;

    @Autowired
    public LoginAttemptGuard() {
        this(System::currentTimeMillis);
    }

    LoginAttemptGuard(LongSupplier clock) {
        this.clock = clock;
    }

    /** 计数键：trim + 小写，消除大小写变体带来的绕过 */
    static String key(String loginname) {
        return loginname == null ? "" : loginname.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean lockExpired(Attempt a, long now) {
        return a.lockUntilEpochMs() != 0L && a.lockUntilEpochMs() <= now;
    }

    /**
     * 记录一次登录失败。达到 {@link #MAX_ATTEMPTS} 时进入锁定状态。
     *
     * <p>已过期锁定的条目按「重新计数」处理（count 从 1 起），不会把历史次数累加进来。
     */
    public void recordFailure(String loginname) {
        String k = key(loginname);
        long now = clock.getAsLong();
        attempts.compute(k, (name, old) -> {
            int base = (old == null || lockExpired(old, now)) ? 0 : old.count();
            int count = base + 1;
            long lockUntil = count >= MAX_ATTEMPTS ? now + LOCK_SECONDS * 1000L : 0L;
            return new Attempt(count, lockUntil, now);
        });
        if (attempts.size() > MAX_TRACKED_NAMES) {
            evictStale(now);
        }
    }

    /** 登录成功后清零计数 */
    public void reset(String loginname) {
        attempts.remove(key(loginname));
    }

    /**
     * 剩余锁定秒数；未锁定返回 0。
     *
     * <p>锁到期时顺带移除条目，使该登录名重新获得完整的失败额度。
     */
    public long remainingLockSeconds(String loginname) {
        String k = key(loginname);
        Attempt a = attempts.get(k);
        if (a == null || a.lockUntilEpochMs() == 0L) {
            return 0L;
        }
        long remainMs = a.lockUntilEpochMs() - clock.getAsLong();
        if (remainMs <= 0) {
            // 条件删除：仅当值未变时移除，避免与并发 recordFailure 互相覆盖
            attempts.remove(k, a);
            return 0L;
        }
        return (remainMs + 999) / 1000;
    }

    /** 淘汰「闲置且未锁定」的条目；锁定中的条目一律保留 */
    private void evictStale(long now) {
        for (Iterator<Map.Entry<String, Attempt>> it = attempts.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Attempt> e = it.next();
            Attempt a = e.getValue();
            boolean idle = now - a.lastFailureEpochMs() > IDLE_EVICT_MILLIS;
            boolean unlocked = a.lockUntilEpochMs() == 0L || lockExpired(a, now);
            if (idle && unlocked) {
                it.remove();
            }
        }
    }
}
