package com.sunlee.bus.service.impl;

import com.sunlee.bus.entity.Stocktaking;
import com.sunlee.bus.entity.StocktakingItem;
import com.sunlee.bus.enums.StocktakingStatusEnum;
import com.sunlee.bus.mapper.StocktakingMapper;
import com.sunlee.bus.service.IStocktakingItemService;
import com.sunlee.bus.service.IStocktakingService;
import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * 盘点录入实盘数原子守卫回归（覆盖报告 P3-5）。
 *
 * <p><b>背景</b>（v1.8.30 报告 §② ~§⑥ 6.x）：原 <code>StocktakingServiceImpl#updateRealNumber</code>
 * 走「先查 status=DRAFT → 后 updateById(item)」两步：在并发场景下，A 线程查通过、挂起；
 * B 线程 submit 提交（status=DRAFT→SUBMITTED）；A 线程继续 updateById 写入 SUBMITTED 单据的明细，
 * 业务规则禁止、但 SQL 静默成功。本版改为原子 UPDATE（merge status 守卫与 SET realnumber 为
 * 一次 SQL），通过原子受影响行=0 判定拒绝。
 *
 * <p><b>v1.8.32 修复位置</b>：<code>StocktakingItemMapper.xml#updateRealNumberIfDraft</code>
 * 一次性 UPDATE：id=明细 AND stocktakingid=盘点单 AND status=DRAFT。受影响行=0 即拒绝。
 *
 * <p><b>本测试断言</b>：
 * <ol>
 *   <li>T-P3-5-01：DRAFT 状态下调用 updateRealNumber 成功 + 实盘数写入；</li>
 *   <li>T-P3-5-02：submit 后调用 updateRealNumber 抛业务异常 + 实盘数不被改写；</li>
 *   <li>T-P3-5-03：用 fillRealByBook 兜底也能跑通（兼容测试）。</li>
 * </ol>
 *
 * <p><b>运行环境</b>：需 DB 在线（红线 39/56）。@Transactional @Rollback 自动隔离，零现场副作用。
 */
@DisplayName("盘点实盘数原子守卫回归 (P3-5)")
class StocktakingServiceImplP35Test extends AbstractDbTest {

    @Autowired private IStocktakingService stocktakingService;
    @Autowired private IStocktakingItemService stocktakingItemService;
    @Autowired private StocktakingMapper stocktakingMapper;

    /** T-P3-5-01：DRAFT 状态下 updateRealNumber 应成功 */
    @Test
    @DisplayName("DRAFT 状态下 updateRealNumber 写入实盘数")
    void updateRealNumber_onDraft_succeeds() {
        Stocktaking s = newDraft();
        stocktakingService.saveStocktaking(s);
        // 取一条明细试水
        StocktakingItem anyItem = stocktakingItemService.list(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<StocktakingItem>()
                        .eq("stocktakingid", s.getId()))
                .stream().findFirst().orElse(null);
        assertNotNull(anyItem, "新建盘点单应有明细（goodsBatchSupport 不可空）");

        stocktakingService.updateRealNumber(s.getId(), anyItem.getId(),
                new BigDecimal("123"), "qa-p35");

        StocktakingItem reloaded = stocktakingItemService.getById(anyItem.getId());
        assertEquals(0, new BigDecimal("123").compareTo(reloaded.getRealnumber()),
                "DRAFT 状态下实盘数应被写入为 123");
    }

    /** T-P3-5-02：SUBMIT 后 updateRealNumber 原子守卫拒绝 */
    @Test
    @DisplayName("SUBMIT 后 updateRealNumber 被原子守卫拒绝")
    void updateRealNumber_afterSubmit_throws() {
        Stocktaking s = newDraft();
        stocktakingService.saveStocktaking(s);
        // 一次性 fillRealByBook 把所有明细实盘数填为账面数，才能 submit
        stocktakingService.fillRealByBook(s.getId());

        StocktakingItem anyItem = stocktakingItemService.list(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<StocktakingItem>()
                        .eq("stocktakingid", s.getId()))
                .stream().findFirst().orElse(null);
        assertNotNull(anyItem);

        // 改写一个值便于观察「拒绝时不应被改写」
        stocktakingService.updateRealNumber(s.getId(), anyItem.getId(),
                new BigDecimal("10"), "qa-p35");
        BigDecimal before = stocktakingItemService.getById(anyItem.getId()).getRealnumber();

        // 提交盘点（status=DRAFT → SUBMITTED）
        stocktakingService.submitStocktaking(s.getId(), "qa-p35");

        // 提交后再次尝试写入新值
        try {
            stocktakingService.updateRealNumber(s.getId(), anyItem.getId(),
                    new BigDecimal("999"), "qa-p35");
            fail("submit 后再写入应抛 BusinessException，但未抛");
        } catch (Exception expected) {
            // BizAssert.isTrue 转 RuntimeException；具体异常类型 BizAssert 自定义
            assertTrue(expected.getMessage() != null
                            && (expected.getMessage().contains("已提交")
                                || expected.getMessage().contains("并发抢占")
                                || expected.getMessage().contains("草稿状态")),
                    "期望「草稿状态/已提交/并发抢占」提示，实际：" + expected.getMessage());
        }

        // 关键断言：实盘数仍是提交前那个值，原子守卫未放行
        StocktakingItem after = stocktakingItemService.getById(anyItem.getId());
        assertEquals(0, before.compareTo(after.getRealnumber()),
                "原子守卫拒绝后，实盘数应未被改写（修复前会被 updateById 静默写入）");
    }

    /** T-P3-5-03：fillRealByBook（账面数兜底）依然可用——兼容路径回归 */
    @Test
    @DisplayName("fillRealByBook 在 DRAFT 状态兜底填账（兼容路径）")
    void fillRealByBook_onDraft_fillsRemaining() {
        Stocktaking s = newDraft();
        stocktakingService.saveStocktaking(s);
        int filled = stocktakingService.fillRealByBook(s.getId());
        assertTrue(filled > 0, "fillRealByBook 应填入至少一行（goodsList 非空）");
        List<StocktakingItem> items = stocktakingItemService.list(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<StocktakingItem>()
                        .eq("stocktakingid", s.getId()));
        long withReal = items.stream().filter(i -> i.getRealnumber() != null).count();
        assertEquals(items.size(), withReal,
                "fillRealByBook 后所有明细的 realnumber 应非空");
    }

    private Stocktaking newDraft() {
        Stocktaking s = new Stocktaking();
        s.setTitle("QA-P35-" + System.currentTimeMillis());
        s.setRemark("v1.8.32 P3-5 原子守卫回归");
        s.setStatus(StocktakingStatusEnum.DRAFT.getCode());
        return s;
    }
}
