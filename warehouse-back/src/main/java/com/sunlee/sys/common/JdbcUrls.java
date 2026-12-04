package com.sunlee.sys.common;

import com.sunlee.sys.exception.BusinessException;

import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JDBC 连接串解析（v1.8.48 批次 4 · Q6）。
 *
 * <p><b>此前的缺陷</b>：{@code DataPurgeService#loadDbConfig} 用正则
 * {@code jdbc:[a-z0-9]+://([^:/?]+):(\\d+)/([^?]+)} 抽 host/port/库名，要求「必须有端口、
 * 主机不含冒号」——IPv6（{@code [::1]}）、无端口（{@code //host/db}）、Unix socket 参数形态
 * 全部静默解析失败，页面展示空 host/空库名，换连接串时极易「连错了库还在猛点确认」。
 *
 * <p><b>现行策略（URI 优先 + 正则兜底 + 失败显式报错）</b>：
 * <ol>
 *   <li>剥掉 {@code jdbc:} 前缀后按 {@link URI} 解析 —— 天然覆盖 IPv6 / 无端口 / 查询串；</li>
 *   <li>URI 失败（如主机名含下划线 {@code my_host}，RFC 2396 非法但 MySQL 场景常见）
 *       退回正则兜底，正则同样支持无端口与 IPv6；</li>
 *   <li>两者皆失败 → 抛 {@link BusinessException} 显式报错，绝不静默返回空字段。</li>
 * </ol>
 *
 * <p>纯静态函数，无 Spring 依赖，可直接单测。
 */
public final class JdbcUrls {

    /** 解析结果：host / port / database（port 无端口时为空串，不臆造 3306） */
    public record Endpoint(String host, String port, String database) {
    }

    /**
     * 正则兜底：可选端口 + IPv6 方括号形态。
     * 第 1 组 = IPv6 主机（不含方括号），第 2 组 = 普通主机，第 3 组 = 端口（可空），第 4 组 = 库名。
     */
    private static final Pattern FALLBACK = Pattern.compile(
            "^jdbc:[a-z0-9]+://(?:\\[([^\\]]+)\\]|([^:/?]+))(?::(\\d+))?/([^?]+)");

    private JdbcUrls() {
    }

    /**
     * 解析 {@code jdbc:xxx://host[:port]/db[?params]} 形态的连接串。
     *
     * @param url jdbc 连接串（须以 {@code jdbc:} 开头）
     * @return host / port / database；端口缺失时 {@code port} 为空串
     * @throws BusinessException 入参为空、非 jdbc 前缀、或 URI+正则均无法解析时
     */
    public static Endpoint parse(String url) {
        if (url == null || url.isBlank()) {
            throw new BusinessException("数据库连接 URL 为空，无法解析主机/库名");
        }
        String trimmed = url.trim();
        if (!trimmed.startsWith("jdbc:")) {
            throw new BusinessException("数据库连接 URL 不是 jdbc: 前缀，无法解析主机/库名：" + clip(trimmed));
        }

        // ① URI 优先：剥掉 jdbc: 前缀（URI 不认 jdbc:mysql: 这种双冒号 scheme）
        try {
            URI u = URI.create(trimmed.substring("jdbc:".length()));
            String host = u.getHost();
            if (host != null && !host.isBlank()) {
                String db = pathToDb(u.getPath());
                if (!db.isEmpty()) {
                    return new Endpoint(stripBrackets(host), portOf(u.getPort()), db);
                }
            }
        } catch (IllegalArgumentException ignore) {
            // URISyntaxException 的超集（URI.create 抛 IAE）——落入正则兜底
        }

        // ② 正则兜底：覆盖 URI 不认的主机形态（如下划线主机名）
        Matcher m = FALLBACK.matcher(trimmed);
        if (m.find()) {
            String host = m.group(1) != null ? m.group(1) : m.group(2);
            String port = m.group(3) == null ? "" : m.group(3);
            String db = m.group(4);
            if (host != null && !host.isBlank() && db != null && !db.isBlank()) {
                return new Endpoint(stripBrackets(host), port, db);
            }
        }

        // ③ 显式报错：静默空字段正是本方法要消灭的坑
        throw new BusinessException("无法解析数据库连接 URL（URI 与正则均失败），请检查 application.yml 的 spring.datasource.url：" + clip(trimmed));
    }

    /** 仅抽取库名的便捷入口（null 入参保留 {@code "warehouse"} 历史口径）。 */
    public static String dbName(String url) {
        if (url == null) {
            return "warehouse";
        }
        return parse(url).database();
    }

    private static String pathToDb(String path) {
        if (path == null) {
            return "";
        }
        String p = path.startsWith("/") ? path.substring(1) : path;
        int slash = p.indexOf('/');
        return slash >= 0 ? p.substring(0, slash) : p;
    }

    private static String portOf(int port) {
        return port > 0 ? String.valueOf(port) : "";
    }

    /** URI.getHost() 对 IPv6 可能带方括号，统一剥掉便于展示 */
    private static String stripBrackets(String host) {
        if (host.length() >= 2 && host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static String clip(String s) {
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }
}
