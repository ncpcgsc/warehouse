package com.sunlee.sys.service;


import com.sunlee.bus.service.impl.ExcelImportService;
import com.sunlee.bus.service.impl.StockRecomputeService;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * CON-10：{@code SET FOREIGN_KEY_CHECKS} 会话状态必须在异常路径复位。
 *
 * <p><b>断言有效性</b>：把 DELETE 桩成抛 SQLException，若 {@code =1} 仍在 try 块内
 * 顺序执行（修复前的写法），{@code verify(st).execute("SET FOREIGN_KEY_CHECKS=1;")}
 * 必然 FAIL —— 这是一条能真正拦住回退的断言。
 */
@SuppressWarnings({"unchecked", "rawtypes"})
class FkChecksResetTest {

    private static final String DISABLE = "SET FOREIGN_KEY_CHECKS=0;";
    private static final String ENABLE = "SET FOREIGN_KEY_CHECKS=1;";

    private Method purgeTablesMethod() throws Exception {
        Method m = ExcelImportService.class.getDeclaredMethod("purgeTables", Set.class);
        m.setAccessible(true);
        return m;
    }

    @Test
    @DisplayName("★ CON-10：DELETE 抛 SQLException 时，FK_CHECKS 复位语句仍执行")
    void purgeTablesResetsFkChecksOnDeleteFailure() throws Exception {
        Connection conn = mock(Connection.class);
        Statement st = mock(Statement.class);
        when(conn.createStatement()).thenReturn(st);
        when(st.execute(startsWith("DELETE"))).thenThrow(new SQLException("simulated DELETE failure"));

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(inv -> {
            ConnectionCallback<?> cb = inv.getArgument(0);
            try {
                return cb.doInConnection(conn);
            } catch (SQLException e) {
                throw new UncategorizedSQLException("purge", "DELETE", e);
            }
        }).when(jdbc).execute(any(ConnectionCallback.class));

        ExcelImportService svc = new ExcelImportService();
        ReflectionTestUtils.setField(svc, "jdbcTemplate", jdbc);

        InvocationTargetException wrap = assertThrows(InvocationTargetException.class,
                () -> purgeTablesMethod().invoke(svc, Set.of("bus_goods")));
        assertTrue(wrap.getCause() instanceof BusinessException,
                "清库失败应包装为 BusinessException，实际=" + wrap.getCause());

        verify(st).execute(DISABLE);
        verify(st).execute(ENABLE);   // ★ 拦截点：修复前此句不会执行
        verify(st).close();
    }

    @Test
    @DisplayName("★ CON-10：正常路径复位恰好一次，且 DELETE 在同一 Statement 上执行")
    void purgeTablesResetsFkChecksOnSuccess() throws Exception {
        Connection conn = mock(Connection.class);
        Statement st = mock(Statement.class);
        when(conn.createStatement()).thenReturn(st);

        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(inv -> {
            ConnectionCallback<?> cb = inv.getArgument(0);
            return cb.doInConnection(conn);
        }).when(jdbc).execute(any(ConnectionCallback.class));

        ExcelImportService svc = new ExcelImportService();
        ReflectionTestUtils.setField(svc, "jdbcTemplate", jdbc);
        purgeTablesMethod().invoke(svc, Set.of("bus_goods"));

        verify(st).execute(DISABLE);
        verify(st).execute(startsWith("DELETE"));
        verify(st, times(1)).execute(ENABLE);
    }
}
