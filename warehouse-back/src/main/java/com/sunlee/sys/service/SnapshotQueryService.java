package com.sunlee.sys.service;

import com.sunlee.sys.config.ExcelDataSchema;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 快照查询服务（v1.8.42 从 {@link BackupRestoreService} 拆分）。
 *
 * <p>职责：列出 backup/ 下所有 .sql 快照、内容预检调度、当前库行数、可删性标注。
 */
@Service
public class SnapshotQueryService {

    @Autowired
    private SnapshotPrecheckService precheckService;

    @Autowired
    private DataPurgeService dataPurgeService;

    /**
     * 列出 backup/ 下所有 .sql 快照，并附带内容预检与风险判定。
     *
     * <p>返回行在原三列（name/size/sizeMB/lastModified）基础上新增：
     * {@code kind}/{@code kindNote}（按文件名前缀判断来源）、{@code rows}（关键表行数）、
     * {@code precheckNote}、{@code risk}（high/normal）、{@code riskNote}。
     */
    public List<Map<String, Object>> listSnapshots() {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<File> files = snapshotFiles();
        if (files.isEmpty()) {
            return rows;
        }

        Map<String, Integer> current = currentCounts();
        long budget = SnapshotSupport.PRECHECK_TOTAL_BUDGET_BYTES;
        for (File f : files) {
            Map<String, Object> row = SnapshotSupport.baseRow(f);
            BackupRestoreService.Precheck pc = precheckService.precheckOf(f, budget);
            if (pc == null) {
                budget -= SnapshotPrecheckService.MAX_PRECHECK_BYTES;
                row.put("rows", null);
                row.put("precheckNote", "文件超过 " + (SnapshotPrecheckService.MAX_PRECHECK_BYTES / 1048576)
                        + "MB 或超出本次扫描预算，未做内容预检");
                row.put("risk", "normal");
                row.put("riskNote", "");
            } else {
                if (pc.note == null) {
                    budget -= f.length();
                }
                Map<String, Object> rowMap = new LinkedHashMap<>(pc.rows);
                row.put("rows", rowMap);
                row.put("precheckNote", pc.note == null ? "" : pc.note);
                precheckService.applyRisk(row, pc, current);
            }
            rows.add(row);
        }
        // v1.8.28：整理删除的可删性由服务端统一标注
        applyDeletable(rows);
        return rows;
    }

    /** backup/ 下的全部 .sql 快照，按备份时间倒序 */
    public List<File> snapshotFiles() {
        File dir = SnapshotSupport.backupDir(false);
        if (!dir.isDirectory()) {
            return new ArrayList<>();
        }
        File[] files = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".sql"));
        if (files == null) {
            return new ArrayList<>();
        }
        List<File> list = new ArrayList<>(Arrays.asList(files));
        list.sort(Comparator.comparingLong(File::lastModified).reversed());
        return list;
    }

    /**
     * 逐份标注「这份快照能否被整理删除」，并给出不能删的原因（v1.8.28）。
     */
    void applyDeletable(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) {
            return;
        }
        int fullTotal = 0;
        for (Map<String, Object> r : rows) {
            if (SnapshotSupport.isFullBackup(String.valueOf(r.get("kind")))) {
                fullTotal++;
            }
        }
        for (Map<String, Object> r : rows) {
            String note;
            if (rows.size() == 1) {
                note = "这是备份目录里唯一的一份快照，删除后将失去全部回退点";
            } else if (fullTotal == 1 && SnapshotSupport.isFullBackup(String.valueOf(r.get("kind")))) {
                note = "这是唯一一份完整备份，删除后将失去找回完整数据的能力";
            } else {
                note = "";
            }
            r.put("deletable", note.isEmpty());
            r.put("deletableNote", note);
        }
    }

    /** 当前库关键表行数（表名 → 行数），用于与快照对比 */
    public Map<String, Integer> currentCounts() {
        Map<String, Integer> cur = new LinkedHashMap<>();
        for (Map<String, Object> t : dataPurgeService.describeTables()) {
            String name = String.valueOf(t.get("table"));
            if (ExcelDataSchema.PRECHECK_TABLES.containsKey(name)) {
                Object n = t.get("rows");
                cur.put(name, n instanceof Number num ? num.intValue() : -1);
            }
        }
        return cur;
    }
}
