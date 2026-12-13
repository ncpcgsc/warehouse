package com.sunlee.sys.service;

import com.sunlee.sys.cache.CacheTxSupport;
import com.sunlee.sys.common.AppFileUtils;
import com.sunlee.sys.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;

/**
 * 上传图片的路径校验与事务后置文件操作（v1.8.72 / P0-1、P1-1）。
 *
 * <p>所有图片重命名/删除都必须经过本服务：
 * <ul>
 *   <li>路径必须落在上传目录内，拒绝 {@code ../} 与绝对路径；</li>
 *   <li>临时文件先在事务内改成最终路径写入数据库，提交后再重命名；</li>
 *   <li>旧图片只在事务提交后删除，校验失败或回滚不会丢图。</li>
 * </ul>
 */
@Service
@Slf4j
public class UploadImageService {

    /**
     * 校验图片路径并返回应落库的最终路径。
     *
     * <p>{@code _temp} 文件必须真实存在；若临时文件已不存在但最终文件存在，
     * 说明历史上已重命名成功，直接返回最终路径，避免重复更新时误报。
     */
    public String normalizeBoundPath(String imagePath) {
        if (imagePath == null || imagePath.isBlank() || AppFileUtils.isStaticImagePath(imagePath)) {
            return imagePath;
        }
        File file = safeFile(imagePath);
        if (imagePath.endsWith("_temp")) {
            String finalPath = imagePath.substring(0, imagePath.length() - "_temp".length());
            File target = safeFile(finalPath);
            if ((file == null || !file.isFile()) && (target == null || !target.isFile())) {
                throw new BusinessException("临时图片不存在或已被清理，请重新上传");
            }
            return finalPath;
        }
        return imagePath;
    }

    /** 事务提交后把临时图片重命名为最终路径；回滚时保留临时文件供清理任务处理。 */
    public void renameTemporaryAfterCommit(String submittedPath) {
        if (submittedPath == null || !submittedPath.endsWith("_temp")
                || AppFileUtils.isStaticImagePath(submittedPath)) {
            return;
        }
        CacheTxSupport.runAfterCommit(() -> {
            try {
                File source = safeFile(submittedPath);
                String finalPath = submittedPath.substring(0, submittedPath.length() - "_temp".length());
                File target = safeFile(finalPath);
                if (source == null || !source.isFile()) {
                    // normalizeBoundPath 已允许“最终文件已存在”的兼容场景。
                    if (target == null || !target.isFile()) {
                        log.warn("临时图片重命名跳过，源文件不存在: {}", submittedPath);
                    }
                    return;
                }
                if (target != null && target.exists()) {
                    log.warn("临时图片重命名跳过，目标已存在: {} -> {}", submittedPath, finalPath);
                    return;
                }
                if (!source.renameTo(target)) {
                    log.error("临时图片重命名失败: {} -> {}", submittedPath, finalPath);
                }
            } catch (Exception e) {
                log.error("临时图片重命名失败: {}", submittedPath, e);
            }
        });
    }

    /** 事务提交后删除旧图片；非法路径只记日志，绝不越出上传目录。 */
    public void deleteAfterCommit(String imagePath) {
        if (imagePath == null || imagePath.isBlank() || AppFileUtils.isStaticImagePath(imagePath)) {
            return;
        }
        CacheTxSupport.runAfterCommit(() -> {
            try {
                safeFile(imagePath);
                AppFileUtils.removeFileByPath(imagePath);
            } catch (Exception e) {
                // v1.8.81 / D1：safeFile() 把 IllegalArgumentException 包装成 BusinessException
                // 再抛出；只 catch IllegalArgumentException 会让非法路径异常逃逸出回调，
                // 中断同一事务登记的后续 afterCommit 动作。与本类 renameTemporaryAfterCommit
                // 保持一致，统一 catch(Exception)，非法路径只记 WARN 不扩散。
                log.warn("拒绝删除非法图片路径: {}", imagePath);
            }
        });
    }

    private static File safeFile(String path) {
        try {
            return AppFileUtils.resolveSafeFile(path);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("非法的图片路径");
        }
    }
}
