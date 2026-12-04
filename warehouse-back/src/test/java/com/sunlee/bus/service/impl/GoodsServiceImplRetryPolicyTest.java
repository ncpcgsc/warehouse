package com.sunlee.bus.service.impl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CON-01 止血（v1.8.51）：{@code adjustStock} 内层重试集合收敛为「仅 1020」的回归断言。
 *
 * <p><b>背景</b>：{@code adjustStock} 是 {@code @Transactional(REQUIRED)}，调用方四个 Service
 * 均为类级 {@code @Transactional}，本方法加入的是同一个外层事务，并没有独立新事务。
 * 死锁 1213 / 锁等待超时 1205 发生时 InnoDB 已回滚整笔事务，Spring 却仍可能认为事务存活；
 * 此时内层「重试」UPDATE 会造成「HTTP 200 成功 + 部分写入静默丢失」。因此这两类冲突必须
 * 从可重试集合移除，异常直接上抛，由整笔业务失败/回滚后重放。
 *
 * <p><b>断言非恒真的证据</b>：{@link #legacyPolicyWouldWronglyRetryDeadlockAndTimeout}
 * 在同一异常样本上复刻修复前的旧判定（1020 + 1213/1205 + Deadlock/Lock wait timeout 文本），
 * 会稳定对 1213/1205 返回 {@code true}；证明「1213/1205 不可重试」这组断言确实能拦住
 * 修复回退，而不是恒真的废断言。另见交付时对该测试执行的「回退源码 → FAIL → 恢复」拦截实验。
 */
@DisplayName("CON-01：adjustStock 内层重试集合仅保留 1020 (v1.8.51)")
class GoodsServiceImplRetryPolicyTest {

    /** 反射调用私有 isRetryableSqlConflict，避免为分类逻辑启动 Spring/DB 上下文。 */
    private static boolean retryable(Throwable t) {
        GoodsServiceImpl svc = new GoodsServiceImpl();
        Boolean r = ReflectionTestUtils.invokeMethod(svc, "isRetryableSqlConflict", t);
        return Boolean.TRUE.equals(r);
    }

    private static SQLException sqlEx(int code, String state, String msg) {
        return new SQLException(msg, state, code);
    }

    /** 模拟 Spring 把 SQLException 包成 DataAccessException 后再传入判定（真实调用路径）。 */
    private static Throwable wrapped(SQLException cause) {
        return new DataAccessResourceFailureException("could not update stock", cause);
    }

    // ---------- 保留：1020 语句级 ER_CHECKREAD 仍可内层重试 ----------

    @Test
    @DisplayName("1020 HY000 (Record has changed since last read) 仍判定为可重试")
    void checkRead1020_isRetryable() {
        assertTrue(retryable(sqlEx(1020, "HY000", "Record has changed since last read")),
                "1020 是语句级乐观冲突，事务仍存活，必须保留内层重试");
        assertTrue(retryable(wrapped(sqlEx(1020, "HY000", "Record has changed since last read"))),
                "1020 被 DataAccessException 包装后仍应沿 cause 链识别");
    }

    @Test
    @DisplayName("仅凭 1020 文本特征也可判定为可重试（message 路径未被破坏）")
    void checkReadText_isRetryable() {
        assertTrue(retryable(new IllegalStateException("Record has changed since last read")),
                "1020 的 message 特征必须仍走可重试分支");
    }

    // ---------- 移除：1213 / 1205 及其 message 变体一律不再内层重试 ----------

    @Test
    @DisplayName("★ CON-01：1213 ER_LOCK_DEADLOCK 不再判定为可重试")
    void deadlock1213_notRetryable() {
        assertFalse(retryable(sqlEx(1213, "40001", "Deadlock found when trying to get lock; try restarting transaction")),
                "1213 会回滚整笔事务，禁止内层重试（否则 HTTP 成功但写入部分丢失）");
        assertFalse(retryable(wrapped(sqlEx(1213, "40001", "Deadlock found when trying to get lock"))),
                "1213 被 DataAccessException 包装后同样不得重试");
    }

    @Test
    @DisplayName("★ CON-01：1205 ER_LOCK_WAIT_TIMEOUT 不再判定为可重试")
    void lockWait1205_notRetryable() {
        assertFalse(retryable(sqlEx(1205, "HY000", "Lock wait timeout exceeded; try restarting transaction")),
                "1205 会回滚整笔事务，禁止内层重试");
        assertFalse(retryable(wrapped(sqlEx(1205, "HY000", "Lock wait timeout exceeded"))),
                "1205 被包装后同样不得重试");
    }

    @Test
    @DisplayName("★ CON-01：Deadlock / Lock wait timeout 文本变体不得再走可重试分支")
    void deadlockAndTimeoutText_notRetryable() {
        assertFalse(retryable(new IllegalStateException("Deadlock found when trying to get lock")),
                "旧实现仅凭 'Deadlock' 文本就返回 true，是本次止血要移除的漏网");
        assertFalse(retryable(new IllegalStateException("Lock wait timeout exceeded")),
                "旧实现仅凭 'Lock wait timeout' 文本就返回 true，是本次止血要移除的漏网");
    }

    @Test
    @DisplayName("普通 SQLException（如 1064 语法错）本就不可重试")
    void unrelatedSqlError_notRetryable() {
        assertFalse(retryable(sqlEx(1064, "42000", "You have an error in your SQL syntax")),
                "非 1020 错误一律不可内层重试");
        assertFalse(retryable(new IllegalStateException("some other failure")),
                "无匹配特征的异常不可重试");
    }

    @Test
    @DisplayName("cause 链深处的 1020 仍可识别（多层包装不丢判定）")
    void nested1020_isRetryable() {
        SQLException s = sqlEx(1020, "HY000", "Record has changed since last read");
        Throwable t = new DataAccessResourceFailureException("outer",
                new IllegalStateException("mid", s));
        assertTrue(retryable(t), "判定必须遍历整条 cause 链");
    }

    // ---------- 拦截实验：旧判定会对同一批样本错误放行 ----------

    /**
     * 复刻修复前的旧判定（v1.8.31）：1020 + 1213/1205 错误码，外加
     * "Deadlock" / "Lock wait timeout" 文本特征。用于证明上面的 assertFalse 断言
     * 在「修复被回退」时确实会失败，而非恒真。
     */
    private static boolean legacyRetryable(Throwable t) {
        while (t != null) {
            String msg = t.getMessage();
            if (msg != null) {
                if (msg.contains("Record has changed since last read")
                        || msg.contains("Deadlock")
                        || msg.contains("Lock wait timeout")) {
                    return true;
                }
            }
            if (t instanceof SQLException) {
                SQLException sql = (SQLException) t;
                int code = sql.getErrorCode();
                String state = sql.getSQLState();
                if ((code == 1020 && "HY000".equals(state)) || code == 1213 || code == 1205) {
                    return true;
                }
            }
            t = t.getCause();
        }
        return false;
    }

    @Test
    @DisplayName("拦截实验：修复前旧判定会把 1213/1205 及文本变体错误地判为可重试")
    void legacyPolicyWouldWronglyRetryDeadlockAndTimeout() {
        assertTrue(legacyRetryable(sqlEx(1213, "40001", "Deadlock found when trying to get lock")),
                "旧判定对 1213 必然返回 true —— 说明上面的 assertFalse 是有效拦截点");
        assertTrue(legacyRetryable(sqlEx(1205, "HY000", "Lock wait timeout exceeded")),
                "旧判定对 1205 必然返回 true");
        assertTrue(legacyRetryable(new IllegalStateException("Deadlock found")),
                "旧判定仅凭 'Deadlock' 文本就放行");
        assertTrue(legacyRetryable(new IllegalStateException("Lock wait timeout")),
                "旧判定仅凭 'Lock wait timeout' 文本就放行");
        // 1020 在旧/新判定下都应为 true —— 证明本次收敛没有误伤合法的语句级重试
        assertTrue(legacyRetryable(sqlEx(1020, "HY000", "Record has changed since last read")),
                "旧判定对 1020 为 true，新判定也保留为 true（未误伤）");
    }
}
