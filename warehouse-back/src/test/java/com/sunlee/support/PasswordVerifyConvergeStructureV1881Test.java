package com.sunlee.support;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.81：密码校验收敛的"单一真源"结构断言（收敛后成立）。
 *
 * <p>负向断言：LoginController 与 PasswordVerifyService 的密码校验都必须委托
 * {@code PasswordUtil.verify}，不得再各自内联 isLegacy/legacyMd5Hash 判定。
 * 配活性断言（回退任一处即 FAIL，见拦截实验记录）。
 */
class PasswordVerifyConvergeStructureV1881Test {

    @Test
    void bothCallSitesDelegateToVerify() throws Exception {
        String login = read("com/sunlee/sys/controller/LoginController.java");
        String verifySvc = read("com/sunlee/sys/service/PasswordVerifyService.java");
        assertTrue(login.contains("PasswordUtil.verify("),
                "LoginController 必须委托 PasswordUtil.verify");
        assertTrue(verifySvc.contains("PasswordUtil.verify("),
                "PasswordVerifyService 必须委托 PasswordUtil.verify");
        // 收敛后两处都不应再有内联的 isLegacy 判定用于"校验"（LoginController 的
        // isLegacy 仅用于登录后的哈希升级，是另一语义，故只禁 legacyMd5Hash 直调）
        assertTrue(!verifySvc.contains("PasswordUtil.legacyMd5Hash("),
                "PasswordVerifyService 不得再直调 legacyMd5Hash（应走 verify）");
    }

    /** PasswordUtil.verify 必须存在且含三类语义（纯 JDK，不依赖 Constast） */
    @Test
    void verifyMethodCarriesAllSemantics() throws Exception {
        String util = read("com/sunlee/sys/common/PasswordUtil.java");
        int idx = util.indexOf("public static boolean verify(");
        assertTrue(idx >= 0, "PasswordUtil 必须提供统一 verify 入口");
        String body = util.substring(idx, idx + 700);
        assertTrue(body.contains("isLegacy("), "verify 须含旧 MD5 判定");
        assertTrue(body.contains("equalsIgnoreCase("), "verify 须含忽略大小写比较");
        assertTrue(body.contains("matches("), "verify 须含 PBKDF2 委托");
        assertTrue(!body.contains("Constast"), "verify 不得依赖 Constast（避免 common→业务反向依赖）");
    }

    private static String read(String rel) throws Exception {
        return new String(Files.readAllBytes(Paths.get("src/main/java/" + rel)), StandardCharsets.UTF_8);
    }
}
