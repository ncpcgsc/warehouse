package com.sunlee.bus.service.impl;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.entity.BusStock;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.sys.cache.CachePool;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 库存净额重算服务（v1.8.42 从 {@link DataExcelService} 拆分）。
 *
 * <p>职责：按「入库 − 出库」净额重算 bus_goods.number 与 bus_stock 中心仓结存，
 * 并校验 Σbus_stock == Σbus_goods 恒等式①。
 */
@Service
@Slf4j
public class StockRecomputeService {

    /** 中心仓：净额重算时全部结存集中记入 */
    private static final int CENTER = ExcelDataSchema.CENTER_CUSTOMER_ID;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private BusStockMapper busStockMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 净额重算：{@code bus_goods.number = Σ入库 − Σ出库}，结存集中记入中心仓。
     */
    public int recomputeStock() {
        Map<Integer, BigDecimal> inQty = sumByGoods("bus_inport");
        Map<Integer, BigDecimal> outQty = sumByGoods("bus_sales");

        Set<Integer> goodsIds = new LinkedHashSet<>();
        goodsIds.addAll(inQty.keySet());
        goodsIds.addAll(outQty.keySet());

        List<Goods> goodsUpdates = new ArrayList<>();
        List<BusStock> stocks = new ArrayList<>();
        for (Integer gid : goodsIds) {
            BigDecimal net = inQty.getOrDefault(gid, BigDecimal.ZERO)
                    .subtract(outQty.getOrDefault(gid, BigDecimal.ZERO));
            Goods g = new Goods();
            g.setId(gid);
            g.setNumber(net);
            goodsUpdates.add(g);

            BusStock s = new BusStock();
            s.setGoodsId(gid);
            s.setCustomerId(CENTER);
            s.setNumber(net);
            stocks.add(s);
        }
        if (!goodsUpdates.isEmpty()) {
            goodsService.updateBatchById(goodsUpdates, 1000);
            // M1：缓存失效 —— updateBatchById 不在 BusinessCacheAspect 切点内（切点仅匹配
            // GoodsServiceImpl.updateById），导入后 goods:{id} 缓存会陈旧最长 30 分钟。
            // 重算完成后按 id 批量失效，下次读取自动回填净额最新值。
            evictGoodsCache(goodsUpdates);
        }
        if (!stocks.isEmpty()) {
            List<Object[]> args = new ArrayList<>(stocks.size());
            for (BusStock s : stocks) {
                args.add(new Object[]{s.getGoodsId(), s.getCustomerId(), s.getNumber()});
            }
            jdbcTemplate.batchUpdate(
                    "INSERT INTO bus_stock (goods_id, customer_id, number) VALUES (?,?,?)", args);
        }
        log.info("[Excel导入] 净额重算完成 goods={} stockRows={}", goodsUpdates.size(), stocks.size());
        return stocks.size();
    }

    /**
     * v1.8.35：账本恒等式①校验。
     */
    public void verifyLedgerIdentity() {
        BigDecimal stockSum = querySum("SELECT IFNULL(SUM(number),0) FROM bus_stock");
        BigDecimal goodsSum = querySum("SELECT IFNULL(SUM(number),0) FROM bus_goods WHERE isdelete = 0");
        if (stockSum.compareTo(goodsSum) != 0) {
            log.error("[Excel导入] 恒等式校验失败 Σstock={} Σgoods={}", stockSum, goodsSum);
            throw new BusinessException("导入后账本恒等式校验失败：Σbus_stock=" + stockSum
                    + " ≠ Σbus_goods=" + goodsSum + "，本次导入已回滚");
        }
        log.info("[Excel导入] 恒等式校验通过 Σstock=Σgoods={}", stockSum);

        // v1.8.77：期初单据双字段同源校验（fail-closed）。
        // month 管「按月份清空」白名单，paytype 管报表期初行归集；两者必须同时为「期初」或同时不是。
        // 历史 bug：Excel 覆盖导入只落了 month='期初' 而漏落 paytype → 报表期初行显示 0、
        // 期初金额被并入首个自然月。写入侧已修复，这里再加一道事务内闸门：
        // 未来任何新写入路径若再次破坏同源性，导入直接回滚，不再静默产出错误报表。
        Object badRaw = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bus_inport WHERE isdelete=0 AND "
                + "((month='期初' AND IFNULL(paytype,'')<>'期初') "
                + " OR (month<>'期初' AND paytype='期初'))", Object.class);
        long mismatched = badRaw == null ? 0 : Long.parseLong(badRaw.toString());
        if (mismatched > 0) {
            log.error("[账本校验] 期初字段同源校验失败，不一致行数={}（month 与 paytype 必须同为期初或同时非期初）",
                    mismatched);
            throw new BusinessException("期初单据字段校验失败：发现 " + mismatched
                    + " 行 month 与 paytype 不一致（期初行必须同时落月='期初'及付款方式='期初'），本次导入已回滚");
        }
        log.debug("[账本校验] 期初字段同源校验通过（不一致 0 行）");
    }

    private BigDecimal querySum(String sql) {
        Object v = jdbcTemplate.queryForObject(sql, Object.class);
        return v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
    }

    /** 按商品汇总单据数量。 */
    private Map<Integer, BigDecimal> sumByGoods(String table) {
        Map<Integer, BigDecimal> m = new HashMap<>();
        for (Map<String, Object> r : jdbcTemplate.queryForList(
                "SELECT goodsid AS gid, SUM(number) AS q FROM " + table
                        + " WHERE isdelete=0 GROUP BY goodsid")) {
            m.put(toInt(r.get("gid")), toBd(r.get("q")));
        }
        return m;
    }

    private int toInt(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }

    private BigDecimal toBd(Object o) {
        if (o == null) return BigDecimal.ZERO;
        return o instanceof BigDecimal bd ? bd : new BigDecimal(String.valueOf(o));
    }

    /**
     * M1：失效商品缓存。键格式 {@code goods:{id}}，与 {@code BusinessCacheAspect.CACHE_GOODS_PREFIX} 对齐。
     * 仅按需移除受影响键（避免全量清空误伤并发读），并兼容商品 id 为 null 的脏行。
     */
    private void evictGoodsCache(List<Goods> goodsUpdates) {
        try {
            java.util.List<String> keys = new java.util.ArrayList<>();
            for (Goods g : goodsUpdates) {
                if (g != null && g.getId() != null) {
                    keys.add("goods:" + g.getId());
                }
            }
            if (keys.isEmpty()) {
                return;
            }
            // v1.8.53 / C-01：原实现在事务内立即 cache.remove，回滚时白清且放大并发回填窗口。
            // 收敛到 CacheTxSupport 的统一语义：活跃事务中登记 afterCommit，无事务时立即执行。
            com.sunlee.sys.cache.CacheTxSupport.evictAfterCommit(CachePool.CACHE_CONTAINER, keys);
            log.info("[Excel导入] 已登记商品缓存失效 {} 个键（事务提交后执行）", keys.size());
        } catch (Exception e) {
            // 缓存失效失败不影响主流程，仅记录
            log.warn("[Excel导入] 失效商品缓存异常（不影响数据一致性）", e);
        }
    }
}
