package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.mapper.ProviderMapper;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 / T-02：补 {@code ProviderServiceImpl.deleteProviderById} 级联删除守卫单测。
 *
 * <p>该方法有五层守卫（幽灵删除 / 单据引用 / 有库存商品 / 部门非零结存 / 明细引用），
 * 历史上曾因「供应商无商品 + 有入库单」物理删单据导致账实脱节（红线 7）。
 * 本类用 Mockito 零 DB 逐层验证「该拦的拦住、该删的删掉、顺序不变」。
 */
@DisplayName("T-02 供应商删除五层守卫")
class ProviderServiceImplV1853Test {

    private static final int PID = 990001;
    private static final int GOODS_ID = 990002;

    private static Map<String, Object> noReferences() {
        Map<String, Object> m = new HashMap<>();
        m.put("transferItems", 0L);
        m.put("stocktakingItems", 0L);
        m.put("requisitionItems", 0L);
        return m;
    }

    private static Goods goods(String name, String number) {
        Goods g = new Goods();
        g.setId(GOODS_ID);
        g.setGoodsname(name);
        g.setNumber(new BigDecimal(number));
        return g;
    }

    /**
     * 红线 66：纯单测没有 Spring/MyBatis 上下文，{@code ServiceImpl.removeById} 内部
     * {@code TableInfoHelper} 返回 null 会 NPE（框架元数据未初始化，非产品缺陷）。
     * 该类有 3 个 removeById 重载且互相委派，spy 桩会落错层；改用测试子类覆写
     * 单参版本并记录调用，五层守卫、级联顺序、Mapper 交互仍全部走真实代码。
     */
    private static class TestableProviderService extends ProviderServiceImpl {
        int removeCalls;
        Object lastRemovedId;

        @Override
        public boolean removeById(java.io.Serializable id) {
            removeCalls++;
            lastRemovedId = id;
            return true;
        }
    }

    private static class Fixture {
        final ProviderMapper pm = mock(ProviderMapper.class);
        final GoodsMapper gm = mock(GoodsMapper.class);
        final TestableProviderService service = new TestableProviderService();

        Fixture() {
            ReflectionTestUtils.setField(service, "baseMapper", pm);
            ReflectionTestUtils.setField(service, "goodsMapper", gm);
            doReturn(new Provider()).when(pm).selectById(any());
            when(pm.countInportByProviderId(any())).thenReturn(0L);
            when(pm.countOutportByProviderId(any())).thenReturn(0L);
            when(gm.selectList(any())).thenReturn(List.of());
            when(gm.countNonZeroStockByProviderId(any())).thenReturn(0L);
            when(gm.countGoodsReferencesByProviderId(any())).thenReturn(noReferences());
        }
    }

    // ── 基础闸门 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ T-02-P01 id 为空 / 供应商不存在均拒绝，且幽灵删除不得假成功")
    void missingProviderRejected() {
        Fixture f1 = new Fixture();
        assertThrows(BusinessException.class, () -> f1.service.deleteProviderById(null));
        verifyNoInteractions(f1.pm, f1.gm);

        Fixture f2 = new Fixture();
        doReturn(null).when(f2.pm).selectById(any());
        assertTrue(assertThrows(BusinessException.class,
                () -> f2.service.deleteProviderById(PID))
                .getMessage().contains("不存在或已被删除"));
        verify(f2.gm, never()).selectList(any());
    }

    // ── 五层守卫 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ T-02-P02 存在入库单时拒绝（红线 7：单据是凭证）")
    void inportReferenceBlocks() {
        Fixture f = new Fixture();
        when(f.pm.countInportByProviderId(PID)).thenReturn(2L);
        assertTrue(assertThrows(BusinessException.class,
                () -> f.service.deleteProviderById(PID))
                .getMessage().contains("入库单 2 条"));
        verify(f.gm, never()).selectList(any());
        verify(f.pm, never()).deleteGoodsByProviderId(any());
    }

    @Test
    @DisplayName("T-02-P03 存在退货单时拒绝")
    void outportReferenceBlocks() {
        Fixture f = new Fixture();
        when(f.pm.countOutportByProviderId(PID)).thenReturn(3L);
        assertTrue(assertThrows(BusinessException.class,
                () -> f.service.deleteProviderById(PID))
                .getMessage().contains("退货单 3 条"));
        verify(f.gm, never()).selectList(any());
    }

    @Test
    @DisplayName("★ T-02-P04 有库存商品时拒绝，提示含商品名与数量")
    void stockedGoodsBlocks() {
        Fixture f = new Fixture();
        when(f.gm.selectList(any())).thenReturn(List.of(goods("轴承", "5")));
        String msg = assertThrows(BusinessException.class,
                () -> f.service.deleteProviderById(PID)).getMessage();
        assertTrue(msg.contains("有库存的商品"), msg);
        assertTrue(msg.contains("轴承(5)"), msg);
        verify(f.pm, never()).deleteGoodsByProviderId(any());
    }

    @Test
    @DisplayName("★ T-02-P05 部门级非零结存单独拦截（公司总量为 0 也不放行）")
    void nonZeroDeptStockBlocks() {
        Fixture f = new Fixture();
        when(f.gm.selectList(any())).thenReturn(List.of(goods("轴承", "0")));
        when(f.gm.countNonZeroStockByProviderId(PID)).thenReturn(2L);
        assertTrue(assertThrows(BusinessException.class,
                () -> f.service.deleteProviderById(PID))
                .getMessage().contains("非零部门结存（2 行）"));
    }

    @Test
    @DisplayName("★ T-02-P06 调拨/盘点/领料明细引用分别拦截")
    void itemReferencesBlock() {
        String[] keys = {"transferItems", "stocktakingItems", "requisitionItems"};
        String[] words = {"调拨明细", "盘点明细", "领料明细"};
        for (int i = 0; i < keys.length; i++) {
            Fixture f = new Fixture();
            when(f.gm.selectList(any())).thenReturn(List.of(goods("轴承", "0")));
            Map<String, Object> refs = noReferences();
            refs.put(keys[i], 4L);
            when(f.gm.countGoodsReferencesByProviderId(PID)).thenReturn(refs);
            String msg = assertThrows(BusinessException.class,
                    () -> f.service.deleteProviderById(PID)).getMessage();
            assertTrue(msg.contains(words[i] + " 4 条"), msg);
        }
    }

    // ── 成功路径 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ T-02-P07 无商品供应商：只删自身，不触碰商品与销售记录")
    void noGoodsDeletesOnlyProvider() {
        Fixture f = new Fixture();
        f.service.deleteProviderById(PID);
        assertEquals(1, f.service.removeCalls);
        assertEquals(PID, f.service.lastRemovedId);
        verify(f.gm, never()).deleteSaleByGoodsIds(any());
        verify(f.gm, never()).deleteSaleBackByGoodsIds(any());
        verify(f.pm, never()).deleteGoodsByProviderId(any());
    }

    @Test
    @DisplayName("★ T-02-P08 零库存且无引用：按既有顺序级联，且绝不物理删单据")
    void cleanGoodsCascadeInOrder() {
        Fixture f = new Fixture();
        when(f.gm.selectList(any())).thenReturn(List.of(goods("轴承", "0")));
        f.service.deleteProviderById(PID);

        InOrder order = inOrder(f.pm, f.gm);
        order.verify(f.pm).countInportByProviderId(PID);
        order.verify(f.pm).countOutportByProviderId(PID);
        order.verify(f.gm).selectList(any());
        order.verify(f.gm).countNonZeroStockByProviderId(PID);
        order.verify(f.gm).countGoodsReferencesByProviderId(PID);
        order.verify(f.gm).deleteSaleByGoodsIds(List.of(GOODS_ID));
        order.verify(f.gm).deleteSaleBackByGoodsIds(List.of(GOODS_ID));
        order.verify(f.pm).deleteGoodsByProviderId(PID);
        // removeById 是最后一步，由测试子类记录（见 TestableProviderService 说明）
        assertEquals(1, f.service.removeCalls);
        assertEquals(PID, f.service.lastRemovedId);
    }

    @Test
    @DisplayName("★ T-02-P09 引用计数为 null 时按 0 处理，不得 NPE 令接口 500")
    void nullReferenceCountsAreZero() {
        Fixture f = new Fixture();
        when(f.gm.selectList(any())).thenReturn(List.of(goods("轴承", "0")));
        when(f.gm.countGoodsReferencesByProviderId(PID)).thenReturn(new HashMap<>());
        f.service.deleteProviderById(PID);
        verify(f.pm).deleteGoodsByProviderId(PID);
    }

    @Test
    @DisplayName("★ T-02-P10 静态门禁：源码不得保留物理删除入库/退货单的调用")
    void noPhysicalDocumentDeletion() throws Exception {
        String src = java.nio.file.Files.readString(
                java.nio.file.Paths.get("src/main/java/com/sunlee/bus/service/impl/ProviderServiceImpl.java"),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(!src.contains("deleteInportByProviderId("), "不得物理删除入库单");
        assertTrue(!src.contains("deleteOutportByProviderId("), "不得物理删除退货单");
        assertTrue(src.contains("单据是账务凭证"), "红线 7 的说明注释必须保留");
    }
}
