package com.sunlee.sys.config;

import com.sunlee.sys.common.AppFileUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Predicate;

/**
 * 清理上传后未绑定到商品/用户的临时图片（v1.8.72 / P1-4）。
 *
 * <p>只删除超过保留时间、文件名以 {@code _temp} 结尾、且数据库中没有引用的文件。
 * 数据库引用检查失败时按“仍被引用”处理，宁可漏删也不误删。
 */
@Component
@Slf4j
public class UploadTempFileCleaner {

    @Value("${warehouse.upload.temp-cleanup-enabled:true}")
    private boolean enabled = true;

    @Value("${warehouse.upload.temp-retention-hours:24}")
    private long retentionHours = 24;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Scheduled(cron = "${warehouse.upload.temp-cleanup-cron:0 20 3 * * ?}")
    public void scheduledCleanup() {
        if (!enabled) {
            return;
        }
        try {
            int deleted = cleanup(AppFileUtils.resolveSafeFile(".").toPath(),
                    Duration.ofHours(Math.max(1, retentionHours)), Clock.systemDefaultZone(), this::isReferenced);
            if (deleted > 0) {
                log.info("[上传临时文件] 清理 {} 个未引用临时图片", deleted);
            }
        } catch (Exception e) {
            log.error("[上传临时文件] 清理失败，已安全跳过", e);
        }
    }

    /** 包级可见供确定性单测；生产路径传入数据库引用检查。 */
    int cleanup(Path root, Duration retention, Clock clock, Predicate<String> referenced) throws IOException {
        if (root == null || !Files.isDirectory(root)) {
            return 0;
        }
        long cutoff = clock.millis() - retention.toMillis();
        int[] deleted = {0};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String name = file.getFileName().toString();
                if (attrs.isRegularFile() && name.endsWith("_temp")
                        && attrs.lastModifiedTime().toMillis() < cutoff) {
                    String relative = root.relativize(file).toString().replace('\\', '/');
                    if (!referenced.test(relative)) {
                        Files.deleteIfExists(file);
                        deleted[0]++;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                log.warn("[上传临时文件] 无法访问路径，跳过: {}", file);
                return FileVisitResult.CONTINUE;
            }
        });
        return deleted[0];
    }

    private boolean isReferenced(String relativePath) {
        try {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT (SELECT COUNT(*) FROM bus_goods WHERE goodsimg = ?)"
                            + " + (SELECT COUNT(*) FROM sys_user WHERE imgpath = ?)",
                    Integer.class, relativePath, relativePath);
            return count != null && count > 0;
        } catch (Exception e) {
            log.error("[上传临时文件] 引用检查失败，保守保留文件: {}", relativePath, e);
            return true;
        }
    }
}
