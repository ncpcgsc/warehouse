package com.sunlee.bus.mapper;

import com.sunlee.bus.entity.Goods;
import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.common.SqlRowReader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.60 / PERF-01 + PERF-03 真实 DB 回归：预警 TopN 与万能查询排序下推的<b>等价性</b>。
 *
 * <p>两个改动都是「换一种更省的 SQL 写法」，风险全在<b>结果集是否逐条一致</b>。
 * 因此本测试不比对被测 SQL 自身，而是用<b>独立的参考 SQL</b>（旧实现的全量物化写法 /
 * 前端排序规则的 SQL 表达）算出期望值，再与新实现逐条比对 —— 避免自证恒真（红线 66/70）。
 *
 * <p>红线 64：夹具全部动态选取，不硬编码业务主键。
 */
@DisplayName("v1.8.60 预警 TopN 与万能查询排序下推（真实 DB 等价性）")
class PerfQueriesV1860DbTest extends AbstractDbTest {

    @Autowired
    private GoodsMapper goodsMapper;

    @Autowired
    private ReportMapper reportMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ---------------- PERF-01：预警 TopN ----------------

    @Test
    @DisplayName("PERF-01-DB1 countWarning 与全量预警行数一致（同一过滤条件）")
    void warningCountMatchesFullList() {
        List<Goods> all = goodsMapper.loadAllWarning();
        long count = goodsMapper.countWarning();
        assertEquals(all.size(), count, "countWarning 必须与 loadAllWarning 的行数一致");
    }

    @Test
    @DisplayName("PERF-01-DB2 loadWarningTop 与独立 SQL 的排序口径逐条一致")
    void warningTopMatchesIndependentOrdering() {
        int limit = 5;
        List<Goods> top = goodsMapper.loadWarningTop(limit);
        // 独立期望：把前端排序规则直接写成 SQL（缺货优先 → 比值升序 → id 升序）
        List<Integer> expectedIds = jdbcTemplate.queryForList(
                "SELECT id FROM bus_goods WHERE dangernum > number AND isdelete = 0 "
                        + "ORDER BY (CASE WHEN number IS NULL OR number <= 0 THEN 0 ELSE 1 END) ASC, "
                        + "         (CASE WHEN dangernum > 0 THEN IFNULL(number, 0) / dangernum ELSE 0 END) ASC, "
                        + "         id ASC LIMIT " + limit,
                Integer.class);
        assertFalse(expectedIds.isEmpty(), "夹具失效：测试库没有预警商品");

        List<Integer> actualIds = top.stream().map(Goods::getId).collect(Collectors.toList());
        assertEquals(expectedIds, actualIds, "TopN 的顺序必须与独立 SQL 完全一致");
    }

    @Test
    @DisplayName("PERF-01-DB3 TopN 是全量预警的前缀（不得漏行/多行）")
    void warningTopIsPrefixOfFullList() {
        List<Goods> all = goodsMapper.loadAllWarning();
        if (all.isEmpty()) {
            return; // 夹具为空时本条无意义（前一条已断言夹具有效）
        }
        int limit = Math.min(3, all.size());
        List<Integer> topIds = goodsMapper.loadWarningTop(limit).stream()
                .map(Goods::getId).collect(Collectors.toList());
        List<Integer> sortedAll = all.stream()
                .sorted(Comparator
                        .comparingInt((Goods g) -> (g.getNumber() == null || g.getNumber().signum() <= 0) ? 0 : 1)
                        .thenComparing(g -> {
                            if (g.getDangernum() == null || g.getDangernum() <= 0) {
                                return java.math.BigDecimal.ZERO;
                            }
                            java.math.BigDecimal n = g.getNumber() == null
                                    ? java.math.BigDecimal.ZERO : g.getNumber();
                            return n.divide(java.math.BigDecimal.valueOf(g.getDangernum()),
                                    12, java.math.RoundingMode.HALF_UP);
                        })
                        .thenComparing(Goods::getId))
                .map(Goods::getId)
                .collect(Collectors.toList());
        assertEquals(sortedAll.subList(0, limit), topIds,
                "TopN 必须等于「按同一规则排序后的全量列表」的前 limit 项");
    }

    // ---------------- PERF-03：万能查询排序下推 ----------------

    /**
     * 旧实现（v1.8.59）的参考 SQL：两个分支<b>全量</b>拼派生表，再对格式化字符串排序分页。
     * 这里用 {@code JdbcTemplate} 独立执行，作为新实现的期望值。
     */
    private List<Map<String, Object>> referenceUnified(boolean includeIn, boolean includeOut,
                                                       Integer goodsid, Integer providerid, Integer customerid,
                                                       String startTime, String endTime,
                                                       int offset, int limit) {
        StringBuilder sb = new StringBuilder();
        sb.append("SELECT t.type AS type, t.billId AS billId, t.billTime AS billTime FROM (");
        if (includeIn) {
            sb.append("SELECT '入库' AS type, i.id AS billId, ")
              .append("DATE_FORMAT(i.inporttime, '%Y-%m-%d %H:%i:%s') AS billTime ")
              .append("FROM bus_inport i WHERE i.isdelete = 0");
            if (goodsid != null) {
                sb.append(" AND i.goodsid = ").append(goodsid);
            }
            if (providerid != null) {
                sb.append(" AND i.providerid = ").append(providerid);
            }
            if (startTime != null && !startTime.isEmpty()) {
                sb.append(" AND i.inporttime >= STR_TO_DATE('").append(startTime).append("', '%Y-%m-%d')");
            }
            if (endTime != null && !endTime.isEmpty()) {
                sb.append(" AND i.inporttime < DATE_ADD(STR_TO_DATE('").append(endTime)
                  .append("', '%Y-%m-%d'), INTERVAL 1 DAY)");
            }
        }
        if (includeIn && includeOut) {
            sb.append(" UNION ALL ");
        }
        if (includeOut) {
            sb.append("SELECT '出库' AS type, s.id AS billId, ")
              .append("DATE_FORMAT(s.salestime, '%Y-%m-%d %H:%i:%s') AS billTime ")
              .append("FROM bus_sales s WHERE s.isdelete = 0");
            if (goodsid != null) {
                sb.append(" AND s.goodsid = ").append(goodsid);
            }
            if (customerid != null) {
                sb.append(" AND s.customerid = ").append(customerid);
            }
            if (startTime != null && !startTime.isEmpty()) {
                sb.append(" AND s.salestime >= STR_TO_DATE('").append(startTime).append("', '%Y-%m-%d')");
            }
            if (endTime != null && !endTime.isEmpty()) {
                sb.append(" AND s.salestime < DATE_ADD(STR_TO_DATE('").append(endTime)
                  .append("', '%Y-%m-%d'), INTERVAL 1 DAY)");
            }
        }
        // 与新实现相同的确定性次级键（单据号 DESC + 类型），否则同时间戳并列行会让两次执行结果不同，
        // 无法做逐条等价性比对（旧实现正是因为缺这个键才分页不稳定）。
        sb.append(") t ORDER BY t.billTime DESC, t.billId DESC, t.type ASC LIMIT ")
          .append(offset).append(", ").append(limit);
        return jdbcTemplate.queryForList(sb.toString());
    }

    /** 把结果集规约成「type|billId|billTime」三元组列表，便于逐条比对。 */
    private static List<String> keys(List<Map<String, Object>> rows) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add(String.valueOf(SqlRowReader.get(r, "type"))
                    + "|" + String.valueOf(SqlRowReader.get(r, "billId"))
                    + "|" + String.valueOf(SqlRowReader.get(r, "billTime")));
        }
        return out;
    }

    @Test
    @DisplayName("PERF-03-DB1 type=all 首页：新实现与旧实现结果集一致，且时间单调不增")
    void unifiedAllFirstPageMatchesReference() {
        int limit = 5;
        List<Map<String, Object>> actual = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, true, true, 0, limit, limit);
        List<Map<String, Object>> expected = referenceUnified(true, true, null, null, null, null, null, 0, limit);

        assertEquals(keys(expected), keys(actual),
                "type=all 首页必须与「全量物化 + 外层排序」的旧实现逐条一致");
        assertDescendingTime(actual);
    }

    @Test
    @DisplayName("PERF-03-DB2 type=all 第二页：排序下推后翻页结果仍与旧实现一致")
    void unifiedAllSecondPageMatchesReference() {
        int limit = 5;
        int offset = limit;
        int fetch = offset + limit;
        List<Map<String, Object>> actual = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, true, true, offset, limit, fetch);
        List<Map<String, Object>> expected = referenceUnified(true, true, null, null, null, null, null, offset, limit);

        assertEquals(keys(expected), keys(actual), "第二页必须与旧实现逐条一致");
        assertDescendingTime(actual);
    }

    @Test
    @DisplayName("PERF-03-DB3 type=in / type=out：单分支结果与旧实现一致")
    void unifiedSingleBranchMatchesReference() {
        int limit = 5;
        List<Map<String, Object>> in = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, true, false, 0, limit, limit);
        assertEquals(keys(referenceUnified(true, false, null, null, null, null, null, 0, limit)), keys(in),
                "type=in 必须与旧实现一致");
        assertDescendingTime(in);

        List<Map<String, Object>> out = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, false, true, 0, limit, limit);
        assertEquals(keys(referenceUnified(false, true, null, null, null, null, null, 0, limit)), keys(out),
                "type=out 必须与旧实现一致");
        assertDescendingTime(out);
    }

    @Test
    @DisplayName("PERF-03-DB4 带日期区间：sargable 条件在新旧实现下结果一致")
    void unifiedWithDateRangeMatchesReference() {
        int limit = 5;
        String start = "2026-01-01";
        String end = "2026-12-31";
        List<Map<String, Object>> actual = reportMapper.queryUnifiedTransactions(
                null, null, null, start, end, true, true, 0, limit, limit);
        List<Map<String, Object>> expected = referenceUnified(true, true, null, null, null, start, end, 0, limit);

        assertEquals(keys(expected), keys(actual), "带日期区间时必须与旧实现一致");
        assertDescendingTime(actual);
    }

    @Test
    @DisplayName("PERF-03-DB5 分页稳定：连续两页无重复，且等于一次取 2×limit 行")
    void paginationIsStableAndNonOverlapping() {
        int limit = 5;
        List<Map<String, Object>> p1 = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, true, true, 0, limit, limit);
        List<Map<String, Object>> p2 = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, true, true, limit, limit, limit * 2);
        List<Map<String, Object>> whole = reportMapper.queryUnifiedTransactions(
                null, null, null, null, null, true, true, 0, limit * 2, limit * 2);

        List<String> k1 = keys(p1);
        List<String> k2 = keys(p2);
        List<String> kw = keys(whole);

        assertEquals(limit, k1.size(), "第一页应返回 limit 行");
        assertEquals(limit, k2.size(), "第二页应返回 limit 行");
        // 无重复：这是旧实现（时间戳并列且无次级键）做不到的
        List<String> union = new ArrayList<>(k1);
        union.addAll(k2);
        assertEquals(union.size(), union.stream().distinct().count(),
                "两页之间不得出现重复行（旧实现因同时间戳并列会重复/漏行）");
        assertEquals(kw, union, "两页拼接必须等于一次取 2×limit 行的结果");
    }

    /** 断言 billTime 序列单调不增（排序下推后外层归并仍必须有序）。 */
    private static void assertDescendingTime(List<Map<String, Object>> rows) {
        String prev = null;
        for (Map<String, Object> r : rows) {
            String t = String.valueOf(SqlRowReader.get(r, "billTime"));
            if (prev != null && !Objects.equals(prev, t)) {
                assertTrue(prev.compareTo(t) >= 0,
                        "billTime 必须单调不增，实际：" + prev + " 之后出现 " + t);
            }
            prev = t;
        }
    }
}
