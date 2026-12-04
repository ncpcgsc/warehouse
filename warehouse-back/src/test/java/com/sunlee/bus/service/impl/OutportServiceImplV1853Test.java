package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outport;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.mapper.OutportMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 / T-02：补 {@code OutportServiceImpl.addOutport} 的关键路径单测。
 *
 * <p>Mockito + 反射注入，<b>零 DB、零 QA 残留</b>（红线 64：不硬编码业务主键，
 * 单据 ID 全部用测试内构造的字符串）。覆盖参数闸门、行锁重算已退数、
 * 超额退货、商品缺失、库存方向与凭证字段。
 */
@DisplayName("T-02 退供（addOutport）关键路径")
class OutportServiceImplV1853Test {

    private static final String ID = "QA3-INPORT-0001";
    private static final int GOODS_ID = 424242;

    private static class Fixture {
        final InportMapper inportMapper = mock(InportMapper.class);
        final OutportMapper outportMapper = mock(OutportMapper.class);
        final OutportMapper baseMapper = mock(OutportMapper.class);
        final IGoodsService goodsService = mock(IGoodsService.class);
        final OutportServiceImpl service;

        Fixture() {
            service = new OutportServiceImpl();
            ReflectionTestUtils.setField(service, "inportMapper", inportMapper);
            ReflectionTestUtils.setField(service, "outportMapper", outportMapper);
            ReflectionTestUtils.setField(service, "goodsService", goodsService);
            ReflectionTestUtils.setField(service, "baseMapper", baseMapper);
        }

        /** 一张可退 10 件的进货单 + 已退 2 件。 */
        void ready(BigDecimal inportQty, BigDecimal returned) {
            Inport inport = new Inport();
            inport.setId(ID);
            inport.setNumber(inportQty);
            inport.setGoodsid(GOODS_ID);
            inport.setInportprice(new BigDecimal("12.5000"));
            inport.setPaytype("现金");
            inport.setProviderid(77);
            when(inportMapper.selectByIdForUpdate(ID)).thenReturn(inport);
            when(outportMapper.sumReturnedByInportId(ID)).thenReturn(returned);
            when(goodsService.getById(GOODS_ID)).thenReturn(new Goods());
        }
    }

    // ── 参数闸门 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ T-02-O01 id/number 非法时不接触任何 Mapper")
    void invalidArgumentsRejectedBeforeDb() {
        Fixture f = new Fixture();
        assertThrows(BusinessException.class, () -> f.service.addOutport(null, BigDecimal.ONE, ""));
        assertThrows(BusinessException.class, () -> f.service.addOutport(ID, null, ""));
        assertThrows(BusinessException.class, () -> f.service.addOutport(ID, BigDecimal.ZERO, ""));
        assertThrows(BusinessException.class, () -> f.service.addOutport(ID, BigDecimal.ONE.negate(), ""));
        verifyNoInteractions(f.inportMapper, f.outportMapper, f.goodsService, f.baseMapper);
    }

    @Test
    @DisplayName("T-02-O02 进货记录不存在")
    void missingInportRejected() {
        Fixture f = new Fixture();
        when(f.inportMapper.selectByIdForUpdate(ID)).thenReturn(null);
        BusinessException e = assertThrows(BusinessException.class,
                () -> f.service.addOutport(ID, BigDecimal.ONE, ""));
        assertTrue(e.getMessage().contains("进货记录不存在"));
        verify(f.goodsService, never()).adjustStock(any(), any(), any(), anyString());
    }

    // ── 额度与库存方向 ──────────────────────────────────────────────────

    @Test
    @DisplayName("★ T-02-O03 超额退货被拒，且提示剩余可退数")
    void exceedingAvailableRejected() {
        Fixture f = new Fixture();
        f.ready(new BigDecimal("10"), new BigDecimal("2"));
        BusinessException e = assertThrows(BusinessException.class,
                () -> f.service.addOutport(ID, new BigDecimal("9"), ""));
        assertTrue(e.getMessage().contains("剩余可退：8"), e.getMessage());
        verify(f.goodsService, never()).adjustStock(any(), any(), any(), anyString());
        verify(f.baseMapper, never()).insert(any());
    }

    @Test
    @DisplayName("T-02-O04 恰好等于剩余可退数允许通过")
    void exactlyAvailablePasses() {
        Fixture f = new Fixture();
        f.ready(new BigDecimal("10"), new BigDecimal("2"));
        f.service.addOutport(ID, new BigDecimal("8"), "整单退完");
        verify(f.baseMapper).insert(any(Outport.class));
    }

    @Test
    @DisplayName("T-02-O05 进货数量为 null 时按 0 处理，不允许凭空退货")
    void nullInportQtyIsZero() {
        Fixture f = new Fixture();
        f.ready(null, BigDecimal.ZERO);
        assertThrows(BusinessException.class,
                () -> f.service.addOutport(ID, BigDecimal.ONE, ""));
    }

    @Test
    @DisplayName("T-02-O06 未关联商品 / 商品不存在分别给出可读提示")
    void goodsGuards() {
        Fixture f1 = new Fixture();
        Inport noGoods = new Inport();
        noGoods.setId(ID);
        noGoods.setNumber(new BigDecimal("10"));
        when(f1.inportMapper.selectByIdForUpdate(ID)).thenReturn(noGoods);
        when(f1.outportMapper.sumReturnedByInportId(ID)).thenReturn(BigDecimal.ZERO);
        assertTrue(assertThrows(BusinessException.class,
                () -> f1.service.addOutport(ID, BigDecimal.ONE, ""))
                .getMessage().contains("未关联商品"));

        Fixture f2 = new Fixture();
        f2.ready(new BigDecimal("10"), BigDecimal.ZERO);
        when(f2.goodsService.getById(GOODS_ID)).thenReturn(null);
        assertTrue(assertThrows(BusinessException.class,
                () -> f2.service.addOutport(ID, BigDecimal.ONE, ""))
                .getMessage().contains("退货商品不存在"));
    }

    @Test
    @DisplayName("★ T-02-O07 库存按「退货 = 扣减」方向调整，且用 OUTPORT 类型")
    void stockMovesInReturnDirection() {
        Fixture f = new Fixture();
        f.ready(new BigDecimal("10"), new BigDecimal("2"));
        f.service.addOutport(ID, new BigDecimal("3"), "");
        verify(f.goodsService).adjustStock(GOODS_ID, new BigDecimal("3").negate(),
                StockChangeTypeEnum.OUTPORT, "退货单");
    }

    @Test
    @DisplayName("★ T-02-O08 行锁 → 反算已退数 → 校验 的调用顺序（TOCTOU 防线）")
    void lockBeforeQuotaCheck() {
        Fixture f = new Fixture();
        f.ready(new BigDecimal("10"), BigDecimal.ZERO);
        f.service.addOutport(ID, new BigDecimal("3"), "");
        InOrder order = inOrder(f.inportMapper, f.outportMapper, f.goodsService, f.baseMapper);
        order.verify(f.inportMapper).selectByIdForUpdate(ID);
        order.verify(f.outportMapper).sumReturnedByInportId(ID);
        order.verify(f.goodsService).getById(GOODS_ID);
        order.verify(f.goodsService).adjustStock(any(), any(), any(), anyString());
        order.verify(f.baseMapper).insert(any(Outport.class));
    }

    @Test
    @DisplayName("★ T-02-O09 退货单凭证字段完整，且不改写原始进货单数量")
    void outportVoucherFields() {
        Fixture f = new Fixture();
        f.ready(new BigDecimal("10"), new BigDecimal("2"));
        f.service.addOutport(ID, new BigDecimal("3"), "质量退回");
        ArgumentCaptor<Outport> cap = ArgumentCaptor.forClass(Outport.class);
        verify(f.baseMapper).insert(cap.capture());
        Outport o = cap.getValue();
        assertEquals(GOODS_ID, o.getGoodsid());
        assertEquals(new BigDecimal("3"), o.getNumber());
        assertEquals(ID, o.getInportid());
        assertEquals(77, o.getProviderid());
        assertEquals("现金", o.getPaytype());
        assertEquals(new BigDecimal("12.5000"), o.getOutportprice());
        assertEquals("质量退回", o.getRemark());
        assertEquals("未知用户", o.getOperateperson(), "无 Web 上下文时按既有口径兜底");
        // 红线 1：保留原始进货数量，保证采购汇总统计准确
        assertEquals(new BigDecimal("10"), f.inportMapper.selectByIdForUpdate(ID).getNumber());
        verify(f.inportMapper, never()).updateById(any());
    }
}
