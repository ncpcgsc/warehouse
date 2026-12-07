package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.sunlee.bus.entity.Stocktaking;
import com.sunlee.bus.entity.StocktakingItem;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.StocktakingItemMapper;
import com.sunlee.bus.mapper.StocktakingMapper;
import com.sunlee.bus.mapper.StocktakingWatermarkMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IStockFlowService;
import com.sunlee.bus.service.IStocktakingItemService;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.bus.support.GoodsBatchSupport;
import com.sunlee.bus.support.OperationLogSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * v1.8.73 / P2-2：盘点审核同一商品多条明细先聚合净差额再调账。
 *
 * <p>原实现逐条调用 adjustStock：3 条明细（商品 100 两条、商品 200 一条）
 * = 3 次库存 UPDATE、3 次行锁获取。修复后按商品聚合 = 2 次，且差额总和不变。
 * 明细自身的 diffnumber 仍逐条写回，锁序仍按 goodsId 升序。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("v1.8.73 / P2-2：盘点调账按商品聚合")
class StocktakingBatchAdjustV1873Test {

    @Mock
    private StocktakingMapper stocktakingMapper;
    @Mock
    private IStocktakingItemService stocktakingItemService;
    @Mock
    private IGoodsService goodsService;
    @Mock
    private GoodsBatchSupport goodsBatchSupport;
    @Mock
    private CurrentOperatorSupport currentOperatorSupport;
    @Mock
    private OperationLogSupport operationLogSupport;
    @Mock
    private IStockFlowService stockFlowService;
    @Mock
    private StocktakingWatermarkMapper watermarkMapper;
    @Mock
    private StocktakingItemMapper stocktakingItemMapper;

    @InjectMocks
    private StocktakingServiceImpl service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", stocktakingMapper);
    }

    @Test
    @DisplayName("T-01 ★ 同商品两条明细合并一次调账，差额总和与逐条一致")
    void sameGoodsItemsAggregatedIntoOneAdjustment() {
        Stocktaking doc = new Stocktaking();
        doc.setId(11);
        List<StocktakingItem> items = new ArrayList<>(List.of(
                item(11, 100, "10", "15"),   // +5
                item(12, 100, "10", "8"),    // -2  → 同商品净 +3
                item(13, 200, "5", "8")      // +3
        ));

        when(stocktakingMapper.claimAudit(eq(11), anyString(), any(Date.class))).thenReturn(1);
        when(stocktakingMapper.selectById(11)).thenReturn(doc);
        when(watermarkMapper.selectById(11)).thenReturn(null); // 无水位，stocktime=null → 期间变动为空
        when(stocktakingItemService.list(any(Wrapper.class))).thenReturn(items);

        service.auditStocktaking(11, "qa");

        ArgumentCaptor<Integer> idCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<BigDecimal> deltaCaptor = ArgumentCaptor.forClass(BigDecimal.class);
        verify(goodsService, times(2)).adjustStock(
                idCaptor.capture(), deltaCaptor.capture(),
                eq(StockChangeTypeEnum.STOCKTAKE), anyString());

        assertEquals(List.of(100, 200), idCaptor.getAllValues(), "调账必须按 goodsId 升序取锁");
        assertEquals(0, new BigDecimal("3").compareTo(deltaCaptor.getAllValues().get(0)),
                "商品 100 两条明细应合并为净额 +3");
        assertEquals(0, new BigDecimal("3").compareTo(deltaCaptor.getAllValues().get(1)));

        // 明细自身的 diffnumber 仍逐条写回，审计信息不丢失
        assertEquals(0, items.get(0).getDiffnumber().compareTo(new BigDecimal("5")));
        assertEquals(0, items.get(1).getDiffnumber().compareTo(new BigDecimal("-2")));
        assertEquals(0, items.get(2).getDiffnumber().compareTo(new BigDecimal("3")));
        verify(stocktakingItemService).updateBatchById(items);
    }

    @Test
    @DisplayName("T-02 相互抵消的明细不产生调账（净额为零由 adjustStock 统一短路）")
    void offsettingDiffsProduceNoAdjustment() {
        Stocktaking doc = new Stocktaking();
        doc.setId(12);
        List<StocktakingItem> items = new ArrayList<>(List.of(
                item(21, 300, "10", "12"),
                item(22, 300, "10", "8")
        ));
        when(stocktakingMapper.claimAudit(eq(12), anyString(), any(Date.class))).thenReturn(1);
        when(stocktakingMapper.selectById(12)).thenReturn(doc);
        when(watermarkMapper.selectById(12)).thenReturn(null);
        when(stocktakingItemService.list(any(Wrapper.class))).thenReturn(items);

        service.auditStocktaking(12, "qa");

        verify(goodsService, never()).adjustStock(
                anyInt(), any(BigDecimal.class), any(StockChangeTypeEnum.class), anyString());
    }

    private static StocktakingItem item(Integer id, Integer goodsId, String book, String real) {
        StocktakingItem item = new StocktakingItem();
        item.setId(id);
        item.setGoodsid(goodsId);
        item.setBooknumber(new BigDecimal(book));
        item.setRealnumber(new BigDecimal(real));
        return item;
    }
}
