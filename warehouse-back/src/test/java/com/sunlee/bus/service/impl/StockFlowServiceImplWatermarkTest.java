package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.StockFlow;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IStockFlowService;
import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.52 / T-01：库存流水账「期间变动」窗口语义回归。
 *
 * <p><b>为什么要专门测这个</b>：{@code sumPeriodChangeByIdRange} 是盘点/库存快照
 * 计算「建单快照后到确认前这段时间里库存变了多少」的唯一依据。它的窗口语义是
 * <b>流水主键上的左开右闭区间 {@code (fromIdExclusive, toIdInclusive]}</b>——
 * 时间窗版本曾因「同一秒内的多条流水无法区分先后」而被证伪并替换为水位机制。
 *
 * <p>水位机制一旦被改错（比如把左开写成左闭），后果不是报错，而是<b>静默算错账</b>：
 * 单据自身那笔流水会被重复计入，盘点差异随之虚增/虚减。所以这里逐条钉死边界。
 *
 * <p><b>同时钉死 STOCKTAKE 排除规则</b>（红线：枚举 {@code StockChangeTypeEnum.STOCKTAKE}
 * 必须保留）：盘点调账自己产生的流水不能再进入「期间净变动」聚合，否则就是自引用——
 * 盘点依据 = 盘点结果，逻辑上自我循环，会把差异抹平。
 *
 * <p><b>红线 64</b>：商品主键动态选取；且每个用例都用「记账前后的水位差」自建隔离窗口，
 * 不依赖库中既有流水行数（现场实测 {@code bus_stock_flow} 可能为 0 行，不能假设有数据）。
 */
@DisplayName("库存流水水位窗口语义：(snap, confirm] 左开右闭 (v1.8.52)")
class StockFlowServiceImplWatermarkTest extends AbstractDbTest {

    @Autowired
    private IStockFlowService stockFlowService;

    @Autowired
    private IGoodsService goodsService;

    /** 动态取一个真实商品（红线 64） */
    private Integer anyGoodsId() {
        List<Goods> list = goodsService.list(new QueryWrapper<Goods>()
                .select("id").eq("isdelete", 0).orderByAsc("id").last("LIMIT 1"));
        assertFalse(list.isEmpty(), "夹具失效：bus_goods 无可用商品，测试库可能未刷新");
        return list.get(0).getId();
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    // ===================== 记账入参守卫 =====================

    @Test
    @DisplayName("FLOW-01 零变动不记账（避免污染「该商品在窗口内是否有变动」的判定）")
    void zeroChangeIsNotRecorded() {
        Integer gid = anyGoodsId();
        long before = stockFlowService.count();

        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, BigDecimal.ZERO, bd("10"),
                "QA-FLOW-01", "qa", "零变动");
        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, bd("0.0000"), bd("10"),
                "QA-FLOW-01", "qa", "零变动-四位小数");

        assertEquals(before, stockFlowService.count(), "变动量为 0 不应产生流水行");
    }

    @Test
    @DisplayName("FLOW-02 商品为空或变动量为空 → 不记账，不抛异常")
    void nullGoodsOrNullChangeIsNotRecorded() {
        long before = stockFlowService.count();
        stockFlowService.record(null, StockChangeTypeEnum.INPORT, bd("1"), bd("1"), "QA-FLOW-02", "qa", null);
        stockFlowService.record(anyGoodsId(), StockChangeTypeEnum.INPORT, null, bd("1"), "QA-FLOW-02", "qa", null);
        assertEquals(before, stockFlowService.count(), "空商品/空变动量不应产生流水行");
    }

    @Test
    @DisplayName("FLOW-03 正常记账字段齐全；afterNumber 缺失时按 0 记账但不阻断")
    void recordWritesExpectedFields() {
        Integer gid = anyGoodsId();
        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, bd("12.5"), bd("112.25"),
                "QA-FLOW-03", "qa-user", "测试备注");

        StockFlow flow = stockFlowService.list(new QueryWrapper<StockFlow>()
                .eq("goods_id", gid).eq("source_no", "QA-FLOW-03")).stream().findFirst().orElse(null);
        assertNotNull(flow, "记账后应能按 goods_id + source_no 查到流水");
        assertEquals("INPORT", flow.getChangeType());
        assertEquals(0, bd("12.5").compareTo(flow.getChangeNumber()));
        assertEquals(0, bd("112.25").compareTo(flow.getAfterNumber()));
        assertEquals("qa-user", flow.getOperateperson());
        assertEquals("测试备注", flow.getRemark());
        assertNotNull(flow.getOperatetime(), "记账时间必须落库");

        // afterNumber 传 null → 按 0 记账，不阻断主流程
        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, bd("1"), null,
                "QA-FLOW-03B", "qa", null);
        StockFlow noAfter = stockFlowService.list(new QueryWrapper<StockFlow>()
                .eq("goods_id", gid).eq("source_no", "QA-FLOW-03B")).stream().findFirst().orElse(null);
        assertNotNull(noAfter, "afterNumber 缺失也不得阻断记账");
        assertEquals(0, BigDecimal.ZERO.compareTo(noAfter.getAfterNumber()),
                "after 缺失应按 0 记账并告警");
    }

    // ===================== 水位窗口边界 =====================

    @Test
    @DisplayName("FLOW-04 水位窗口左开右闭：只算 (snap, confirm] 之间的流水，自身不计入")
    void watermarkIsLeftOpenRightClosed() {
        Integer gid = anyGoodsId();

        // 窗口外（左侧）：应先于窗口存在，用「快照前」的记账模拟
        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, bd("100"), bd("100"),
                "QA-FLOW-04-BEFORE", "qa", "快照前");
        long snap = stockFlowService.currentMaxFlowId();
        assertTrue(snap > 0, "记账后水位应大于 0");

        // 窗口内：两笔 +30 / -10 → 净 +20
        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, bd("30"), bd("130"),
                "QA-FLOW-04-IN1", "qa", "窗口内加");
        stockFlowService.record(gid, StockChangeTypeEnum.OUTBOUND, bd("-10"), bd("120"),
                "QA-FLOW-04-IN2", "qa", "窗口内减");
        long confirm = stockFlowService.currentMaxFlowId();
        assertTrue(confirm > snap, "窗口内应有新流水，水位必须上涨");

        Map<Integer, BigDecimal> inWindow =
                stockFlowService.sumPeriodChangeByIdRange(List.of(gid), snap, confirm);
        assertEquals(0, bd("20").compareTo(inWindow.get(gid)),
                "期间净变动应为 +20；若得 120 说明把快照前的 100 也算进来了；"
                        + "若得 130 说明右边界的处理有误");

        // 左开：同一个水位做两端 → 空区间直接返回空 Map（不查库）
        assertTrue(stockFlowService.sumPeriodChangeByIdRange(List.of(gid), confirm, confirm).isEmpty(),
                "区间为空 (to <= from) 时应返回空 Map");
        // 右闭：窗口收缩到只剩最后一笔 → 应得 -10（证明 confirm 自身那笔被计入）
        assertEquals(0, bd("-10").compareTo(
                        stockFlowService.sumPeriodChangeByIdRange(List.of(gid), confirm - 1, confirm).get(gid)),
                "右边界必须闭合：confirm 水位对应的那笔流水应被计入");
    }

    @Test
    @DisplayName("FLOW-05 STOCKTAKE 类型的流水不进入期间净变动（禁止盘点自引用）")
    void stocktakeFlowsAreExcludedFromPeriodDelta() {
        Integer gid = anyGoodsId();
        long snap = stockFlowService.currentMaxFlowId();

        stockFlowService.record(gid, StockChangeTypeEnum.INPORT, bd("8"), bd("108"),
                "QA-FLOW-05-IN", "qa", "正常入库");
        stockFlowService.record(gid, StockChangeTypeEnum.STOCKTAKE, bd("999"), bd("1107"),
                "QA-FLOW-05-ST", "qa", "盘点调账");
        long confirm = stockFlowService.currentMaxFlowId();

        Map<Integer, BigDecimal> res = stockFlowService.sumPeriodChangeByIdRange(List.of(gid), snap, confirm);
        assertEquals(0, bd("8").compareTo(res.get(gid)),
                "期间净变动应只含入库的 +8；若得 1007 说明 STOCKTAKE 未被排除，"
                        + "盘点会用自己的调账结果抹平自己的差异（红线：STOCKTAKE 枚举必须保留且必须排除）");
    }

    @Test
    @DisplayName("FLOW-06 无效水位区间与空商品集合 → 空 Map，不抛异常")
    void invalidWindowReturnsEmptyMap() {
        Integer gid = anyGoodsId();
        assertTrue(stockFlowService.sumPeriodChangeByIdRange(Collections.emptyList(), 1, 100).isEmpty(),
                "空商品集合应返回空 Map");
        assertTrue(stockFlowService.sumPeriodChangeByIdRange(null, 1, 100).isEmpty(),
                "null 商品集合应返回空 Map");
        assertTrue(stockFlowService.sumPeriodChangeByIdRange(List.of(gid), 100, 100).isEmpty(),
                "to == from 时区间为空");
        assertTrue(stockFlowService.sumPeriodChangeByIdRange(List.of(gid), 100, 99).isEmpty(),
                "to < from 时区间无效");
    }

    @Test
    @DisplayName("FLOW-07 时间窗版本对退化区间同样返回空（from >= to 视为无期间变动）")
    void sumPeriodChangeRejectsDegenerateWindow() {
        Integer gid = anyGoodsId();
        Date now = new Date();
        assertTrue(stockFlowService.sumPeriodChange(List.of(gid), now, now).isEmpty(),
                "同一时刻构成的退化区间应返回空 Map（历史单据常见）");
        assertTrue(stockFlowService.sumPeriodChange(List.of(gid), now, new Date(now.getTime() - 1000)).isEmpty(),
                "to 早于 from 应返回空 Map");
        assertTrue(stockFlowService.sumPeriodChange(null, now, new Date(now.getTime() + 1000)).isEmpty(),
                "null 商品集合应返回空 Map");
    }

    @Test
    @DisplayName("FLOW-08 currentMaxFlowId 单调不减：记账后严格上涨")
    void currentMaxFlowIdIsMonotonic() {
        long before = stockFlowService.currentMaxFlowId();
        assertTrue(before >= 0, "空表时水位应为 0，不得为负");
        stockFlowService.record(anyGoodsId(), StockChangeTypeEnum.OTHER, bd("1"), bd("1"),
                "QA-FLOW-08", "qa", "水位单调性");
        long after = stockFlowService.currentMaxFlowId();
        assertTrue(after > before, "记账后水位必须上涨（" + before + " → " + after + "）");
    }
}
