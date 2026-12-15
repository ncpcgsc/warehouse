package com.sunlee.bus.support;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 / C-02：多商品取锁顺序的防回归网。
 *
 * <p>行为断言（排序语义）+ 静态门禁（6 条路径真的接入了排序、2 个批量入口真的有
 * @DeadlockRetry），二者互补：只测工具类无法阻止调用方忘记接入。
 */
class GoodsLockOrderV1853Test {

    private record Item(Integer goodsId, String tag) {
    }

    private static Item it(Integer id, String tag) {
        return new Item(id, tag);
    }

    private static List<Integer> ids(List<Item> xs) {
        return xs.stream().map(Item::goodsId).toList();
    }

    private static List<String> tags(List<Item> xs) {
        return xs.stream().map(Item::tag).toList();
    }

    @Test
    void ascending_ordersByGoodsId() {
        List<Item> input = Arrays.asList(it(30, "c"), it(10, "a"), it(20, "b"));
        assertEquals(Arrays.asList(10, 20, 30), ids(GoodsLockOrder.ascending(input, Item::goodsId)));
    }

    @Test
    void ascending_nullGoodsIdGoesLast() {
        // null 明细会在后续存在性校验中报错，不应打乱有效行的锁序
        List<Item> input = Arrays.asList(it(null, "n"), it(2, "b"), it(1, "a"));
        List<Item> out = GoodsLockOrder.ascending(input, Item::goodsId);
        assertEquals(Arrays.asList(1, 2, null), ids(out));
        assertEquals(Arrays.asList("a", "b", "n"), tags(out));
    }

    @Test
    void ascending_isStableForDuplicateGoodsId() {
        // 相同 goodsId 的多行必须保持原有相对顺序（批次号/备注顺序不变）
        List<Item> input = Arrays.asList(it(2, "first2"), it(1, "x"), it(2, "second2"));
        assertEquals(Arrays.asList("x", "first2", "second2"),
                tags(GoodsLockOrder.ascending(input, Item::goodsId)));
    }

    @Test
    void ascending_doesNotMutateInput() {
        List<Item> input = Arrays.asList(it(3, "c"), it(1, "a"));
        GoodsLockOrder.ascending(input, Item::goodsId);
        assertEquals(Arrays.asList("c", "a"), tags(input), "入参列表不得被修改");
    }

    @Test
    void ascendingIndices_keepsOriginalRowNumbers() {
        // 排序后用 idx+1 报「第 N 行」，必须仍是 Excel/表单的原始行号
        List<Item> input = Arrays.asList(it(30, "row1"), it(10, "row2"), it(20, "row3"));
        List<Integer> order = GoodsLockOrder.ascendingIndices(input, Item::goodsId);
        assertEquals(Arrays.asList(1, 2, 0), order, "应返回原始下标序列");
        assertEquals("row2", input.get(order.get(0)).tag());
        assertEquals(2, order.get(0) + 1, "第一个被处理的明细应报「第 2 行」");
    }

    @Test
    void activeCheck_descendingInputActuallyChanges() {
        // 活性对照：若排序逻辑被误删，本断言必须 FAIL，不能恒真
        List<Item> input = Arrays.asList(it(9, "a"), it(1, "b"));
        List<Item> out = GoodsLockOrder.ascending(input, Item::goodsId);
        assertFalse(ids(input).equals(ids(out)), "降序入参必须被重排");
        assertEquals(Arrays.asList(1, 9), ids(out));
    }

    @Test
    void staticGate_allPathsSortedAndBatchMethodsRetryable() throws IOException {
        String base = "src/main/java/com/sunlee/bus/service/impl/";
        String inport = read(base + "InportServiceImpl.java");
        String outbound = read(base + "OutboundServiceImpl.java");
        String requisition = read(base + "RequisitionServiceImpl.java");

        // C1 加固：活性断言证明三个文件都读到真源码（防路径写错 → 空串恒真假通过）
        assertTrue(inport.contains("class InportServiceImpl"), "活性断言：InportServiceImpl 源码未读到");
        assertTrue(outbound.contains("class OutboundServiceImpl"), "活性断言：OutboundServiceImpl 源码未读到");
        assertTrue(requisition.contains("class RequisitionServiceImpl"), "活性断言：RequisitionServiceImpl 源码未读到");

        // 6 条路径：Inport 2 + Outbound 2 + Requisition 1（另 1 条 v1.8.52 已有，见 Transfer/Stocktaking）
        assertEquals(2, count(inport, "GoodsLockOrder."), "入库两条写入循环都应接入排序");
        assertEquals(2, count(outbound, "GoodsLockOrder."), "出库两条写入循环都应接入排序");
        assertTrue(requisition.contains("GoodsLockOrder.ascending("), "领料确认明细应接入排序");

        // 两个批量入口必须带整笔重放兜底；用「方法签名前的注解」精确判定，避免误数其它落点
        assertTrue(inport.contains("@DeadlockRetry\n    public String saveMultiGoodsBatch("),
                "批量入库缺少 @DeadlockRetry");
        assertTrue(outbound.contains("@DeadlockRetry\n    public String saveMultiGoodsOutbound("),
                "批量出库缺少 @DeadlockRetry");
    }

    private static String read(String p) throws IOException {
        Path path = Paths.get(p);
        assertTrue(Files.exists(path), "静态门禁找不到源码文件：" + p);
        // 现场源码为 CRLF，先归一化换行，否则「注解紧邻方法签名」的判定会因 \r 假 FAIL；
        // C1 加固：再剥离注释，防止注释中的历史写法参与计数（假绿/假红）。
        String src = Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }

    private static int count(String s, String token) {
        return s.split(java.util.regex.Pattern.quote(token), -1).length - 1;
    }
}
