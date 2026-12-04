package com.sunlee.sys.service;

import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * v1.8.60 / Nit-2：{@code DataPurgeService} 拆分（查询/守卫 vs 事务内 DELETE）的回归。
 *
 * <p><b>本测试要防的三件事</b>：
 * <ol>
 *   <li><b>白名单闸门失效</b>：表名白名单随 {@code purgeSelected} 一起搬到了
 *       {@link PurgeSqlExecutor}，必须仍然<b>前置</b>（在触碰数据库之前抛异常），
 *       且 {@code DataPurgeService.purgeSelected} 这个既有反射入口的语义不能变；</li>
 *   <li><b>职责越界</b>：只读支持类 {@link PurgeQuerySupport} 里不得出现任何 DELETE / UPDATE 语句，
 *       否则「只读」这一前提被悄悄破坏，评审时无法再靠类名判断风险；</li>
 *   <li><b>对外契约漂移</b>：{@code loadDbConfig} / {@code describeTables} / {@code describeTargets}
 *       三个 public 方法被 {@code DataPurgeController}、{@code SnapshotQueryService}、
 *       {@code SnapshotRestoreService} 依赖，签名必须保持。</li>
 * </ol>
 */
@DisplayName("v1.8.60 / Nit-2 DataPurgeService 拆分回归")
class Nit2PurgeSplitV1860Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path SERVICE = MAIN_JAVA.resolve("com/sunlee/sys/service/DataPurgeService.java");
    private static final Path QUERY = MAIN_JAVA.resolve("com/sunlee/sys/service/PurgeQuerySupport.java");
    private static final Path EXECUTOR = MAIN_JAVA.resolve("com/sunlee/sys/service/PurgeSqlExecutor.java");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8);
    }

    /**
     * 得到「只剩代码」的文本：<b>先屏蔽字符串/字符字面量，再剥注释</b>。
     *
     * <p>屏蔽字面量的原因与 {@code Nit2RbacSplitV1860Test} 相同：SQL 文本里含 {@code (*)}、
     * 通配路径里含「斜杠+星号」形态，朴素剥注释会把字面量内容误判为注释起点并吞掉真实代码。
     * 代价是「位于字符串常量内的字面量」必须对<b>原始文本</b>断言（见各用例注释）。
     */
    private static String code(String src) {
        String masked = src.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
                .replaceAll("'(?:\\\\.|[^'\\\\])*'", "''");
        String t = masked.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    private static Method purgeSelected() throws Exception {
        Method m = DataPurgeService.class.getDeclaredMethod("purgeSelected", List.class, boolean.class);
        m.setAccessible(true);
        return m;
    }

    private static DataPurgeService purgeServiceWith(JdbcTemplate jdbc) {
        DataPurgeService svc = new DataPurgeService();
        ReflectionTestUtils.setField(svc, "jdbcTemplate", jdbc);
        return svc;
    }

    @Test
    @DisplayName("★ 执行器白名单：非白名单表名在触碰数据库之前被拒")
    void executorRejectsUnknownTableBeforeTouchingDb() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> PurgeSqlExecutor.execute(jdbc, List.of("sys_user"), false));
        assertTrue(ex.getMessage().contains("非法表名"), "实际=" + ex.getMessage());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("★ 门面等价：DataPurgeService.purgeSelected 委派后仍前置拒绝，且不触碰数据库")
    void facadeStillRejectsUnknownTable() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DataPurgeService svc = purgeServiceWith(jdbc);

        InvocationTargetException wrap = assertThrows(InvocationTargetException.class,
                () -> purgeSelected().invoke(svc, List.of("sys_user"), false));
        assertTrue(wrap.getCause() instanceof BusinessException, "实际=" + wrap.getCause());
        assertTrue(wrap.getCause().getMessage().contains("非法表名"), "实际=" + wrap.getCause().getMessage());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("★ 白名单与清空范围同源：7 张表全部通过（正样本，防闸门误伤）")
    void whitelistMatchesPurgeScope() throws Exception {
        assertEquals(ExcelDataSchema.PURGE_SCOPE.keySet(), PurgeSqlExecutor.PURGEABLE_TABLES,
                "执行器白名单必须与 ExcelDataSchema.PURGE_SCOPE 完全一致，否则现有清空路径会被误拦");
        for (String table : ExcelDataSchema.PURGE_SCOPE.keySet()) {
            JdbcTemplate jdbc = mock(JdbcTemplate.class);
            DataPurgeService svc = purgeServiceWith(jdbc);
            assertDoesNotThrow(() -> purgeSelected().invoke(svc, List.of(table), false),
                    "清空数据路径不应被闸门拦截：" + table);
        }
    }

    @Test
    @DisplayName("null 表名同样被拒（防 NPE 绕过闸门）")
    void nullTableRejected() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        assertThrows(BusinessException.class,
                () -> PurgeSqlExecutor.execute(jdbc, java.util.Collections.singletonList(null), false));
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("★ 职责边界：只读支持类不得含任何 DELETE / UPDATE 语句")
    void querySupportIsReadOnly() throws IOException {
        String queryRaw = read(QUERY);
        String executorRaw = read(EXECUTOR);
        String query = code(queryRaw);
        String executor = code(executorRaw);
        // 活性：两个文件都确实读到，且命中已知字面量（SQL 文本在字符串常量内 → 用原始文本）
        assertTrue(queryRaw.contains("SELECT COUNT(*)"), "活性锚点缺失：PurgeQuerySupport 读到的不是预期文件");
        assertTrue(executorRaw.contains("DELETE FROM"), "活性锚点缺失：PurgeSqlExecutor 读到的不是预期文件");

        assertFalse(queryRaw.contains("DELETE FROM"), "职责越界：只读支持类里出现了 DELETE");
        assertFalse(queryRaw.contains("UPDATE bus_goods SET"), "职责越界：只读支持类里出现了 UPDATE");
        assertFalse(queryRaw.contains("FOREIGN_KEY_CHECKS"), "职责越界：会话级写相关变量不应出现在只读类");
        assertFalse(query.contains("jdbcTemplate.execute"), "职责越界：只读类不应执行写批次");

        // 反向：写操作必须只在执行器里
        assertTrue(executorRaw.contains("SET FOREIGN_KEY_CHECKS=0;"), "执行器丢失外键检查关闭");
        assertTrue(executorRaw.contains("SET FOREIGN_KEY_CHECKS=1;"), "执行器丢失异常路径复位（CON-10）");
        assertTrue(executor.contains("PURGEABLE_TABLES.contains(t)"), "执行器丢失表名白名单闸门");
    }

    @Test
    @DisplayName("★ 编排类不再持有统计与守卫实现，只做委派")
    void orchestratorDelegates() throws IOException {
        String svcRaw = read(SERVICE);
        String svc = code(svcRaw);
        assertTrue(svc.contains("PurgeSqlExecutor.execute(jdbcTemplate, tables, zeroGoodsNumber)"),
                "purgeSelected 应委派执行器");
        assertTrue(svc.contains("purgeQuerySupport.guardReferences"), "引用守卫应委派支持类");
        assertTrue(svc.contains("purgeQuerySupport.verifyCleared"), "事后校验应委派支持类");
        // SQL 文本在字符串常量内，屏蔽后不可见 → 负向必须对原始文本断言；
        // FOREIGN_KEY_CHECKS 在本类 Javadoc 的事务口径说明里出现过，故必须对「只剩代码」文本断言
        assertFalse(svcRaw.contains("SELECT COUNT(*)"), "职责回流：统计 SQL 又回到了编排类");
        assertFalse(svcRaw.contains("DELETE FROM"), "职责回流：DELETE 又回到了编排类");
        assertFalse(svc.contains("FOREIGN_KEY_CHECKS"), "职责回流：会话变量操作又回到了编排类");
    }

    @Test
    @DisplayName("★ 对外契约：三个只读 public 方法签名未变（Controller / 快照服务依赖）")
    void publicFacadeSignaturesUnchanged() throws Exception {
        assertEquals(Map.class, DataPurgeService.class.getMethod("loadDbConfig").getReturnType());
        assertEquals(List.class, DataPurgeService.class.getMethod("describeTables").getReturnType());
        assertEquals(List.class, DataPurgeService.class.getMethod("describeTargets").getReturnType());
        assertEquals(Map.class,
                DataPurgeService.class.getMethod("buildPlan", String.class).getReturnType());
        assertEquals(Map.class,
                DataPurgeService.class.getMethod("execute", String.class, List.class).getReturnType());
    }
}
