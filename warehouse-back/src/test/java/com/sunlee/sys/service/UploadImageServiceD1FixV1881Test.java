package com.sunlee.sys.service;

import com.sunlee.sys.common.AppFileUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.io.File;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * v1.8.81 / D1：非法图片路径的“事务提交后删除”不得让异常逃逸出 afterCommit 回调。
 *
 * <p>背景：{@code deleteAfterCommit} 原先只 catch {@link IllegalArgumentException}，
 * 但 {@code safeFile()} 会把 {@code IllegalArgumentException} 包装成 {@code BusinessException}
 * 再抛出，导致非法路径（如 ../）在提交阶段抛异常，中断整条 afterCommit 回调链——
 * 同一事务登记的其它提交后动作（缓存失效、其它文件删除/重命名）会被连带跳过。
 *
 * <p>本断言给出独立期望值：无论非法路径还是正常路径，{@code triggerAfterCommit()}
 * 都必须正常完成；且非法路径下合法旧图片仍应被删除（证明回调链未中断）。
 */
class UploadImageServiceD1FixV1881Test {

    @TempDir
    Path tempDir;

    private String originalUploadPath;
    private UploadImageService service;

    @BeforeEach
    void setUp() {
        originalUploadPath = AppFileUtils.UPLOAD_PATH;
        AppFileUtils.UPLOAD_PATH = tempDir.toString() + File.separator;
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

    /** 非法路径的异常必须在 afterCommit 回调内部被消化，不得冒泡到 triggerAfterCommit。 */
    @Test
    void illegalPath_doesNotEscapeAfterCommitCallback() throws Exception {
        java.nio.file.Files.createDirectories(tempDir.resolve("2026-12-13"));
        java.nio.file.Files.write(tempDir.resolve("2026-12-13/old.png"), new byte[]{1});

        beginTransaction();
        service.deleteAfterCommit("../db.password");
        service.deleteAfterCommit("2026-12-13/old.png");

        assertDoesNotThrow(() -> TransactionSynchronizationUtils.triggerAfterCommit(),
                "非法路径异常不得逃逸，否则会中断后续 afterCommit 回调");

        assertEquals(false, java.nio.file.Files.exists(tempDir.resolve("2026-12-13/old.png")),
                "非法路径之后的合法删除回调仍须执行（证明回调链未中断）");
    }

    /** 活性断言：确认非法路径确实触发了 safeFile 的保护（否则上面的断言恒真无意义）。 */
    @Test
    void activity_illegalPathIsActuallyRejectedBySafeFile() {
        beginTransaction();
        org.junit.jupiter.api.Assertions.assertThrows(
                com.sunlee.sys.exception.BusinessException.class,
                () -> service.normalizeBoundPath("../db.password"),
                "活性断言：../ 路径必须真的被 safeFile 拒绝并包装为 BusinessException");
    }

    private static void beginTransaction() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
    }
}
