package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.vo.InportBatchVo;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 · 批次 3 / D-04：批量入库供应商「循环外预查」的行为断言。
 *
 * <p>用 Mockito spy 桩掉 {@code saveInternal} / {@code purgeByMonths}，
 * 只观察「供应商 getById 被调用几次」——真实 DB 只能看到最终数据，无法断言查询次数。
 * 与既有 {@code InportServiceImplSaveQueryTest}（单行 1 次）互为补充：本类守护批量路径。
 */
@DisplayName("v1.8.53 / D-04：批量入库供应商预查")
class InportProviderPrefetchV1853Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path SERVICE =
            MAIN_JAVA.resolve("com/sunlee/bus/service/impl/InportServiceImpl.java");

    private IProviderService providerService;
    private InportServiceImpl svc;
    private Provider p777;
    private Provider p888;

    @BeforeEach
    void setUp() throws Exception {
        InportServiceImpl raw = new InportServiceImpl();
        providerService = mock(IProviderService.class);
        p777 = provider(777);
        p888 = provider(888);
        when(providerService.getById(777)).thenReturn(p777);
        when(providerService.getById(888)).thenReturn(p888);
        Field f = InportServiceImpl.class.getDeclaredField("providerService");
        f.setAccessible(true);
        f.set(raw, providerService);

        svc = spy(raw);
        // 桩掉落库路径：本类只验证「供应商解析次数」，不碰真实 DB 与库存
        doReturn(true).when(svc).saveInternal(any(Inport.class), any());
        doReturn(0).when(svc).purgeByMonths(any());
    }

    private static Provider provider(int id) {
        Provider p = new Provider();
        p.setId(id);
        p.setProvidername("测试供应商-" + id);
        return p;
    }

    private static InportBatchVo batchVo(int providerId, int rows) {
        InportBatchVo vo = new InportBatchVo();
        vo.setProviderid(providerId);
        List<InportBatchVo.Item> items = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            InportBatchVo.Item item = new InportBatchVo.Item();
            item.setGoodsid(100 + i);
            item.setNumber(BigDecimal.ONE);
            items.add(item);
        }
        vo.setItems(items);
        return vo;
    }

    private static Inport row(int goodsId, int providerId) {
        Inport r = new Inport();
        r.setId("RK-TEST-" + goodsId);
        r.setGoodsid(goodsId);
        r.setProviderid(providerId);
        r.setNumber(BigDecimal.ONE);
        r.setMonth("199901");
        return r;
    }

    @Test
    @DisplayName("T-D04-01 单条 save 仍只解析一次供应商，并委派给 saveInternal")
    void singleSaveStillResolvesOnce() {
        assertTrue(svc.save(row(1, 777)));
        verify(providerService, times(1)).getById(777);
        verify(svc, times(1)).saveInternal(any(Inport.class), eq(p777));
    }

    @Test
    @DisplayName("T-D04-02 无供应商时不查库，null 透传给 saveInternal")
    void nullProviderDoesNotQuery() {
        Inport r = row(2, 0);
        r.setProviderid(null);
        assertTrue(svc.save(r));
        verify(providerService, never()).getById(any());
        verify(svc, times(1)).saveInternal(any(Inport.class), isNull());
    }

    @Test
    @DisplayName("★ T-D04-03 多商品批量 3 行：供应商只查 1 次（原实现 4 次）")
    void batchResolvesProviderExactlyOnce() {
        String batchNo = svc.saveMultiGoodsBatch(batchVo(777, 3), "tester");
        assertTrue(batchNo != null && !batchNo.isEmpty());
        verify(providerService, times(1)).getById(777);
        verify(svc, times(3)).saveInternal(any(Inport.class), eq(p777));
    }

    @Test
    @DisplayName("T-D04-04 供应商不存在时整单拒绝，且不落任何行")
    void missingProviderRejectsWholeBatch() {
        when(providerService.getById(999)).thenReturn(null);
        BusinessException e = assertThrows(BusinessException.class,
                () -> svc.saveMultiGoodsBatch(batchVo(999, 3), "tester"));
        assertEquals("供应商不存在", e.getMessage());
        verify(svc, never()).saveInternal(any(Inport.class), any());
    }

    @Test
    @DisplayName("★ T-D04-05 按月份替换导入：按供应商去重解析（3 行 2 个供应商 = 2 次）")
    void importReplaceCachesPerProvider() {
        List<Inport> rows = List.of(row(1, 777), row(2, 888), row(3, 777));
        assertEquals(0, svc.importReplaceByMonths(rows));
        verify(providerService, times(1)).getById(777);
        verify(providerService, times(1)).getById(888);
        verify(svc, times(3)).saveInternal(any(Inport.class), any());
        verify(svc, times(2)).saveInternal(any(Inport.class), eq(p777));
    }

    @Test
    @DisplayName("T-D04-06 静态门禁：批量循环不再逐行 save，导入路径有供应商缓存")
    void batchLoopsUseInternalOverload() throws IOException {
        String code = code(SERVICE);
        assertTrue(code.contains("boolean saveInternal(Inport entity,"));
        assertTrue(code.contains("saveInternal(inport, provider)"));
        assertTrue(code.contains("providerCache.computeIfAbsent(pid, this::resolveProvider)"));
        assertTrue(code.contains("private com.sunlee.bus.entity.Provider resolveProvider("));
        // 活性锚点：其它地方仍有合法的 save(...) 调用/声明，证明扫描器不是空转
        assertTrue(code.contains("public boolean save(Inport entity)"));
        assertTrue(code.contains("updateById(entity)"));
    }

    @Test
    @DisplayName("★ 活性反证：旧形态（循环内逐行 save）能被检测算子识别")
    void oldFormDetectorIsAlive() throws IOException {
        String old = "for (int idx : lockOrder) { save(inport); }";
        assertTrue(old.contains("save(inport)"));
        // 源码注释里保留了「原实现 N 行 = N+1 次」等历史说明，剥离注释后才能判定
        assertTrue(!code(SERVICE).contains("save(inport)"));
        assertTrue(Files.readString(SERVICE, StandardCharsets.UTF_8).contains("N+1"),
                "未剥离的原文里确有历史说明，证明剥离步骤不是摆设");
    }

    private static String code(Path p) throws IOException {
        String t = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
        t = t.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }
}
