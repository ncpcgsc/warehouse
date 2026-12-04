package com.sunlee.bus.support;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Date;
import java.util.regex.Pattern;

/**
 * 业务月份（{@code yyyyMM}，如 {@code 202604}）解析与推导工具。
 *
 * <p><b>v1.8.33 引入背景</b>：入库（{@code bus_inport}）与出库（{@code bus_sales}）新增
 * {@code month} 列，用于「按月份导入：导入前先清空该月份全部单据，再写入新数据」。
 * 月份既是<strong>分组口径</strong>（决定清空范围），也是<strong>查询维度</strong>，
 * 因此其解析必须严格、可测试 —— 一个非法月份若被静默接受，会让清空范围变成"空集"，
 * 表现为「导入后数据翻倍」这类账本事故。
 *
 * <p><b>取值口径（用户确认）</b>：<strong>导入列优先，为空则按单据日期自动推导</strong>。
 *
 * <p><b>为什么做成纯函数</b>：便于单测穷尽边界（跨月补录、数值型单元格、闰年、非法月份），
 * 且不依赖 Spring 上下文（参照红线 50 的「守卫做成纯函数以利单测」）。
 */
public final class BizMonthUtils {

    /**
     * 合法月份：4 位年 + 2 位月，且月必须在 {@code 01}~{@code 12}。
     *
     * <p>月部分单独限定，避免 {@code 202613} / {@code 202600} 这类"看起来是 6 位数字"
     * 的串被当成合法月份 —— 它们会让按月份清空的范围永远匹配不到任何行。
     */
    private static final Pattern MONTH_PATTERN = Pattern.compile("^(\\d{4})(0[1-9]|1[0-2])$");

    /**
     * 单次导入允许清空的月份数上限（= 一年）。
     *
     * <p><b>为什么要有这道闸门</b>：「导入前先清空」是<strong>破坏性操作</strong>，而清空范围
     * 完全由上传文件里的月份列决定。若月份列被误填成 {@code 2026-04-01} 这类日期序列
     * （或一列跨度极大的杂值），一次导入就会把<strong>整库</strong>单据清空 ——
     * 属于不可挽回的账本事故。限定 12 个月 = 一次最多覆盖一个年度，越界即拒绝且零数据变更。
     *
     * <p>入库侧、出库侧与两个 Controller 共用本常量（红线 37：成对清单单一数据源），
     * 避免"前端提示 12、后端实际放行 24"这类闸门漂移。
     */
    public static final int MAX_PURGE_MONTHS = 12;

    /**
     * 期初库存的月份特殊值。期初入库单（供应商名 = {@value #OPENING_PROVIDER_NAME}）的
     * {@code month} 直接落此值，而非 {@code yyyyMM}。
     *
     * <p><b>与「按月份清空」的关系（方案 A，用户确认）</b>：期初单<b>永不参与</b>按月份清空。
     * 本值不是 {@code yyyyMM}，{@link #isValid(String)} 对它返回 {@code false}，
     * 因此 {@code selectActiveByMonths}/{@code logicDeleteByMonths} 的 {@code month IN (...)}
     * 永远不会匹配到期初单（其 {@code month} 为「期初」而非 yyyyMM）。
     */
    public static final String OPENING_STOCK = "期初";

    /**
     * 期初供应商名。期初建账用同名供应商落单，作为「期初入库」的判定依据（用户口径）。
     */
    public static final String OPENING_PROVIDER_NAME = "期初";

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");

    private BizMonthUtils() {
    }

    /**
     * 剥离数值型单元格的 {@code .0} 尾缀。
     *
     * <p>Excel 单元格填 {@code 202604} 时 POI 可能按数值读取，{@code toString()} 得到
     * {@code "202604.0"}（甚至 {@code "202604.00"}）；直接校验会被判为非法月份。
     * 只对「纯数字 + 全 0 小数尾」的串生效，不影响其它内容。
     */
    static String stripNumericTail(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        int dot = s.indexOf('.');
        if (dot > 0) {
            String intPart = s.substring(0, dot);
            String fracPart = s.substring(dot + 1);
            if (!intPart.isEmpty() && intPart.chars().allMatch(Character::isDigit)
                    && !fracPart.isEmpty() && fracPart.chars().allMatch(c -> c == '0')) {
                return intPart;
            }
        }
        return s;
    }

    /** 是否为合法月份串（不做事先归一化，传原始值即可） */
    public static boolean isValid(String month) {
        return month != null && MONTH_PATTERN.matcher(month).matches();
    }

    /**
     * 归一化：去首尾空白、剥数值尾缀；空串返回 {@code null}（表示"未填写"）。
     */
    public static String normalize(String raw) {
        String s = stripNumericTail(raw);
        return (s == null || s.isEmpty()) ? null : s;
    }

    /**
     * 由业务日期推导月份；{@code date} 为 {@code null} 时返回 {@code null}。
     */
    public static String derive(Date date) {
        if (date == null) {
            return null;
        }
        return LocalDateTime.ofInstant(date.toInstant(), ZoneId.systemDefault()).format(FORMATTER);
    }

    /**
     * 解析最终月份：<strong>显式值优先，为空则按业务日期推导</strong>。
     *
     * @param rawMonth Excel/表单里的原始月份值（可为 {@code null} 或空串）
     * @param bizTime  单据业务时间（入库时间 / 出库时间），用于推导
     * @return 合法月份；{@code null} 表示<strong>无法确定</strong> —— 调用方应当
     *         报错并跳过该行，<strong>禁止</strong>用兜底值（如当前月）代替：
     *         那会让本行数据被悄悄归到另一个月份，进而被下一次"按月份清空"误删。
     */
    public static String resolve(String rawMonth, Date bizTime) {
        String norm = normalize(rawMonth);
        if (norm != null) {
            // 填了但格式非法 → 明确返回 null，由调用方给出可操作的错误提示
            return isValid(norm) ? norm : null;
        }
        return derive(bizTime);
    }

    /**
     * 供应商名是否为「期初」供应商（期初建账专用同名供应商）。
     *
     * <p>纯函数，便于单测（红线 50：守卫做成纯函数）。null / 空串安全返回 {@code false}。
     */
    public static boolean isOpeningProvider(String providerName) {
        return OPENING_PROVIDER_NAME.equals(providerName);
    }

    /**
     * 月份值是否为「期初」特殊值。
     */
    public static boolean isOpeningMonth(String month) {
        return OPENING_STOCK.equals(month);
    }

    /**
     * 解析入库单的最终月份：<strong>期初供应商优先返回「期初」，否则显式值/日期推导</strong>。
     *
     * <p><b>期初判定（用户口径）</b>：仅入库适用，依据「供应商名 = 期初」。命中即返回
     * {@link #OPENING_STOCK}（{@code "期初"}），<strong>无视</strong>显式月份列与业务日期 ——
     * 期初建账不属于任何自然月，归到 yyyyMM 会让它在「按月份清空」里被误匹配。
     *
     * <p>出库无供应商维度，不适用本方法；出库一律走 {@link #resolve(String, Date)} 按
     * {@code salestime} 推导，无「期初」特殊值。
     *
     * @param rawMonth     Excel/表单里的原始月份值（可为 null 或空串）
     * @param bizTime      单据业务时间（入库时间），用于非期初行的推导
     * @param providerName 供应商名；等于 {@value #OPENING_PROVIDER_NAME} 时判定为期初
     * @return 合法月份或 {@link #OPENING_STOCK}；{@code null} 表示无法确定（调用方应报错）
     */
    public static String resolveInportMonth(String rawMonth, Date bizTime, String providerName) {
        if (isOpeningProvider(providerName)) {
            return OPENING_STOCK;
        }
        return resolve(rawMonth, bizTime);
    }
}
