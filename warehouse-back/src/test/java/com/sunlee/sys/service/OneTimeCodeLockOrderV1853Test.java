package com.sunlee.sys.service;

import com.sunlee.bus.service.impl.ExcelImportService;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

/**
 * v1.8.53 / S-02：覆盖导入确认码必须在维护锁内消费。
 *
 * <p>核心验收：<b>抢锁失败时回调不得执行</b>（确认码保持有效，用户不必重新取码）。
 * 用 mock 的 MaintenanceGate 模拟「锁被占用」与「拿到锁」两种路径，
 * 不启动 Spring 上下文、不触碰现场库。
 */
class OneTimeCodeLockOrderV1853Test {

    private ExcelImportService serviceWithGate(MaintenanceGate gate) {
        ExcelImportService svc = new ExcelImportService();
        ReflectionTestUtils.setField(svc, "maintenanceGate", gate);
        return svc;
    }

    @Test
    void consumeIsNotExecutedWhenLockIsBusy() {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        // 抢锁失败：runExclusive 在调用 action 之前就抛异常
        doThrow(new BusinessException("系统正在执行数据维护，写操作已暂时拒绝"))
                .when(gate).runExclusive(anyString(), any());

        AtomicInteger consumed = new AtomicInteger();
        ExcelImportService svc = serviceWithGate(gate);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> svc.importData(consumed::incrementAndGet));
        assertTrue(ex.getMessage().contains("数据维护"), "应透传闸门拒绝原因");
        assertEquals(0, consumed.get(), "抢锁失败时确认码绝不能被消费");
    }

    @Test
    void consumeIsExecutedOnlyAfterLockIsAcquired() {
        MaintenanceGate gate = mock(MaintenanceGate.class);
        // 拿到锁：真实执行传入的 Supplier，验证回调位于 action 内部且先于导入主体
        doAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Supplier<Map<String, Object>> action = inv.getArgument(1);
            return action.get();
        }).when(gate).runExclusive(anyString(), ArgumentMatchers.<Supplier<Map<String, Object>>>any());

        AtomicInteger consumed = new AtomicInteger();
        ExcelImportService svc = serviceWithGate(gate);

        // doImportData 依赖真实 Excel 文件与注入的 parseSupport，此处未注入，必然抛运行时异常；
        // 本测试只验证「回调在锁内、且在导入主体之前执行」，因此允许并忽略该异常。
        assertThrows(RuntimeException.class, () -> svc.importData(consumed::incrementAndGet));
        assertEquals(1, consumed.get(), "拿到锁后确认码应恰好消费一次");
    }

    @Test
    void staticGate_controllerKeepsConsumeInsideImportCallback() throws IOException {
        Path p = Paths.get("src/main/java/com/sunlee/sys/controller/DataExcelController.java");
        assertTrue(Files.exists(p), "静态门禁找不到 Controller 源码");
        String src = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");

        int importPos = src.indexOf("dataExcelService.importData(");
        int consumePos = src.indexOf("oneTimeCodeService.consume(OneTimeCodeService.SCOPE_IMPORT");
        assertTrue(importPos > 0 && consumePos > 0, "两个调用点都应存在");
        assertTrue(importPos < consumePos,
                "确认码消费必须写在 importData( 之后（作为锁内回调），否则抢锁失败会白白消耗确认码");
        assertTrue(src.contains("importData(() ->"), "应通过回调形式把消费动作传入服务层");
    }
}
