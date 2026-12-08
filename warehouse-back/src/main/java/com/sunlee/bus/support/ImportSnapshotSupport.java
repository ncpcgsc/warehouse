package com.sunlee.bus.support;

import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.service.MariadbDumpSupport;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

/**
 * Excel 覆盖导入 / 数据清空的「导入前快照」生成（v1.8.74 / P1-2 从
 * {@link com.sunlee.bus.service.impl.ExcelImportService} 平移）。
 *
 * <p>红线 35：外部 dump 子进程不可回滚，快照必须<b>在事务外</b>且先于一切写操作生成；
 * 本类不开启事务、不写业务表，失败一律返回 null 由调用方硬中止导入。
 *
 * <p>ExcelImportService 保留同名 public 方法作为薄委托，兼容 DataExcelService /
 * DataPurgeService 的既有调用与快照失败门禁测试。
 */
@Component
@Slf4j
public class ImportSnapshotSupport {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS");

    /** 与拆分前一致：字段初值给 systemDefaultZone()，避免脱离 Spring 容器直接 new 时 NPE。 */
    @Autowired
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @Autowired
    private MariadbDumpSupport mariadbDumpSupport;

    @Value("${spring.datasource.druid.url}")
    private String dbUrl;

    /**
     * 导出当前库为 SQL 快照，返回文件名；任何失败返回 null（调用方必须中止导入）。
     */
    public String snapshotCurrentDb(String prefix) {
        File backupDir = new File("backup");
        if (!backupDir.isDirectory()) {
            backupDir = new File(ExcelDataSchema.BACKUP_DIR, "backup");
            if (!backupDir.isDirectory() && !backupDir.mkdirs()) {
                log.warn("[Excel导入] 快照目录不可用，跳过快照：{}", backupDir.getAbsolutePath());
                return null;
            }
        }
        File defaultsFile = null;
        try {
            defaultsFile = mariadbDumpSupport.writeDefaultsFile("mariadb-xls-");
            // v1.8.51 / CON-12：毫秒 + UUID，避免同秒双快照生成同名文件互相覆盖；
            // dump 日志同样按本次调用独立命名，失败时保留供排查，成功时删除。
            String stamp = LocalDateTime.now(clock).format(STAMP);
            String token = java.util.UUID.randomUUID().toString().substring(0, 8);
            String name = prefix + "_" + stamp + "_" + token + ".sql";
            File dumpLog = new File(backupDir, "excel-import_" + stamp + "_" + token + ".log");
            ProcessBuilder pb = new ProcessBuilder(
                    mariadbDumpSupport.resolveBin("mariadb/bin/mariadb-dump.exe"),
                    "--defaults-extra-file=" + defaultsFile.getAbsolutePath(),
                    "--single-transaction", "--routines", "--triggers", "--events",
                    MariadbDumpSupport.dbNameFromUrl(dbUrl));
            pb.redirectOutput(new File(backupDir, name));
            pb.redirectError(dumpLog);
            Process p = pb.start();
            if (!p.waitFor(300, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                log.warn("[Excel导入] 快照超时(>300s)，将中止导入（未修改任何数据）");
                return null;
            }
            if (p.exitValue() != 0) {
                log.warn("[Excel导入] 快照失败 exit={}，将中止导入（未修改任何数据）", p.exitValue());
                return null;
            }
            log.info("[Excel导入] 导入前快照已生成：{}", name);
            if (dumpLog.isFile() && !dumpLog.delete()) {
                log.debug("[Excel导入] 成功的 dump 日志未能清理: {}", dumpLog.getName());
            }
            return name;
        } catch (Exception e) {
            log.warn("[Excel导入] 快照异常，将中止导入（未修改任何数据）", e);
            return null;
        } finally {
            if (defaultsFile != null && !defaultsFile.delete()) {
                log.warn("无法删除临时认证文件: {}", defaultsFile.getAbsolutePath());
            }
        }
    }
}
