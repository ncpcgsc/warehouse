package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutboundReturnService;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.bus.vo.OutboundReturnVo;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：OutboundReturnController（部门退库）端点行为直连单测。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OutboundReturnController：退库端点与名称回填")
class OutboundReturnControllerBehaviorTest {

    @Mock
    private IOutboundReturnService outboundReturnService;

    @Mock
    private ICustomerService customerService;

    @Mock
    private IGoodsService goodsService;

    @Mock
    private IOperationLogService operationLogService;

    @Mock
    private NameFillSupport nameFillSupport;

    @InjectMocks
    private OutboundReturnController controller;

    @Test
    void addOutboundReturn_delegatesAndLogs() {
        ResultObj r = controller.addOutboundReturn("8", new BigDecimal("1"), "错发退回");

        assertSame(ResultObj.BACKINPORT_SUCCESS, r);
        verify(outboundReturnService).addOutboundReturn("8", new BigDecimal("1"), "错发退回");
        verify(operationLogService).record("添加", "部门退库", "部门退库回仓, 销售单ID=8, 数量=1", "未知用户");
    }

    @Test
    void cancelOutboundReturn_returnsCancelSuccess() {
        assertSame(ResultObj.CANCEL_SUCCESS, controller.cancelOutboundReturn(6));
        verify(outboundReturnService).cancelOutboundReturn(6);
        verify(operationLogService).record("删除", "部门退库", "取消部门退库 ID=6", "未知用户");
    }

    @Test
    void loadAllOutboundReturn_fillsCustomerAndGoodsNames() {
        OutboundReturn row = new OutboundReturn();
        row.setCustomerid(3);
        row.setGoodsid(4);
        Page<OutboundReturn> page = new Page<>(1, 10);
        page.setTotal(1L);
        page.setRecords(List.of(row));
        when(outboundReturnService.pageByCondition(anyLong(), anyLong(), any(OutboundReturnVo.class))).thenReturn(page);
        when(nameFillSupport.customerNameMap(any())).thenReturn(Map.of(3, "南京一部"));
        Goods g = new Goods();
        g.setGoodsname("密封圈");
        g.setSize("Φ30");
        when(nameFillSupport.goodsMap(any())).thenReturn(Map.of(4, g));

        var view = controller.loadAllOutboundReturn(new OutboundReturnVo());

        assertEquals(1L, view.getCount());
        assertEquals("南京一部", row.getCustomername());
        assertEquals("密封圈", row.getGoodsname());
        assertEquals("Φ30", row.getSize());
    }

    @Test
    void loadAllOutboundReturn_emptyPageSkipsNameFill() {
        Page<OutboundReturn> page = new Page<>(1, 10);
        page.setTotal(0L);
        when(outboundReturnService.pageByCondition(anyLong(), anyLong(), any(OutboundReturnVo.class))).thenReturn(page);

        assertEquals(0L, controller.loadAllOutboundReturn(new OutboundReturnVo()).getCount());
        verify(nameFillSupport, org.mockito.Mockito.never()).customerNameMap(any());
    }
}
