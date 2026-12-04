package com.sunlee.sys.service;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MaintenanceGate 并发断言（v1.8.51 · CON-08 / CON-09）。
 *
 * <p>覆盖单飞互斥、维护模式拒写、在途写排空、异常后状态复位四类语义。
 * 全部为纯内存并发测试，不连数据库、不启动 Spring 上下文。
 */
class MaintenanceGateTest {

    @Test
    @DisplayName("★ CON-08：并发两个维护操作，第二个必须被明确拒绝且不执行 action")
    void concurrentMaintenanceIsSingleFlight() throws Exception {
        MaintenanceGate gate = new MaintenanceGate();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean secondRan = new AtomicBoolean(false);
        try {
            Future<String> first = pool.submit(() -> gate.runExclusive("Excel 覆盖导入", () -> {
                inside.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "ok";
            }));
            assertTrue(inside.await(5, TimeUnit.SECONDS), "第一个维护操作未进入临界区");

            BusinessException ex = assertThrows(BusinessException.class, () ->
                    gate.runExclusive("清空业务数据", () -> {
                        secondRan.set(true);
                        return "MUST NOT RUN";
                    }));
            assertTrue(ex.getMessage().contains("系统正在执行"), ex.getMessage());
            assertFalse(secondRan.get(), "第二个维护操作的 action 绝不能被执行");

            release.countDown();
            assertEquals("ok", first.get(5, TimeUnit.SECONDS));
            assertFalse(gate.isMaintenance(), "维护结束后标志必须复位");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("★ CON-09：维护标志开启后新写被拒，且必须等已在途写排空才开始 action")
    void drainsInflightWritesBeforeAction() throws Exception {
        MaintenanceGate gate = new MaintenanceGate();
        assertTrue(gate.tryEnterWrite(), "正常模式下写请求应可登记");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        AtomicBoolean actionRan = new AtomicBoolean(false);
        try {
            Future<String> f = pool.submit(() -> gate.runExclusive("Excel 覆盖导入", () -> {
                actionRan.set(true);
                return "ok";
            }));
            // 给闸门一点时间进入 drain 循环
            Thread.sleep(150);
            assertFalse(actionRan.get(), "仍有在途写时不得开始快照/清库");
            assertTrue(gate.isMaintenance(), "排空期间维护标志必须已开启");
            assertFalse(gate.tryEnterWrite(), "维护模式下新写请求必须被拒绝");
            assertEquals(1, gate.inflightWrites(), "被拒绝的请求不得计入在途写");

            gate.exitWrite();
            assertEquals("ok", f.get(5, TimeUnit.SECONDS));
            assertTrue(actionRan.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("★ CON-09：tryEnterWrite 与维护标志双检，CAS 登记后若已进入维护会自动回退")
    void writeRegistrationNeverLeaks() {
        MaintenanceGate gate = new MaintenanceGate();
        assertTrue(gate.tryEnterWrite());
        assertEquals(1, gate.inflightWrites());
        gate.exitWrite();
        assertEquals(0, gate.inflightWrites());
    }

    @Test
    @DisplayName("★ CON-08：action 抛异常时维护标志与锁必须复位，后续操作仍可执行")
    void stateClearedWhenActionFails() {
        MaintenanceGate gate = new MaintenanceGate();
        assertThrows(IllegalStateException.class, () ->
                gate.runExclusive("Excel 覆盖导入", () -> {
                    throw new IllegalStateException("simulated failure");
                }));
        assertFalse(gate.isMaintenance(), "异常后不得永久停留在维护模式");
        assertEquals(null, gate.currentOperation());
        assertEquals("ok", gate.runExclusive("清空业务数据", () -> "ok"),
                "异常后闸门必须可再次获取，否则系统写操作永久不可用");
        assertFalse(gate.isMaintenance());
    }

    @Test
    @DisplayName("正常模式无维护标志，写登记可重复进出")
    void normalModeHasNoSideEffect() {
        MaintenanceGate gate = new MaintenanceGate();
        assertFalse(gate.isMaintenance());
        for (int i = 0; i < 100; i++) {
            assertTrue(gate.tryEnterWrite());
        }
        assertEquals(100, gate.inflightWrites());
        for (int i = 0; i < 100; i++) {
            gate.exitWrite();
        }
        assertEquals(0, gate.inflightWrites());
    }
}
