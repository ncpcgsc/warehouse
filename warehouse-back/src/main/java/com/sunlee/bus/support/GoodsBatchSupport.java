package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.service.IGoodsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 商品批量查询支撑组件：以"一次 IN 查询 + 内存映射"替代循环逐条 {@code getById}，
 * 消除明细处理中的 N+1 查询。
 *
 * <p><b>典型用法</b>：
 * <pre>
 *   // 1) 批量预查，得到 商品ID → 商品 的映射
 *   Map&lt;Integer, Goods&gt; goodsMap = goodsBatchSupport.mapByGoodsId(items, TransferItem::getGoodsid);
 *
 *   // 2) 校验商品是否都存在
 *   for (TransferItem item : items) {
 *       BizAssert.isTrue(goodsMap.containsKey(item.getGoodsid()), "备件不存在");
 *   }
 *
 *   // 3) 回填商品快照字段
 *   goodsBatchSupport.fillGoodsInfo(items);
 * </pre>
 *
 * <p><b>性能约定</b>：本组件所有方法对空集合返回 {@link Collections#emptyMap()} / 空列表，
 * 不发起任何 SQL；调用方无需先判空。
 *
 * @author sunlee
 */
@Component
public class GoodsBatchSupport {

    @Autowired
    private IGoodsService goodsService;

    /**
     * 按明细行的商品ID集合批量预查商品，返回 {@code 商品ID → 商品} 映射。
     *
     * @param items         明细行集合，为 null 或空时返回空 Map
     * @param goodsIdGetter 从明细行取商品ID的函数，如 {@code TransferItem::getGoodsid}
     * @param <T>           明细行类型
     * @return 商品映射，永不为 null
     */
    public <T> Map<Integer, Goods> mapByGoodsId(Collection<T> items, Function<T, Integer> goodsIdGetter) {
        if (CollectionUtils.isEmpty(items) || goodsIdGetter == null) {
            return Collections.emptyMap();
        }
        Set<Integer> goodsIds = items.stream()
                .map(goodsIdGetter)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return mapByIds(goodsIds);
    }

    /**
     * 按商品ID集合批量查询商品，返回 {@code 商品ID → 商品} 映射。
     *
     * @param goodsIds 商品ID集合，为 null 或空时返回空 Map
     * @return 商品映射，永不为 null
     */
    public Map<Integer, Goods> mapByIds(Collection<Integer> goodsIds) {
        if (CollectionUtils.isEmpty(goodsIds)) {
            return Collections.emptyMap();
        }
        Set<Integer> ids = goodsIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Goods> goodsList = goodsService.listByIds(ids);
        if (CollectionUtils.isEmpty(goodsList)) {
            return Collections.emptyMap();
        }
        return goodsList.stream()
                .filter(g -> g.getId() != null)
                .collect(Collectors.toMap(Goods::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 批量回填明细行的商品快照字段（名称 / 编码 / 规格）。
     *
     * <p>只回填充存在商品主数据中的行；商品已删除或ID为空的行保持原值不变，不抛异常。
     *
     * @param items 明细行集合，元素需实现 {@link GoodsInfoAware}
     * @param <T>   明细行类型（自类型泛型，保证链式 setter 可用）
     */
    public <T extends GoodsInfoAware<T>> void fillGoodsInfo(List<T> items) {
        if (CollectionUtils.isEmpty(items)) {
            return;
        }
        Map<Integer, Goods> goodsMap = mapByGoodsId(items, GoodsInfoAware::getGoodsid);
        if (goodsMap.isEmpty()) {
            return;
        }
        for (T item : items) {
            Goods g = goodsMap.get(item.getGoodsid());
            if (g != null) {
                item.setGoodsname(g.getGoodsname())
                        .setProductcode(g.getProductcode())
                        .setSize(g.getSize());
            }
        }
    }

    /**
     * 查询用于「账面数量快照」的精简商品列表。
     *
     * <p><b>调用方</b>：库存盘点（{@code StocktakingServiceImpl}）。
     * 方法名刻意保持中性——盘点要对全量商品打账面快照，若以"盘点"命名会
     * 掩盖"读的只是商品清单"这一事实。月度盘存（原另一调用方）已于 v1.8.6 下线，
     * 其「单位 / 存放位置 / 最低库存」等扩展列的取数需求随之消失，但本清单
     * 保留全部列：盘点侧多读这几列无副作用（同一行、无额外 JOIN），
     * 且与 bus_stocktaking_item 的既有列结构保持兼容。
     *
     * <p><b>为什么必须包含 0 库存商品</b>：既要发现盘亏（账面有、实物没有），
     * 也要发现盘盈（账面 0、实物有）。若按 {@code number > 0} 过滤，
     * 账面为 0 的商品永远不会被快照到，货架上多出来的货就无法暴露。
     *
     * @return 商品列表；无商品时返回空列表（永不返回 null）
     */
    public List<Goods> listGoodsForSnapshot() {
        List<Goods> goodsList = goodsService.list(
                new QueryWrapper<Goods>().select("id", "productcode", "goodsname", "size",
                        "goodspackage", "stocklocation", "dangernum", "price", "number"));
        return goodsList == null ? Collections.emptyList() : goodsList;
    }
}
