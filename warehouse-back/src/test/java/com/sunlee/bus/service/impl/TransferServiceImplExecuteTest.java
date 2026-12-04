package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.BusStock;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Transfer;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.ITransferService;
import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.52 / T-01：调拨执行（{@code TransferServiceImpl#executeTransfer}）零和移库回归。
 *
 * <p><b>钉死的核心不变量</b>：调拨是<b>公司内部 custody 转移</b>——
 * 「调出部门 −qty、调入部门 +qty」，而 <b>{@code bus_goods.number}（公司总量）必须纹丝不动</b>。
 * 如果哪天有人图省事改成「先调出扣 goods.number、再调入加回来」，
 * 一旦两次操作之间抛异常或异步执行，公司总量就会被悄悄多扣/多加，
 * 而账面上两个部门的余额又都「看起来合理」——这是最难事后追查的一类账实不符。
 *
 * <p><b>为什么用 {@code bus_stock} 而不是 {@code bus_goods} 断言</b>：调拨的正确性体现在
 * <b>部门维度</b>。只看商品总量的话，一个「只扣 A 不增 B」的实现也能让总量保持不变，
 * 断言会假通过。
 *
 * <p><b>红线 64</b>：调出部门/商品/余额全部动态选取（扫 {@code bus_stock} 找一条
 * 余额 ≥1 且部门真实可用的记录），不硬编码任何部门或商品主键。
 *
 * <p><b>为什么不断言「失败回滚后 status 仍为 0」</b>：本测试基类把整个用例包在一个事务里，
 * 内层 {@code @Transactional} 抛异常只会把事务标记 rollback-only，真正的回滚发生在用例结束时。
 * 因此「异常之后立刻读 status」读到的是<b>尚未回滚</b>的中间态（=1），断言它等于 0 会恒 FAIL。
 * 这类「靠回滚才能验证」的语义应放在非事务化测试或端到端用例里，不在此处假装验证。
 */
@DisplayName("调拨执行：部门零和移库，公司总量不变 (v1.8.52)")
class TransferServiceImplExecuteTest extends AbstractDbTest {

    private static final int CENTER_STOCK_CUSTOMER_ID = 999999;

    @Autowired
    private ITransferService transferService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private BusStockMapper busStockMapper;

    /** 动态夹具结果：调出部门 → 调入部门 */
    private record Fixture(Integer fromDept, Integer toDept, Integer goodsId, BigDecimal balance) {
    }

    /**
     * 动态夹具：中心仓（999999）→ 某真实部门。
     *
     * <p><b>为什么从中心仓调出</b>：本系统里部门级 {@code bus_stock} 行只在
     * 「指定部门出库」时才产生，全新库/刚清算过的库里<b>所有余额都挂在 999999</b>
     * （实测 {@code warehouse_test}：999999 独占 2,773 行 / 37,229.9250，其余部门 0 行）。
     * 硬要「部门→部门」会直接找不到夹具。中心仓→部门是允许且最常见的调拨场景
     * （{@code isDepartmentAvailable} 显式放行 999999 这个虚拟仓）。
     *
     * <p>调入方仍从 {@code bus_customer} 动态取，绝不复用硬编码部门主键（红线 64）。
     */
    private Fixture pickFixture() {
        Customer to = customerService.list(new QueryWrapper<Customer>()
                .eq("available", 1)
                .ne("id", CENTER_STOCK_CUSTOMER_ID)
                .orderByAsc("id")
                .last("LIMIT 1")).stream().findFirst().orElse(null);
        assertNotNull(to, "夹具失效：bus_customer 无可用部门（测试库可能未刷新，见 README-test-db.md）");

        List<BusStock> rows = busStockMapper.selectList(new QueryWrapper<BusStock>()
                .eq("customer_id", CENTER_STOCK_CUSTOMER_ID)
                .ge("number", BigDecimal.ONE)
                .orderByAsc("goods_id")
                .last("LIMIT 5"));
        assertFalse(rows.isEmpty(),
                "夹具失效：中心仓（999999）无余额 >= 1 的库存行，无法构造调拨");

        for (BusStock row : rows) {
            if (goodsService.getById(row.getGoodsId()) != null) {
                return new Fixture(CENTER_STOCK_CUSTOMER_ID, to.getId(), row.getGoodsId(), row.getNumber());
            }
        }
        throw new AssertionError("夹具失效：中心仓有余额的库存行对应商品均已不存在");
    }

    private BigDecimal balanceOf(Integer goodsId, Integer customerId) {
        BusStock row = busStockMapper.selectOne(new QueryWrapper<BusStock>()
                .eq("goods_id", goodsId)
                .eq("customer_id", customerId));
        if (row == null || row.getNumber() == null) {
            return BigDecimal.ZERO;
        }
        return row.getNumber();
    }

    private BigDecimal goodsTotalOf(Integer goodsId) {
        Goods g = goodsService.getById(goodsId);
        assertNotNull(g, "夹具失效：商品 " + goodsId + " 不存在");
        return g.getNumber() != null ? g.getNumber() : BigDecimal.ZERO;
    }

    private Transfer newTransfer(Fixture f, BigDecimal qty) {
        Transfer t = new Transfer();
        t.setFromcustomerid(f.fromDept());
        t.setTocustomerid(f.toDept());
        TransferItem item = new TransferItem();
        item.setGoodsid(f.goodsId());
        item.setNumber(qty);
        item.setBookstock(f.balance());   // 建单快照：供执行时算期间变动（仅审计）
        List<TransferItem> items = new ArrayList<>();
        items.add(item);
        t.setItems(items);
        transferService.saveTransfer(t);
        assertNotNull(t.getId(), "调拨单应落库并回填主键");
        return t;
    }

    @Test
    @DisplayName("TR-01 执行调拨：调出方 −qty、调入方 +qty，商品公司总量不变（零和）")
    void executeIsZeroSumBetweenDepartments() {
        Fixture f = pickFixture();
        BigDecimal qty = BigDecimal.ONE;

        BigDecimal fromBefore = balanceOf(f.goodsId(), f.fromDept());
        BigDecimal toBefore = balanceOf(f.goodsId(), f.toDept());
        BigDecimal totalBefore = goodsTotalOf(f.goodsId());

        Transfer t = newTransfer(f, qty);
        transferService.executeTransfer(t.getId(), "qa-transfer");

        BigDecimal fromAfter = balanceOf(f.goodsId(), f.fromDept());
        BigDecimal toAfter = balanceOf(f.goodsId(), f.toDept());
        BigDecimal totalAfter = goodsTotalOf(f.goodsId());

        assertEquals(0, fromBefore.subtract(qty).compareTo(fromAfter),
                "调出方应减少 " + qty + "（before=" + fromBefore + ", after=" + fromAfter + "）");
        assertEquals(0, toBefore.add(qty).compareTo(toAfter),
                "调入方应增加 " + qty + "（before=" + toBefore + ", after=" + toAfter + "）");
        assertEquals(0, totalBefore.compareTo(totalAfter),
                "调拨是公司内部 custody 转移，bus_goods.number 必须不变"
                        + "（before=" + totalBefore + ", after=" + totalAfter + "）");
    }

    @Test
    @DisplayName("TR-02 重复审核 → 「该调拨单已处理，不能重复审核」（原子抢占，对齐真实措辞）")
    void duplicateExecuteRejected() {
        Fixture f = pickFixture();
        Transfer t = newTransfer(f, BigDecimal.ONE);

        transferService.executeTransfer(t.getId(), "qa-transfer");
        BusinessException e = assertThrows(BusinessException.class,
                () -> transferService.executeTransfer(t.getId(), "qa-transfer"));
        assertTrue(e.getMessage().contains("已处理"),
                "重复审核的实际措辞应含「已处理」；实际：" + e.getMessage());
    }

    @Test
    @DisplayName("TR-03 调出/调入部门相同或为空 → 建单即被拒")
    void invalidTransferRejectedOnSave() {
        Fixture f = pickFixture();

        Transfer sameDept = new Transfer();
        sameDept.setFromcustomerid(f.fromDept());
        sameDept.setTocustomerid(f.fromDept());
        TransferItem item = new TransferItem();
        item.setGoodsid(f.goodsId());
        item.setNumber(BigDecimal.ONE);
        sameDept.setItems(new ArrayList<>(List.of(item)));
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> transferService.saveTransfer(sameDept));
        assertTrue(e1.getMessage().contains("不能相同"), "实际措辞：" + e1.getMessage());

        Transfer nullDept = new Transfer();
        nullDept.setFromcustomerid(null);
        nullDept.setTocustomerid(f.toDept());
        BusinessException e2 = assertThrows(BusinessException.class,
                () -> transferService.saveTransfer(nullDept));
        assertTrue(e2.getMessage().contains("部门"), "实际措辞：" + e2.getMessage());
    }

    @Test
    @DisplayName("TR-04 无明细 → 建单被拒（禁止空单据成为悬空凭证）")
    void emptyItemsRejected() {
        Fixture f = pickFixture();
        Transfer t = new Transfer();
        t.setFromcustomerid(f.fromDept());
        t.setTocustomerid(f.toDept());
        t.setItems(new ArrayList<>());
        BusinessException e = assertThrows(BusinessException.class,
                () -> transferService.saveTransfer(t));
        assertTrue(e.getMessage().contains("备件"), "实际措辞：" + e.getMessage());
    }
}
