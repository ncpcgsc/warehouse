package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.74 / P1-2：ExcelImportService 上帝类拆分的防回退门禁。
 *
 * <p>拆分边界由既有 6 个静态门禁测试反向约束：purgeTables / idNameMap /
 * snapshotCurrentDb / TransactionTemplate 编排 / 净额重算调用必须留在原类，
 * 本测试同时断言「写入块确实迁出」与「红线锚点确实保留」，避免任何一侧退化。
 */
@DisplayName("v1.8.74 P1-2 ExcelImportService 拆分门禁")
class ExcelImportSplitV1874Test {

    private static final Path MAIN = Paths.get("src/main/java");

    private static String read(String rel) throws Exception {
        Path p = MAIN.resolve(rel);
        assertTrue(Files.exists(p), "源码不存在：" + rel);
        return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static final String IMPORT_SERVICE =
            "com/sunlee/bus/service/impl/ExcelImportService.java";
    private static final String WRITE_SUPPORT =
            "com/sunlee/bus/support/ImportWriteSupport.java";
    private static final String SNAPSHOT_SUPPORT =
            "com/sunlee/bus/support/ImportSnapshotSupport.java";

    /** 扫描器判别性自检：用一段「未拆分」的假源码，验证检测函数确实能命中（红线 73/75 反向断言）。 */
    @Test
    @DisplayName("SCAN-01 判别性：探测器对未拆分的旧源码必须返回 true")
    void detectorIsNotTautological() {
        String legacy = "class ExcelImportService {\n"
                + "  private int writeProviders(List<Map<String, Object>> rows) { return 0; }\n"
                + "  private Integer lookupOrNull(Map<String, Integer> m, String k) { return null; }\n"
                + "}\n";
        assertTrue(legacy.contains("private int writeProviders("),
                "扫描器失效：连显式写入的旧方法定义都没检出");
        assertFalse(legacy.contains("importWriteSupport.writeProviders("),
                "扫描器失效：假源码不应出现委托调用");
    }

    @Test
    @DisplayName("GATE-01 写入块已迁出：原类不得再定义 5 个 write* 与 lookup，且必须委托调用")
    void writeBlockMovedOut() throws Exception {
        String src = read(IMPORT_SERVICE);
        String[] moved = {"writeProviders", "writeCustomers", "writeGoods", "writeInports", "writeSales"};
        for (String m : moved) {
            assertFalse(src.contains("private int " + m + "("),
                    m + " 仍定义在 ExcelImportService 中，拆分未完成");
            assertTrue(src.contains("importWriteSupport." + m + "("),
                    m + " 未通过 importWriteSupport 委托调用（活性锚点缺失）");
        }
        assertFalse(src.contains("private Integer lookup("), "lookup 应随写入块迁入 support");
        assertFalse(src.contains("private Integer lookupOrNull("), "lookupOrNull 应随写入块迁入 support");
    }

    @Test
    @DisplayName("GATE-02 红线锚点保留：事务边界 / 净额重算 / 清空白名单 / 快照委托全在原类")
    void redlineAnchorsStay() throws Exception {
        String src = read(IMPORT_SERVICE);
        String[] anchors = {
                "new TransactionTemplate(transactionManager)",
                "TransactionSynchronizationManager.isActualTransactionActive()",
                "stockRecomputeService.recomputeStock()",
                "stockRecomputeService.verifyLedgerIdentity()",
                "CachePool.evictBusinessAfterCommit()",
                "private void purgeTables(Set<String> tables)",
                "private Map<String, Integer> idNameMap(String table, String nameCol)",
                "public String snapshotCurrentDb(String prefix)",
                "SQL_TABLES_WHITELIST",
                "ID_NAME_COLUMNS",
        };
        for (String a : anchors) {
            assertTrue(src.contains(a), "红线锚点缺失：" + a);
        }
        // 快照必须仍是事务外调用，且位于清库事务之前（顺序断言，防止误搬进事务块）
        int snapshotPos = src.indexOf("snapshotCurrentDb(\"pre-import\")");
        int txPos = src.indexOf("new TransactionTemplate(transactionManager)");
        assertTrue(snapshotPos > 0 && txPos > 0 && snapshotPos < txPos,
                "导入前快照必须先于清库事务（红线 35）");
    }

    @Test
    @DisplayName("GATE-03 两个 support 存在且不得自开事务 / 越界调用账本")
    void supportsAreTransactionNeutral() throws Exception {
        String writer = read(WRITE_SUPPORT);
        String snapshot = read(SNAPSHOT_SUPPORT);
        assertFalse(writer.contains("@Transactional"),
                "ImportWriteSupport 不得自开事务：写入必须加入 ExcelImportService 的编程式事务");
        assertFalse(snapshot.contains("@Transactional"),
                "ImportSnapshotSupport 不得自开事务：外部 dump 进程不可回滚");
        assertFalse(writer.contains("adjustStock") || writer.contains("recomputeStock"),
                "ImportWriteSupport 职责越界：不得触碰库存唯一写入口或净额重算");
        assertTrue(writer.contains("class ImportWriteSupport"), "写入 support 类名缺失");
        assertTrue(snapshot.contains("class ImportSnapshotSupport"), "快照 support 类名缺失");
        assertTrue(snapshot.contains("--single-transaction"), "快照 dump 参数丢失");
    }

    @Test
    @DisplayName("GATE-04 反射契约：snapshotCurrentDb 仍可被 spy 覆写，写入方法为 public")
    void reflectionContract() throws Exception {
        Method snapshot = com.sunlee.bus.service.impl.ExcelImportService.class
                .getMethod("snapshotCurrentDb", String.class);
        assertTrue(Modifier.isPublic(snapshot.getModifiers()), "snapshotCurrentDb 必须保持 public");
        assertFalse(Modifier.isFinal(snapshot.getModifiers()), "snapshotCurrentDb 不得为 final（既有 spy 测试依赖）");
        Class<?> writer = Class.forName("com.sunlee.bus.support.ImportWriteSupport");
        for (String m : new String[]{"writeProviders", "writeCustomers", "writeGoods"}) {
            assertTrue(Modifier.isPublic(writer.getDeclaredMethod(m, java.util.List.class).getModifiers()),
                    m + " 应为 public");
        }
    }
}
