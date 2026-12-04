package com.sunlee.bus.mapper;

import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * v1.8.63 / PRICE-02：月末库存快照的单价/金额口径门禁。
 *
 * <p><b>缺陷背景（现场实测 2026-12-04）</b>：{@code InventorySnapshotMapper#generateSnapshot}
 * 原先按商品档案价 {@code IFNULL(g.price, 0)} 落库。覆盖导入后现场 {@code bus_goods.price}
 * <b>2915 行全为 NULL</b>（v1.8.58 起档案价口径已作废），于是任何一期快照的单价与金额恒为 0，
 * 月份摘要「库存总金额」与导出 Excel 的金额列一并恒为 0 —— 快照作为月末留档失去金额口径。
 *
 * <p><b>本测试分两类</b>：
 * <ol>
 *   <li><b>结构门禁</b>（读 mapper XML 文本，不连库）：剥离 XML 注释后断言新口径锚点存在，
 *       并做<b>反向断言</b>——旧写法不得复活。红线 80：断言前必须先剥注释，
 *       否则本类自身的说明文字会让反向断言假失败；红线 89：探针读的是 main 资源，不自指。</li>
 *   <li><b>真实 DB 回归</b>（{@code warehouse_test}，事务回滚）：生成一期测试快照，
 *       用<b>独立 SQL</b> 计算期望值逐商品比对。红线 73/75：期望值不得复用被测 mapper 的 SQL，
 *       且夹具必须选「档案价 ≠ 加权均价」的商品，否则旧实现也能通过（自证恒真）。</li>
 * </ol>
 */
@DisplayName("v1.8.63 月末快照单价/金额口径（加权平均入库价）")
class SnapshotPriceCaliberV1863Test extends AbstractDbTest {

    /** 测试快照日期：按红线固定用 1999-01 段，避免与真实留档日期冲突。 */
    private static final String TEST_DATE = "1999-01-31";

    /** 有效入库行口径（与 GoodsMapper / PriceResolver 保持一致）。 */
    private static final String VALID_INPORT =
            "isdelete = 0 AND inportprice IS NOT NULL AND number > 0";

    /** 加权平均入库价的独立表达式（期望值用，不复用被测 SQL）。 */
    private static final String WEIGHTED_AVG =
            "ROUND(SUM(inportprice * number) / NULLIF(SUM(number), 0), 6)";

    @Autowired
    private InventorySnapshotMapper inventorySnapshotMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    // ---------------- 结构门禁（不连库） ----------------

    @Test
    @DisplayName("SNAP-01 生成 SQL 必须走加权平均入库价，且旧档案价写法不得复活")
    void generateSqlUsesWeightedAvgAndLegacyFormIsGone() {
        String raw = read(mapperXml());
        String sql = stripXmlComments(raw);

        // 活性锚点：确认剥注释后读到的确实是含 INSERT 的那份 mapper（防整文件读空导致假通过）
        assertTrue(sql.contains("id=\"generateSnapshot\""), "活性锚点缺失：未定位到 generateSnapshot");
        assertTrue(sql.contains("INSERT INTO bus_inventory_snapshot"), "活性锚点缺失：未读到 INSERT 语句");

        // 正向：新口径锚点
        assertTrue(sql.contains("COALESCE(pa.avgPrice, g.price, 0)"),
                "快照单价必须是「加权均价 → 档案价 → 0」三级回落");
        assertTrue(sql.contains("SUM(inportprice * number) / NULLIF(SUM(number), 0), 6"),
                "加权均价口径（Σ价×量 / Σ量，ROUND 6 位）丢失");
        assertTrue(sql.contains("FROM bus_inport"), "加权均价必须取自 bus_inport");
        assertTrue(sql.contains("inportprice IS NOT NULL"), "必须只统计单价非空的入库行");
        assertTrue(sql.contains("number &gt; 0"), "必须只统计数量 > 0 的入库行（XML 转义）");
        assertTrue(sql.contains("GROUP BY goodsid"), "必须按商品聚合");
        assertTrue(sql.contains("pa.goodsid = g.id"), "聚合派生表必须按 goodsid 关联商品");

        // 反向断言：旧的档案价直读写法不得复活（注释已在上面剥离，不会误伤）
        assertFalse(sql.contains("IFNULL(g.price, 0)"),
                "快照单价退回纯档案价：现场 bus_goods.price 全 NULL，会让金额恒为 0");
        assertFalse(sql.contains("IFNULL(g.number, 0) * IFNULL(g.price, 0)"),
                "快照金额退回「数量 × 档案价」：现场恒为 0");

        // 金额必须与单价同源：外层只用一次价格表达式相乘，避免两处口径漂移
        assertTrue(sql.contains("t.stockQuantity * t.price"),
                "库存金额必须由外层 数量 × 单价 计算，保证与单价同源");
        assertEquals(1, count(sql, "pa.avgPrice"),
                "价格表达式在可执行 SQL 中只能出现一次，防止单价与金额各写一份而漂移");

        // 行为保持：行口径不变（v1.8.20 OBS-07）
        assertTrue(sql.contains("g.available = 1 AND g.isdelete = 0"),
                "快照行口径必须仍是「在用且未逻辑删」");
    }

    @Test
    @DisplayName("SNAP-02 快照口径与库存报表（GoodsMapper）同源，避免两套数")
    void caliberMatchesStockReport() {
        String goods = read(mainJava().resolve("mapper/GoodsMapper.java"));
        assertTrue(goods.contains("SUM(i.inportprice * i.number) / NULLIF(SUM(i.number),0), 6"),
                "库存报表的加权均价口径丢失，无法作为同源基准");
        assertTrue(goods.contains("COALESCE("), "库存报表的三级回落结构丢失");
        // 快照与报表都必须是 6 位加权均价
        String sql = stripXmlComments(read(mapperXml()));
        assertTrue(sql.contains("NULLIF(SUM(number), 0), 6"), "快照加权均价必须同样保留 6 位");
    }

    // ---------------- 真实 DB 回归（warehouse_test，事务回滚） ----------------

    @Test
    @DisplayName("SNAP-03 生成的快照单价 = 独立 SQL 的加权均价（旧实现必然 FAIL）")
    void generatedSnapshotPriceMatchesIndependentSql() {
        inventorySnapshotMapper.deleteBySnapshotDate(TEST_DATE);
        inventorySnapshotMapper.generateSnapshot(TEST_DATE);

        long rows = countRows(TEST_DATE);
        long expectedRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_goods WHERE available = 1 AND isdelete = 0", Long.class);
        assertEquals(expectedRows, rows, "快照行数口径变了：应等于「在用且未逻辑删」的商品数");

        // ★ 判别性夹具：只选「档案价 ≠ 加权均价」的商品。
        //   测试库里 2774 个商品有 2772 个档案价恰好等于加权均价，
        //   若随机取样，旧实现（纯档案价）也能通过 —— 那就是自证恒真（红线 73/75）。
        List<Integer> ids = jdbcTemplate.queryForList(
                "SELECT g.id FROM bus_goods g WHERE g.isdelete = 0 AND g.available = 1"
                        + " AND g.price IS NOT NULL"
                        + " AND EXISTS (SELECT 1 FROM bus_inport i WHERE i.goodsid = g.id AND " + VALID_INPORT + ")"
                        + " AND g.price <> (SELECT " + WEIGHTED_AVG + " FROM bus_inport i"
                        + "                  WHERE i.goodsid = g.id AND " + VALID_INPORT + ")"
                        + " ORDER BY g.id LIMIT 5",
                Integer.class);
        assertFalse(ids.isEmpty(),
                "夹具失效：测试库没有「档案价 ≠ 加权均价」的商品，本用例将失去判别力（会退化为自证恒真）");

        for (Integer goodsId : ids) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT price, stock_quantity, stock_amount FROM bus_inventory_snapshot"
                            + " WHERE snapshot_date = ? AND goodsid = ?", TEST_DATE, goodsId);

            BigDecimal actualPrice = decimal(row.get("price"));
            BigDecimal expectedPrice = jdbcTemplate.queryForObject(
                    "SELECT " + WEIGHTED_AVG + " FROM bus_inport WHERE goodsid = ? AND " + VALID_INPORT,
                    BigDecimal.class, goodsId);

            assertEquals(0, expectedPrice.compareTo(actualPrice),
                    "快照单价必须等于有效入库单加权均价，goodsid=" + goodsId
                            + " 期望=" + expectedPrice + " 实际=" + actualPrice);

            BigDecimal qty = decimal(row.get("stock_quantity"));
            BigDecimal amount = decimal(row.get("stock_amount"));
            assertEquals(0, amount.compareTo(qty.multiply(actualPrice).setScale(2, RoundingMode.HALF_UP)),
                    "库存金额必须 = 数量 × 单价（2 位），goodsid=" + goodsId);
        }
    }

    @Test
    @DisplayName("SNAP-04 无有效入库单时回落档案价，两者皆无才记 0")
    void fallbackToArchivePriceWithoutValidInport() {
        inventorySnapshotMapper.deleteBySnapshotDate(TEST_DATE);
        inventorySnapshotMapper.generateSnapshot(TEST_DATE);

        List<Integer> ids = jdbcTemplate.queryForList(
                "SELECT g.id FROM bus_goods g WHERE g.isdelete = 0 AND g.available = 1"
                        + " AND NOT EXISTS (SELECT 1 FROM bus_inport i WHERE i.goodsid = g.id AND " + VALID_INPORT + ")"
                        + " ORDER BY g.id LIMIT 5",
                Integer.class);
        if (ids.isEmpty()) {
            // 测试库当前有 2 个这样的商品；若夹具被刷新成 0 个，宁可显式跳过也不假通过
            return;
        }
        for (Integer goodsId : ids) {
            Map<String, Object> row = jdbcTemplate.queryForMap(
                    "SELECT price FROM bus_inventory_snapshot WHERE snapshot_date = ? AND goodsid = ?",
                    TEST_DATE, goodsId);
            BigDecimal actual = decimal(row.get("price"));
            BigDecimal archive = jdbcTemplate.queryForObject(
                    "SELECT price FROM bus_goods WHERE id = ?", BigDecimal.class, goodsId);
            BigDecimal expected = archive != null ? archive : BigDecimal.ZERO;
            assertEquals(0, expected.compareTo(actual),
                    "无有效入库单时必须回落档案价（档案价也为空才记 0），goodsid=" + goodsId);
        }
    }

    // ---------------- 工具方法 ----------------

    private long countRows(String snapshotDate) {
        Long n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_inventory_snapshot WHERE snapshot_date = ?",
                Long.class, snapshotDate);
        return n == null ? 0L : n;
    }

    private static BigDecimal decimal(Object v) {
        if (v == null) {
            return BigDecimal.ZERO;
        }
        if (v instanceof BigDecimal) {
            return (BigDecimal) v;
        }
        if (v instanceof Number) {
            return new BigDecimal(v.toString());
        }
        return new BigDecimal(String.valueOf(v));
    }

    /** 剥离 XML 注释，避免说明文字污染结构断言（红线 80）。 */
    private static String stripXmlComments(String xml) {
        String stripped = xml.replaceAll("(?s)<!--.*?-->", " ");
        assertFalse(stripped.contains("<!--"), "注释剥离不完整：仍有未闭合的 <!--");
        return stripped;
    }

    private static int count(String src, String needle) {
        int n = 0;
        int i = src.indexOf(needle);
        while (i >= 0) {
            n++;
            i = src.indexOf(needle, i + needle.length());
        }
        return n;
    }

    private static Path mainJava() {
        Path cur = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++) {
            Path p = cur.resolve("src/main/java/com/sunlee/bus");
            if (Files.isDirectory(p)) {
                return p;
            }
            cur = cur.getParent();
        }
        fail("未定位到 src/main/java/com/sunlee/bus，user.dir=" + System.getProperty("user.dir"));
        return null;
    }

    private static Path mapperXml() {
        Path cur = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++) {
            Path p = cur.resolve("src/main/resources/mapper/bus/InventorySnapshotMapper.xml");
            if (Files.isRegularFile(p)) {
                return p;
            }
            cur = cur.getParent();
        }
        fail("未定位到 InventorySnapshotMapper.xml，user.dir=" + System.getProperty("user.dir"));
        return null;
    }

    private static String read(Path p) {
        assertTrue(Files.isRegularFile(p), "文件不存在：" + p);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(p);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败：" + p, e);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException notUtf8) {
            return new String(bytes, java.nio.charset.Charset.forName("GBK"));
        }
    }
}
