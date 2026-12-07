package com.sunlee.sys.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.72 / P1-4：临时文件清理必须同时满足“过期 + 未引用”。
 */
class UploadTempFileCleanerV1872Test {

    @TempDir
    Path root;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-07T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void cleanup_deletesOnlyExpiredUnreferencedTempFiles() throws Exception {
        Path oldTemp = Files.write(root.resolve("old_temp"), new byte[]{1});
        Path recentTemp = Files.write(root.resolve("recent_temp"), new byte[]{1});
        Path referenced = Files.write(root.resolve("referenced_temp"), new byte[]{1});
        Path normal = Files.write(root.resolve("normal.png"), new byte[]{1});
        Files.setLastModifiedTime(oldTemp, FileTime.fromMillis(clock.millis() - Duration.ofDays(3).toMillis()));
        Files.setLastModifiedTime(referenced, FileTime.fromMillis(clock.millis() - Duration.ofDays(3).toMillis()));

        int deleted = new UploadTempFileCleaner().cleanup(root, Duration.ofHours(24), clock,
                relative -> relative.equals("referenced_temp"));

        assertEquals(1, deleted);
        assertFalse(Files.exists(oldTemp), "过期且未引用的临时文件应删除");
        assertTrue(Files.exists(recentTemp), "未过期的临时文件应保留");
        assertTrue(Files.exists(referenced), "仍被数据库引用的临时文件应保留");
        assertTrue(Files.exists(normal), "非临时文件不得删除");
    }
}
