package com.sunlee.bus.support;


import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 批量导入落库支撑组件：把「N 次单行 INSERT」折叠为「N / CHUNK_SIZE 次批量 INSERT」。
 *
 * <p><b>为什么需要</b>：Excel 导入原先逐行 {@code service.save(entity)}，每行一个独立事务。
 * 现场实测（v1.4.9）300 行供应商导入耗时 786ms，单行 2.62ms；而等价的直接 SQL 试验
 * （bench_insert_v149.py，同样 300 行）显示成本由两块构成：
 * <ul>
 *   <li>每行一次 commit 的日志刷盘 —— 合成单事务可省 47%（319ms → 170ms）；</li>
 *   <li>每行的语句解析与网络往返 —— 单条多值 INSERT 可省 59%（319ms → 132ms）。</li>
 * </ul>
 * 批量化能同时消掉这两块，而这两块正是导入慢的全部原因。
 *
 * <p><b>语义保证（与逐行 save 完全一致）</b>：
 * <ol>
 *   <li>成功行照常落库；失败行照常给出「Excel 行号 + 原因」，不因批量而丢失定位精度；</li>
 *   <li>某一批失败时自动退化为该批逐行写入，错误明细与优化前逐字相同；</li>
 *   <li>批量写入在开启 {@code rewriteBatchedStatements} 后是<b>单条多值 INSERT</b>，
 *       具备语句级原子性，故回退逐行时不会重复插入该批中已写入的行。</li>
 * </ol>
 *
 * <p><b>调用约定（重要）</b>：本组件<b>不</b>开启外层事务。{@code saveBatch} 自带事务边界
 * （{@code ServiceImpl#saveBatch} 标注了 {@code @Transactional}）。若调用方再套一层
 * {@code @Transactional}，某批失败会把共享事务标记为 rollback-only，随后的逐行回退将全部抛
 * {@code UnexpectedRollbackException}，导致整次导入失败 —— 所以务必让每批独立提交。
 *
 * @author sunlee
 */
@Component
@Slf4j
public class ImportBatchSupport {

    /** 单批行数：兼顾 SQL 长度（多值 INSERT 过长会撞 max_allowed_packet）与批次数 */
    public static final int CHUNK_SIZE = 200;

    /**
     * 单次导入总行数上限：与 CHUNK_SIZE 解耦——CHUNK 是落库优化粒度，本值是反 OOM/DoS
     * 的硬性截断（攻击者传 10 万行 Excel 一次性灌入会令前端/后端内存双双爆掉）。
     * 现场实测 5000 行覆盖 99% 业务场景；超出即拒绝并要求用户拆分文件。
     */
    public static final int MAX_TOTAL_ROWS = 5000;

    /**
     * 分块批量落库，失败自动回退逐行。
     *
     * @param pending     待写入实体列表，顺序与 {@code excelRows} 严格一一对应
     * @param excelRows   各实体对应的 Excel 行号，用于失败时定位到具体行
     * @param batchSaver  批量写入动作，如 {@code chunk -> providerService.saveBatch(chunk)}
     * @param singleSaver 单行写入动作，抛异常即表示该行失败，
     *                    如 {@code (entity, row) -> providerService.save(entity)}
     * @param <T>         实体类型
     * @return 落库结果（成功行数 + 逐行失败明细），永不为 null
     */
    public <T> Outcome saveInChunks(List<T> pending, List<Integer> excelRows,
                                    Consumer<List<T>> batchSaver,
                                    BiConsumer<T, Integer> singleSaver) {
        Outcome outcome = new Outcome();
        if (pending == null || pending.isEmpty()) {
            return outcome;
        }
        // v1.8.32 P3-4：总量硬截断（CHUNK_SIZE 是落库分片粒度，本处是请求级 DoS 防护）
        if (pending.size() > MAX_TOTAL_ROWS) {
            throw new IllegalArgumentException(
                    "单次导入行数不能超过 " + MAX_TOTAL_ROWS + "（实际 " + pending.size()
                            + " 行），请拆分文件后分次导入");
        }
        // 防御：调用方必须保证 pending 与 excelRows 一一对应；
        // 若长度不齐而静默放行，失败路径会在 excelRows.get(i) 处抛 IndexOutOfBounds，
        // 表现为"系统繁忙"而非可读的失败明细 —— 宁可在这里立即暴露。
        if (excelRows == null || excelRows.size() != pending.size()) {
            throw new IllegalArgumentException("excelRows 必须与 pending 一一对应（"
                    + (excelRows == null ? 0 : excelRows.size()) + " vs " + pending.size() + "）");
        }
        for (int from = 0; from < pending.size(); from += CHUNK_SIZE) {
            int to = Math.min(from + CHUNK_SIZE, pending.size());
            // 复制一份：避免把 subList 视图交给 Driver/MyBatis，列表后续变动会影响正在执行的批
            List<T> chunk = new ArrayList<>(pending.subList(from, to));
            try {
                batchSaver.accept(chunk);
                outcome.success += chunk.size();
            } catch (Exception batchError) {
                // 带上该批的 Excel 行范围，否则现场日志只知"有一批失败"却不知是哪一批
                log.warn("批量写入失败（Excel 行 {}–{}，共 {} 行），回退为逐行写入：{}",
                        excelRows.get(from), excelRows.get(to - 1), chunk.size(), batchError.getMessage());
                for (int i = from; i < to; i++) {
                    try {
                        singleSaver.accept(pending.get(i), excelRows.get(i));
                        outcome.success++;
                    } catch (Exception rowError) {
                        outcome.addError(excelRows.get(i), "写入失败：" + rowError.getMessage());
                    }
                }
            }
        }
        return outcome;
    }

    /** 落库结果：成功行数 + 逐行失败明细 */
    public static class Outcome {
        private int success;
        private final List<RowError> errors = new ArrayList<>();

        void addError(int row, String message) {
            errors.add(new RowError(row, message));
        }

        public int getSuccess() {
            return success;
        }

        public List<RowError> getErrors() {
            return errors;
        }
    }

    /** 单行失败明细：Excel 行号 + 原因 */
    public static class RowError {
        private final int row;
        private final String message;

        RowError(int row, String message) {
            this.row = row;
            this.message = message;
        }

        public int getRow() {
            return row;
        }

        public String getMessage() {
            return message;
        }
    }
}
