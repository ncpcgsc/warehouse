package com.sunlee.sys.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * mariadb-dump 落盘执行器（v1.8.77 / P0-1）。
 *
 * <p><b>为什么抽出来</b>：导入前快照（{@link com.sunlee.bus.support.ImportSnapshotSupport}）
 * 与恢复前快照（{@link SnapshotRestoreService}）此前各自内联了一份
 * 「ProcessBuilder + redirectOutput(File) + waitFor + exitValue」编排。生产现场
 * （2026-12-10）连续 14 次快照失败、<b>exit=5 且 stdout/stderr 双 0 字节</b>：
 * 子进程继承到的输出句柄不可用 → 首次 write 即失败 → 错误信息本身也写不进
 * stderr → 静默退出。两处必须一并加固，故收敛为单一实现源。
 *
 * <p><b>核心改动：主路径改用 {@code --result-file}</b>。该模式下 mariadb-dump
 * <b>自己 fopen 目标文件并直接写入</b>，完全不经过「父进程继承的 stdout 句柄」，
 * 从机制上消除该类失败。已实测（同一 JRE / 同一 Spring 上下文 / 同一 fat jar /
 * 同一 Tomcat 工作线程）：exit=0 且产出 3,289,775 字节完整 dump。
 *
 * <p><b>兜底</b>：主路径失败时回退到原有 stdout 重定向方式；两路都失败才判定快照失败。
 *
 * <p><b>红线 35</b>：本类不开事务、不写业务表；外部 dump 子进程不可回滚，
 * 快照必须<b>在事务外</b>且先于一切写操作生成。失败一律由调用方硬中止。
 */
@Slf4j
@Component
public class MysqlDumpRunner {

    /** dump 超时上限（秒），与既有实现保持一致 */
    private static final int TIMEOUT_SECONDS = 300;

    /** 诊断信息中 stderr 截断长度（字节） */
    private static final int STDERR_DIAG_LIMIT = 2000;

    /**
     * 一次 dump 尝试的结果。
     *
     * <p>成功判定必须同时满足三项：{@code exit==0}、进程在超时内结束、
     * <b>目标文件存在且长度 &gt; 0</b>。最后一项是 v1.8.77 新增的加严口径——
     * 0 字节的「快照」等于没有快照（生产现场正是 0 字节），放行等于带病导入。
     */
    public static final class Attempt {
        /** 进程是否在超时内正常结束 */
        public final boolean finished;
        /** 是否因超时被强制终止 */
        public final boolean timeout;
        /** 退出码；超时强杀或启动失败时为 -1 */
        public final int exitCode;
        /** 目标文件大小；不存在时为 -1 */
        public final long targetSize;
        /** stderr 文本（截断） */
        public final String stderrText;

        Attempt(boolean finished, boolean timeout, int exitCode, long targetSize, String stderrText) {
            this.finished = finished;
            this.timeout = timeout;
            this.exitCode = exitCode;
            this.targetSize = targetSize;
            this.stderrText = stderrText == null ? "" : stderrText;
        }

        /** 成功：进程正常结束 + exit=0 + 目标文件非空 */
        public boolean isOk() {
            return finished && exitCode == 0 && targetSize > 0;
        }

        /** 简要描述，用于诊断文案 */
        String brief() {
            if (timeout) {
                return "超时(>" + TIMEOUT_SECONDS + "s)";
            }
            if (!finished) {
                return "未正常结束";
            }
            return "exit=" + exitCode + "/" + targetSize + "B";
        }
    }

    /**
     * 一次完整 dump（主路径 + 兜底）的结果。
     */
    public static final class Result {
        /** 是否成功 */
        public final boolean ok;
        /** 最终生效的产出方式：{@code result-file} / {@code stdout-redirect} / {@code none} */
        public final String usedBy;
        /** 主路径（--result-file）的退出码 */
        public final int primaryExit;
        /** 主路径产出的目标文件大小 */
        public final long primarySize;
        /** 兜底路径（stdout 重定向）的退出码；未执行时为 -1 */
        public final int fallbackExit;
        /** 兜底路径产出的目标文件大小；未执行时为 -1 */
        public final long fallbackSize;
        /** 主路径描述（含超时判定） */
        public final String primaryDesc;
        /** 兜底路径描述（含超时判定）；未执行时为 null */
        public final String fallbackDesc;
        /** 是否发生超时（任一路径） */
        public final boolean timedOut;
        /** 合并后的 stderr 文本（截断），供失败原因与日志使用 */
        public final String stderrText;

        Result(boolean ok, String usedBy, int primaryExit, long primarySize,
               int fallbackExit, long fallbackSize,
               String primaryDesc, String fallbackDesc, boolean timedOut, String stderrText) {
            this.ok = ok;
            this.usedBy = usedBy;
            this.primaryExit = primaryExit;
            this.primarySize = primarySize;
            this.fallbackExit = fallbackExit;
            this.fallbackSize = fallbackSize;
            this.primaryDesc = primaryDesc == null ? "" : primaryDesc;
            this.fallbackDesc = fallbackDesc == null ? null : fallbackDesc;
            this.timedOut = timedOut;
            this.stderrText = stderrText == null ? "" : stderrText;
        }

        /** 实际生效的产出大小 */
        public long usedSize() {
            if ("result-file".equals(usedBy)) {
                return primarySize;
            }
            if ("stdout-redirect".equals(usedBy)) {
                return fallbackSize;
            }
            return -1L;
        }

        /** 失败原因摘要（用于面向用户的报错文案与日志） */
        public String reason() {
            StringBuilder sb = new StringBuilder();
            sb.append("主路径(--result-file) ").append(primaryDesc);
            if (fallbackDesc != null) {
                sb.append("；兜底(stdout重定向) ").append(fallbackDesc);
            }
            String err = stderrText.trim();
            if (!err.isEmpty()) {
                sb.append("；stderr=").append(err.replace('\r', ' ').replace('\n', ' '));
            }
            return sb.toString();
        }
    }

    /**
     * 执行一次 dump，把目标库导出到 {@code target}。
     *
     * <p>主路径用 {@code --result-file}（dump 自写文件）；失败则回退到 stdout 重定向。
     * 两路都失败时，把 stderr 合并写入 {@code dumpLog}（供人工排查）。
     *
     * <p><b>参数与超时上限由调用方传入</b>：调用方是「要导出什么」的唯一真源
     * （二进制路径、dump 选项、库名、超时上限），本类只负责「怎么执行」。
     * 这样既避免两处调用点参数漂移，也保证既有静态门禁锚点
     * （{@code --single-transaction} / {@code 300, TimeUnit.SECONDS}）始终落在
     * 调用方源码里，不会因下沉而失效。
     *
     * @param bin           dump 可执行文件绝对路径（或相对路径）
     * @param dbName        目标库名
     * @param target        快照输出文件（.sql）
     * @param dumpLog       dump stderr 日志文件
     * @param defaultsFile  临时认证文件（生命周期归调用方管）
     * @param timeoutSeconds 超时上限（秒）
     * @param unit          超时时间单位
     * @param options       dump 选项（如 {@code --single-transaction --routines ...}）
     * @return 执行结果（永不为 null）
     */
    public Result dumpToFile(String bin, String dbName, File target, File dumpLog, File defaultsFile,
                              int timeoutSeconds, TimeUnit unit, String... options) {
        Attempt primary = attempt(bin, dbName, target, dumpLog, defaultsFile, timeoutSeconds, unit, options, true, "rf");
        if (primary.isOk()) {
            return new Result(true, "result-file", primary.exitCode, primary.targetSize,
                    -1, -1, primary.brief(), null, primary.timeout, primary.stderrText);
        }
        Attempt fallback = attempt(bin, dbName, target, dumpLog, defaultsFile, timeoutSeconds, unit, options, false, "so");
        String merged = mergeStderr(dumpLog, primary.stderrText, fallback.stderrText);
        boolean timedOut = primary.timeout || fallback.timeout;
        if (fallback.isOk()) {
            return new Result(true, "stdout-redirect", primary.exitCode, primary.targetSize,
                    fallback.exitCode, fallback.targetSize, primary.brief(), fallback.brief(), timedOut, merged);
        }
        Result failed = new Result(false, "none", primary.exitCode, primary.targetSize,
                fallback.exitCode, fallback.targetSize, primary.brief(), fallback.brief(), timedOut, merged);
        log.warn("[dump] 两条路径均失败：{}", failed.reason());
        return failed;
    }

    /**
     * 单次 dump 尝试。
     *
     * @param useResultFile true = 用 {@code --result-file} 让 dump 自己写文件；
     *                      false = 用 stdout 重定向到文件（v1.8.76 原方式）
     */
    private Attempt attempt(String bin, String dbName, File target, File dumpLog, File defaultsFile,
                            int timeoutSeconds, TimeUnit unit, String[] options,
                            boolean useResultFile, String tag) {
        File errFile = new File(dumpLog.getParentFile(), dumpLog.getName() + "." + tag);
        List<String> cmd = new ArrayList<>();
        cmd.add(bin);
        cmd.add("--defaults-extra-file=" + defaultsFile.getAbsolutePath());
        for (String opt : options) {
            cmd.add(opt);
        }
        if (useResultFile) {
            cmd.add("--result-file=" + target.getAbsolutePath());
        }
        cmd.add(dbName);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (useResultFile) {
            // --result-file 模式下 dump 不写 stdout，直接丢弃，避免继承句柄问题
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        } else {
            pb.redirectOutput(target);
        }
        pb.redirectError(errFile);

        boolean finished = false;
        boolean timeout = false;
        int exitCode = -1;
        try {
            Process p = pb.start();
            finished = p.waitFor(timeoutSeconds, unit);
            if (!finished) {
                timeout = true;
                p.destroyForcibly();
            } else {
                exitCode = p.exitValue();
            }
        } catch (IOException e) {
            log.warn("[dump] 启动 dump 子进程失败：{}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[dump] 等待 dump 子进程被中断");
        }
        long size = target.isFile() ? target.length() : -1L;
        String errText = readHead(errFile, STDERR_DIAG_LIMIT);
        if (errFile.isFile() && !errFile.delete()) {
            log.debug("[dump] 未能清理临时 stderr 文件: {}", errFile.getName());
        }
        return new Attempt(finished, timeout, exitCode, size, errText);
    }

    /**
     * 把两路尝试的 stderr 合并写入 dumpLog（人可读）。
     */
    private String mergeStderr(File dumpLog, String primaryErr, String fallbackErr) {
        StringBuilder sb = new StringBuilder();
        if (primaryErr != null && !primaryErr.trim().isEmpty()) {
            sb.append("[--result-file] ").append(primaryErr.trim()).append('\n');
        }
        if (fallbackErr != null && !fallbackErr.trim().isEmpty()) {
            sb.append("[stdout-redirect] ").append(fallbackErr.trim()).append('\n');
        }
        String merged = sb.toString();
        try (OutputStream os = new FileOutputStream(dumpLog, true)) {
            os.write(merged.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.debug("[dump] 写入 dump 日志失败: {}", e.toString());
        }
        return merged;
    }

    /** 读取文件开头最多 limit 字节并按 UTF-8 解码 */
    private static String readHead(File f, int limit) {
        if (f == null || !f.isFile() || f.length() == 0) {
            return "";
        }
        try (InputStream is = new FileInputStream(f)) {
            byte[] buf = new byte[limit];
            int n = is.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
