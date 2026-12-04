package com.sunlee.bus.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 库存变动类型枚举测试。
 *
 * <p><b>为什么必须锁死</b>：{@link StockChangeTypeEnum#periodDeltaExcludedCodes()} 的返回值
 * 直接决定"盘点期间净变动"聚合时排除哪些流水。若 {@code STOCKTAKE} 未被排除，
 * 盘点审核自己写入的调账流水会在下一次聚合中被当成业务变动，形成自我引用并反复重算；
 * 反过来，若把正常业务类型误纳入排除集合，则期间变动被少算 —— 正常出入库又会被
 * 当成盘盈盘亏二次入账，正是 v1.4.7 要修的那类缺陷。
 *
 * <p>本测试为纯逻辑测试（不依赖 Spring 与数据库）。
 */
class StockChangeTypeEnumTest {

    @Test
    @DisplayName("盘点调账必须被排除在期间变动聚合之外（防自我引用）")
    void stocktakeIsExcluded() {
        Set<String> excluded = StockChangeTypeEnum.periodDeltaExcludedCodes();
        assertTrue(excluded.contains("STOCKTAKE"),
                "STOCKTAKE 若不排除，审核写入的调账流水会被当成业务变动重复计算");
    }

    @Test
    @DisplayName("正常业务类型一律不得排除（否则期间变动少算，正常出入库被当成盈亏）")
    void businessTypesAreNotExcluded() {
        Set<String> excluded = StockChangeTypeEnum.periodDeltaExcludedCodes();
        for (StockChangeTypeEnum t : new StockChangeTypeEnum[]{
                StockChangeTypeEnum.INPORT,
                StockChangeTypeEnum.OUTBOUND,
                StockChangeTypeEnum.REQUISITION,
                StockChangeTypeEnum.OUTBOUND_RETURN,
                StockChangeTypeEnum.OUTPORT,
                StockChangeTypeEnum.OTHER}) {
            assertFalse(excluded.contains(t.getCode()),
                    t + " 是正常业务变动，必须计入盘点期间净变动");
        }
    }

    @Test
    @DisplayName("排除集合规模受控：只有明确标记的类型才进入")
    void excludedSetIsMinimal() {
        long expected = 0;
        for (StockChangeTypeEnum t : StockChangeTypeEnum.values()) {
            if (t.isPeriodDeltaExcluded()) {
                expected++;
            }
        }
        assertEquals(expected, StockChangeTypeEnum.periodDeltaExcludedCodes().size(),
                "排除集合必须与枚举标记严格一致，不得手工维护出偏差");
    }

    @Test
    @DisplayName("of()：已知码还原为对应枚举，未知码兜底为 OTHER 而不抛异常")
    void ofResolvesKnownCodeAndFallsBack() {
        assertEquals(StockChangeTypeEnum.INPORT, StockChangeTypeEnum.of("INPORT"));
        assertEquals(StockChangeTypeEnum.STOCKTAKE, StockChangeTypeEnum.of("STOCKTAKE"));
        // 历史数据或外部写入的未知码不应导致库存操作失败
        assertEquals(StockChangeTypeEnum.OTHER, StockChangeTypeEnum.of("SOMETHING_NEW"));
        assertEquals(StockChangeTypeEnum.OTHER, StockChangeTypeEnum.of(null));
    }

    @Test
    @DisplayName("类型码唯一且非空（作为数据库 change_type 的取值契约）")
    void codesAreUniqueAndNonBlank() {
        Set<String> seen = new java.util.HashSet<>();
        for (StockChangeTypeEnum t : StockChangeTypeEnum.values()) {
            assertTrue(t.getCode() != null && !t.getCode().isEmpty(), t + " 的 code 不能为空");
            assertTrue(seen.add(t.getCode()), "类型码重复：" + t.getCode());
        }
    }
}
