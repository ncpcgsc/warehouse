package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.support.PriceResolver;
import com.sunlee.bus.vo.OutboundBatchVo;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.58 批量出库后端兜底：未传价取加权平均入库价，显式传价不被覆盖。
 *
 * <p>纯 Mockito 单测，不依赖 DB；通过 spy 拦截 {@code save(Outbound)}，
 * 只验证 Controller 之外直接调用 Service 的请求也不会落 NULL 出库价。
 */
@DisplayName("v1.8.58 批量出库默认价兜底")
class OutboundBatchDefaultPriceV1858Test {

    @Test
    @DisplayName("V58-1 空价取批量预取的默认价；显式价保持原值；默认价只查一次")
    void nullPriceUsesPrefetchedWeightedAvgAndExplicitPriceWins() {
        IGoodsService goodsService = mock(IGoodsService.class);
        ICustomerService customerService = mock(ICustomerService.class);

        when(customerService.getById(any())).thenReturn(mock(Customer.class));
        when(goodsService.weightedAvgInportPriceMap(anyList()))
                .thenReturn(Map.of(101, new BigDecimal("16.250000")));

        OutboundServiceImpl service = spy(new OutboundServiceImpl());
        ReflectionTestUtils.setField(service, "goodsService", goodsService);
        ReflectionTestUtils.setField(service, "customerService", customerService);
        // v1.8.60 / PRICE-01：默认价改由 PriceResolver 统一解析（薄委派到同一
        // IGoodsService.weightedAvgInportPriceMap），故注入真实 PriceResolver 而非 mock，
        // 使下方 verify(goodsService, times(1)) 仍然验证「整批只查一次」这一原始意图。
        ReflectionTestUtils.setField(service, "priceResolver", new PriceResolver(goodsService));
        doReturn(true).when(service).save(any(Outbound.class));

        OutboundBatchVo vo = new OutboundBatchVo();
        vo.setCustomerid(1);
        List<OutboundBatchVo.Item> items = new ArrayList<>();
        OutboundBatchVo.Item auto = new OutboundBatchVo.Item();
        auto.setGoodsid(101);
        auto.setNumber(BigDecimal.ONE);
        auto.setSaleprice(null);
        items.add(auto);
        OutboundBatchVo.Item manual = new OutboundBatchVo.Item();
        manual.setGoodsid(102);
        manual.setNumber(BigDecimal.ONE);
        manual.setSaleprice(new BigDecimal("99.000000"));
        items.add(manual);
        vo.setItems(items);

        String batchNo = service.saveMultiGoodsOutbound(vo, "tester");
        assertNotNull(batchNo, "批次号必须生成");

        verify(goodsService, times(1)).weightedAvgInportPriceMap(
                argThat((List<Integer> ids) -> ids.size() == 2 && ids.contains(101) && ids.contains(102)));

        ArgumentCaptor<Outbound> captor = ArgumentCaptor.forClass(Outbound.class);
        verify(service, times(2)).save(captor.capture());
        Map<Integer, BigDecimal> byGoods = new java.util.HashMap<>();
        for (Outbound outbound : captor.getAllValues()) {
            byGoods.put(outbound.getGoodsid(), outbound.getSaleprice());
        }
        assertNotNull(byGoods.get(101), "空价行必须写入默认价");
        assertEquals(0, new BigDecimal("16.250000").compareTo(byGoods.get(101)));
        assertEquals(0, new BigDecimal("99.000000").compareTo(byGoods.get(102)),
                "显式传入的出库价不得被默认价覆盖");
    }

    @Test
    @DisplayName("V58-2 无入库价且未手工填价时拒绝提交，不落 NULL 出库价")
    void missingPriceFailsClosed() {
        IGoodsService goodsService = mock(IGoodsService.class);
        ICustomerService customerService = mock(ICustomerService.class);
        when(customerService.getById(any())).thenReturn(mock(Customer.class));
        when(goodsService.weightedAvgInportPriceMap(anyList())).thenReturn(Map.of());

        OutboundServiceImpl service = spy(new OutboundServiceImpl());
        ReflectionTestUtils.setField(service, "goodsService", goodsService);
        ReflectionTestUtils.setField(service, "customerService", customerService);
        // v1.8.60 / PRICE-01：同上，注入真实 PriceResolver（薄委派）。
        ReflectionTestUtils.setField(service, "priceResolver", new PriceResolver(goodsService));

        OutboundBatchVo vo = new OutboundBatchVo();
        vo.setCustomerid(1);
        OutboundBatchVo.Item item = new OutboundBatchVo.Item();
        item.setGoodsid(201);
        item.setNumber(BigDecimal.ONE);
        item.setSaleprice(null);
        vo.setItems(List.of(item));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.saveMultiGoodsOutbound(vo, "tester"));
        assertTrue(ex.getMessage().contains("第 1 行") && ex.getMessage().contains("未找到加权平均入库价"),
                "异常应带行号且说明价格缺失，实际：" + ex.getMessage());
    }
}
