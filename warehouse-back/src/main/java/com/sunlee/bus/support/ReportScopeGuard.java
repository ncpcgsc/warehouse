package com.sunlee.bus.support;

import com.sunlee.sys.exception.BusinessException;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * v1.8.53 候选 / D-01：报表时间区间闸门与「生效区间」回显。
 *
 * <p><b>为什么没有按复查报告的原建议实施</b>（红线 66：静态候选必须逐点回读）：
 * v1.8.52 复查 D-01 建议「三个端点一律复用 defaultMonthRange 补本月兜底」。逐点回读
 * 前端与 Mapper 后确认该建议会造成两处回归：
 * <ul>
 *   <li>{@code providerPurchaseSummary} / {@code deptOutboundSummary} 的调用方
 *       （purchase-summary / stockout-summary 页）<b>始终传 year</b>，且 Mapper 中 year
 *       条件已改写为 sargable 年区间。若无条件注入「本月 1 日 ~ 今天」，startDate/endDate
 *       与 year 会形成交集 —— 查 2025 年时结果直接为空。故本闸门只在
 *       <b>startDate / endDate / year / month 四者全空</b> 时兜底：前端永不命中，
 *       只堵住裸调接口导致的全历史聚合。</li>
 *   <li>{@code unifiedQuery} 的调用方（unified-query 页）默认加载与「重置」<b>不传日期</b>，
 *       并用第二次 {@code limit=100000} 的请求汇总图表，是对「不传日期=全历史」的真实依赖。
 *       故该端点<b>不注入默认区间</b>，只补日期格式/先后校验（原实现把非法日期喂给
 *       STR_TO_DATE 后静默返回 0 行）与生效区间回显，把「全历史」默认口径显性化。</li>
 * </ul>
 *
 * <p>零前端改动、零 SQL 迁移：响应新增 {@value #ECHO_KEY} 键，前端只读
 * {@code rows / data / count}，多一个键向后兼容。
 */
public final class ReportScopeGuard {

    /** 响应中回显生效区间的键名。 */
    public static final String ECHO_KEY = "effectiveRange";

    private ReportScopeGuard() {
        // 工具类禁止实例化
    }

    /** 任意一个时间维度参数非空即为「已限定范围」。 */
    public static boolean hasScope(String... values) {
        if (values == null) {
            return false;
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 透视汇总端点区间闸门：四参数全空才补「本月 1 日 ~ 今天」，否则原样返回。
     *
     * @param clock 显式时间源（v1.8.52 / T-02 口径），便于固定时钟做单测
     */
    public static String[] summary(String startDate, String endDate,
                                   String year, String month, Clock clock) {
        if (hasScope(startDate, endDate, year, month)) {
            return new String[]{startDate, endDate};
        }
        return ReportBuildSupport.defaultMonthRange(startDate, endDate, clock);
    }

    /**
     * 万能查询区间闸门：保留「不传日期=全历史」，仅做可读校验。
     * 非法日期由 {@link ReportBuildSupport#validateDateRange} 给出提示，
     * 不再让 STR_TO_DATE 静默产出 0 行。
     */
    public static String[] query(String startTime, String endTime) {
        String error = ReportBuildSupport.validateDateRange(startTime, endTime);
        if (error != null) {
            throw new BusinessException(error);
        }
        return new String[]{startTime, endTime};
    }

    /** 回显（透视汇总用，含 year/month 维度）。 */
    public static Map<String, Object> echo(String start, String end,
                                           String year, String month, boolean defaulted) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("start", start);
        m.put("end", end);
        m.put("year", year);
        m.put("month", month);
        m.put("defaulted", defaulted);
        m.put("scope", defaulted ? "defaultMonth"
                : hasScope(start, end) ? "customRange"
                : hasScope(year, month) ? "yearMonth" : "all");
        return m;
    }

    /** 回显（万能查询用，无 year/month 维度）。 */
    public static Map<String, Object> echo(String start, String end, boolean defaulted) {
        return echo(start, end, null, null, defaulted);
    }
}
