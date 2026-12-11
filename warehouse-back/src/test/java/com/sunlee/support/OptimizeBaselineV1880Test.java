package com.sunlee.support;

import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.service.impl.GoodsServiceImpl;
import com.sunlee.bus.service.impl.TransferServiceImpl;
import com.sunlee.bus.support.ReportBuildSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.80「纯内部优化」行为基线断言（O1 / O3 / O4）。
 *
 * <p><b>基线纪律</b>：本类每条断言在「优化前」与「优化后」都<b>必须 PASS</b>。
 * 先在当前代码上跑通作为行为基线，再实施 O1–O4，重跑证明零行为漂移。
 * 只断言<b>可观测行为</b>（返回结构、文案、私有方法真实输出），不绑定实现细节。
 *
 * <p>O2（log 字段 static final）属于「优化后才成立」的结构不变量，不放入本基线类，
 * 另见 {@code OptimizeStructureV1880Test}（优化后新增，并用回退实验证明断言有效）。
 */
@DisplayName("v1.8.80 纯内部优化行为基线（优化前后都通过）")
class OptimizeBaselineV1880Test {

    // ---------------- O1：loadAllWarning 返回值不被改写 ----------------

    @Test
    @DisplayName("O1 基线：loadAllWarning 仅透传 Mapper 结果（方法体不改写集合）")
    void o1LoadAllWarningIsPassThrough() throws Exception {
        String src = readMain("com/sunlee/bus/service/impl/GoodsServiceImpl.java");
        int idx = src.indexOf("public List<Goods> loadAllWarning()");
        assertTrue(idx >= 0, "未找到 loadAllWarning 方法");
        String body = src.substring(idx, idx + 220);
        int calls = count(body, "baseMapper.loadAllWarning()");
        assertEquals(1, calls, "loadAllWarning 必须只调用一次 Mapper");
        assertTrue(!body.contains(".stream()") && !body.contains(".sort(")
                        && !body.contains(".subList(") && !body.contains(".filter("),
                "loadAllWarning 不得改写返回集合：" + body);
    }

    // ---------------- O3：validateDateRange 文案逐字一致 ----------------

    @Test
    @DisplayName("O3 基线：validateDateRange 各分支返回文案与优化前一致")
    void o3ValidateDateRangeContract() {
        assertNull(ReportBuildSupport.validateDateRange(null, null), "双空应通过");
        assertNull(ReportBuildSupport.validateDateRange("2026-01-01", null), "单端非空应通过");
        assertNull(ReportBuildSupport.validateDateRange("2026-01-01", "2026-01-31"), "合法区间应通过");
        assertEquals("日期格式不正确：2026-13-40（应为 yyyy-MM-dd，如 2026-10-06）",
                ReportBuildSupport.validateDateRange("2026-13-40", "2026-01-31"),
                "非法日期文案必须逐字一致");
        assertEquals("日期格式不正确：not-a-date（应为 yyyy-MM-dd，如 2026-10-06）",
                ReportBuildSupport.validateDateRange("2026-01-01", "not-a-date"),
                "非法结束日期文案必须逐字一致");
        assertEquals("起始日期不能晚于结束日期：2026-03-01 > 2026-02-01",
                ReportBuildSupport.validateDateRange("2026-03-01", "2026-02-01"),
                "区间反转文案必须逐字一致");
        assertNull(ReportBuildSupport.validateDateRange(" 2026-01-01 ", " 2026-01-31 "),
                "前后空格应被 trim 后通过");
    }

    // ---------------- O4：双 preload 的真实输出契约（反射调用）----------------

    @Test
    @DisplayName("O4 基线：两 preload 方法对『有结存/无结存』行的输出语义差异")
    void o4PreloadOutputsMatchBaseline() throws Exception {
        TransferServiceImpl svc = new TransferServiceImpl();
        BusStockMapper mapper = mock(BusStockMapper.class);
        // 模拟 listBalances 返回：goods 1 结存 12.5000；goods 3 有行但 number=null；goods 2 无返回行
        Map<String, Object> row = new HashMap<>();
        row.put("goodsId", 1);
        row.put("number", new BigDecimal("12.5000"));
        Map<String, Object> nullNumberRow = new HashMap<>();
        nullNumberRow.put("goodsId", 3);
        nullNumberRow.put("number", null);
        when(mapper.listBalances(any(), anyInt())).thenReturn(Arrays.asList(row, nullNumberRow));
        ReflectionTestUtils.setField(svc, "busStockMapper", mapper);

        TransferItem i1 = new TransferItem();
        i1.setGoodsid(1);
        TransferItem i2 = new TransferItem();
        i2.setGoodsid(2);
        TransferItem i3 = new TransferItem();
        i3.setGoodsid(3);
        List<TransferItem> items = Arrays.asList(i1, i2, i3);

        Method from = TransferServiceImpl.class.getDeclaredMethod(
                "preloadFromBalances", List.class, Integer.class);
        from.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> mapZero = (Map<Integer, BigDecimal>) from.invoke(svc, items, 999999);
        assertEquals(0, new BigDecimal("12.5000").compareTo(mapZero.get(1)),
                "有结存行：preloadFromBalances 应返回原精度结存");
        assertNull(mapZero.get(2), "无返回行：两个方法都不含该键（调用方按 0 处理）");
        assertNotNull(mapZero.get(3), "number=null 行：preloadFromBalances 应归一为 0（非 null）");
        assertEquals(0, BigDecimal.ZERO.compareTo(mapZero.get(3)), "number=null 行应归一为 0");

        Method nullable = TransferServiceImpl.class.getDeclaredMethod(
                "preloadBalancesNullable", List.class, Integer.class);
        nullable.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> mapNull = (Map<Integer, BigDecimal>) nullable.invoke(svc, items, 999999);
        assertEquals(0, new BigDecimal("12.5000").compareTo(mapNull.get(1)),
                "有结存行：preloadBalancesNullable 应返回结存");
        assertNull(mapNull.get(2), "无返回行：两个方法都不含该键");
        assertTrue(mapNull.containsKey(3), "number=null 行：preloadBalancesNullable 应保留该键");
        assertNull(mapNull.get(3), "number=null 行：preloadBalancesNullable 应保留 null（不得归一为 0）");
    }

    // ---------------- 工具 ----------------

    private static String readMain(String rel) throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get("src/main/java/" + rel);
        return new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static int count(String s, String sub) {
        int n = 0, i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) { n++; i += sub.length(); }
        return n;
    }
}
