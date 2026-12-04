package com.sunlee.sys.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.60 Major-1：登录失败计数与临时锁定守卫的行为测试。
 *
 * <p>用包级构造器注入可推进的假时钟，避免真实 sleep（300 秒锁定无法真等）。
 *
 * <p>覆盖点：阈值触发、键的大小写/空白归一、锁定到期清零、过期锁不累加、
 * 成功清零、账号维度互不影响、空登录名不抛异常。
 */
@DisplayName("LoginAttemptGuard 登录防爆破 (v1.8.60 Major-1)")
class LoginAttemptGuardV1860Test {

    private long now;
    private LoginAttemptGuard guard;

    @BeforeEach
    void setUp() {
        now = 1_700_000_000_000L;
        guard = new LoginAttemptGuard(() -> now);
    }

    @Test
    @DisplayName("T-01 未达阈值（4 次）不锁定")
    void belowThreshold_notLocked() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS - 1; i++) {
            guard.recordFailure("qa_user");
        }
        assertEquals(0L, guard.remainingLockSeconds("qa_user"), "4 次失败不应锁定");
    }

    @Test
    @DisplayName("T-02 达到阈值（5 次）立即锁定，剩余秒数落在 (0, 300]")
    void atThreshold_locked() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            guard.recordFailure("qa_user");
        }
        long remain = guard.remainingLockSeconds("qa_user");
        assertTrue(remain > 0 && remain <= LoginAttemptGuard.LOCK_SECONDS, "剩余秒数=" + remain);
    }

    @Test
    @DisplayName("T-03 计数键忽略大小写与首尾空白，防止变体绕过")
    void keyNormalizesCaseAndTrim() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            guard.recordFailure("  QA_User  ");
        }
        assertTrue(guard.remainingLockSeconds("qa_user") > 0, "大小写/空白变体必须共用同一计数");
    }

    @Test
    @DisplayName("T-04 锁定到期后放行，且失败计数归零（不会永久锁死）")
    void lockExpires_andCounterResets() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            guard.recordFailure("qa_user");
        }
        now += LoginAttemptGuard.LOCK_SECONDS * 1000L;
        assertEquals(0L, guard.remainingLockSeconds("qa_user"), "到期必须放行");

        // 到期后重新获得完整额度：再失败 4 次仍不锁定
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS - 1; i++) {
            guard.recordFailure("qa_user");
        }
        assertEquals(0L, guard.remainingLockSeconds("qa_user"), "到期后计数应从 1 重新开始");
    }

    @Test
    @DisplayName("T-05 过期锁定的历史次数不累加（recordFailure 内部也判过期）")
    void expiredLock_notAccumulated() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            guard.recordFailure("qa_user");
        }
        now += LoginAttemptGuard.LOCK_SECONDS * 1000L + 1;
        // 不调用 remainingLockSeconds（不触发清理），直接再失败一次：
        // 若历史 5 次被累加，这里会变成第 6 次 → 立即再次锁定
        guard.recordFailure("qa_user");
        assertEquals(0L, guard.remainingLockSeconds("qa_user"), "过期锁不得把历史次数带入新一轮");
    }

    @Test
    @DisplayName("T-06 成功后 reset 清零")
    void reset_clearsCounter() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS - 1; i++) {
            guard.recordFailure("qa_user");
        }
        guard.reset("qa_user");
        guard.recordFailure("qa_user");
        assertEquals(0L, guard.remainingLockSeconds("qa_user"), "reset 后应从 1 重新计数");
    }

    @Test
    @DisplayName("T-07 不同登录名互不影响（不会因他人爆破锁死自己）")
    void differentNamesIndependent() {
        for (int i = 0; i < LoginAttemptGuard.MAX_ATTEMPTS; i++) {
            guard.recordFailure("attacker_target");
        }
        assertEquals(0L, guard.remainingLockSeconds("other_user"), "锁定必须按登录名隔离");
    }

    @Test
    @DisplayName("T-08 空/ null 登录名不抛异常且不锁定")
    void blankLoginname_safe() {
        guard.recordFailure(null);
        guard.recordFailure("   ");
        assertEquals(0L, guard.remainingLockSeconds(null));
        assertEquals(0L, guard.remainingLockSeconds("   "));
    }
}
