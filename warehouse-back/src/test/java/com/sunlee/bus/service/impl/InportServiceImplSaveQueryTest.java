package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.mapper.InportMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IProviderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.Date;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 批次 2（性能 H2）回归：{@code InportServiceImpl.save} 必须<b>只查一次</b>供应商。
 *
 * <p><b>背景</b>：v1.8.45 及以前，同一行入库单会查询同一供应商两次——
 * ① 存在性校验 {@code providerService.getById(providerid)}；
 * ② {@code resolveProviderName(providerid)} 内再查一次（供「期初」判定）。
 * 而 {@code Provider} <b>没有</b>缓存切面（{@code BusinessCacheAspect} 只覆盖 Customer / Goods），
 * 所以这两次都是真实数据库往返。按月份导入逐行 {@code save} 时（skill 明确要求保持逐行、
 * 不可合批，因每行必须过 {@code adjustStock} 的并发守卫），千行导入会平白多出约 1000 次查询。
 *
 * <p><b>修复</b>：校验与期初判定复用同一次查询结果，并删除已无调用方的
 * {@code resolveProviderName} 私有方法。
 *
 * <p><b>为何用 Mockito 而非 {@code @SpringBootTest}</b>：「查询次数」是行为断言，
 * 真实数据库只能观察到最终数据、无法断言「查了几次」；Mockito 可直接 verify 调用次数，
 * 且不需要 DB、毫秒级完成。
 *
 * @author sunlee
 */
@DisplayName("InportServiceImpl.save 供应商查询次数回归 (批次2 H2)")
class InportServiceImplSaveQueryTest {

    private InportServiceImpl inportService;
    private IGoodsService goodsService;
    private IProviderService providerService;

    private static final int GOODS_ID = 4242;
    private static final int PROVIDER_ID = 777;

    @BeforeEach
    void setUp() throws Exception {
        inportService = new InportServiceImpl();
        goodsService = mock(IGoodsService.class);
        providerService = mock(IProviderService.class);

        // mock baseMapper：ServiceImpl.save 最终走 baseMapper.insert，返回 1 表示插入成功
        InportMapper baseMapper = mock(InportMapper.class);
        when(baseMapper.insert(any(Inport.class))).thenReturn(1);

        inject("goodsService", goodsService);
        inject("providerService", providerService);
        // baseMapper 声明在父类 ServiceImpl 中
        Field f = inportService.getClass().getSuperclass().getDeclaredField("baseMapper");
        f.setAccessible(true);
        f.set(inportService, baseMapper);

        // 夹具：商品存在
        Goods goods = new Goods();
        goods.setId(GOODS_ID);
        when(goodsService.getById(anyInt())).thenReturn(goods);
        // 夹具：供应商存在且为普通供应商（非「期初」，避免落入期初分支）
        Provider provider = new Provider();
        provider.setId(PROVIDER_ID);
        provider.setProvidername("测试供应商");
        when(providerService.getById(anyInt())).thenReturn(provider);
    }

    private void inject(String field, Object value) throws Exception {
        Field f = InportServiceImpl.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(inportService, value);
    }

    private Inport newInport(int providerId) {
        Inport e = new Inport();
        e.setId("RK-TEST-0001");          // 显式给 id，避免走 BusNoGenerator 依赖系统时钟
        e.setGoodsid(GOODS_ID);
        e.setProviderid(providerId);
        e.setNumber(new BigDecimal("5"));
        e.setInportprice(new BigDecimal("1.5"));
        e.setInporttime(new Date());
        e.setMonth("202610");
        return e;
    }

    @Test
    @DisplayName("T-H2-01 单行 save 只查一次供应商（原实现查两次）")
    void save_queriesProviderExactlyOnce() {
        inportService.save(newInport(PROVIDER_ID));

        // 核心断言：同一供应商只被查询 1 次
        verify(providerService, times(1)).getById(PROVIDER_ID);
    }

    @Test
    @DisplayName("T-H2-02 未指定供应商时不查询供应商（providerid 为空短路）")
    void save_withNullProvider_doesNotQueryProvider() {
        inportService.save(newInportNullProvider());

        verify(providerService, times(0)).getById(any());
    }

    @Test
    @DisplayName("T-H2-03 商品存在性校验仍生效（每次 save 查一次商品）")
    void save_stillValidatesGoods() {
        inportService.save(newInport(PROVIDER_ID));

        verify(goodsService, times(1)).getById(GOODS_ID);
    }

    private Inport newInportNullProvider() {
        Inport e = newInport(PROVIDER_ID);
        e.setProviderid(null);
        return e;
    }
}
