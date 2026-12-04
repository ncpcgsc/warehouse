package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.mapper.DashboardMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.sys.common.CollectUtils;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.SqlRowReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 商品域首页统计与最近操作支撑类。
 *
 * <p>v1.8.42 L1：把 GoodsController 中「首页统计（loadDashboardStats）」与
 * 「最近操作记录（loadRecentOperations）」两段较厚的聚合/组装逻辑抽到本类，
 * Controller 只做入参与响应包裹。相关 SQL 口径与注释一并保留，避免迁移失真。
 */
@Component
public class GoodsStatsSupport {

    private final IGoodsService goodsService;
    private final IInportService inportService;
    private final IOutboundService outboundService;
    private final DashboardMapper dashboardMapper;

    /** v1.8.52 / T-02：统一时间源（测试可注入 Clock.fixed 锁定「今天」，避免跨日/跨月抖动） */
    private final java.time.Clock clock;

    @Autowired
    public GoodsStatsSupport(IGoodsService goodsService,
                             IInportService inportService,
                             IOutboundService outboundService,
                             DashboardMapper dashboardMapper,
                             java.time.Clock clock) {
        this.goodsService = goodsService;
        this.inportService = inportService;
        this.outboundService = outboundService;
        this.dashboardMapper = dashboardMapper;
        this.clock = clock != null ? clock : java.time.Clock.systemDefaultZone();
    }

    /**
     * 加载首页统计数据。
     * v1.8.34（审查 P2-13）：原实现 8 条串行 SQL 合并为 3 条（商品 4 项统计 + 近 7 日趋势 2 条）。
     */
    public Map<String, Object> buildDashboardStats() {
        Map<String, Object> result = new HashMap<>();
        LocalDate today = LocalDate.now(clock);

        // ① 商品 4 项统计：一条聚合 SQL（@TableLogic 自动追加 isdelete=0）
        QueryWrapper<Goods> goodsStatsQuery = new QueryWrapper<>();
        goodsStatsQuery.select(
                "COUNT(*) AS goodsTotal",
                "IFNULL(SUM(number), 0) AS stockTotal",
                "IFNULL(SUM(CASE WHEN dangernum > number THEN 1 ELSE 0 END), 0) AS warningCount",
                "IFNULL(SUM(CASE WHEN dangernum > number AND number = 0 THEN 1 ELSE 0 END), 0) AS outOfStockCount");
        Map<String, Object> goodsStats = goodsService.getMap(goodsStatsQuery);
        result.put("goodsTotal", goodsStats != null && goodsStats.get("goodsTotal") != null
                ? ((Number) goodsStats.get("goodsTotal")).longValue() : 0L);
        result.put("stockTotal", goodsStats != null && goodsStats.get("stockTotal") != null
                ? goodsStats.get("stockTotal") : 0);
        result.put("warningCount", goodsStats != null && goodsStats.get("warningCount") != null
                ? ((Number) goodsStats.get("warningCount")).longValue() : 0L);
        result.put("outOfStockCount", goodsStats != null && goodsStats.get("outOfStockCount") != null
                ? ((Number) goodsStats.get("outOfStockCount")).longValue() : 0L);

        // ② 近 7 日出入库趋势（按天聚合；今日桶即「今日入库/出库数量」）
        Date weekStart = java.sql.Timestamp.valueOf(today.minusDays(6).atStartOfDay());
        QueryWrapper<Inport> weekInportQuery = new QueryWrapper<>();
        weekInportQuery.select("DATE_FORMAT(inporttime,'%Y-%m-%d') as d", "IFNULL(SUM(number), 0) as total")
                .ge("inporttime", weekStart).groupBy("d");
        Map<String, Object> inportDayMap = toDayMap(inportService.listMaps(weekInportQuery));
        QueryWrapper<Outbound> weekOutboundQuery = new QueryWrapper<>();
        weekOutboundQuery.select("DATE_FORMAT(salestime,'%Y-%m-%d') as d", "IFNULL(SUM(number), 0) as total")
                .ge("salestime", weekStart).groupBy("d");
        Map<String, Object> outboundDayMap = toDayMap(outboundService.listMaps(weekOutboundQuery));

        result.put("todayInport", dayValue(inportDayMap, today));
        result.put("todayOutbound", dayValue(outboundDayMap, today));

        List<String> weekLabels = new ArrayList<>();
        List<BigDecimal> weekInport = new ArrayList<>();
        List<BigDecimal> weekOutbound = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            weekLabels.add(String.format("%02d-%02d", day.getMonthValue(), day.getDayOfMonth()));
            weekInport.add(dayValue(inportDayMap, day));
            weekOutbound.add(dayValue(outboundDayMap, day));
        }
        result.put("weekLabels", weekLabels);
        result.put("weekInport", weekInport);
        result.put("weekOutbound", weekOutbound);
        return result;
    }

    /**
     * 加载最近操作记录（进货、出库、进货退货、出库退货），按时间倒序取前 10 条。
     *
     * <p><b>v1.8.51 / DAT-01</b>：原实现是 4 条独立 {@code SELECT ... ORDER BY time DESC LIMIT 10}
     * + Java 合并排序，共 4 次往返；现收敛为 {@link DashboardMapper#listRecentOperations()}
     * 一条 {@code UNION ALL}（每个分支仍各自 LIMIT 10，全局 Top10 必然落在各分支 Top10
     * 之内，结果集等价），排序交给数据库，Java 侧只做商品名批量回填与响应组装。
     *
     * <p>口径零漂移：逻辑删过滤、时间列、四类标签、返回键名
     * {@code type/typeTag/goodsname/number/time/operateperson} 与 {@link DataGridView}
     * 的 {@code count} 语义全部保持；并列时间用 {@code opRank/opId} 做确定性次级排序。
     */
    public DataGridView buildRecentOperations() {
        List<Map<String, Object>> rows = dashboardMapper.listRecentOperations();
        List<Map<String, Object>> allOps = new ArrayList<>();
        if (rows == null || rows.isEmpty()) {
            return new DataGridView(0L, allOps);
        }

        // 一次性批量预加载涉及的商品名称，消除 N+1
        Set<Integer> goodsIds = new HashSet<>();
        for (Map<String, Object> row : rows) {
            addId(goodsIds, SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsid")));
        }
        Map<Integer, String> goodsNameMap = goodsIds.isEmpty() ? Collections.emptyMap()
                : CollectUtils.toNameMap(goodsService.listByIds(goodsIds), Goods::getId, Goods::getGoodsname);

        // 行已由 SQL 的 ORDER BY opTime DESC, opRank ASC, opId ASC 排好，Java 不再二次排序
        for (Map<String, Object> row : rows) {
            Integer goodsId = SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsid"));
            allOps.add(buildOpMap(
                    SqlRowReader.string(row, "opType"),
                    SqlRowReader.string(row, "typeTag"),
                    goodsId,
                    goodsNameMap.get(goodsId),
                    SqlRowReader.decimal(row, "number"),
                    toLegacyDate(SqlRowReader.get(row, "opTime")),
                    SqlRowReader.string(row, "operateperson")));
        }
        return new DataGridView((long) allOps.size(), allOps);
    }

    /**
     * v1.8.51 / DAT-01 口径保持：裸 SQL + resultType=Map 时 MariaDB 驱动把 DATETIME
     * 映射为 {@code LocalDateTime}，Jackson 会序列化成 {@code "2026-10-11T00:00:00"}；
     * 而旧实现走实体 {@code Date} 字段，在全局 {@code date-format=yyyy-MM-dd HH:mm:ss}
     * 下输出 {@code "2026-10-11 00:00:00"}。前端 fmtTime 虽能兼容，但原始 API 响应
     * 不应静默变形，故在此统一回 {@code java.sql.Timestamp}（Date 子类，沿用原格式器）。
     */
    private static Object toLegacyDate(Object v) {
        if (v instanceof java.time.LocalDateTime ldt) {
            return java.sql.Timestamp.valueOf(ldt);
        }
        if (v instanceof java.time.LocalDate ld) {
            return java.sql.Timestamp.valueOf(ld.atStartOfDay());
        }
        return v;
    }

    private Map<String, Object> toDayMap(List<Map<String, Object>> rows) {
        Map<String, Object> dayMap = new HashMap<>();
        if (rows == null) {
            return dayMap;
        }
        for (Map<String, Object> row : rows) {
            // v1.8.51 / DAT-02：统一走 SqlRowReader，消除 JDBC label 大小写依赖
            Object day = SqlRowReader.get(row, "d");
            if (day != null) {
                dayMap.put(String.valueOf(day), SqlRowReader.get(row, "total"));
            }
        }
        return dayMap;
    }

    private BigDecimal dayValue(Map<String, Object> dayMap, LocalDate day) {
        Object v = dayMap.get(day.toString());
        return v != null ? new BigDecimal(v.toString()) : BigDecimal.ZERO;
    }

    private Map<String, Object> buildOpMap(String type, String typeTag, Integer goodsId, String goodsName,
                                           BigDecimal number, Object time, String person) {
        Map<String, Object> op = new LinkedHashMap<>();
        op.put("type", type);
        op.put("typeTag", typeTag);
        op.put("goodsname", goodsName != null ? goodsName : "未知商品");
        op.put("number", number);
        op.put("time", time);
        op.put("operateperson", person);
        return op;
    }

    private static void addId(Set<Integer> ids, Integer id) {
        if (id != null) ids.add(id);
    }
}
