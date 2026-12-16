package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.bus.support.OutboundImportSupport;
import com.sunlee.bus.support.OutboundImportSupport.OutboundParseResult;
import com.sunlee.bus.support.PriceResolver;
import com.sunlee.bus.vo.OutboundBatchVo;
import com.sunlee.bus.vo.OutboundVo;
import com.sunlee.sys.common.BatchSaveResult;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：OutboundController 端点行为直连单测。
 * 覆盖：分页名称回填、单条出库默认价/登录门/商品存在性、批量出库、批次回查、改单、删单、导出、Excel 导入各分支。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OutboundController：出库写入 / 默认价 / 导入导出分支")
class OutboundControllerBehaviorTest {

    @Mock
    private IOutboundService outboundService;
    @Mock
    private ICustomerService customerService;
    @Mock
    private IGoodsService goodsService;
    @Mock
    private PriceResolver priceResolver;
    @Mock
    private IOperationLogService operationLogService;
    @Mock
    private OutboundImportSupport outboundImportSupport;
    @Mock
    private NameFillSupport nameFillSupport;

    @InjectMocks
    private OutboundController controller;

    private static User user(int id, String name) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setLoginname("login" + id);
        return u;
    }

    @Test
    void loadAllOutbound_fillsCustomerDeptAndGoodsNames() {
        Outbound row = new Outbound();
        row.setCustomerid(1);
        row.setDeptid(2);
        row.setGoodsid(3);
        Page<Outbound> page = new Page<>(1, 10);
        page.setTotal(1L);
        page.setRecords(List.of(row));
        when(outboundService.pageByCondition(anyLong(), anyLong(), any(OutboundVo.class))).thenReturn(page);
        when(nameFillSupport.customerNameMap(any())).thenReturn(Map.of(1, "南京一部", 2, "总库"));
        Goods g = new Goods();
        g.setGoodsname("轴承");
        g.setSize("6204");
        when(nameFillSupport.goodsMap(any())).thenReturn(Map.of(3, g));

        var view = controller.loadAllOutbound(new OutboundVo());

        assertEquals(1L, view.getCount());
        assertEquals("南京一部", row.getCustomername());
        assertEquals("总库", row.getDeptname());
        assertEquals("轴承", row.getGoodsname());
        assertEquals("6204", row.getSize());
    }

    @Test
    void loadAllOutbound_emptyPageSkipsNameFill() {
        Page<Outbound> page = new Page<>(1, 10);
        page.setTotal(0L);
        when(outboundService.pageByCondition(anyLong(), anyLong(), any(OutboundVo.class))).thenReturn(page);

        assertEquals(0L, controller.loadAllOutbound(new OutboundVo()).getCount());
        verify(nameFillSupport, never()).customerNameMap(any());
    }

    @Test
    void addSales_rejectsMissingLogin() {
        OutboundVo vo = new OutboundVo();
        ResultObj r = controller.addSales(vo);
        assertEquals(Constast.ERROR, r.getCode());
        assertEquals("用户未登录或会话已失效", r.getMsg());
        verify(outboundService, never()).save(any());
    }

    @Test
    void addSales_rejectsMissingGoods() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "张三"));
            OutboundVo vo = new OutboundVo();
            vo.setGoodsid(99);
            when(goodsService.getById(99)).thenReturn(null);

            BusinessException ex = assertThrows(BusinessException.class, () -> controller.addSales(vo));
            assertTrue(ex.getMessage().contains("备品备件不存在"));
        }
    }

    @Test
    void addSales_fillsDefaultsAndLogs() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "张三"));
            Goods g = new Goods();
            g.setId(3);
            g.setGoodsname("轴承");
            when(goodsService.getById(3)).thenReturn(g);
            when(priceResolver.resolveOrNull(3)).thenReturn(new BigDecimal("12.50"));
            OutboundVo vo = new OutboundVo();
            vo.setGoodsid(3);
            vo.setNumber(new BigDecimal("2"));

            ResultObj r = controller.addSales(vo);

            assertSame(ResultObj.ADD_SUCCESS, r);
            assertEquals("张三", vo.getOperateperson());
            assertNotNull(vo.getSalestime());
            assertEquals(new BigDecimal("12.50"), vo.getSaleprice());
            verify(outboundService).save(vo);
            verify(operationLogService).record("添加", "备品备件出库", "出库备件: 轴承, 数量: 2", "张三");
        }
    }

    @Test
    void addSales_keepsProvidedPriceAndTime() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(1, "张三"));
            Goods g = new Goods();
            g.setId(3);
            g.setGoodsname("轴承");
            when(goodsService.getById(3)).thenReturn(g);
            Date historic = new Date(1700000000000L);
            OutboundVo vo = new OutboundVo();
            vo.setGoodsid(3);
            vo.setSaleprice(new BigDecimal("9.90"));
            vo.setSalestime(historic);

            controller.addSales(vo);

            assertEquals(new BigDecimal("9.90"), vo.getSaleprice());
            assertEquals(historic, vo.getSalestime());
            verify(priceResolver, never()).resolveOrNull(any());
        }
    }

    @Test
    void addOutboundBatch_returnsBatchResultAndLogsRows() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(user(2, "李四"));
            OutboundBatchVo vo = new OutboundBatchVo();
            vo.setCustomerid(7);
            vo.setItems(List.of(new OutboundBatchVo.Item(), new OutboundBatchVo.Item()));
            when(outboundService.saveMultiGoodsOutbound(vo, "李四")).thenReturn("B20261216001");

            BatchSaveResult r = controller.addOutboundBatch(vo);

            assertEquals(200, r.getCode());
            assertEquals("批量出库成功", r.getMsg());
            assertEquals("B20261216001", r.getBatchno());
            assertEquals(2, r.getRows());
            verify(operationLogService).record("添加", "备品备件出库",
                    "批量出库批次 B20261216001（部门ID=7，明细 2 行）", "李四");
        }
    }

    @Test
    void loadOutboundBatch_blankBatchNoShortCircuits() {
        assertEquals(0L, controller.loadOutboundBatch(" ").getCount());
        assertEquals(0L, controller.loadOutboundBatch(null).getCount());
        verify(outboundService, never()).list(any(QueryWrapper.class));
    }

    @Test
    void loadOutboundBatch_fillsNames() {
        Outbound row = new Outbound();
        row.setCustomerid(1);
        row.setDeptid(2);
        row.setGoodsid(3);
        when(outboundService.list(any(QueryWrapper.class))).thenReturn(List.of(row));
        when(nameFillSupport.customerNameMap(any())).thenReturn(Map.of(1, "南京一部", 2, "总库"));
        Goods g = new Goods();
        g.setGoodsname("轴承");
        g.setSize("6204");
        when(nameFillSupport.goodsMap(any())).thenReturn(Map.of(3, g));

        var view = controller.loadOutboundBatch("B001");

        assertEquals(1L, view.getCount());
        assertEquals("南京一部", row.getCustomername());
        assertEquals("总库", row.getDeptname());
        assertEquals("轴承", row.getGoodsname());
    }

    @Test
    void updateSales_appliesDefaultPriceOnlyWhenMissing() {
        when(priceResolver.resolveOrNull(3)).thenReturn(new BigDecimal("8.00"));
        OutboundVo vo = new OutboundVo();
        vo.setId("5");
        vo.setGoodsid(3);

        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateSales(vo));

        assertEquals(new BigDecimal("8.00"), vo.getSaleprice());
        verify(outboundService).updateById(vo);
        verify(operationLogService).record("修改", "备品备件出库", "修改出库记录 ID=5", "未知用户");
    }

    @Test
    void updateSales_keepsExplicitPrice() {
        OutboundVo vo = new OutboundVo();
        vo.setId("5");
        vo.setGoodsid(3);
        vo.setSaleprice(new BigDecimal("1.00"));

        controller.updateSales(vo);

        assertEquals(new BigDecimal("1.00"), vo.getSaleprice());
        verify(priceResolver, never()).resolveOrNull(any());
    }

    @Test
    void deleteSales_delegatesAndLogs() {
        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteSales("77"));
        verify(outboundService).deleteSales("77");
        verify(operationLogService).record("删除", "备品备件出库", "删除出库记录 ID=77", "未知用户");
    }

    @Test
    void exportSalesTemplate_writesNonEmptyExcel() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        controller.exportSalesTemplate(resp);
        assertTrue(resp.getContentAsByteArray().length > 0);
    }

    @Test
    void exportSales_buildsRowsForMatchedCustomersAndGoods() throws Exception {
        Outbound o1 = new Outbound();
        o1.setCustomerid(1);
        o1.setGoodsid(10);
        o1.setNumber(new BigDecimal("3"));
        o1.setSaleprice(new BigDecimal("2.5"));
        o1.setPaytype("现金");
        o1.setSalestime(new Date(1700000000000L));
        o1.setRemark("r");
        o1.setMonth("202611");
        Outbound o2 = new Outbound();
        o2.setCustomerid(99);
        o2.setGoodsid(88);
        when(outboundService.list(any(QueryWrapper.class))).thenReturn(List.of(o1, o2));
        Customer c = new Customer();
        c.setId(1);
        c.setCustomername("南京一部");
        when(customerService.listByIds(anyCollection())).thenReturn(List.of(c));
        Goods g = new Goods();
        g.setId(10);
        g.setProductcode("P10");
        g.setGoodsname("轴承");
        g.setSize("6204");
        when(goodsService.listByIds(anyCollection())).thenReturn(List.of(g));

        MockHttpServletResponse resp = new MockHttpServletResponse();
        controller.exportSales(new OutboundVo(), resp);

        assertTrue(resp.getContentAsByteArray().length > 0);
    }

    @Test
    void exportSales_emptyListSkipsLookups() throws Exception {
        when(outboundService.list(any(QueryWrapper.class))).thenReturn(List.of());
        MockHttpServletResponse resp = new MockHttpServletResponse();

        controller.exportSales(new OutboundVo(), resp);

        assertTrue(resp.getContentAsByteArray().length > 0);
        verify(customerService, never()).listByIds(anyCollection());
        verify(goodsService, never()).listByIds(anyCollection());
    }

    @Test
    void importSales_parseFailureReturnsErrorEnvelope() throws Exception {
        when(outboundImportSupport.parse(any(), anyString(), any())).thenThrow(new java.io.IOException("坏文件"));
        MockMultipartFile file = new MockMultipartFile("file", "out.xlsx", null, new byte[]{1});

        Map<String, Object> res = controller.importSales(file);

        assertEquals(Constast.ERROR, res.get("code"));
        assertTrue(String.valueOf(res.get("msg")).contains("文件解析失败：坏文件"));
    }

    @Test
    void importSales_emptyPendingReturnsImportResult() throws Exception {
        when(outboundImportSupport.parse(any(), anyString(), any()))
                .thenReturn(new OutboundParseResult(List.of(), Set.of(), 2));
        MockMultipartFile file = new MockMultipartFile("file", "out.xlsx", null, new byte[]{1});

        Map<String, Object> res = controller.importSales(file);

        assertEquals(Constast.OK, res.get("code"));
        assertEquals("导入完成：成功 0 条，失败 2 条", res.get("msg"));
        verify(outboundService, never()).importReplaceByMonths(any());
    }

    @Test
    void importSales_tooManyMonthsRejectedBeforeWrite() throws Exception {
        when(outboundImportSupport.parse(any(), anyString(), any()))
                .thenReturn(new OutboundParseResult(List.of(new Outbound()), months(13), 0));
        MockMultipartFile file = new MockMultipartFile("file", "out.xlsx", null, new byte[]{1});

        Map<String, Object> res = controller.importSales(file);

        assertEquals(Constast.OK, res.get("code"));
        assertTrue(String.valueOf(res.get("msg")).contains("失败 1 条"));
        verify(outboundService, never()).importReplaceByMonths(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void importSales_successReportsPurgedCount() throws Exception {
        when(outboundImportSupport.parse(any(), anyString(), any()))
                .thenReturn(new OutboundParseResult(List.of(new Outbound(), new Outbound()), Set.of("202611"), 0));
        when(outboundService.importReplaceByMonths(any())).thenReturn(7);
        MockMultipartFile file = new MockMultipartFile("file", "out.xlsx", null, new byte[]{1});

        Map<String, Object> res = controller.importSales(file);

        assertEquals("导入完成：成功 2 条，失败 0 条", res.get("msg"));
        Map<String, Object> data = (Map<String, Object>) res.get("data");
        assertEquals(7, data.get("purged"));
        assertEquals(Set.of("202611"), data.get("months"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void importSales_businessExceptionRollsBackWithMessage() throws Exception {
        when(outboundImportSupport.parse(any(), anyString(), any()))
                .thenReturn(new OutboundParseResult(List.of(new Outbound()), Set.of("202611"), 0));
        when(outboundService.importReplaceByMonths(any())).thenThrow(new BusinessException("库存不足"));
        MockMultipartFile file = new MockMultipartFile("file", "out.xlsx", null, new byte[]{1});

        Map<String, Object> res = controller.importSales(file);

        Map<String, Object> data = (Map<String, Object>) res.get("data");
        assertEquals(0, data.get("success"));
        assertEquals(1, data.get("fail"));
        List<String> errors = (List<String>) data.get("errors");
        assertTrue(errors.get(0).contains("导入已撤销") && errors.get(0).contains("库存不足"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void importSales_unexpectedExceptionRollsBackWithGenericMessage() throws Exception {
        when(outboundImportSupport.parse(any(), anyString(), any()))
                .thenReturn(new OutboundParseResult(List.of(new Outbound()), Set.of("202611"), 0));
        when(outboundService.importReplaceByMonths(any())).thenThrow(new RuntimeException("db down"));
        MockMultipartFile file = new MockMultipartFile("file", "out.xlsx", null, new byte[]{1});

        Map<String, Object> res = controller.importSales(file);

        Map<String, Object> data = (Map<String, Object>) res.get("data");
        List<String> errors = (List<String>) data.get("errors");
        assertTrue(errors.get(0).contains("系统繁忙，请稍后重试"));
    }

    private static Set<String> months(int n) {
        Set<String> s = new HashSet<>();
        for (int i = 1; i <= n; i++) {
            s.add(i <= 12 ? String.format("2026%02d", i) : String.format("2027%02d", i - 12));
        }
        return s;
    }
}
