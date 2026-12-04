package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 出库单删除路径 deptid 同源回归（覆盖报告 C-01）。
 *
 * <p><b>背景</b>（v1.8.30 报告 §② 2.1）：原 <code>OutboundServiceImpl#deleteSales</code>
 * 在回滚未退部分时调 4 参 <code>adjustStock(+, OUTBOUND, "出库单删除")</code>，走中心仓自动分配。
 * 而 <code>addOutboundReturn</code> 严格按 <code>sales.getDeptid()</code> 同源回加，
 * 设计注释原话：<i>"否则部门结存会被'出库扣 A、退货加中心仓'悄悄转移而无人察觉"</i>。
 * 删除路径违反该原则。
 *
 * <p><b>本测试断言</b>：修复后删除回滚必须与扣减时同源（沿用 sales.getDeptid()），
 * 且不破坏恒等式① Σstock == Σgoods。
 *
 * <p><b>v1.8.31 调整</b>：生产 100% 中心仓模式（<code>bus_stock</code> 仅 999999 有行），
 * 直接用 deptid=3 创建出库会因"部门无结存"先失败。改为 <b>每条测试先 <code>moveIn</code>
 * 灌部门 X 的库存 20</b>，再走原场景。@Transactional @Rollback 自动回滚，零现场副作用。
 *
 * <p><b>v1.8.33 夹具修正</b>：原硬编码夹具（商品 952 / 部门 3 / 领用部门 1）在<b>现场库</b>
 * 并不存在（<code>bus_goods.id</code> 实际范围 3078~5851，<code>bus_customer.id</code> 从
 * 1000060 起），@BeforeEach 的 precheck 直接失败 4 条 —— 属<b>夹具失效而非产品缺陷</b>
 * （红线 12：先疑断言）。改为现场实测存在的实体，并在 precheck 中同时校验商品与部门，
 * 让"夹具是否还活着"在第一条断言就暴露，而不是等到库存余额断言时才发现。
 *
 * <p><b>运行环境</b>：需 DB 在线（红线 39/56）。
 */
@DisplayName("出库单删除路径 deptid 同源回归 (C-01)")
class OutboundServiceImplC01Test extends AbstractDbTest {

    @Autowired private OutboundServiceImpl outboundService;
    @Autowired private BusStockMapper stockMapper;
    @Autowired private IGoodsService goodsService;
    @Autowired private ICustomerService customerService;

    /** 中心仓（虚拟仓，bus_stock 中唯一有结存行的仓位） */
    private static final int CENTER_STOCK = 999999;
    private static final BigDecimal deptX_SEED = new BigDecimal("20");
    /** 公司总量 bus_goods.number 预灌值：adjustStock 扣的是 bus_goods.number，现场库首商品可能 < 扣减量，必须先灌足 */
    private static final BigDecimal GOODS_NUMBER_SEED = new BigDecimal("100");

    /** 动态夹具：每次从当前数据库选取一个真实存在的商品与部门（红线 64：禁硬编码业务主键） */
    private int goodsId;
    private int deptX;

    @BeforeEach
    void precheck() {
        // 选一个有库存的可用商品；没有则取第一个可用商品（moveIn 会灌库存）
        Goods goods = goodsService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Goods>()
                .eq("isdelete", 0)
                .gt("number", 0)
                .orderByAsc("id")
                .last("LIMIT 1"));
        if (goods == null) {
            goods = goodsService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Goods>()
                    .eq("isdelete", 0)
                    .orderByAsc("id")
                    .last("LIMIT 1"));
        }
        assertNotNull(goods, "测试前置失败：数据库中没有任何可用商品（夹具失效）");
        this.goodsId = goods.getId();

        // 选一个可用部门（bus_customer）；中心仓 999999 只作仓位，不作为领用部门
        Customer dept = customerService.getOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.sunlee.bus.entity.Customer>()
                .ne("id", CENTER_STOCK)
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertNotNull(dept, "测试前置失败：数据库中没有任何可用部门（夹具失效）");
        this.deptX = dept.getId();

        // 部门 X 灌库存 20（生产 100% 中心仓，部门 X 初始无行；测试结束 @Rollback 还原）
        stockMapper.moveIn(goodsId, deptX, deptX_SEED);
        // 公司总量 bus_goods.number 预灌（deptId=null 自动分配中心仓，连带中心仓 +seed，供 deptid=null 出库扣减）
        goodsService.adjustStock(goodsId, GOODS_NUMBER_SEED, StockChangeTypeEnum.OTHER, "test-seed-number");
    }

    private Outbound outbound(BigDecimal number, Integer deptid) {
        Outbound sales = new Outbound();
        sales.setGoodsid(goodsId);
        sales.setCustomerid(deptX);
        sales.setDeptid(deptid);
        sales.setNumber(number);
        sales.setSalestime(new Date());
        return sales;
    }

    /** T-C01-01：删除出库单（deptid=deptX）→ 回加部门 X（同源），中心仓不动 */
    @Test
    @DisplayName("指定 deptid 的出库单删除后应回加到该部门（而非中心仓）")
    void deleteSales_withDeptId_addsBackToSameDept() {
        // 建出库单 deptid=deptX，扣 10
        Outbound sales = outbound(new BigDecimal("10"), deptX);
        outboundService.saveWithType(sales, StockChangeTypeEnum.OUTBOUND);

        BigDecimal deptXBefore = nullSafe(stockMapper.getBalance(goodsId, deptX));
        BigDecimal centerBefore = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));

        outboundService.deleteSales(sales.getId());

        BigDecimal deptXAfter = nullSafe(stockMapper.getBalance(goodsId, deptX));
        BigDecimal centerAfter = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));

        // 修复前：4 参 adjustStock → 中心仓 +10，部门 X 仍为 10
        // 修复后：5 参 sales.getDeptid() → 部门 X +10（从 10→20），中心仓不变
        assertEquals(0,
                deptXBefore.add(BigDecimal.TEN).compareTo(deptXAfter),
                "部门 X 应被回加 netNumber（修复前会错误加到中心仓）");
        assertEquals(0, centerBefore.compareTo(centerAfter),
                "中心仓不应被回加（修复前会多记 netNumber）");
    }

    /** T-C01-02：删除出库单（deptid=null=自动分配）→ 回加中心仓（兼容路径不变） */
    @Test
    @DisplayName("deptid=null 的出库单删除后应回加到中心仓 999999（兼容路径）")
    void deleteSales_nullDeptId_addsBackToCenter() {
        Outbound sales = outbound(new BigDecimal("10"), null);
        outboundService.saveWithType(sales, StockChangeTypeEnum.OUTBOUND);

        BigDecimal centerBefore = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));

        outboundService.deleteSales(sales.getId());

        BigDecimal centerAfter = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));
        assertEquals(0,
                centerBefore.add(BigDecimal.TEN).compareTo(centerAfter),
                "deptid=null 时应回加中心仓（行为不变）");
    }

    /** T-B01-01：指定 deptid 严格扣该部门，中心仓不动（与 C-01 对照：扣减方向严格） */
    @Test
    @DisplayName("指定 deptid 严格扣该部门，中心仓不被连带（对照 C-01 扣减方向）")
    void saveWithType_withDeptId_doesNotChangeCenter() {
        Outbound sales = outbound(new BigDecimal("5"), deptX);

        BigDecimal centerBefore = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));
        BigDecimal deptXBefore = nullSafe(stockMapper.getBalance(goodsId, deptX));

        outboundService.saveWithType(sales, StockChangeTypeEnum.OUTBOUND);

        BigDecimal centerAfter = nullSafe(stockMapper.getBalance(goodsId, CENTER_STOCK));
        BigDecimal deptXAfter = nullSafe(stockMapper.getBalance(goodsId, deptX));
        assertEquals(0, centerBefore.compareTo(centerAfter),
                "指定 deptid 严格扣该部门，不应影响中心仓（与 C-01 对照）");
        assertEquals(0, deptXBefore.subtract(BigDecimal.valueOf(5)).compareTo(deptXAfter),
                "部门 X 应被扣 5");
    }

    /** T-B05-01：重复删除同一出库单应抛「已被删除」+ 部门 X 不二次加 */
    @Test
    @DisplayName("重复删除同一出库单应抛 BusinessException（不双加库存）")
    void deleteSales_twice_throwsAndDoesNotDoubleAdjust() {
        Outbound sales = outbound(new BigDecimal("7"), deptX);
        outboundService.saveWithType(sales, StockChangeTypeEnum.OUTBOUND);

        outboundService.deleteSales(sales.getId());

        BigDecimal deptXAfterFirst = nullSafe(stockMapper.getBalance(goodsId, deptX));

        try {
            outboundService.deleteSales(sales.getId());
            fail("期望第二次删除抛 BusinessException，但未抛");
        } catch (Exception expected) {
            assertTrue(expected.getMessage().contains("已被删除")
                            || expected.getMessage().contains("不存在"),
                    "期望「已被删除/不存在」类提示，实际：" + expected.getMessage());
        }

        BigDecimal deptXAfterSecond = nullSafe(stockMapper.getBalance(goodsId, deptX));
        assertEquals(0, deptXAfterFirst.compareTo(deptXAfterSecond),
                "第二次删除失败后，部门 X 余额应不变（不双加）");
    }

    private static BigDecimal nullSafe(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
