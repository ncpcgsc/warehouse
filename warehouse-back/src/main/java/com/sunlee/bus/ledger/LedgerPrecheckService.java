package com.sunlee.bus.ledger;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 账本重建只读预检（v1.8.66 / H-02 阶段 1）。
 *
 * <p><b>本版不写任何业务表</b>：只做「凭证投影 → 回放 → 与当前账本比对」，
 * 输出事件计数、阻断项、预计终态与差异明细。覆盖导入仍走 v1.8.65 的旧逻辑，
 * 本服务与 {@code ExcelImportService} 之间<b>没有任何调用关系</b>
 * （由 {@code LedgerRebuildV1866Test} 反向断言锁死）。
 *
 * <p><b>为什么预检必须独立成端点</b>：dry-run 的价值在于「在破坏性操作之前
 * 就能看到会丢什么」。若把它塞进导入流程内部，一旦预检发现问题，
 * 事务已经开始了清空，回滚成本与风险都远高于事前只读检查。
 *
 * <p><b>差异为什么重要</b>：{@code Σbus_stock == Σbus_goods} 这条恒等式
 * 无法发现本类缺陷 —— 旧导入把两者从同一份净额同时写出，天然相等。
 * 真正能发现问题的是「逐商品、逐仓位」地把事件投影结果与账面余额比对。
 *
 * @author sunlee
 */
@Service
@Slf4j
public class LedgerPrecheckService {

    /** 差异明细上限，避免异常数据把响应撑爆 */
    private static final int MAX_DIFF_DETAIL = 50;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private LedgerEventProjector projector;

    /**
     * 执行只读预检。
     *
     * @return 预检报告；{@code pass=false} 表示存在阻断项，<b>不得</b>执行重建
     */
    @Transactional(readOnly = true)
    public Map<String, Object> precheck() {
        LedgerEventProjector.Projection p = projector.project();
        List<String> blockers = new ArrayList<>(p.getBlockers());
        List<String> warnings = new ArrayList<>(p.getWarnings());

        LedgerReplay.Result replay;
        try {
            replay = LedgerReplay.replay(p.getEvents());
        } catch (IllegalStateException e) {
            // 事件键重复属于投影缺陷，必须 fail-closed，不能退化成「少记几笔」
            blockers.add("回放失败：" + e.getMessage());
            Map<String, Object> failed = new LinkedHashMap<>();
            failed.put("pass", false);
            failed.put("blockers", blockers);
            failed.put("warnings", warnings);
            failed.put("eventCounts", p.getCounts());
            return failed;
        }

        blockers.addAll(replay.getFinalNegative());

        // —— 与当前账本逐项比对 ——
        Map<Integer, BigDecimal> bookGlobal = loadBookGlobal();
        Map<LedgerReplay.CustodyKey, BigDecimal> bookCustody = loadBookCustody();

        List<Map<String, Object>> globalDiffs = diffGlobal(replay.getGlobalFinal(), bookGlobal);
        List<Map<String, Object>> custodyDiffs = diffCustody(replay.getCustodyFinal(), bookCustody);

        BigDecimal projectedTotal = replay.globalNetTotal();
        BigDecimal custodyTotal = replay.custodyNetTotal();
        BigDecimal bookGoodsSum = sum(bookGlobal.values());
        BigDecimal bookStockSum = sum(bookCustody.values());

        // 事件投影自身必须自洽：全局净额 == 仓位合计
        if (projectedTotal.compareTo(custodyTotal) != 0) {
            blockers.add("事件投影不自洽：全局净额 " + projectedTotal
                    + " ≠ 仓位合计 " + custodyTotal + "（投影规则有缺陷）");
        }
        if (!globalDiffs.isEmpty()) {
            blockers.add("逐商品「事件投影」与「账面余额」不一致 " + globalDiffs.size() + " 项");
        }
        if (!custodyDiffs.isEmpty()) {
            blockers.add("逐仓位「事件投影」与「部门结存」不一致 " + custodyDiffs.size() + " 项");
        }

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("pass", blockers.isEmpty());
        report.put("readOnly", true);
        report.put("eventCounts", p.getCounts());
        report.put("globalEventCount", countGlobalEvents(p.getEvents()));
        report.put("custodyEventCount", p.getEvents().size());
        report.put("projectedTotal", projectedTotal);
        report.put("projectedCustodyTotal", custodyTotal);
        report.put("bookGoodsSum", bookGoodsSum);
        report.put("bookStockSum", bookStockSum);
        report.put("globalDiffCount", globalDiffs.size());
        report.put("custodyDiffCount", custodyDiffs.size());
        report.put("globalDiffs", truncate(globalDiffs));
        report.put("custodyDiffs", truncate(custodyDiffs));
        report.put("blockers", blockers);
        report.put("warnings", warnings);
        report.put("transientNegativeNotes", replay.getTransientNegativeNotes());
        report.put("note", "本预检为只读：不写任何业务表，不触发覆盖导入。"
                + "覆盖导入当前仍使用 v1.8.65 的「入库−出库」净额重算逻辑。");
        return report;
    }

    // ===================== 账本读取与比对 =====================

    /** 当前账面公司总量：{@code bus_goods.number}（仅未删除商品）。 */
    private Map<Integer, BigDecimal> loadBookGlobal() {
        Map<Integer, BigDecimal> m = new TreeMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT id, IFNULL(number,0) AS n FROM bus_goods WHERE isdelete = 0")) {
            Integer id = intOf(r.get("id"));
            if (id != null) {
                m.put(id, dec(r.get("n")));
            }
        }
        return m;
    }

    /** 当前部门结存：{@code bus_stock(goods_id, customer_id)}。 */
    private Map<LedgerReplay.CustodyKey, BigDecimal> loadBookCustody() {
        Map<LedgerReplay.CustodyKey, BigDecimal> m = new TreeMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT goods_id, customer_id, IFNULL(number,0) AS n FROM bus_stock")) {
            Integer gid = intOf(r.get("goods_id"));
            Integer cid = intOf(r.get("customer_id"));
            if (gid != null && cid != null) {
                m.put(new LedgerReplay.CustodyKey(gid, cid), dec(r.get("n")));
            }
        }
        return m;
    }

    private List<Map<String, Object>> diffGlobal(Map<Integer, BigDecimal> projected,
                                                 Map<Integer, BigDecimal> book) {
        List<Map<String, Object>> diffs = new ArrayList<>();
        for (Map.Entry<Integer, BigDecimal> e : projected.entrySet()) {
            BigDecimal b = book.getOrDefault(e.getKey(), BigDecimal.ZERO);
            if (e.getValue().compareTo(b) != 0) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("goodsId", e.getKey());
                d.put("projected", e.getValue());
                d.put("book", b);
                d.put("diff", e.getValue().subtract(b));
                diffs.add(d);
            }
        }
        // 反向：账面有余额但投影完全没有该商品的事件
        for (Map.Entry<Integer, BigDecimal> e : book.entrySet()) {
            if (!projected.containsKey(e.getKey()) && e.getValue().compareTo(BigDecimal.ZERO) != 0) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("goodsId", e.getKey());
                d.put("projected", BigDecimal.ZERO);
                d.put("book", e.getValue());
                d.put("diff", e.getValue().negate());
                d.put("note", "账面有余额但无任何有效凭证事件");
                diffs.add(d);
            }
        }
        return diffs;
    }

    private List<Map<String, Object>> diffCustody(Map<LedgerReplay.CustodyKey, BigDecimal> projected,
                                                  Map<LedgerReplay.CustodyKey, BigDecimal> book) {
        List<Map<String, Object>> diffs = new ArrayList<>();
        for (Map.Entry<LedgerReplay.CustodyKey, BigDecimal> e : projected.entrySet()) {
            BigDecimal b = book.getOrDefault(e.getKey(), BigDecimal.ZERO);
            if (e.getValue().compareTo(b) != 0) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("goodsId", e.getKey().getGoodsId());
                d.put("customerId", e.getKey().getCustomerId());
                d.put("projected", e.getValue());
                d.put("book", b);
                d.put("diff", e.getValue().subtract(b));
                diffs.add(d);
            }
        }
        for (Map.Entry<LedgerReplay.CustodyKey, BigDecimal> e : book.entrySet()) {
            if (!projected.containsKey(e.getKey()) && e.getValue().compareTo(BigDecimal.ZERO) != 0) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("goodsId", e.getKey().getGoodsId());
                d.put("customerId", e.getKey().getCustomerId());
                d.put("projected", BigDecimal.ZERO);
                d.put("book", e.getValue());
                d.put("diff", e.getValue().negate());
                d.put("note", "账面有结存但无任何有效凭证事件");
                diffs.add(d);
            }
        }
        return diffs;
    }

    /** 全局事件数：调拨的全局变动为 0，不计入全局流水。 */
    private int countGlobalEvents(List<LedgerEvent> events) {
        int n = 0;
        for (LedgerEvent e : events) {
            if (e.getGlobalDelta().compareTo(BigDecimal.ZERO) != 0) {
                n++;
            }
        }
        return n;
    }

    private static List<Map<String, Object>> truncate(List<Map<String, Object>> list) {
        if (list.size() <= MAX_DIFF_DETAIL) {
            return list;
        }
        List<Map<String, Object>> out = new ArrayList<>(list.subList(0, MAX_DIFF_DETAIL));
        Map<String, Object> tail = new LinkedHashMap<>();
        tail.put("truncated", true);
        tail.put("totalDiffs", list.size());
        out.add(tail);
        return out;
    }

    private static BigDecimal sum(Iterable<BigDecimal> values) {
        BigDecimal s = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            s = s.add(v);
        }
        return s;
    }

    private static Integer intOf(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : Integer.valueOf(s);
    }

    private static BigDecimal dec(Object o) {
        if (o == null) {
            return BigDecimal.ZERO;
        }
        if (o instanceof BigDecimal bd) {
            return bd;
        }
        if (o instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? BigDecimal.ZERO : new BigDecimal(s);
    }
}
