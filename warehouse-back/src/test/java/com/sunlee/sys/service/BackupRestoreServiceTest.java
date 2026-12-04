package com.sunlee.sys.service;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「从快照恢复」内容预检的解析与风险判定测试（v1.8.26）。
 *
 * <p><b>为什么这部分必须有单测</b>：预检是"防止误把测试态快照恢复到生产"的唯一技术闸门，
 * 而它读的是 {@code mariadb-dump} 的文本产物 —— 解析错一位就得出错误的行数，
 * 进而把危险快照判成"正常"，或者把完整备份误报成"缩水"（后者会让操作者养成
 * "每次都要勾风险确认"的肌肉记忆，闸门随之失效）。
 *
 * <p>纯逻辑测试：不加载 Spring 上下文、不连数据库、不启动任何外部进程。
 */
class BackupRestoreServiceTest {

    private final BackupRestoreService service = new BackupRestoreService();

    /** 预检表全集（与 ExcelDataSchema.PRECHECK_TABLES 一致） */
    private static final java.util.Set<String> ALL4 =
            java.util.Set.of("bus_goods", "bus_inport", "bus_sales", "bus_stock");

    private File write(Path dir, String name, String content) throws Exception {
        Path p = dir.resolve(name);
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
        return p.toFile();
    }

    /** 构造"完整备份"口径的预检结果：4 张表都在快照里 */
    private BackupRestoreService.Precheck full(Map<String, Integer> rows) {
        return new BackupRestoreService.Precheck(rows, ALL4, false, null);
    }

    /** 构造"只有部分表在快照里"的预检结果 */
    private BackupRestoreService.Precheck partial(Map<String, Integer> rows, java.util.Set<String> present) {
        return new BackupRestoreService.Precheck(rows, present, false, null);
    }

    private Map<String, Integer> current() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("bus_goods", 2775);
        m.put("bus_inport", 3557);
        m.put("bus_sales", 2294);
        m.put("bus_stock", 2149);
        return m;
    }

    // ===================== 解析：基础计数 =====================

    @Test
    @DisplayName("单条 extended insert：按元组数正确计数")
    void countsTuplesInSingleStatement(@TempDir Path dir) throws Exception {
        File f = write(dir, "a.sql", """
                -- MariaDB dump 10.19
                INSERT INTO `bus_goods` VALUES (1,'甲','A-1'),(2,'乙','A-2'),(3,'丙','A-3');
                INSERT INTO `bus_inport` VALUES ('CK1',1,5.0000);
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(3, pc.rows.get("bus_goods"));
        assertEquals(1, pc.rows.get("bus_inport"));
        // 快照里没有的表必须是 0 而不是缺失，页面才能显示"恢复到该快照后出库 2294 → 0"
        assertEquals(0, pc.rows.get("bus_sales"));
        assertEquals(0, pc.rows.get("bus_stock"));
        assertFalse(pc.truncated);
        assertNull(pc.note);
    }

    @Test
    @DisplayName("同一张表的多条 insert 语句必须累加（net_buffer_length 拆分成多条时）")
    void accumulatesAcrossMultipleStatements(@TempDir Path dir) throws Exception {
        File f = write(dir, "b.sql", """
                INSERT INTO `bus_goods` VALUES (1,'甲'),(2,'乙');
                INSERT INTO `bus_sales` VALUES ('S1',1);
                INSERT INTO `bus_goods` VALUES (3,'丙'),(4,'丁'),(5,'戊');
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(5, pc.rows.get("bus_goods"), "两条语句的元组数必须累加，否则大表会被系统性低估");
        assertEquals(1, pc.rows.get("bus_sales"));
    }

    @Test
    @DisplayName("跨行长语句（超过 net_buffer_length 被 dump 折行）必须按一条语句统计")
    void handlesMultiLineStatement(@TempDir Path dir) throws Exception {
        File f = write(dir, "c.sql", """
                INSERT INTO `bus_stock` VALUES (1,999999,10.0000),(2,999999,20.0000),
                (3,999999,30.0000);
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(3, pc.rows.get("bus_stock"),
                "折行的续行不以 INSERT 开头，若按行统计会漏掉后续元组");
    }

    // ===================== 解析：字符串与括号陷阱（关键） =====================

    @Test
    @DisplayName("字符串值里的括号/分号/转义引号不得被误认为元组边界")
    void ignoresParensAndSemicolonsInsideStrings(@TempDir Path dir) throws Exception {
        File f = write(dir, "d.sql", """
                INSERT INTO `bus_goods` VALUES (1,'带(括号)的名称'),(2,'带),()的规格;(尾分号)'),(3,'转义\\'引号');
                INSERT INTO `bus_sales` VALUES ('S1',1);
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(3, pc.rows.get("bus_goods"),
                "若不做引号状态跟踪，'(括号)' 与 '),(' 会被当成元组，行数虚高 → 危险快照被误判为正常");
        assertEquals(1, pc.rows.get("bus_sales"), "字符串内的分号不得提前结束语句，否则本条之后的元组全丢");
    }

    @Test
    @DisplayName("双引号包裹的值同样要跟踪（MariaDB 允许 \" 作字符串定界符）")
    void tracksDoubleQuotedStrings(@TempDir Path dir) throws Exception {
        File f = write(dir, "e.sql", """
                INSERT INTO `bus_goods` VALUES (1,"双引号(内含括号)"),(2,'正常');
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(2, pc.rows.get("bus_goods"));
    }

    @Test
    @DisplayName("NULL 值、负数、科学计数法不影响计数")
    void handlesNullAndNumericForms(@TempDir Path dir) throws Exception {
        File f = write(dir, "f.sql", """
                INSERT INTO `bus_inport` VALUES ('CK1',1,NULL,-3.5000,1.2e3);
                INSERT INTO `bus_inport` VALUES ('CK2',2,8.0000,-0.0001,0.0);
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(2, pc.rows.get("bus_inport"));
    }

    // ===================== 解析：鲁棒性 =====================

    @Test
    @DisplayName("不关心的表不计数，但其语句不得污染后续表的统计")
    void ignoresUnrelatedTables(@TempDir Path dir) throws Exception {
        File f = write(dir, "g.sql", """
                INSERT INTO `sys_user` VALUES (1,'admin','x',(1)),(2,'u','y',(2));
                INSERT INTO `bus_goods` VALUES (10,'甲'),(11,'乙');
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(2, pc.rows.get("bus_goods"));
        assertEquals(4, pc.rows.size(), "只报告 PRECHECK_TABLES 中的 4 张表");
    }

    @Test
    @DisplayName("无 INSERT 的文件（如只有建表语句）→ 全部为 0、未截断")
    void emptyDumpYieldsZeros(@TempDir Path dir) throws Exception {
        File f = write(dir, "h.sql", """
                CREATE TABLE `bus_goods` (`id` int);
                LOCK TABLES `bus_goods` WRITE;
                UNLOCK TABLES;
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(0, pc.rows.get("bus_goods"));
        assertFalse(pc.truncated);
        assertTrue(pc.present.isEmpty(), "只有 CREATE/LOCK 语句时不能认为「快照含此表」");
    }

    @Test
    @DisplayName("present 维度：只有出现 INSERT 的表才算「快照含此表」，不关心的表不计入")
    void tracksWhichTablesArePresent(@TempDir Path dir) throws Exception {
        File f = write(dir, "p.sql", """
                INSERT INTO `bus_goods` VALUES (1,'甲'),(2,'乙');
                INSERT INTO `sys_user` VALUES (1,'admin'),(2,'u');
                INSERT INTO `bus_stock` VALUES (1,999999,5.0000);
                """);
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertEquals(java.util.Set.of("bus_goods", "bus_stock"), pc.present,
                "bus_sales / bus_inport 未出现，必须判为「快照不含此表」（这是「缺表」与「缩水」的分界）");
        assertEquals(0, pc.rows.get("bus_inport"));
    }

    @Test
    @DisplayName("文件末尾缺少收尾分号（损坏/被截断的 dump）→ 标记 truncated 并给出说明")
    void reportsTruncatedTail(@TempDir Path dir) throws Exception {
        File f = write(dir, "i.sql", "INSERT INTO `bus_goods` VALUES (1,'甲'),(2,'乙'),(3,'丙'");
        BackupRestoreService.Precheck pc = service.parsePrecheck(f);
        assertTrue(pc.truncated, "没有收尾分号说明文件不完整，必须显式告知而不能静默按正常处理");
        assertEquals(3, pc.rows.get("bus_goods"), "已解析出的元组仍要保留，供操作者人工研判");
    }

    // ===================== 风险判定 =====================

    @Test
    @DisplayName("测试态快照：产品 2775→2 必须判为 high（这就是现场那份误点会丢数据的快照）")
    void flagsShrinkingSnapshotAsHighRisk() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put("bus_goods", 2);
        rows.put("bus_inport", 0);
        rows.put("bus_sales", 0);
        rows.put("bus_stock", 2);
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, full(rows), current());
        assertEquals("high", row.get("risk"));
        String note = String.valueOf(row.get("riskNote"));
        assertTrue(note.contains("产品 2775 → 2"), "风险说明必须带具体数字：" + note);
        assertTrue(note.contains("入库 3557 → 0"), "风险说明必须带具体数字：" + note);
        assertFalse(note.contains("不是完整备份"), "该文件含全部 4 张表，属于「缩水」而非「缺表」：" + note);
    }

    @Test
    @DisplayName("★ 只含权限表的小快照：必须报「不含业务数据、不是完整备份」，而不是「数据缩水」")
    void flagsPartialSnapshotAsNotCompleteBackup() {
        // 现场真实文件：pre_v1821_perms_20261013_085216.sql（0.02MB）—— 它确实"行数异常偏小"，
        // 但恢复它并不会让现有业务数据变小，只是"找不回数据"。两者的处置建议不同，
        // 提示必须分开，否则会把操作者引向错误的排查方向。
        Map<String, Integer> rows = new LinkedHashMap<>();
        row0(rows);
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, partial(rows, java.util.Set.of()), current());
        assertEquals("high", row.get("risk"));
        String note = String.valueOf(row.get("riskNote"));
        assertTrue(note.contains("不含"), note);
        assertTrue(note.contains("不是完整备份"), note);
        assertTrue(note.contains("不会回来"), note);
        assertTrue(note.contains("清空前"), "必须指引到正确的快照来源：" + note);
        assertFalse(note.contains("缩水"), "没有 INSERT 语句的表不能按「缩水」描述：" + note);
    }

    @Test
    @DisplayName("部分含表 + 部分缺表：两种问题都要在文案里说清")
    void reportsBothMissingAndShrink() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put("bus_goods", 2);
        rows.put("bus_inport", 0);
        row0(rows);
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, partial(rows, java.util.Set.of("bus_goods", "bus_inport")), current());
        String note = String.valueOf(row.get("riskNote"));
        assertEquals("high", row.get("risk"));
        assertTrue(note.contains("不含") && note.contains("出库、结存"), note);
        assertTrue(note.contains("产品 2775 → 2"), note);
    }

    @Test
    @DisplayName("整份快照一张业务表都没有（如 0 字节文件）→ 判 high 并提示不是完整备份")
    void emptyFileIsNotCompleteBackup() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        row0(rows);
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, partial(rows, java.util.Set.of()), current());
        assertEquals("high", row.get("risk"));
        assertTrue(String.valueOf(row.get("riskNote")).contains("不是完整备份"));
    }

    /** 4 张表全部补 0（当"快照里出现但当时为空"使用） */
    private void row0(Map<String, Integer> rows) {
        for (String t : ALL4) {
            rows.putIfAbsent(t, 0);
        }
    }

    @Test
    @DisplayName("正常完整备份：行数同量级时不得误报（避免闸门因误报失效）")
    void doesNotFlagComparableSnapshot() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put("bus_goods", 2770);
        rows.put("bus_inport", 3500);
        rows.put("bus_sales", 2280);
        rows.put("bus_stock", 2140);
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, full(rows), current());
        assertEquals("normal", row.get("risk"));
        assertEquals("", row.get("riskNote"));
    }

    @Test
    @DisplayName("当前库为空（刚清空）时不得报缩水：清空后恢复本来就是「0 → 有数据」")
    void doesNotFlagWhenCurrentIsEmpty() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put("bus_goods", 2775);
        row0(rows);
        Map<String, Integer> cur = new LinkedHashMap<>();
        cur.put("bus_goods", 0);
        for (String t : ALL4) {
            cur.putIfAbsent(t, 0);
        }
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, full(rows), cur);
        assertEquals("normal", row.get("risk"),
                "清空后从快照恢复是正常流程，这里报 high 会把正当操作拦下来");
    }

    @Test
    @DisplayName("被截断的预检不参与缩水判定（部分统计会系统性低估 → 必然误报）")
    void truncatedPrecheckDoesNotDriveRisk() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put("bus_goods", 1);
        row0(rows);
        BackupRestoreService.Precheck pc =
                new BackupRestoreService.Precheck(rows, ALL4, true, "仅扫描前 32MB");
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, pc, current());
        assertEquals("normal", row.get("risk"));
    }

    @Test
    @DisplayName("无预检结果（文件过大）→ 视为未知，不拦截")
    void nullPrecheckDoesNotBlock() {
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, null, Map.of("bus_goods", 2775));
        assertEquals("normal", row.get("risk"));
    }

    @Test
    @DisplayName("小差距不报缩水：各表只少几行属正常波动，不能被判定为缩水")
    void smallDeltaIsNotShrink() {
        Map<String, Integer> rows = new LinkedHashMap<>();
        rows.put("bus_goods", 2770);
        rows.put("bus_inport", 3552);
        rows.put("bus_sales", 2290);
        rows.put("bus_stock", 2149);
        Map<String, Object> row = new LinkedHashMap<>();
        service.applyRisk(row, full(rows), current());
        assertEquals("normal", row.get("risk"));
        assertEquals("", row.get("riskNote"));
    }

    // ===================== 来源分类 =====================

    @Test
    @DisplayName("文件名前缀分类：purge/import/restore 是完整数据，qa/test 是测试态")
    void classifiesSnapshotOrigin() {
        assertEquals("purge", service.classify("pre-purge_20261013_171034.sql")[0]);
        assertEquals("import", service.classify("pre-import_20261013_164447.sql")[0]);
        assertEquals("restore", service.classify("pre-restore_20261014_090000.sql")[0]);
        assertEquals("test", service.classify("pre-qa_v1825_login.sql")[0]);
        assertEquals("test", service.classify("qa_v1822_snapshot.sql")[0]);
        assertEquals("other", service.classify("warehouse_manual.sql")[0]);
        // 判定必须大小写不敏感（Windows 上文件名大小写常被改）
        assertEquals("purge", service.classify("PRE-PURGE_X.SQL")[0]);
    }

    @Test
    @DisplayName("清空前快照的说明文案要点明「它就是清空事故后的恢复源」")
    void purgeKindNoteIsActionable() {
        String note = service.classify("pre-purge_20261013_171034.sql")[1];
        assertTrue(note.contains("清空"), note);
        assertTrue(note.contains("优先"), "必须明确指引操作者优先选它：" + note);
        assertTrue(note.contains("完整数据"), "必须说明它承载的是完整数据：" + note);
        assertNotEquals(service.classify("pre-qa_v1825_x.sql")[1], note);
    }

    // ===================== v1.8.28 整理快照：文件名与批量参数 =====================

    @Test
    @DisplayName("整理删除：文件名白名单必须拒绝一切路径穿越/伪装写法")
    void rejectsPathTraversalNames() {
        for (String bad : List.of(
                "../pre-purge_x.sql",
                "..\\pre-purge_x.sql",
                "sub/pre-purge_x.sql",
                "sub\\pre-purge_x.sql",
                "C:\\Windows\\win.ini",
                "/etc/passwd",
                "pre-purge_x.sql.exe",
                "pre-purge_x",
                "pre purge_x.sql",
                "pre-purge_x.sql;rm -rf /",
                "..\\..\\..\\Dwarehouse\\warehouse.jar")) {
            BusinessException e = assertThrows(BusinessException.class,
                    () -> service.normalizeDeleteTargets(List.of(bad)), "必须拒绝: " + bad);
            assertTrue(String.valueOf(e.getMessage()).contains("非法"), e.getMessage());
        }
    }

    @Test
    @DisplayName("整理删除：空选 / 全空白 / 超批量上限必须拒绝（不得静默过滤后当成功）")
    void validatesBatchArguments() {
        assertTrue(assertThrows(BusinessException.class,
                () -> service.normalizeDeleteTargets(null)).getMessage().contains("请先选择"));
        assertTrue(assertThrows(BusinessException.class,
                () -> service.normalizeDeleteTargets(List.of())).getMessage().contains("请先选择"));
        // 只有空白项 → 归一化后为空，同样是"没选"而不是"删 0 份成功"
        assertTrue(assertThrows(BusinessException.class,
                () -> service.normalizeDeleteTargets(List.of("", "  "))).getMessage().contains("请先选择"));

        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            tooMany.add("pre-qa_" + i + ".sql");
        }
        assertTrue(assertThrows(BusinessException.class,
                () -> service.normalizeDeleteTargets(tooMany)).getMessage().contains("最多"));
    }

    @Test
    @DisplayName("整理删除：重复文件名去重（跨日期勾选可能重复提交同一份）")
    void deduplicatesTargets() {
        java.util.Set<String> out = service.normalizeDeleteTargets(
                List.of("pre-qa_a.sql", " pre-qa_a.sql ", "pre-qa_b.sql"));
        assertEquals(java.util.Set.of("pre-qa_a.sql", "pre-qa_b.sql"), out);
    }

    // ===================== v1.8.28 整理快照：路径解析 =====================

    @Test
    @DisplayName("整理删除：解析出的文件必须落在备份目录内，且必须是真实存在的普通文件")
    void resolveTargetsStaysInsideBackupDir(@TempDir Path dir) throws Exception {
        File ok = write(dir, "pre-qa_ok.sql", "-- x");
        Map<String, File> t = service.resolveDeleteTargets(
                dir.toFile(), java.util.Set.of("pre-qa_ok.sql"));
        assertEquals(1, t.size());
        assertEquals(ok.getCanonicalPath(), t.get("pre-qa_ok.sql").getCanonicalPath());

        // 不存在的文件 → 拒绝（"白名单合法"与"实际存在"是两件事）
        assertThrows(BusinessException.class, () -> service.resolveDeleteTargets(
                dir.toFile(), java.util.Set.of("pre-qa_nope.sql")));

        // 逃出备份目录 → 拒绝（这一层是白名单被改宽时的兜底）
        Path parent = Files.createDirectories(dir.getParent());
        write(parent, "outside.sql", "-- y");
        assertThrows(BusinessException.class, () -> service.resolveDeleteTargets(
                dir.toFile(), java.util.Set.of("../outside.sql")));
    }

    // ===================== v1.8.28 整理快照：守卫 =====================

    private List<File> files(String... names) {
        List<File> list = new ArrayList<>();
        for (String n : names) {
            list.add(new File(n));
        }
        return list;
    }

    @Test
    @DisplayName("★ 守卫 G1：把全部快照都选中必须被拒（删完就没有任何回退点）")
    void guardRejectsDeletingEverything() {
        String reason = service.checkDeleteGuard(
                files("pre-purge_a.sql", "pre-qa_b.sql"),
                java.util.Set.of("pre-purge_a.sql", "pre-qa_b.sql"));
        assertNotNull(reason);
        assertTrue(reason.contains("拒绝删除"), reason);
        assertTrue(reason.contains("全部快照"), reason);
    }

    @Test
    @DisplayName("★ 守卫 G2：删完只剩测试态快照必须被拒，且要点名是哪一份")
    void guardRejectsDeletingAllFullBackups() {
        String reason = service.checkDeleteGuard(
                files("pre-purge_a.sql", "pre-qa_b.sql", "pre-qa_c.sql"),
                java.util.Set.of("pre-purge_a.sql"));
        assertNotNull(reason);
        assertTrue(reason.contains("完整备份"), reason);
        assertTrue(reason.contains("pre-purge_a.sql"), "必须点名具体文件: " + reason);
        assertTrue(reason.contains("清空前"), "必须给出可执行的建议: " + reason);
    }

    @Test
    @DisplayName("★ 守卫的组合盲区：逐份都合法的删除，合在一起必须被拦下")
    void guardCatchesCombinationBlindSpot() {
        // 逐份判定时：删 a 剩 b（仍有完整备份）→ 通过；删 b 剩 a → 也通过。
        // 但两份一起删就只剩测试态 —— 这正是"必须先扫全集再判"的原因。
        List<File> all = files("pre-purge_a.sql", "pre-import_b.sql", "pre-qa_c.sql");
        assertNull(service.checkDeleteGuard(all, java.util.Set.of("pre-purge_a.sql")));
        assertNull(service.checkDeleteGuard(all, java.util.Set.of("pre-import_b.sql")));
        String reason = service.checkDeleteGuard(all,
                java.util.Set.of("pre-purge_a.sql", "pre-import_b.sql"));
        assertNotNull(reason, "组合删除必须被拦下，否则完整备份会被一次清空");
        assertTrue(reason.contains("完整备份"), reason);
    }

    @Test
    @DisplayName("正常整理：删测试态、留完整备份 → 放行")
    void guardAllowsTidyingTestSnapshots() {
        assertNull(service.checkDeleteGuard(
                files("pre-purge_a.sql", "pre-qa_b.sql", "pre-qa_c.sql"),
                java.util.Set.of("pre-qa_b.sql", "pre-qa_c.sql")));
    }

    @Test
    @DisplayName("选中已不存在的文件必须拒绝（不静默跳过，否则页面数字与勾选对不上）")
    void guardRejectsMissingFiles() {
        String reason = service.checkDeleteGuard(
                files("pre-purge_a.sql", "pre-qa_b.sql"),
                java.util.Set.of("pre-qa_b.sql", "pre-qa_gone.sql"));
        assertNotNull(reason);
        assertTrue(reason.contains("pre-qa_gone.sql"), reason);
        assertTrue(reason.contains("刷新"), reason);
    }

    // ===================== v1.8.28 整理快照：列表可删性标注 =====================

    private Map<String, Object> rowOf(String name, String kind) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("kind", kind);
        return m;
    }

    @Test
    @DisplayName("列表标注：唯一一份完整备份标为不可删，并说明原因")
    void marksSingleFullBackupAsUndeletable() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowOf("pre-purge_a.sql", "purge"));
        rows.add(rowOf("pre-qa_b.sql", "test"));

        service.applyDeletable(rows);
        assertFalse((Boolean) rows.get(0).get("deletable"), "唯一完整备份不可删");
        assertTrue(String.valueOf(rows.get(0).get("deletableNote")).contains("唯一一份完整备份"),
                String.valueOf(rows.get(0).get("deletableNote")));
        // 测试态可以删（删完仍有完整备份）
        assertTrue((Boolean) rows.get(1).get("deletable"));
        assertEquals("", rows.get(1).get("deletableNote"));
    }

    @Test
    @DisplayName("列表标注：只有一份快照时（无论来源）都不可删")
    void marksLonelySnapshotAsUndeletable() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowOf("pre-qa_only.sql", "test"));
        service.applyDeletable(rows);
        assertFalse((Boolean) rows.get(0).get("deletable"));
        assertTrue(String.valueOf(rows.get(0).get("deletableNote")).contains("唯一"));
    }

    @Test
    @DisplayName("列表标注：多份完整备份时全部可删（单份判定只拦「唯一」这类硬约束）")
    void marksMultipleFullBackupsAsDeletable() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(rowOf("pre-purge_a.sql", "purge"));
        rows.add(rowOf("pre-import_b.sql", "import"));
        rows.add(rowOf("pre-qa_c.sql", "test"));
        service.applyDeletable(rows);
        for (Map<String, Object> r : rows) {
            assertTrue((Boolean) r.get("deletable"), String.valueOf(r.get("name")));
        }
    }

    @Test
    @DisplayName("列表标注：空列表不得抛异常（备份目录为空是正常状态）")
    void applyDeletableToleratesEmpty() {
        service.applyDeletable(new ArrayList<>());
    }

    // ===================== v1.8.29：预检缓存 LRU（性能修复） =====================

    @Test
    @DisplayName("缓存命中：同一文件第二次取预检必须复用已解析对象（不再全量重解析）")
    void precheckCacheHitsOnSecondCall(@TempDir Path dir) throws Exception {
        File f = write(dir, "pre-purge_a.sql", "INSERT INTO `bus_goods` VALUES (1,'甲');");
        BackupRestoreService.Precheck first = service.precheckOf(f, 1024 * 1024);
        assertNotNull(first);
        BackupRestoreService.Precheck second = service.precheckOf(f, 1024 * 1024);
        // 缓存按 文件名|大小|mtime 作键，同一文件必须命中同一实例
        assertSame(first, second, "缓存未命中意味着每次打开快照列表都要重新解析全部 SQL（实测 1~2.5s）");
    }

    @Test
    @DisplayName("缓存键含 mtime：文件被改写后必须重新解析（不能读到旧内容）")
    void precheckCacheKeyIncludesMtime(@TempDir Path dir) throws Exception {
        File f = write(dir, "pre-purge_b.sql", "INSERT INTO `bus_goods` VALUES (1,'甲');");
        BackupRestoreService.Precheck first = service.precheckOf(f, 1024 * 1024);
        assertEquals(1, first.rows.get("bus_goods"));

        // 改写内容并推开 mtime（至少 1s，规避文件系统 mtime 精度）
        Thread.sleep(1100);
        Files.write(f.toPath(), "INSERT INTO `bus_goods` VALUES (1,'甲'),(2,'乙');"
                .getBytes(StandardCharsets.UTF_8));
        BackupRestoreService.Precheck second = service.precheckOf(f, 1024 * 1024);
        assertEquals(2, second.rows.get("bus_goods"),
                "mtime 变化必须使缓存失效，否则恢复前的行数预检会拿旧数据骗人");
    }

    @Test
    @DisplayName("超大文件与预算不足：跳过预检返回 null（不得进缓存占位）")
    void precheckSkipsOversizedFile(@TempDir Path dir) throws Exception {
        File big = write(dir, "pre-purge_big.sql", "INSERT INTO `bus_goods` VALUES (1,'甲');");
        // budget=0 小于文件大小 → 跳过
        assertNull(service.precheckOf(big, 0));
        // 跳过不得污染缓存：给足预算后应能正常解析
        assertNotNull(service.precheckOf(big, 1024 * 1024));
    }

    // ===================== v1.8.29：预检缓存 LRU（性能修复） =====================
    //
    // 实现说明：本机（Windows + 实时防护）删除小文件约 65~145ms/个，而创建仅约 2ms/个
    // （实测：手工 walkFileTree 删 257 个小文件 37.4s，创建仅 0.56s）。
    // 若用 257 个真实文件把缓存撑到上限，@TempDir 清理要 17~40s，测试成本完全失衡。
    // 因此分两层断言，两层合计只创建 1 个真实文件：
    //   ① precheckOf 层（1 个文件）：缓存已满时再取预检，验证"不整体清空"——
    //      这一层正是修复前 clear() 写法的照妖镜；
    //   ② 缓存 Map 层（零文件）：直接驱动 precheckCache，验证 accessOrder + 淘汰上限语义。

    /** 直接拿到 service 的预检缓存 Map（包级字段，免 I/O 驱动） */
    @SuppressWarnings("unchecked")
    private Map<String, BackupRestoreService.Precheck> cacheOf(BackupRestoreService svc) {
        return (Map<String, BackupRestoreService.Precheck>)
                ReflectionTestUtils.getField(svc, "precheckCache");
    }

    /** 构造一条占位预检结果（内容不影响缓存语义断言） */
    private BackupRestoreService.Precheck dummyPrecheck() {
        return new BackupRestoreService.Precheck(
                new LinkedHashMap<>(Map.of("bus_goods", 1)), Set.of("bus_goods"), false, null);
    }

    @Test
    @DisplayName("★ 缓存已满时再取预检：只淘汰最旧一条，绝不清空全表（修复前 clear() 写法的照妖镜）")
    void precheckOfDoesNotClearExistingEntries(@TempDir Path dir) throws Exception {
        Map<String, BackupRestoreService.Precheck> cache = cacheOf(service);
        // 预填到上限（模拟现场快照份数超过原上限 64 的场景），键格式与 precheckOf 一致
        for (int i = 0; i < 256; i++) {
            cache.put(String.format("existing_%03d.sql|100|1700000000000", i), dummyPrecheck());
        }
        File f = write(dir, "pre-qa_new.sql", "INSERT INTO `bus_goods` VALUES (1,'甲');");
        assertNotNull(service.precheckOf(f, 1024 * 1024));

        assertEquals(256, cache.size(),
                "插入第 257 条后必须仍在上限（LRU 淘汰一条），不得变成 1（整体 clear）");
        assertTrue(cache.containsKey("existing_255.sql|100|1700000000000"),
                "修复前 size()>=上限 → clear() 会把全部预填条目丢光；LRU 只丢最旧一条");
        assertFalse(cache.containsKey("existing_000.sql|100|1700000000000"),
                "最旧一条应被淘汰——这是 LRU 的预期行为，不是 clear");
    }

    @Test
    @DisplayName("★ 缓存 Map 语义：accessOrder 生效——读取会刷新「久未用」判定（而非按插入顺序淘汰）")
    void precheckCacheIsAccessOrderedLru() {
        Map<String, BackupRestoreService.Precheck> cache = cacheOf(service);
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            String key = String.format("k_%03d", i);
            keys.add(key);
            cache.put(key, dummyPrecheck());
        }
        // 读取<b>插入最旧</b>的那条：accessOrder=true 时它不再是最久未用，
        // 淘汰候选变成次旧的 keys[1]；若 Map 是插入序（accessOrder=false），
        // 它仍会被淘汰。这一对断言是两种语义的判别性场景。
        cache.get(keys.get(0));
        cache.put("k_new", dummyPrecheck());

        assertTrue(cache.containsKey(keys.get(0)),
                "刚被读取的条目必须保留——若此处为 false，说明 Map 是插入序而非访问序");
        assertFalse(cache.containsKey(keys.get(1)),
                "accessOrder=true 时淘汰候选应变成次旧的未读条目");
        assertEquals(256, cache.size());
    }
}
