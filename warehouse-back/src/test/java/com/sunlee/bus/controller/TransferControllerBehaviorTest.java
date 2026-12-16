package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Transfer;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.service.ITransferService;
import com.sunlee.bus.support.CurrentOperatorSupport;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：TransferController 端点行为直连单测（薄委托 + 操作人兜底）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("TransferController：调拨端点委托与操作人兜底")
class TransferControllerBehaviorTest {

    @Mock
    private ITransferService transferService;

    @Mock
    private CurrentOperatorSupport currentOperatorSupport;

    @InjectMocks
    private TransferController controller;

    @Test
    void loadAllTransfer_returnsPage() {
        Page<Transfer> page = new Page<>(1, 10);
        page.setTotal(2L);
        page.setRecords(List.of(new Transfer(), new Transfer()));
        when(transferService.loadAllTransfer(1, 10, null, null)).thenReturn(page);

        var view = controller.loadAllTransfer(1, 10, null, null);

        assertEquals(2L, view.getCount());
        assertEquals(2, ((List<?>) view.getData()).size());
    }

    @Test
    void loadTransferItems_countEqualsListSize() {
        when(transferService.loadTransferItems(9)).thenReturn(List.of(new TransferItem()));

        var view = controller.loadTransferItems(9);

        assertEquals(1L, view.getCount());
        assertEquals(1, ((List<?>) view.getData()).size());
    }

    @Test
    void addTransfer_delegatesAndReturnsAddSuccess() {
        Transfer t = new Transfer();
        assertSame(ResultObj.ADD_SUCCESS, controller.addTransfer(t));
        verify(transferService).saveTransfer(t);
    }

    @Test
    void executeAndReject_useOperatorFallback() {
        when(currentOperatorSupport.currentName(anyString())).thenAnswer(inv -> inv.getArgument(0));

        assertSame(ResultObj.UPDATE_SUCCESS, controller.executeTransfer(3));
        assertSame(ResultObj.UPDATE_SUCCESS, controller.rejectTransfer(4, "库存不足"));

        verify(transferService).executeTransfer(3, "库管员");
        verify(transferService).rejectTransfer(4, "库管员", "库存不足");
    }

    @Test
    void deleteTransfer_returnsDeleteSuccess() {
        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteTransfer(11));
        verify(transferService).deleteTransfer(11);
    }
}
