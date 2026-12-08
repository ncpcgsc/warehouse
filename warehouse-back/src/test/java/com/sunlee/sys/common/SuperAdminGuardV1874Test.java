package com.sunlee.sys.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.74 / P1-1：isSuperAdmin 四处重复收敛到 WebUtils 单一实现。
 *
 * <p>原实现散落在 4 个 Controller（LedgerPrecheck/DataBackup/DataExcel/DataPurge），
 * 源码注释已明确承认"集中改此处需同步三处"。现统一为 {@link WebUtils#isSuperAdmin()}，
 * 口径保持 type=0 且 fail-closed（无登录态/异常一律 false）。
 *
 * <p><b>防恒真（红线 73/75）</b>：门禁先证明确实读到了四个文件（活性），
 * 再断言它们不再各自定义私有 isSuperAdmin 方法、而是调用统一入口。
 *
 * @author sunlee
 */
@DisplayName("v1.8.74 门禁：超管判定收敛到 WebUtils")
class SuperAdminGuardV1874Test {

    private static final Path ROOT = Paths.get("src/main/java/com/sunlee");
    private static final String[] CONTROLLERS = {
            "bus/controller/LedgerPrecheckController.java",
            "sys/controller/DataBackupController.java",
            "sys/controller/DataExcelController.java",
            "sys/controller/DataPurgeController.java"
    };

    private static String read(String rel) throws IOException {
        return Files.readString(ROOT.resolve(rel), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("GATE-01 ★ 四处 Controller 不再私有定义 isSuperAdmin，统一调用 WebUtils")
    void controllersDelegateToWebUtils() throws IOException {
        for (String rel : CONTROLLERS) {
            String src = read(rel);
            // 活性：确实是目标 Controller
            assertTrue(src.contains("class " + rel.substring(rel.lastIndexOf('/') + 1).replace(".java", "")),
                    "活性锚点缺失：" + rel);
            assertTrue(src.contains("isSuperAdmin"), rel + " 应仍在使用超管判定");
            assertFalse(src.matches("(?s).*private\\s+boolean\\s+isSuperAdmin\\s*\\(.*"),
                    rel + " 仍有私有 isSuperAdmin 定义，未收敛");
            assertTrue(src.contains("WebUtils.isSuperAdmin()"),
                    rel + " 必须调用 WebUtils.isSuperAdmin() 统一入口");
        }
    }

    @Test
    @DisplayName("T-01 ★ WebUtils.isSuperAdmin 无登录态时 fail-closed 不抛异常")
    void webUtilsIsFailClosedWithoutLogin() {
        // 无 RequestContext 时 currentUserOrNull 返回 null，isSuperAdmin 必须返回 false 且不抛异常
        assertDoesNotThrow(() -> {
            boolean result = WebUtils.isSuperAdmin();
            assertFalse(result, "无登录态时超管判定必须为 false");
        });
    }

    @Test
    @DisplayName("GATE-02 ★ WebUtils 提供单一实现且口径为 USER_TYPE_SUPER")
    void webUtilsHasSingleImplementation() throws IOException {
        String src = read("sys/common/WebUtils.java");
        assertTrue(src.contains("public static boolean isSuperAdmin()"),
                "WebUtils 必须提供静态 isSuperAdmin 统一入口");
        assertTrue(src.contains("Constast.USER_TYPE_SUPER") || src.contains("USER_TYPE_SUPER"),
                "超管口径必须为 USER_TYPE_SUPER（type=0）");
        // 只有一处方法定义（防重复）
        int defs = src.split("public static boolean isSuperAdmin\\(", -1).length - 1;
        assertTrue(defs == 1, "WebUtils 中 isSuperAdmin 定义必须唯一，实际 " + defs);
    }
}
