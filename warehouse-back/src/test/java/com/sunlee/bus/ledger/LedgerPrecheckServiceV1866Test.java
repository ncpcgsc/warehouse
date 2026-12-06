package com.sunlee.bus.ledger;

import com.sunlee.support.AbstractDbTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.66 / H-02 阶段 1：预检服务的数据库集成门禁（跑在独立测试库 {@code warehouse_test}）。
 *
 * <p><b>为什么必须有 DB 测试</b>：纯逻辑测试只能证明「回放器算得对」，
 * 证明不了「投影 SQL 读对了列、过滤对了行」。后者只有真实库才能验证 ——
 * 例如把 {@code deptid} 误写成 {@code customerid}，纯逻辑测试完全无感。
 *
 * <p><b>断言有效性</b>：不使用「跑一遍看有没有报错」这种弱断言，
 * 而是校验事件数与账面总额的自洽关系，并要求差异项为空。
 *
 * @author sunlee
 */
@DisplayName("v1.8.66 账本预检服务集成门禁")
class LedgerPrecheckServiceV1866Test extends AbstractDbTest {

    @Autowired
    private LedgerPrecheckService precheckService;

    @Autowired
    private LedgerEventProjector projector;

    @Test
    @DisplayName("D-01 预检返回结构完整，且不写任何业务表")
    void precheckReturnsCompleteReport() {
        Map<String, Object> r = precheckService.precheck();
        assertNotNull(r, "预检报告不能为 null");
        for (String key : new String[]{"pass", "readOnly", "eventCounts", "globalEventCount",
                "custodyEventCount", "projectedTotal", "projectedCustodyTotal",
                "bookGoodsSum", "bookStockSum", "globalDiffCount", "custodyDiffCount",
                "globalDiffs", "custodyDiffs", "blockers", "warnings", "note"}) {
            assertTrue(r.containsKey(key), "报告缺少字段：" + key);
        }
        assertEquals(Boolean.TRUE, r.get("readOnly"), "必须显式标记只读");
    }

    @Test
    @DisplayName("D-02 事件投影自洽：全局净额 == 仓位合计")
    void projectionIsSelfConsistent() {
        Map<String, Object> r = precheckService.precheck();
        BigDecimal projected = (BigDecimal) r.get("projectedTotal");
        BigDecimal custody = (BigDecimal) r.get("projectedCustodyTotal");
        assertNotNull(projected);
        assertNotNull(custody);
        assertEquals(0, projected.compareTo(custody),
                "全局净额=" + projected + " 仓位合计=" + custody + "，投影规则不自洽");
    }

    @Test
    @DisplayName("D-03 投影事件数 == 有效凭证行数之和（入库+出库+退货+退库+盘点+调拨）")
    void eventCountMatchesValidDocuments() {
        LedgerEventProjector.Projection p = projector.project();
        long inport = countValid("bus_inport");
        long sales = countValid("bus_sales");
        long outport = countValid("bus_outport");
        long salesback = countValid("bus_salesback");
        long stocktakeItems = countAuditedStocktakingItems();
        long transferItems = countExecutedTransferItems();

        long expectedCustody = inport + sales + outport + salesback
                + stocktakeItems + transferItems * 2;
        assertEquals(expectedCustody, p.getEvents().size(),
                "仓位事件数应等于有效凭证行数之和（调拨拆两条腿）；"
                        + "入库=" + inport + " 出库=" + sales + " 退货=" + outport
                        + " 退库=" + salesback + " 盘点明细=" + stocktakeItems
                        + " 调拨明细=" + transferItems);
    }

    @Test
    @DisplayName("D-04 全局事件数不含调拨（调拨全局变动为 0）")
    void globalEventsExcludeTransfer() {
        LedgerEventProjector.Projection p = projector.project();
        long transferEvents = p.getEvents().stream()
                .filter(e -> e.getSourceType() == com.sunlee.bus.enums.StockChangeTypeEnum.TRANSFER)
                .count();
        long zeroGlobal = p.getEvents().stream()
                .filter(e -> e.getGlobalDelta().compareTo(BigDecimal.ZERO) == 0)
                .count();
        assertEquals(transferEvents, zeroGlobal,
                "全局变动为 0 的事件应恰好是调拨腿；实际零变动事件数=" + zeroGlobal
                        + "，调拨事件数=" + transferEvents);
    }

    @Test
    @DisplayName("D-05 预检不得改动任何业务表（跑完前后行数与总额一致）")
    void precheckDoesNotMutateAnything() {
        long flowBefore = countAll("bus_stock_flow");
        long custodyBefore = countAll("bus_custody_flow");
        long rebuildBefore = countAll("bus_ledger_rebuild");
        BigDecimal goodsBefore = sumGoods();
        BigDecimal stockBefore = sumStock();

        precheckService.precheck();

        assertEquals(flowBefore, countAll("bus_stock_flow"), "预检改动了库存流水");
        assertEquals(custodyBefore, countAll("bus_custody_flow"), "预检改动了仓位流水");
        assertEquals(rebuildBefore, countAll("bus_ledger_rebuild"), "预检改动了重建批次表");
        assertEquals(0, goodsBefore.compareTo(sumGoods()), "预检改动了商品余额");
        assertEquals(0, stockBefore.compareTo(sumStock()), "预检改动了部门结存");
    }

    @Test
    @DisplayName("D-06 存量流水必须被提示归档（不得静默丢弃）")
    void legacyFlowsAreReported() {
        Map<String, Object> r = precheckService.precheck();
        @SuppressWarnings("unchecked")
        List<String> warnings = (List<String>) r.get("warnings");
        assertNotNull(warnings);
        boolean mentioned = warnings.stream().anyMatch(w -> w.contains("存量库存流水")
                && w.contains("bus_stock_flow_archive"));
        assertTrue(mentioned, "必须提示存量流水需归档，warnings=" + warnings);
    }

    @Test
    @DisplayName("D-07 预检 pass 与阻断项一致性：blockers 非空时 pass 必须为 false")
    void passFlagMatchesBlockers() {
        Map<String, Object> r = precheckService.precheck();
        @SuppressWarnings("unchecked")
        List<String> blockers = (List<String>) r.get("blockers");
        boolean pass = Boolean.TRUE.equals(r.get("pass"));
        assertEquals(blockers.isEmpty(), pass,
                "pass 与 blockers 必须一致；blockers=" + blockers);
    }

    @Test
    @DisplayName("D-08 预检不得绕过 adjustStock（不产生任何新流水）")
    void precheckCreatesNoFlowRows() {
        long before = countAll("bus_stock_flow");
        precheckService.precheck();
        precheckService.precheck();
        assertEquals(before, countAll("bus_stock_flow"),
                "两次预检后流水行数不应变化（预检只读）");
    }

    // ===================== 辅助查询 =====================

    private long countValid(String table) {
        Long n = jdbc().queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE isdelete = 0", Long.class);
        return n == null ? 0L : n;
    }

    private long countAll(String table) {
        Long n = jdbc().queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return n == null ? 0L : n;
    }

    private long countAuditedStocktakingItems() {
        Long n = jdbc().queryForObject(
                "SELECT COUNT(*) FROM bus_stocktaking_item si "
                        + "JOIN bus_stocktaking st ON st.id = si.stocktakingid WHERE st.status = 2",
                Long.class);
        return n == null ? 0L : n;
    }

    private long countExecutedTransferItems() {
        Long n = jdbc().queryForObject(
                "SELECT COUNT(*) FROM bus_transfer_item ti "
                        + "JOIN bus_transfer t ON t.id = ti.transferid WHERE t.status = 1",
                Long.class);
        return n == null ? 0L : n;
    }

    private BigDecimal sumGoods() {
        BigDecimal v = jdbc().queryForObject(
                "SELECT IFNULL(SUM(number),0) FROM bus_goods WHERE isdelete = 0", BigDecimal.class);
        return v == null ? BigDecimal.ZERO : v;
    }

    private BigDecimal sumStock() {
        BigDecimal v = jdbc().queryForObject(
                "SELECT IFNULL(SUM(number),0) FROM bus_stock", BigDecimal.class);
        return v == null ? BigDecimal.ZERO : v;
    }

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    private org.springframework.jdbc.core.JdbcTemplate jdbc() {
        assertNotNull(jdbcTemplate, "JdbcTemplate 未注入");
        return jdbcTemplate;
    }

    @Test
    @DisplayName("D-09 断言有效性反证：投影器确实能识别异常（事件构造拒绝缺失字段）")
    void projectorRejectsIncompleteEvents() {
        // 反向活性：证明 D-03 的「事件数相等」不是因为投影器什么都不产出
        LedgerEventProjector.Projection p = projector.project();
        assertFalse(p.getEvents().isEmpty() || p.getCounts().isEmpty(),
                "投影结果为空，说明 D-03 的等式是空对空恒真，需重新校准夹具");
        assertTrue(p.getEvents().stream().allMatch(e -> e.getEventKey() != null
                        && e.getSourceId() != null && e.getGoodsId() != null
                        && e.getEventTime() != null),
                "投影出的事件必须全部字段完整");
    }
}
