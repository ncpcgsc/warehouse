package com.sunlee.bus.support;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.sys.exception.BusinessException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 报表标签填充 / 透视 / 日期校验的纯函数支撑（v1.8.38 L1 渐进拆分）。
 *
 * <p>从 {@code ReportController} 抽出无任何 Spring 依赖的「报表塑形」逻辑：
 * 日期区间兜底与校验、custom/today/week/month/quarter/year 六种类型的标签与取值填充、
 * 「主体 × 12 个月」透视结构构建、Top N 分析的总数剥离。全部为无状态静态方法，
 * 与 {@link SqlRowReader} 同属「单一实现源」纯工具，便于单测与复用。
 *
 * <p><b>行为零改动</b>：仅搬移，不调整日期兜底口径、校验文案、舍入精度
 * （入库/出库金额 3 位、库存金额 2 位、数量 4 位）、排序规则与日志口径。
 */
@Slf4j
public final class ReportBuildSupport {

    // 日期格式化器：不可变且线程安全，可安全复用（避免每次请求 new SimpleDateFormat 的开销与线程安全隐患）
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter KEY_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    private static final String[] HOURS = {"0时","1时","2时","3时","4时","5时","6时","7时","8时","9时","10时","11时","12时","13时","14时","15时","16时","17时","18时","19时","20时","21时","22时","23时"};
    private static final String[] WEEK_DAYS = {"周日","周一","周二","周三","周四","周五","周六"};
    private static final String[] MONTHS = {"1月","2月","3月","4月","5月","6月","7月","8月","9月","10月","11月","12月"};

    /**
     * v1.8.53 候选 / E-03：报表类型白名单。
     *
     * <p>{@code custom} 走自定义日期区间，其余六种对应固定标签序列。
     * Controller 在 type 为空时统一兜底为 {@code month}，非空值原样透传，
     * 因此非法 type 是可达输入；此前 switch 无 default，会静默返回空 labels/values，
     * 前端显示「本月无业务」——用户无从区分参数被篡改与真的没有数据。
     */
    private static final Set<String> ALLOWED_REPORT_TYPES = Set.of(
            "custom", "today", "yesterday", "week", "month", "quarter", "year");

    private ReportBuildSupport() {
    }

    /**
     * ARC-02（v1.8.51）：报表金额/数量的空值安全读取。
     *
     * <p>SQL 聚合列（SUM/COUNT）在无数据时可能返回 {@code null}，或驱动返回
     * 非 {@link Number} 的字符串；原实现直接 {@code ((Number) obj).doubleValue()}
     * 会 NPE / ClassCastException 令整个报表接口 500。
     *
     * <p><b>v1.8.52 / E-02</b>：本方法原为独立实现（与 {@code SqlRowReader.decimal}
     * 构成同一策略的副本）。现委托 {@link SqlRowReader#decimalOf(Object)}，
     * 全项目「值 → BigDecimal」只保留<b>一个</b>实现源，语义为：
     * <ul>
     *   <li>{@link BigDecimal} 原样返回（保精度）；</li>
     *   <li>其它非空值走 {@code new BigDecimal(toString().trim())}，
     *       不经 double 中间值，Long/BigInteger 不丢精度；</li>
     *   <li>{@code null} / 空串 / 解析失败一律 {@link BigDecimal#ZERO}。</li>
     * </ul>
     * 保留本方法签名是因为报表侧调用点较多，且它是报表语义的具名入口。
     */
    public static BigDecimal decimalOf(Object v) {
        return SqlRowReader.decimalOf(v);
    }

    /**
     * 日期区间兜底：两个日期都为空时返回「本月 1 日 ~ 今天」；否则原样返回。
     *
     * <p>只处理「都为空」这一种情形——只传其一仍交给 {@link #validateDateRange} 给出可读提示，
     * 避免把「漏传一半」也静默改写成默认值。
     */
    public static String[] defaultMonthRange(String startDate, String endDate) {
        return defaultMonthRange(startDate, endDate, java.time.Clock.systemDefaultZone());
    }

    /**
     * 报表默认区间（v1.8.52 / T-02：显式传入时间源）。
     *
     * <p>「本月 1 日 ~ 今天」的兜底口径跨月时行为不同，原实现读系统时钟不可控。
     * 测试传 {@code Clock.fixed(2026-01-31)} 即可断言区间右端为 {@code 2026-01-31}。
     */
    public static String[] defaultMonthRange(String startDate, String endDate, java.time.Clock clock) {
        if ((startDate != null && !startDate.isBlank()) || (endDate != null && !endDate.isBlank())) {
            return new String[]{startDate, endDate};
        }
        LocalDate today = LocalDate.now(clock);
        return new String[]{today.withDayOfMonth(1).toString(), today.toString()};
    }

    /**
     * 报表日期范围校验（v1.7.3）。
     *
     * <p>规则：<b>允许为空</b>（各报表对缺省日期有兜底口径），但只要传了就必须是
     * {@code yyyy-MM-dd}；起始日期不得晚于结束日期。返回 null 表示通过。
     *
     * @param startDate 起始日期
     * @param endDate   结束日期
     * @return 可读错误提示；通过时为 null
     */
    public static String validateDateRange(String startDate, String endDate) {
        DateTimeFormatter fmt = DATE_FORMATTER;
        for (String d : new String[]{startDate, endDate}) {
            if (d == null || d.isBlank()) {
                continue;
            }
            try {
                java.time.LocalDate.parse(d.trim(), fmt);
            } catch (Exception e) {
                return "日期格式不正确：" + d + "（应为 yyyy-MM-dd，如 2026-10-06）";
            }
        }
        if (startDate != null && endDate != null && !startDate.isBlank() && !endDate.isBlank()) {
            try {
                if (java.time.LocalDate.parse(startDate.trim(), fmt)
                        .isAfter(java.time.LocalDate.parse(endDate.trim(), fmt))) {
                    return "起始日期不能晚于结束日期：" + startDate + " > " + endDate;
                }
            } catch (Exception ignore) {
                // 格式错误已在上方返回
            }
        }
        return null;
    }

    /**
     * 从商品分析结果中提取 COUNT(*) OVER() 携带的总数，并从每行剥离 totalCount 字段。
     * 无数据（空列表）时返回 0；totalCount 为 null（老 SQL 未携带）时退化为按行数估算。
     */
    public static long extractTotalCount(List<Map<String, Object>> data) {
        if (data == null || data.isEmpty()) {
            return 0L;
        }
        Object tc = data.get(0).get("totalCount");
        long total = (tc instanceof Number) ? ((Number) tc).longValue() : data.size();
        for (Map<String, Object> row : data) {
            row.remove("totalCount");
        }
        return total;
    }

    public static Map<String, Object> buildResult(String type, List<Map<String, Object>> data, String startDate, String endDate) {
        // v1.8.53 候选 / E-03：请求契约错误最先拒绝。放在日期校验之前，保证非法 type
        // 不会因为「恰好也传了合法日期」而退化成一张空图表。
        if (type == null || !ALLOWED_REPORT_TYPES.contains(type)) {
            throw new BusinessException("不支持的报表类型：" + type
                    + "（可用：today / yesterday / week / month / quarter / year / custom）");
        }
        Map<String, Object> result = new HashMap<>();
        List<String> labels = new ArrayList<>();
        List<Double> values = new ArrayList<>();

        // v1.7.3：日期格式校验。SQL 侧用 STR_TO_DATE 解析日期，非法字符串会静默变成
        // NULL → 查询命中 0 行，用户看到空图表却不知道是"日期写错了"还是"本月没业务"。
        // 这里提前拦截并回传可读提示（前端 report/index.vue 读到 error 会弹提示）。
        String dateError = validateDateRange(startDate, endDate);
        if (dateError != null) {
            result.put("error", dateError);
            result.put("labels", labels);
            result.put("values", values);
            return result;
        }

        // 自定义日期范围走单独逻辑
        if ("custom".equals(type)) {
            Map<String, Double> strDataMap = new LinkedHashMap<>();
            for (Map<String, Object> row : data) {
                Object labelObj = SqlRowReader.get(row, "label");
                // 防御 label 为 null 时 String.valueOf 生成 "null" 字符串
                String label = labelObj != null ? String.valueOf(labelObj) : "";
                if (label.isEmpty()) {
                    continue;
                }
                // ARC-02（v1.8.51）：原实现直接 ((Number) obj).doubleValue()，
                // SQL 聚合列为 NULL 时 NPE、驱动返回字符串时 CCE —— 统一走空值安全读取。
                double total = decimalOf(SqlRowReader.get(row, "total")).doubleValue();
                strDataMap.put(label, total);
            }
            try {
                // 改用线程安全、可复用的 DateTimeFormatter + LocalDate 逐日遍历，
                // 避免每次请求创建 SimpleDateFormat；标签与 yyyyMMdd 取数 key 与原实现完全一致
                LocalDate start = LocalDate.parse(startDate, DATE_FORMATTER);
                LocalDate end = LocalDate.parse(endDate, DATE_FORMATTER);
                // 区间反转（开始 > 结束）时循环体一次都不执行，返回空图表，
                // 用户会误以为该区间无数据。这里显式提示，避免静默失败。
                if (start.isAfter(end)) {
                    throw new BusinessException("开始日期不能晚于结束日期");
                }
                for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
                    labels.add(d.getMonthValue() + "月" + d.getDayOfMonth() + "日");
                    values.add(strDataMap.getOrDefault(d.format(KEY_FORMATTER), 0.0));
                }
            } catch (BusinessException be) {
                // 区间反转等业务校验提示原样透传，避免被下面的"格式不合法"文案覆盖
                throw be;
            } catch (Exception e) {
                // 原实现 catch 后仅打 warn，接着把空 labels/values 返回给前端：
                // 用户看到的是"图表无数据"，会误以为该区间真没业务发生，
                // 实际是参数不合法 —— 属于典型的静默失败。改为抛出可读的业务异常。
                log.warn("日期解析异常: startDate={}, endDate={}, 原因={}", startDate, endDate, e.getMessage());
                throw new BusinessException("日期参数不合法，请使用 yyyy-MM-dd 格式");
            }
            result.put("labels", labels);
            result.put("values", values);
            return result;
        }

        // 将查询结果转为 Map<label, total>
        Map<Integer, Double> dataMap = new LinkedHashMap<>();
        for (Map<String, Object> row : data) {
            // v1.5.3: label/total 可能因历史行的 inporttime/salestime 为 NULL 而缺失，
            // 直接拆箱会 NPE（整个报表接口 500）——跳过缺失行
            Object labelVal = SqlRowReader.get(row, "label");
            Object totalVal = SqlRowReader.get(row, "total");
            if (!(labelVal instanceof Number) || !(totalVal instanceof Number)) {
                continue;
            }
            dataMap.put(((Number) labelVal).intValue(), ((Number) totalVal).doubleValue());
        }

        // v1.8.53 候选 / A-02：把六种固定序列的装配独立成方法，buildResult 只保留
        // 「契约校验 → custom 分流 → 数据整形 → 序列装配 → 返回」五步。
        // 行为零改动：标签文案、取值口径、quarter 窗口回退、Calendar 取当月天数全部照搬。
        fillSeriesByType(type, labels, values, dataMap, startDate, endDate);

        result.put("labels", labels);
        result.put("values", values);
        return result;
    }

    /**
     * v1.8.53 候选 / A-02：按报表类型装配完整的标签序列与取值序列（纯函数）。
     *
     * <p>从 {@link #buildResult(String, List, String, String)} 的 switch 原样抽出，
     * 使「分支装配」与「参数校验 / 数据整形」解耦，也让各类型序列可脱离 Controller
     * 与数据库单独单测。包级可见即为这个目的，不作为对外 API。
     *
     * <p>{@code default} 是 E-03 的第二道闸门：buildResult 入口已做白名单校验，
     * 这里仍显式拒绝未知 type，防止后续新增调用方绕过入口直接调用本方法时再度静默失败。
     */
    static void fillSeriesByType(String type, List<String> labels, List<Double> values,
                                 Map<Integer, Double> dataMap, String startDate, String endDate) {
        switch (type) {
            case "today":
            case "yesterday":
                for (int i = 0; i < 24; i++) {
                    labels.add(HOURS[i]);
                    values.add(dataMap.getOrDefault(i, 0.0));
                }
                return;
            case "week":
                for (int i = 0; i < 7; i++) {
                    labels.add(WEEK_DAYS[i]);
                    values.add(dataMap.getOrDefault(i, 0.0));
                }
                return;
            case "month":
                Calendar cal = Calendar.getInstance();
                int daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH);
                for (int i = 1; i <= daysInMonth; i++) {
                    labels.add(i + "日");
                    values.add(dataMap.getOrDefault(i, 0.0));
                }
                return;
            case "quarter":
                // v1.8.5（QA 第三轮 F14）：原实现按"当前系统季度"填标签，而 SQL 按用户窗口取数，
                // 查历史季度时标签与数据永远错位（实测查 2026-Q3 返回恒空图）。改为按查询窗口的
                // 月份区间填标签；无日期或跨年窗口（MONTH() 分组本身不支持跨年）回退旧行为。
                if (startDate != null && !startDate.isBlank() && endDate != null && !endDate.isBlank()) {
                    try {
                        LocalDate qs = LocalDate.parse(startDate, DATE_FORMATTER);
                        LocalDate qe = LocalDate.parse(endDate, DATE_FORMATTER);
                        int m1 = qs.getMonthValue(), m2 = qe.getMonthValue();
                        if (m1 <= m2) {
                            for (int i = m1; i <= m2; i++) {
                                labels.add(MONTHS[i - 1]);
                                values.add(dataMap.getOrDefault(i, 0.0));
                            }
                            return;
                        }
                    } catch (Exception e) {
                        log.warn("quarter 窗口解析失败，回退当前季度行为: {}", e.getMessage());
                    }
                }
                Calendar qCal = Calendar.getInstance();
                int currentQuarter = (qCal.get(Calendar.MONTH)) / 3;
                int startMonth = currentQuarter * 3 + 1;
                for (int i = startMonth; i < startMonth + 3; i++) {
                    labels.add(MONTHS[i - 1]);
                    values.add(dataMap.getOrDefault(i, 0.0));
                }
                return;
            case "year":
                for (int i = 1; i <= 12; i++) {
                    labels.add(MONTHS[i - 1]);
                    values.add(dataMap.getOrDefault(i, 0.0));
                }
                return;
            default:
                throw new BusinessException("不支持的报表类型：" + type);
        }
    }

    /**
     * 将明细行(含 year/month)透视成「主体 × 12 个月」结构，便于前端渲染年度/月度报表。
     */
    public static Map<String, Object> buildPivotResult(List<Map<String, Object>> detail, String nameKey, String year, String month) {
        Map<String, Map<String, Object>> partyMap = new LinkedHashMap<>();
        // ARC-02（v1.8.51）：金额/数量累加从 double 改为 BigDecimal。
        // 注意：输出仍沿用原有 Math.round(v*1000)/1000.0 等表达式（对 BigDecimal.doubleValue()
        // 求值），以保证既有报表数字口径不漂移 —— 本改动只消除「累加过程中的浮点误差」与
        // 「聚合列为 NULL/字符串时的 NPE/CCE」，不改变舍入规则与返回类型。
        BigDecimal grandTotal = BigDecimal.ZERO;
        for (Map<String, Object> row : detail) {
            Object nameObj = SqlRowReader.get(row, nameKey);
            // 防御 name 为 null 时 String.valueOf 生成 "null" 分类
            String name = nameObj != null ? String.valueOf(nameObj) : "";
            if (name.isEmpty()) {
                continue;
            }
            BigDecimal amount = decimalOf(SqlRowReader.get(row, "totalAmount"));
            BigDecimal qty = decimalOf(SqlRowReader.get(row, "totalNumber"));
            long orderCnt = decimalOf(SqlRowReader.get(row, "orderCount")).longValue();
            // month 可能来自 DATE_FORMAT(返回 String) 或 MONTH()(返回 Number)，统一健壮解析
            Object monthObj = SqlRowReader.get(row, "month");
            int m;
            if (monthObj instanceof Number) {
                m = ((Number) monthObj).intValue();
            } else {
                try {
                    m = Integer.parseInt(String.valueOf(monthObj).trim());
                } catch (Exception e) {
                    m = 0;
                }
            }
            // v1.5.3: 非法/解析失败的月份不再静默计入 1 月（报表错账且难察觉）——跳过该行并留痕
            if (m < 1 || m > 12) {
                log.warn("月度透视发现非法月份值：{}，该行已跳过", monthObj);
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> party = (Map<String, Object>) partyMap.get(name);
            if (party == null) {
                party = new LinkedHashMap<>();
                party.put("name", name);
                BigDecimal[] zeroMonths = new BigDecimal[12];
                java.util.Arrays.fill(zeroMonths, BigDecimal.ZERO);
                party.put("monthly", zeroMonths);
                party.put("totalNumber", BigDecimal.ZERO);
                party.put("totalAmount", BigDecimal.ZERO);
                party.put("orderCount", 0L);
                partyMap.put(name, party);
            }
            // 局部变量累计，减少 Map 反复 get/put 与 Number 拆装箱（全程精确十进制累加）
            BigDecimal[] monthly = (BigDecimal[]) party.get("monthly");
            monthly[m - 1] = monthly[m - 1].add(amount);
            BigDecimal totalNumber = ((BigDecimal) party.get("totalNumber")).add(qty);
            BigDecimal totalAmount = ((BigDecimal) party.get("totalAmount")).add(amount);
            long orderCount = ((Number) party.get("orderCount")).longValue() + orderCnt;
            party.put("totalNumber", totalNumber);
            party.put("totalAmount", totalAmount);
            party.put("orderCount", orderCount);
            grandTotal = grandTotal.add(amount);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> party : partyMap.values()) {
            BigDecimal[] monthly = (BigDecimal[]) party.get("monthly");
            List<Double> monthlyList = new ArrayList<>();
            // v1.6.0: 入库/出库金额 3 位小数、库存金额 2 位、数量 4 位小数
            // ARC-02：累加走 BigDecimal，舍入表达式与修复前完全一致（对 doubleValue 求值）
            for (BigDecimal v : monthly) monthlyList.add(Math.round(v.doubleValue() * 1000.0) / 1000.0);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("name", party.get("name"));
            r.put("monthly", monthlyList);
            r.put("totalNumber", Math.round(((BigDecimal) party.get("totalNumber")).doubleValue() * 10000.0) / 10000.0);
            r.put("totalAmount", Math.round(((BigDecimal) party.get("totalAmount")).doubleValue() * 1000.0) / 1000.0);
            r.put("orderCount", party.get("orderCount"));
            rows.add(r);
        }
        // 按年度总金额降序
        rows.sort((a, b) -> Double.compare(((Number) b.get("totalAmount")).doubleValue(), ((Number) a.get("totalAmount")).doubleValue()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("year", year);
        result.put("month", month);
        result.put("rows", rows);
        result.put("totalAmount", Math.round(grandTotal.doubleValue() * 1000.0) / 1000.0);
        return result;
    }
}
