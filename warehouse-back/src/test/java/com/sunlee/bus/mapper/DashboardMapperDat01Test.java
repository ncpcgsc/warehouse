package com.sunlee.bus.mapper;

import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DAT-01（v1.8.51 / 批次 4）真实 SQL 等价性回归。
 *
 * <p>旧实现 = 四张表各取 Top10 + Java 合并排序取全局 Top10；新实现 = 一条
 * {@code UNION ALL}。本测试在 <b>warehouse_test 独立库</b>上分别用两种方式算出结果并逐项比对，
 * 证明「1 条 SQL」与「4 条 SQL」结果集等价，而不只是「SQL 能跑通」。
 *
 * <p>只读、零写入；{@link AbstractDbTest} 的 @Rollback 与生产库守卫同样生效。
 * 列标签大小写按 {@link #get} 兼容（MyBatis Map 与 JdbcTemplate 的 label 形态可能不同）。
 */
@DisplayName("DAT-01 UNION ALL 与旧 4 查询结果等价性（真实 DB）")
class DashboardMapperDat01Test extends AbstractDbTest {

    @Autowired
    private DashboardMapper dashboardMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 与 DashboardMapper 中四个 UNION 分支逐字对应的独立查询（旧实现口径）。 */
    private static final String[] BRANCH_SQL = {
            "SELECT '进货' AS opType, 'success' AS typeTag, goodsid, number, "
                    + "inporttime AS opTime, operateperson, 1 AS opRank, id AS opId "
                    + "FROM bus_inport WHERE isdelete = 0 ORDER BY inporttime DESC LIMIT 10",
            "SELECT '出库' AS opType, 'primary' AS typeTag, goodsid, number, "
                    + "salestime AS opTime, operateperson, 2 AS opRank, id AS opId "
                    + "FROM bus_sales WHERE isdelete = 0 ORDER BY salestime DESC LIMIT 10",
            "SELECT '进货退货' AS opType, 'warning' AS typeTag, goodsid, number, "
                    + "outputtime AS opTime, operateperson, 3 AS opRank, id AS opId "
                    + "FROM bus_outport WHERE isdelete = 0 ORDER BY outputtime DESC LIMIT 10",
            "SELECT '出库退货' AS opType, 'danger' AS typeTag, goodsid, number, "
                    + "salesbacktime AS opTime, operateperson, 4 AS opRank, id AS opId "
                    + "FROM bus_salesback WHERE isdelete = 0 ORDER BY salesbacktime DESC LIMIT 10"
    };

    @Test
    @DisplayName("DAT-01-DB1 UNION ALL 可执行、限 10 条、按时间倒序、标签合法")
    void unionQueryShape() {
        List<Map<String, Object>> rows = dashboardMapper.listRecentOperations();
        assertNotNull(rows, "Mapper 不得返回 null");
        assertFalse(rows.isEmpty(), "夹具失效：warehouse_test 四张单据表均为空，无法验证 UNION ALL");
        assertTrue(rows.size() <= 10, "最近操作最多 10 条，实际 " + rows.size());

        List<String> allowed = List.of("进货", "出库", "进货退货", "出库退货");
        for (Map<String, Object> row : rows) {
            String type = str(get(row, "opType"));
            assertTrue(allowed.contains(type), "未知操作类型 " + type);
        }
        // v1.8.53 候选 / T-03：原断言写成 `if (time instanceof java.sql.Timestamp ...)`,
        // 一旦 JDBC 把 opTime 映射成 LocalDateTime / java.util.Date / String，整个排序检查
        // 会一次都不执行却依旧 PASS（假绿）。改为「时间类型白名单 + 至少识别一行」的守卫，
        // 未知类型直接 fail；倒序判断与活性断言一并下沉到 assertDescending，便于纯单测覆盖。
        assertDescending(rows);
    }

    @Test
    @DisplayName("DAT-01-DB2 新 1 查询与旧 4 查询的全局 Top10 完全一致")
    void equivalentToLegacyFourQueries() {
        List<Map<String, Object>> merged = new ArrayList<>();
        for (String sql : BRANCH_SQL) {
            merged.addAll(jdbcTemplate.queryForList(sql));
        }
        assertFalse(merged.isEmpty(), "夹具失效：warehouse_test 四张单据表均为空，请先刷新测试库夹具");

        merged.sort(legacyComparator());
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < Math.min(10, merged.size()); i++) {
            expected.add(key(merged.get(i)));
        }

        List<Map<String, Object>> actualRows = dashboardMapper.listRecentOperations();
        List<String> actual = new ArrayList<>();
        for (Map<String, Object> row : actualRows) {
            actual.add(key(row));
        }

        assertEquals(expected, actual,
                "UNION ALL 单查询必须与「四表各 Top10 + Java 合并排序」得到相同的全局 Top10（含并列时间次序）");
    }

    /** 与 SQL 的 {@code ORDER BY opTime DESC, opRank ASC, opId ASC} 对齐；NULL 时间排最后。 */
    @SuppressWarnings("unchecked")
    private static Comparator<Map<String, Object>> legacyComparator() {
        return (a, b) -> {
            Object ta = get(a, "opTime");
            Object tb = get(b, "opTime");
            if (ta == null && tb == null) {
                return compareRankAndId(a, b);
            }
            if (ta == null) return 1;
            if (tb == null) return -1;
            int c = ((Comparable<Object>) tb).compareTo(ta);
            if (c != 0) return c;
            return compareRankAndId(a, b);
        };
    }

    private static int compareRankAndId(Map<String, Object> a, Map<String, Object> b) {
        int ra = num(get(a, "opRank"));
        int rb = num(get(b, "opRank"));
        if (ra != rb) return Integer.compare(ra, rb);
        // UNION 会把 varchar 业务编码与 int 自增主键统一成字符串，比较时按字符串口径
        return str(get(a, "opId")).compareTo(str(get(b, "opId")));
    }

    /** 大小写不敏感取值，屏蔽 JDBC label 大小写漂移（同 SqlRowReader 口径）。 */
    private static Object get(Map<String, Object> row, String key) {
        if (row == null) {
            return null;
        }
        Object v = row.get(key);
        if (v != null) {
            return v;
        }
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    /**
     * v1.8.53 候选 / T-03：断言结果集按 opTime 倒序，并<b>保证断言确实生效</b>。
     *
     * <p>原实现只认 {@code java.sql.Timestamp}，且没有任何「至少识别一行」的检查：
     * 一旦 JDBC 类型漂移（MariaDB 驱动/MyBatis 把列映射成 LocalDateTime、Date 或 String），
     * 排序分支一次都不执行，测试照样 PASS —— 这类「假绿」比没有测试更危险。
     * 现在未知类型直接 fail、全部行都识别不出直接 fail；NULL 时间按 SQL 口径排最后并跳过。
     *
     * <p>抽成包级静态方法是为了让 {@code DashboardTimeGuardV1853Test} 用内存夹具
     * 直接验证「乱序会 FAIL / 类型漂移不再假绿」，不必依赖真实 DB。
     *
     * @return 成功识别为受支持时间类型的行数
     */
    static int assertDescending(List<Map<String, Object>> rows) {
        int recognized = 0;
        java.time.Instant prev = null;
        List<Map<String, Object>> safeRows = rows == null ? List.of() : rows;
        for (Map<String, Object> row : safeRows) {
            Object time = get(row, "opTime");
            if (time == null) {
                // SQL 把 NULL 时间排在最后，不参与有序性比较（与 legacyComparator 口径一致）
                continue;
            }
            java.time.Instant cur = assertSupportedTime(time);
            recognized++;
            if (prev != null) {
                assertFalse(cur.isAfter(prev),
                        "SQL 返回行必须按 opTime 倒序，发现 " + cur + " 晚于前一行 " + prev);
            }
            prev = cur;
        }
        assertTrue(recognized > 0,
                "夹具失效 / 时间类型漂移：没有任何一行 opTime 被识别为受支持的时间类型（rows="
                        + safeRows.size() + "），排序断言实际未生效");
        return recognized;
    }

    /**
     * v1.8.53 候选 / T-03：时间类型白名单归一化。
     *
     * <p>支持 JDBC 与 java.time 常见形态；未收录的类型<b>显式失败</b>，绝不静默跳过。
     * 字符串按 {@code yyyy-MM-ddTHH:mm:ss} / {@code yyyy-MM-dd} 解析。
     */
    static java.time.Instant assertSupportedTime(Object time) {
        if (time instanceof java.sql.Timestamp ts) {
            return ts.toInstant();
        }
        if (time instanceof java.util.Date d) {
            // java.sql.Date / java.sql.Time 覆写的 toInstant() 会抛 UnsupportedOperationException，
            // 统一走 getTime() 毫秒口径，避免把「类型漂移」修成新的运行时异常。
            return java.time.Instant.ofEpochMilli(d.getTime());
        }
        if (time instanceof java.time.Instant i) {
            return i;
        }
        if (time instanceof java.time.LocalDateTime ldt) {
            return ldt.atZone(java.time.ZoneId.systemDefault()).toInstant();
        }
        if (time instanceof java.time.OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (time instanceof java.time.ZonedDateTime zdt) {
            return zdt.toInstant();
        }
        if (time instanceof java.time.LocalDate ld) {
            return ld.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();
        }
        if (time instanceof CharSequence cs) {
            String text = cs.toString().trim().replace(' ', 'T');
            try {
                return java.time.LocalDateTime.parse(text)
                        .atZone(java.time.ZoneId.systemDefault()).toInstant();
            } catch (Exception ignored) {
                try {
                    return java.time.LocalDate.parse(text)
                            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();
                } catch (Exception ignored2) {
                    // 落到下方显式 fail
                }
            }
        }
        org.junit.jupiter.api.Assertions.fail(time == null
                ? "opTime 为 null，排序断言无法生效"
                : "opTime 类型漂移，排序断言无法生效：" + time.getClass().getName() + "（值=" + time + "）");
        return null; // unreachable
    }

    private static int num(Object v) {
        return v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(str(v));
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 归一化业务键：数量用去尾零的十进制串，规避 UNION 前后 scale 差异带来的假 FAIL。 */
    private static String key(Map<String, Object> r) {
        return str(get(r, "opType")) + "|" + str(get(r, "opTime")) + "|"
                + str(get(r, "goodsid")) + "|" + decimal(get(r, "number")) + "|"
                + str(get(r, "operateperson"));
    }

    private static String decimal(Object v) {
        if (v == null || String.valueOf(v).isBlank()) {
            return "0";
        }
        try {
            return new BigDecimal(String.valueOf(v).trim()).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return "0";
        }
    }
}
