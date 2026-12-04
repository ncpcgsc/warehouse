package com.sunlee.bus.config;

import com.sunlee.bus.service.IInventorySnapshotService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * OBS-01：启动补检开关（v1.8.51）。
 *
 * <p>测试启动不应产生任何写库副作用；生产默认仍开启，行为零变更。
 */
class InventorySnapshotSchedulerTest {

    private InventorySnapshotScheduler scheduler(IInventorySnapshotService svc, boolean enabled) {
        InventorySnapshotScheduler s = new InventorySnapshotScheduler();
        ReflectionTestUtils.setField(s, "inventorySnapshotService", svc);
        ReflectionTestUtils.setField(s, "backfillOnStartup", enabled);
        return s;
    }

    @Test
    @DisplayName("★ OBS-01：开关关闭时启动补检完全不触碰数据库")
    void disabledBackfillHasNoDbSideEffect() {
        IInventorySnapshotService svc = mock(IInventorySnapshotService.class);
        scheduler(svc, false).backfillOnStartup();
        verifyNoInteractions(svc);
    }

    @Test
    @DisplayName("★ OBS-01：开关开启时仍执行补检（生产行为不变）")
    void enabledBackfillStillChecksMonthEnd() {
        IInventorySnapshotService svc = mock(IInventorySnapshotService.class);
        when(svc.generateMonthEndSnapshotIfAbsent(anyString())).thenReturn(false);
        scheduler(svc, true).backfillOnStartup();
        verify(svc, times(1)).generateMonthEndSnapshotIfAbsent(anyString());
    }

    @Test
    @DisplayName("★ OBS-01：字段默认值为 true（生产未配置时不得意外关闭补检）")
    void productionDefaultRemainsEnabled() {
        InventorySnapshotScheduler s = new InventorySnapshotScheduler();
        assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(s, "backfillOnStartup"));
    }
}
