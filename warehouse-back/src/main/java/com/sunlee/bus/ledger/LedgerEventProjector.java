package com.sunlee.bus.ledger;

import com.sunlee.bus.enums.StockChangeTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 凭证 → 事件投影器（v1.8.66 / H-02 阶段 1）。
 *
 * <p><b>职责</b>：把库中<b>全部有效库存凭证</b>投影成 {@link LedgerEvent} 序列，
 * 并同时收集「会导致重建失败」的阻断项。本类<b>只读</b>，不写任何业务表。
 *
 * <p><b>投影规则</b>（与审查报告附录 A.3 一致）：
 * <table border="1">
 *   <tr><th>来源</th><th>有效条件</th><th>公司总量</th><th>仓位</th><th>事件时间</th></tr>
 *   <tr><td>{@code bus_inport}</td><td>{@code isdelete=0}</td><td>+number</td><td>中心仓 +number</td><td>{@code inporttime}</td></tr>
 *   <tr><td>{@code bus_sales}</td><td>{@code isdelete=0}</td><td>-number</td><td>{@code deptid} 或中心仓 -number</td><td>{@code salestime}</td></tr>
 *   <tr><td>{@code bus_outport}</td><td>{@code isdelete=0}</td><td>-number</td><td>中心仓 -number</td><td>{@code outputtime}</td></tr>
 *   <tr><td>{@code bus_salesback}</td><td>{@code isdelete=0}</td><td>+number</td><td>{@code deptid} 或中心仓 +number</td><td>{@code salesbacktime}</td></tr>
 *   <tr><td>{@code bus_stocktaking_item}</td><td>主单 {@code status=2} 且 {@code diffnumber} 非空</td><td>+diffnumber</td><td>中心仓 +diffnumber</td><td>主单 {@code confirmtime}</td></tr>
 *   <tr><td>{@code bus_transfer_item}</td><td>主单 {@code status=1}</td><td>0</td><td>调出 -number / 调入 +number</td><td>主单 {@code confirmtime}</td></tr>
 *   <tr><td>{@code bus_requisition}</td><td>{@code status=1}</td><td colspan="2">不单独计数</td><td>由其生成的 {@code bus_sales} 计数</td></tr>
 * </table>
 *
 * <p><b>领料为什么不单独计数</b>：领料确认已经生成 {@code bus_sales} 行，
 * 再按 {@code bus_requisition_item} 计数会重复扣减。
 *
 * <p><b>盘点为什么用 {@code diffnumber} 而不是反推</b>：{@code diffnumber} 才是
 * 当时实际调账的数量；用当前余额反推会把「之后的业务变动」算进历史盘点差额。
 *
 * <p><b>{@code customerid} 不等同于 {@code deptid}</b>：现场 2893 条有效出库
 * {@code deptid} 全为 NULL 而 {@code customerid} 非空，结存集中在中心仓。
 * {@code customerid} 是业务归属（领用部门），{@code deptid} 才是仓位扣减字段；
 * 本投影器只读 {@code deptid}，绝不把 {@code customerid} 当仓位，
 * 否则会重写全部部门结存。
 *
 * @author sunlee
 */
@Service
@Slf4j
public class LedgerEventProjector {

    /** 阻断项单条上限，避免异常数据把报告撑爆 */
    private static final int MAX_BLOCKER_DETAIL = 50;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 投影结果：事件序列 + 阻断项 + 统计。 */
    public static final class Projection {
        private final List<LedgerEvent> events;
        private final List<String> blockers;
        private final List<String> warnings;
        private final Map<String, Integer> counts;

        Projection(List<LedgerEvent> events, List<String> blockers,
                   List<String> warnings, Map<String, Integer> counts) {
            this.events = events;
            this.blockers = blockers;
            this.warnings = warnings;
            this.counts = counts;
        }

        public List<LedgerEvent> getEvents() {
            return events;
        }

        /** 阻断项：任一非空即不得执行重建（fail-closed） */
        public List<String> getBlockers() {
            return blockers;
        }

        /** 提示项：不阻断，但需业务知晓 */
        public List<String> getWarnings() {
            return warnings;
        }

        /** 来源类型 → 事件数 */
        public Map<String, Integer> getCounts() {
            return counts;
        }
    }

    /**
     * 执行投影。
     *
     * @return 事件序列与阻断项；<b>即使存在阻断项也返回已投影的事件</b>，
     *         便于预检页面展示「能重建出多少、卡在哪里」
     */
    public Projection project() {
        List<LedgerEvent> events = new ArrayList<>();
        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        Map<String, Integer> counts = new java.util.LinkedHashMap<>();

        projectInport(events, blockers, seenKeys, counts);
        projectSales(events, blockers, seenKeys, counts);
        projectOutport(events, blockers, seenKeys, counts);
        projectSalesback(events, blockers, seenKeys, counts);
        projectStocktaking(events, blockers, seenKeys, counts);
        projectTransfer(events, blockers, seenKeys, counts);
        projectRequisitionWarnings(warnings);

        checkUnfinishedStocktaking(blockers);
        checkOrphanWatermarks(blockers);
        collectLegacyFlows(warnings);

        return new Projection(events, blockers, warnings, counts);
    }

    // ===================== 各凭证投影 =====================

    private void projectInport(List<LedgerEvent> events, List<String> blockers,
                               Set<String> seenKeys, Map<String, Integer> counts) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, goodsid, number, inporttime, operateperson FROM bus_inport WHERE isdelete = 0");
        for (Map<String, Object> r : rows) {
            String docId = str(r.get("id"));
            Integer goodsId = intOrNull(r.get("goodsid"));
            BigDecimal qty = decOrNull(r.get("number"));
            LocalDateTime t = timeOrNull(r.get("inporttime"));
            if (rejectIfInvalid(blockers, "入库", docId, goodsId, qty, t)) {
                continue;
            }
            String key = "INPORT:" + docId + ":" + goodsId;
            if (!seenKeys.add(key)) {
                addBlocker(blockers, "入库事件键重复（同一单号+商品出现多行）：" + key);
                continue;
            }
            events.add(LedgerEvent.builder()
                    .eventKey(key)
                    .sourceType(StockChangeTypeEnum.INPORT)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(qty)
                    .custody(LedgerReplay.CENTER_CUSTOMER_ID, qty)
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("入库（按现存凭证重建）")
                    .build());
            bump(counts, "INPORT");
        }
    }

    private void projectSales(List<LedgerEvent> events, List<String> blockers,
                              Set<String> seenKeys, Map<String, Integer> counts) {
        // 只读 deptid：customerid 是业务归属，不是仓位扣减字段（见类注释）
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, goodsid, number, salestime, deptid, operateperson FROM bus_sales WHERE isdelete = 0");
        for (Map<String, Object> r : rows) {
            String docId = str(r.get("id"));
            Integer goodsId = intOrNull(r.get("goodsid"));
            BigDecimal qty = decOrNull(r.get("number"));
            LocalDateTime t = timeOrNull(r.get("salestime"));
            if (rejectIfInvalid(blockers, "出库", docId, goodsId, qty, t)) {
                continue;
            }
            String key = "OUTBOUND:" + docId + ":" + goodsId;
            if (!seenKeys.add(key)) {
                addBlocker(blockers, "出库事件键重复（同一单号+商品出现多行）：" + key);
                continue;
            }
            Integer pos = intOrNull(r.get("deptid"));
            int custodyPos = pos != null ? pos : LedgerReplay.CENTER_CUSTOMER_ID;
            events.add(LedgerEvent.builder()
                    .eventKey(key)
                    .sourceType(StockChangeTypeEnum.OUTBOUND)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(qty.negate())
                    .custody(custodyPos, qty.negate())
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("出库（按现存凭证重建）")
                    .build());
            bump(counts, "OUTBOUND");
        }
    }

    private void projectOutport(List<LedgerEvent> events, List<String> blockers,
                                Set<String> seenKeys, Map<String, Integer> counts) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, goodsid, number, outputtime, operateperson FROM bus_outport WHERE isdelete = 0");
        for (Map<String, Object> r : rows) {
            String docId = str(r.get("id"));
            Integer goodsId = intOrNull(r.get("goodsid"));
            BigDecimal qty = decOrNull(r.get("number"));
            LocalDateTime t = timeOrNull(r.get("outputtime"));
            if (rejectIfInvalid(blockers, "退货出库", docId, goodsId, qty, t)) {
                continue;
            }
            String key = "OUTPORT:" + docId + ":" + goodsId;
            if (!seenKeys.add(key)) {
                addBlocker(blockers, "退货出库事件键重复：" + key);
                continue;
            }
            events.add(LedgerEvent.builder()
                    .eventKey(key)
                    .sourceType(StockChangeTypeEnum.OUTPORT)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(qty.negate())
                    .custody(LedgerReplay.CENTER_CUSTOMER_ID, qty.negate())
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("退货出库（按现存凭证重建）")
                    .build());
            bump(counts, "OUTPORT");
        }
    }

    private void projectSalesback(List<LedgerEvent> events, List<String> blockers,
                                  Set<String> seenKeys, Map<String, Integer> counts) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, goodsid, number, salesbacktime, deptid, operateperson FROM bus_salesback WHERE isdelete = 0");
        for (Map<String, Object> r : rows) {
            String docId = str(r.get("id"));
            Integer goodsId = intOrNull(r.get("goodsid"));
            BigDecimal qty = decOrNull(r.get("number"));
            LocalDateTime t = timeOrNull(r.get("salesbacktime"));
            if (rejectIfInvalid(blockers, "退库", docId, goodsId, qty, t)) {
                continue;
            }
            String key = "OUTBOUND_RETURN:" + docId + ":" + goodsId;
            if (!seenKeys.add(key)) {
                addBlocker(blockers, "退库事件键重复：" + key);
                continue;
            }
            Integer pos = intOrNull(r.get("deptid"));
            int custodyPos = pos != null ? pos : LedgerReplay.CENTER_CUSTOMER_ID;
            events.add(LedgerEvent.builder()
                    .eventKey(key)
                    .sourceType(StockChangeTypeEnum.OUTBOUND_RETURN)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(qty)
                    .custody(custodyPos, qty)
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("退库（按现存凭证重建）")
                    .build());
            bump(counts, "OUTBOUND_RETURN");
        }
    }

    private void projectStocktaking(List<LedgerEvent> events, List<String> blockers,
                                    Set<String> seenKeys, Map<String, Integer> counts) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT si.id AS itemid, si.stocktakingid, si.goodsid, si.diffnumber, "
                        + "st.confirmtime, st.operateperson "
                        + "FROM bus_stocktaking_item si JOIN bus_stocktaking st ON st.id = si.stocktakingid "
                        + "WHERE st.status = 2");
        for (Map<String, Object> r : rows) {
            String docId = str(r.get("stocktakingid"));
            Integer goodsId = intOrNull(r.get("goodsid"));
            BigDecimal diff = decOrNull(r.get("diffnumber"));
            LocalDateTime t = timeOrNull(r.get("confirmtime"));
            if (docId == null || docId.isBlank() || goodsId == null || t == null) {
                addBlocker(blockers, "已审核盘点明细缺少盘点单号/商品/审核时间：item="
                        + r.get("itemid"));
                continue;
            }
            if (diff == null) {
                // 已审核却没落差额：无法判断当时调了多少账，必须 fail-closed，
                // 绝不能用当前余额反推（会把之后的业务变动算进历史盘点）。
                addBlocker(blockers, "已审核盘点明细 diffnumber 为空，无法确定调账量：盘点单="
                        + docId + ", item=" + r.get("itemid"));
                continue;
            }
            String key = "STOCKTAKE:" + docId + ":" + r.get("itemid");
            if (!seenKeys.add(key)) {
                addBlocker(blockers, "盘点事件键重复：" + key);
                continue;
            }
            events.add(LedgerEvent.builder()
                    .eventKey(key)
                    .sourceType(StockChangeTypeEnum.STOCKTAKE)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(diff)
                    .custody(LedgerReplay.CENTER_CUSTOMER_ID, diff)
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("盘点调账（按现存凭证重建）")
                    .detailId(longOf(r.get("itemid")))
                    .build());
            bump(counts, "STOCKTAKE");
        }
    }

    private void projectTransfer(List<LedgerEvent> events, List<String> blockers,
                                 Set<String> seenKeys, Map<String, Integer> counts) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT ti.id AS itemid, ti.transferid, ti.goodsid, ti.number, "
                        + "t.fromcustomerid, t.tocustomerid, t.confirmtime, t.operateperson "
                        + "FROM bus_transfer_item ti JOIN bus_transfer t ON t.id = ti.transferid "
                        + "WHERE t.status = 1");
        for (Map<String, Object> r : rows) {
            String docId = str(r.get("transferid"));
            Integer goodsId = intOrNull(r.get("goodsid"));
            BigDecimal qty = decOrNull(r.get("number"));
            LocalDateTime t = timeOrNull(r.get("confirmtime"));
            Integer from = intOrNull(r.get("fromcustomerid"));
            Integer to = intOrNull(r.get("tocustomerid"));
            if (docId == null || docId.isBlank() || goodsId == null || qty == null
                    || t == null || from == null || to == null) {
                addBlocker(blockers, "已执行调拨明细缺少单号/商品/数量/时间/调出调入部门：item="
                        + r.get("itemid"));
                continue;
            }
            long itemId = longOf(r.get("itemid"));
            // 调拨是仓位间零和转移：公司总量变动为 0，拆成调出腿 + 调入腿两条事件
            String outKey = "TRANSFER:" + docId + ":" + itemId + ":OUT";
            String inKey = "TRANSFER:" + docId + ":" + itemId + ":IN";
            if (!seenKeys.add(outKey) || !seenKeys.add(inKey)) {
                addBlocker(blockers, "调拨事件键重复：" + outKey);
                continue;
            }
            events.add(LedgerEvent.builder()
                    .eventKey(outKey)
                    .sourceType(StockChangeTypeEnum.TRANSFER)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(BigDecimal.ZERO)
                    .custody(from, qty.negate())
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("调拨调出（按现存凭证重建）")
                    .detailId(itemId)
                    .build());
            events.add(LedgerEvent.builder()
                    .eventKey(inKey)
                    .sourceType(StockChangeTypeEnum.TRANSFER)
                    .sourceId(docId)
                    .goodsId(goodsId)
                    .globalDelta(BigDecimal.ZERO)
                    .custody(to, qty)
                    .eventTime(t)
                    .operator(str(r.get("operateperson")))
                    .remark("调拨调入（按现存凭证重建）")
                    .detailId(itemId)
                    .build());
            bump(counts, "TRANSFER");
        }
    }

    /**
     * 领料不产生事件（由其生成的 {@code bus_sales} 计数），但已确认领料若无法
     * 与出库单关联，就存在「重复扣减」或「漏扣」的风险，必须显式提示业务。
     */
    private void projectRequisitionWarnings(List<String> warnings) {
        Integer confirmed = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_requisition WHERE status = 1", Integer.class);
        if (confirmed != null && confirmed > 0) {
            warnings.add("存在已确认领料单 " + confirmed + " 张：领料不单独计数（由其生成的出库单计数），"
                    + "但 bus_sales 当前没有 requisitionid 关联字段，无法逐单校验是否一一对应；"
                    + "切换到重建写入前须先补关联字段或由业务确认。");
        }
    }

    // ===================== 阻断项检查 =====================

    private void checkUnfinishedStocktaking(List<String> blockers) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, title, status FROM bus_stocktaking WHERE status IN (0, 1)");
        for (Map<String, Object> r : rows) {
            addBlocker(blockers, "存在未完结盘点单（账面快照基于旧账本，重建后失效）：id="
                    + r.get("id") + ", 状态=" + r.get("status") + ", 名称=" + r.get("title")
                    + "；须先完成审核或显式作废");
        }
    }

    private void checkOrphanWatermarks(List<String> blockers) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT w.stocktakingid, w.snap_flow_id, w.submit_flow_id "
                        + "FROM bus_stocktaking_watermark w "
                        + "LEFT JOIN bus_stocktaking st ON st.id = w.stocktakingid "
                        + "WHERE st.id IS NULL");
        for (Map<String, Object> r : rows) {
            addBlocker(blockers, "孤儿盘点水位（父单已不存在，仍指向旧流水）：盘点单="
                    + r.get("stocktakingid") + ", snap=" + r.get("snap_flow_id")
                    + ", submit=" + r.get("submit_flow_id") + "；须先归档后清理");
        }
    }

    /**
     * 存量流水必须先归档再重建。
     *
     * <p>现有 {@code bus_stock_flow} 行是历史真实写入，其中无法映射到现存凭证的部分
     * （例如已被物理删除的单据）一旦直接丢弃，账本就静默失去一段历史。
     * 这里只做提示与计数；真正的归档动作在 v1.8.67 的写入阶段执行。
     */
    private void collectLegacyFlows(List<String> warnings) {
        Integer rows = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bus_stock_flow", Integer.class);
        BigDecimal net = jdbcTemplate.queryForObject(
                "SELECT IFNULL(SUM(change_number),0) FROM bus_stock_flow", BigDecimal.class);
        warnings.add("存量库存流水 " + (rows == null ? 0 : rows) + " 行、净额 "
                + (net == null ? BigDecimal.ZERO : net)
                + "：重建前必须整表归档到 bus_stock_flow_archive，不得直接删除。");
    }

    // ===================== 工具方法 =====================

    /**
     * 校验单据行是否可投影；任一关键字段缺失即记为阻断项并返回 true（调用方跳过该行）。
     */
    private boolean rejectIfInvalid(List<String> blockers, String label, String docId,
                                    Integer goodsId, BigDecimal qty, LocalDateTime t) {
        List<String> missing = new ArrayList<>();
        if (docId == null || docId.isBlank()) {
            missing.add("单号");
        }
        if (goodsId == null) {
            missing.add("商品ID");
        }
        if (qty == null) {
            missing.add("数量");
        }
        if (t == null) {
            missing.add("业务时间");
        }
        if (missing.isEmpty()) {
            return false;
        }
        addBlocker(blockers, label + "凭证缺少" + String.join("/", missing) + "：单号=" + docId);
        return true;
    }

    private static void addBlocker(List<String> blockers, String msg) {
        if (blockers.size() < MAX_BLOCKER_DETAIL) {
            blockers.add(msg);
        } else if (blockers.size() == MAX_BLOCKER_DETAIL) {
            blockers.add("……阻断项超过 " + MAX_BLOCKER_DETAIL + " 条，已截断");
        }
    }

    private static void bump(Map<String, Integer> counts, String type) {
        counts.merge(type, 1, Integer::sum);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Integer intOrNull(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : Integer.valueOf(s);
    }

    private static long longOf(Object o) {
        Integer i = intOrNull(o);
        return i == null ? 0L : i.longValue();
    }

    private static BigDecimal decOrNull(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof BigDecimal bd) {
            return bd;
        }
        if (o instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : new BigDecimal(s);
    }

    private static LocalDateTime timeOrNull(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        if (o instanceof java.time.LocalDateTime ldt) {
            return ldt;
        }
        if (o instanceof java.util.Date d) {
            return LocalDateTime.ofInstant(d.toInstant(), java.time.ZoneId.systemDefault());
        }
        return null;
    }
}
