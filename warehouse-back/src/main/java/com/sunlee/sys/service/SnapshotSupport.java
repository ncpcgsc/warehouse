package com.sunlee.sys.service;

import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

/**
 * 快照相关公共支撑（包级可见，无 Spring 状态）。
 *
 * <p>v1.8.42：从 {@link BackupRestoreService} 抽取文件/路径/分类/登录守卫等无状态工具，
 * 供 {@link SnapshotQueryService} / {@link SnapshotPrecheckService} /
 * {@link SnapshotRestoreService} / {@link SnapshotCleanupService} 复用。
 */
final class SnapshotSupport {

    private SnapshotSupport() {
    }

    /** 线程安全的日期格式化器 */
    static final DateTimeFormatter FILE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    static final DateTimeFormatter STAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /** v1.8.51 / CON-12：毫秒精度文件名（同秒双恢复不再生成同名 SQL 互相覆盖） */
    static final DateTimeFormatter FILE_STAMP_WITH_MILLIS = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    /** 快照文件名白名单：仅字母数字下划线连字符点 + .sql（禁止路径分隔符，防目录穿越） */
    static final Pattern SAFE_FILE_NAME = Pattern.compile("^[A-Za-z0-9_\\-\\.]+\\.sql$");

    /** 单次列表/恢复调用的预检总预算（字节） */
    static final long PRECHECK_TOTAL_BUDGET_BYTES = 256L * 1024 * 1024;

    /** 备份目录：优先运行目录下的 backup/，回落安装目录 {@code ExcelDataSchema.BACKUP_DIR}/backup */
    static File backupDir(boolean createIfMissing) {
        File d = new File("backup");
        if (d.isDirectory()) {
            return d;
        }
        File alt = new File(ExcelDataSchema.BACKUP_DIR, "backup");
        if (alt.isDirectory()) {
            return alt;
        }
        if (createIfMissing && !d.mkdirs() && !d.isDirectory()) {
            // 日志由调用方负责，这里只返回尝试后的目录
        }
        return d;
    }

    /**
     * 校验并解析快照文件。
     *
     * <p>四个层次都必须过：文件名白名单（防目录穿越）→ 必须是 backup/ 下的<b>普通文件</b>
     * → 真实路径仍位于备份目录内（防符号链接指向别处）→ 可读。任一项不过都抛业务异常，
     * 不做"尽力而为"的兜底。
     *
     * <p>v1.8.60：原实现只用 {@code File.isFile()}，而它<b>会跟随符号链接</b>——
     * 指向 backup/ 之外的软链接同样返回 true，与本方法 Javadoc 声称的防护不符。
     * 现补两层：① {@code Files.isSymbolicLink} 显式拒绝软链接；
     * ② 解析真实路径后要求其父目录就是备份目录本身，闭合文件系统层面的跳转。
     * 校验顺序刻意为「先判存在、再取真实路径」：备份目录不存在时仍返回
     * 「备份文件不存在」而非「不可访问」，保持既有报错语义不变。
     */
    static File resolveSnapshot(String file) {
        if (file == null || !SAFE_FILE_NAME.matcher(file).matches() || file.contains("..")) {
            throw new BusinessException("非法的备份文件名");
        }
        File dir = backupDir(false);
        File f = new File(dir, file);
        try {
            Path p = f.toPath();
            if (Files.isSymbolicLink(p)) {
                throw new BusinessException("备份文件不可为符号链接: " + file);
            }
            if (!Files.isRegularFile(p)) {
                throw new BusinessException("备份文件不存在: " + file);
            }
            // 真实路径校验：白名单挡「名字里的 ..」，toRealPath 挡「文件系统层面的跳转」
            File dirReal = dir.toPath().toRealPath().toFile();
            File realFile = p.toRealPath().toFile();
            if (!dirReal.equals(realFile.getParentFile())) {
                throw new BusinessException("备份文件不在备份目录内: " + file);
            }
            return realFile;
        } catch (IOException e) {
            throw new BusinessException("备份文件不可访问: " + file);
        }
    }

    /** 完整备份来源：清空 / 导入 / 恢复前由系统自动生成的三类 */
    static boolean isFullBackup(String kind) {
        return "purge".equals(kind) || "import".equals(kind) || "restore".equals(kind);
    }

    /** 按文件名前缀判断快照来源与语义 */
    static String[] classify(String name) {
        String n = name.toLowerCase();
        if (n.startsWith("pre-purge_")) {
            return new String[]{"purge", "清空数据前自动备份（完整数据，清空事故后应优先选它）"};
        }
        if (n.startsWith("pre-import_")) {
            return new String[]{"import", "导入数据前自动备份（完整数据）"};
        }
        if (n.startsWith("pre-restore_")) {
            return new String[]{"restore", "恢复数据前自动备份（完整数据）"};
        }
        if (n.startsWith("pre-qa") || n.contains("qa_") || n.contains("test")) {
            return new String[]{"test", "测试脚本生成（疑似测试态，勿用于生产恢复）"};
        }
        return new String[]{"other", "其它来源（请先核对内容预检行数再决定）"};
    }

    /** 字节 → MB（保留 2 位） */
    static double toMB(long bytes) {
        return Math.round(bytes * 100.0 / 1048576) / 100.0;
    }

    /** 行基础字段（保持 v1.8.23 起前端已在用的 4 个键：name/size/sizeMB/lastModified） */
    static java.util.Map<String, Object> baseRow(File f) {
        java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("name", f.getName());
        row.put("size", f.length());
        row.put("sizeMB", toMB(f.length()));
        row.put("lastModified", FILE_TIME_FORMATTER.format(
                LocalDateTime.ofInstant(Instant.ofEpochMilli(f.lastModified()), ZoneId.systemDefault())));
        String[] kind = classify(f.getName());
        row.put("kind", kind[0]);
        row.put("kindNote", kind[1]);
        return row;
    }

    /** 登录态守卫：未登录直接拒绝 */
    static User requireLogin() {
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            throw new BusinessException("登录状态已失效，请重新登录后再试");
        }
        return user;
    }
}
