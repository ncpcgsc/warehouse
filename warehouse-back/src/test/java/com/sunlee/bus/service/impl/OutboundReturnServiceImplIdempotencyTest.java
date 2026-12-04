package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.entity.OutboundReturn;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOutboundReturnService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.support.AbstractDbTest;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.52 / T-01：部门退库（{@code OutboundReturnServiceImpl}）额度校验、仓位对称与取消幂等回归。
 *
 * <p><b>为什么测它</b>：退库是唯一一条「按原出库仓位回加库存」的补偿路径。它的正确性
 * 依赖两件容易被后人改坏的事：
 * <ol>
 *   <li><b>回仓仓位必须等于原出库仓位</b>。若退库统一退回中心仓，部门结存会被
 *       「出库扣 A 部门、退货加中心仓」悄悄转移，差额永远对不平，且没有任何报错；</li>
 *   <li><b>取消退库必须按退货单自己记录的仓位原路扣回</b>，不能重新推导
 *       （原出库单的 deptid 事后可改，重新推导会扣错仓位）。</li>
 * </ol>
 *
 * <p><b>幂等措辞（红线 65）</b>：重复取消时接口实际返回的是「退货记录不存在」
 * （因为 {@code selectById} 先做存在性判定，逻辑删除后查不到），而不是
 * 「已被取消」。断言必须对齐真实措辞，否则重跑恒 FAIL——这是本项目已经踩过的坑。
 *
 * <p><b>红线 64</b>：出库单动态选取（{@code bus_sales} 按 id 升序取第一条
 * 有商品且有数量者），不硬编码 CK 编码——它会随时间漂移。
 */
@DisplayName("部门退库：额度/仓位对称/取消幂等 (v1.8.52)")
class OutboundReturnServiceImplIdempotencyTest extends AbstractDbTest {

    @Autowired
    private IOutboundReturnService outboundReturnService;

    @Autowired
    private IOutboundService outboundService;

    @Autowired
    private IGoodsService goodsService;

    /** 动态取一条可退库的出库单（红线 64：不硬编码 CK 编码） */
    private Outbound anyReturnableSales() {
        List<Outbound> list = outboundService.list(new QueryWrapper<Outbound>()
                .isNotNull("goodsid")
                .ge("number", BigDecimal.ONE)
                .orderByAsc("id")
                .last("LIMIT 1"));
        assertFalse(list.isEmpty(), "夹具失效：bus_sales 无可用出库单（需 goodsid 非空且 number>=1），"
                + "测试库可能未刷新（见 README-test-db.md）");
        return list.get(0);
    }

    private BigDecimal stockOf(Integer goodsId) {
        Goods g = goodsService.getById(goodsId);
        assertNotNull(g, "夹具失效：商品 " + goodsId + " 不存在");
        return g.getNumber() != null ? g.getNumber() : BigDecimal.ZERO;
    }

    private List<OutboundReturn> returnsOf(String salesId) {
        return outboundReturnService.list(new QueryWrapper<OutboundReturn>().eq("salesid", salesId));
    }

    // ===================== 入参守卫 =====================

    @Test
    @DisplayName("RET-01 空单号/非正数量 → 业务异常「退货单或数量不合法」")
    void invalidArgumentRejected() {
        BusinessException e1 = assertThrows(BusinessException.class,
                () -> outboundReturnService.addOutboundReturn(null, BigDecimal.ONE, "qa"));
        assertTrue(e1.getMessage().contains("不合法"), "实际措辞：" + e1.getMessage());

        BusinessException e2 = assertThrows(BusinessException.class,
                () -> outboundReturnService.addOutboundReturn("CK-X", BigDecimal.ZERO, "qa"));
        assertTrue(e2.getMessage().contains("不合法"), "零数量必须被拒绝，实际措辞：" + e2.getMessage());

        BusinessException e3 = assertThrows(BusinessException.class,
                () -> outboundReturnService.addOutboundReturn("CK-X", new BigDecimal("-1"), "qa"));
        assertTrue(e3.getMessage().contains("不合法"), "负数退库必须被拒绝，实际措辞：" + e3.getMessage());
    }

    @Test
    @DisplayName("RET-02 出库单不存在 → 业务异常「销售记录不存在」")
    void unknownSalesRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> outboundReturnService.addOutboundReturn("CK-NOT-EXIST-QA", BigDecimal.ONE, "qa"));
        assertTrue(e.getMessage().contains("销售记录不存在"), "实际措辞：" + e.getMessage());
    }

    @Test
    @DisplayName("RET-03 超过可退数量 → 业务异常且提示剩余可退（不多不少）")
    void overReturnRejectedWithAvailableHint() {
        Outbound sales = anyReturnableSales();
        BigDecimal available = sales.getNumber().subtract(returnsOf(sales.getId()).stream()
                .map(r -> r.getNumber() != null ? r.getNumber() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add));

        BusinessException e = assertThrows(BusinessException.class,
                () -> outboundReturnService.addOutboundReturn(sales.getId(),
                        available.add(BigDecimal.ONE), "qa"));
        assertTrue(e.getMessage().contains("可退数量"), "实际措辞：" + e.getMessage());
        assertTrue(e.getMessage().contains("剩余可退"),
                "提示应告知剩余可退额度，便于用户自行修正数量；实际措辞：" + e.getMessage());
    }

    // ===================== 仓位对称 =====================

    @Test
    @DisplayName("RET-04 退库回加库存，并把「原出库仓位」记进退货单（供取消时原路扣回）")
    void returnCreditsStockAndRecordsOriginalDept() {
        Outbound sales = anyReturnableSales();
        Integer gid = sales.getGoodsid();
        BigDecimal before = stockOf(gid);
        BigDecimal amount = new BigDecimal("0.5");

        outboundReturnService.addOutboundReturn(sales.getId(), amount, "qa-ret04");

        BigDecimal after = stockOf(gid);
        assertEquals(0, before.add(amount).compareTo(after),
                "退库应使商品总库存 +" + amount + "（before=" + before + ", after=" + after + "）");

        List<OutboundReturn> rows = returnsOf(sales.getId());
        assertEquals(1, rows.size(), "应生成 1 条退库单");
        OutboundReturn ret = rows.get(0);
        assertEquals(gid, ret.getGoodsid());
        assertEquals(0, amount.compareTo(ret.getNumber()));
        assertEquals(sales.getDeptid(), ret.getDeptid(),
                "退库单必须记录原出库仓位，否则取消时无从判断该扣哪个仓位"
                        + "（原单 deptid=" + sales.getDeptid() + ", 退库单 deptid=" + ret.getDeptid() + "）");
        assertEquals(sales.getId(), ret.getSalesid(), "退库单应回指出库单号");
        assertEquals(sales.getCustomerid(), ret.getCustomerid(), "退库单应继承原出库单的部门");
    }

    @Test
    @DisplayName("RET-05 取消退库：库存在同一仓位原路扣回，与退库前余额一致")
    void cancelRestoresStockSymmetrically() {
        Outbound sales = anyReturnableSales();
        Integer gid = sales.getGoodsid();
        BigDecimal before = stockOf(gid);

        outboundReturnService.addOutboundReturn(sales.getId(), new BigDecimal("0.5"), "qa-ret05");
        OutboundReturn ret = returnsOf(sales.getId()).get(0);

        outboundReturnService.cancelOutboundReturn(ret.getId());

        assertEquals(0, before.compareTo(stockOf(gid)),
                "取消退库后库存应回到退库前余额（before=" + before + ", now=" + stockOf(gid) + "）");
        assertNull(outboundReturnService.getById(ret.getId()),
                "取消后（逻辑删除）退库单不应再被查到");
    }

    @Test
    @DisplayName("RET-06 重复取消：第二次报「退货记录不存在」（对齐接口真实措辞，红线 65）")
    void cancelTwiceIsRejectedWithActualWording() {
        Outbound sales = anyReturnableSales();
        outboundReturnService.addOutboundReturn(sales.getId(), new BigDecimal("0.5"), "qa-ret06");
        OutboundReturn ret = returnsOf(sales.getId()).get(0);

        outboundReturnService.cancelOutboundReturn(ret.getId());

        BusinessException e = assertThrows(BusinessException.class,
                () -> outboundReturnService.cancelOutboundReturn(ret.getId()));
        // 注意：不是「该退货记录已被取消」——selectById 先做存在性判定，逻辑删除后即查不到
        assertTrue(e.getMessage().contains("不存在"),
                "重复取消的实际措辞是「退货记录不存在」；若断言「已被取消」会恒 FAIL。实际：" + e.getMessage());
    }

    @Test
    @DisplayName("RET-07 取消后额度恢复：可再次按原额度退库（不能因取消而永久占用额度）")
    void cancelReleasesQuota() {
        Outbound sales = anyReturnableSales();
        BigDecimal full = sales.getNumber().subtract(returnsOf(sales.getId()).stream()
                .map(r -> r.getNumber() != null ? r.getNumber() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add));

        // 先全额退库，此时可退额度应为 0
        outboundReturnService.addOutboundReturn(sales.getId(), full, "qa-ret07-a");
        BusinessException e = assertThrows(BusinessException.class,
                () -> outboundReturnService.addOutboundReturn(sales.getId(), BigDecimal.ONE, "qa-ret07-b"));
        assertTrue(e.getMessage().contains("可退数量"),
                "全额退库后再退应被拒绝，实际措辞：" + e.getMessage());

        // 取消后额度释放，应能再次全额退库
        OutboundReturn ret = returnsOf(sales.getId()).get(0);
        outboundReturnService.cancelOutboundReturn(ret.getId());
        outboundReturnService.addOutboundReturn(sales.getId(), full, "qa-ret07-c");
        assertEquals(1, returnsOf(sales.getId()).size(),
                "取消后重新退库应成功（额度已释放）；若为 0 说明取消没有释放额度");
    }
}
