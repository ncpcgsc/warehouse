package com.sunlee.bus.support;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * 库存加锁顺序的统一排序工具（v1.8.53 / C-02）。
 *
 * <p><b>为什么需要它</b>：{@link StockLockOrderGuard} 把「同一事务内必须按 goodsId 升序
 * 取锁」提升为可运行时验证的契约，但 v1.8.52 只在调拨、盘点等 4 条路径落了排序；
 * 批量入库、批量出库、领料确认、按月份替换导入等 6 条路径仍按前端数组 / Excel 行序
 * 逐条调用 {@code adjustStock}。两个并发请求携带同一对商品但顺序相反时，
 * 会交叉持有 {@code bus_goods} 行锁形成 1213 死锁。
 *
 * <p><b>设计约束</b>：
 * <ul>
 *   <li>只改变「同一事务内明细的处理顺序」，不改变任何业务语义、单据内容或落库结果；</li>
 *   <li>排序必须<b>稳定</b>：相同 goodsId 的多行保持原有相对顺序，避免影响批次号/备注顺序；</li>
 *   <li>{@code ascendingIndices} 返回<b>原始下标</b>，供调用方保留「第 N 行」错误定位，
 *       不能让排序后的序号冒充 Excel 行号；</li>
 *   <li>goodsId 为 null 的行排到最后（这些行会在后续存在性校验中报错，不应打乱有效行的锁序）；</li>
 *   <li>不修改入参列表，避免影响调用方基于原列表做的月份/编码派生。</li>
 * </ul>
 */
public final class GoodsLockOrder {

    private GoodsLockOrder() {
    }

    /** null 商品 ID 的排序键：排在所有有效 ID 之后。 */
    private static final int NULL_GOODS_ID_KEY = Integer.MAX_VALUE;

    private static int key(Integer id) {
        return id == null ? NULL_GOODS_ID_KEY : id;
    }

    /**
     * 返回按 goodsId 升序排列的「原列表下标」序列（稳定排序）。
     *
     * @param items  明细列表（不会被修改）
     * @param idOf   从明细取 goodsId 的函数，允许返回 null
     */
    public static <T> List<Integer> ascendingIndices(List<T> items, Function<T, Integer> idOf) {
        List<Integer> indices = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            indices.add(i);
        }
        // List.sort 为稳定排序（TimSort）：相同 goodsId 保持原始相对顺序
        indices.sort(Comparator.comparingInt(i -> key(idOf.apply(items.get(i)))));
        return indices;
    }

    /**
     * 返回按 goodsId 升序排列的<b>新列表</b>（不修改入参，稳定排序）。
     * 适用于没有「第 N 行」错误定位需求的循环。
     */
    public static <T> List<T> ascending(List<T> items, Function<T, Integer> idOf) {
        List<T> ordered = new ArrayList<>(items.size());
        for (int i : ascendingIndices(items, idOf)) {
            ordered.add(items.get(i));
        }
        return ordered;
    }
}
