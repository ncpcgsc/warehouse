package com.sunlee.bus.support;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.mapper.DashboardMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.sys.common.DataGridView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DAT-01（v1.8.51 / 批次 4）：首页「最近操作」由 4 次查询收敛为 1 条 UNION ALL 后，
 * 锁死「只查一次、响应键名/顺序/类型不变、混合大小写列标签不静默取空」四件事。
 *
 * <p>纯逻辑测试，不加载 Spring、不连数据库、不写任何数据。
 */
@DisplayName("DAT-01 最近操作：UNION ALL 单查询接线与响应口径")
class GoodsStatsSupportRecentOpsDat01Test {

    private IGoodsService goodsService;
    private IInportService inportService;
    private IOutboundService outboundService;
    private DashboardMapper dashboardMapper;
    private GoodsStatsSupport support;

    @BeforeEach
    void setUp() {
        goodsService = mock(IGoodsService.class);
        inportService = mock(IInportService.class);
        outboundService = mock(IOutboundService.class);
        dashboardMapper = mock(DashboardMapper.class);
        support = new GoodsStatsSupport(goodsService, inportService, outboundService, dashboardMapper,
                java.time.Clock.systemDefaultZone());
    }

    private static Map<String, Object> row(String type, String tag, Object goodsId, Object number,
                                           Object time, Object person) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opType", type);
        m.put("typeTag", tag);
        m.put("goodsid", goodsId);
        m.put("number", number);
        m.put("opTime", time);
        m.put("operateperson", person);
        return m;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> data(DataGridView view) {
        return (List<Map<String, Object>>) view.getData();
    }

    @Test
    @DisplayName("DAT-01-01 只调用 Mapper 一次，原 4 个 Service 查询全部不再发生")
    void singleQueryNoLegacyServiceCalls() {
        when(dashboardMapper.listRecentOperations()).thenReturn(Collections.emptyList());

        support.buildRecentOperations();

        verify(dashboardMapper, times(1)).listRecentOperations();
        verifyNoInteractions(inportService, outboundService);
    }

    @Test
    @DisplayName("DAT-01-02 响应键名 / 类型 / 商品名回填与旧实现一致")
    void responseShapePreserved() {
        Timestamp t1 = Timestamp.valueOf("2026-10-11 21:04:30");
        Map<String, Object> r1 = row("进货", "success", 3395, new BigDecimal("7.0000"), t1, "超级管理员");
        Map<String, Object> r2 = row("出库", "primary", 952, 3.5d, t1, "张三");
        when(dashboardMapper.listRecentOperations()).thenReturn(Arrays.asList(r1, r2));

        Goods g = new Goods();
        g.setId(3395);
        g.setGoodsname("六角螺栓");
        doReturn(Collections.singletonList(g)).when(goodsService).listByIds(any());

        DataGridView view = support.buildRecentOperations();
        assertEquals(2L, view.getCount());
        List<Map<String, Object>> ops = data(view);

        Map<String, Object> first = ops.get(0);
        assertEquals(Arrays.asList("type", "typeTag", "goodsname", "number", "time", "operateperson"),
                new ArrayList<>(first.keySet()), "键名与顺序必须与前端 useDashboard 消费口径一致");
        assertEquals("进货", first.get("type"));
        assertEquals("success", first.get("typeTag"));
        assertEquals("六角螺栓", first.get("goodsname"));
        assertEquals(new BigDecimal("7.0000"), first.get("number"));
        assertEquals(t1, first.get("time"));
        assertEquals("超级管理员", first.get("operateperson"));

        assertEquals("未知商品", ops.get(1).get("goodsname"), "主数据查不到的商品沿用旧实现兜底文案");
        assertInstanceOf(BigDecimal.class, ops.get(1).get("number"),
                "Double 型数量必须经 SqlRowReader.decimal 收敛为 BigDecimal，避免类型漂移");
        assertEquals(new BigDecimal("3.5"), ops.get(1).get("number"));
    }

    @Test
    @DisplayName("DAT-01-03 列标签大小写漂移不得静默取空（SqlRowReader 兜底）")
    void mixedCaseLabels() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("OPTYPE", "进货退货");
        r.put("TYPETAG", "warning");
        r.put("GoodsId", "3084");
        r.put("NUMBER", "12.5000");
        r.put("optime", Timestamp.valueOf("2026-10-10 08:00:00"));
        r.put("OPERATEPERSON", "李四");
        when(dashboardMapper.listRecentOperations()).thenReturn(Collections.singletonList(r));
        doReturn(Collections.emptyList()).when(goodsService).listByIds(any());

        Map<String, Object> op = data(support.buildRecentOperations()).get(0);
        assertEquals("进货退货", op.get("type"));
        assertEquals("warning", op.get("typeTag"));
        assertEquals(new BigDecimal("12.5000"), op.get("number"));
        assertEquals("李四", op.get("operateperson"));
        assertTrue(op.get("time") instanceof java.util.Date);
    }

    @Test
    @DisplayName("DAT-01-04 驱动返回的 goodsid 为 Long / 字符串时仍能批量回填商品名")
    void goodsIdTypeCoercion() {
        Map<String, Object> r1 = row("进货", "success", 3395L, BigDecimal.ONE, null, null);
        Map<String, Object> r2 = row("出库", "primary", "3395", BigDecimal.TEN, null, null);
        when(dashboardMapper.listRecentOperations()).thenReturn(Arrays.asList(r1, r2));

        Goods g = new Goods();
        g.setId(3395);
        g.setGoodsname("轴承");
        doReturn(Collections.singletonList(g)).when(goodsService).listByIds(any());

        List<Map<String, Object>> ops = data(support.buildRecentOperations());
        assertEquals("轴承", ops.get(0).get("goodsname"));
        assertEquals("轴承", ops.get(1).get("goodsname"));
    }

    @Test
    @DisplayName("DAT-01-05 空 / null 结果集返回 count=0，且不触发商品名查询")
    void emptyAndNullResults() {
        when(dashboardMapper.listRecentOperations()).thenReturn(Collections.emptyList());
        DataGridView empty = support.buildRecentOperations();
        assertEquals(0L, empty.getCount());
        assertTrue(data(empty).isEmpty());
        verifyNoInteractions(goodsService);

        when(dashboardMapper.listRecentOperations()).thenReturn(null);
        DataGridView nil = support.buildRecentOperations();
        assertEquals(0L, nil.getCount());
        assertTrue(data(nil).isEmpty());
    }

    @Test
    @DisplayName("DAT-01-06 排序由 SQL 负责，Java 保持数据库返回顺序不再二次排序")
    void sqlOrderPreserved() {
        Timestamp older = Timestamp.valueOf("2026-01-01 00:00:00");
        Timestamp newer = Timestamp.valueOf("2026-10-11 00:00:00");
        when(dashboardMapper.listRecentOperations()).thenReturn(Arrays.asList(
                row("出库", "primary", 1, BigDecimal.ONE, newer, "甲"),
                row("进货", "success", 2, BigDecimal.TEN, older, "乙")));
        doReturn(Collections.emptyList()).when(goodsService).listByIds(any());

        List<Map<String, Object>> ops = data(support.buildRecentOperations());
        assertEquals("出库", ops.get(0).get("type"));
        assertEquals("进货", ops.get(1).get("type"));
        assertEquals(newer, ops.get(0).get("time"));
        assertEquals(older, ops.get(1).get("time"));
    }

    @Test
    @DisplayName("DAT-01-08 裸 SQL 的 LocalDateTime 归一为 Date，原始 API 时间格式不漂移")
    void localDateTimeNormalizedToLegacyDate() {
        LocalDateTime ldt = LocalDateTime.of(2026, 10, 11, 21, 4, 30);
        when(dashboardMapper.listRecentOperations()).thenReturn(Collections.singletonList(
                row("进货", "success", 1, BigDecimal.ONE, ldt, "甲")));
        doReturn(Collections.emptyList()).when(goodsService).listByIds(any());

        Object time = data(support.buildRecentOperations()).get(0).get("time");
        assertInstanceOf(java.util.Date.class, time,
                "LocalDateTime 必须转成 Date/Timestamp，否则 Jackson 会输出带 T 的 ISO 串，与旧接口不一致");
        assertEquals(Timestamp.valueOf(ldt), time);
    }

    @Test
    @DisplayName("DAT-01-07 number 为 null / 空串 / 非法串时收敛为 0，不抛异常")
    void nullSafeNumber() {
        when(dashboardMapper.listRecentOperations()).thenReturn(Arrays.asList(
                row("进货", "success", 1, null, null, null),
                row("出库", "primary", 2, "", null, null),
                row("退供", "warning", 3, "not-a-number", null, null)));
        doReturn(Collections.emptyList()).when(goodsService).listByIds(any());

        List<Map<String, Object>> ops = data(support.buildRecentOperations());
        for (Map<String, Object> op : ops) {
            assertEquals(BigDecimal.ZERO, op.get("number"));
            assertNull(op.get("time"));
            assertNull(op.get("operateperson"));
        }
    }
}
