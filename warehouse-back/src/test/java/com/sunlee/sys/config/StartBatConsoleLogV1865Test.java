package com.sunlee.sys.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * v1.8.65 / OBS-01b：start.bat 必须把 javaw 的 stdout/stderr 落盘。
 *
 * <p>背景：v1.8.64 给 application.yml 加了 {@code logging.file.name}，但那只能覆盖
 * logback 初始化<b>之后</b>的日志。javaw 无控制台，JVM 极早期错误（参数非法、jar 损坏、
 * 类加载失败）在 logback 起来之前全部丢失。本门禁锁住「用 cmd /c 包一层做重定向、
 * 路径用相对路径以避开引号嵌套与安装目录空格、先建 logs 目录」三件事。
 *
 * <p>★先剥 {@code rem} 注释行再判定（红线 80/89）：修复说明里本身包含
 * {@code logs\console.log} 与 {@code cmd.exe} 字面量，全文匹配会自指而恒真。
 */
class StartBatConsoleLogV1865Test {

    private static Path repoRoot() {
        Path cur = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++) {
            if (Files.isRegularFile(cur.resolve("start.bat"))
                    && Files.isDirectory(cur.resolve("warehouse-back"))) {
                return cur;
            }
            cur = cur.getParent();
        }
        fail("未定位到仓库根，user.dir=" + System.getProperty("user.dir"));
        return null;
    }

    private static byte[] bytes(Path p) {
        assertTrue(Files.isRegularFile(p), "文件不存在：" + p);
        try {
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败：" + p, e);
        }
    }

    /** 仓库 .bat 按 GBK + 纯 CRLF + 无 BOM 保存，改造不得破坏该约定。 */
    private static String decodeBat(byte[] raw) {
        assertFalse(raw.length >= 3 && (raw[0] & 0xFF) == 0xEF
                && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF, ".bat 不得带 UTF-8 BOM");
        int lf = 0;
        int crlf = 0;
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '\n') {
                lf++;
                if (i > 0 && raw[i - 1] == '\r') {
                    crlf++;
                }
            }
        }
        assertTrue(lf > 0 && lf == crlf, ".bat 必须是纯 CRLF（LF=" + lf + " / CRLF=" + crlf + "）");
        return new String(raw, Charset.forName("GBK"));
    }

    /** 剥掉 rem / :: 注释行与空行，只留可执行语句。 */
    private static List<String> executableLines(String bat) {
        return Arrays.stream(bat.split("\\r?\\n"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .filter(s -> !s.startsWith("rem "))
                .filter(s -> !s.equals("rem"))
                .filter(s -> !s.startsWith("::"))
                .collect(Collectors.toList());
    }

    @Test
    @DisplayName("启动行用 cmd /c 把 javaw 输出重定向到 logs\\console.log")
    void launchLineRedirectsConsoleOutput() {
        List<String> lines = executableLines(decodeBat(bytes(repoRoot().resolve("start.bat"))));

        List<String> launch = lines.stream()
                .filter(s -> s.startsWith("start "))
                .filter(s -> s.contains("javaw.exe"))
                .collect(Collectors.toList());
        assertEquals(1, launch.size(), "应且仅应有一条 javaw 启动行，实际：" + launch);
        String line = launch.get(0);

        assertTrue(line.contains("%COMSPEC% /c \""),
                "必须用 cmd /c 包一层才能重定向 javaw 的 stdout/stderr：" + line);
        assertTrue(line.endsWith("2>&1\""),
                "重定向必须以 2>&1 收尾且引号闭合：" + line);
        assertTrue(line.contains("> logs\\console.log 2>&1\""),
                "stdout/stderr 必须落盘到 logs\\console.log：" + line);

        // 相对路径：脚本已 cd /d 到安装目录，避免引号嵌套与「Program Files」空格问题
        assertTrue(line.contains("\"jre\\bin\\javaw.exe"), "javaw 应走相对路径：" + line);
        assertTrue(line.contains("-jar warehouse.jar"), "jar 应走相对路径：" + line);

        // 反向断言：不得退回 javaw 直启（无重定向）或绝对 %JAVA_HOME% 路径
        assertFalse(line.contains("%JAVA_HOME%\\bin\\javaw.exe"),
                "不得退回绝对路径直启——该形态无法重定向早期错误：" + line);
        assertEquals(1, lines.stream().filter(s -> s.contains("logs\\console.log")).count(),
                "可执行语句中 logs\\console.log 只能出现在启动行的重定向里");
    }

    @Test
    @DisplayName("启动前创建 logs 目录且三方脚本逐字节一致")
    void logsDirCreatedAndThreeSurfacesInSync() {
        Path root = repoRoot();
        List<String> lines = executableLines(decodeBat(bytes(root.resolve("start.bat"))));
        assertTrue(lines.contains("if not exist \"logs\" mkdir \"logs\""),
                "重定向前必须先建 logs 目录，否则 cmd 会报「系统找不到指定的路径」");

        byte[] repo = bytes(root.resolve("start.bat"));
        byte[] dist = bytes(root.resolve("dist-package/start.bat"));
        byte[] site = bytes(Paths.get("D:\\Dwarehouse\\start.bat"));
        assertTrue(Arrays.equals(repo, dist), "dist-package/start.bat 是打包回退源，必须与仓库根逐字节一致");
        assertTrue(Arrays.equals(repo, site), "现场 start.bat 与仓库根不一致（三方漂移）");
    }
}
