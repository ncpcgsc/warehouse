package com.sunlee.bus.service.impl;

import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.DataPurgeService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * v1.8.60：SQL 表名/列名拼接点的白名单防退化闸门。
 *
 * <p><b>断言有效性</b>：负样本用例传入白名单外的表名（如 {@code sys_user}），
 * 修复前会直接拼进 {@code DELETE FROM} 语句执行；修复后必须在触碰数据库之前抛
 * {@link BusinessException}，且 {@code verifyNoInteractions(jdbc)} 证明闸门前置生效。
 *
 * <p>正样本遍历 {@link ExcelDataSchema#PURGE_SCOPE} 全部 7 张表，证明闸门
 * 不会误伤现有调用路径（当前所有调用方传入的都是常量）。
 */
@DisplayName("v1.8.60 SQL 表名白名单闸门")
class SqlTableWhitelistV1860Test {

    private static Method purgeTables() throws Exception {
        Method m = ExcelImportService.class.getDeclaredMethod("purgeTables", Set.class);
        m.setAccessible(true);
        return m;
    }

    private static Method idNameMap() throws Exception {
        Method m = ExcelImportService.class.getDeclaredMethod("idNameMap", String.class, String.class);
        m.setAccessible(true);
        return m;
    }

    private static Method purgeSelected() throws Exception {
        Method m = DataPurgeService.class.getDeclaredMethod("purgeSelected", List.class, boolean.class);
        m.setAccessible(true);
        return m;
    }

    private static ExcelImportService importServiceWith(JdbcTemplate jdbc) {
        ExcelImportService svc = new ExcelImportService();
        ReflectionTestUtils.setField(svc, "jdbcTemplate", jdbc);
        return svc;
    }

    private static DataPurgeService purgeServiceWith(JdbcTemplate jdbc) {
        DataPurgeService svc = new DataPurgeService();
        ReflectionTestUtils.setField(svc, "jdbcTemplate", jdbc);
        return svc;
    }

    @Test
    @DisplayName("★ ExcelImportService.purgeTables 拒绝白名单外表名，且不触碰数据库")
    void importPurgeRejectsUnknownTable() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ExcelImportService svc = importServiceWith(jdbc);

        InvocationTargetException wrap = assertThrows(InvocationTargetException.class,
                () -> purgeTables().invoke(svc, Set.of("sys_user")));
        assertTrue(wrap.getCause() instanceof BusinessException, "实际=" + wrap.getCause());
        assertTrue(wrap.getCause().getMessage().contains("非法表名"), "实际=" + wrap.getCause().getMessage());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("★ idNameMap 拒绝白名单外表名与不匹配的列名")
    void idNameMapRejectsUnknownTableOrColumn() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ExcelImportService svc = importServiceWith(jdbc);

        InvocationTargetException badTable = assertThrows(InvocationTargetException.class,
                () -> idNameMap().invoke(svc, "sys_user", "loginname"));
        assertTrue(badTable.getCause() instanceof BusinessException, "实际=" + badTable.getCause());

        // 表在白名单内但列名不匹配：同样必须拒绝（防「表对列错」的半合法拼接）
        InvocationTargetException badColumn = assertThrows(InvocationTargetException.class,
                () -> idNameMap().invoke(svc, "bus_goods", "goodsname"));
        assertTrue(badColumn.getCause() instanceof BusinessException, "实际=" + badColumn.getCause());

        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("★ DataPurgeService.purgeSelected 拒绝白名单外表名，且不触碰数据库")
    void purgeSelectedRejectsUnknownTable() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        DataPurgeService svc = purgeServiceWith(jdbc);

        InvocationTargetException wrap = assertThrows(InvocationTargetException.class,
                () -> purgeSelected().invoke(svc, List.of("sys_user"), false));
        assertTrue(wrap.getCause() instanceof BusinessException, "实际=" + wrap.getCause());
        assertTrue(wrap.getCause().getMessage().contains("非法表名"), "实际=" + wrap.getCause().getMessage());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("★ 清空范围 7 张表全部通过闸门（正样本，防误伤现有路径）")
    void whitelistedTablesStillPass() throws Exception {
        for (String table : ExcelDataSchema.PURGE_SCOPE.keySet()) {
            JdbcTemplate importJdbc = mock(JdbcTemplate.class);
            ExcelImportService importSvc = importServiceWith(importJdbc);
            assertDoesNotThrow(() -> purgeTables().invoke(importSvc, Set.of(table)),
                    "导入清空路径不应被闸门拦截：" + table);

            JdbcTemplate purgeJdbc = mock(JdbcTemplate.class);
            DataPurgeService purgeSvc = purgeServiceWith(purgeJdbc);
            assertDoesNotThrow(() -> purgeSelected().invoke(purgeSvc, List.of(table), false),
                    "清空数据路径不应被闸门拦截：" + table);
        }
    }
}
