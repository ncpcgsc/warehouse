package com.sunlee.bus.ledger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * v1.8.74 / P1-3：LedgerEventProjector 行为测试（此前仅有静态门禁与重建测试）。
 *
 * <p>本测试用 mock JdbcTemplate 驱动 {@link LedgerEventProjector#project()}，
 * 验证三个核心行为：① 有效入库行投影成事件且计数正确；
 * ② 同一单号+商品重复行被识别为 blocker 且不产生重复事件；
 * ③ 即使存在 blocker，已投影事件仍返回（预检页面需要"能看到重建出多少"）。
 *
 * <p><b>只读约束</b>：project() 全为 SELECT，不触发任何账本写入，符合 GATE-01。
 *
 * @author sunlee
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("v1.8.74：账本事件投影行为测试")
class LedgerEventProjectorBehaviorV1874Test {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private LedgerEventProjector projector;

    private static Map<String, Object> inportRow(String id, int goodsId, String number) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", id);
        r.put("goodsid", goodsId);
        r.put("number", new BigDecimal(number));
        r.put("inporttime", LocalDateTime.of(2026, 1, 15, 10, 0));
        r.put("operateperson", "qa");
        return r;
    }

    @Test
    @DisplayName("T-01 ★ 有效入库行投影成事件，globalDelta=数量、custody 落中心仓")
    void validInportProjectsOneEvent() {
        // 默认：所有 SQL 返回空
        when(jdbcTemplate.queryForList(anyString())).thenReturn(new ArrayList<>());
        // 入库 SQL 特化：两行不同单号
        when(jdbcTemplate.queryForList("SELECT id, goodsid, number, inporttime, operateperson FROM bus_inport WHERE isdelete = 0"))
                .thenReturn(List.of(inportRow("IN-001", 100, "10.5"), inportRow("IN-002", 200, "3")));

        LedgerEventProjector.Projection p = projector.project();

        assertEquals(2, p.getEvents().size(), "两条不同单号应投影成两个事件");
        assertEquals(0, p.getBlockers().size(), "合法数据不应产生阻断项");
        assertEquals(Integer.valueOf(2), p.getCounts().get("INPORT"));
        LedgerEvent e0 = p.getEvents().get(0);
        assertEquals(0, new BigDecimal("10.5").compareTo(e0.getGlobalDelta()), "globalDelta 应等于入库数量");
        assertEquals(Integer.valueOf(999999), e0.getCustodyCustomerId(), "入库 custody 应落中心仓 999999");
        assertEquals(0, new BigDecimal("10.5").compareTo(e0.getCustodyDelta()));
    }

    @Test
    @DisplayName("T-02 ★ 同一单号+商品重复行：产生 blocker 且不重复投影事件")
    void duplicateEventKeyBecomesBlocker() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(new ArrayList<>());
        // 两行同 id 同 goodsid → eventKey 重复
        when(jdbcTemplate.queryForList("SELECT id, goodsid, number, inporttime, operateperson FROM bus_inport WHERE isdelete = 0"))
                .thenReturn(List.of(inportRow("IN-DUP", 100, "5"), inportRow("IN-DUP", 100, "7")));

        LedgerEventProjector.Projection p = projector.project();

        assertEquals(1, p.getEvents().size(), "重复键只应投影一次");
        assertEquals(1, p.getBlockers().size(), "重复键应产生一个 blocker");
        assertTrue(p.getBlockers().get(0).contains("重复"), "blocker 文案应说明重复：" + p.getBlockers());
        assertEquals(Integer.valueOf(1), p.getCounts().get("INPORT"));
    }

    @Test
    @DisplayName("T-03 ★ 存在 blocker 时仍返回已投影事件（预检可见性）")
    void returnsEventsEvenWithBlockers() {
        when(jdbcTemplate.queryForList(anyString())).thenReturn(new ArrayList<>());
        // 一行 goodsid=null 会被拒绝（rejectIfInvalid），一行合法
        Map<String, Object> bad = inportRow("IN-BAD", 100, "5");
        bad.put("goodsid", null);
        when(jdbcTemplate.queryForList("SELECT id, goodsid, number, inporttime, operateperson FROM bus_inport WHERE isdelete = 0"))
                .thenReturn(List.of(bad, inportRow("IN-OK", 200, "2")));

        LedgerEventProjector.Projection p = projector.project();

        assertFalse(p.getBlockers().isEmpty(), "非法行应产生 blocker");
        assertEquals(1, p.getEvents().size(), "合法行仍应投影，不能被 blocker 吞掉");
        assertEquals("INPORT:IN-OK:200", p.getEvents().get(0).getEventKey());
    }
}
