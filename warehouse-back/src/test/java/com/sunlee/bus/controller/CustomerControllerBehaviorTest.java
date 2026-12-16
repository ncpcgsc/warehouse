package com.sunlee.bus.controller;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.CustomerVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：CustomerController（部门/客户主数据）端点行为直连单测。
 * 覆盖：新增/修改的存在性、必填、重名校验三连；删除日志兜底。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("CustomerController：新增/修改校验三连与日志兜底")
class CustomerControllerBehaviorTest {

    @Mock
    private ICustomerService customerService;

    @Mock
    private IOperationLogService operationLogService;

    @InjectMocks
    private CustomerController controller;

    @Test
    void addCustomer_rejectsBlankName() {
        CustomerVo vo = new CustomerVo();
        vo.setCustomername("  ");

        ResultObj r = controller.addCustomer(vo);

        assertEquals(Constast.ERROR, r.getCode());
        assertEquals("部门名称不能为空", r.getMsg());
        verify(customerService, never()).save(any());
    }

    @Test
    void addCustomer_rejectsDuplicate() {
        when(customerService.count(any())).thenReturn(2L);
        CustomerVo vo = new CustomerVo();
        vo.setCustomername("南京一部");

        ResultObj r = controller.addCustomer(vo);

        assertEquals(Constast.ERROR, r.getCode());
        assertEquals("部门名称已存在：南京一部", r.getMsg());
    }

    @Test
    void addCustomer_successSetsAvailableAndLogs() {
        when(customerService.count(any())).thenReturn(0L);
        CustomerVo vo = new CustomerVo();
        vo.setCustomername(" 南京一部 ");

        ResultObj r = controller.addCustomer(vo);

        assertSame(ResultObj.ADD_SUCCESS, r);
        assertEquals(Constast.AVAILABLE_TRUE, vo.getAvailable());
        verify(customerService).save(vo);
        verify(operationLogService).record(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void updateCustomer_requiresExistingId() {
        CustomerVo noId = new CustomerVo();
        noId.setCustomername("X");
        assertEquals("部门不存在或已被删除", controller.updateCustomer(noId).getMsg());

        CustomerVo ghost = new CustomerVo();
        ghost.setId(99);
        ghost.setCustomername("X");
        when(customerService.getById(99)).thenReturn(null);
        assertEquals("部门不存在或已被删除", controller.updateCustomer(ghost).getMsg());
        verify(customerService, never()).updateById(any());
    }

    @Test
    void updateCustomer_blankNameRejected_whenNameProvided() {
        CustomerVo vo = new CustomerVo();
        vo.setId(3);
        vo.setCustomername("   ");
        when(customerService.getById(3)).thenReturn(new Customer());

        ResultObj r = controller.updateCustomer(vo);

        assertEquals(Constast.ERROR, r.getCode());
        assertEquals("部门名称不能为空", r.getMsg());
    }

    @Test
    void updateCustomer_duplicateRejected() {
        CustomerVo vo = new CustomerVo();
        vo.setId(3);
        vo.setCustomername("南京一部");
        when(customerService.getById(3)).thenReturn(new Customer());
        when(customerService.count(any())).thenReturn(1L);

        ResultObj r = controller.updateCustomer(vo);

        assertEquals("部门名称已存在：南京一部", r.getMsg());
        verify(customerService, never()).updateById(any());
    }

    @Test
    void updateCustomer_successAndNameOptional() {
        CustomerVo vo = new CustomerVo();
        vo.setId(3);
        when(customerService.getById(3)).thenReturn(new Customer());

        ResultObj r = controller.updateCustomer(vo);

        assertSame(ResultObj.UPDATE_SUCCESS, r);
        verify(customerService).updateById(vo);
        verify(customerService, never()).count(any());
    }

    @Test
    void updateCustomer_successWithTrimmedName() {
        CustomerVo vo = new CustomerVo();
        vo.setId(3);
        vo.setCustomername(" 南京二部 ");
        when(customerService.getById(3)).thenReturn(new Customer());
        when(customerService.count(any())).thenReturn(0L);

        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateCustomer(vo));
        assertEquals("南京二部", vo.getCustomername());
        verify(operationLogService).record("修改", "客户管理", "修改客户: 南京二部", "未知用户");
    }

    @Test
    void deleteCustomer_handlesFoundAndMissing() {
        Customer c = new Customer();
        c.setCustomername("南京一部");
        when(customerService.getById(1)).thenReturn(c);
        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteCustomer(1));
        verify(customerService).deleteCustomerById(1);
        verify(operationLogService).record("删除", "客户管理", "删除客户: 南京一部", "未知用户");

        when(customerService.getById(2)).thenReturn(null);
        controller.deleteCustomer(2);
        verify(operationLogService).record("删除", "客户管理", "删除客户: ID=2", "未知用户");
    }

    @Test
    void loadAllCustomerForSelect_delegates() {
        when(customerService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(java.util.List.of(new Customer()));
        assertSame(1, ((java.util.List<?>) controller.loadAllCustomerForSelect().getData()).size());
        verify(customerService).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    void loadAllCustomer_delegatesWithClampedPaging() {
        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Customer> page =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10);
        page.setTotal(0L);
        when(customerService.pageByCondition(anyLong(), anyLong(), any(CustomerVo.class))).thenReturn(page);

        assertEquals(0L, controller.loadAllCustomer(new CustomerVo()).getCount());
    }
}
