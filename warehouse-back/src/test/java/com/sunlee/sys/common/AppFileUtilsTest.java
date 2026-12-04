package com.sunlee.sys.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AppFileUtils 单元测试用例。
 * 覆盖 createNewFileName 的纯字符串逻辑（UUID 大写、后缀保留原样、多次调用唯一）
 * 以及 v1.1.4 修复的边界缺陷（无扩展名 / 点结尾 / null / 空 均不抛异常）。
 * renameFile / removeFileByPath 涉及文件系统，仅覆盖 null-safe 路径（不触碰磁盘）。
 */
class AppFileUtilsTest {

    @Test
    void createNewFileName_appendsUpperUuidAndKeepsOriginalSuffix() {
        String result = AppFileUtils.createNewFileName("photo.png");
        assertTrue(result.endsWith(".png"), "应保留原扩展名: " + result);
        // IdUtil.simpleUUID() 为 32 位字符串，toUpperCase() 仅作用于 UUID，后缀保留原样
        assertEquals(36, result.length(), "32 位 UUID + \".png\" 4 字符 = 36");
        String uuidPart = result.substring(0, 32);
        assertEquals(uuidPart.toUpperCase(), uuidPart, "UUID 部分应大写");
        assertEquals(".png", result.substring(32), "后缀保留原样");
    }

    @Test
    void createNewFileName_keepsLastDotForMultiExtension() {
        // 多扩展名应保留最后一个点之后的部分（避免误拆 .tar 为扩展名）
        String result = AppFileUtils.createNewFileName("archive.tar.gz");
        assertTrue(result.endsWith(".gz"), "应保留最后扩展名: " + result);
        assertEquals(35, result.length(), "32 位 UUID + \".gz\" 3 字符 = 35");
    }

    @Test
    void createNewFileName_eachCallProducesDifferentUuid() {
        String a = AppFileUtils.createNewFileName("x.txt");
        String b = AppFileUtils.createNewFileName("x.txt");
        assertNotEquals(a, b, "UUID 应保证每次调用不同，避免文件名冲突");
    }

    // ===== 以下为 v1.1.4 边界缺陷修复的回归防护 =====

    @Test
    void createNewFileName_noExtension_doesNotThrow() {
        // 修复前：lastIndexOf 返回 -1 → substring(-1) 抛 StringIndexOutOfBoundsException
        String result = assertDoesNotThrow(() -> AppFileUtils.createNewFileName("noext"));
        assertEquals(32, result.length(), "无扩展名时应仅返回 32 位 UUID");
    }

    @Test
    void createNewFileName_dotAtEnd_doesNotThrow() {
        // 以点结尾：不应把 "." 当作扩展名
        String result = assertDoesNotThrow(() -> AppFileUtils.createNewFileName("file."));
        assertEquals(32, result.length(), "以点结尾时应仅返回 32 位 UUID");
    }

    @Test
    void createNewFileName_nullOrEmpty_isSafe() {
        // 修复前：null 会在 substring 前触发 NPE
        String nullResult = assertDoesNotThrow(() -> AppFileUtils.createNewFileName(null));
        assertEquals(32, nullResult.length(), "null 文件名应安全返回 UUID 而非 NPE");
        String emptyResult = assertDoesNotThrow(() -> AppFileUtils.createNewFileName(""));
        assertEquals(32, emptyResult.length(), "空文件名应安全返回 UUID");
    }

    @Test
    void renameFile_nullOrEmpty_isSafe() {
        // 修复前：goodsImg 为 null 时 new File(...) 与 replace 均会 NPE
        assertNull(AppFileUtils.renameFile(null), "null 图片名应安全返回 null");
        assertEquals("", AppFileUtils.renameFile(""), "空图片名应安全返回空串");
    }
}