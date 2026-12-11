package com.sunlee.sys.service;

import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.79 / P1：CVE-2025-31672 修复判别测试。
 *
 * <p>5.2.5 解析含重复 zip 条目名的 OOXML 时会静默选其中一份，攻击者可据此让
 * 「预检看到的 Excel」与「实际导入的 Excel」不同（内容掉包）。官方从 5.4.0 起
 * 检测到重复条目即抛异常。本测试：
 * ① 用独立构造的恶意夹具（xl/workbook.xml 两份）证明新版本会拒绝；
 * ② 用正常工作簿证明升级没有破坏基础读写能力。
 *
 * <p>拦截实验：把 pom 版本临时回退 5.2.5，本测试第一条必须 FAIL，否则说明断言恒真。
 */
class PoiDuplicateZipEntryV1879Test {

    @Test
    @DisplayName("恶意 xlsx（重复 zip 条目）必须被拒绝，不再静默选其中一份")
    void duplicateZipEntryIsRejected() throws Exception {
        InputStream in = getClass().getResourceAsStream("/security/duplicate_entry.xlsx");
        assertNotNull(in, "夹具缺失");
        try (InputStream fixture = in) {
            Exception ex = assertThrows(Exception.class, () -> WorkbookFactory.create(fixture));
            String msg = String.valueOf(ex.getMessage());
            String low = msg.toLowerCase();
            assertTrue(low.contains("more than 1 entry") || low.contains("duplicate") || msg.contains("重复"),
                    "拒绝原因应指向重复条目，实际：" + msg);
        }
    }

    @Test
    @DisplayName("反向断言：正常 xlsx 仍可创建与读回（升级不破坏基础能力）")
    void normalWorkbookStillWorks() {
        byte[] bytes = assertDoesNotThrow(() -> {
            try (Workbook wb = new XSSFWorkbook();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                wb.createSheet("Sheet1").createRow(0).createCell(0).setCellValue("轴承");
                wb.write(out);
                return out.toByteArray();
            }
        });
        assertDoesNotThrow(() -> {
            try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                assertTrue("轴承".equals(wb.getSheetAt(0).getRow(0).getCell(0).getStringCellValue()));
            }
        });
    }
}
