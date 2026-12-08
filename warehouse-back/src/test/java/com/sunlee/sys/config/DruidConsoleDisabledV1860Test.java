package com.sunlee.sys.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * v1.8.60 / SEC-01：Druid 监控页关闭 + 外部覆盖配置进入交付面 的防回归门禁。
 *
 * <p><b>背景（2026-12-04 第三轮审查实测）</b>：仓库根的外部 {@code application.yml}
 * （关闭 Druid 监控页 / 关闭 SQL 控制台日志 / 初始连接 5）<b>从未进入任何交付面</b> ——
 * 现场 {@code D:\Dwarehouse} 无该文件、v1.8.59 安装包（409 条目）无该文件、NAS Docker 包无该文件。
 * 现场 jar 内生效的是 {@code stat-view-servlet.enabled: true} + {@code login-password} 默认
 * {@code changeme} + {@code allow} 含 {@code 192.168.0.0/16}，即局域网任意主机可凭
 * {@code admin/changeme} 打开控制台查看全部 SQL 文本与 Session。
 *
 * <p><b>为什么 {@code ADMIN_ONLY_PREFIXES} 的 {@code /druid} 挡不住</b>：Druid StatViewServlet
 * 由 druid-spring-boot-starter 以 {@code ServletRegistrationBean} 注册，属 Servlet 注册，
 * <b>不经过 DispatcherServlet</b>，MVC 拦截器（Sa-Token 的 HandlerInterceptor）对其完全无效 ——
 * 与 v1.8.52 已实测的 actuator 同因。全项目只有 {@code TraceIdFilter} 一个 Filter。
 * 因此唯一可靠的关闭手段是 {@code enabled: false}（Servlet 不注册）。
 *
 * <p><b>本测试的三条约束</b>：
 * <ol>
 *   <li>内置 yml 与三个交付面配置都必须关闭；</li>
 *   <li>解析必须<b>跳过注释行</b>——修复时在 {@code stat-view-servlet} 上方写了大段说明，
 *       其中<b>字面包含</b> {@code enabled: true} 与 {@code changeme}，朴素的
 *       {@code contains("enabled: true")} 会假失败；</li>
 *   <li>{@code /druid} 的 admin-only 登记<b>不得删除</b>（纵深，且将来若显式启用仍需保留）。</li>
 * </ol>
 */
class DruidConsoleDisabledV1860Test {

    /** 内置 yml（打进 jar 的那一份），从 classpath 读，避免依赖工作目录。 */
    private static final String BUILTIN = "application.yml";

    private static String readClasspath(String name) {
        try (var in = DruidConsoleDisabledV1860Test.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                fail("classpath 资源缺失：" + name + "（说明测试没跑在预期的模块里）");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取 classpath 资源失败：" + name, e);
        }
    }

    private static String readFile(Path p) {
        assertTrue(Files.isRegularFile(p), "文件不存在：" + p);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(p);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败：" + p, e);
        }
        // 仓库里的 .bat / .py 是历史遗留的 GBK 编码（含中文注释），直接按 UTF-8 解码会抛
        // MalformedInputException。先严格试 UTF-8，失败回落 GBK，两条路径都能读到真实内容。
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException notUtf8) {
            return new String(bytes, java.nio.charset.Charset.forName("GBK"));
        }
    }

    /** 定位仓库根：自 user.dir 逐级向上，直到同时存在 start.bat 与 warehouse-back。 */
    private static Path repoRoot() {
        Path cur = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++) {
            if (Files.isRegularFile(cur.resolve("start.bat"))
                    && Files.isDirectory(cur.resolve("warehouse-back"))) {
                return cur;
            }
            cur = cur.getParent();
        }
        fail("未定位到仓库根（需同时含 start.bat 与 warehouse-back），user.dir="
                + System.getProperty("user.dir"));
        return null;
    }

    /**
     * 取 {@code stat-view-servlet:} 块内第一个「非注释、非空」行的键值。
     *
     * <p>只认以 {@code #} 开头的注释；行内 {@code #} 之后的内容视为行尾注释一并去掉。
     * 缩进不做强约束（Druid 该块在 yml 里被放在 {@code #监控配置} 注释之下，缩进较深）。
     */
    private static String firstKeyValue(String yml, String blockKey) {
        String[] lines = yml.split("\\r?\\n");
        int idx = -1;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.startsWith("#")) {
                continue;
            }
            if (t.equals(blockKey + ":") || t.startsWith(blockKey + ":")) {
                idx = i;
                break;
            }
        }
        assertTrue(idx >= 0, "yml 中未找到配置块：" + blockKey);
        for (int i = idx + 1; i < lines.length; i++) {
            String raw = lines[i];
            String t = raw.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            int hash = t.indexOf('#');
            if (hash >= 0) {
                t = t.substring(0, hash).trim();
            }
            if (t.endsWith(":")) {
                // 进入下一个子块，说明本块没有任何有效键
                break;
            }
            return t;
        }
        fail("配置块 " + blockKey + " 内没有任何有效键");
        return null;
    }

    // ---------------- 1. jar 内置配置 ----------------

    @Test
    void builtinYmlDisablesStatViewServlet() {
        String yml = readClasspath(BUILTIN);
        // 活性锚点：确认读到的确实是本项目的 application.yml
        assertTrue(yml.contains("sa-token:"), "活性锚点缺失：classpath application.yml 不是预期文件");
        assertTrue(yml.contains("stat-view-servlet:"), "内置 yml 丢失 stat-view-servlet 配置块");

        String kv = firstKeyValue(yml, "stat-view-servlet");
        assertTrue(kv.startsWith("enabled:"), "stat-view-servlet 的首个键应为 enabled，实际：" + kv);
        assertTrue(kv.replace(" ", "").equals("enabled:false"),
                "内置 yml 必须 stat-view-servlet.enabled=false（Servlet 注册绕过 MVC 拦截器，"
                        + "只能靠 enabled=false 关闭），实际：" + kv);
    }

    @Test
    void builtinYmlStillKeepsDruidAdminOnlyRegistration() {
        // 纵深：关闭监控页的同时，不得把 /druid 的 admin-only 登记删掉
        // （将来若有人显式 enabled=true 打开，仍应只有超管可达——尽管对 Servlet 注册无效）。
        String sa = readFile(repoRoot().resolve(
                "warehouse-back/src/main/java/com/sunlee/sys/config/SaTokenConfigure.java"));
        String runner = readFile(repoRoot().resolve(
                "warehouse-back/src/main/java/com/sunlee/sys/config/RbacCoverageRunner.java"));
        assertTrue(sa.contains("\"/druid\""), "SaTokenConfigure 的 ADMIN_ONLY_PREFIXES 丢失 /druid 登记");
        assertTrue(runner.contains("\"/druid\""), "RbacCoverageRunner 的 ADMIN_ONLY_PATHS 丢失 /druid 登记");
    }

    // ---------------- 2. 三个交付面的外部配置 ----------------

    @Test
    void externalYmlInEveryDeliverySurfaceDisablesStatViewServlet() {
        Path root = repoRoot();
        Path[] surfaces = {
                root.resolve("application.yml"),                                  // 仓库根（打包源）
                root.resolve("deploy/nas-docker/app/application.yml"),            // NAS Docker 镜像内
        };
        for (Path p : surfaces) {
            String yml = readFile(p);
            assertTrue(yml.contains("stat-view-servlet:"), p + " 丢失 stat-view-servlet 配置块");
            String kv = firstKeyValue(yml, "stat-view-servlet");
            assertTrue(kv.replace(" ", "").equals("enabled:false"),
                    p + " 必须 stat-view-servlet.enabled=false，实际：" + kv);
        }
        // 仓库根与容器内副本必须逐字节一致，避免两处漂移
        try {
            assertTrue(java.util.Arrays.equals(
                            Files.readAllBytes(surfaces[0]), Files.readAllBytes(surfaces[1])),
                    "仓库根 application.yml 与 deploy/nas-docker/app/application.yml 内容不一致（存在漂移风险）");
        } catch (IOException e) {
            throw new IllegalStateException("读取外部 yml 失败", e);
        }
    }

    @Test
    void startBatPinsWorkdirAndDisablesStatViewServlet() {
        String bat = readFile(repoRoot().resolve("start.bat"));
        assertTrue(bat.contains("cd /d \"%PROJECT_DIR%\""),
                "start.bat 必须把工作目录固定到安装目录，否则外部 application.yml 不会被 Spring Boot 拾取");
        assertTrue(bat.contains("--spring.datasource.druid.stat-view-servlet.enabled=false"),
                "start.bat 缺少命令行显式关闭 Druid 监控页（第三重保险，防旧 jar + 新脚本 / 外部 yml 被删）");
    }

    @Test
    void dockerfileCopiesExternalYmlAndComposeDisablesStatViewServlet() {
        Path root = repoRoot().resolve("deploy/nas-docker");
        String dockerfile = readFile(root.resolve("Dockerfile"));
        String compose = readFile(root.resolve("docker-compose.yml"));

        assertTrue(dockerfile.contains("COPY app/application.yml /app/application.yml"),
                "Dockerfile 未把外部 application.yml 复制进镜像（WORKDIR=/app 即 Spring Boot 的外部配置目录）");
        assertTrue(compose.contains("SPRING_DATASOURCE_DRUID_STAT_VIEW_SERVLET_ENABLED"),
                "docker-compose.yml 缺少显式关闭 Druid 监控页的环境变量");
        assertTrue(compose.contains("SPRING_DATASOURCE_DRUID_STAT_VIEW_SERVLET_ENABLED: \"false\""),
                "docker-compose.yml 的 SPRING_DATASOURCE_DRUID_STAT_VIEW_SERVLET_ENABLED 必须为 \"false\"");
    }

    @Test
    void packagingScriptShipsExternalYml() {
        Path root = repoRoot();
        // v1.8.74 / P2-2：旧打包脚本已归档到 archive/build-scripts/（保留最近 2 版在根）
        String pkg = readFile(root.resolve("archive/build-scripts/package_v1860.py"));
        assertTrue(pkg.contains("'application.yml'"),
                "package_v1860.py 的 ENTRIES 未包含 application.yml —— 外部配置仍不会进入安装包");
        // 反向：不得被排除集抵消
        assertFalse(pkg.contains("EXCLUDE_FILE_NAMES = {\n    'application.yml'"),
                "application.yml 被 EXCLUDE_FILE_NAMES 排除，等于没进包");
        // 活性：确认读到的确实是 v1.8.60 脚本
        assertTrue(pkg.contains("warehouse-1.8.60.jar"), "活性锚点缺失：package_v1860.py 不是预期脚本");
    }
}
