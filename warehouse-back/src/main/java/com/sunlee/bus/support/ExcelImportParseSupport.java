package com.sunlee.bus.support;

import cn.hutool.core.date.DateUtil;
import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.config.ExcelDataSchema.SheetDef;
import com.sunlee.sys.exception.BusinessException;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Excel 导入的<b>纯解析</b>支撑组件（v1.8.43 从 {@link ExcelImportService} 拆分）。
 *
 * <p>承载：文件定位、表头定位与校验、行读取、单元格/字段值解析（必填校验、数字/日期
 * 解析、单号长度与唯一性校验）。这些方法均为无状态纯函数，仅依赖 {@link ExcelDataSchema}
 * 静态定义与 POI API，不触碰任何注入的 Service/Mapper，因此可整体独立。
 *
 * <p>{@link ExcelImportService} 只保留「覆盖清空 → 写主数据/单据 → 净额重算 → 快照」的
 * 编排与落库逻辑，需要解析时通过注入的 {@code ExcelImportParseSupport} 调用。
 */
@Component
public class ExcelImportParseSupport {

    /** 单号字段长度上限（bus_inport.id / bus_sales.id 均为 varchar(32)） */
    private static final int BIZ_NO_MAX_LEN = 32;

    // ------------------------------------------------------------------
    // 文件定位
    // ------------------------------------------------------------------

    public File resolveImportFile() {
        File exact = new File(ExcelDataSchema.IMPORT_FILE);
        if (exact.isFile()) {
            return exact;
        }
        File dir = exact.getParentFile();
        File[] hits = dir == null ? new File[0]
                : dir.listFiles((d, n) -> n.startsWith(ExcelDataSchema.IMPORT_FUZZY_PREFIX)
                && n.toLowerCase().endsWith(".xlsx"));
        if (hits != null && hits.length > 0) {
            Arrays.sort(hits, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            return hits[0];
        }
        throw new BusinessException("导入文件不存在：" + ExcelDataSchema.IMPORT_FILE
                + "（已按前缀「" + ExcelDataSchema.IMPORT_FUZZY_PREFIX + "」匹配 *.xlsx 仍未找到）。"
                + "请确认文件已放在 D:\\Dwarehouse 目录且未被重命名");
    }

    // ------------------------------------------------------------------
    // 表头定位与校验
    // ------------------------------------------------------------------

    public int locateHeaderRow(Sheet sheet, SheetDef def) {
        int max = Math.min(ExcelDataSchema.HEADER_SCAN_ROWS, sheet.getLastRowNum() + 1);
        for (int r = 0; r < max; r++) {
            Row row = sheet.getRow(r);
            if (row == null) continue;
            Set<String> present = new LinkedHashSet<>();
            for (int c = 0; c < row.getLastCellNum(); c++) {
                present.add(cellStr(row.getCell(c)));
            }
            if (present.containsAll(def.requiredExcelNames())) {
                return r;
            }
        }
        return -1;
    }

    public Map<String, Integer> buildColumnIndex(Row header, SheetDef def) {
        Map<String, Integer> idx = new HashMap<>();
        for (int c = 0; c < header.getLastCellNum(); c++) {
            String name = cellStr(header.getCell(c));
            if (!name.isEmpty() && !idx.containsKey(name)) {
                idx.put(name, c);
            }
        }
        List<String> missing = new ArrayList<>();
        for (String req : def.requiredExcelNames()) {
            if (!idx.containsKey(req)) {
                missing.add(req);
            }
        }
        if (!missing.isEmpty()) {
            throw new BusinessException("工作表「" + def.sheet + "」表头缺少必需列：" + missing
                    + "（当前表头：" + idx.keySet() + "）");
        }
        return idx;
    }

    public List<Map<String, Object>> readRows(Sheet sheet, int headerRow, SheetDef def,
                                              Map<String, Integer> colIdx) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int r = headerRow + 1; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row == null || isRowBlank(row)) continue;
            if (out.size() >= ExcelDataSchema.MAX_ROWS_PER_SHEET) {
                throw new BusinessException("工作表「" + def.sheet + "」数据行超过上限 "
                        + ExcelDataSchema.MAX_ROWS_PER_SHEET + " 行，已中止（请拆分为多个文件）");
            }
            Map<String, Object> rec = new LinkedHashMap<>();
            boolean any = false;
            for (Map.Entry<String, Integer> e : colIdx.entrySet()) {
                Object v = cellValue(row.getCell(e.getValue()));
                if (v != null && !String.valueOf(v).trim().isEmpty()) any = true;
                rec.put(e.getKey(), v);
            }
            if (any) {
                rec.put("__row", r + 1);
                out.add(rec);
            }
        }
        return out;
    }

    private boolean isRowBlank(Row row) {
        for (int c = 0; c < row.getLastCellNum(); c++) {
            if (!cellStr(row.getCell(c)).isEmpty()) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // 值解析
    // ------------------------------------------------------------------

    public String cellStr(Cell c) {
        if (c == null) return "";
        Object v = cellValue(c);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private Object cellValue(Cell c) {
        if (c == null) return null;
        try {
            switch (c.getCellType()) {
                case STRING:
                    return c.getStringCellValue();
                case NUMERIC:
                    if (org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(c)) {
                        return c.getDateCellValue();
                    }
                    double d = c.getNumericCellValue();
                    if (d == Math.floor(d) && !Double.isInfinite(d)) {
                        return String.valueOf((long) d);
                    }
                    return String.valueOf(d);
                case BOOLEAN:
                    return String.valueOf(c.getBooleanCellValue());
                case FORMULA:
                    try {
                        return c.getStringCellValue();
                    } catch (Exception ignore) {
                        return String.valueOf(c.getNumericCellValue());
                    }
                default:
                    return null;
            }
        } catch (Exception e) {
            return null;
        }
    }

    public String str(Map<String, Object> rec, String col, String sheet) {
        Object v = rec.get(col);
        String s = v == null ? "" : String.valueOf(v).trim();
        if (s.isEmpty() && isRequired(sheet, col)) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row")
                    + " 行" + where(rec, sheet) + "必填列「" + col + "」为空");
        }
        return s;
    }

    public String where(Map<String, Object> rec, String sheet) {
        SheetDef def = ExcelDataSchema.BY_SHEET.get(sheet);
        if (def == null || def.cols.isEmpty()) {
            return "";
        }
        String keyCol = def.cols.get(0).excel;
        Object v = rec.get(keyCol);
        String s = v == null ? "" : String.valueOf(v).trim();
        return s.isEmpty() ? "" : "（" + keyCol + "=" + s + "）";
    }

    private boolean isRequired(String sheet, String col) {
        SheetDef def = ExcelDataSchema.BY_SHEET.get(sheet);
        return def != null && def.cols.stream().anyMatch(c -> c.excel.equals(col) && c.required);
    }

    public int intVal(Map<String, Object> rec, String col, String sheet) {
        String s = str(rec, col, sheet);
        if (s.isEmpty()) return 0;
        try {
            return (int) Math.floor(Double.parseDouble(s));
        } catch (Exception e) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row")
                    + " 行" + where(rec, sheet) + "列「" + col + "」不是有效数字：" + s);
        }
    }

    public java.math.BigDecimal decimalVal(Map<String, Object> rec, String col, String sheet, boolean positive) {
        String s = str(rec, col, sheet);
        if (s.isEmpty()) return java.math.BigDecimal.ZERO;
        java.math.BigDecimal bd;
        try {
            bd = new java.math.BigDecimal(s);
        } catch (Exception e) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row")
                    + " 行" + where(rec, sheet) + "列「" + col + "」不是有效数字：" + s);
        }
        if (positive && bd.signum() <= 0) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row")
                    + " 行" + where(rec, sheet) + "「" + col + "」必须大于 0（当前 " + s
                    + "），请修正该行后重新导入");
        }
        return bd;
    }

    public Date dateVal(Map<String, Object> rec, String col, String sheet) {
        Object v = rec.get(col);
        if (v instanceof Date d) return d;
        String s = v == null ? "" : String.valueOf(v).trim();
        if (s.isEmpty()) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row")
                    + " 行" + where(rec, sheet) + "必填列「" + col + "」（日期）为空");
        }
        try {
            return DateUtil.parse(s);
        } catch (Exception e) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row")
                    + " 行" + where(rec, sheet) + "日期「" + col + "」无法识别：" + s
                    + "（支持 2026-01-01 等格式）");
        }
    }

    public String bizNo(Map<String, Object> rec, String col, String sheet) {
        String s = str(rec, col, sheet);
        if (s.length() > BIZ_NO_MAX_LEN) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row") + " 行「" + col
                    + "」长度 " + s.length() + " 超过 " + BIZ_NO_MAX_LEN + " 字符上限");
        }
        return s;
    }

    public void ensureBizNoUnique(Map<String, Integer> seen, String no, Map<String, Object> rec,
                                  String col, String sheet) {
        Integer firstRow = seen.putIfAbsent(no, rowOf(rec));
        if (firstRow != null) {
            throw new BusinessException("工作表「" + sheet + "」第 " + rec.get("__row") + " 行「" + col
                    + "」=" + no + " 与第 " + firstRow + " 行重复；单据号是主键，同一单据的多条明细请用「"
                    + no + "-2」形式区分（第 3 条明细加 -3，依此类推）");
        }
    }

    private Integer rowOf(Map<String, Object> rec) {
        Object v = rec.get("__row");
        return v instanceof Number n ? n.intValue() : null;
    }
}
