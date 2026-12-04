package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Requisition;
import com.sunlee.bus.entity.RequisitionItem;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IRequisitionService;
import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.52 / Q-01：领料单明细批量取（{@code loadItemsBatch}）契约回归。
 *
 * <p><b>背景</b>：{@code RequisitionController} 原先在循环里逐单调
 * {@code requisitionService.loadItems(id)}，每单 2 次查询（明细 + 商品回填），
 * 勾选 N 单就是 2N 次往返。本版新增 {@code loadItemsBatch}，
 * 固定 2 次查询（一次 IN 取明细 + 一次 listByIds 回填商品）。
 *
 * <p><b>本测试要钉死的是「语义等价」而不是「实现细节」</b>：批量接口之所以敢替换
 * 单条接口，前提是它对每个 ID 返回的明细与单条接口逐字段一致。一旦有人为了
 * 「优化」而改动排序、漏掉商品名回填、或把「无明细」变成「缺键」，
 * 前端按 ID 取值就会静默变空——这类退化在页面上表现为「明细表格空白」，
 * 不报错，极难发现。所以这里逐条比对，而不是只看 size。
 *
 * <p><b>红线 64</b>：夹具全部动态选取（商品取 {@code bus_goods} 最小 id、
 * 部门取 {@code bus_customer} 最小 id），绝不硬编码会漂移的业务主键；
 * 取不到即 FAIL 并报「夹具失效」，避免「空集合 vs 空集合」的假通过。
 *
 * <p><b>运行环境</b>：需 DB 在线；{@code AbstractDbTest} 保证连的是
 * {@code warehouse_test} 且每用例回滚，零现场副作用。
 */
@DisplayName("Q-01 领料明细批量取：与单条接口语义等价 (v1.8.52)")
class RequisitionServiceImplLoadItemsBatchTest extends AbstractDbTest {

    @Autowired
    private IRequisitionService requisitionService;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private ICustomerService customerService;

    // ===================== 动态夹具（红线 64） =====================

    /** 取一个真实存在且未逻辑删除的商品 */
    private Integer anyGoodsId(int offset) {
        List<Goods> list = goodsService.list(new QueryWrapper<Goods>()
                .select("id")
                .eq("isdelete", 0)
                .orderByAsc("id")
                .last("LIMIT 5"));
        assertFalse(list.isEmpty(), "夹具失效：bus_goods 无可用商品，测试库可能未刷新（见 README-test-db.md）");
        int idx = Math.min(offset, list.size() - 1);
        return list.get(idx).getId();
    }

    /** 取一个真实存在的领用部门 */
    private Integer anyCustomerId() {
        Customer c = customerService.list(new QueryWrapper<Customer>()
                .orderByAsc("id").last("LIMIT 1")).stream().findFirst().orElse(null);
        assertNotNull(c, "夹具失效：bus_customer 无可用部门，测试库可能未刷新");
        return c.getId();
    }

    /** 建一张带 n 条明细的领料单（n 条明细用不同商品，商品不足时复用） */
    private Requisition createRequisition(int itemCount) {
        Requisition req = new Requisition();
        req.setCustomerid(anyCustomerId());
        List<RequisitionItem> items = new ArrayList<>();
        for (int i = 0; i < itemCount; i++) {
            RequisitionItem item = new RequisitionItem();
            item.setGoodsid(anyGoodsId(i));
            item.setNumber(new BigDecimal(i + 1));
            items.add(item);
        }
        req.setItems(items);
        requisitionService.saveRequisition(req);
        assertNotNull(req.getId(), "领料单应落库并回填主键");
        return req;
    }

    // ===================== 等价性 =====================

    @Test
    @DisplayName("Q01-01 批量结果与单条结果逐字段一致（含商品名/规格/编码回填）")
    void batchMatchesSingleByEveryField() {
        Requisition r1 = createRequisition(1);
        Requisition r2 = createRequisition(3);
        Requisition r3 = createRequisition(2);
        List<Integer> ids = List.of(r1.getId(), r2.getId(), r3.getId());

        Map<Integer, List<RequisitionItem>> batch = requisitionService.loadItemsBatch(ids);

        assertEquals(ids.size(), batch.size(), "每个入参 ID 都应有一个条目");
        for (Integer id : ids) {
            List<RequisitionItem> expected = requisitionService.loadItems(id);
            List<RequisitionItem> actual = batch.get(id);
            assertNotNull(actual, "批量结果缺少 ID=" + id + " 的条目");

            assertEquals(expected.size(), actual.size(),
                    "ID=" + id + " 明细条数不一致：单条=" + expected.size() + " 批量=" + actual.size());

            // 注意：单条 loadItems 没有显式 ORDER BY（依赖 InnoDB 主键扫描顺序），
            // 批量路径有 orderByAsc("id")。按下标配对会把「未被定义的顺序」当成契约，
            // 一旦执行计划变化就变成偶发红。这里按明细主键配对比较内容，
            // 顺序契约由 Q01-02 单独断言。
            java.util.Map<Integer, RequisitionItem> expectedById = new java.util.HashMap<>();
            for (RequisitionItem e : expected) {
                expectedById.put(e.getId(), e);
            }
            assertEquals(expectedById.keySet(),
                    actual.stream().map(RequisitionItem::getId).collect(java.util.stream.Collectors.toSet()),
                    "ID=" + id + " 批量返回的明细主键集合与单条不一致");

            for (RequisitionItem a : actual) {
                RequisitionItem e = expectedById.get(a.getId());
                assertEquals(e.getGoodsid(), a.getGoodsid(), "明细 " + a.getId() + " goodsid 不一致");
                assertEquals(0, e.getNumber().compareTo(a.getNumber()), "明细 " + a.getId() + " number 不一致");
                // 关键：批量路径必须把商品信息回填完整，否则前端明细表格是空白
                assertEquals(e.getGoodsname(), a.getGoodsname(),
                        "明细 " + a.getId() + " goodsname 回填不一致");
                assertEquals(e.getSize(), a.getSize(),
                        "明细 " + a.getId() + " size 回填不一致");
                assertEquals(e.getProductcode(), a.getProductcode(),
                        "明细 " + a.getId() + " productcode 回填不一致");
                assertNotNull(a.getGoodsname(), "商品名未回填（goodsname 为 null）→ 前端表格会空白");
            }
        }
    }

    @Test
    @DisplayName("Q01-02 明细按 id 升序：批量不因 IN 合并而打乱单据内顺序")
    void itemsAreOrderedById() {
        Requisition req = createRequisition(4);
        List<RequisitionItem> items = requisitionService.loadItemsBatch(List.of(req.getId())).get(req.getId());
        assertNotNull(items);
        assertEquals(4, items.size(), "夹具应产生 4 条明细");
        for (int i = 1; i < items.size(); i++) {
            assertTrue(items.get(i - 1).getId() < items.get(i).getId(),
                    "明细未按 id 升序（第 " + (i - 1) + " 条 " + items.get(i - 1).getId()
                            + " >= 第 " + i + " 条 " + items.get(i).getId() + "）");
        }
    }

    // ===================== 边界 =====================

    @Test
    @DisplayName("Q01-03 空集合入参 → 空 Map（不查库、不抛异常）")
    void emptyInputReturnsEmptyMap() {
        assertTrue(requisitionService.loadItemsBatch(Collections.emptyList()).isEmpty());
        assertTrue(requisitionService.loadItemsBatch(null).isEmpty());
    }

    @Test
    @DisplayName("Q01-04 入参全为 null → 空 Map（不产生 null 键）")
    void nullOnlyInputReturnsEmptyMap() {
        Map<Integer, List<RequisitionItem>> res =
                requisitionService.loadItemsBatch(Arrays.asList(null, null));
        assertTrue(res.isEmpty(), "全 null 入参不应产生任何键");
        assertFalse(res.containsKey(null), "不应产生 null 键");
    }

    @Test
    @DisplayName("Q01-05 不存在的单据 → 空列表占位而非缺键")
    void unknownIdGetsEmptyBucket() {
        Requisition req = createRequisition(1);
        int unknown = req.getId() + 100_000;
        Map<Integer, List<RequisitionItem>> res = requisitionService.loadItemsBatch(List.of(unknown));
        assertTrue(res.containsKey(unknown),
                "不存在的 ID 也必须有键（前端按 ID 取值时无需 null 判断）");
        assertNotNull(res.get(unknown));
        assertTrue(res.get(unknown).isEmpty(), "不存在的单据应对应空列表");
    }

    @Test
    @DisplayName("Q01-06 键顺序 = 入参顺序（LinkedHashMap 契约，便于前端按下标渲染）")
    void keyOrderFollowsInputOrder() {
        Requisition r1 = createRequisition(1);
        Requisition r2 = createRequisition(2);
        // 故意倒序传入：若实现用了 HashMap，顺序会漂移
        List<Integer> reversed = List.of(r2.getId(), r1.getId());
        List<Integer> actualOrder = new ArrayList<>(requisitionService.loadItemsBatch(reversed).keySet());
        assertEquals(reversed, actualOrder, "返回 Map 的键顺序必须与入参顺序一致");
    }

    @Test
    @DisplayName("Q01-07 入参重复 ID → 只出现一次，明细不重复累加")
    void duplicateIdsDoNotDuplicateItems() {
        Requisition req = createRequisition(2);
        Map<Integer, List<RequisitionItem>> res =
                requisitionService.loadItemsBatch(List.of(req.getId(), req.getId()));
        assertEquals(1, res.size(), "重复 ID 应合并为一个条目");
        assertEquals(2, res.get(req.getId()).size(),
                "重复 ID 不能把明细累加成 4 条（那会让前端显示翻倍）");
    }
}
