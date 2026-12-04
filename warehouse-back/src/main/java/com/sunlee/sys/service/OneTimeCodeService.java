package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 高危操作「一次性确认码」服务（v1.8.26 抽取自 {@link DataPurgeService}）。
 *
 * <p><b>为什么需要它</b>：清空数据、从快照恢复与 Excel 覆盖导入是同一量级的破坏性操作，都需要把
 * "误点一次鼠标"的成本提高到"必须主动读出页面上的 6 位码并回填"。v1.8.24 的清空功能
 * 已内置这套机制，v1.8.26 新增恢复功能时若再抄一份，就会出现两处 TTL / 位数 / 消费语义
 * 各自漂移的风险 —— 故抽成本服务，调用方共用一套实现。
 *
 * <p><b>scope 命名空间隔离（关键设计）</b>：内部键是 {@code scope + "#" + userId}，
 * 因此「清空」与「恢复」各自持有独立的一次性码。若不做隔离，使用者可以拿
 * "为清空生成的码"去执行恢复 —— 这会绕过恢复侧"先输入登录密码"的第一道闸门，
 * 使两道闸门退化成一道。
 *
 * <p><b>状态存放位置</b>：刻意放在进程内存（{@link ConcurrentHashMap}）而非数据库 ——
 * 这两个操作都属极端低频，重启应用即全部失效（安全侧是正向收益）；也不引入新表，
 * 避免"为高危操作而建表"的循环依赖。
 *
 * <p><b>消费语义</b>：
 * <ul>
 *   <li>{@link #consume} 校验通过后<b>立即摘除</b>该码，后续步骤失败也不接受同一个码
 *       —— 防重放。这样即使恢复过程在中途失败，操作者必须重新走一遍密码闸门；</li>
 *   <li>同一用户重复 {@link #issue} 会<b>覆盖旧码</b>，保证任一时刻至多一个有效码；</li>
 *   <li>过期条目在被访问时惰性清除，并顺带做一次同 scope 的过期清扫，防止内存长期驻留。</li>
 * </ul>
 */
@Service
@Slf4j
public class OneTimeCodeService {

    /** 确认码有效期（秒）：超时需重新走「输入登录密码」流程 */
    public static final int CODE_TTL_SECONDS = 600;

    /** 确认码位数 */
    private static final int CODE_DIGITS = 6;
    private static final int CODE_BOUND = 1_000_000;

    private static final SecureRandom RANDOM = new SecureRandom();

    /** 业务域标识 */
    public static final String SCOPE_PURGE = "purge";
    public static final String SCOPE_RESTORE = "restore";
    public static final String SCOPE_IMPORT = "import";

    /** 一次性确认码：{@code scope#userId} → (码, 过期时间戳) */
    private final ConcurrentHashMap<String, CodeEntry> codes = new ConcurrentHashMap<>();

    /** 确认码条目 */
    private static final class CodeEntry {
        final String code;
        final long expireAt;

        CodeEntry(String code, long expireAt) {
            this.code = code;
            this.expireAt = expireAt;
        }
    }

    /**
     * 生成并覆盖式登记一次性确认码。
     *
     * @param scope  业务域，取值 {@link #SCOPE_PURGE} / {@link #SCOPE_RESTORE} / {@link #SCOPE_IMPORT}
     * @param userId 当前登录用户 id
     * @return 6 位数字确认码（页面公开展示，由操作者回填）
     */
    public String issue(String scope, Integer userId) {
        String code = String.format("%0" + CODE_DIGITS + "d", RANDOM.nextInt(CODE_BOUND));
        codes.put(key(scope, userId), new CodeEntry(code, System.currentTimeMillis() + CODE_TTL_SECONDS * 1000L));
        sweepExpired(scope);
        log.info("[确认码] 已生成 scope={} userId={} ttl={}s", scope, userId, CODE_TTL_SECONDS);
        return code;
    }

    /**
     * 校验并一次性消费确认码。<b>不通过即抛 {@link BusinessException}</b>，消息可直接展示给用户。
     *
     * <p>校验顺序：未生成/已失效 → 已过期 → 不匹配。三者分开提示，避免"确认码不对"
     * 这种笼统措辞让操作者反复重试同一个已过期的码。
     *
     * @param scope   业务域（必须与 {@link #issue} 时一致，否则视为未生成）
     * @param userId  当前登录用户 id
     * @param rawCode 操作者回填的确认码
     */
    public void consume(String scope, Integer userId, String rawCode) {
        String k = key(scope, userId);
        CodeEntry entry = codes.get(k);
        if (entry == null) {
            throw new BusinessException("确认码尚未生成或已失效，请重新执行「输入登录密码」步骤");
        }
        if (System.currentTimeMillis() > entry.expireAt) {
            // 条件删除：只摘除本次读到的那个过期条目，不误删并发 issue 刚写入的新码
            codes.remove(k, entry);
            throw new BusinessException("确认码已过期（有效期 " + CODE_TTL_SECONDS / 60
                    + " 分钟），请重新执行「输入登录密码」步骤");
        }
        // 空输入单独提示：与"码填错了"区分开，避免操作者反复核对一个根本没填的输入框
        if (rawCode == null || rawCode.trim().isEmpty()) {
            throw new BusinessException("请输入页面展示的 " + CODE_DIGITS + " 位确认码");
        }
        if (!rawCode.trim().equals(entry.code)) {
            log.warn("[确认码] 不匹配 scope={} userId={}", scope, userId);
            throw new BusinessException("确认码不正确，请仔细核对页面展示的 " + CODE_DIGITS + " 位数字");
        }
        // v1.8.51 / CON-07：条件删除实现「原子消费」。
        // 原实现是 get → 校验 → 无条件 remove(k) 的 check-then-act 序列：
        // ConcurrentHashMap 的单操作虽原子，复合序列不是；两个并发请求可同时读到同一
        // CodeEntry 并双双通过校验，清空 / 恢复 / 覆盖导入就会各被执行两次且都返回成功。
        // remove(k, entry) 是 CAS：只有一个线程能摘除成功，其余必须重新走密码闸门。
        if (!codes.remove(k, entry)) {
            log.warn("[确认码] 并发消费冲突 scope={} userId={}", scope, userId);
            throw new BusinessException("确认码已被并发消费，请重新执行「输入登录密码」步骤");
        }
    }

    /** 是否存在该用户在该 scope 下的有效码（供前端展示"还需重新验证"状态，不泄露码值） */
    public boolean hasValidCode(String scope, Integer userId) {
        CodeEntry entry = codes.get(key(scope, userId));
        return entry != null && System.currentTimeMillis() <= entry.expireAt;
    }

    /** 组合键：scope 与 userId 之间用 '#' 分隔（userId 是数字，不会出现该字符，无歧义） */
    private String key(String scope, Integer userId) {
        return scope + "#" + userId;
    }

    /**
     * 惰性清扫同一 scope 下的过期条目。
     *
     * <p>仅在 {@link #issue} 时触发，成本是 O(当前 scope 的条目数) —— 实际最多是"同时在操作
     * 该功能的人数"，通常为 1，不会成为负担；换来的好处是无需引入定时任务
     * （定时任务会因为一次都没用过的高危功能而常驻）。
     */
    private void sweepExpired(String scope) {
        long now = System.currentTimeMillis();
        String prefix = scope + "#";
        codes.entrySet().removeIf(e -> e.getKey().startsWith(prefix) && now > e.getValue().expireAt);
    }
}
