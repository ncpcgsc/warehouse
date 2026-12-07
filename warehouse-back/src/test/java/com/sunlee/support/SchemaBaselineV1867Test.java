package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.67 / P0-1 + P2-1：结构基线与迁移登记一致性门禁。
 *
 * <p><b>为什么需要</b>：项目红线写着「迁移三处双写 + {@code schema_diff.py} 零 diff」，
 * 但工具从未入库、也没有任何测试读 {@code information_schema}，于是 v1.8.66 只把账本迁移
 * 打在现场库上，{@code warehouse.sql} 基线与 NAS 初始化脚本都没同步 —— 按基线新装的环境
 * 缺 2 张表 + 7 列，且**部署期静默不报错**，要到重建引擎运行时才炸。
 *
 * <p><b>本测试拦什么</b>：
 * <ol>
 *   <li>基线 DDL 与实际库结构漂移（逐表逐列，双向）；</li>
 *   <li>v1.8.66 账本对象在基线 / 迁移登记 / NAS 初始化三处不齐；</li>
 *   <li>两份 NAS 初始化脚本与仓库根不再字节一致（历史上 dist-package 落后数版）；</li>
 *   <li>迁移登记里出现破坏性语句（DROP/TRUNCATE）。</li>
 * </ol>
 *
 * <p><b>防恒真（红线 73/75/89）</b>：解析器先做活性断言（表数、列数必须达到已知下限，
 * 且必须解析出 {@code bus_stock_flow} 的 16 列），否则「零差异」可能只是解析出空集造成的假通过。
 *
 * @author sunlee
 */
@DisplayName("v1.8.67 结构门禁：基线 / 迁移登记 / NAS 初始化三方一致")
class SchemaBaselineV1867Test extends AbstractDbTest {

    private static final Path PROJECT_ROOT = Paths.get("..");
    private static final Path BASELINE = PROJECT_ROOT.resolve("mysql/warehouse.sql");
    private static final Path MIGRATIONS = PROJECT_ROOT.resolve("mysql/init_migrations.sql");
    private static final Path V1866 = PROJECT_ROOT.resolve("mysql/update_v1866_ledger_rebuild.sql");
    private static final Path NAS_BASELINE =
            PROJECT_ROOT.resolve("deploy/nas-docker/initdb/01-warehouse.sql");
    private static final Path NAS_MIGRATIONS =
            PROJECT_ROOT.resolve("deploy/nas-docker/initdb/02-init_migrations.sql");
    private static final Path SCHEMA_DIFF = PROJECT_ROOT.resolve("tools/schema_diff.py");

    /** v1.8.66 账本对象：2 张新表 + bus_stock_flow 增补的 7 列 */
    private static final List<String> LEDGER_TABLES = List.of("bus_custody_flow", "bus_ledger_rebuild");
    private static final List<String> LEDGER_FLOW_COLUMNS = List.of(
            "event_key", "source_type", "source_id", "event_time",
            "seq_no", "rebuild_batch_id", "is_rebuilt");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /**
     * 解析 mysqldump 风格基线：返回 表名 → 列名集合（保持声明顺序）。
     *
     * <p>只认「行首是反引号标识符」的定义为列；{@code PRIMARY KEY} / {@code UNIQUE KEY} /
     * {@code KEY} / {@code CONSTRAINT} 行首不是反引号，天然被排除。
     */
    private static Map<String, Set<String>> parseBaseline(String sql) {
        Map<String, Set<String>> tables = new LinkedHashMap<>();
        Pattern create = Pattern.compile("(?m)^CREATE TABLE `([A-Za-z0-9_]+)` \\(");
        Pattern column = Pattern.compile("(?m)^\\s*`([A-Za-z0-9_]+)`\\s+\\S");
        Matcher m = create.matcher(sql);
        while (m.find()) {
            String table = m.group(1);
            int start = m.end();
            int end = sql.indexOf("\n) ENGINE=", start);
            if (end < 0) {
                end = sql.indexOf("\n)", start);
            }
            String body = end > start ? sql.substring(start, end) : sql.substring(start);
            Set<String> cols = new LinkedHashSet<>();
            Matcher cm = column.matcher(body);
            while (cm.find()) {
                cols.add(cm.group(1));
            }
            tables.put(table, cols);
        }
        return tables;
    }

    // ===================== 活性自检 =====================

    @Test
    @DisplayName("GATE-00 解析器活性：基线确实被读到，且解析出已知规模")
    void parserIsAlive() throws IOException {
        assertTrue(Files.exists(BASELINE), "基线不存在：" + BASELINE.toAbsolutePath());
        String sql = read(BASELINE);
        Map<String, Set<String>> tables = parseBaseline(sql);

        assertTrue(tables.size() >= 33,
                "基线表数异常（v1.8.67 应 ≥33 张，含 2 张账本表），实际=" + tables.size());
        assertTrue(tables.containsKey("bus_stock_flow"), "未解析到 bus_stock_flow");
        assertEquals(16, tables.get("bus_stock_flow").size(),
                "bus_stock_flow 应为 16 列（9 原始 + 7 账本），实际=" + tables.get("bus_stock_flow"));
        for (String t : LEDGER_TABLES) {
            assertTrue(tables.containsKey(t), "基线缺账本表：" + t);
            assertTrue(tables.get(t).size() >= 15, "账本表列数异常偏少：" + t);
        }
    }

    // ===================== 基线 ↔ 实际库结构 =====================

    @Test
    @DisplayName("GATE-01 ★ 基线 DDL 与实际库结构逐表逐列一致（双向）")
    void baselineMatchesLiveSchema() throws IOException {
        Map<String, Set<String>> baseline = parseBaseline(read(BASELINE));

        List<String> rows = jdbcTemplate.queryForList(
                "SELECT CONCAT(table_name, '|', column_name) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() "
                        + "AND table_name NOT LIKE '\\_%' "
                        + "AND table_name NOT LIKE '%\\_bak\\_%' "
                        + "AND table_name NOT LIKE 'bak\\_%'", String.class);
        Map<String, Set<String>> live = new LinkedHashMap<>();
        for (String row : rows) {
            int i = row.indexOf('|');
            live.computeIfAbsent(row.substring(0, i), k -> new TreeSet<>()).add(row.substring(i + 1));
        }

        // 活性：确实查到了结构（避免空集对空集恒真）
        assertTrue(live.size() >= 33, "实际库表数异常偏少：" + live.size());
        assertTrue(live.containsKey("bus_stock_flow"), "实际库缺 bus_stock_flow");

        Set<String> onlyBaseline = new TreeSet<>(baseline.keySet());
        onlyBaseline.removeAll(live.keySet());
        Set<String> onlyLive = new TreeSet<>(live.keySet());
        onlyLive.removeAll(baseline.keySet());
        assertEquals(Set.of(), onlyBaseline, "基线有、实际库没有的表（迁移漏打）→ " + onlyBaseline);
        assertEquals(Set.of(), onlyLive, "实际库有、基线没有的表（基线漂移）→ " + onlyLive);

        List<String> colDiff = new ArrayList<>();
        for (Map.Entry<String, Set<String>> e : baseline.entrySet()) {
            Set<String> liveCols = live.get(e.getKey());
            Set<String> b = new TreeSet<>(e.getValue());
            Set<String> l = new TreeSet<>(liveCols);
            Set<String> miss = new TreeSet<>(b);
            miss.removeAll(l);
            Set<String> extra = new TreeSet<>(l);
            extra.removeAll(b);
            if (!miss.isEmpty()) {
                colDiff.add(e.getKey() + " 基线有/库缺 " + miss);
            }
            if (!extra.isEmpty()) {
                colDiff.add(e.getKey() + " 库有/基线缺 " + extra);
            }
        }
        assertEquals(List.of(), colDiff, "列级漂移 → " + colDiff);
    }

    // ===================== v1.8.66 账本对象三处齐全 =====================

    @Test
    @DisplayName("GATE-02 ★ 账本对象在基线中齐全（2 表 + 7 列 + 唯一键 + 权限码 296）")
    void ledgerObjectsInBaseline() throws IOException {
        String sql = read(BASELINE);
        Map<String, Set<String>> tables = parseBaseline(sql);

        for (String t : LEDGER_TABLES) {
            assertTrue(sql.contains("DROP TABLE IF EXISTS `" + t + "`"),
                    "基线缺 DROP TABLE IF EXISTS（重复执行会报 1050）：" + t);
        }
        Set<String> flowCols = tables.get("bus_stock_flow");
        for (String c : LEDGER_FLOW_COLUMNS) {
            assertTrue(flowCols.contains(c), "基线 bus_stock_flow 缺列：" + c);
        }
        assertTrue(sql.contains("UNIQUE KEY `uk_stock_flow_event_key` (`event_key`)"),
                "基线缺 uk_stock_flow_event_key（重建幂等依赖它去重）");
        assertTrue(sql.contains("UNIQUE KEY `uk_custody_flow_event_key` (`event_key`)"),
                "基线缺 uk_custody_flow_event_key");
        assertTrue(sql.contains("'ledger:precheck'"),
                "基线权限种子缺 ledger:precheck（新装环境超管点不开预检）");
        assertTrue(sql.contains("('296', '200', 'permission'"),
                "权限码 296 必须显式落种子行");
    }

    @Test
    @DisplayName("GATE-03 ★ 基线账本 DDL 与 update_v1866 迁移脚本同源（列集合一致）")
    void baselineMatchesMigrationScript() throws IOException {
        String migration = read(V1866);
        Map<String, Set<String>> baseline = parseBaseline(read(BASELINE));

        // 活性：迁移脚本确实是 v1.8.66 那份
        assertTrue(migration.contains("v1.8.66"), "迁移脚本版本标记缺失");
        assertTrue(migration.contains("ADD COLUMN IF NOT EXISTS"), "迁移必须幂等");

        for (String t : LEDGER_TABLES) {
            // 从迁移脚本里截出该表的 CREATE TABLE 块，解析其列
            int start = migration.indexOf("CREATE TABLE IF NOT EXISTS `" + t + "` (");
            assertTrue(start > 0, "迁移脚本缺表：" + t);
            int end = migration.indexOf(") ENGINE=", start);
            String body = migration.substring(start, end);
            Set<String> cols = new LinkedHashSet<>();
            Matcher cm = Pattern.compile("(?m)^\\s*`([A-Za-z0-9_]+)`\\s+\\S").matcher(body);
            while (cm.find()) {
                cols.add(cm.group(1));
            }
            assertEquals(new TreeSet<>(cols), new TreeSet<>(baseline.get(t)),
                    "基线与迁移脚本的列集合不一致（两处 DDL 漂移）：" + t);
        }
    }

    // ===================== NAS 初始化脚本同步 =====================

    @Test
    @DisplayName("GATE-04 ★ NAS 初始化脚本与仓库根字节一致（基线 + 迁移登记）")
    void nasInitScriptsAreInSync() throws IOException {
        assertTrue(Files.exists(NAS_BASELINE), "缺 " + NAS_BASELINE.toAbsolutePath());
        assertTrue(Files.exists(NAS_MIGRATIONS), "缺 " + NAS_MIGRATIONS.toAbsolutePath());

        assertArrayEqualsBytes(BASELINE, NAS_BASELINE);
        assertArrayEqualsBytes(MIGRATIONS, NAS_MIGRATIONS);
    }

    private static void assertArrayEqualsBytes(Path a, Path b) throws IOException {
        byte[] x = Files.readAllBytes(a);
        byte[] y = Files.readAllBytes(b);
        assertEquals(x.length, y.length,
                "文件长度不一致（NAS 初始化脚本漂移）：" + a.getFileName() + " vs " + b.getFileName());
        assertTrue(java.util.Arrays.equals(x, y),
                "文件内容不一致（NAS 初始化脚本漂移）：" + a.getFileName() + " vs " + b.getFileName());
    }

    // ===================== 迁移登记 =====================

    @Test
    @DisplayName("GATE-05 ★ 迁移登记含 v1.8.66 节，幂等且无破坏性语句")
    void migrationsContainLedgerSection() throws IOException {
        String s = read(MIGRATIONS);

        assertTrue(s.contains("第 17 节（v1.8.66）"), "迁移登记缺 v1.8.66 节");
        for (String t : LEDGER_TABLES) {
            assertTrue(s.contains("CREATE TABLE IF NOT EXISTS `" + t + "`"),
                    "迁移登记缺幂等建表：" + t);
        }
        for (String c : LEDGER_FLOW_COLUMNS) {
            assertTrue(s.contains("ADD COLUMN IF NOT EXISTS `" + c + "`"),
                    "迁移登记缺幂等列变更：" + c);
        }
        assertTrue(s.contains("INSERT IGNORE INTO sys_permission"), "权限码插入必须幂等");

        // 负向：登记脚本会被存量库执行，不得出现破坏性语句
        assertFalse(s.contains("DROP TABLE"), "迁移登记不得 DROP 表（存量库执行会毁数据）");
        assertFalse(s.contains("TRUNCATE"), "迁移登记不得 TRUNCATE");
        assertFalse(s.contains("DELETE FROM bus_stock_flow"), "迁移登记不得删存量流水");
    }

    // ===================== 工具入库 =====================

    @Test
    @DisplayName("GATE-06 ★ schema_diff.py 已入库，且不内置任何默认口令")
    void schemaDiffToolIsInRepo() throws IOException {
        assertTrue(Files.exists(SCHEMA_DIFF), "结构比对工具未入库：" + SCHEMA_DIFF.toAbsolutePath());
        String s = read(SCHEMA_DIFF);

        // 活性：确实是比对工具而不是空壳
        assertTrue(s.contains("information_schema.columns"), "工具未读列结构");
        assertTrue(s.contains("information_schema.statistics"), "工具未读索引结构");
        assertTrue(s.contains("--build-fresh"), "工具缺新装演练库构建能力");

        // 负向：不得内置口令（与 P1-3 同口径：凭证不随交付物分发）
        assertFalse(s.contains("123456"), "工具不得内置默认口令");
        assertFalse(s.contains("-p123456"), "工具不得内置默认口令");
        assertTrue(s.contains("DB_PASSWORD"), "口令必须来自环境变量");
    }
}
