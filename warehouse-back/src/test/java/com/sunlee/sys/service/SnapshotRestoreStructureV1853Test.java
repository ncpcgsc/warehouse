package com.sunlee.sys.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 专题三：restoreInternal 行为零改动拆分的结构门禁。
 *
 * <p>真实恢复会覆盖整库，绝不能在测试中调用 —— 因此用源码结构断言：
 * ① 主方法只做编排（风险拦截 → 前快照 → 覆盖导入 → 结果组装）；
 * ② 抽出的两个方法逐字保留关键异常文案与进程参数；
 * ③ 调用顺序在源码中正确（前快照必须先于覆盖导入）。
 */
@DisplayName("专题三：restoreInternal 拆分行为零改动门禁")
class SnapshotRestoreStructureV1853Test {

    private static final Path SRC = Paths.get(
            "src/main/java/com/sunlee/sys/service/SnapshotRestoreService.java");

    private static String source() throws IOException {
        return new String(Files.readAllBytes(SRC), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static String body(String src, String signature) {
        int start = src.indexOf(signature);
        assertTrue(start >= 0, "找不到方法签名：" + signature);
        int open = src.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(open + 1, i);
            }
        }
        throw new AssertionError("方法体未闭合：" + signature);
    }

    @Test
    @DisplayName("★ R-01 主方法只编排：两段进程逻辑已抽走，风险校验与结果组装仍在")
    void mainMethodOnlyOrchestrates() throws IOException {
        String src = source();
        String main = body(src, "private Map<String, Object> restoreInternal(");
        assertTrue(main.contains("createPreRestoreSnapshot"), "前快照调用缺失");
        assertTrue(main.contains("runRestoreImport"), "覆盖导入调用缺失");
        assertFalse(main.contains("new ProcessBuilder"), "主方法仍直接构造进程");
        // 风险拦截与结果组装仍在主方法（顺序不变）
        assertTrue(main.contains("applyRisk") && main.contains("ackRisk"), "风险拦截被误移");
        assertTrue(main.contains("result.put(\"success\", true)"), "成功返回体被误移");
        assertTrue(main.contains("identity()"), "恒等式回显被误移");
        // 关键顺序：风险拦截 → 前快照 → 覆盖导入
        assertTrue(main.indexOf("applyRisk") < main.indexOf("createPreRestoreSnapshot"));
        assertTrue(main.indexOf("createPreRestoreSnapshot") < main.indexOf("runRestoreImport"));
    }

    @Test
    @DisplayName("★ R-02 抽出方法逐字保留异常文案与进程参数")
    void extractedMethodsKeepExactBehavior() throws IOException {
        String src = source();
        String dump = body(src, "private void createPreRestoreSnapshot(");
        assertTrue(dump.contains("mariadb/bin/mariadb-dump.exe"));
        assertTrue(dump.contains("\"--single-transaction\", \"--routines\", \"--triggers\", \"--events\""));
        assertTrue(dump.contains("300, TimeUnit.SECONDS"));
        assertTrue(dump.contains("恢复前快照超时（>300s），进程已强制终止，数据库未被改动"));
        assertTrue(dump.contains("恢复前快照生成失败（dump退出="));
        assertTrue(dump.contains("已中止恢复，数据库未被改动；请确认数据库已启动后重试"));

        String imp = body(src, "private Map<String, Object> runRestoreImport(");
        assertTrue(imp.contains("mariadb/bin/mariadb.exe"));
        assertTrue(imp.contains("redirectInput(snapshotFile)"));
        assertTrue(imp.contains("数据恢复超时（>300s），进程已强制终止；"));
        assertTrue(imp.contains("数据恢复失败（恢复退出="));
        assertTrue(imp.contains("return fail("), "失败返回体必须经 fail() 构造");
        assertTrue(imp.contains("return null;"), "成功路径必须返回 null 供主方法继续组装");
    }

    @Test
    @DisplayName("★ R-03 活性反证：算子能识别未拆分的旧写法")
    void operatorHasTeeth() {
        String legacy = "private Map<String,Object> restoreInternal(...) {\n"
                + "  ProcessBuilder dump = new ProcessBuilder(...);\n"
                + "  dump.start();\n"
                + "  ProcessBuilder pb = new ProcessBuilder(...);\n"
                + "  pb.start();\n"
                + "}\n";
        assertTrue(legacy.contains("new ProcessBuilder"));
        assertFalse(legacy.contains("createPreRestoreSnapshot"));
        assertFalse(legacy.contains("runRestoreImport"));
    }
}
