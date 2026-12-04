package com.sunlee.bus.support;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.enums.BizModuleEnum;
import com.sunlee.bus.service.IOperationLogService;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 操作日志支撑组件：统一写入 {@code bus_operation_log}。
 *
 * <p><b>抽取动机</b>：原 {@code TransferServiceImpl}、{@code StocktakingServiceImpl}、
 * {@code RequisitionServiceImpl} 各自持有一份完全相同的
 * {@code private void writeLog(String type, String desc, String operator)}，
 * 仅 {@code setModule(...)} 的字符串不同。三处重复实现意味着任何一处改动（如增加操作人 IP、
 * 调整时间字段精度）都要改三遍，极易遗漏。
 *
 * <p><b>对外契约</b>：
 * <pre>
 *   operationLogSupport.write(BizModuleEnum.TRANSFER, "审核执行", "调拨单：12 ...", "张三");
 * </pre>
 *
 * <p><b>容错策略</b>：操作日志属于旁路记录，写失败不应阻断主业务事务，
 * 因此内部捕获所有异常并降级为 warn 日志。
 *
 * <p><b>v1.8.51 / CON-11（事务传播与连接池）</b>：此前 {@code write()} 在主业务事务内
 * 同步调用 {@code IOperationLogService#recordInNewTransaction}（REQUIRES_NEW）——
 * Spring 会<b>挂起外层事务再向连接池借第 2 条连接</b>，而此刻外层已持有 claimAudit
 * 行锁与 bus_goods / bus_stock 行锁。现场 {@code max-active=20}，≥20 并发审核时
 * 连接池饥饿，集体等到 5s 超时被 write 的 catch 吞成 warn，外层行锁白白多持 5s，
 * 反向诱发 1205/1213（与 CON-01 互为放大器）。
 *
 * <p><b>现方案</b>：
 * <ol>
 *   <li>处在活跃事务中时，<b>不写库</b>，只登记事务同步回调；</li>
 *   <li>{@code afterCommit()}（提交）/ {@code afterCompletion(ROLLED_BACK)}（回滚）
 *       再把写日志任务投递给<b>有界线程池</b>。异步线程没有任何事务上下文，
 *       {@code record()} 的 REQUIRED 会开一个独立新事务、借 1 条连接，
 *       且此时外层事务已结束、行锁已释放 —— 不再出现「一个请求同时占 2 条连接」；</li>
 *   <li>保留 REQUIRES_NEW 时代的「操作留痕」语义：主业务回滚也记一条日志
 *       （只记成功操作会掩盖失败审核，审计上不可接受）；</li>
 *   <li>无事务上下文时直接投递（行为等价于原来的同步写，但统一走同一入口）。</li>
 * </ol>
 *
 * <p><b>有界</b>：固定 1~2 个工作线程 + 容量 {@value #QUEUE_CAPACITY} 的有界队列，
 * 队列满时由提交线程兜底执行（CallerRunsPolicy）——不丢日志、不无限堆积、不 OOM。
 *
 * <p><b>注意</b>：{@link #writeStrict} 仍为「必须落库」的审计敏感场景保留同步写入，
 * 不在本次异步化范围内。
 *
 * <p><b>v1.8.53 候选 / T-01</b>：整笔重放（{@link DeadlockRetryAspect}）场景下，
 * 失败尝试的「回滚留痕」与重放成功后的「提交日志」内容完全相同，会被审计误读为
 * 「同一审核执行了两次」。现把重放窗口内的回滚留痕交给 {@link ReplayContext} 挂起，
 * 由切面的终态决策决定抑制（还会重放）或投递（最终失败），提交路径不受影响；
 * 同时给重放窗口内的日志描述附加 {@code [replay=... attempt=...]} 关联信息，
 * 无需新增字段、无需 SQL 迁移。<b>无重放上下文时行为逐字不变</b>。
 *
 * @author sunlee
 */
@Component
@Slf4j
public class OperationLogSupport {

    /** 有界日志队列容量；超出后由提交线程兜底，避免无界堆积 */
    static final int QUEUE_CAPACITY = 512;

    @Autowired
    private IOperationLogService operationLogService;

    /**
     * 有界异步日志执行器。声明为 {@link Executor} 而非 final 字段，
     * 便于单元测试注入同步执行器以获得确定性断言。
     */
    private Executor logExecutor = newDefaultExecutor();

    private static ExecutorService newDefaultExecutor() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 2,
                60L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                r -> {
                    Thread t = new Thread(r, "oplog-writer");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /**
     * 写入一条操作日志（失败不阻断主业务）。
     *
     * @param module   业务模块枚举
     * @param type     操作类型，如"发起调拨"/"审核调账"/"驳回"/"作废"/"删除"
     * @param desc     操作描述
     * @param operator 操作人姓名（由 {@link CurrentOperatorSupport} 解析得到）
     */
    public void write(BizModuleEnum module, String type, String desc, String operator) {
        final String moduleName = module.getModule();
        final String fType = type;
        // v1.8.53 / T-01：重放窗口内附加关联 ID（无上下文时 decorate 原样返回，行为不变）
        final String fDesc = ReplayContext.decorate(desc);
        final String fOperator = operator;
        // 快照全部入参：异步执行时调用方的对象可能已变化，ThreadLocal/WebUtils 也已失效
        Runnable task = () -> safeRecord(fType, moduleName, fDesc, fOperator);

        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch(task);
                }

                @Override
                public void afterCompletion(int status) {
                    // 回滚也留痕（保持 REQUIRES_NEW 时代语义）；提交已由 afterCommit 处理，避免重复。
                    // 重放窗口内先挂起：若这次失败只是中间态、马上会整笔重放，抑制掉可避免
                    // 「一次审核两条日志」；最终失败或普通业务异常由切面的终态决策补投递。
                    // 挂起的是「投递动作」而非「写库动作」，补投递仍走有界线程池。
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        ReplayContext.holdRollbackTrace(() -> dispatch(task));
                    }
                }
            });
        } else {
            // 无事务上下文：直接投递（有界池 + CallerRuns 兜底）
            dispatch(task);
        }
    }

    /** 包级可见：投递到有界执行器，便于单测用同步 Executor 驱动确定性断言。 */
    void dispatch(Runnable task) {
        try {
            // v1.8.52 / O-01：MDC（traceId）是 ThreadLocal，投递到 oplog-writer 线程后会丢失。
            // 在这里显式捕获并传递，使异步写出的操作日志也能用 rid 与原始请求对上。
            // CallerRunsPolicy 兜底执行时在调用线程运行，包裹是无副作用的幂等操作。
            logExecutor.execute(com.sunlee.sys.common.MdcContext.wrap(task));
        } catch (RuntimeException e) {
            // 执行器已关闭 / 拒绝：日志是旁路，绝不把异常抛回业务链路
            log.warn("操作日志投递失败，已降级跳过: reason={}", e.getMessage());
        }
    }

    private void safeRecord(String type, String module, String desc, String operator) {
        try {
            // 异步线程无事务上下文：REQUIRED 会开启独立新事务，借且仅借 1 条连接
            operationLogService.record(type, module, desc, operator);
        } catch (Exception e) {
            log.warn("操作日志写入失败，module={}, type={}, desc={}, operator={}, reason={}",
                    module, type, desc, operator, e.getMessage());
        }
    }

    /**
     * 写入操作日志失败时抛出业务异常——用于"日志必须落库"的审计敏感场景。
     * 保持同步写入，不参与 CON-11 异步化。
     *
     * @param module   业务模块枚举
     * @param type     操作类型
     * @param desc     操作描述
     * @param operator 操作人姓名
     * @throws com.sunlee.sys.exception.BusinessException 写入失败
     */
    public void writeStrict(BizModuleEnum module, String type, String desc, String operator) {
        OperationLog opLog = new OperationLog();
        opLog.setModule(module.getModule());
        opLog.setType(type);
        opLog.setDescription(desc);
        opLog.setOperateperson(operator);
        opLog.setOperatetime(new Date());
        operationLogService.save(opLog);
    }

    @PreDestroy
    public void shutdown() {
        if (logExecutor instanceof ExecutorService) {
            ExecutorService es = (ExecutorService) logExecutor;
            es.shutdown();
            try {
                if (!es.awaitTermination(5, TimeUnit.SECONDS)) {
                    es.shutdownNow();
                }
            } catch (InterruptedException e) {
                es.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
