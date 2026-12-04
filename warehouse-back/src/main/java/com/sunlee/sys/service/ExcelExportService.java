package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.config.ExcelDataSchema.SheetDef;
import com.sunlee.sys.exception.BusinessException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel 导出（备份）服务（v1.8.42 从 {@link DataExcelService} 拆分）。
 *
 * <p>职责：把全部业务数据按固定模板导出到 D:\Dwarehouse\出入库管理系统-备份日期.xlsx。
 */
@Service
@Slf4j
public class ExcelExportService {

    /** 备份文件名日期格式（v1.8.47 M4③：formatter 静态常量化，编译一次复用）。 */
    private static final DateTimeFormatter BACKUP_DATE_FORMATTER =
            DateTimeFormatter.ofPattern(ExcelDataSchema.BACKUP_DATE_PATTERN);

    /** 展示用时间格式（lastModified 回显）。 */
    private static final DateTimeFormatter DISPLAY_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * v1.8.52 / T-02：统一时间源。
     *
     * <p>字段初值给 {@code systemDefaultZone()} 而非留 null：本类存在被直接
     * {@code new} 出来做纯单元测试的用法（Spring 不注入），留 null 会在
     * {@code LocalDate.now(clock)} 处 NPE。有 Spring 容器时 {@code @Autowired}
     * 覆盖为容器内的 {@code systemClock} Bean，语义完全一致。
     */
    @Autowired
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    /**
     * 导出全部业务数据到 Excel。
     *
     * @param force 当日备份已存在时是否覆盖
     * @return file / date / exists / overwrite / rows(各 sheet 行数) / note
     */
    public Map<String, Object> export(boolean force) {
        File dir = new File(ExcelDataSchema.BACKUP_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new BusinessException("备份目录创建失败，请检查路径权限：" + ExcelDataSchema.BACKUP_DIR);
        }
        String date = LocalDate.now(clock).format(BACKUP_DATE_FORMATTER);
        File target = new File(dir, ExcelDataSchema.BACKUP_PREFIX + date + ".xlsx");

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("file", target.getAbsolutePath());
        r.put("date", date);
        if (target.exists() && !force) {
            r.put("exists", true);
            r.put("overwrite", false);
            r.put("sizeMB", Math.round(target.length() * 100.0 / 1048576) / 100.0);
            r.put("lastModified", LocalDateTime.ofInstant(
                    Instant.ofEpochMilli(target.lastModified()), ZoneId.systemDefault())
                    .format(DISPLAY_TIME_FORMATTER));
            return r;
        }

        Map<String, Integer> rows = new LinkedHashMap<>();
        try (Workbook wb = new XSSFWorkbook();
             FileOutputStream fos = new FileOutputStream(target)) {
            for (SheetDef def : ExcelDataSchema.ALL_SHEETS) {
                rows.put(def.sheet, writeSheet(wb, def));
            }
            wb.write(fos);
        } catch (IOException e) {
            String msg = e.getMessage() == null ? e.toString() : e.getMessage();
            log.warn("导出 Excel 写入失败 file={} err={}", target.getAbsolutePath(), msg);
            throw new BusinessException("备份文件写入失败（文件可能正被 Excel 打开占用，请先关闭后重试）：" + msg);
        } catch (Exception e) {
            log.error("导出 Excel 异常", e);
            throw new BusinessException("导出失败：" + e.getMessage());
        }

        r.put("exists", target.exists());
        r.put("overwrite", true);
        r.put("rows", rows);
        r.put("note", "备份与导入使用同一套列定义，该文件可直接用于「导入数据」回导");
        log.info("[Excel备份] 导出成功 file={} rows={}", target.getAbsolutePath(), rows);
        return r;
    }

    /** 写单个 sheet：第 1 行标题、第 2 行表头、其后数据（与源文件同构，保证可回导）。 */
    private int writeSheet(Workbook wb, SheetDef def) {
        Sheet sh = wb.createSheet(def.sheet);
        sh.createRow(0).createCell(0).setCellValue(def.title);
        Row header = sh.createRow(1);
        for (int i = 0; i < def.cols.size(); i++) {
            header.createCell(i).setCellValue(def.cols.get(i).excel);
        }
        List<Map<String, Object>> data = querySheetData(def);
        int rowNum = 2;
        for (Map<String, Object> rec : data) {
            Row row = sh.createRow(rowNum++);
            for (int i = 0; i < def.cols.size(); i++) {
                Object v = rec.get(def.cols.get(i).db);
                if (v == null) continue;
                Cell c = row.createCell(i);
                if (v instanceof Date d) {
                    c.setCellValue(LocalDateTime.ofInstant(
                            Instant.ofEpochMilli(d.getTime()), ZoneId.systemDefault())
                            .toLocalDate().toString());
                } else if (v instanceof BigDecimal bd) {
                    c.setCellValue(bd.stripTrailingZeros().toPlainString());
                } else {
                    c.setCellValue(String.valueOf(v));
                }
            }
        }
        for (int i = 0; i < def.cols.size(); i++) {
            sh.autoSizeColumn(i);
        }
        return data.size();
    }

    /** 各 sheet 取数 SQL（LEFT JOIN 名称，避免循环 N+1）。 */
    private List<Map<String, Object>> querySheetData(SheetDef def) {
        switch (def.table) {
            case "bus_goods":
                return jdbcTemplate.queryForList(
                        "SELECT productcode, goodsname, size, goodspackage, stocklocation, dangernum, id "
                                + "FROM bus_goods WHERE isdelete=0 ORDER BY id");
            case "bus_provider":
                return jdbcTemplate.queryForList(
                        "SELECT providername, connectionperson, phone, address FROM bus_provider ORDER BY id");
            case "bus_customer":
                return jdbcTemplate.queryForList(
                        "SELECT customername, connectionperson, phone, address FROM bus_customer ORDER BY id");
            case "bus_inport":
                return jdbcTemplate.queryForList(
                        "SELECT i.id, DATE_FORMAT(i.inporttime,'%Y-%m-%d') AS inporttime, i.`month`, i.operateperson, "
                                + "p.providername, g.productcode, g.goodsname, g.size, g.goodspackage, "
                                + "i.number, i.inportprice, i.number * i.inportprice AS amount "
                                + "FROM bus_inport i "
                                + "LEFT JOIN bus_provider p ON p.id=i.providerid "
                                + "LEFT JOIN bus_goods g ON g.id=i.goodsid "
                                + "WHERE i.isdelete=0 ORDER BY i.inporttime, i.id");
            case "bus_sales":
                return jdbcTemplate.queryForList(
                        "SELECT s.id, DATE_FORMAT(s.salestime,'%Y-%m-%d') AS salestime, s.`month`, s.operateperson, "
                                + "COALESCE(d.customername, c.customername) AS deptname, g.productcode, "
                                + "g.goodsname, g.size, g.goodspackage, s.number, s.saleprice, "
                                + "s.number * s.saleprice AS amount "
                                + "FROM bus_sales s LEFT JOIN bus_customer c ON c.id=s.customerid "
                                + "LEFT JOIN bus_customer d ON d.id=s.deptid "
                                + "LEFT JOIN bus_goods g ON g.id=s.goodsid "
                                + "WHERE s.isdelete=0 ORDER BY s.salestime, s.id");
            default:
                return new ArrayList<>();
        }
    }
}
