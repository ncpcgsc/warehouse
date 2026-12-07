package com.sunlee.sys.service;

import com.sunlee.sys.common.AppFileUtils;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.72 / P1-1：图片副作用必须晚于事务提交，回滚时不得重命名或删除文件。
 */
class UploadImageServiceTransactionV1872Test {

    @TempDir
    Path tempDir;

    private String originalUploadPath;
    private UploadImageService service;

    @BeforeEach
    void setUp() throws Exception {
        originalUploadPath = AppFileUtils.UPLOAD_PATH;
        AppFileUtils.UPLOAD_PATH = tempDir.toString() + File.separator;
        Files.createDirectories(tempDir.resolve("2026-12-07"));
        service = new UploadImageService();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        if (TransactionSynchronizationManager.hasResource(TransactionSynchronizationManager.class)) {
            TransactionSynchronizationManager.clear();
        }
        AppFileUtils.UPLOAD_PATH = originalUploadPath;
    }

    @Test
    void commit_renamesTempAndDeletesOldOnlyAfterCommit() throws Exception {
        Path temp = Files.write(tempDir.resolve("2026-12-07/new_temp"), new byte[]{1});
        Path target = tempDir.resolve("2026-12-07/new");
        Path old = Files.write(tempDir.resolve("2026-12-07/old.png"), new byte[]{1});

        beginTransaction();
        assertEquals("2026-12-07/new", service.normalizeBoundPath("2026-12-07/new_temp"));
        service.renameTemporaryAfterCommit("2026-12-07/new_temp");
        service.deleteAfterCommit("2026-12-07/old.png");

        assertTrue(Files.exists(temp), "提交前临时文件必须保留");
        assertTrue(Files.exists(old), "提交前旧图片必须保留");

        TransactionSynchronizationUtils.triggerAfterCommit();

        assertFalse(Files.exists(temp), "提交后临时文件应重命名");
        assertTrue(Files.exists(target), "提交后最终图片应存在");
        assertFalse(Files.exists(old), "提交后旧图片应删除");
    }

    @Test
    void rollback_keepsBothTempAndOldFiles() throws Exception {
        Path temp = Files.write(tempDir.resolve("2026-12-07/new_temp"), new byte[]{1});
        Path old = Files.write(tempDir.resolve("2026-12-07/old.png"), new byte[]{1});

        beginTransaction();
        service.renameTemporaryAfterCommit("2026-12-07/new_temp");
        service.deleteAfterCommit("2026-12-07/old.png");

        TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertTrue(Files.exists(temp), "回滚不得重命名临时文件");
        assertTrue(Files.exists(old), "回滚不得删除旧图片");
    }

    @Test
    void normalizeBoundPath_rejectsTraversal() {
        beginTransaction();
        assertThrows(BusinessException.class, () -> service.normalizeBoundPath("../db.password"));
    }

    private static void beginTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }
}
