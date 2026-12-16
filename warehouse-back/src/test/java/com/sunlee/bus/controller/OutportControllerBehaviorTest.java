package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outport;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutportService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.bus.vo.OutportVo;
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
 * 阶段 1（I-1）：OutportController（进货退货）端点行为直连单测。
 * 覆盖：新增退货 + 日志、取消退货、分页查询的名称/规格回填与非空分支。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OutportController：退货端点与名称回填")
class OutportControllerBehaviorTest {

    @Mock
    private IOutportService outportService;

    @Mock
    private IProviderService providerService;

    @Mock
    private IGoodsService goodsService;

    @Mock
    private IOperationLogService operationLogService;

    @Mock
    private NameFillSupport nameFillSupport;

    @InjectMocks
    private OutportController controller;

    @Test
    void addOutport_delegatesAndLogs() {
        ResultObj r = controller.addOutport("12", new BigDecimal("2.5"), "质量不合格");

        assertSame(ResultObj.BACKINPORT_SUCCESS, r);
        verify(outportService).addOutport("12", new BigDecimal("2.5"), "质量不合格");
        verify(operationLogService).record("添加", "退回供应商", "进货退货, 进货单ID=12, 数量=2.5", "未知用户");
    }

    @Test
    void cancelOutport_returnsCancelSuccess() {
        assertSame(ResultObj.CANCEL_SUCCESS, controller.cancelOutport(5));
        verify(outportService).cancelOutport(5);
        verify(operationLogService).record("删除", "退回供应商", "取消退货 ID=5", "未知用户");
    }

    @Test
    void loadAllOutport_fillsProviderAndGoodsNames() {
        Outport row = new Outport();
        row.setProviderid(1);
        row.setGoodsid(2);
        Page<Outport> page = new Page<>(1, 10);
        page.setTotal(1L);
        page.setRecords(List.of(row));
        when(outportService.pageByCondition(anyLong(), anyLong(), any(OutportVo.class))).thenReturn(page);
        when(nameFillSupport.providerNameMap(any())).thenReturn(Map.of(1, "供应商A"));
        Goods g = new Goods();
        g.setGoodsname("轴承");
        g.setSize("6204");
        when(nameFillSupport.goodsMap(any())).thenReturn(Map.of(2, g));

        var view = controller.loadAllOuport(new OutportVo());

        assertEquals(1L, view.getCount());
        assertEquals("供应商A", row.getProvidername());
        assertEquals("轴承", row.getGoodsname());
        assertEquals("6204", row.getSize());
    }

    @Test
    void loadAllOutport_emptyPageSkipsNameFill() {
        Page<Outport> page = new Page<>(1, 10);
        page.setTotal(0L);
        when(outportService.pageByCondition(anyLong(), anyLong(), any(OutportVo.class))).thenReturn(page);

        var view = controller.loadAllOuport(new OutportVo());

        assertEquals(0L, view.getCount());
        verify(nameFillSupport, org.mockito.Mockito.never()).providerNameMap(any());
    }
}
