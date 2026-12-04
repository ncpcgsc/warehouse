package com.sunlee.sys.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ERR-02（v1.8.51）：Excel 预览的魔数校验与行数上限。
 *
 * <p><b>被守护的缺陷形态</b>：{@code parseExcel()} 仅按后缀白名单放行，
 * 把任意文件改名为 .xlsx 即可交给 POI 解析；且 {@code reader.read()} 一次把
 * 整表读入内存，缺显式行数上限，大文件存在 OOM 风险。
 *
 * <p>纯函数测试：只驱动包级 {@code isExcelMagicValid}，不构造 MultipartFile /
 * 不启动 Spring（真实端到端解析由现场 QA 验证）。
 */
@DisplayName("ERR-02：Excel 魔数与行数上限")
class ExcelMagicAndRowLimitTest {

    private static final byte[] XLSX = {0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00};
    private static final byte[] XLS = {
            (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1
    };

    @Test
    @DisplayName("★ 合法 xlsx / xls 文件头必须通过")
    void validMagicPasses() {
        assertTrue(FileController.isExcelMagicValid(XLSX, XLSX.length, ".xlsx"));
        assertTrue(FileController.isExcelMagicValid(XLS, XLS.length, ".xls"));
    }

    @Test
    @DisplayName("★ 伪造后缀：.xlsx 名字但内容是 OLE2/文本，必须拒绝")
    void spoofedExtensionRejected() {
        assertFalse(FileController.isExcelMagicValid(XLS, XLS.length, ".xlsx"),
                "把 .xls 改名为 .xlsx 必须被拦下");
        byte[] text = "MZ\u0090\u0000this is not excel".getBytes(StandardCharsets.ISO_8859_1);
        assertFalse(FileController.isExcelMagicValid(text, text.length, ".xlsx"),
                "可执行文件改名为 .xlsx 必须被拦下");
        assertFalse(FileController.isExcelMagicValid(XLSX, XLSX.length, ".xls"),
                "把 .xlsx 改名为 .xls 必须被拦下");
    }

    @Test
    @DisplayName("★ 文件过短 / 空文件 / 读取失败（-1）一律拒绝")
    void shortOrEmptyRejected() {
        assertFalse(FileController.isExcelMagicValid(new byte[]{0x50, 0x4B}, 2, ".xlsx"),
                "不足 4 字节的 xlsx 头必须拒绝");
        assertFalse(FileController.isExcelMagicValid(XLSX, -1, ".xlsx"),
                "空文件（read 返回 -1）必须拒绝");
        assertFalse(FileController.isExcelMagicValid(null, 8, ".xlsx"));
        assertFalse(FileController.isExcelMagicValid(XLSX, XLSX.length, null));
    }

    @Test
    @DisplayName("行数上限常量存在且为合理值（5 万行）")
    void rowLimitIsBounded() {
        assertTrue(FileController.MAX_EXCEL_ROWS > 0 && FileController.MAX_EXCEL_ROWS <= 100_000,
                "行数上限必须是有限的正数，实际=" + FileController.MAX_EXCEL_ROWS);
    }
}
