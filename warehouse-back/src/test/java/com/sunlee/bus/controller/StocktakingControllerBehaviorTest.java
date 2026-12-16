package com.sunlee.bus.controller;

import com.sunlee.bus.entity.Stocktaking;
import com.sunlee.bus.entity.StocktakingItem;
import com.sunlee.bus.service.IStocktakingService;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：StocktakingController 端点行为直连单测。
 * 覆盖：分页/明细委托、新建、录实盘、按账面填充、提交/审核/作废的操作人兜底、删除。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("StocktakingController：盘点端点委托与操作人兜底")
class StocktakingControllerBehaviorTest {

    @Mock
    private IStocktakingService stocktakingService;

    @Mock
    private CurrentOperatorSupport currentOperatorSupport;

    @InjectMocks
    private StocktakingController controller;

    @Test
    void loadAllStocktaking_returnsPage() {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Stocktaking> page =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
        page.setTotal(3L);
        page.setRecords(List.of(new Stocktaking()));
        when(stocktakingService.loadAllStocktaking(1, 10, 0)).thenReturn(page);

        assertEquals(3L, controller.loadAllStocktaking(1, 10, 0).getCount());
        assertEquals(1, ((List<?>) controller.loadAllStocktaking(1, 10, 0).getData()).size());
    }

    @Test
    void loadStocktakingItems_countEqualsListSize() {
        when(stocktakingService.loadStocktakingItems(5)).thenReturn(List.of(new StocktakingItem(), new StocktakingItem()));

        var view = controller.loadStocktakingItems(5);

        assertEquals(2L, view.getCount());
        assertEquals(2, ((List<?>) view.getData()).size());
    }

    @Test
    void addStocktaking_delegatesAndReturnsAddSuccess() {
        Stocktaking s = new Stocktaking();
        assertSame(ResultObj.ADD_SUCCESS, controller.addStocktaking(s));
        verify(stocktakingService).saveStocktaking(s);
    }

    @Test
    void updateRealNumber_usesDefaultOperatorFallback() {
        when(currentOperatorSupport.currentName("盘点人")).thenReturn("盘点人");

        ResultObj r = controller.updateRealNumber(1, 2, new BigDecimal("3.5"));

        assertSame(ResultObj.UPDATE_SUCCESS, r);
        verify(stocktakingService).updateRealNumber(1, 2, new BigDecimal("3.5"), "盘点人");
    }

    @Test
    void updateRealNumberByBook_reportsFilledCount() {
        when(stocktakingService.fillRealByBook(8)).thenReturn(4);

        ResultObj r = controller.updateRealNumberByBook(8);

        assertEquals(200, r.getCode());
        assertEquals("已按账面数量填充实盘数 4 条明细", r.getMsg());
    }

    @Test
    void submitAuditVoid_allDelegateWithOperatorFallback() {
        when(currentOperatorSupport.currentName(anyString())).thenAnswer(inv -> inv.getArgument(0));

        assertSame(ResultObj.UPDATE_SUCCESS, controller.submitStocktaking(1));
        assertSame(ResultObj.UPDATE_SUCCESS, controller.auditStocktaking(2));
        assertSame(ResultObj.UPDATE_SUCCESS, controller.voidStocktaking(3));

        verify(stocktakingService).submitStocktaking(1, "盘点人");
        verify(stocktakingService).auditStocktaking(2, "库管员");
        verify(stocktakingService).voidStocktaking(3, "库管员");
    }

    @Test
    void deleteStocktaking_returnsDeleteSuccess() {
        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteStocktaking(6));
        verify(stocktakingService).deleteStocktaking(6);
    }

    @Test
    void addStocktaking_doesNotSwallowServiceException() {
        org.mockito.Mockito.doThrow(new com.sunlee.sys.exception.BusinessException("x"))
                .when(stocktakingService).saveStocktaking(any());
        org.junit.jupiter.api.Assertions.assertThrows(com.sunlee.sys.exception.BusinessException.class,
                () -> controller.addStocktaking(new Stocktaking()));
    }
}
