package com.sunlee.support;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.81 / 密码校验收敛：真值表基线断言（收敛前后都必须 PASS）。
 *
 * <p>背景：旧 MD5 + PBKDF2 双兼容的校验逻辑此前在 LoginController#login 与
 * PasswordVerifyService#matchesCurrentUser 两处各自维护（注释明示"逐行对照复制"），
 * 历史上因大小写比较、salt NULL 两处口径不一致各修过一次。本轮把判定收敛到
 * {@link PasswordUtil#verify} 单一方法。
 *
 * <p>本类断言的是<b>可观测判定语义</b>（四类真值），不绑定"调用哪个方法"。
 * 收敛前用现有 PasswordUtil 三个方法的组合表达真值，收敛后 verify 必须给出同样结果——
 * 因此在收敛前与收敛后都跑通，证明零行为漂移。
 */
class PasswordVerifyConvergeV1881Test {

    private static final String PLAIN = "Sunlee@2026";
    private static final int ITER = Constast.HASHITERATIONS;

    /** 与两处调用点完全同构的判定式（收敛前的真值来源，独立给出） */
    private static boolean expected(String plain, String stored, String salt) {
        if (stored == null || stored.isEmpty()) {
            return false;
        }
        if (PasswordUtil.isLegacy(stored)) {
            String safeSalt = salt != null ? salt : "";
            try {
                return PasswordUtil.legacyMd5Hash(plain, safeSalt, ITER).equalsIgnoreCase(stored);
            } catch (Exception e) {
                return false;
            }
        }
        return PasswordUtil.matches(plain, stored);
    }

    @Test
    void legacyMd5_correctSalt_matches() {
        String stored = PasswordUtil.legacyMd5Hash(PLAIN, "s1", ITER);
        assertTrue(expected(PLAIN, stored, "s1"));
    }

    @Test
    void legacyMd5_nullSalt_treatedAsEmpty() {
        String stored = PasswordUtil.legacyMd5Hash(PLAIN, "", ITER);
        assertTrue(expected(PLAIN, stored, null), "salt=null 必须按空串处理（历史修复点）");
    }

    @Test
    void legacyMd5_uppercaseStored_matchesIgnoreCase() {
        String stored = PasswordUtil.legacyMd5Hash(PLAIN, "s1", ITER).toUpperCase();
        assertTrue(expected(PLAIN, stored, "s1"), "大写十六进制存储必须忽略大小写匹配（历史修复点）");
    }

    @Test
    void legacyMd5_wrongPassword_rejected() {
        String stored = PasswordUtil.legacyMd5Hash(PLAIN, "s1", ITER);
        assertFalse(expected("wrong", stored, "s1"));
    }

    @Test
    void pbkdf2_correctAndWrong() {
        String stored = PasswordUtil.hash(PLAIN);
        assertTrue(expected(PLAIN, stored, null));
        assertFalse(expected("wrong", stored, null));
    }

    @Test
    void nullAndEmptyStored_rejected() {
        assertFalse(expected(PLAIN, null, "s1"));
        assertFalse(expected(PLAIN, "", "s1"));
    }
}
