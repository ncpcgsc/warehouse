package com.sunlee.bus.service.impl;

import com.sunlee.bus.mapper.InventorySnapshotMapper;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 / C-04：库存快照命名锁内复查的 Mockito 行为门禁 + 静态门禁。
 *
 * <p><b>零 DB 写入</b>：用 mock Mapper + 反射注入 baseMapper，不触碰现场库，
 * 也不产生 QA 残留（红线 64 / 批次 2 的教训）。行为断言用 {@link InOrder}
 * 证明「先抢锁 → 锁内复查 → 删 → 插 → 释放」的顺序，而不只是「某个方法被调用过」。
 */
@DisplayName("C-04 快照补检存在性检查必须在命名锁内")
class InventorySnapshotLockV1853Test {

    private static final String DATE = "2026-09-30";
    private static final String LOCK = "inventory_snapshot_" + DATE;
    private static final Path SRC = Paths.get(
            "src/main/java/com/sunlee/bus/service/impl/InventorySnapshotServiceImpl.java");

    private static InventorySnapshotServiceImpl service(InventorySnapshotMapper mapper) {
        InventorySnapshotServiceImpl s = new InventorySnapshotServiceImpl();
        ReflectionTestUtils.setField(s, "baseMapper", mapper);
        return s;
    }

    private static InventorySnapshotMapper lockedMapper() {
        InventorySnapshotMapper m = mock(InventorySnapshotMapper.class);
        when(m.trySnapshotLock(anyString())).thenReturn(1);
        when(m.releaseSnapshotLock(anyString())).thenReturn(1);
        return m;
    }

    // ── 行为：补检入口 ──────────────────────────────────────────────────

    @Test
    @DisplayName("★ C-04-01 快照已存在时补检返回 false，且不删不插")
    void backfillSkipsWritesWhenExists() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(2774L);
        assertFalse(service(m).generateMonthEndSnapshotIfAbsent(DATE));
        verify(m, never()).deleteBySnapshotDate(anyString());
        verify(m, never()).generateSnapshot(anyString());
        verify(m).releaseSnapshotLock(LOCK);
    }

    @Test
    @DisplayName("★ C-04-02 存在性检查发生在抢锁之后（不是锁外 TOCTOU）")
    void backfillChecksInsideLock() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(1L);
        service(m).generateMonthEndSnapshotIfAbsent(DATE);
        InOrder order = inOrder(m);
        order.verify(m).trySnapshotLock(LOCK);
        order.verify(m).countBySnapshotDate(DATE);
        order.verify(m).releaseSnapshotLock(LOCK);
    }

    @Test
    @DisplayName("★ C-04-03 缺失时按 抢锁→复查→删→插→释放 顺序重建")
    void backfillBuildsWhenMissing() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(0L);
        assertTrue(service(m).generateMonthEndSnapshotIfAbsent(DATE));
        InOrder order = inOrder(m);
        order.verify(m).trySnapshotLock(LOCK);
        order.verify(m).countBySnapshotDate(DATE);
        order.verify(m).deleteBySnapshotDate(DATE);
        order.verify(m).generateSnapshot(DATE);
        order.verify(m).releaseSnapshotLock(LOCK);
    }

    // ── 行为：手动生成入口（不得被补检语义污染） ────────────────────────

    @Test
    @DisplayName("C-04-04 手动生成仍是显式重建，不做存在性复查")
    void manualGenerateAlwaysRebuilds() {
        InventorySnapshotMapper m = lockedMapper();
        service(m).generateMonthlySnapshot(DATE);
        verify(m, never()).countBySnapshotDate(anyString());
        verify(m).deleteBySnapshotDate(DATE);
        verify(m).generateSnapshot(DATE);
        verify(m).releaseSnapshotLock(LOCK);
    }

    @Test
    @DisplayName("C-04-05 两个入口共用同一命名锁名，且都释放")
    void bothEntriesShareLockName() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(0L);
        InventorySnapshotServiceImpl s = service(m);
        s.generateMonthEndSnapshotIfAbsent(DATE);
        s.generateMonthlySnapshot(DATE);
        verify(m, org.mockito.Mockito.times(2)).trySnapshotLock(LOCK);
        verify(m, org.mockito.Mockito.times(2)).releaseSnapshotLock(LOCK);
    }

    // ── 行为：失败路径 ──────────────────────────────────────────────────

    @Test
    @DisplayName("★ C-04-06 抢锁失败即拒绝，不触碰任何数据")
    void lockFailureSkipsAllWrites() {
        InventorySnapshotMapper m = mock(InventorySnapshotMapper.class);
        when(m.trySnapshotLock(anyString())).thenReturn(0);
        assertThrows(BusinessException.class,
                () -> service(m).generateMonthEndSnapshotIfAbsent(DATE));
        verify(m, never()).countBySnapshotDate(anyString());
        verify(m, never()).deleteBySnapshotDate(anyString());
        verify(m, never()).generateSnapshot(anyString());
        verify(m, never()).releaseSnapshotLock(anyString());
    }

    @Test
    @DisplayName("C-04-07 插入抛异常时 finally 仍释放命名锁")
    void releaseHappensEvenWhenInsertFails() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(0L);
        doThrow(new RuntimeException("boom")).when(m).generateSnapshot(DATE);
        assertThrows(RuntimeException.class,
                () -> service(m).generateMonthEndSnapshotIfAbsent(DATE));
        verify(m).releaseSnapshotLock(LOCK);
    }

    @Test
    @DisplayName("C-04-08 释放返回 0 只告警、不改变业务结果")
    void releaseFailureOnlyLogs() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.releaseSnapshotLock(anyString())).thenReturn(0);
        when(m.countBySnapshotDate(DATE)).thenReturn(0L);
        assertTrue(service(m).generateMonthEndSnapshotIfAbsent(DATE));
        verify(m).generateSnapshot(DATE);
    }

    @Test
    @DisplayName("C-04-09 空日期在接触 DB 之前就被拒绝")
    void blankDateRejectedBeforeDb() {
        InventorySnapshotMapper m = mock(InventorySnapshotMapper.class);
        InventorySnapshotServiceImpl s = service(m);
        assertThrows(BusinessException.class, () -> s.generateMonthEndSnapshotIfAbsent(null));
        assertThrows(BusinessException.class, () -> s.generateMonthlySnapshot(""));
        verifyNoInteractions(m);
    }

    // ── 回归：删除入口的检查仍在锁内 ────────────────────────────────────

    @Test
    @DisplayName("C-04-10 删除快照仍在锁内计数，缺失时拒绝且释放锁")
    void deleteStillChecksInsideLock() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(0L);
        assertThrows(BusinessException.class, () -> service(m).deleteSnapshotByDate(DATE));
        InOrder order = inOrder(m);
        order.verify(m).trySnapshotLock(LOCK);
        order.verify(m).countBySnapshotDate(DATE);
        order.verify(m).releaseSnapshotLock(LOCK);
        verify(m, never()).deleteBySnapshotDate(anyString());
    }

    // ── T-02 第三类：InventorySnapshotServiceImpl 其余公开方法 ──────────

    @Test
    @DisplayName("T-02-S01 查询方法原样委派 Mapper")
    void queryMethodsDelegate() {
        InventorySnapshotMapper m = mock(InventorySnapshotMapper.class);
        when(m.selectDistinctDates()).thenReturn(java.util.List.of("2026-09-30"));
        when(m.selectMonthSummaries("2026-09"))
                .thenReturn(java.util.List.of(java.util.Map.of("month", "2026-09")));
        InventorySnapshotServiceImpl s = service(m);
        org.junit.jupiter.api.Assertions.assertEquals(
                java.util.List.of("2026-09-30"), s.loadAllSnapshotDates());
        org.junit.jupiter.api.Assertions.assertEquals(1, s.loadMonthSummaries("2026-09").size());
    }

    @Test
    @DisplayName("T-02-S02 删除已存在快照：返回行数并释放锁")
    void deleteExistingSnapshot() {
        InventorySnapshotMapper m = lockedMapper();
        when(m.countBySnapshotDate(DATE)).thenReturn(5L);
        when(m.deleteBySnapshotDate(DATE)).thenReturn(5);
        org.junit.jupiter.api.Assertions.assertEquals(5L, service(m).deleteSnapshotByDate(DATE));
        InOrder order = inOrder(m);
        order.verify(m).trySnapshotLock(LOCK);
        order.verify(m).countBySnapshotDate(DATE);
        order.verify(m).deleteBySnapshotDate(DATE);
        order.verify(m).releaseSnapshotLock(LOCK);
    }

    @Test
    @DisplayName("T-02-S03 手动生成失败也释放锁")
    void manualGenerateFailureStillReleases() {
        InventorySnapshotMapper m = lockedMapper();
        doThrow(new RuntimeException("boom")).when(m).generateSnapshot(DATE);
        assertThrows(RuntimeException.class, () -> service(m).generateMonthlySnapshot(DATE));
        verify(m).releaseSnapshotLock(LOCK);
    }

    // ── 静态门禁：防止「锁外 count」被改回来 ────────────────────────────

    private static String source() throws IOException {
        return Files.readString(SRC, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 按大括号配对截取单个方法体（红线 69：静态算子必须限定方法体范围）。 */
    private static String methodBody(String src, String signature) {
        int start = src.indexOf(signature);
        assertTrue(start >= 0, "找不到方法签名：" + signature);
        int open = src.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return src.substring(open + 1, i);
                }
            }
        }
        fail("方法体未闭合：" + signature);
        return "";
    }

    @Test
    @DisplayName("★ C-04-11 补检方法体内不得再出现 countBySnapshotDate（锁外检查已移除）")
    void backfillBodyHasNoOuterCount() throws IOException {
        String body = methodBody(source(), "public boolean generateMonthEndSnapshotIfAbsent(");
        assertFalse(body.contains("countBySnapshotDate"),
                "存在性检查必须下沉到锁内，补检方法体不得自行 count");
        assertTrue(body.contains("generateWithinNamedLock(snapshotDate, true)"));
    }

    @Test
    @DisplayName("★ C-04-12 锁内方法体含复查且复查必须先于 delete")
    void lockBodyRechecksBeforeDelete() throws IOException {
        String body = methodBody(source(), "private boolean generateWithinNamedLock(");
        assertTrue(body.contains("if (onlyIfAbsent)"));
        assertTrue(body.contains("countBySnapshotDate"));
        assertTrue(body.contains("trySnapshotLock"));
        // C-04 专题：释放收口到 releaseLockAfterTransaction（提交后释放），
        // 不再在 finally 内直接调 releaseSnapshotLock —— 这是消除窗口的关键。
        assertTrue(body.contains("releaseLockAfterTransaction"),
                "释放必须收口到提交后释放入口");
        assertFalse(body.contains("releaseSnapshotLock"),
                "锁内方法体不得再直接释放（会早于 COMMIT，重新引入窗口）");
        assertTrue(body.indexOf("countBySnapshotDate") < body.indexOf("deleteBySnapshotDate"),
                "锁内复查必须先于 delete-by-date");
        assertTrue(body.indexOf("trySnapshotLock") < body.indexOf("countBySnapshotDate"),
                "必须先抢锁再复查");
    }

    @Test
    @DisplayName("★ C-04-14 专题：释放入口必须注册 afterCommit 且回滚路径也释放")
    void releaseUsesAfterCommitAndRollbackFallback() throws IOException {
        String body = methodBody(source(), "private void releaseLockAfterTransaction(");
        assertTrue(body.contains("isActualTransactionActive"), "必须判定事务上下文");
        assertTrue(body.contains("registerSynchronization"), "必须注册事务同步");
        assertTrue(body.contains("afterCommit"), "提交后释放（关闭窗口）");
        assertTrue(body.contains("afterCompletion"), "回滚兜底释放");
        assertTrue(body.contains("STATUS_COMMITTED"), "afterCompletion 中跳过已提交，避免重复释放");
        assertTrue(body.contains("doRelease"), "无事务降级立即释放");
    }

    @Test
    @DisplayName("★ C-04-15 活性反证：算子能识别旧的 finally 直接释放写法")
    void staticOperatorDetectsLegacyReleaseShape() throws IOException {
        String legacy = "private boolean generateWithinNamedLock(String date) {\n"
                + "  try { baseMapper.generateSnapshot(date); return true; }\n"
                + "  finally { baseMapper.releaseSnapshotLock(lockName); }\n"
                + "}\n";
        // 用同样的 methodBody + contains 算子：旧写法同时含 releaseSnapshotLock 且不含 afterCommit 入口
        String body = methodBody(legacy, "private boolean generateWithinNamedLock(");
        assertTrue(body.contains("releaseSnapshotLock"), "算子须识别旧写法的直接释放");
        assertFalse(body.contains("releaseLockAfterTransaction"), "算子须识别旧写法缺少收口入口");
    }

    @Test
    @DisplayName("★ C-04-13 活性反证：同一算子能识别旧写法（锁外 count）")
    void staticOperatorDetectsLegacyShape() throws IOException {
        // 构造「旧实现」片段，验证 methodBody + contains 的判定不是恒真。
        String legacy = "class X {\n"
                + "    public boolean generateMonthEndSnapshotIfAbsent(String d) {\n"
                + "        long existing = baseMapper.countBySnapshotDate(d);\n"
                + "        if (existing > 0) { return false; }\n"
                + "        return true;\n"
                + "    }\n"
                + "}\n";
        assertTrue(methodBody(legacy, "public boolean generateMonthEndSnapshotIfAbsent(")
                        .contains("countBySnapshotDate"),
                "活性失败：算子连旧写法都检测不到");
    }
}
