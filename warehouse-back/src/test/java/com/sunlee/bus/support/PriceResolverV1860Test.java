package com.sunlee.bus.support;

import com.sunlee.bus.service.IGoodsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * v1.8.60 / PRICE-01：默认单价唯一解析入口的行为与「口径不再漂移」门禁。
 *
 * <p><b>背景</b>：v1.8.58 只把批量出库页面/改单的默认价改成加权平均入库价，另有 4 处仍直接
 * 回落商品档案价字段。现场该字段全为 NULL，导致领料确认生成的出库单单价退化为 0、
 * Excel 出库导入单价为空、现有库存报表金额列恒为 0，且与出库页面口径不一致。
 *
 * <p><b>本测试分两类</b>：
 * <ol>
 *   <li>行为单测（Mockito）：去重/过滤 null/空入参不触库/兜底语义；</li>
 *   <li>结构门禁（读源码文本）：4 个历史漂移点<b>不得再出现档案价直读</b>，
 *       且批量路径必须走 {@code resolveMap} 一次（不得逐行 {@code resolveOrNull} 造成 N+1）。</li>
 * </ol>
 */
@DisplayName("v1.8.60 默认单价统一解析（PriceResolver）")
class PriceResolverV1860Test {

    // ---------------- 行为单测 ----------------

    @Test
    @DisplayName("PR-01 空/全 null 入参不触发任何查询")
    void emptyInputDoesNotHitDb() {
        IGoodsService goodsService = mock(IGoodsService.class);
        PriceResolver resolver = new PriceResolver(goodsService);

        assertTrue(resolver.resolveMap(null).isEmpty(), "null 入参应返回空 Map");
        assertTrue(resolver.resolveMap(List.of()).isEmpty(), "空集合应返回空 Map");
        assertTrue(resolver.resolveMap(Arrays.asList(null, null)).isEmpty(), "全 null 应返回空 Map");
        assertNull(resolver.resolveOrNull(null), "null goodsId 应返回 null");

        verifyNoInteractions(goodsService);
    }

    @Test
    @DisplayName("PR-02 去重 + 过滤 null 后整批只查一次，且保持首次出现顺序")
    void dedupesAndQueriesOnce() {
        IGoodsService goodsService = mock(IGoodsService.class);
        Map<Integer, BigDecimal> expected = Map.of(101, new BigDecimal("16.250000"));
        when(goodsService.weightedAvgInportPriceMap(anyList())).thenReturn(expected);

        PriceResolver resolver = new PriceResolver(goodsService);
        List<Integer> in = Arrays.asList(101, null, 102, 101, 102);
        Map<Integer, BigDecimal> out = resolver.resolveMap(in);

        assertSame(expected, out, "应原样返回底层结果（薄委派，不做二次加工）");
        verify(goodsService, times(1)).weightedAvgInportPriceMap(
                org.mockito.ArgumentMatchers.argThat((List<Integer> ids) ->
                        ids.size() == 2 && ids.get(0) == 101 && ids.get(1) == 102));
    }

    @Test
    @DisplayName("PR-03 单个解析：无价返回 null（fail-closed），有价原样返回")
    void singleResolveIsFailClosed() {
        IGoodsService goodsService = mock(IGoodsService.class);
        when(goodsService.weightedAvgInportPriceMap(anyList()))
                .thenReturn(Map.of(7, new BigDecimal("3.500000")));

        PriceResolver resolver = new PriceResolver(goodsService);
        assertEquals(0, new BigDecimal("3.500000").compareTo(resolver.resolveOrNull(7)));
        // 8 不在底层结果中 → 必须为 null，不得兜底成 0
        assertNull(resolver.resolveOrNull(8), "无任何价格来源时必须返回 null（fail-closed）");
    }

    @Test
    @DisplayName("PR-04 兜底语义：缺省时才用 fallback，有价时不得被 fallback 覆盖")
    void resolveOrDefaultOnlyFallsBackWhenMissing() {
        IGoodsService goodsService = mock(IGoodsService.class);
        when(goodsService.weightedAvgInportPriceMap(anyList()))
                .thenReturn(Map.of(7, new BigDecimal("3.500000")));

        PriceResolver resolver = new PriceResolver(goodsService);
        assertEquals(0, new BigDecimal("3.500000")
                        .compareTo(resolver.resolveOrDefault(7, BigDecimal.ZERO)),
                "有价时必须用真实价格，不得被 fallback 覆盖");
        assertEquals(0, BigDecimal.ZERO
                        .compareTo(resolver.resolveOrDefault(8, BigDecimal.ZERO)),
                "无价时才回落 fallback");
        assertNull(resolver.resolveOrDefault(9, null), "fallback 为 null 时应返回 null");
    }

    // ---------------- 结构门禁 ----------------

    private static Path mainJava() {
        Path cur = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++) {
            Path p = cur.resolve("src/main/java/com/sunlee/bus");
            if (Files.isDirectory(p)) {
                return p;
            }
            cur = cur.getParent();
        }
        fail("未定位到 src/main/java/com/sunlee/bus，user.dir=" + System.getProperty("user.dir"));
        return null;
    }

    private static String read(Path p) {
        assertTrue(Files.isRegularFile(p), "文件不存在：" + p);
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(p);
        } catch (IOException e) {
            throw new IllegalStateException("读取失败：" + p, e);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException notUtf8) {
            return new String(bytes, java.nio.charset.Charset.forName("GBK"));
        }
    }

    private static int count(String src, String needle) {
        int n = 0;
        int i = src.indexOf(needle);
        while (i >= 0) {
            n++;
            i = src.indexOf(needle, i + needle.length());
        }
        return n;
    }

    @Test
    @DisplayName("PR-05 四个历史漂移点不得再直读商品档案价字段")
    void legacyArchivePriceReadsAreGone() {
        Path base = mainJava();
        String requisition = read(base.resolve("service/impl/RequisitionServiceImpl.java"));
        String importSupport = read(base.resolve("support/OutboundImportSupport.java"));
        String report = read(base.resolve("support/ReportQuerySupport.java"));
        String outbound = read(base.resolve("service/impl/OutboundServiceImpl.java"));
        String outboundController = read(base.resolve("controller/OutboundController.java"));

        for (String[] pair : new String[][]{
                {"RequisitionServiceImpl", requisition},
                {"OutboundImportSupport", importSupport},
                {"ReportQuerySupport", report},
                {"OutboundServiceImpl", outbound},
                {"OutboundController", outboundController}}) {
            assertFalse(pair[1].contains("goods.getPrice()"),
                    pair[0] + " 仍在直读商品档案价字段（口径漂移回归）");
            assertFalse(pair[1].contains("g.getPrice()"),
                    pair[0] + " 仍在直读商品档案价字段（口径漂移回归）");
        }
    }

    @Test
    @DisplayName("PR-06 所有默认价调用点都经由 PriceResolver")
    void everyCallSiteGoesThroughResolver() {
        Path base = mainJava();
        String requisition = read(base.resolve("service/impl/RequisitionServiceImpl.java"));
        String importSupport = read(base.resolve("support/OutboundImportSupport.java"));
        String report = read(base.resolve("support/ReportQuerySupport.java"));
        String outbound = read(base.resolve("service/impl/OutboundServiceImpl.java"));
        String outboundController = read(base.resolve("controller/OutboundController.java"));

        assertTrue(requisition.contains("priceResolver.resolveMap(gidSet)"),
                "领料保存/确认必须整批走 PriceResolver.resolveMap");
        assertTrue(importSupport.contains("priceResolver.resolveMap("),
                "出库 Excel 导入必须整批走 PriceResolver.resolveMap");
        assertTrue(report.contains("priceResolver.resolveMap("),
                "现有库存报表必须整批走 PriceResolver.resolveMap");
        assertTrue(outbound.contains("priceResolver.resolveMap(goodsIds)"),
                "批量出库必须走 PriceResolver.resolveMap");
        assertTrue(outboundController.contains("priceResolver.resolveOrNull(goodsId)"),
                "单条出库/改单必须走 PriceResolver.resolveOrNull");

        // 活性锚点：确认读到的确实是含 PriceResolver 注入的版本（防止整文件读空导致假通过）
        assertTrue(requisition.contains("private PriceResolver priceResolver"),
                "活性锚点缺失：RequisitionServiceImpl 未注入 PriceResolver");
    }

    @Test
    @DisplayName("PR-07 批量路径只解析一次（禁止逐行解析造成 N+1）")
    void batchPathsResolveOnce() {
        Path base = mainJava();
        String requisition = read(base.resolve("service/impl/RequisitionServiceImpl.java"));
        String importSupport = read(base.resolve("support/OutboundImportSupport.java"));
        String report = read(base.resolve("support/ReportQuerySupport.java"));

        // 领料：保存 + 确认各一次整批解析
        assertEquals(2, count(requisition, "priceResolver.resolveMap("),
                "领料应恰有 2 处整批解析（保存、确认）");
        assertEquals(0, count(requisition, "priceResolver.resolveOrNull("),
                "领料循环内不得逐行 resolveOrNull（N+1）");
        assertEquals(1, count(importSupport, "priceResolver.resolveMap("),
                "出库导入应恰有 1 处整批解析");
        assertEquals(0, count(importSupport, "priceResolver.resolveOrNull("),
                "出库导入循环内不得逐行 resolveOrNull（N+1）");
        assertEquals(1, count(report, "priceResolver.resolveMap("),
                "库存报表应恰有 1 处整批解析");
        assertEquals(0, count(report, "priceResolver.resolveOrNull("),
                "库存报表循环内不得逐行 resolveOrNull（N+1）");
    }

    @Test
    @DisplayName("PR-08 底层口径未变：加权平均入库价 → 档案价 → 不出现在结果中")
    void underlyingChainIsIntact() {
        String goods = read(mainJava().resolve("service/impl/GoodsServiceImpl.java"));
        // 底层仍是「无有效入库单回落档案价」，PriceResolver 只是薄委派
        assertTrue(goods.contains("weightedAvgInportPriceMap"), "底层批量价格方法丢失");
        assertTrue(goods.contains("listByIds(missing)"), "无入库单时的档案价回落逻辑丢失");
        assertTrue(goods.contains("selectWeightedAvgInportPrices"), "加权平均入库价 SQL 入口丢失");

        String resolver = read(mainJava().resolve("support/PriceResolver.java"));
        assertTrue(resolver.contains("goodsService.weightedAvgInportPriceMap(ids)"),
                "PriceResolver 必须委派既有批量方法，不得另起一套 SQL");
        // 活性锚点：确认读到的是本类
        assertTrue(resolver.contains("class PriceResolver"), "活性锚点缺失");
        assertEquals(0, count(resolver, "@Select"), "PriceResolver 不得自带 SQL");
    }

    @Test
    @DisplayName("PR-09 领料确认在无任何价格来源时仍不阻断（行为保持）")
    void requisitionConfirmStillDoesNotBlockWithoutPrice() {
        String requisition = read(mainJava().resolve("service/impl/RequisitionServiceImpl.java"));
        // 保留 BigDecimal.ZERO 兜底，避免「无价商品无法领料」这一可用性回归
        assertTrue(requisition.contains("resolvedPrice != null ? resolvedPrice : BigDecimal.ZERO"),
                "领料确认丢失 0 兜底：会让无价商品无法领料（可用性回归）");
        // 但绝不能静默把档案价字段当默认值
        assertFalse(requisition.contains("goods.getPrice() != null"),
                "领料确认不得回退到档案价判定");
    }

    @Test
    @DisplayName("PR-10 出库导入不改变行的取舍（只统一价格来源）")
    void importDoesNotChangeRowSelection() {
        String importSupport = read(mainJava().resolve("support/OutboundImportSupport.java"));
        // 价格缺失时不得新增「跳过该行」的分支 —— 跳过会改变库存数量账本，超出本次范围
        int idx = importSupport.indexOf("BigDecimal saleprice = r.saleprice();");
        assertTrue(idx > 0, "未找到出库价填充锚点");
        String tail = importSupport.substring(idx, Math.min(importSupport.length(), idx + 900));
        assertFalse(tail.contains("continue;"),
                "价格解析分支内不得新增 continue（会跳过整行，改变数量账本）");
        assertTrue(tail.contains("priceMap.get(goods.getId())"),
                "出库价必须取自整批预取的 priceMap");
    }

    @Test
    @DisplayName("PR-11 库存报表金额用统一口径单价，且不再依赖档案价")
    void inventoryReportUsesResolvedPrice() {
        String report = read(mainJava().resolve("support/ReportQuerySupport.java"));
        assertTrue(report.contains("BigDecimal unitPrice = priceMap.get(g.getId())"),
                "库存报表单价必须取自 priceMap");
        assertTrue(report.contains(".multiply(unitPrice != null ? unitPrice : BigDecimal.ZERO)"),
                "库存金额必须用统一口径单价计算");
    }

    /** 供 PR-02 之外的调用方复用的构造辅助（保持测试可读）。 */
    @SuppressWarnings("unused")
    private static List<Integer> listOf(Integer... ids) {
        return new ArrayList<>(Arrays.asList(ids));
    }
}
