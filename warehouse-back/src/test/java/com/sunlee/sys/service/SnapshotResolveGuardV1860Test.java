package com.sunlee.sys.service;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * v1.8.60：{@code SnapshotSupport.resolveSnapshot} 符号链接与真实路径加固。
 *
 * <p><b>断言有效性</b>：{@code symlinkToOutsideFileIsRejected} 是真正的拦截点——
 * 修复前 {@code File.isFile()} 会跟随符号链接，指向备份目录之外的真实文件同样返回 true，
 * 方法会<b>正常返回</b>该文件而不抛异常，本用例必然 FAIL。修复后显式拒绝。
 */
@DisplayName("v1.8.60 快照文件解析加固")
class SnapshotResolveGuardV1860Test {

    @Test
    @DisplayName("★ 文件名白名单仍拦截路径穿越与非 .sql 名（既有防线未回归）")
    void rejectsIllegalNames() {
        assertThrows(BusinessException.class, () -> SnapshotSupport.resolveSnapshot("../x.sql"));
        assertThrows(BusinessException.class, () -> SnapshotSupport.resolveSnapshot("..\\x.sql"));
        assertThrows(BusinessException.class, () -> SnapshotSupport.resolveSnapshot("x.txt"));
        assertThrows(BusinessException.class, () -> SnapshotSupport.resolveSnapshot(null));
    }

    @Test
    @DisplayName("★ 文件不存在仍报「备份文件不存在」（报错语义未变）")
    void missingFileKeepsMessage() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> SnapshotSupport.resolveSnapshot("zz_v1860_absent_" + System.nanoTime() + ".sql"));
        assertTrue(ex.getMessage().contains("备份文件不存在"), "实际=" + ex.getMessage());
    }

    @Test
    @DisplayName("★ 备份目录内的普通文件仍可解析（未误伤正常路径）")
    void normalFileStillResolves() throws Exception {
        File dir = SnapshotSupport.backupDir(false);
        assumeTrue(dir.isDirectory(), "backup 目录不存在，跳过");
        File f = new File(dir, "zz_v1860_probe_" + System.nanoTime() + ".sql");
        try {
            Files.write(f.toPath(), "-- v1.8.60 probe\n".getBytes("UTF-8"));
            File resolved = SnapshotSupport.resolveSnapshot(f.getName());
            assertEquals(f.getCanonicalFile(), resolved.getCanonicalFile());
        } finally {
            Files.deleteIfExists(f.toPath());
        }
    }

    @Test
    @DisplayName("★ 指向备份目录外真实文件的符号链接被拒绝（修复前会被放行）")
    void symlinkToOutsideFileIsRejected() throws Exception {
        File dir = SnapshotSupport.backupDir(false);
        assumeTrue(dir.isDirectory(), "backup 目录不存在，跳过");
        Path outside = Files.createTempFile("zz_v1860_outside_", ".sql");
        Path link = new File(dir, "zz_v1860_link_" + System.nanoTime() + ".sql").toPath();
        try {
            try {
                Files.createSymbolicLink(link, outside);
            } catch (Exception e) {
                assumeTrue(false, "当前环境不允许创建符号链接，跳过：" + e.getMessage());
            }
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> SnapshotSupport.resolveSnapshot(link.getFileName().toString()));
            assertTrue(ex.getMessage().contains("符号链接"), "实际=" + ex.getMessage());
        } finally {
            Files.deleteIfExists(link);
            Files.deleteIfExists(outside);
        }
    }
}
