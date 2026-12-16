package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.support.ImportBatchSupport;
import com.sunlee.bus.vo.ProviderVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：ProviderController（供应商）端点行为直连单测。
 * 覆盖：增改校验链、删除外键兜底翻译、Excel 导入逐行校验/同批去重/批量落库、模板下载。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ProviderController：增改校验 / 删除外键兜底 / Excel 导入校验")
class ProviderControllerBehaviorTest {

    @Mock
    private IProviderService providerService;

    @Mock
    private IOperationLogService operationLogService;

    @Spy
    private ImportBatchSupport importBatchSupport = new ImportBatchSupport();

    @InjectMocks
    private ProviderController controller;

    @Test
    void loadAllProvider_returnsPage() {
        Page<Provider> page = new Page<>(1, 10);
        page.setTotal(1L);
        page.setRecords(List.of(new Provider()));
        when(providerService.pageByCondition(anyLong(), anyLong(), any(ProviderVo.class))).thenReturn(page);

        assertEquals(1L, controller.loadAllProvider(new ProviderVo()).getCount());
    }

    @Test
    void addProvider_rejectsBlankAndDuplicate_andSavesTrimmed() {
        ProviderVo blank = new ProviderVo();
        blank.setProvidername("   ");
        assertEquals("供应商名称不能为空", controller.addProvider(blank).getMsg());

        when(providerService.count(any(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class))).thenReturn(1L);
        ProviderVo dup = new ProviderVo();
        dup.setProvidername("南京供应商");
        ResultObj dupR = controller.addProvider(dup);
        assertEquals(Constast.ERROR, dupR.getCode());
        assertTrue(dupR.getMsg().contains("供应商名称已存在"));
        verify(providerService, never()).save(any());

        when(providerService.count(any(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class))).thenReturn(0L);
        ProviderVo ok = new ProviderVo();
        ok.setProvidername("南京供应商");
        assertSame(ResultObj.ADD_SUCCESS, controller.addProvider(ok));
        assertEquals(Constast.AVAILABLE_TRUE, ok.getAvailable());
        verify(providerService).save(ok);
        verify(operationLogService).record("添加", "供应商管理", "添加供应商: 南京供应商", "未知用户");
    }

    @Test
    void updateProvider_checksExistenceBeforeAnythingElse() {
        ProviderVo noId = new ProviderVo();
        assertEquals("供应商不存在或已被删除", controller.updateProvider(noId).getMsg());

        ProviderVo ghost = new ProviderVo();
        ghost.setId(9);
        when(providerService.getById(9)).thenReturn(null);
        assertEquals("供应商不存在或已被删除", controller.updateProvider(ghost).getMsg());
        verify(providerService, never()).updateById(any());
    }

    @Test
    void updateProvider_rejectsBlankAndDuplicateName() {
        ProviderVo blank = new ProviderVo();
        blank.setId(1);
        blank.setProvidername("  ");
        when(providerService.getById(1)).thenReturn(new Provider());
        assertEquals("供应商名称不能为空", controller.updateProvider(blank).getMsg());

        ProviderVo dup = new ProviderVo();
        dup.setId(1);
        dup.setProvidername("重复名");
        when(providerService.count(any(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class))).thenReturn(1L);
        assertTrue(controller.updateProvider(dup).getMsg().contains("供应商名称已存在"));
        verify(providerService, never()).updateById(any());
    }

    @Test
    void updateProvider_successWithAndWithoutName() {
        ProviderVo withName = new ProviderVo();
        withName.setId(1);
        withName.setProvidername(" 新名 ");
        when(providerService.getById(1)).thenReturn(new Provider());
        when(providerService.count(any(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class))).thenReturn(0L);
        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateProvider(withName));
        assertEquals("新名", withName.getProvidername());

        ProviderVo noName = new ProviderVo();
        noName.setId(2);
        when(providerService.getById(2)).thenReturn(new Provider());
        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateProvider(noName));
        verify(providerService, org.mockito.Mockito.times(2)).updateById(any());
        verify(operationLogService).record("修改", "供应商管理", "修改供应商: 新名", "未知用户");
        verify(operationLogService).record("修改", "供应商管理", "修改供应商: null", "未知用户");
    }

    @Test
    void deleteProvider_translatesDataIntegrityViolationToBusinessException() {
        when(providerService.getById(3)).thenReturn(new Provider());
        doThrow(new DataIntegrityViolationException("FK bus_goods.providerid"))
                .when(providerService).deleteProviderById(3);

        BusinessException ex = assertThrows(BusinessException.class, () -> controller.deleteProvider(3));

        assertTrue(ex.getMessage().contains("外键约束拦截"));
    }

    @Test
    void deleteProvider_successLogsAndReturnsDeleteSuccess() {
        Provider p = new Provider();
        p.setProvidername("供应商甲");
        when(providerService.getById(5)).thenReturn(p);

        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteProvider(5));
        verify(providerService).deleteProviderById(5);
        verify(operationLogService).record("删除", "供应商管理", "删除供应商: 供应商甲", "未知用户");
    }

    @Test
    void loadAllProviderForSelect_returnsList() {
        when(providerService.list(any(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class)))
                .thenReturn(List.of(new Provider()));
        assertEquals(1, ((List<?>) controller.loadAllProviderForSelect().getData()).size());
    }

    @Test
    void importProvider_rejectsMissingOrEmptyRows() {
        assertEquals("没有可导入的数据", controller.importProvider(new HashMap<>()).getMsg());
        Map<String, Object> body = new HashMap<>();
        body.put("rows", new ArrayList<List<String>>());
        assertEquals("没有可导入的数据", controller.importProvider(body).getMsg());
    }

    @Test
    void importProvider_validatesEachRowAndSavesValidOnes() {
        Provider existing = new Provider();
        existing.setProvidername("已有供应商");
        when(providerService.list()).thenReturn(List.of(existing));
        when(providerService.saveBatch(anyList())).thenAnswer(inv -> true);

        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("新供应商", "张三", "13800000000", "南京", "a@b.c", "无", "210000")); // 行2 合法
        rows.add(List.of("", "李四", "", "", "", "", ""));                                      // 行3 名称为空
        rows.add(List.of("已有供应商", "", "", "", "", "", ""));                                 // 行4 与库重名
        rows.add(List.of("电话错误供应商", "", "abc", "", "", "", ""));                          // 行5 电话非法
        rows.add(List.of("新供应商", "", "", "", "", "", ""));                                   // 行6 同批重名
        Map<String, Object> body = new HashMap<>();
        body.put("rows", rows);

        ResultObj r = controller.importProvider(body);

        assertEquals(Constast.OK, r.getCode());
        assertEquals("导入完成：成功 1 条，失败 4 条", r.getMsg());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.getData();
        assertEquals(1, data.get("success"));
        assertEquals(4, data.get("fail"));
        assertEquals(4, ((List<?>) data.get("errors")).size());
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<Provider>> captor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(providerService).saveBatch(captor.capture());
        assertEquals(1, captor.getValue().size());
        assertEquals("新供应商", captor.getValue().get(0).getProvidername());
        assertEquals(Constast.AVAILABLE_TRUE, captor.getValue().get(0).getAvailable());
        verify(operationLogService).record("导入", "供应商管理", "Excel 导入供应商，成功 1 条，失败 4 条", "未知用户");
    }

    @Test
    void importProvider_fallsBackToRowSaveWhenBatchThrows() {
        when(providerService.list()).thenReturn(List.of());
        when(providerService.saveBatch(anyList())).thenThrow(new RuntimeException("batch failed"));
        when(providerService.save(any(Provider.class))).thenAnswer(inv -> {
            Provider p = inv.getArgument(0);
            if ("坏行".equals(p.getProvidername())) {
                throw new RuntimeException("dup key");
            }
            return true;
        });
        List<List<String>> rows = List.of(
                List.of("好行", "", "", "", "", "", ""),
                List.of("坏行", "", "", "", "", "", ""));
        Map<String, Object> body = new HashMap<>();
        body.put("rows", rows);

        ResultObj r = controller.importProvider(body);

        assertEquals("导入完成：成功 1 条，失败 1 条", r.getMsg());
        verify(providerService, org.mockito.Mockito.times(2)).save(any(Provider.class));
    }

    @Test
    void exportProviderTemplate_writesExcelToResponse() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        controller.exportProviderTemplate(response);

        assertTrue(response.getContentAsByteArray().length > 0);
        assertTrue(response.getHeader("Content-Disposition") != null
                || response.getHeader("content-disposition") != null);
    }
}
