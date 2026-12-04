package com.sunlee.sys.service;


import com.sunlee.bus.service.impl.ExcelImportService;
import com.sunlee.bus.support.ExcelImportParseSupport;
import com.sunlee.bus.service.impl.StockRecomputeService;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** E1：导入前快照失败必须在任何清库/写入之前硬中止。 */
class ExcelImportServiceSnapshotGateTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("T-E1-01 快照返回 null：不得开启事务，不得执行覆盖导入")
    void snapshotFailureAbortsBeforeTransaction() throws Exception {
        ExcelImportService service = spy(new ExcelImportService());
        Path file = tempDir.resolve("import.xlsx");
        try (Workbook workbook = new XSSFWorkbook(); OutputStream out = Files.newOutputStream(file)) {
            workbook.createSheet(ExcelDataSchema.SHEET_PROVIDER.sheet);
            workbook.write(out);
        }
        ExcelImportParseSupport parseSupport = mock(ExcelImportParseSupport.class);
        when(parseSupport.resolveImportFile()).thenReturn(file.toFile());
        when(parseSupport.locateHeaderRow(any(), any())).thenReturn(0);
        when(parseSupport.buildColumnIndex(any(), any())).thenReturn(Map.of());
        when(parseSupport.readRows(any(), anyInt(), any(), any())).thenReturn(List.of(Map.of("供应商名称", "QA")));
        ReflectionTestUtils.setField(service, "parseSupport", parseSupport);
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        ReflectionTestUtils.setField(service, "transactionManager", transactionManager);
        // v1.8.51：importData 已纳入维护闸门，纯单元测试需注入一个空闲闸门（既有断言不变）
        ReflectionTestUtils.setField(service, "maintenanceGate", new MaintenanceGate());
        doReturn(null).when(service).snapshotCurrentDb("pre-import");

        BusinessException ex = assertThrows(BusinessException.class, service::importData);

        assertTrue(ex.getMessage().contains("导入前自动备份失败"), ex.getMessage());
        assertTrue(ex.getMessage().contains("未修改任何数据"), ex.getMessage());
        verifyNoInteractions(transactionManager);
    }
}
