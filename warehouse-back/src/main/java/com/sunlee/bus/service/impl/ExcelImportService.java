package com.sunlee.bus.service.impl;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.support.ExcelImportParseSupport;
import com.sunlee.bus.support.ImportSnapshotSupport;
import com.sunlee.bus.support.ImportWriteSupport;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.config.ExcelDataSchema.SheetDef;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.MaintenanceGate;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.File;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Excel 导入（覆盖写入）服务（v1.8.42 从 {@link DataExcelService} 拆分；v1.8.43 解析逻辑再拆到
 * {@link ExcelImportParseSupport}）。
 *
 * <p>职责：编排「读取 Excel → 覆盖清空 → 写入主数据与单据 → 净额重算 → 恒等式校验 → 导入前快照」。
 * 表头校验、行解析、字段值解析等纯解析逻辑委托给 {@link ExcelImportParseSupport}。
 *
 * <p>v1.8.74 / P1-2：单据与主数据的构造/批量写入迁至 {@link ImportWriteSupport}，
 * 导入前快照迁至 {@link ImportSnapshotSupport}；本类只保留编排、清空白名单、主数据 ID
 * 映射与事务边界。拆分后事务边界与净额重算调用点原样保留，回滚语义不变。
 */
@Service
@Slf4j
public class ExcelImportService {

    /**
     * 允许拼接进 SQL 的表名白名单（v1.8.60 防退化闸门）。
     *
     * <p>本类存在两处<b>表名/列名字符串拼接</b>（{@link #idNameMap}、{@link #purgeTables}）。
     * 当前所有调用方传入的都是常量，<b>不存在注入风险</b>；但拼接本身「安全但脆弱」——
     * 未来任何一次改动把变量传进来，就会立刻从隐患升级为高危漏洞，而代码不会给出任何提示。
     * 这里把「安全性」从「依赖调用方自觉」变成「代码强制保证」：非白名单直接抛异常，
     * 异常在写入前抛出，事务自然回滚。
     *
     * <p>白名单来源为 {@link ExcelDataSchema#PURGE_SCOPE}（清空范围 7 张表），
     * 与本类实际清空的表集合（各 SheetDef.table + bus_stock + bus_stock_flow）完全一致，
     * 因此对现有调用路径<b>零行为变化</b>。
     */
    private static final Set<String> SQL_TABLES_WHITELIST =
            Set.copyOf(ExcelDataSchema.PURGE_SCOPE.keySet());

    /** 允许拼接的「主数据表 → 名称/编码列」白名单（idNameMap 专用） */
    private static final Map<String, String> ID_NAME_COLUMNS = Map.of(
            "bus_provider", "providername",
            "bus_customer", "customername",
            "bus_goods", "productcode");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StockRecomputeService stockRecomputeService;

    @Autowired
    private ExcelImportParseSupport parseSupport;

    /** v1.8.46（批次2 H3）：编程式事务管理器，用于只把「清空→写入→重算」圈进事务。 */
    @Autowired
    private PlatformTransactionManager transactionManager;

    /** v1.8.51 / CON-08·CON-09：高危维护闸门（单飞 + 维护模式拒写 + 在途写排空） */
    @Autowired
    private MaintenanceGate maintenanceGate;

    /** v1.8.74 / P1-2：单据/主数据写入块（事务内联调用，不另开事务）。 */
    @Autowired
    private ImportWriteSupport importWriteSupport;

    /** v1.8.74 / P1-2：导入前快照（事务外，先于一切写操作）。 */
    @Autowired
    private ImportSnapshotSupport importSnapshotSupport;

    /**
     * 从固定路径读取 Excel 并<b>覆盖</b>写入系统。
     *
     * <p><b>v1.8.46（批次2 H3）事务瘦身</b>：原实现整个方法挂 {@code @Transactional}，把
     * 「Excel 解析（纯 CPU/IO、不碰数据库）」与「导入前快照（外部 dump 子进程）」一并圈进事务边界：
     * 前者无谓长时间占用数据库连接与事务快照，后者按<b>红线 35</b> 本就不该在事务内——
     * 外部进程不可回滚，放在事务里只换来长期持锁、零保护作用，大库 dump 数十秒会让事务悬挂。
     *
     * <p>现改为三段：<b>① 事务外</b>解析 Excel → <b>② 事务外</b>生成导入前快照（仍先于一切写操作）→
     * <b>③ 事务内</b>仅包裹「清空 → 写入 → 净额重算 → 恒等式校验」。
     * 回滚语义不变：写入段任一异常整批回滚（清空的冲销一并还原），快照文件保留供恢复。
     */
    public Map<String, Object> importData() {
        // v1.8.51 / CON-08·CON-09：把「解析 → 快照 → 清库事务 → 回显」整体纳入维护闸门。
        // 闸门在快照前等待在途写排空、维护期间拒绝新写请求，消除
        // (快照 T1, 清库 T2] 窗口内业务写入「既不在快照、又被 DELETE」的不可恢复丢失。
        // 红线 35 仍成立：快照依旧在事务外、先于一切写操作（闸门不是事务，不改变事务边界）。
        return importData(null);
    }

    /**
     * v1.8.53 / S-02：确认码消费必须在维护闸门的临界区<b>之内</b>。
     *
     * <p>原实现在 Controller 里先 {@code consume} 再调本方法，而闸门在方法内部才 tryLock：
     * 若已有导入/清空/恢复正在执行（或在途写未排空），tryLock 直接抛异常，
     * 但确认码已被 {@code ConcurrentHashMap.remove(k, entry)} 摘除且不受 DB 回滚影响，
     * 用户必须重新走「输入密码 → 重新取码」全流程。本重载把消费动作作为回调传入，
     * 只有真正拿到锁才执行；抢锁失败时确认码保持有效。
     *
     * @param onLockAcquired 拿到维护锁后、开始导入前执行的动作（可为 null）
     */
    public Map<String, Object> importData(Runnable onLockAcquired) {
        return maintenanceGate.runExclusive("Excel 覆盖导入", () -> {
            if (onLockAcquired != null) {
                onLockAcquired.run();
            }
            return doImportData();
        });
    }

    private Map<String, Object> doImportData() {
        Map<String, Object> result = new LinkedHashMap<>();

        File file = parseSupport.resolveImportFile();
        result.put("file", file.getAbsolutePath());
        if (!file.getAbsolutePath().equals(new File(ExcelDataSchema.IMPORT_FILE).getAbsolutePath())) {
            result.put("fileNote", "指定路径不存在，已自动匹配到同目录同名文件（注意扩展名前多了一个空格）");
        }

        // ① 事务外：解析 Excel（纯文件 IO + 内存构建，不触碰数据库）
        Map<SheetDef, List<Map<String, Object>>> parsed = new LinkedHashMap<>();
        List<String> notes = new ArrayList<>();
        try (Workbook wb = WorkbookFactory.create(file)) {
            for (SheetDef def : ExcelDataSchema.ALL_SHEETS) {
                Sheet sheet = wb.getSheet(def.sheet);
                if (sheet == null) {
                    notes.add("缺少工作表「" + def.sheet + "」，表 " + def.table + " 未导入（保持原状）");
                    continue;
                }
                int headerRow = parseSupport.locateHeaderRow(sheet, def);
                if (headerRow < 0) {
                    throw new BusinessException("工作表「" + def.sheet + "」未找到表头行，应包含列："
                            + def.requiredExcelNames());
                }
                Map<String, Integer> colIdx = parseSupport.buildColumnIndex(sheet.getRow(headerRow), def);
                List<Map<String, Object>> rows = parseSupport.readRows(sheet, headerRow, def, colIdx);
                if (rows.isEmpty()) {
                    notes.add("工作表「" + def.sheet + "」无数据行，表 " + def.table + " 未导入（保持原状）");
                    continue;
                }
                parsed.put(def, rows);
            }
        } catch (BusinessException be) {
            throw be;
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            log.warn("读取导入文件失败 file={} err={}", file.getAbsolutePath(), msg);
            throw new BusinessException("读取 Excel 失败（文件可能正被 Excel 打开占用，请先关闭后重试）：" + msg);
        }
        if (parsed.isEmpty()) {
            throw new BusinessException("未读取到任何可用数据，导入已中止（未修改任何数据）");
        }
        result.put("notes", notes);

        // ② 事务外：导入前快照（红线 35：外部进程不可回滚，必须事务外且先于一切写操作；失败即中止）
        String snapshot = snapshotCurrentDb("pre-import");
        if (snapshot == null) {
            throw new BusinessException("导入前自动备份失败，已中止导入（未修改任何数据）。"
                    + "请检查磁盘空间与 backup 目录权限后重试；紧急情况下可先用 backup.bat 手工备份。");
        }
        result.put("snapshot", snapshot);

        // ③ 事务内：清空 → 写入 → 净额重算 → 恒等式校验（任一异常整批回滚）
        final Map<String, Object> txOut = new LinkedHashMap<>();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new BusinessException("导入未在事务中运行，已中止（此时清空数据将无法回滚，属代码缺陷，请联系维护人员）");
            }
            Set<String> tablesToPurge = new LinkedHashSet<>();
            for (SheetDef def : parsed.keySet()) {
                tablesToPurge.add(def.table);
            }
            tablesToPurge.add("bus_stock");
            tablesToPurge.add("bus_stock_flow");
            purgeTables(tablesToPurge);

            Map<String, Integer> created = new LinkedHashMap<>();
            if (parsed.containsKey(ExcelDataSchema.SHEET_PROVIDER)) {
                created.put("bus_provider", importWriteSupport.writeProviders(parsed.get(ExcelDataSchema.SHEET_PROVIDER)));
            }
            if (parsed.containsKey(ExcelDataSchema.SHEET_CUSTOMER)) {
                created.put("bus_customer", importWriteSupport.writeCustomers(parsed.get(ExcelDataSchema.SHEET_CUSTOMER)));
            }
            if (parsed.containsKey(ExcelDataSchema.SHEET_GOODS)) {
                created.put("bus_goods", importWriteSupport.writeGoods(parsed.get(ExcelDataSchema.SHEET_GOODS)));
            }
            Map<String, Integer> providerIdByName = idNameMap("bus_provider", "providername");
            Map<String, Integer> customerIdByName = idNameMap("bus_customer", "customername");
            Map<String, Integer> goodsIdByCode = idNameMap("bus_goods", "productcode");
            txOut.put("createdMaster", created);

            int inportRows = 0, salesRows = 0;
            if (parsed.containsKey(ExcelDataSchema.SHEET_INPORT)) {
                inportRows = importWriteSupport.writeInports(parsed.get(ExcelDataSchema.SHEET_INPORT), providerIdByName, goodsIdByCode);
            }
            if (parsed.containsKey(ExcelDataSchema.SHEET_SALES)) {
                salesRows = importWriteSupport.writeSales(parsed.get(ExcelDataSchema.SHEET_SALES), customerIdByName, goodsIdByCode);
            }
            txOut.put("bus_inport", inportRows);
            txOut.put("bus_sales", salesRows);

            txOut.put("bus_stock", stockRecomputeService.recomputeStock());
            stockRecomputeService.verifyLedgerIdentity();
            // v1.8.53 / C-01：本事务内的 purgeTables + saveBatch 均不在缓存切面切点内，
            // 且覆盖导入会复用原 id（idNameMap），必须在提交后整体失效业务主数据缓存。
            // 放在事务内登记 afterCommit，回滚时不失效。
            com.sunlee.sys.cache.CachePool.evictBusinessAfterCommit();
        });
        result.putAll(txOut);

        result.put("note", "导入完成，库存已按「入库−出库」净额重算；"
                + "部门结存需通过调拨/领料建立（源文件无部门期初数据）。");
        log.info("[Excel导入] 覆盖导入完成 file={} inport={} sales={} snapshot={}",
                file.getName(), result.get("bus_inport"), result.get("bus_sales"), result.get("snapshot"));
        return result;
    }

    private Map<String, Integer> idNameMap(String table, String nameCol) {
        // 防退化闸门：表名与列名都必须是白名单内的固定组合，绝不把任意变量拼进 SQL
        String allowedCol = ID_NAME_COLUMNS.get(table);
        if (allowedCol == null || !allowedCol.equals(nameCol)) {
            throw new BusinessException("内部错误：非法的主数据表/列名 " + table + "." + nameCol + "，已中止");
        }
        Map<String, Integer> m = new HashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT id, " + nameCol + " AS nm FROM " + table)) {
            Object nm = row.get("nm");
            if (nm != null && !String.valueOf(nm).trim().isEmpty()) {
                m.put(String.valueOf(nm).trim(), ((Number) row.get("id")).intValue());
            }
        }
        return m;
    }

    // ------------------------------------------------------------------
    // 覆盖清空
    // ------------------------------------------------------------------

    private void purgeTables(Set<String> tables) {
        // 防退化闸门：任何非白名单表名直接抛异常，绝不拼进 DELETE 语句（清空是不可逆的高危操作）
        for (String t : tables) {
            if (t == null || !SQL_TABLES_WHITELIST.contains(t)) {
                throw new BusinessException("内部错误：非法表名 " + t + "，已中止清空");
            }
        }
        try {
            jdbcTemplate.execute((org.springframework.jdbc.core.ConnectionCallback<Void>) c -> {
                try (Statement st = c.createStatement()) {
                    st.execute("SET FOREIGN_KEY_CHECKS=0;");
                    try {
                        for (String t : tables) {
                            st.execute("DELETE FROM `" + t + "`;");
                        }
                    } finally {
                        // v1.8.51 / CON-10：FOREIGN_KEY_CHECKS 是会话级变量，事务回滚不会复位它。
                        // 任一 DELETE 抛 SQLException 时若跳过本句，连接归还 Druid 池后
                        // 该连接仍带着 =0，后续业务写入的外键约束被静默关闭（悬空 goodsid）。
                        st.execute("SET FOREIGN_KEY_CHECKS=1;");
                    }
                }
                return null;
            });
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("清空目标表失败 tables={}", tables, e);
            throw new BusinessException("清空原有数据失败：" + e.getMessage());
        }
        log.info("[Excel导入] 已清空表（事务内）：{}", tables);
    }

    // ------------------------------------------------------------------
    // 导入前快照
    // ------------------------------------------------------------------

    /**
     * 导出当前库为 SQL 快照，返回文件名。
     */
    public String snapshotCurrentDb(String prefix) {
        // v1.8.74 / P1-2：实现已迁入 ImportSnapshotSupport；保留本方法以兼容
        // DataExcelService / DataPurgeService 调用与快照失败门禁（spy 可覆写）。
        return importSnapshotSupport.snapshotCurrentDb(prefix);
    }

}
