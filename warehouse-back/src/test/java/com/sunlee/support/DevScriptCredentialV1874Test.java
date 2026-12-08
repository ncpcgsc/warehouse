package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.74 / P0-2：开发打包脚本不得硬编码数据库口令或回显弱口令。
 *
 * <p>{@code package-with-db.bat} 原为 {@code set "DB_PASS=123456"}，
 * {@code package.bat} 原为 {@code echo 管理员: admin / 密码: 123456}。
 * 二者虽不随交付包分发，但作为开发期脚本仍会把弱口令固化在源码中，
 * 与 v1.8.69/v1.8.71 的 fail-closed 口径不一致。
 *
 * <p>改造要求：
 * <ol>
 *   <li>{@code package-with-db.bat} 从 db.password 文件读取口令，缺失即报错退出（fail-closed）；</li>
 *   <li>{@code package.bat} 不再回显任何具体口令；</li>
 *   <li>保持 GBK 编码 + CRLF 换行（红线：改脚本必须保编码与换行）。</li>
 * </ol>
 *
 * @author sunlee
 */
@DisplayName("v1.8.74 门禁：开发打包脚本无硬编码口令")
class DevScriptCredentialV1874Test {

    private static final Path ROOT = Paths.get("..");
    private static final Charset GBK = Charset.forName("GBK");

    private static Path script(String name) {
        return ROOT.resolve(name);
    }

    private static String readBat(Path p) throws IOException {
        return new String(Files.readAllBytes(p), GBK);
    }

    @Test
    @DisplayName("GATE-01 ★ package-with-db.bat 口令从 db.password 读取且 fail-closed")
    void packageWithDbReadsPasswordFailClosed() throws IOException {
        Path p = script("package-with-db.bat");
        assertTrue(Files.exists(p), "脚本不存在：" + p.toAbsolutePath());
        String bat = readBat(p);
        // 活性：确实是目标脚本
        assertTrue(bat.contains("MARIADB_DIR") || bat.contains("mariadb"),
                "活性锚点缺失：未读到 package-with-db.bat 内容");

        assertFalse(bat.contains("DB_PASS=123456"),
                "package-with-db.bat 仍硬编码数据库口令");
        assertFalse(bat.contains("123456"),
                "package-with-db.bat 不得回显弱口令");
        assertTrue(bat.contains("db.password"),
                "package-with-db.bat 必须从 db.password 读取口令");
        assertTrue(bat.contains("if not exist"),
                "package-with-db.bat 缺少 db.password 时须 fail-closed");
    }

    @Test
    @DisplayName("GATE-02 ★ package.bat 不再回显具体口令")
    void packageBatDoesNotEchoPassword() throws IOException {
        Path p = script("package.bat");
        assertTrue(Files.exists(p), "脚本不存在：" + p.toAbsolutePath());
        String bat = readBat(p);
        assertTrue(bat.contains("管理员") || bat.contains("admin"),
                "活性锚点缺失：未读到 package.bat 内容");

        assertFalse(bat.contains("123456"), "package.bat 仍回显弱口令");
        assertFalse(bat.contains("密码:"), "package.bat 不应回显任何具体口令");
    }

    @Test
    @DisplayName("GATE-03 ★ 两个脚本保持 GBK + CRLF（改脚本不得破坏编码与换行）")
    void scriptsKeepEncodingAndLineEndings() throws IOException {
        for (String name : new String[]{"package-with-db.bat", "package.bat"}) {
            byte[] raw = Files.readAllBytes(script(name));
            String gbk = new String(raw, GBK);
            assertFalse(gbk.contains("\uFFFD"), name + " 出现解码替换字符，编码可能被破坏");
            int crlf = count(raw, "\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            int lf = count(raw, "\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals(crlf, lf, name + " 存在裸 LF（必须全 CRLF）");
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
}
