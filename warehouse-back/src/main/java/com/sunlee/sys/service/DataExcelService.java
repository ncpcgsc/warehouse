package com.sunlee.sys.service;

import com.sunlee.bus.service.impl.ExcelImportService;
import com.sunlee.bus.service.impl.StockRecomputeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Excel 数据备份 / 导入门面服务（v1.8.42 重构为薄门面）。
 *
 * <p>原 957 行的 God-class 已按职责拆分为：
 * <ul>
 *   <li>{@link ExcelExportService}    — 全量业务数据导出到 Excel</li>
 *   <li>{@link ExcelImportService}    — 从 Excel 覆盖写入系统（含导入前快照）</li>
 *   <li>{@link StockRecomputeService} — 按「入库−出库」净额重算库存并校验恒等式①</li>
 * </ul>
 *
 * <p><b>v1.8.52 / A-01</b>：{@code ExcelImportService} 与 {@code StockRecomputeService}
 * 已迁至 {@code com.sunlee.bus.service.impl} —— 二者操作的是 bus 域业务数据，
 * 放在 sys 域会造成 {@code sys → bus} 的反向包依赖。本门面是 <b>唯一登记在案的
 * sys → bus 例外</b>：它是「数据导入/导出」管理页的编排层，天然需要协调 bus 域。
 * 其余 sys 代码不得再引用 bus 包。
 *
 * <p>本门面保留原有公开 API，避免控制器改动。
 */
@Service
public class DataExcelService {

    private final ExcelExportService exportService;
    private final ExcelImportService importService;
    private final StockRecomputeService stockRecomputeService;

    @Autowired
    public DataExcelService(ExcelExportService exportService,
                            ExcelImportService importService,
                            StockRecomputeService stockRecomputeService) {
        this.exportService = exportService;
        this.importService = importService;
        this.stockRecomputeService = stockRecomputeService;
    }

    /** @see ExcelExportService#export(boolean) */
    public Map<String, Object> export(boolean force) {
        return exportService.export(force);
    }

    /** @see ExcelImportService#importData() */
    public Map<String, Object> importData() {
        return importService.importData();
    }

    /**
     * v1.8.53 / S-02：把「拿到维护锁后才执行」的动作透传到导入编排层。
     * 覆盖导入用它在锁内消费一次性确认码，抢锁失败时码不会被白白消耗。
     */
    public Map<String, Object> importData(Runnable onLockAcquired) {
        return importService.importData(onLockAcquired);
    }

    /** @see ExcelImportService#snapshotCurrentDb(String) */
    public String snapshotCurrentDb(String prefix) {
        return importService.snapshotCurrentDb(prefix);
    }

    /** @see StockRecomputeService#recomputeStock() */
    public int recomputeStock() {
        return stockRecomputeService.recomputeStock();
    }

    /** @see StockRecomputeService#verifyLedgerIdentity() */
    public void verifyLedgerIdentity() {
        stockRecomputeService.verifyLedgerIdentity();
    }
}
