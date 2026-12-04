package com.sunlee.bus.support;

import com.sunlee.bus.service.IGoodsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 备件「默认单价」唯一解析入口（v1.8.60 / PRICE-01）。
 *
 * <p><b>要解决的问题（2026-12-04 第三轮审查）</b>：v1.8.58 只把「批量出库页面 / 改单」的默认价
 * 改成了有效入库单的加权平均价，另有 4 处仍直接回落商品档案价字段。现场该字段<b>全为 NULL</b>，
 * 导致这些路径写出的单价恒为空或 0、金额列恒为 0，且与出库页面口径不一致：
 * <ul>
 *   <li>领料申请保存（明细单价留空）</li>
 *   <li>领料确认出库（生成的出库单单价退化为 0）</li>
 *   <li>出库 Excel 批量导入（单价退化为空）</li>
 *   <li>现有库存报表（金额 = 数量 × 档案价，恒为 0）</li>
 * </ul>
 *
 * <p><b>口径（与 v1.8.58 批量出库完全一致）</b>：
 * <ol>
 *   <li>有效入库单的加权平均价 {@code Σ(inportprice × number) / Σ(number)}；</li>
 *   <li>无有效入库单时回落商品档案价；</li>
 *   <li>两者皆无则<b>不出现在结果中</b>（fail-closed，由调用方决定是抛错还是兜底）。</li>
 * </ol>
 *
 * <p><b>为什么做成薄委派而不自己写 SQL</b>：底层聚合 SQL 已在
 * {@code GoodsMapper.selectWeightedAvgInportPrices} + {@code IGoodsService.weightedAvgInportPriceMap}
 * 中定型并被既有测试覆盖（{@code OutboundBatchDefaultPriceV1858Test}）。本类只负责
 * 「把各种入参形态收敛成一次批量调用」，从而消除 N+1 并让所有调用点共享同一口径。
 *
 * <p><b>线程与事务</b>：无状态；底层为只读查询，不参与调用方事务的写语义。
 */
@Component
public class PriceResolver {

    private final IGoodsService goodsService;

    @Autowired
    public PriceResolver(IGoodsService goodsService) {
        this.goodsService = goodsService;
    }

    /**
     * 批量解析默认单价。
     *
     * @param goodsIds 商品 ID 集合（允许含 null 与重复，内部去重）
     * @return goodsId → 单价；无任何价格来源的商品<b>不出现</b>在结果中。
     *         入参为空或全为 null 时返回空 Map（不触发 SQL）
     */
    public Map<Integer, BigDecimal> resolveMap(Collection<Integer> goodsIds) {
        if (goodsIds == null || goodsIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Integer> ids = goodsIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return goodsService.weightedAvgInportPriceMap(ids);
    }

    /**
     * 单个解析；无任何价格来源时返回 {@code null}（不兜底，由调用方决定）。
     *
     * @param goodsId 商品 ID，为 null 时直接返回 null
     */
    public BigDecimal resolveOrNull(Integer goodsId) {
        if (goodsId == null) {
            return null;
        }
        return resolveMap(Collections.singletonList(goodsId)).get(goodsId);
    }

    /**
     * 单个解析，缺省时回落给定兜底值（<b>不阻断业务</b>）。
     *
     * @param goodsId  商品 ID
     * @param fallback 无任何价格来源时返回的兜底值（可为 null）
     */
    public BigDecimal resolveOrDefault(Integer goodsId, BigDecimal fallback) {
        BigDecimal p = resolveOrNull(goodsId);
        return p != null ? p : fallback;
    }
}
