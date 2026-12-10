package com.sunlee.bus.support;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.74 / P1-2：写入块平移后的行为回归。
 *
 * <p>拆分前这几个方法都是 private，无法直接验证；迁到 {@link ImportWriteSupport} 后
 * 以 public 方法暴露，用 mock 依赖直接断言实体字段与批量写入行为，
 * 证明「平移零逻辑改动」，并为后续重构建立行为基线（而非仅静态源码断言）。
 */
@DisplayName("v1.8.74 ImportWriteSupport 行为基线")
class ImportWriteSupportBehaviorV1874Test {

    private IProviderService providerService;
    private ICustomerService customerService;
    private IGoodsService goodsService;
    private IInportService inportService;
    private IOutboundService outboundService;
    private ExcelImportParseSupport parseSupport;
    private ImportWriteSupport support;

    @BeforeEach
    void setUp() {
        providerService = mock(IProviderService.class);
        customerService = mock(ICustomerService.class);
        goodsService = mock(IGoodsService.class);
        inportService = mock(IInportService.class);
        outboundService = mock(IOutboundService.class);
        parseSupport = mock(ExcelImportParseSupport.class);

        // str/intVal/decimalVal 统一按「列名 -> rec 中的值」应答，缺省空串，贴近真实解析语义
        when(parseSupport.str(anyMap(), anyString(), anyString())).thenAnswer(inv -> {
            Map<String, Object> rec = inv.getArgument(0);
            String col = inv.getArgument(1);
            Object v = rec.get(col);
            return v == null ? "" : String.valueOf(v);
        });
        when(parseSupport.intVal(anyMap(), anyString(), anyString())).thenAnswer(inv -> {
            Map<String, Object> rec = inv.getArgument(0);
            Object v = rec.get(inv.getArgument(1));
            return v == null ? 0 : ((Number) v).intValue();
        });
        when(parseSupport.decimalVal(anyMap(), anyString(), anyString(), anyBoolean()))
                .thenAnswer(inv -> {
                    Map<String, Object> rec = inv.getArgument(0);
                    Object v = rec.get(inv.getArgument(1));
                    return v == null ? BigDecimal.ZERO : new BigDecimal(String.valueOf(v));
                });
        when(parseSupport.dateVal(anyMap(), anyString(), anyString())).thenReturn(new Date(0L));
        when(parseSupport.where(anyMap(), anyString())).thenReturn("");

        support = new ImportWriteSupport();
        ReflectionTestUtils.setField(support, "providerService", providerService);
        ReflectionTestUtils.setField(support, "customerService", customerService);
        ReflectionTestUtils.setField(support, "goodsService", goodsService);
        ReflectionTestUtils.setField(support, "inportService", inportService);
        ReflectionTestUtils.setField(support, "outboundService", outboundService);
        ReflectionTestUtils.setField(support, "parseSupport", parseSupport);
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("T-01 writeProviders 按名称去重，available 置 1，saveBatch 收到 2 条")
    void providersDeduplicated() {
        List<Map<String, Object>> rows = List.of(
                row("供应商名称", "甲供应商", "联系人", "张三", "联系电话", "111", "地址", "A"),
                row("供应商名称", "甲供应商"),
                row("供应商名称", "乙供应商", "联系人", "李四"));

        int n = support.writeProviders(rows);

        assertEquals(2, n);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Provider>> cap = ArgumentCaptor.forClass(List.class);
        verify(providerService).saveBatch(cap.capture(), anyInt());
        List<Provider> saved = cap.getValue();
        assertEquals(2, saved.size());
        assertEquals("甲供应商", saved.get(0).getProvidername());
        assertEquals("张三", saved.get(0).getConnectionperson());
        assertEquals("乙供应商", saved.get(1).getProvidername());
        assertEquals(Integer.valueOf(1), saved.get(0).getAvailable());
    }

    @Test
    @DisplayName("T-02 writeGoods 初始化库存为 0、available=1、isdelete=0，并保留最低库存")
    void goodsInitialized() {
        List<Map<String, Object>> rows = List.of(row(
                "产品编码", "P001", "产品名称", "轴承", "规格型号", "6205",
                "单位", "个", "存放位置", "A-1", "最低库存", 7));

        assertEquals(1, support.writeGoods(rows));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Goods>> cap = ArgumentCaptor.forClass(List.class);
        verify(goodsService).saveBatch(cap.capture(), anyInt());
        Goods g = cap.getValue().get(0);
        assertEquals("P001", g.getProductcode());
        assertEquals("轴承", g.getGoodsname());
        assertEquals(0, BigDecimal.ZERO.compareTo(g.getNumber()));
        assertEquals(Integer.valueOf(1), g.getAvailable());
        assertEquals(Integer.valueOf(0), g.getIsdelete());
        assertEquals(Integer.valueOf(7), g.getDangernum());
    }

    @Test
    @DisplayName("T-03 writeInports 主数据缺失抛 BusinessException，且不执行 saveBatch")
    void missingMasterDataAborts() {
        when(parseSupport.bizNo(anyMap(), anyString(), anyString())).thenReturn("RK001");
        List<Map<String, Object>> rows = List.of(row(
                "入库单号", "RK001", "入库日期", "2026-01-02", "供应商", "甲供应商",
                "月份", "202601", "仓管", "王五", "数量", "10", "单价", "2.5",
                "产品编码", "UNKNOWN", "__row", 2));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> support.writeInports(rows, Map.of("甲供应商", 11), Map.of("P001", 21)));
        assertTrue(ex.getMessage().contains("未找到对应主数据"), ex.getMessage());
        verify(inportService, never()).saveBatch(any(), anyInt());
    }

    @Test
    @DisplayName("T-04 writeInports 空供应商名映射为 null，月份与单号原样保留")
    void emptyProviderMapsToNull() {
        when(parseSupport.bizNo(anyMap(), anyString(), anyString())).thenReturn("RK002");
        List<Map<String, Object>> rows = List.of(row(
                "入库单号", "RK002", "入库日期", "2026-01-02", "供应商", "",
                "月份", "202601", "仓管", "王五", "数量", "3", "单价", "1.25",
                "产品编码", "P001"));

        assertEquals(1, support.writeInports(rows, Map.of("甲供应商", 11), Map.of("P001", 21)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Inport>> cap = ArgumentCaptor.forClass(List.class);
        verify(inportService).saveBatch(cap.capture(), anyInt());
        Inport in = cap.getValue().get(0);
        assertNull(in.getProviderid());
        assertEquals(Integer.valueOf(21), in.getGoodsid());
        assertEquals("RK002", in.getId());
        assertEquals("202601", in.getMonth());
        assertEquals(Integer.valueOf(0), in.getIsdelete());
        assertEquals(0, new BigDecimal("3").compareTo(in.getNumber()));
    }

    @Test
    @DisplayName("T-06 v1.8.77 期初供应商行落 paytype='期初'，与 month 同源（覆盖导入唯一漏网路径）")
    void openingInportRowSetsPaytype() {
        when(parseSupport.bizNo(anyMap(), anyString(), anyString())).thenReturn("RK-OPEN-001");
        List<Map<String, Object>> rows = List.of(row(
                "入库单号", "RK-OPEN-001", "入库日期", "2026-01-01", "供应商", "期初",
                // 显式给一个自然月，验证 isOpeningProvider 优先：month/paytype 都必须落「期初」
                "月份", "202601", "仓管", "王五", "数量", "2", "单价", "10",
                "产品编码", "P001"));

        assertEquals(1, support.writeInports(rows, Map.of("期初", 11), Map.of("P001", 21)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Inport>> cap = ArgumentCaptor.forClass(List.class);
        verify(inportService).saveBatch(cap.capture(), anyInt());
        Inport in = cap.getValue().get(0);
        // 口径必须与 InportServiceImpl.saveInternal 一致：month 与 paytype 同时落「期初」，
        // 否则报表期初行归零、期初金额被并入首个自然月（v1.8.56/v1.8.77 两次修复的核心）。
        assertEquals("期初", in.getMonth());
        assertEquals(com.sunlee.sys.common.PayTypeConst.OPENING, in.getPaytype());
    }

    @Test
    @DisplayName("T-07 v1.8.77 普通供应商行 paytype 不被误标期初（防止过度修复）")
    void normalInportRowDoesNotSetPaytype() {
        when(parseSupport.bizNo(anyMap(), anyString(), anyString())).thenReturn("RK-NORMAL-001");
        List<Map<String, Object>> rows = List.of(row(
                "入库单号", "RK-NORMAL-001", "入库日期", "2026-02-02", "供应商", "甲供应商",
                "月份", "202602", "仓管", "王五", "数量", "3", "单价", "1.25",
                "产品编码", "P001"));

        assertEquals(1, support.writeInports(rows, Map.of("甲供应商", 11), Map.of("P001", 21)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Inport>> cap = ArgumentCaptor.forClass(List.class);
        verify(inportService).saveBatch(cap.capture(), anyInt());
        Inport in = cap.getValue().get(0);
        assertEquals("202602", in.getMonth());
        assertNull(in.getPaytype(), "普通行不应被误标为期初，否则期初金额虚高、月度汇总被少计");
    }

    @Test
    @DisplayName("T-05 writeSales 部门写入 customerid、deptid 保持 null（覆盖导入语义）")
    void salesDeptSemantics() {
        when(parseSupport.bizNo(anyMap(), anyString(), anyString())).thenReturn("CK001");
        List<Map<String, Object>> rows = List.of(row(
                "出库单号", "CK001", "出库日期", "2026-01-03", "车间部门", "一车间",
                "月份", "202601", "仓管", "赵六", "数量", "2", "单价", "3",
                "产品编码", "P001"));

        assertEquals(1, support.writeSales(rows, Map.of("一车间", 31), Map.of("P001", 21)));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Outbound>> cap = ArgumentCaptor.forClass(List.class);
        verify(outboundService).saveBatch(cap.capture(), anyInt());
        Outbound o = cap.getValue().get(0);
        assertEquals(Integer.valueOf(31), o.getCustomerid());
        assertNull(o.getDeptid());
        assertEquals(Integer.valueOf(21), o.getGoodsid());
        assertEquals("CK001", o.getId());
        assertEquals(Integer.valueOf(0), o.getIsdelete());
    }
}
