package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.OperationLogVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：OperationLogController 分页输入边界单测（page/limit 夹紧后委托）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OperationLogController：page/limit 夹紧后委托查询")
class OperationLogControllerBehaviorTest {

    @Mock
    private IOperationLogService operationLogService;

    @InjectMocks
    private OperationLogController controller;

    @Test
    void loadAllOperationLog_clampsIllegalPaging() {
        Page<OperationLog> page = new Page<>(1, 10);
        page.setTotal(0L);
        when(operationLogService.pageByCondition(anyLong(), anyLong(), any(OperationLogVo.class))).thenReturn(page);
        OperationLogVo vo = new OperationLogVo();
        vo.setPage(-5);
        vo.setLimit(0);

        var view = controller.loadAllOperationLog(vo);

        assertEquals(0L, view.getCount());
        verify(operationLogService).pageByCondition(1L, 10L, vo);
    }

    @Test
    void loadAllOperationLog_capsLimitAtMax() {
        Page<OperationLog> page = new Page<>(2, 500);
        page.setTotal(1L);
        page.setRecords(List.of(new OperationLog()));
        when(operationLogService.pageByCondition(anyLong(), anyLong(), any(OperationLogVo.class))).thenReturn(page);
        OperationLogVo vo = new OperationLogVo();
        vo.setPage(2);
        vo.setLimit(99999);

        var view = controller.loadAllOperationLog(vo);

        assertEquals(1L, view.getCount());
        verify(operationLogService).pageByCondition(2L, 500L, vo);
    }
}
