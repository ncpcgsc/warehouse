package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.BoundedByteArrayOutputStream;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 快照恢复服务（v1.8.42 从 {@link BackupRestoreService} 拆分）。
 *
 * <p>职责：生成恢复计划、执行恢复、恢复前强制快照、风险拦截、历史兼容入口。
 */
@Service
@Slf4j
public class SnapshotRestoreService {

    /** v1.8.51 / CON-12：外部进程每路输出上限（1 MiB），异常刷屏不会 OOM */
    private static final int MAX_PROCESS_OUTPUT_BYTES = 1024 * 1024;

    /**
     * v1.8.51 / CON-12：有界流读取线程池，替代每次 {@code new Thread(...)}。
     * 原实现每次恢复起 2 个一次性线程，无上限、无复用、无关闭。
     */
    private final ExecutorService streamReaders = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "restore-stream-reader");
        t.setDaemon(true);
        return t;
    });

    @Autowired
    private com.sunlee.sys.service.MariadbDumpSupport mariadbDumpSupport;

    /** v1.8.77：dump 进程编排统一收敛到 MysqlDumpRunner（--result-file 主路径 + stdout 兜底） */
    @Autowired
    private MysqlDumpRunner mysqlDumpRunner;

    /**
     * v1.8.52 / T-02：统一时间源。
     *
     * <p>字段初值给 {@code systemDefaultZone()} 而非留 null：本类存在被直接
     * {@code new} 出来做纯单元测试的用法（Spring 不注入），留 null 会在
     * {@code LocalDate.now(clock)} 处 NPE。有 Spring 容器时 {@code @Autowired}
     * 覆盖为容器内的 {@code systemClock} Bean，语义完全一致。
     */
    @Autowired
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @Autowired
    private PasswordVerifyService passwordVerifyService;

    @Autowired
    private OneTimeCodeService oneTimeCodeService;

    @Autowired
    private DataPurgeService dataPurgeService;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Autowired
    private SnapshotPrecheckService precheckService;

    @Autowired
    private SnapshotQueryService queryService;

    /** v1.8.51 / CON-08·CON-09：恢复同样纳入维护闸门（含历史入口） */
    @Autowired
    private MaintenanceGate maintenanceGate;

    @PreDestroy
    public void shutdownStreamReaders() {
        streamReaders.shutdownNow();
    }

    /**
     * 校验登录密码 → 生成一次性确认码 → 返回目标快照预检、当前库行数与风险判定。
     */
    public Map<String, Object> buildPlan(String rawPwd, String file) {
        User user = SnapshotSupport.requireLogin();
        if (rawPwd == null || rawPwd.isEmpty()) {
            throw new BusinessException("请输入登录密码");
        }
        if (!passwordVerifyService.matchesCurrentUser(rawPwd)) {
            log.warn("[从快照恢复] 登录密码校验失败 userId={}", user.getId());
            throw new BusinessException("登录密码不正确，请重新输入");
        }
        File f = SnapshotSupport.resolveSnapshot(file);
        BackupRestoreService.Precheck pc = precheckService.precheckOf(f, SnapshotSupport.PRECHECK_TOTAL_BUDGET_BYTES);
        Map<String, Object> target = SnapshotSupport.baseRow(f);
        Map<String, Integer> current = queryService.currentCounts();
        Map<String, Object> rowMap = new LinkedHashMap<>();
        if (pc != null) {
            rowMap.putAll(pc.rows);
        }
        target.put("rows", rowMap);
        target.put("precheckNote", pc == null
                ? "文件过大，未做内容预检（行数未知）" : (pc.note == null ? "" : pc.note));
        precheckService.applyRisk(target, pc, current);

        String code = oneTimeCodeService.issue(OneTimeCodeService.SCOPE_RESTORE, user.getId());

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("db", dataPurgeService.loadDbConfig());
        plan.put("target", target);
        plan.put("current", current);
        plan.put("currentRows", dataPurgeService.describeTables());
        plan.put("confirmCode", code);
        plan.put("expireSeconds", OneTimeCodeService.CODE_TTL_SECONDS);
        plan.put("restoreNote", "恢复会用快照内容覆盖当前库的这 "
                + ExcelDataSchema.PURGE_SCOPE.size() + " 张表；执行前会自动生成一份"
                + "「恢复前快照」并把文件名返回给页面。");
        return plan;
    }

    /**
     * 执行恢复。校验顺序：登录态 → 文件名 → 风险拦截 → 确认码 → 强制快照 → 恢复。
     */
    public Map<String, Object> execute(String rawCode, String file, boolean ackRisk) {
        // v1.8.51 / CON-08：与导入/清空共用同一把锁，防止并发恢复与清库互踩 DDL。
        // 确认码消费放在锁内：抢锁失败时码不应被白白消耗。
        return maintenanceGate.runExclusive("从快照恢复", () -> {
            User user = SnapshotSupport.requireLogin();
            oneTimeCodeService.consume(OneTimeCodeService.SCOPE_RESTORE, user.getId(), rawCode);
            return restoreInternal(file, ackRisk, "确认码");
        });
    }

    /**
     * 历史接口 {@code /sys/backup/restore} 的入口。
     *
     * <p><b>v1.8.84 / P2-1：补登录密码二次校验</b>。修复前本入口只做
     * {@code requireLogin()} + 控制器层超管判断，是全项目<b>唯一</b>一条
     * 「无需再次证明身份即可覆盖全库」的路径：超管会话一旦被借用
     * （离开工位未锁屏 / 会话被劫持），单次 POST 即可用任意快照覆盖生产数据，
     * 而 {@code restore-plan} + {@code restore-execute} 这条主路径有
     * 「密码 + 一次性确认码」两道闸门 —— 同一业务动作出现两种安全口径。
     *
     * <p>校验放在闸门<b>之前</b>：密码错误时不应占用单飞锁，更不应触发
     * 恢复前强制快照。密码口径与 {@link #buildPlan} 完全同源
     * （同一个 {@link PasswordVerifyService}），不引入第二套判定。
     *
     * @param rawPwd  操作者本人登录密码（缺失即拒绝，fail-closed）
     * @param file    目标快照文件名（仅文件名）
     * @param ackRisk 是否已确认「数据大幅缩水」风险
     */
    public Map<String, Object> restoreLegacy(String rawPwd, String file, boolean ackRisk) {
        if (rawPwd == null || rawPwd.isEmpty()) {
            throw new BusinessException("请输入登录密码");
        }
        if (!passwordVerifyService.matchesCurrentUser(rawPwd)) {
            log.warn("[从快照恢复] 历史接口登录密码校验失败");
            throw new BusinessException("登录密码不正确，请重新输入");
        }
        // v1.8.51 / CON-08：历史接口无确认码，但同样必须受单飞闸门约束
        return maintenanceGate.runExclusive("从快照恢复（历史接口）", () -> {
            SnapshotSupport.requireLogin();
            return restoreInternal(file, ackRisk, "历史接口");
        });
    }

    /** 恢复主体：风险拦截 → 恢复前快照 → mariadb 覆盖 → 事后行数核对 */
    private Map<String, Object> restoreInternal(String file, boolean ackRisk, String via) {
        File snapshotFile = SnapshotSupport.resolveSnapshot(file);
        Map<String, Integer> current = queryService.currentCounts();
        BackupRestoreService.Precheck pc = precheckService.precheckOf(snapshotFile, SnapshotSupport.PRECHECK_TOTAL_BUDGET_BYTES);

        Map<String, Object> probe = new LinkedHashMap<>();
        precheckService.applyRisk(probe, pc, current);
        if ("high".equals(probe.get("risk")) && !ackRisk) {
            throw new BusinessException("已拦截：" + probe.get("riskNote")
                    + "。若确认要恢复到这份快照，请在页面确认风险后重试。");
        }

        File defaultsFile = null;
        File dumpLog = null;
        try {
            defaultsFile = mariadbDumpSupport.writeDefaultsFile("mariadb-res-");

            // v1.8.51 / CON-12：毫秒 + UUID，避免同秒双恢复生成同名 SQL 互相覆盖；
            // dump 日志按本次调用独立命名，异常路径保留供排查，成功路径清理。
            String stamp = LocalDateTime.now(clock).format(SnapshotSupport.FILE_STAMP_WITH_MILLIS);
            String token = UUID.randomUUID().toString().substring(0, 8);
            String preSnapName = "pre-restore_" + stamp + "_" + token + ".sql";
            String logName = "restore_" + stamp + "_" + token + ".log";
            File preSnap = new File(SnapshotSupport.backupDir(true), preSnapName);
            dumpLog = new File(SnapshotSupport.backupDir(false), logName);
            // restoreInternal 拆分（职责：前快照 → 覆盖导入 → 结果组装；异常文案与顺序逐字不变）
            createPreRestoreSnapshot(defaultsFile, preSnap, dumpLog, logName);
            Map<String, Object> importFailure = runRestoreImport(defaultsFile, snapshotFile, preSnapName, logName);
            if (importFailure != null) {
                return importFailure;
            }

            Map<String, Integer> after = queryService.currentCounts();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("file", snapshotFile.getName());
            result.put("preSnapshot", preSnapName);
            result.put("via", via);
            result.put("before", current);
            result.put("after", after);
            result.put("estimate", pc == null ? null : new LinkedHashMap<>(pc.rows));
            result.put("identity", identity());
            log.warn("[从快照恢复] 完成 via={} file={} preSnapshot={} before={} after={}",
                    via, snapshotFile.getName(), preSnapName, current, after);
            if (dumpLog.isFile() && !dumpLog.delete()) {
                log.debug("[从快照恢复] 成功路径未能清理 dump 日志: {}", dumpLog.getName());
            }
            return result;
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            log.error("数据恢复异常 file={}", file, e);
            throw new BusinessException("数据恢复异常: " + e.getMessage());
        } finally {
            if (defaultsFile != null && !defaultsFile.delete()) {
                log.warn("无法删除临时认证文件: {}", defaultsFile.getAbsolutePath());
            }
        }
    }

    /**
     * restoreInternal 拆分：恢复前强制快照（mariadb-dump）。
     *
     * <p>从主流程抽出，<b>行为逐字不变</b>：进程参数、300s 超时、输出上限、失败原因提取与
     * {@link BusinessException} 文案全部保留。主方法在 try 内调用，finally 仍负责清理
     * defaultsFile；dumpLog 的成功路径清理仍在主方法。
     *
     * <p>v1.8.77：进程编排下沉到 {@link MysqlDumpRunner}（主路径 {@code --result-file}，
     * 兜底 stdout 重定向）。语义不变——仍属「硬闸门」：dump 未产出非空文件即抛
     * {@link BusinessException} 并中止恢复，数据库不被改动。
     *
     * @throws BusinessException dump 超时/失败（数据库未被改动）
     */
    private void createPreRestoreSnapshot(File defaultsFile, File preSnap, File dumpLog, String logName)
            throws IOException, InterruptedException {
        MysqlDumpRunner.Result dump = mysqlDumpRunner.dumpToFile(
                mariadbDumpSupport.resolveBin("mariadb/bin/mariadb-dump.exe"),
                dbName(), preSnap, dumpLog, defaultsFile,
                300, TimeUnit.SECONDS,
                "--single-transaction", "--routines", "--triggers", "--events");
        if (dump.timedOut) {
            throw new BusinessException("恢复前快照超时（>300s），进程已强制终止，数据库未被改动");
        }
        if (!dump.ok) {
            int dc = dump.primaryExit;
            String reason = dump.reason();
            log.error("恢复前快照失败 dump={} reason={}，已中止恢复", dc, reason);
            throw new BusinessException("恢复前快照生成失败（dump退出=" + dc + "）"
                    + (reason.isEmpty() ? "" : "：" + reason)
                    + "。已中止恢复，数据库未被改动；请确认数据库已启动后重试（详见 backup/" + logName + "）");
        }
        log.info("恢复前快照已生成：{}（方式={} 大小={}B）", preSnap.getName(), dump.usedBy, dump.usedSize());
    }

    /**
     * restoreInternal 拆分：用快照覆盖当前库（mariadb 导入）。
     *
     * @return null = 导入成功；非 null = 失败返回体（含 preSnapshot 回退提示），主方法原样向上返回
     */
    private Map<String, Object> runRestoreImport(File defaultsFile, File snapshotFile,
                                                  String preSnapName, String logName)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(
                mariadbDumpSupport.resolveBin("mariadb/bin/mariadb.exe"),
                "--defaults-extra-file=" + defaultsFile.getAbsolutePath(),
                dbName());
        pb.redirectInput(snapshotFile);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        BoundedByteArrayOutputStream buf = new BoundedByteArrayOutputStream(MAX_PROCESS_OUTPUT_BYTES);
        Future<?> reader = streamReaders.submit(() -> {
            try (InputStream is = p.getInputStream()) {
                is.transferTo(buf);
            } catch (IOException e) {
                log.debug("读取恢复进程输出流中断（进程结束时属正常现象）", e);
            }
        });
        if (!p.waitFor(300, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            awaitReader(reader);
            throw new BusinessException("数据恢复超时（>300s），进程已强制终止；"
                    + "可用本次生成的 " + preSnapName + " 回退");
        }
        awaitReader(reader);
        int rc = p.exitValue();
        String out = buf.toString(StandardCharsets.UTF_8);
        if (rc != 0) {
            log.error("数据恢复失败 restore={} out={}", rc, out);
            return fail("数据恢复失败（恢复退出=" + rc + "），已中止；"
                    + "可用本次生成的 " + preSnapName + " 回退，详见 backup/" + logName, preSnapName);
        }
        return null;
    }

    /** 等待流读取任务收尾；超时/中断不阻断主流程（退出码才是判定依据） */
    private void awaitReader(Future<?> reader) {
        try {
            reader.get(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.debug("等待进程输出读取任务结束超时/中断（忽略）", e);
        }
    }

    /** 恢复失败时的返回体 */
    private Map<String, Object> fail(String message, String preSnapshot) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", false);
        r.put("message", message);
        r.put("preSnapshot", preSnapshot);
        return r;
    }

    /** 恢复后账本恒等式 */
    private Map<String, Object> identity() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stock", sumNumber("bus_stock"));
        m.put("goods", sumNumber("bus_goods"));
        return m;
    }

    private Object sumNumber(String table) {
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(number),0) FROM `" + table + "`", Object.class);
        } catch (Exception e) {
            return "n/a";
        }
    }

    /** 从 dump 的 stderr 日志中提取一行可读的失败原因 */
    private String dumpFailureReason(File errLog) {
        try {
            if (errLog == null || !errLog.isFile()) {
                return "";
            }
            // v1.8.78：逐行读取，命中即返回。原 readAllLines 会把整个 stderr 日志
            // 一次性载入内存（失败日志可能很大），而这里只需要第一条匹配行。
            try (java.io.BufferedReader reader = Files.newBufferedReader(
                    errLog.toPath(), StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String t = line.trim();
                    if (t.contains("Got error") || t.toLowerCase().contains("error")) {
                        return t.length() > 160 ? t.substring(0, 160) : t;
                    }
                }
            }
        } catch (Exception e) {
            log.debug("读取 dump 失败原因时出错（忽略，不影响主流程）", e);
        }
        return "";
    }

    /** 从 jdbc url 抽取库名 */
    private String dbName() {
        Object db = dataPurgeService.loadDbConfig().get("database");
        String s = db == null ? "" : String.valueOf(db);
        return s.isEmpty() ? "warehouse" : s;
    }

    /** 数据库连接配置（只读，密码脱敏）：直接委托 DataPurgeService，保证三处口径一致 */
    public Map<String, Object> loadDbConfig() {
        return dataPurgeService.loadDbConfig();
    }

    /** 供控制器判断前端是否需要在执行前勾选风险确认 */
    public boolean hasValidRestoreCode() {
        User user = WebUtils.currentUserOrNull();
        return user != null && oneTimeCodeService.hasValidCode(OneTimeCodeService.SCOPE_RESTORE, user.getId());
    }
}
