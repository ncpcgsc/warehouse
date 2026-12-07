package com.sunlee.sys.common;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.72 / P0-1：上传目录边界必须是硬约束。
 *
 * <p>修复前 {@code removeFileByPath("../outside.txt")} 会直接删除上传目录之外的文件；
 * 本测试用真实临时目录复现，避免只做源码字符串断言。
 */
class AppFileUtilsPathSafetyV1872Test {

    @TempDir
    Path tempDir;

    @Test
    void removeFileByPath_mustNotDeleteOutsideUploadRoot() throws Exception {
        Path uploadRoot = Files.createDirectories(tempDir.resolve("upload"));
        Path outside = tempDir.resolve("outside.txt");
        Files.writeString(outside, "must-survive");

        String original = AppFileUtils.UPLOAD_PATH;
        AppFileUtils.UPLOAD_PATH = uploadRoot.toString() + File.separator;
        try {
            AppFileUtils.removeFileByPath("../outside.txt");
            assertTrue(Files.exists(outside), "路径穿越不得删除上传目录之外的文件");
        } finally {
            AppFileUtils.UPLOAD_PATH = original;
        }
    }

    @Test
    void removeFileByPath_mustNotDeleteAbsolutePath() throws Exception {
        Path outside = tempDir.resolve("absolute.txt");
        Files.writeString(outside, "must-survive");

        String original = AppFileUtils.UPLOAD_PATH;
        AppFileUtils.UPLOAD_PATH = Files.createDirectories(tempDir.resolve("upload")).toString() + File.separator;
        try {
            AppFileUtils.removeFileByPath(outside.toString());
            assertTrue(Files.exists(outside), "绝对路径不得被当作上传目录内文件删除");
        } finally {
            AppFileUtils.UPLOAD_PATH = original;
        }
    }
}
