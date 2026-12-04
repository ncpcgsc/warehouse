package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.StockFlow;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.mapper.StockFlowMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账本唯一写入口 {@link GoodsServiceImpl#adjustStock} 的直接单元测试。
 *
 * <p><b>背景</b>（v1.8.35 复查 L7）：此前 142 个用例均未直接覆盖 adjustStock / syncCenterStock
 * 核心写链路（仅 StocktakingServiceImplP35Test 等间接覆盖），账本最关键的入扣/记账/同步
 * 缺少快速回归网。本类补 4 条直接断言。
 *
 * <p><b>覆盖点</b>：
 * <ol>
 *   <li>T-AJ-01 四参重载与五参 {@code deptId=null} 等价（均自动分配中心仓）；</li>
 *   <li>T-AJ-02 五参指定 {@code deptId} 严格扣该部门，中心仓不动（deptid 同源语义）；</li>
 *   <li>T-AJ-03 库存不足抛 {@link BusinessException}，不钳零、不虚减（禁 GREATEST(0,..) 守卫）；</li>
 *   <li>T-AJ-04 调整后流水记录正确（changeNumber / afterNumber / sourceNo）。</li>
 * </ol>
 *
 * <p><b>夹具（红线 64）</b>：动态选取现场实测存在的商品/部门，并在 precheck 显式校验，
 * 夹具失效第一条断言即暴露，而非等到库存余额断言才发现。
 *
 * <p><b>运行环境</b>：需 DB 在线（红线 39/56）；@Transactional @Rollback 零现场副作用。
 */
@DisplayName("adjustStock 账本写入口直接回归 (L7)")
class GoodsServiceImplAdjustStockTest extends AbstractDbTest {

    @Autowired private IGoodsService goodsService;
    @Autowired private com.sunlee.bus.service.ICustomerService customerService;
    @Autowired private BusStockMapper stockMapper;
    @Autowired private StockFlowMapper stockFlowMapper;

    /** 中心仓（虚拟仓，bus_stock 中默认唯一有结存行的仓位） */
    private static final int CENTER_STOCK = 999999;
    private static final BigDecimal CENTER_SEED = new BigDecimal("100000");
    private static final BigDecimal deptX_SEED = new BigDecimal("20");
    /** 公司总量 bus_goods.number 预灌值：足够 T-AJ-01 连续扣 5×2，且远小于 T-AJ-03 的 100000 保证其仍触发「库存不足」 */
    private static final BigDecimal GOODS_NUMBER_SEED = new BigDecimal("100");

    /** 动态夹具：每次从当前数据库选取真实存在的商品与部门（红线 64：禁硬编码业务主键） */
    private int goodsId;
    private int deptX;

    @BeforeEach
    void precheck() {
        // 选取一个可用商品（isdelete=0）
        com.sunlee.bus.entity.Goods goods = goodsService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Goods>()
                .eq("isdelete", 0)
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertNotNull(goods, "测试前置失败：数据库中没有任何可用商品（夹具失效）");
        this.goodsId = goods.getId();

        // 选取一个非中心仓的可用部门
        com.sunlee.bus.entity.Customer dept = customerService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Customer>()
                .ne("id", CENTER_STOCK)
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertNotNull(dept, "测试前置失败：数据库中没有任何可用部门（夹具失效）");
        this.deptX = dept.getId();

        // 为中心仓与部门 X 灌充足库存（测试结束 @Rollback 自动还原）
        stockMapper.moveIn(goodsId, CENTER_STOCK, CENTER_SEED);
        stockMapper.moveIn(goodsId, deptX, deptX_SEED);
        // 公司总量 bus_goods.number 预灌：adjustStock 扣的是 bus_goods.number（非 bus_stock），
        // 现场库首商品 number 可能 < 扣减量，必须先灌足（deptId=null 自动分配，连带中心仓 +seed）
        goodsService.adjustStock(goodsId, GOODS_NUMBER_SEED, StockChangeTypeEnum.OTHER, "test-seed-number");
    }

    private BigDecimal goodsNumber() {
        return goodsService.getById(goodsId).getNumber();
    }

    private static BigDecimal nullSafe(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** T-AJ-01：四参与五参(deptId=null) 等价，均自动分配中心仓扣减 */
    @Test
    @DisplayName("四参重载与五参 deptId=null 等价（自动分配中心仓）")
    void adjustStock_4arg_equals_5argNullDept() {
        BigDecimal goodsBefore = goodsNumber();
        BigDecimal centerBefore = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));

        // 四参：内部转 5 参 deptId=null → 自动分配中心仓
        goodsService.adjustStock(goodsId, new BigDecimal("-5"), StockChangeTypeEnum.OTHER, "T-AJ-01-4arg");
        assertEquals(0, goodsBefore.subtract(BigDecimal.valueOf(5)).compareTo(goodsNumber()),
                "四参扣减后 bus_goods.number 应 -5");
        assertEquals(0, centerBefore.subtract(BigDecimal.valueOf(5))
                        .compareTo(nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK))),
                "四参扣减后中心仓应 -5（自动分配）");

        // 五参 deptId=null：行为应与四参一致
        BigDecimal centerBefore2 = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));
        goodsService.adjustStock(goodsId, new BigDecimal("-5"), StockChangeTypeEnum.OTHER, "T-AJ-01-5arg", null);
        assertEquals(0, centerBefore2.subtract(BigDecimal.valueOf(5))
                        .compareTo(nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK))),
                "五参 deptId=null 应与四参等价，中心仓再 -5");
    }

    /** T-AJ-02：五参指定 deptId 严格扣该部门，中心仓不动 */
    @Test
    @DisplayName("指定 deptId 严格扣该部门，中心仓不动")
    void adjustStock_withDeptId_deductsOnlyThatDept() {
        // 部门 X 灌库存 20（moveIn 只改 bus_stock，不改 bus_goods.number）
        stockMapper.moveIn(goodsId, deptX, new BigDecimal("20"));

        BigDecimal centerBefore = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));
        BigDecimal deptXBefore = nullSafe(stockMapper.getBalance(goodsId, deptX));
        BigDecimal goodsBefore = goodsNumber();

        goodsService.adjustStock(goodsId, new BigDecimal("-5"),
                StockChangeTypeEnum.OUTBOUND, "T-AJ-02", deptX);

        assertEquals(0, deptXBefore.subtract(BigDecimal.valueOf(5))
                        .compareTo(nullSafe(stockMapper.getBalance(goodsId, deptX))),
                "指定 deptId 应严格扣该部门（20→15）");
        assertEquals(0, centerBefore.compareTo(nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK))),
                "中心仓不应被连带扣减");
        assertEquals(0, goodsBefore.subtract(BigDecimal.valueOf(5)).compareTo(goodsNumber()),
                "公司总量 bus_goods.number 应同步 -5");
    }

    /** T-AJ-03：库存不足抛 BusinessException（禁 GREATEST(0,..) 钳零），且账不变 */
    @Test
    @DisplayName("库存不足抛异常且不虚减（禁钳零守卫）")
    void adjustStock_insufficient_throwsAndDoesNotClamp() {
        BigDecimal goodsBefore = goodsNumber();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> goodsService.adjustStock(goodsId, new BigDecimal("-100000"),
                        StockChangeTypeEnum.OTHER, "T-AJ-03", null),
                "扣减超过现有结存应抛 BusinessException，而非钳零");

        assertTrue(ex.getMessage().contains("库存不足"),
                "异常措辞应含「库存不足」，实际：" + ex.getMessage());
        assertEquals(0, goodsBefore.compareTo(goodsNumber()),
                "库存不足抛异常后 bus_goods.number 应不变（不虚减、不钳零）");
    }

    /** T-AJ-04：调整后流水记录正确（changeNumber / afterNumber / sourceNo） */
    @Test
    @DisplayName("调整后流水记录 changeNumber/afterNumber/sourceNo 正确")
    void adjustStock_recordsFlow() {
        BigDecimal goodsBefore = goodsNumber();
        String sourceNo = "T-AJ-04-flow";

        goodsService.adjustStock(goodsId, new BigDecimal("-3"),
                StockChangeTypeEnum.STOCKTAKE, sourceNo, null);

        List<StockFlow> flows = stockFlowMapper.listRecentByGoods(goodsId, 1);
        assertEquals(1, flows.size(), "应新增 1 条流水");
        StockFlow f = flows.get(0);
        assertEquals(0, new BigDecimal("-3").compareTo(f.getChangeNumber()),
                "流水 changeNumber 应为 -3");
        assertEquals(0, goodsBefore.subtract(BigDecimal.valueOf(3)).compareTo(f.getAfterNumber()),
                "流水 afterNumber 应为调整后余额（before-3）");
        assertEquals(sourceNo, f.getSourceNo(), "流水 sourceNo 应回填来源单号");
    }
}
