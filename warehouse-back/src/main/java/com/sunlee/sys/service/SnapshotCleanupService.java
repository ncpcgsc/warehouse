package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 快照整理服务（v1.8.42 从 {@link BackupRestoreService} 拆分）。
 *
 * <p>职责：删除选中的 .sql 快照文件，并执行「至少留一份快照 + 至少留一份完整备份」的集合守卫。
 */
@Service
@Slf4j
public class SnapshotCleanupService {

    /** 单次整理删除的快照份数上限 */
    private static final int MAX_DELETE_BATCH = 200;

    /** 拒绝信息里最多列举几个文件名 */
    private static final int MAX_LISTED_NAMES = 5;

    @Autowired
    private SnapshotQueryService queryService;

    /**
     * 整理快照：删除选中的 .sql 快照文件。
     */
    public Map<String, Object> deleteSnapshots(List<String> files) {
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            throw new BusinessException("登录状态已失效，请重新登录后再试");
        }
        Set<String> wanted = normalizeDeleteTargets(files);
        File dir = SnapshotSupport.backupDir(false);

        Map<String, File> targets = resolveDeleteTargets(dir, wanted);
        List<File> all = queryService.snapshotFiles();
        String rejected = checkDeleteGuard(all, wanted);
        if (rejected != null) {
            throw new BusinessException(rejected);
        }

        List<Map<String, Object>> deleted = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        long freed = 0;
        for (Map.Entry<String, File> e : targets.entrySet()) {
            String name = e.getKey();
            File f = e.getValue();
            long size = f.length();
            try {
                Files.delete(f.toPath());
                freed += size;
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("name", name);
                d.put("sizeMB", SnapshotSupport.toMB(size));
                d.put("kind", SnapshotSupport.classify(name)[0]);
                deleted.add(d);
            } catch (IOException ioe) {
                log.error("[整理快照] 删除失败 file={}", name, ioe);
                failed.add(name + "（" + (ioe.getMessage() == null ? "文件被占用" : ioe.getMessage()) + "）");
            }
        }

        List<File> left = queryService.snapshotFiles();
        long leftBytes = 0;
        int leftFull = 0;
        for (File f : left) {
            leftBytes += f.length();
            if (SnapshotSupport.isFullBackup(SnapshotSupport.classify(f.getName())[0])) {
                leftFull++;
            }
        }

        StringBuilder msg = new StringBuilder();
        if (deleted.isEmpty()) {
            msg.append("没有文件被删除");
        } else {
            msg.append("已删除 ").append(deleted.size()).append(" 份快照，释放 ")
                    .append(SnapshotSupport.toMB(freed)).append(" MB");
        }
        if (!failed.isEmpty()) {
            msg.append("；").append(failed.size()).append(" 份删除失败：").append(brief(failed));
        }
        msg.append("；备份目录剩余 ").append(left.size()).append(" 份（")
                .append(SnapshotSupport.toMB(leftBytes)).append(" MB），其中完整备份 ").append(leftFull).append(" 份");

        Map<String, Object> rest = new LinkedHashMap<>();
        rest.put("count", left.size());
        rest.put("sizeMB", SnapshotSupport.toMB(leftBytes));
        rest.put("fullBackups", leftFull);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", !deleted.isEmpty());
        out.put("deleted", deleted);
        out.put("deletedCount", deleted.size());
        out.put("freedMB", SnapshotSupport.toMB(freed));
        out.put("failed", failed);
        out.put("remaining", rest);
        out.put("message", msg.toString());
        log.warn("[整理快照] userId={} 选中={} 已删={} 失败={} 剩余={}份",
                user.getId(), targets.size(), deleted.size(), failed.size(), left.size());
        return out;
    }

    /**
     * 删除参数归一化：去空、去重、白名单校验、批量上限。
     */
    Set<String> normalizeDeleteTargets(List<String> files) {
        if (files == null || files.isEmpty()) {
            throw new BusinessException("请先选择要删除的快照文件");
        }
        if (files.size() > MAX_DELETE_BATCH) {
            throw new BusinessException("单次最多整理删除 " + MAX_DELETE_BATCH
                    + " 份快照（本次 " + files.size() + " 份），请分批进行");
        }
        Set<String> wanted = new LinkedHashSet<>();
        for (String f : files) {
            String name = f == null ? "" : f.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (!SnapshotSupport.SAFE_FILE_NAME.matcher(name).matches() || name.contains("..")) {
                throw new BusinessException("非法的备份文件名: " + name);
            }
            wanted.add(name);
        }
        if (wanted.isEmpty()) {
            throw new BusinessException("请先选择要删除的快照文件");
        }
        return wanted;
    }

    /**
     * 把待删文件名解析为真实文件，并做两层路径校验。
     */
    Map<String, File> resolveDeleteTargets(File dir, Set<String> names) {
        String dirCanonical;
        try {
            dirCanonical = dir.getCanonicalPath() + File.separator;
        } catch (IOException e) {
            throw new BusinessException("备份目录不可用，无法整理快照");
        }
        Map<String, File> targets = new LinkedHashMap<>();
        for (String name : names) {
            File f = new File(dir, name);
            try {
                if (!f.getCanonicalPath().startsWith(dirCanonical)) {
                    throw new BusinessException("非法的备份文件路径: " + name);
                }
            } catch (IOException e) {
                throw new BusinessException("无法解析备份文件路径: " + name);
            }
            if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                throw new BusinessException("备份文件不存在或不是普通文件: " + name);
            }
            targets.put(name, f);
        }
        return targets;
    }

    /**
     * 整理删除的守卫判定。
     *
     * @return {@code null} 表示允许删除；否则为拒绝原因
     */
    String checkDeleteGuard(List<File> all, Set<String> deleting) {
        Set<String> allNames = new LinkedHashSet<>();
        for (File f : all) {
            allNames.add(f.getName());
        }
        List<String> missing = new ArrayList<>();
        for (String n : deleting) {
            if (!allNames.contains(n)) {
                missing.add(n);
            }
        }
        if (!missing.isEmpty()) {
            return "以下备份文件已不在备份目录中（请刷新列表后重试）：" + brief(missing);
        }

        List<File> remaining = new ArrayList<>();
        for (File f : all) {
            if (!deleting.contains(f.getName())) {
                remaining.add(f);
            }
        }
        if (remaining.isEmpty()) {
            return "拒绝删除：这 " + deleting.size()
                    + " 份是备份目录里的全部快照，删完将失去任何回退点；请至少保留一份。";
        }
        for (File f : remaining) {
            if (SnapshotSupport.isFullBackup(SnapshotSupport.classify(f.getName())[0])) {
                return null;
            }
        }
        List<String> deletedFull = new ArrayList<>();
        for (String n : deleting) {
            if (SnapshotSupport.isFullBackup(SnapshotSupport.classify(n)[0])) {
                deletedFull.add(n);
            }
        }
        return "拒绝删除：本次选中了备份目录里全部完整备份（" + brief(deletedFull)
                + "），删完将失去找回完整数据的能力。请至少保留一份"
                + "「清空前 / 导入前 / 恢复前」来源的快照。";
    }

    private static String brief(List<String> names) {
        if (names.size() <= MAX_LISTED_NAMES) {
            return String.join("、", names);
        }
        return String.join("、", names.subList(0, MAX_LISTED_NAMES)) + " 等 " + names.size() + " 项";
    }
}
