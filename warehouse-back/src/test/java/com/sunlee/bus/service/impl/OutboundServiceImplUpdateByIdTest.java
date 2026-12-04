package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.OutboundMapper;
import com.sunlee.bus.mapper.OutboundReturnMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 出库改单「发货部门禁改」守卫回归测试（v1.8.29）。
 *
 * <p><b>为什么这条守卫必须有行为级测试</b>：改单时数量差调账严格沿用
 * {@code old.getDeptid()}（当初从哪个部门扣的就回哪里），而
 * {@code super.updateById(entity)} 会把单据 deptid 覆盖成调用方传的新值。
 * 二者一旦分叉，后续退库按 {@code sales.getDeptid()}（新值）回加，
 * 库存就被加回了"从未扣过"的部门 —— 两个部门的结存同时错乱，
 * 而 bus_goods 总数不变，恒等式①完全查不出来，属静默数据损坏。
 *
 * <p>本测试不加载 Spring 上下文：以 Mockito 桩掉 mapper/服务，
 * 直接驱动 {@link OutboundServiceImpl#updateById(Outbound)} 的真实代码路径。
 */
@ExtendWith(MockitoExtension.class)
class OutboundServiceImplUpdateByIdTest {

    private static final String SALES_ID = "CK202601010001";
    private static final int GOODS_ID = 1;

    @Mock
    private OutboundMapper outboundMapper;

    @Mock
    private IGoodsService goodsService;

    @Mock
    private OutboundReturnMapper outboundReturnMapper;

    private OutboundServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new OutboundServiceImpl();
        // baseMapper 声明在父类 ServiceImpl（protected），@InjectMocks 对继承字段的
        // 注入在不同 Mockito 版本上行为不一致，这里显式反射注入，保证确定性。
        ReflectionTestUtils.setField(service, "baseMapper", outboundMapper);
        ReflectionTestUtils.setField(service, "goodsService", goodsService);
        ReflectionTestUtils.setField(service, "outboundReturnMapper", outboundReturnMapper);
    }

    /** 数据库中的原单：数量 10，goodsId=1，deptid 由参数指定 */
    private Outbound stored(Integer deptid) {
        return new Outbound()
                .setId(SALES_ID)
                .setGoodsid(GOODS_ID)
                .setNumber(new BigDecimal("10"))
                .setDeptid(deptid);
    }

    /** 前端提交的改单：数量 8，goodsId 不变，deptid 由参数指定 */
    private Outbound submitted(Integer deptid) {
        return new Outbound()
                .setId(SALES_ID)
                .setGoodsid(GOODS_ID)
                .setNumber(new BigDecimal("8"))
                .setDeptid(deptid);
    }

    /** 让改单走到最后一步所需的公共桩（数量 10→8，无退库） */
    private void stubHappyPath(Integer storedDeptid) {
        when(outboundMapper.selectByIdForUpdate(SALES_ID)).thenReturn(stored(storedDeptid));
        when(goodsService.getById(GOODS_ID)).thenReturn(new Goods());
        when(outboundReturnMapper.sumReturnedBySalesId(SALES_ID)).thenReturn(BigDecimal.ZERO);
        when(outboundMapper.updateById(any(Outbound.class))).thenReturn(1);
    }

    @Test
    @DisplayName("发货部门不变：改单放行，且数量差调账严格沿用原 deptid（5）")
    void sameDeptidUpdateSucceeds() {
        stubHappyPath(5);
        assertTrue(service.updateById(submitted(5)));
        // delta = 10 - 8 = 2（少卖 → 加回 2），必须回原部门 5
        verify(goodsService).adjustStock(eq(GOODS_ID), eq(new BigDecimal("2")),
                eq(StockChangeTypeEnum.OUTBOUND), eq("出库单改单"), eq(5));
        verify(outboundMapper).updateById(submitted(5));
    }

    @Test
    @DisplayName("★ 改发货部门（5→7）必须拒绝，且拒绝发生在任何库存动作之前")
    void changingDeptidIsRejected() {
        when(outboundMapper.selectByIdForUpdate(SALES_ID)).thenReturn(stored(5));
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.updateById(submitted(7)));
        assertEquals("不允许修改出库单的发货部门，请删除后重新录入", e.getMessage());
        // 关键断言：守卫必须在 adjustStock 与 updateById 之前拦截
        verify(goodsService, never()).adjustStock(any(), any(), any(), any(), any());
        verify(outboundMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("★ 清空发货部门（5→null）同样必须拒绝（Objects.equals 空安全比较）")
    void clearingDeptidIsRejected() {
        when(outboundMapper.selectByIdForUpdate(SALES_ID)).thenReturn(stored(5));
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.updateById(submitted(null)));
        assertTrue(e.getMessage().contains("发货部门"));
        verify(goodsService, never()).adjustStock(any(), any(), any(), any(), any());
        verify(outboundMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("★ 给历史自动分配单（deptid=null）补部门也必须拒绝，保持原单口径")
    void settingDeptidOnLegacyNullIsRejected() {
        when(outboundMapper.selectByIdForUpdate(SALES_ID)).thenReturn(stored(null));
        BusinessException e = assertThrows(BusinessException.class,
                () -> service.updateById(submitted(5)));
        assertTrue(e.getMessage().contains("发货部门"));
        verify(outboundMapper, never()).updateById(any());
    }

    @Test
    @DisplayName("双方均为 null（历史自动分配单）：保持原行为放行，调账 deptid 传 null")
    void bothNullStillPasses() {
        stubHappyPath(null);
        assertTrue(service.updateById(submitted(null)));
        verify(goodsService).adjustStock(eq(GOODS_ID), eq(new BigDecimal("2")),
                eq(StockChangeTypeEnum.OUTBOUND), eq("出库单改单"), isNull());
    }
}
