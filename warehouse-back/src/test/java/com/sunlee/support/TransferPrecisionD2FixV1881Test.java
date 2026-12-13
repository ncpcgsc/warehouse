package com.sunlee.support;

import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.service.impl.TransferServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.81 / D2：结存余额的 Number→BigDecimal 转换不得经 double 中转丢精度。
 *
 * <p>背景：{@code preloadFromBalances} / {@code preloadBalancesNullable} 的 converter
 * 用 {@code BigDecimal.valueOf(((Number) number).doubleValue())}。当驱动返回 Long /
 * BigInteger 大整数（超过 double 的 15~17 位有效数字）或高精度小数时，double 中转会
 * 静默丢精度。项目已有正确工具 {@code SqlRowReader.decimalOf} / {@code decimalOrNull}
 * （toString→new BigDecimal(String)），本断言锁定修复后的无损语义。
 *
 * <p>期望值由测试独立给出（不是从实现反推）；同时保留 O4 的 null/归零语义断言，
 * 确保修复精度时不抹平「无结存行归一 0」与「保留 null」的差别。
 */
class TransferPrecisionD2FixV1881Test {

    /** 2^53+1，double 无法精确表示（会变成 9007199254740992） */
    private static final long BIG = 9007199254740993L;
    private static final String BIG_EXACT = "9007199254740993";

    @Test
    void preloadFromBalances_preservesLargeLongWithoutDoubleLoss() throws Exception {
        TransferServiceImpl svc = svcWithNumber(BIG);
        Method from = TransferServiceImpl.class.getDeclaredMethod(
                "preloadFromBalances", List.class, Integer.class);
        from.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> map = (Map<Integer, BigDecimal>) from.invoke(svc, items(), 999999);

        assertEquals(0, new BigDecimal(BIG_EXACT).compareTo(map.get(1)),
                "Long 大整数结存必须精确保留，不得经 double 中转（期望 " + BIG_EXACT + "，实际 " + map.get(1) + "）");
    }

    @Test
    void preloadBalancesNullable_preservesLargeLongWithoutDoubleLoss() throws Exception {
        TransferServiceImpl svc = svcWithNumber(BIG);
        Method nullable = TransferServiceImpl.class.getDeclaredMethod(
                "preloadBalancesNullable", List.class, Integer.class);
        nullable.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> map = (Map<Integer, BigDecimal>) nullable.invoke(svc, items(), 999999);

        assertEquals(0, new BigDecimal(BIG_EXACT).compareTo(map.get(1)),
                "Long 大整数结存必须精确保留（nullable 分支）");
    }

    /** 语义不漂移：number=null 行，from 归一为 0，nullable 保留 null。 */
    @Test
    void nullSemantics_preserved() throws Exception {
        TransferServiceImpl svc = svcWithNumber(null);
        Method from = TransferServiceImpl.class.getDeclaredMethod(
                "preloadFromBalances", List.class, Integer.class);
        from.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> mapZero = (Map<Integer, BigDecimal>) from.invoke(svc, items(), 999999);
        assertEquals(0, BigDecimal.ZERO.compareTo(mapZero.get(1)),
                "from 分支：number=null 行归一为 0");

        Method nullable = TransferServiceImpl.class.getDeclaredMethod(
                "preloadBalancesNullable", List.class, Integer.class);
        nullable.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> mapNull = (Map<Integer, BigDecimal>) nullable.invoke(svc, items(), 999999);
        assertNull(mapNull.get(1), "nullable 分支：number=null 行保留 null");
    }

    private static TransferServiceImpl svcWithNumber(Object number) {
        BusStockMapper mapper = mock(BusStockMapper.class);
        Map<String, Object> row = new HashMap<>();
        row.put("goodsId", 1);
        row.put("number", number);
        when(mapper.listBalances(any(), anyInt())).thenReturn(Arrays.asList(row));
        TransferServiceImpl svc = new TransferServiceImpl();
        ReflectionTestUtils.setField(svc, "busStockMapper", mapper);
        return svc;
    }

    private static List<TransferItem> items() {
        TransferItem i = new TransferItem();
        i.setGoodsid(1);
        return Arrays.asList(i);
    }
}
