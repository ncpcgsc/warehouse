package com.sunlee.sys.service;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 一次性确认码服务测试（v1.8.26）。
 *
 * <p><b>为什么必须有单测</b>：这 6 位数字是"清空数据"与"从快照恢复"两道破坏性操作的
 * 最后一道人工闸门。它一旦失效（scope 串了、消费不彻底、过期判定写反），
 * 后果是<b>静默</b>的 —— 页面看起来一切正常，但闸门已经不设防。
 */
class OneTimeCodeServiceTest {

    private final OneTimeCodeService svc = new OneTimeCodeService();

    @Test
    @DisplayName("生成的确认码是 6 位纯数字（页面要按 6 位做输入框限制）")
    void issuesSixDigitNumericCode() {
        for (int i = 0; i < 50; i++) {
            String code = svc.issue(OneTimeCodeService.SCOPE_PURGE, 1);
            assertEquals(6, code.length(), "实际=" + code);
            assertTrue(code.matches("\\d{6}"), "实际=" + code);
        }
    }

    @Test
    @DisplayName("正确回填即通过，且通过后同一个码立即失效（一次性）")
    void consumeSucceedsOnceOnly() {
        String code = svc.issue(OneTimeCodeService.SCOPE_PURGE, 7);
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 7, code));
        // 第二次必须失败：否则同一张页面可以反复触发破坏性操作
        BusinessException ex = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 7, code));
        assertTrue(ex.getMessage().contains("尚未生成或已失效"), ex.getMessage());
    }

    @Test
    @DisplayName("确认码错误时拒绝，且不消耗该码（允许用户看错后重填）")
    void wrongCodeDoesNotConsumeValidCode() {
        String code = svc.issue(OneTimeCodeService.SCOPE_PURGE, 8);
        String wrong = code.equals("000000") ? "111111" : "000000";
        BusinessException ex = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 8, wrong));
        assertTrue(ex.getMessage().contains("确认码不正确"), ex.getMessage());
        // 输错不应把正确的码一起废掉——否则手滑一次就得重新输密码
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 8, code));
    }

    @Test
    @DisplayName("回填内容两侧带空格应被容忍（复制粘贴常见）")
    void trimsWhitespace() {
        String code = svc.issue(OneTimeCodeService.SCOPE_RESTORE, 9);
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_RESTORE, 9, " " + code + " "));
    }

    @Test
    @DisplayName("空码/未输入 → 提示「请输入确认码」，与「码填错」区分开")
    void nullCodeRejected() {
        svc.issue(OneTimeCodeService.SCOPE_PURGE, 10);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 10, null));
        assertTrue(ex.getMessage().contains("请输入"), ex.getMessage());
        BusinessException blank = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 10, "   "));
        assertTrue(blank.getMessage().contains("请输入"), blank.getMessage());
        // 未生成过码时是另一条提示（引导回到密码步骤）
        BusinessException none = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 999, "123456"));
        assertTrue(none.getMessage().contains("重新执行"), none.getMessage());
    }

    @Test
    @DisplayName("★ scope 隔离：清空的码不能用于恢复（否则恢复侧密码闸门被绕过）")
    void scopesAreIsolated() {
        String purgeCode = svc.issue(OneTimeCodeService.SCOPE_PURGE, 11);
        // 同一个用户、同一个码，换 scope 必须不认
        BusinessException ex = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_RESTORE, 11, purgeCode));
        assertTrue(ex.getMessage().contains("尚未生成或已失效"), ex.getMessage());
        // 原 scope 仍然有效（未被他处消费影响）
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 11, purgeCode));

        // v1.8.50 新增 SCOPE_IMPORT：导入的码同样不得被恢复复用
        String importCode = svc.issue(OneTimeCodeService.SCOPE_IMPORT, 11);
        BusinessException importEx = assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_RESTORE, 11, importCode));
        assertTrue(importEx.getMessage().contains("尚未生成或已失效"), importEx.getMessage());
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_IMPORT, 11, importCode));
    }

    @Test
    @DisplayName("同一个用户在两个 scope 下可各持一个有效码，互不覆盖")
    void bothScopesCanCoexist() {
        String a = svc.issue(OneTimeCodeService.SCOPE_PURGE, 12);
        String b = svc.issue(OneTimeCodeService.SCOPE_RESTORE, 12);
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_RESTORE, 12, b));
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 12, a));
    }

    @Test
    @DisplayName("用户之间互不影响：他人已生成的码不会顶掉我的")
    void codesArePerUser() {
        String mine = svc.issue(OneTimeCodeService.SCOPE_PURGE, 13);
        String other = svc.issue(OneTimeCodeService.SCOPE_PURGE, 14);
        // 14 的码不能用于 13
        assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 13, other));
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 13, mine));
    }

    @Test
    @DisplayName("同一用户重复 issue 会覆盖旧码，任一时刻至多一个有效码")
    void reissueSupersedesOldCode() {
        String first = svc.issue(OneTimeCodeService.SCOPE_PURGE, 15);
        String second = issueDistinctFrom(OneTimeCodeService.SCOPE_PURGE, 15, first);
        assertThrows(BusinessException.class,
                () -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 15, first));
        assertDoesNotThrow(() -> svc.consume(OneTimeCodeService.SCOPE_PURGE, 15, second));
    }

    /** 取一个新码并确保与 {@code prev} 不同：随机码有百万分之一的碰撞概率，不能让测试偶发失败 */
    private String issueDistinctFrom(String scope, int userId, String prev) {
        for (int i = 0; i < 10; i++) {
            String code = svc.issue(scope, userId);
            if (!code.equals(prev)) {
                return code;
            }
        }
        throw new IllegalStateException("连续 10 次生成的确认码都与前一个相同（概率约为 1e-60）");
    }

    @Test
    @DisplayName("hasValidCode：仅当存在未过期码时为 true（不泄露码值，供页面提示状态）")
    void hasValidCodeReflectsState() {
        assertFalse(svc.hasValidCode(OneTimeCodeService.SCOPE_PURGE, 16));
        svc.issue(OneTimeCodeService.SCOPE_PURGE, 16);
        assertTrue(svc.hasValidCode(OneTimeCodeService.SCOPE_PURGE, 16));
        assertFalse(svc.hasValidCode(OneTimeCodeService.SCOPE_RESTORE, 16), "不同 scope 不应互相可见");
    }

    @Test
    @DisplayName("有效期常量为 10 分钟（与页面文案「有效期 10 分钟」一致）")
    void ttlIsTenMinutes() {
        assertEquals(600, OneTimeCodeService.CODE_TTL_SECONDS);
        assertEquals(10, OneTimeCodeService.CODE_TTL_SECONDS / 60);
    }

    @Test
    @DisplayName("无 Spring 上下文也能安全构造（确认码是纯内存状态，不依赖容器）")
    void constructibleWithoutSpring() {
        assertNotNull(new OneTimeCodeService());
    }
}
