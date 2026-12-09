package com.sunlee.bus.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.75 / P2-2：导入上限校验与「导入已撤销」文案收敛。
 *
 * <p>背景：入库端已委托 {@link ImportParseTemplate}，出库端仍在 Controller 内裸写
 * 行数/月份上限判断与回滚前缀（业务异常 + 系统异常各一处），两端口径靠人工保持一致。
 * 本轮把出库端收敛到同一模板，**响应结构保持不变**（出库仍用
 * {@code ExcelUtils.buildImportResult}，不引入 purged/months 字段差异）。
 *
 * <p>断言分三组：① 文案逐字等价（历史口径不得漂移）；② 上限边界（等于上限放行、
 * 超出一行拒绝）；③ 静态门禁（两个 Controller 不得再裸写这些文案，防回退）。
 */
@DisplayName("P2-2 导入上限与回滚文案收敛")
class ImportGuardV1875Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static String read(String rel) throws IOException {
        return Files.readString(MAIN_JAVA.resolve(rel), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 剥注释（不屏蔽字符串：本测试要检测的正是字符串字面量内容）。 */
    private static String stripComments(String src) {
        // 先把字符串字面量占位，避免字面量里的 // 被误当注释
        StringBuilder sb = new StringBuilder();
        boolean inStr = false;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '"' && (i == 0 || src.charAt(i - 1) != '\\')) {
                inStr = !inStr;
                sb.append(c);
            } else if (!inStr && c == '/' && i + 1 < src.length() && src.charAt(i + 1) == '/') {
                while (i < src.length() && src.charAt(i) != '\n') {
                    i++;
                }
                sb.append('\n');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ── ① 文案逐字等价 ─────────────────────────────────────────────────

    @Test
    @DisplayName("★ P2-2-01 rollbackMessage 逐字保持历史口径")
    void rollbackMessageKeepsLegacyText() {
        assertEquals("导入已撤销（历史数据未发生变更）：", ImportParseTemplate.ROLLBACK_PREFIX);
        assertEquals("导入已撤销（历史数据未发生变更）：月份格式非法",
                ImportParseTemplate.rollbackMessage("月份格式非法"));
        assertEquals("导入已撤销（历史数据未发生变更）：系统繁忙，请稍后重试",
                ImportParseTemplate.rollbackMessage("系统繁忙，请稍后重试"));
    }

    // ── ② 上限边界 ─────────────────────────────────────────────────────

    @Test
    @DisplayName("★ P2-2-02 行数上限：等于上限放行，超出一行拒绝且文案逐字一致")
    void rowLimitBoundary() {
        int max = ImportBatchSupport.MAX_TOTAL_ROWS;
        assertNull(ImportParseTemplate.checkRowLimit(max), "等于上限应放行");
        assertNull(ImportParseTemplate.checkRowLimit(0), "空批应放行");

        String msg = ImportParseTemplate.checkRowLimit(max + 1);
        assertEquals("本次导入 " + (max + 1) + " 行，超过单次上限 " + max
                + " 行，请拆分文件后分次导入（未清空任何数据）", msg);
    }

    @Test
    @DisplayName("★ P2-2-03 月份上限：等于上限放行，超出一个拒绝且文案逐字一致")
    void monthLimitBoundary() {
        int max = BizMonthUtils.MAX_PURGE_MONTHS;
        assertNull(ImportParseTemplate.checkMonthLimit(months(max)), "等于上限应放行");

        String msg = ImportParseTemplate.checkMonthLimit(months(max + 1));
        assertTrue(msg.startsWith("本次导入涉及 " + (max + 1) + " 个月份（"), msg);
        assertTrue(msg.endsWith("），超过单次上限 " + max + " 个，请确认月份列格式后分次导入（未清空任何数据）"), msg);
    }

    private static Set<String> months(int n) {
        Set<String> s = new LinkedHashSet<>();
        for (int i = 1; i <= n; i++) {
            s.add(String.format("2026%02d", i));
        }
        return s;
    }

    // ── ③ 静态门禁：防回退 ─────────────────────────────────────────────

    @Test
    @DisplayName("★ P2-2-04 两个 Controller 不得再裸写上限文案与回滚前缀")
    void controllersNoLongerHardcodeMessages() throws IOException {
        String[] files = {
                "com/sunlee/bus/controller/InportController.java",
                "com/sunlee/bus/controller/OutboundController.java",
        };
        for (String f : files) {
            String code = stripComments(read(f));
            assertFalse(code.contains("errors.add(0, \"导入已撤销"),
                    f + " 回滚文案须走 ImportParseTemplate.rollbackMessage");
            assertFalse(code.contains("超过单次上限"),
                    f + " 上限文案须走 ImportParseTemplate.checkRowLimit/checkMonthLimit");
            assertFalse(code.contains("请确认月份列格式后分次导入"),
                    f + " 月份上限文案须走模板");
        }
    }

    @Test
    @DisplayName("★ P2-2-05 出库端必须调用模板校验（防止收敛后被改回裸写）")
    void outboundUsesTemplateGuards() throws IOException {
        String code = stripComments(read("com/sunlee/bus/controller/OutboundController.java"));
        assertTrue(code.contains("ImportParseTemplate.checkRowLimit("), "出库端须调用 checkRowLimit");
        assertTrue(code.contains("ImportParseTemplate.checkMonthLimit("), "出库端须调用 checkMonthLimit");
        assertTrue(code.contains("ImportParseTemplate.rollbackMessage("), "出库端须调用 rollbackMessage");
    }

    @Test
    @DisplayName("★ P2-2-06 入库端必须调用模板回滚文案")
    void inportUsesTemplateRollback() throws IOException {
        String code = stripComments(read("com/sunlee/bus/controller/InportController.java"));
        assertTrue(code.contains("ImportParseTemplate.rollbackMessage("), "入库端须调用 rollbackMessage");
    }
}
