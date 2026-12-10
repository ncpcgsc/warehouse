package com.sunlee.sys.common;


import lombok.extern.slf4j.Slf4j;
import cn.hutool.core.date.DateUtil;
import com.sunlee.sys.exception.BusinessException;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URLEncoder;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.math.BigDecimal;

/**
 * Excel 导入导出工具类。
 * 供 InportController / OutboundController 等复用，消除重复代码。
 */
@Slf4j
public final class ExcelUtils {

    private ExcelUtils() {}

    /** 设置 Excel 下载响应的 Content-Type 和文件名 */
    public static void setExcelResponseHeader(HttpServletResponse response, String fileName) {
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;charset=utf-8");
        response.setCharacterEncoding("utf-8");
        try {
            String enc = URLEncoder.encode(fileName, "UTF-8");
            response.setHeader("Content-Disposition",
                    "attachment; filename=\"" + enc + ".xlsx\"; filename*=UTF-8''" + enc + ".xlsx");
        } catch (Exception e) {
            log.warn("setExcelResponseHeader failed: {}", e.getMessage());
        }
    }

    /** 读取 Excel 行中的字符串 */
    public static String cellStr(List<?> row, int idx) {
        if (idx >= row.size()) return "";
        Object o = row.get(idx);
        return o == null ? "" : o.toString().trim();
    }

    /**
     * 读取 Excel 行中的整数。
     *
     * <p>约定：<b>空单元格视为 0</b>（合法的"未填写"）；<b>格式非法则抛业务异常</b>，
     * 由导入流程捕获后标记为"第 N 行格式错误，已跳过"。
     *
     * <p>注意：原先解析失败静默返回 0 属于<b>静默失败</b>——例如数量列误填 "1O"（字母O）
     * 会被当成 0，进而被"数量不合法"规则跳过，用户看到的是误导性提示而非真实的格式错误；
     * 更严重的是金额列（见 {@link #cellBigDecimal}）会被静默记为 0 元并成功入库。
     */
    public static int cellInt(List<?> row, int idx) {
        String s = cellStr(row, idx);
        if (s.isEmpty()) return 0;
        try {
            return (int) Math.floor(Double.parseDouble(s));
        } catch (Exception e) {
            throw new BusinessException("第" + (idx + 1) + "列（数量）格式非法：\"" + s + "\"，请填写数字");
        }
    }

    /** 读取 Excel 行中的小数（同样：空视为 0.0，格式非法抛业务异常） */
    public static double cellDouble(List<?> row, int idx) {
        String s = cellStr(row, idx);
        if (s.isEmpty()) return 0.0;
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            throw new BusinessException("第" + (idx + 1) + "列格式非法：\"" + s + "\"，请填写数字");
        }
    }

    /**
     * 读取 Excel 行中的金额（返回 BigDecimal，避免浮点精度丢失）。
     *
     * <p>使用 BigDecimal 解析，避免 double 的二进制浮点误差（如 0.1 无法精确表示）。
     *
     * <p><b>约定</b>：空单元格 → {@link BigDecimal#ZERO}；<b>格式非法 → 抛业务异常</b>。
     * 原实现解析失败静默返回 0，会使"价格填了但填错"（如 "1,2OO"、"abc"、全角数字）的入库单
     * 以 <b>0 元</b>成功落库，直接导致库存金额与采购报表失真且无任何提示。
     */
    public static BigDecimal cellBigDecimal(List<?> row, int idx) {
        String s = cellStr(row, idx);
        if (s.isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s);
        } catch (Exception e) {
            throw new BusinessException("第" + (idx + 1) + "列（金额）格式非法：\"" + s + "\"，请填写数字");
        }
    }

    /**
     * 读取 Excel 行中的数量（v1.5.4 数量小数化）：空单元格 → 0；格式非法 → 抛业务异常。
     * 数量与金额同口径（两位小数），入库/出库导入模板的数量列由此解析。
     */
    public static BigDecimal cellQuantity(List<?> row, int idx) {
        String s = cellStr(row, idx);
        if (s.isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s);
        } catch (Exception e) {
            throw new BusinessException("第" + (idx + 1) + "列（数量）格式非法：\"" + s + "\"" + "，请填写数字");
        }
    }
    /**
     * 读取 Excel 行中的日期。
     *
     * <p>v1.8.53 / E-01：与 cellInt / cellDouble / cellBigDecimal / cellQuantity 统一口径 ——
     * <b>空单元格返回 null 是合法的「未填写」；非空但格式非法必须抛业务异常</b>。
     * 原实现 `catch (Exception) { return null; }` 属静默失败：调用点会用当前时间兜底并
     * 由此推导月份，使该行被悄悄归到当前月，进而被下一次「按月份覆盖导入」误删。
     * 本方法抛出的异常由 ImportParseTemplate.readTypedRows 逐行捕获，计一次失败并跳过该行。
     */
    public static Date cellDate(List<?> row, int idx) {
        if (idx >= row.size()) return null;
        Object o = row.get(idx);
        if (o == null) return null;
        if (o instanceof Date) return (Date) o;
        String s = o.toString().trim();
        if (s.isEmpty()) return null;
        try {
            Date parsed = DateUtil.parse(s);
            if (parsed == null) {
                throw illegalDate(idx, s);
            }
            // 「格式合法但语义非法」的日期（如 2026/13/01、2026-02-30）Hutool 不会抛异常，
            // 而是按 Calendar 宽松模式自动进位成 2027-01-01 / 2026-03-02。若不拦截，
            // 单据会被悄悄落到另一天甚至另一月，正是 E-01 要消除的静默漂移。
            // 做法：从原文提取年月日做一次严格 LocalDate 构造，并与解析结果回环比对。
            java.util.regex.Matcher m = STRICT_YMD.matcher(s);
            if (m.find()) {
                java.time.LocalDate strict = java.time.LocalDate.of(
                        Integer.parseInt(m.group(1)),
                        Integer.parseInt(m.group(2)),
                        Integer.parseInt(m.group(3)));
                java.time.LocalDate back = parsed.toInstant()
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDate();
                if (!strict.equals(back)) {
                    throw illegalDate(idx, s);
                }
            }
            return parsed;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw illegalDate(idx, s);
        }
    }

    /** yyyy-MM-dd / yyyy/MM/dd / yyyy.MM.dd，可后接时间部分；仅用于严格性回环校验。 */
    private static final java.util.regex.Pattern STRICT_YMD =
            java.util.regex.Pattern.compile("^(\\d{4})\\D+(\\d{1,2})\\D+(\\d{1,2})(?:\\D|$)");

    private static BusinessException illegalDate(int idx, String raw) {
        return new BusinessException("第" + (idx + 1) + "列（日期）格式非法：\"" + raw
                + "\"，请填写 yyyy-MM-dd 等合法日期");
    }

    /**
     * 组装 Excel 导入结果（统一结构：{code, msg, data:{success, fail, errors}}）。
     *
     * <p>原先 InportController / OutboundController 各持有一份完全相同的私有方法，现合并至此公共入口。
     *
     * <p>v1.8.76：错误项元素类型存在两种形态 —— 出入库导入用纯字符串（前端直接展示文案），
     * 商品 / 供应商导入用结构化 {@code {row, msg}}（前端按行号 + 原因渲染表格）。
     * 两者无法共用同一个 {@code List<String>} 签名，故此处用泛型 {@code <E>} 统一，
     * <b>拼装逻辑与 data 字段顺序（success → fail → errors）完全一致</b>。
     *
     * @param result  承载 code/msg/data 的结果容器
     * @param success 成功条数
     * @param fail    失败条数
     * @param errors  错误项列表（元素可为 String 或 Map）
     * @param <E>     错误项元素类型
     * @return 同一个 result 实例
     */
    public static <E> Map<String, Object> buildImportResult(Map<String, Object> result, int success, int fail, List<E> errors) {
        result.put("code", Constast.OK);
        result.put("msg", "导入完成：成功 " + success + " 条，失败 " + fail + " 条");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("success", success);
        data.put("fail", fail);
        data.put("errors", errors);
        result.put("data", data);
        return result;
    }

    /**
     * 构造一条导入错误信息，统一结构 {row, msg}，供各导入接口复用，消除重复代码。
     */
    public static Map<String, Object> errorEntry(int row, String msg) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("row", row);
        e.put("msg", msg);
        return e;
    }
}
