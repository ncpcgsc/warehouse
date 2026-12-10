package com.sunlee.sys.service;

import com.sunlee.sys.config.ExcelDataSchema;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

/**
 * MariaDB 命令行进程支撑组件（v1.8.38 L1 渐进拆分）。
 *
 * <p>把 {@code mariadb-dump} / {@code mariadb} 命令行执行所依赖的<b>无状态工具三件套</b>
 * —— 二进制绝对路径解析、临时认证文件写入、jdbc url 库名抽取 —— 从
 * {@link DataExcelService} 与 {@link BackupRestoreService} 两处<b>逐字重复</b>的实现中
 * 收敛到单一实现源。
 *
 * <p><b>为什么只抽工具、不抽进程编排</b>：两处对 dump 的语义不同 ——
 * {@code DataExcelService} 的导入前快照是「尽力而为，失败仅告警不阻断」；
 * {@code BackupRestoreService} 的恢复前快照是「硬闸门，失败即中止恢复」。
 * 超时 / 退出码 / 错误文案随语义不同而不同，仍由各自调用方负责；
 * 本组件只提供二者可共享的纯工具方法，避免把不同语义强行揉进一个进程编排类。
 */
@Component
public class MariadbDumpSupport {

    @Value("${spring.datasource.druid.username:root}")
    private String dbUser;

    /**
     * v1.8.74 / P0-1：去掉默认口令，与 jar 内 application.yml 的
     * {@code password: ${DB_PASSWORD}}（无默认值，fail-closed）保持一致。
     *
     * <p>原为 {@code ${spring.datasource.druid.password:123456}}：当 yml 该行被覆盖或移除时，
     * 会静默回退到弱口令，且启动期无任何告警 —— 与 fail-closed 语义矛盾。
     * 现无默认值：缺失即启动失败，与凭证分发门禁（v1.8.69/v1.8.71）同口径。
     */
    @Value("${spring.datasource.druid.password}")
    private String dbPassword;

    /**
     * 绝对路径优先、回落相对路径（兼容「安装目录启动」与「运行目录启动」两种方式）。
     *
     * <p>与 {@code DataBackupController} / 两处旧实现逐字一致；统一到这里后新启动方式
     * 只需改一处。
     */
    public String resolveBin(String relative) {
        return resolveBinStatic(relative);
    }

    /**
     * {@link #resolveBin(String)} 的静态版本。
     *
     * <p>v1.8.77：{@link MysqlDumpRunner} 是无状态组件，需要在无 Spring 注入的
     * 情况下解析二进制路径，故把「绝对路径优先、回落相对路径」这段纯逻辑提为静态。
     * 实例方法保留原签名并委托至此，避免破坏既有调用点。
     */
    public static String resolveBinStatic(String relative) {
        File abs = new File(ExcelDataSchema.BACKUP_DIR, relative);
        return abs.isFile() ? abs.getAbsolutePath() : relative;
    }

    /**
     * 写入临时 MariaDB 认证文件，返回其绝对路径（用完需删除）。
     *
     * <p>临时认证文件用于避免账号密码出现在进程命令行（命令行可见于任务管理器/审计日志）。
     * 内容固定为 {@code [client]\nuser=…\npassword=…\n}，与两处旧实现逐字一致；
     * 仅文件所有者可读写，写入后立即收紧权限。
     *
     * <p>v1.8.77：{@code File.createTempFile} 依赖 {@code java.io.tmpdir}，而该目录
     * 可能被系统或宿主应用清理（现场即出现过临时目录消失）。一旦不可用，
     * {@code createTempFile} 抛 {@code IOException}，快照会直接以「快照异常」中止。
     * 现回退到安装目录 {@code backup/}（该目录由系统自身创建，必然可用），
     * 避免临时目录这一外部依赖成为单点故障。
     *
     * @param tempPrefix {@link File#createTempFile(String, String)} 的前缀（两处旧实现
     *                   分别用 {@code mariadb-xls-} 与 {@code mariadb-res-} 区分来源）
     */
    public File writeDefaultsFile(String tempPrefix) throws IOException {
        File f;
        try {
            f = File.createTempFile(tempPrefix, ".cnf");
        } catch (IOException e) {
            File fallbackDir = new File(ExcelDataSchema.BACKUP_DIR, "backup");
            if (!fallbackDir.isDirectory() && !fallbackDir.mkdirs() && !fallbackDir.isDirectory()) {
                throw new IOException("临时认证文件创建失败：java.io.tmpdir 不可用（"
                        + System.getProperty("java.io.tmpdir") + "）且回退目录不可创建："
                        + fallbackDir.getAbsolutePath(), e);
            }
            f = File.createTempFile(tempPrefix, ".cnf", fallbackDir);
        }
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write("[client]\n");
            w.write("user=" + dbUser + "\n");
            w.write("password=" + dbPassword + "\n");
        }
        // 仅文件所有者可读写
        f.setReadable(false, false);
        f.setReadable(true, true);
        f.setWritable(false, false);
        f.setWritable(true, true);
        return f;
    }

    /**
     * 从 jdbc url 抽取库名（{@code jdbc:mysql://host:port/db?params → db}）。
     *
     * <p>纯函数（static），供 {@code DataExcelService} 等持有原始 {@code spring.datasource}
     * url 的调用方复用；{@code BackupRestoreService} 因必须与「清空数据 / 连接配置」卡片
     * 口径完全一致，继续从 {@code DataPurgeService#loadDbConfig()} 取库名，不走本方法。
     */
    public static String dbNameFromUrl(String dbUrl) {
        if (dbUrl == null) {
            return "warehouse";
        }
        int lastSlash = dbUrl.lastIndexOf('/');
        String segment = dbUrl.substring(lastSlash + 1);
        int q = segment.indexOf('?');
        return q > 0 ? segment.substring(0, q) : segment;
    }
}
