package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 快照内容预检服务（v1.8.42 从 {@link BackupRestoreService} 拆分）。
 *
 * <p>职责：解析 .sql 快照里关键表的行数、维护预检缓存、判定「数据缩水」风险。
 */
@Service
@Slf4j
public class SnapshotPrecheckService {

    /** dump 中 INSERT 语句的起始行 */
    private static final Pattern INSERT_START =
            Pattern.compile("^INSERT\\s+INTO\\s+`?([A-Za-z0-9_]+)`?\\s+VALUES\\s*", Pattern.CASE_INSENSITIVE);

    /** 单份快照做内容预检的大小上限：超过则跳过预检 */
    public static final long MAX_PRECHECK_BYTES = 32L * 1024 * 1024;

    /** 预检缓存上限（条目数），超出后淘汰最久未使用的一条 */
    public static final int PRECHECK_CACHE_MAX = 256;

    /** 「数据大幅缩水」判定：快照行数不足当前行数的 1/10，且至少少了 10 行 */
    private static final int SHRINK_MIN_DELTA = 10;
    private static final int SHRINK_DIVISOR = 10;

    /** 预检缓存：文件名|大小|mtime → 解析结果（mtime 变化即失效） */
    private Map<String, BackupRestoreService.Precheck> precheckCache;

    /**
     * 注入外部缓存。未注入时自动创建默认 LRU 缓存。
     */
    void setCache(Map<String, BackupRestoreService.Precheck> cache) {
        this.precheckCache = cache != null ? cache : createCache();
    }

    /**
     * 默认预检缓存（v1.8.48 C4 与 {@link BackupRestoreService#precheckCache} 对齐：
     * Caffeine + maximumSize + 同步维护，替代 Collections.synchronizedMap(LinkedHashMap)）。
     */
    private Map<String, BackupRestoreService.Precheck> createCache() {
        return com.github.benmanes.caffeine.cache.Caffeine.newBuilder()
                .maximumSize(PRECHECK_CACHE_MAX)
                .executor(Runnable::run)
                .<String, BackupRestoreService.Precheck>build()
                .asMap();
    }

    /**
     * 解析快照中关键表的行数。
     */
    public BackupRestoreService.Precheck parsePrecheck(File f) {
        Map<String, Integer> rows = new LinkedHashMap<>();
        for (String t : ExcelDataSchema.PRECHECK_TABLES.keySet()) {
            rows.put(t, 0);
        }
        Set<String> present = new java.util.LinkedHashSet<>();
        long scanned = 0;
        boolean sizeCapped = false;
        String curTable = null;
        int depth = 0;
        int tuples = 0;
        boolean inStr = false;
        char quote = 0;
        try (BufferedReader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                scanned += line.length() + 1L;
                if (scanned > MAX_PRECHECK_BYTES) {
                    sizeCapped = true;
                    break;
                }
                int pos = 0;
                if (curTable == null) {
                    Matcher m = INSERT_START.matcher(line);
                    if (!m.find()) {
                        continue;
                    }
                    curTable = m.group(1);
                    pos = m.end();
                }
                boolean interesting = rows.containsKey(curTable);
                if (interesting) {
                    present.add(curTable);
                }
                boolean end = false;
                for (int i = pos; i < line.length(); i++) {
                    char c = line.charAt(i);
                    if (inStr) {
                        if (c == '\\') {
                            i++;
                        } else if (c == quote) {
                            inStr = false;
                        }
                        continue;
                    }
                    if (c == '\'' || c == '"') {
                        inStr = true;
                        quote = c;
                    } else if (c == '(') {
                        if (depth == 0 && interesting) {
                            tuples++;
                        }
                        depth++;
                    } else if (c == ')') {
                        if (depth > 0) {
                            depth--;
                        }
                    } else if (c == ';' && depth == 0) {
                        end = true;
                        break;
                    }
                }
                if (end) {
                    if (interesting) {
                        rows.merge(curTable, tuples, Integer::sum);
                    }
                    curTable = null;
                    depth = 0;
                    tuples = 0;
                    inStr = false;
                }
            }
        } catch (Exception e) {
            log.warn("[从快照恢复] 内容预检失败 file={} err={}", f.getName(), e.getMessage());
            return new BackupRestoreService.Precheck(rows, present, false, "内容预检失败，行数仅供参考");
        }
        boolean tailOpen = false;
        if (curTable != null) {
            if (rows.containsKey(curTable)) {
                rows.merge(curTable, tuples, Integer::sum);
            }
            tailOpen = true;
        }
        boolean truncated = sizeCapped || tailOpen;
        String note = null;
        if (sizeCapped) {
            note = "仅扫描前 " + (MAX_PRECHECK_BYTES / 1048576) + "MB，行数为部分统计，不参与缩水判定";
        } else if (tailOpen) {
            note = "文件末尾缺少收尾分号（快照可能不完整），行数为部分统计，不参与缩水判定";
        }
        return new BackupRestoreService.Precheck(rows, present, truncated, note);
    }

    /**
     * 取预检结果（带缓存）。
     *
     * @param budget 剩余扫描预算；不足时返回 null 表示本次跳过预检
     */
    public BackupRestoreService.Precheck precheckOf(File f, long budget) {
        long size = f.length();
        if (size > MAX_PRECHECK_BYTES || size > budget) {
            return null;
        }
        String key = f.getName() + "|" + size + "|" + f.lastModified();
        BackupRestoreService.Precheck cached = precheckCache.get(key);
        if (cached != null) {
            return cached;
        }
        BackupRestoreService.Precheck pc = parsePrecheck(f);
        precheckCache.put(key, pc);
        return pc;
    }

    /** 把风险判定写入行 Map（无预检结果视为未知，不拦截） */
    public void applyRisk(Map<String, Object> row, BackupRestoreService.Precheck pc, Map<String, Integer> current) {
        List<String> missingTables = new ArrayList<>();
        List<String> shrinkParts = new ArrayList<>();
        if (pc != null && !pc.truncated) {
            for (Map.Entry<String, String> e : ExcelDataSchema.PRECHECK_TABLES.entrySet()) {
                String table = e.getKey();
                Integer cur = current.get(table);
                Integer snap = pc.rows.get(table);
                if (!pc.present.contains(table)) {
                    if (cur != null && cur > 0) {
                        missingTables.add(e.getValue());
                    }
                    continue;
                }
                if (cur == null || snap == null || cur <= 0 || snap >= cur) {
                    continue;
                }
                long delta = (long) cur - snap;
                if (delta >= SHRINK_MIN_DELTA && (long) snap * SHRINK_DIVISOR < cur) {
                    shrinkParts.add(e.getValue() + " " + cur + " → " + snap);
                }
            }
        }
        if (!missingTables.isEmpty()) {
            row.put("risk", "high");
            row.put("riskNote", "该快照不含「" + String.join("、", missingTables)
                    + "」的数据，不是完整备份：恢复它生效后这些数据不会回来"
                    + (shrinkParts.isEmpty() ? "" : "；同时 " + String.join("、", shrinkParts) + " 会大幅减少")
                    + "。若目的是找回被清空的数据，请改选来源为「清空前」的完整快照");
        } else if (!shrinkParts.isEmpty()) {
            row.put("risk", "high");
            row.put("riskNote", "恢复到该快照后数据将大幅缩水（" + String.join("、", shrinkParts)
                    + "），疑似测试态快照，请确认它不是你要恢复的那一份");
        } else {
            row.put("risk", "normal");
            row.put("riskNote", "");
        }
    }
}
