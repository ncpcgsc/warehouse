package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.69 / P1-3 + P1-4：凭证不随交付物分发 + 公告存储型 XSS 收敛。
 *
 * <p><b>P1-3</b>：jar 内 {@code application.yml} 原为 {@code password: ${DB_PASSWORD:123456}}，
 * Druid 控制台凭据为 {@code admin/changeme}；安装包 6 个 .bat 与根 {@code docker-compose.yml}
 * 同样写死弱口令。jar/安装包一旦泄露即等于生产凭证泄露，且「忘记设环境变量」会<b>静默</b>
 * 使用弱口令。现改为无默认值（缺失即启动失败）+ 脚本从环境变量 / {@code db.password} 取值。
 *
 * <p><b>P1-4</b>：公告详情用 {@code v-html} 渲染，具备公告编辑权限的账号可注入脚本，
 * 所有查看者在同源下执行（可窃取 satoken Cookie、配合 GET 写接口伪造写操作）。
 * 现改为纯文本渲染 + {@code pre-wrap} 保留换行。
 *
 * <p><b>防恒真（红线 73/75/89）</b>：每条负向断言都配活性断言 —— 先证明扫描确实读到了文件、
 * 且命中已知存在的锚点，否则「0 命中」可能只是路径写错造成的假通过。
 *
 * @author sunlee
 */
@DisplayName("v1.8.69 门禁：凭证不随交付物分发 + 公告 XSS 收敛")
class CredentialAndXssHardeningV1869Test {

    private static final Path PROJECT_ROOT = Paths.get("..");
    private static final Path MAIN_RES = Paths.get("src/main/resources");
    private static final Path APP_YML = MAIN_RES.resolve("application.yml");
    private static final Path FRONT_SRC = PROJECT_ROOT.resolve("warehouse-front/src");

    /** 交付面脚本（仓库根 + dist-package 两份必须同步） */
    private static final List<String> SCRIPTS = List.of(
            "start.bat", "setup.bat", "backup.bat", "backup-on-exit.bat", "update.bat", "stop.bat");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /**
     * 剥离 YAML 注释（红线 80/89：负向断言前必须先剥注释，否则注释里的历史写法会被当成真实配置）。
     * 只剥「整行注释」与「值后的  # 注释」，不碰引号内的 #。
     */
    private static String stripYamlComments(String yml) {
        StringBuilder sb = new StringBuilder();
        for (String line : yml.split("\n", -1)) {
            String t = line;
            int hash = t.indexOf(" #");
            if (hash >= 0) {
                t = t.substring(0, hash);
            }
            if (t.trim().startsWith("#")) {
                t = "";
            }
            sb.append(t).append('\n');
        }
        return sb.toString();
    }

    /** 剥离 .vue 的模板注释与块注释，避免注释里的历史写法（如 "原为 v-html=..."）造成误报。 */
    private static String stripVueComments(String src) {
        return src.replaceAll("(?s)<!--.*?-->", "").replaceAll("(?s)/\\*.*?\\*/", "");
    }

    /** .bat 是 GBK + CRLF（红线：改脚本必须保编码与换行） */
    private static String readBat(Path p) throws IOException {
        return new String(Files.readAllBytes(p), java.nio.charset.Charset.forName("GBK"));
    }

    // ===================== P1-3：jar 内配置 =====================

    @Test
    @DisplayName("GATE-01 ★ 数据库口令无默认值（缺失即启动失败），且不内置任何弱口令")
    void dbPasswordHasNoDefault() throws IOException {
        String raw = read(APP_YML);
        // 活性：确实读到了 jar 内配置
        assertTrue(raw.contains("spring:"), "未读到 application.yml 内容");
        assertTrue(raw.contains("datasource:"), "未找到数据源配置");

        String yml = stripYamlComments(raw);
        assertTrue(yml.contains("password: ${DB_PASSWORD}"),
                "数据库口令必须无默认值（fail-closed），当前配置仍带回退值");
        assertFalse(yml.contains("${DB_PASSWORD:"), "口令占位符不得带默认值");
        assertFalse(yml.contains("123456"), "jar 内不得出现弱口令字面量");
        assertFalse(yml.contains("changeme"), "jar 内不得出现 Druid 弱口令字面量");
    }

    @Test
    @DisplayName("GATE-02 ★ Druid 控制台默认关闭且不再内置 admin/changeme 凭据")
    void druidConsoleHasNoWeakCredentials() throws IOException {
        String yml = stripYamlComments(read(APP_YML));

        assertTrue(yml.contains("stat-view-servlet:"), "未找到 Druid 控制台配置段");
        assertTrue(yml.contains("enabled: false"), "Druid 控制台必须默认关闭");
        assertFalse(yml.contains("${DRUID_USER:admin}"), "不得内置默认控制台账号");
        assertFalse(yml.contains("${DRUID_PASSWORD:changeme}"), "不得内置默认控制台口令");
    }

    // ===================== P1-3：交付面脚本 =====================

    @Test
    @DisplayName("GATE-03 ★ 6 个交付脚本（根 + dist-package）均无硬编码口令，且 fail-closed")
    void scriptsResolvePasswordFailClosed() throws IOException {
        for (String dir : new String[]{".", "dist-package"}) {
            for (String name : SCRIPTS) {
                Path p = PROJECT_ROOT.resolve(dir).resolve(name);
                assertTrue(Files.exists(p), "脚本不存在：" + p.toAbsolutePath());
                String bat = readBat(p);

                assertFalse(bat.contains("123456"),
                        dir + "/" + name + " 仍硬编码数据库口令");
                assertTrue(bat.contains("db.password"),
                        dir + "/" + name + " 必须支持从 db.password 读取口令");
                assertTrue(bat.contains("if not defined DB_PASSWORD"),
                        dir + "/" + name + " 必须 fail-closed：缺少口令即报错退出");
                assertTrue(bat.contains("exit /b 1"),
                        dir + "/" + name + " 缺少口令时必须以非零码退出");
                assertTrue(bat.contains("set \"DB_PASS=%DB_PASSWORD%\""),
                        dir + "/" + name + " 必须把解析到的口令赋给 DB_PASS");
            }
        }
    }

    @Test
    @DisplayName("GATE-04 ★ 交付脚本保持 GBK + CRLF（改脚本不得破坏编码与换行）")
    void scriptsKeepEncodingAndLineEndings() throws IOException {
        for (String dir : new String[]{".", "dist-package"}) {
            for (String name : SCRIPTS) {
                Path p = PROJECT_ROOT.resolve(dir).resolve(name);
                byte[] raw = Files.readAllBytes(p);
                // GBK 可解码（UTF-8 解码会抛或产生替换字符）
                String gbk = new String(raw, java.nio.charset.Charset.forName("GBK"));
                assertFalse(gbk.contains("\uFFFD"),
                        dir + "/" + name + " 出现解码替换字符，编码可能被破坏");
                assertTrue(gbk.contains("备品备件") || gbk.contains("数据库"),
                        dir + "/" + name + " 中文内容异常，编码可能被破坏");
                int crlf = count(raw, "\r\n".getBytes(StandardCharsets.US_ASCII));
                int lf = count(raw, "\n".getBytes(StandardCharsets.US_ASCII));
                assertEquals(crlf, lf, dir + "/" + name + " 存在裸 LF（必须全 CRLF）");
            }
        }
    }

    private static int count(byte[] data, byte[] needle) {
        int n = 0;
        for (int i = 0; i + needle.length <= data.length; i++) {
            boolean hit = true;
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) {
                    hit = false;
                    break;
                }
            }
            if (hit) {
                n++;
            }
        }
        return n;
    }

    @Test
    @DisplayName("GATE-05 ★ 根 docker-compose 不再内置口令，且用必填占位符")
    void composeHasNoHardcodedPassword() throws IOException {
        String yml = read(PROJECT_ROOT.resolve("docker-compose.yml"));

        assertTrue(yml.contains("DB_PASSWORD: ${DB_PASSWORD:?"), "应用口令必须用必填占位符");
        assertTrue(yml.contains("MYSQL_ROOT_PASSWORD: ${MYSQL_ROOT_PASSWORD:?"),
                "数据库 root 口令必须用必填占位符");
        assertFalse(yml.contains("123456"), "编排文件不得内置弱口令");
    }

    @Test
    @DisplayName("GATE-06 ★ NAS 编排显式注入口令（去掉 jar 默认值不会破坏容器部署）")
    void nasComposeInjectsPasswordExplicitly() throws IOException {
        String yml = read(PROJECT_ROOT.resolve("deploy/nas-docker/docker-compose.yml"));

        // 活性：确实是 NAS 那份编排
        assertTrue(yml.contains("mariadb:12.2.2"), "未读到 NAS 编排");
        assertTrue(yml.contains("SPRING_DATASOURCE_DRUID_PASSWORD:"),
                "NAS 必须显式注入数据源口令，否则 jar 去掉默认值后容器起不来");
        assertFalse(yml.contains("123456"), "NAS 编排不得内置弱口令");
    }

    // ===================== P1-4：公告 XSS =====================

    @Test
    @DisplayName("GATE-07 ★ 前端全量无 v-html（公告详情改为纯文本渲染）")
    void frontHasNoVHtml() throws IOException {
        assertTrue(Files.isDirectory(FRONT_SRC), "前端源码目录不存在：" + FRONT_SRC.toAbsolutePath());

        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.walk(FRONT_SRC)) {
            files = s.filter(p -> p.toString().endsWith(".vue") || p.toString().endsWith(".ts"))
                    .collect(Collectors.toList());
        }
        // 活性：确实扫到了文件
        assertTrue(files.size() >= 50, "前端文件数异常偏少：" + files.size());

        Path notice = FRONT_SRC.resolve("views/system/notice/index.vue");
        assertTrue(Files.exists(notice), "公告页面不存在：" + notice);
        String noticeSrc = read(notice);
        assertTrue(noticeSrc.contains("notice-view-content"),
                "活性锚点缺失：公告详情容器不见了，扫描对象可能已变");

        List<String> offenders = new ArrayList<>();
        for (Path p : files) {
            if (stripVueComments(read(p)).contains("v-html")) {
                offenders.add(FRONT_SRC.relativize(p).toString());
            }
        }
        assertEquals(List.of(), offenders, "前端不得使用 v-html（存储型 XSS）→ " + offenders);

        // 纯文本渲染必须保留换行，否则等于「去掉富文本就丢格式」
        assertTrue(noticeSrc.contains("white-space: pre-wrap"),
                "公告正文必须用 pre-wrap 保留换行");
        assertTrue(noticeSrc.contains("{{ viewNotice.content }}"),
                "公告正文必须用插值（纯文本）渲染");
    }
}
