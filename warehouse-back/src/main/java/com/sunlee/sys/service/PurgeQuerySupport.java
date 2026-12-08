package com.sunlee.sys.service;

import com.sunlee.sys.common.JdbcUrls;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「清空数据」的<b>只读查询 / 目标展开 / 引用守卫 / 事后校验</b>支持类
 * （v1.8.60 / Nit-2 自 {@link DataPurgeService} 抽出）。
 *
 * <p><b>边界</b>：本类<b>只读</b>（SELECT COUNT / SUM）加<b>纯集合运算</b>（目标展开），
 * 不写任何数据、不管理事务、不发起快照；唯一写库动作在 {@link PurgeSqlExecutor}，
 * 编排（三道闸门 + 事务边界）在 {@link DataPurgeService}。
 *
 * <p><b>失败口径（v1.8.48 / E1，不得回退）</b>：统计失败一律<b>显式报错</b>，
 * 不再吞异常返回 -1 —— 原实现把「查询失败」显示成「-1 行」，与「空表」不可区分，
 * 会误导操作者以为「已经清干净了」。唯一容错点是 {@link #identity()}：
 * 它在清空事务<b>提交后</b>执行，仅作结果回显，统计失败降级为 "查询失败" 标记，
 * 不能冒泡成「清空失败」（数据已清、快照已在）。
 *
 * @Author: sunlee
 * @Date: 2026/12/04
 */
@Component
@Slf4j
class PurgeQuerySupport {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    // ==================================================================
    // 一、连接配置（只读展示，供页面加载）
    // ==================================================================

    /**
     * 读取运行时数据源配置。<b>密码一律脱敏</b>，只返回 host/port/库名/用户名/驱动/连接池参数。
     *
     * <p>刻意只读：修改连接需编辑 {@code application.yml} 后重启应用，
     * 页面不提供"改连接并重连"能力——那会在无人值守场景下把应用改到起不来。
     */
    Map<String, Object> loadDbConfig() {
        Map<String, Object> cfg = new LinkedHashMap<>();
        String url = null;
        String username = null;
        String driver = null;
        if (dataSource instanceof com.alibaba.druid.pool.DruidDataSource ds) {
            url = ds.getUrl();
            username = ds.getUsername();
            driver = ds.getDriverClassName();
            cfg.put("poolType", "Druid");
            cfg.put("initialSize", ds.getInitialSize());
            cfg.put("minIdle", ds.getMinIdle());
            cfg.put("maxActive", ds.getMaxActive());
            cfg.put("maxWait", ds.getMaxWait());
        } else {
            url = String.valueOf(dataSource);
            cfg.put("poolType", dataSource == null ? "unknown" : dataSource.getClass().getSimpleName());
        }
        cfg.put("password", "***（已脱敏，如需修改请编辑 application.yml 后重启）");
        cfg.put("driver", driver);

        // v1.8.48 Q6：从 jdbc url 解析 host / port / 库名，供页面友好展示。
        // URI 优先 + 正则兜底 + 解析失败显式报错（原正则不支持 IPv6/无端口/socket 形态，
        // 静默解析失败会让页面展示空库名——清空类操作最怕「连错了库还在猛点确认」）。
        if (url != null && url.startsWith("jdbc:")) {
            JdbcUrls.Endpoint ep = JdbcUrls.parse(url);
            cfg.put("host", ep.host());
            cfg.put("port", ep.port());
            cfg.put("database", ep.database());
        } else {
            // 非 jdbc 形态（如非 Druid 池的 toString()）：无可解析内容，保持空字段但不报错
            cfg.put("host", "");
            cfg.put("port", "");
            cfg.put("database", "");
        }
        cfg.put("url", url);
        cfg.put("username", username);
        return cfg;
    }

    // ==================================================================
    // 二、页面展示清单
    // ==================================================================

    /** 待清空表清单（表名 + 中文名 + 当前行数），供页面展示"将要清掉什么" */
    List<Map<String, Object>> describeTables() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> e : ExcelDataSchema.PURGE_SCOPE.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("table", e.getKey());
            row.put("name", e.getValue());
            row.put("rows", countRows(e.getKey()));
            list.add(row);
        }
        return list;
    }

    /**
     * 五类清除目标清单（v1.8.41）：key + 中文名 + 当前行数 + 是否联动 + 涉及表。
     *
     * <p>供「清空数据」页面渲染多选 checkbox；行数仅统计有效行（交易/商品按
     * {@code isdelete=0}，供应商/部门为全表——它们无逻辑删标志）。
     */
    List<Map<String, Object>> describeTargets() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> e : ExcelDataSchema.PURGE_TARGETS.entrySet()) {
            String key = e.getKey();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", key);
            row.put("name", e.getValue());
            row.put("rows", countTargetRows(key));
            row.put("linked", "inport".equals(key) || "sales".equals(key));
            row.put("tables", targetTables(key));
            list.add(row);
        }
        return list;
    }

    // ==================================================================
    // 三、目标展开与守卫
    // ==================================================================

    /** 目标 key 归一化：去 null / trim / 去重，只保留 {@link ExcelDataSchema#PURGE_TARGETS} 内合法项 */
    List<String> normalizeTargets(List<String> raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String t : raw) {
            if (t != null && !t.trim().isEmpty() && ExcelDataSchema.PURGE_TARGETS.containsKey(t.trim())) {
                seen.add(t.trim());
            }
        }
        return new ArrayList<>(seen);
    }

    /** 由勾选类别展开「实际要 DELETE 的表集合」：交易联动（方案 A）+ 主数据目标表 */
    Set<String> expandTables(List<String> targets, boolean tradeLinked) {
        Set<String> tables = new LinkedHashSet<>();
        if (tradeLinked) {
            tables.addAll(ExcelDataSchema.PURGE_TRADE_TABLES);
        }
        for (String t : targets) {
            String tbl = ExcelDataSchema.PURGE_MASTER_TABLE.get(t);
            if (tbl != null) {
                tables.add(tbl);
            }
        }
        return tables;
    }

    /**
     * 引用守卫（红线 7：删主数据先做引用计数守卫）。
     *
     * <p>判定在「表展开之后」进行：若本次同时勾选了会连带删除的引用表（交易/结存），
     * 则已删表的引用不再构成障碍（对应引用表已在 {@code deleteTables} 中，跳过检查）。
     */
    void guardReferences(List<String> targets, Set<String> deleteTables) {
        if (targets.contains("goods")) {
            long refs = 0;
            if (!deleteTables.contains("bus_inport")) {
                refs += countWhere("bus_inport", "isdelete=0 AND goodsid IS NOT NULL");
            }
            if (!deleteTables.contains("bus_sales")) {
                refs += countWhere("bus_sales", "isdelete=0 AND goodsid IS NOT NULL");
            }
            if (!deleteTables.contains("bus_stock")) {
                refs += countWhere("bus_stock", "1=1");
            }
            if (refs > 0) {
                throw new BusinessException("产品信息被 " + refs + " 条明细/结存引用，无法清除；"
                        + "请先清除入库/出库明细（连带库存归零）后再试");
            }
        }
        if (targets.contains("provider")) {
            long refs = 0;
            if (!deleteTables.contains("bus_inport")) {
                refs += countWhere("bus_inport", "isdelete=0 AND providerid IS NOT NULL");
            }
            if (!deleteTables.contains("bus_goods")) {
                refs += countWhere("bus_goods", "isdelete=0 AND providerid IS NOT NULL");
            }
            if (refs > 0) {
                throw new BusinessException("供应商信息被 " + refs + " 条入库单/商品引用，无法清除；"
                        + "请先清除相关入库明细或产品信息后再试");
            }
        }
        if (targets.contains("customer")) {
            long refs = 0;
            if (!deleteTables.contains("bus_sales")) {
                refs += countWhere("bus_sales", "isdelete=0 AND (customerid IS NOT NULL OR deptid IS NOT NULL)");
            }
            if (!deleteTables.contains("bus_stock")) {
                refs += countWhere("bus_stock", "customer_id IS NOT NULL");
            }
            if (refs > 0) {
                throw new BusinessException("部门信息被 " + refs + " 条出库单/结存引用，无法清除；"
                        + "请先清除出库明细（连带库存归零）后再试");
            }
        }
    }

    /** 清空后自检：本次删除的表都应为空；联动清交易但保留商品表时，商品数量须已归零 */
    void verifyCleared(Set<String> deleteTables, boolean tradeLinked) {
        for (String t : deleteTables) {
            int left = countRows(t);
            if (left != 0) {
                throw new BusinessException("表 " + t + " 清空后仍剩余 " + left + " 行，已回滚");
            }
        }
        if (tradeLinked && !deleteTables.contains("bus_goods")) {
            long nonzero = countWhere("bus_goods", "isdelete=0 AND number <> 0");
            if (nonzero != 0) {
                throw new BusinessException("清空后仍有 " + nonzero + " 个商品数量未归零，已回滚");
            }
        }
    }

    // ==================================================================
    // 四、统计原语
    // ==================================================================

    /**
     * 表行数统计。<b>v1.8.48（E1）：统计失败显式报错</b>，不再吞异常返回 -1 ——
     * 原实现把「查询失败」显示成「-1 行」，与「空表」不可区分，误导操作者。
     * 各调用方语义：
     * <ul>
     *   <li>{@code DataPurgeService#execute} 清空前计数 / {@link #verifyCleared} 清空后自检 —— 失败即中止（安全侧）；</li>
     *   <li>{@link #describeTables} / {@link #describeTargets} 页面展示 —— 失败走错误态，前端可刷新重试；</li>
     *   <li>{@link #identity} 清空后回显 —— 单独容错（清空已提交，不能因回显统计失败而报「操作失败」）。</li>
     * </ul>
     */
    int countRows(String table) {
        try {
            Integer n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM `" + table + "`", Integer.class);
            return n == null ? 0 : n;
        } catch (Exception e) {
            log.warn("[清空数据] 统计行数失败 table={} err={}", table, e.getMessage());
            throw new BusinessException("表统计失败，请刷新重试");
        }
    }

    /**
     * 允许拼进动态 SQL 的「表 + WHERE」组合白名单（v1.8.74 / P2-1）。
     *
     * <p>{@link #countWhere} 与 {@link #countTargetRows} 把字符串直接拼进 SQL。
     * 当前调用方全是内部硬编码常量，无外部输入路径；但作为防御纵深，
     * 在拼接前校验组合必须在白名单内，避免将来有人误把页面参数透传进来形成注入面。
     * 表名与条件都必须完全相等（大小写敏感），不接受任何额外字符。
     */
    private static final Map<String, Set<String>> ALLOWED_WHERE = buildAllowedWhere();

    private static Map<String, Set<String>> buildAllowedWhere() {
        Map<String, Set<String>> m = new LinkedHashMap<>();
        m.put("bus_inport", Set.of(
                "isdelete=0 AND goodsid IS NOT NULL",
                "isdelete=0 AND providerid IS NOT NULL",
                "isdelete=0"));
        m.put("bus_sales", Set.of(
                "isdelete=0 AND goodsid IS NOT NULL",
                "isdelete=0 AND (customerid IS NOT NULL OR deptid IS NOT NULL)",
                "isdelete=0"));
        m.put("bus_stock", Set.of("1=1", "customer_id IS NOT NULL"));
        m.put("bus_goods", Set.of(
                "isdelete=0 AND providerid IS NOT NULL",
                "isdelete=0 AND number <> 0",
                "isdelete=0"));
        return Collections.unmodifiableMap(m);
    }

    /** 表 + WHERE 组合是否在白名单内（包内可见，供门禁测试断言） */
    static boolean isAllowedWhere(String table, String whereClause) {
        if (table == null || whereClause == null) {
            return false;
        }
        Set<String> allowed = ALLOWED_WHERE.get(table);
        return allowed != null && allowed.contains(whereClause);
    }

    /** 校验白名单，命中即返回，否则抛异常（不让非法组合进入 SQL 拼接） */
    private static void requireAllowedWhere(String table, String whereClause) {
        if (!isAllowedWhere(table, whereClause)) {
            log.error("[清空数据] 拒绝非白名单 SQL 组合 table={} where={}", table, whereClause);
            throw new BusinessException("数据引用检查被拒绝：非法的统计条件");
        }
    }

    /**
     * 带 WHERE 条件的行数统计。<b>守卫/校验专用</b>：查询失败必须抛异常中止，
     * 不能静默当作「无引用」放过（否则守卫形同虚设）。
     *
     * <p><b>v1.8.74 / P2-1</b>：拼接前先过白名单，非法表/条件直接拒绝。
     */
    long countWhere(String table, String whereClause) {
        requireAllowedWhere(table, whereClause);
        try {
            Long n = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM `" + table + "` WHERE " + whereClause, Long.class);
            return n == null ? 0 : n;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("数据引用检查失败（表 " + table + "），已中止：" + e.getMessage());
        }
    }

    /** 某类清除目标当前有效行数（展示用；v1.8.48 E1：失败与 {@link #countRows} 同口径显式报错） */
    int countTargetRows(String key) {
        String table;
        String where;
        switch (key) {
            case "inport": table = "bus_inport"; where = "isdelete=0"; break;
            case "sales": table = "bus_sales"; where = "isdelete=0"; break;
            case "goods": table = "bus_goods"; where = "isdelete=0"; break;
            case "provider": table = "bus_provider"; where = null; break;
            case "customer": table = "bus_customer"; where = null; break;
            default: return 0;
        }
        if (where != null) {
            requireAllowedWhere(table, where);
        }
        try {
            Integer n = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM `" + table + "`" + (where == null ? "" : " WHERE " + where),
                    Integer.class);
            return n == null ? 0 : n;
        } catch (Exception e) {
            log.warn("[清空数据] 统计目标行数失败 key={} table={} err={}", key, table, e.getMessage());
            throw new BusinessException("表统计失败，请刷新重试");
        }
    }

    /** 某类清除目标实际涉及的表清单（用于页面展示「勾了它会连带清什么」） */
    List<String> targetTables(String key) {
        if ("inport".equals(key) || "sales".equals(key)) {
            return ExcelDataSchema.PURGE_TRADE_TABLES;
        }
        String tbl = ExcelDataSchema.PURGE_MASTER_TABLE.get(key);
        return tbl == null ? Collections.emptyList() : Collections.singletonList(tbl);
    }

    // ==================================================================
    // 五、清空后恒等式复核（仅回显，容错）
    // ==================================================================

    /**
     * 清空后恒等式复核：两侧都应为 0 且相等。
     *
     * <p>v1.8.48（E1）：本方法在清空事务<b>提交后</b>执行，仅作结果回显 ——
     * 统计失败不能冒泡成「清空失败」（数据已清、快照已在），降级为 "查询失败" 标记。
     */
    Map<String, Object> identity() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stock", identitySide("bus_stock"));
        m.put("goods", identitySide("bus_goods"));
        return m;
    }

    private Object identitySide(String table) {
        try {
            return countRows(table) == 0 ? 0 : sumNumber(table);
        } catch (BusinessException e) {
            log.warn("[清空数据] 清空后恒等式回显统计失败 table={}（清空已提交，仅回显降级）", table);
            return "查询失败";
        }
    }

    private Object sumNumber(String table) {
        try {
            return jdbcTemplate.queryForObject("SELECT COALESCE(SUM(number),0) FROM `" + table + "`",
                    Object.class);
        } catch (Exception e) {
            return "n/a";
        }
    }
}
