package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.common.PayTypeConst;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.56：期初建账入库单必须同时落 month='期初' 与 paytype='期初'。
 *
 * <p>报表期初行（InportMapper.queryOpeningAmount）按 paytype='期初' 取数，
 * 月度入库汇总按 IFNULL(paytype,'')&lt;&gt;'期初' 排除期初。
 * 早期实现只在 month 维度落「期初」，paytype 留空 → 期初金额被计入首个自然月，
 * 报表期初行显示 0。本测试锁定两条写入路径（save / saveMultiGoodsBatch）的修复。
 */
@DisplayName("v1.8.56 期初单 paytype 回归")
class OpeningInportPaytypeV1856Test {

    private InportServiceImpl inportService;
    private IGoodsService goodsService;
    private IProviderService providerService;
    private InportMapper baseMapper;

    private static final int GOODS_ID = 4242;
    private static final int OPENING_PROVIDER_ID = 2753;
    private static final int NORMAL_PROVIDER_ID = 777;

    @BeforeEach
    void setUp() throws Exception {
        inportService = new InportServiceImpl();
        goodsService = mock(IGoodsService.class);
        providerService = mock(IProviderService.class);
        baseMapper = mock(InportMapper.class);

        when(baseMapper.insert(any(Inport.class))).thenReturn(1);
        inject("goodsService", goodsService);
        inject("providerService", providerService);
        Field f = InportServiceImpl.class.getSuperclass().getDeclaredField("baseMapper");
        f.setAccessible(true);
        f.set(inportService, baseMapper);

        Goods goods = new Goods();
        goods.setId(GOODS_ID);
        when(goodsService.getById(anyInt())).thenReturn(goods);

        Provider opening = new Provider();
        opening.setId(OPENING_PROVIDER_ID);
        opening.setProvidername("期初");
        when(providerService.getById(OPENING_PROVIDER_ID)).thenReturn(opening);

        Provider normal = new Provider();
        normal.setId(NORMAL_PROVIDER_ID);
        normal.setProvidername("测试供应商");
        when(providerService.getById(NORMAL_PROVIDER_ID)).thenReturn(normal);
    }

    private void inject(String field, Object value) throws Exception {
        Field f = InportServiceImpl.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(inportService, value);
    }

    private Inport newInport(int providerId, String paytype, String month) {
        Inport e = new Inport();
        e.setId("RK-TEST-0001");
        e.setGoodsid(GOODS_ID);
        e.setProviderid(providerId);
        e.setNumber(new BigDecimal("5"));
        e.setInportprice(new BigDecimal("2"));
        e.setInporttime(new Date());
        e.setPaytype(paytype);
        e.setMonth(month);
        return e;
    }

    @Test
    @DisplayName("T-56-01 期初供应商单条 save：month 与 paytype 均落「期初」")
    void openingSaveSetsBoth() {
        Inport e = newInport(OPENING_PROVIDER_ID, null, "202601");
        inportService.save(e);
        assertEquals("期初", e.getMonth());
        assertEquals(PayTypeConst.OPENING, e.getPaytype());
    }

    @Test
    @DisplayName("T-56-02 期初供应商即使传了其它付款方式也强制覆盖为「期初」")
    void openingSaveOverridesPaytype() {
        Inport e = newInport(OPENING_PROVIDER_ID, PayTypeConst.CASH, "202601");
        inportService.save(e);
        assertEquals(PayTypeConst.OPENING, e.getPaytype());
    }

    @Test
    @DisplayName("T-56-03 普通供应商单条 save：paytype 保持原值不被污染")
    void normalSaveKeepsPaytype() {
        Inport e = newInport(NORMAL_PROVIDER_ID, PayTypeConst.TRANSFER, "202601");
        inportService.save(e);
        assertEquals(PayTypeConst.TRANSFER, e.getPaytype());
        assertNotEquals("期初", e.getMonth());
    }

    @Test
    @DisplayName("T-56-04 期初供应商多商品批量：每行 paytype 均落「期初」")
    void openingBatchSetsPaytype() {
        com.sunlee.bus.vo.InportBatchVo vo = new com.sunlee.bus.vo.InportBatchVo();
        vo.setProviderid(OPENING_PROVIDER_ID);

        com.sunlee.bus.vo.InportBatchVo.Item item = new com.sunlee.bus.vo.InportBatchVo.Item();
        item.setGoodsid(GOODS_ID);
        item.setNumber(new BigDecimal("3"));
        item.setInportprice(new BigDecimal("4"));
        vo.setItems(java.util.List.of(item));

        String batchNo = inportService.saveMultiGoodsBatch(vo, "tester");
        org.junit.jupiter.api.Assertions.assertNotNull(batchNo);
        org.mockito.ArgumentCaptor<Inport> cap = org.mockito.ArgumentCaptor.forClass(Inport.class);
        org.mockito.Mockito.verify(baseMapper, org.mockito.Mockito.atLeastOnce()).insert(cap.capture());
        assertEquals(PayTypeConst.OPENING, cap.getValue().getPaytype());
        assertEquals("期初", cap.getValue().getMonth());
    }
}
