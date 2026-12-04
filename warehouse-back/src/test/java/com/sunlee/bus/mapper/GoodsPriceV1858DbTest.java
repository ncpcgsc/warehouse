package com.sunlee.bus.mapper;

import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.common.SqlRowReader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.58 真实 DB 回归：加权平均入库价 SQL 与选货弹窗价格/金额口径。
 *
 * <p>红线 64：夹具全部动态选取真实存在且无硬编码的商品 ID 与编码。
 * 期望值由独立 SQL 计算，不复用被测 Mapper 的 SQL，避免自证恒真。
 */
@DisplayName("v1.8.58 加权平均入库价与现有库存价格口径（真实 DB）")
class GoodsPriceV1858DbTest extends AbstractDbTest {

    @Autowired
    private GoodsMapper goodsMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final String VALID_INPORT =
            "isdelete = 0 AND inportprice IS NOT NULL AND number > 0";

    @Test
    @DisplayName("V58-DB1 批量加权均价与独立 SQL 逐商品一致，且列标签大小写稳健")
    void weightedAvgPriceMatchesIndependentSql() {
        List<Integer> ids = jdbcTemplate.queryForList(
                "SELECT DISTINCT goodsid FROM bus_inport WHERE " + VALID_INPORT
                        + " ORDER BY goodsid LIMIT 5",
                Integer.class);
        assertFalse(ids.isEmpty(), "夹具失效：测试库没有有效入库行");

        List<Map<String, Object>> rows = goodsMapper.selectWeightedAvgInportPrices(ids);
        assertEquals(ids.size(), rows.size(), "每个有效入库商品都应返回一行均价");

        for (Map<String, Object> row : rows) {
            Integer goodsId = SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsId"));
            BigDecimal actual = SqlRowReader.decimalOrNull(SqlRowReader.get(row, "avgPrice"));
            assertNotNull(goodsId, "goodsId 列标签必须可读（含大小写兜底）");
            assertNotNull(actual, "avgPrice 不得为 null");

            Map<String, Object> expectedRow = jdbcTemplate.queryForMap(
                    "SELECT ROUND(SUM(inportprice * number) / NULLIF(SUM(number), 0), 6) AS expected "
                            + "FROM bus_inport WHERE goodsid = ? AND " + VALID_INPORT,
                    goodsId);
            BigDecimal expected = SqlRowReader.decimalOrNull(SqlRowReader.get(expectedRow, "expected"));
            assertNotNull(expected, "独立期望值不得为 null");
            assertEquals(0, expected.compareTo(actual),
                    "商品 " + goodsId + " 加权均价与独立 SQL 不一致");
        }
    }

    @Test
    @DisplayName("V58-DB2 选货弹窗 avgPrice 取加权均价，stockAmount = 库存 × 均价")
    void currentStockUsesWeightedAvgPrice() {
        Map<String, Object> fixture = jdbcTemplate.queryForMap(
                "SELECT g.id AS goodsId, g.productcode AS productcode, g.number AS stockNumber "
                        + "FROM bus_goods g "
                        + "WHERE g.isdelete = 0 AND g.available = 1 AND IFNULL(g.number,0) > 0.0001 "
                        + "  AND g.productcode IS NOT NULL AND g.productcode <> '' "
                        + "  AND EXISTS (SELECT 1 FROM bus_inport i WHERE i.goodsid = g.id AND " + VALID_INPORT + ") "
                        + "ORDER BY g.id LIMIT 1");
        Integer goodsId = SqlRowReader.integerOrNull(SqlRowReader.get(fixture, "goodsId"));
        String keyword = SqlRowReader.string(fixture, "productcode");
        BigDecimal stockNumber = SqlRowReader.decimalOrNull(SqlRowReader.get(fixture, "stockNumber"));
        assertNotNull(goodsId, "夹具失效：找不到有库存且有入库价的商品");
        assertNotNull(keyword, "夹具失效：商品编码为空");
        assertNotNull(stockNumber, "夹具失效：库存数量为空");

        List<Map<String, Object>> rows = goodsMapper.selectCurrentStockForOutbound(keyword, 500, 0);
        Map<String, Object> target = null;
        for (Map<String, Object> row : rows) {
            if (goodsId.equals(SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsId")))) {
                target = row;
                break;
            }
        }
        assertNotNull(target, "选货结果必须包含夹具商品 " + goodsId);

        Map<String, Object> expectedRow = jdbcTemplate.queryForMap(
                "SELECT ROUND(SUM(inportprice * number) / NULLIF(SUM(number), 0), 6) AS expected "
                        + "FROM bus_inport WHERE goodsid = ? AND " + VALID_INPORT,
                goodsId);
        BigDecimal expectedPrice = SqlRowReader.decimalOrNull(SqlRowReader.get(expectedRow, "expected"));
        BigDecimal actualPrice = SqlRowReader.decimalOrNull(SqlRowReader.get(target, "avgPrice"));
        BigDecimal actualAmount = SqlRowReader.decimalOrNull(SqlRowReader.get(target, "stockAmount"));
        assertNotNull(expectedPrice);
        assertNotNull(actualPrice);
        assertNotNull(actualAmount);
        assertTrue(actualPrice.signum() > 0, "有有效入库价时均价不得仍为 0");
        assertEquals(0, expectedPrice.compareTo(actualPrice), "avgPrice 必须取加权均价");

        BigDecimal expectedAmount = expectedPrice.multiply(stockNumber);
        assertTrue(expectedAmount.subtract(actualAmount).abs().compareTo(new BigDecimal("0.000001")) < 0,
                "stockAmount 应为库存 × 加权均价，实际 " + actualAmount + " 期望 " + expectedAmount);
    }
}
