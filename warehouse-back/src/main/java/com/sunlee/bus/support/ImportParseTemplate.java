package com.sunlee.bus.support;

import cn.hutool.poi.excel.ExcelReader;
import cn.hutool.poi.excel.ExcelUtil;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ExcelUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 导入解析流水线公共模板（v1.8.47，批次 3 / Q3）。
 *
 * <p><b>为什么需要它</b>：InportImportSupport（299 行）/ OutboundImportSupport（244 行）/
 * GoodsImportSupport（246 行）各自实现「读行 → 两阶段校验 → 预查 Map → 计数 → 错误收集」
 * 同构流水线，约 40% 结构重复：行数上限、错误文案格式、编码判定、Excel 读行循环
 * 修一处漏两处（实证：Excel 格式错误行在 Inport 侧漏计失败数、错误清单长度与
 * 「失败 X 条」对不上）。本模板收敛四类公共机制：
 * <ol>
 *   <li><b>读行</b>：{@link #readTypedRows} —— 表头跳行、空行跳过、单行格式异常计错并跳过；</li>
 *   <li><b>计数</b>：{@link Counters} —— 可变计数器（v1.8.33 教训：record 返回新实例导致计数丢失）；</li>
 *   <li><b>错误收集</b>：{@link #addError} —— 文案入列与失败计数<b>耦合在一处</b>，
 *       杜绝「加了错误忘了计数」（统一口径：一条错误 = 一次失败）；</li>
 *   <li><b>上限检查与响应</b>：{@link #checkRowLimit}/{@link #checkMonthLimit}/
 *       {@link #buildImportResult}/{@link #buildErrorResult}。</li>
 * </ol>
 * 外加 {@link #preloadByKey}（distinct 键 → 单次 IN 查询 → 键值 Map，空集零查询）。
 *
 * <p><b>不放进模板的部分</b>：字段映射（各模板列不同）、业务校验（文案与规则不同）、
 * 实体构建、落库策略（Inport/Outbound 走 {@code importReplaceByMonths}，Goods 走
 * {@link ImportBatchSupport} 分块）—— 各类只保留这些差异部分。
 *
 * @author sunlee
 */
public final class ImportParseTemplate {

    private ImportParseTemplate() {
        // 工具类禁止实例化
    }

    /**
     * 成功/失败计数器（可变）。
     *
     * <p>v1.8.33 由值类型 record 改为可变类：原 Counters 是 record，incFail() 返回新实例，
     * 各方法只修改自己的局部副本，导致调用方拿到的始终是初始 Counters(0,0)。
     */
    public static final class Counters {
        private int fail;

        public void incFail() {
            fail++;
        }

        public int getFail() {
            return fail;
        }
    }

    /**
     * 错误收集：错误条目入列 + 失败计数 +1。
     *
     * <p>两者必须同进同退 —— 历史上分开写时出现过「errors 有 3 条、fail=0」的口径漂移，
     * 前端提示「失败 0 条」却列出 3 条错误。条目可以是 String（Inport/Outbound 文案行）
     * 或 Map（Goods 的 {@code ExcelUtils.errorEntry}）。
     */
    public static <T> void addError(Counters c, List<T> errors, T entry) {
        c.incFail();
        errors.add(entry);
    }

    /**
     * Excel 行工厂：把原始单元格行映射为业务原始行对象。
     */
    @FunctionalInterface
    public interface RowFactory<T> {
        /**
         * @param lineNo Excel 行号（含表头偏移，从 2 起）
         * @param cells  原始单元格行
         * @return 业务行对象
         * @throws Exception 单行解析失败（计入错误并跳过）
         */
        T create(int lineNo, List<Object> cells) throws Exception;
    }

    /**
     * 读行：Excel → 原始行列表。
     *
     * <p>表头行（第 1 行）跳过；空行跳过；单行解析异常计一次失败并跳过
     * （文案与历史逐字一致：「第N行：数据格式错误，已跳过」）。
     *
     * <p>文件级 IO 异常上抛（调用方决定是包装错误响应还是重抛）；
     * 其他文件级异常也上抛 —— 是否兜成「文件解析失败：...」由调用方选择，
     * 以保持 Inport（兜底成错误响应）与 Outbound（Controller 兜底）各自的历史行为。
     *
     * @param file     上传文件
     * @param errors   错误清单出参
     * @param c        失败计数器出参
     * @param factory  行工厂
     * @return 业务原始行列表（可能为空，不会为 null）
     */
    public static <T> List<T> readTypedRows(MultipartFile file, List<String> errors,
                                            Counters c, RowFactory<T> factory) throws IOException {
        List<T> rawRows = new java.util.ArrayList<>();
        try (InputStream in = file.getInputStream(); ExcelReader reader = ExcelUtil.getReader(in)) {
            List<List<Object>> read = reader.read();
            for (int i = 1; i < read.size(); i++) {
                List<Object> row = read.get(i);
                if (row == null || row.isEmpty()) {
                    continue;
                }
                try {
                    rawRows.add(factory.create(i + 1, row));
                } catch (Exception e) {
                    addError(c, errors, "第" + (i + 1) + "行：数据格式错误，已跳过");
                }
            }
        }
        return rawRows;
    }

    /**
     * 批量预查：键集为空返回空 Map（零查询）；否则一次 IN 查询并按键归 Map
     * （重复键保留先者，与 {@code Collectors.toMap(..., (a,b)->a)} 一致）。
     *
     * @param keys   去重后的查询键（名称/编码等）
     * @param loader 实际查库动作（由调用方给出实体类型与列名）
     * @param keyGet 实体上的键取值
     * @return key → entity 映射
     */
    public static <T> Map<String, T> preloadByKey(Set<String> keys, Supplier<List<T>> loader,
                                                  Function<T, String> keyGet) {
        if (keys == null || keys.isEmpty()) {
            return Collections.emptyMap();
        }
        return loader.get().stream()
                .filter(e -> keyGet.apply(e) != null)
                .collect(Collectors.toMap(keyGet, Function.identity(), (a, b) -> a));
    }

    /**
     * 行数上限检查（v1.8.32 P3-4）。
     *
     * @param pendingSize 待落库行数
     * @return 超限时的错误提示；未超限返回 null
     */
    public static String checkRowLimit(int pendingSize) {
        if (pendingSize > ImportBatchSupport.MAX_TOTAL_ROWS) {
            return "本次导入 " + pendingSize + " 行，超过单次上限 "
                    + ImportBatchSupport.MAX_TOTAL_ROWS + " 行，请拆分文件后分次导入（未清空任何数据）";
        }
        return null;
    }

    /**
     * 月份数上限检查（v1.8.33）。
     *
     * @param months 涉及月份集合
     * @return 超限时的错误提示；未超限返回 null
     */
    public static String checkMonthLimit(Set<String> months) {
        if (months.size() > BizMonthUtils.MAX_PURGE_MONTHS) {
            return "本次导入涉及 " + months.size() + " 个月份（" + String.join("、", months)
                    + "），超过单次上限 " + BizMonthUtils.MAX_PURGE_MONTHS
                    + " 个，请确认月份列格式后分次导入（未清空任何数据）";
        }
        return null;
    }

    /**
     * 标准导入成功响应。
     *
     * <p>v1.8.75 / P2-2：{@code code/msg} 与 {@code data.success/fail/errors} 五个字段
     * 委托 {@link ExcelUtils#buildImportResult} 统一拼装（此前两处各持一份逐字相同的实现），
     * 本方法只追加入库/出库专有的 {@code purged} 与 {@code months}。
     *
     * <p><b>字段顺序即契约</b>：委托后 data 仍为 success → fail → errors → purged → months，
     * 与合并前逐字一致（见 {@code ResponseShapeV1875Test}）。
     */
    public static Map<String, Object> buildImportResult(int success, int fail, List<String> errors,
                                                        Integer purged, Set<String> months) {
        Map<String, Object> result = ExcelUtils.buildImportResult(new LinkedHashMap<>(), success, fail, errors);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.get("data");
        data.put("purged", purged == null ? 0 : purged);
        data.put("months", months);
        return result;
    }

    /**
     * 失败响应。
     */
    public static Map<String, Object> buildErrorResult(String msg) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", Constast.ERROR);
        result.put("msg", msg);
        return result;
    }

    /**
     * 「导入已撤销」统一前缀（v1.8.75 / P2-2）。
     *
     * <p>入库与出库两个导入端点在事务回滚后各自拼同一句前缀（业务异常与系统异常各一处，
     * 共 4 处）。文案必须逐字一致 —— 前端按「历史数据未发生变更」提示用户可安全重试，
     * 措辞漂移会让用户误判是否需要补录。收敛到此处后改一处即全局生效。
     */
    public static final String ROLLBACK_PREFIX = "导入已撤销（历史数据未发生变更）：";

    /**
     * 构造「导入已撤销」错误条目文案（逐字保持历史口径）。
     *
     * @param detail 原因（业务异常 message，或固定文案「系统繁忙，请稍后重试」）
     * @return 完整错误条目
     */
    public static String rollbackMessage(String detail) {
        return ROLLBACK_PREFIX + detail;
    }

    /**
     * 单元格取值快捷方法（与 {@link ExcelUtils} 口径一致，供行工厂内联使用）。
     */
    public static String cellStr(List<Object> row, int idx) {
        return ExcelUtils.cellStr(row, idx);
    }
}
