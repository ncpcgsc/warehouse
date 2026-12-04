package com.sunlee.bus.support;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.common.CollectUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 供应商/客户/商品名称批量回填的统一出口（v1.8.47，批次 3 / Q1 高-1）。
 *
 * <p><b>为什么需要它</b>：此前「收集 id → 空集短路 → listByIds → toNameMap → 循环 set」
 * 的回填脚手架散落在 GoodsController#fillProviderNames、InportController×2、
 * OutportController、OutboundController×2、OutboundReturnController、
 * RequisitionServiceImpl、TransferServiceImpl#fillCustomerNames 等 8+ 处，
 * 形态不一（有的批量有的逐行、有的查供应商有的查客户），新增单据类型容易漏回填，
 * 名称口径（是否剔除逻辑删、null id 处理）修一处漏两处。
 *
 * <p><b>收敛后的口径（单一实现源）</b>：
 * <ul>
 *   <li>空 id 集零查询直接返回空 Map（红线：{@code listByIds(空集合)} 会生成 {@code IN ()} 语法错）；</li>
 *   <li>行内 id 为 null 不回填（保留前端/导出原有空值语义）；</li>
 *   <li>名称取实体当前值（逻辑删行 name 若被查出仍回填，与历史口径一致）。</li>
 * </ul>
 *
 * <p>调用点只声明「哪些字段取哪个 id 对应的哪类名称」，脚手架全部消失；
 * 新增单据类型零成本继承。GoodsBatchSupport 的批量预查（返回实体 Map）不属名称回填，
 * 保持原状。
 *
 * @author sunlee
 */
@Component
public class NameFillSupport {

    @Autowired
    private IProviderService providerService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IGoodsService goodsService;

    /**
     * 收集行内非空 id（保序去重）。
     *
     * @param rows   行集合
     * @param idGet  id 取值函数
     * @return 非空 id 集合（无 id 时为空集）
     */
    public static <T> Set<Integer> collectIds(List<T> rows, Function<T, Integer> idGet) {
        if (rows == null || rows.isEmpty()) {
            return Collections.emptySet();
        }
        Set<Integer> ids = new LinkedHashSet<>();
        for (T row : rows) {
            if (row == null) {
                continue;
            }
            Integer id = idGet.apply(row);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /**
     * 批量取 供应商id→名称 映射（空集零查询）。
     */
    public Map<Integer, String> providerNameMap(Collection<Integer> providerIds) {
        if (providerIds == null || providerIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return CollectUtils.toNameMap(providerService.listByIds(providerIds),
                Provider::getId, Provider::getProvidername);
    }

    /**
     * 批量取 客户/部门id→名称 映射（空集零查询；发货仓位总库 999999 亦在 bus_customer 内）。
     */
    public Map<Integer, String> customerNameMap(Collection<Integer> customerIds) {
        if (customerIds == null || customerIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return CollectUtils.toNameMap(customerService.listByIds(customerIds),
                Customer::getId, Customer::getCustomername);
    }

    /**
     * 批量取 商品id→商品 实体映射（供 goodsname/size 详情回填；空集零查询）。
     */
    public Map<Integer, Goods> goodsMap(Collection<Integer> goodsIds) {
        if (goodsIds == null || goodsIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return goodsService.listByIds(goodsIds).stream()
                .collect(Collectors.toMap(Goods::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 通用名称回填：行内 id 非空时从 nameMap 取名写入；map 缺失写 null（与历史口径一致）。
     */
    public static <T> void apply(List<T> rows, Map<Integer, String> nameMap,
                                 Function<T, Integer> idGet, BiConsumer<T, String> nameSet) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (T row : rows) {
            if (row == null) {
                continue;
            }
            Integer id = idGet.apply(row);
            if (id != null) {
                nameSet.accept(row, nameMap == null ? null : nameMap.get(id));
            }
        }
    }

    /**
     * 商品详情回填（goodsname + size）：与名称回填共用同一次 goodsMap 预查。
     */
    public static <T> void applyGoodsDetail(List<T> rows, Map<Integer, Goods> goodsMap,
                                            Function<T, Integer> goodsIdGet,
                                            BiConsumer<T, String> goodsNameSet,
                                            BiConsumer<T, String> sizeSet) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        for (T row : rows) {
            if (row == null) {
                continue;
            }
            Integer gid = goodsIdGet.apply(row);
            if (gid == null || goodsMap == null) {
                continue;
            }
            Goods g = goodsMap.get(gid);
            if (g != null) {
                goodsNameSet.accept(row, g.getGoodsname());
                sizeSet.accept(row, g.getSize());
            }
        }
    }
}
