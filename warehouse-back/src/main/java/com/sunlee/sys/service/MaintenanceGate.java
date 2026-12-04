package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 高危数据维护闸门（v1.8.51 · CON-08 / CON-09 / CON-12）。
 *
 * <p><b>要堵的三个洞</b>：
 * <ol>
 *   <li><b>CON-08 单飞互斥</b>：覆盖导入 / 选择性清空 / 快照恢复（含历史入口）此前各自
 *       {@code ProcessBuilder} 起 dump 与 mariadb.exe 灌 DROP/CREATE/INSERT，并发执行会
 *       DDL 互踩、业务表被 DROP、其它请求撞 MDL 长时间阻塞。本闸门用进程级
 *       {@link ReentrantLock#tryLock()} 保证任一时刻只有一个维护操作。</li>
 *   <li><b>CON-09 快照-清库窗口</b>：快照（事务外、最长 300s）与清库事务之间存在窗口，
 *       窗口内提交的业务写入既不在快照中、又会被 DELETE 清掉 → 不可恢复丢失。
 *       本闸门在<b>整个</b>「快照 → 清库事务 → 回显」期间置维护模式标志，
 *       由 {@code MaintenanceGuardInterceptor} 拒绝新的业务写请求，并等待已进入的
 *       写请求排空后才允许 action 开始。</li>
 *   <li><b>CON-12 资源</b>：维护操作全局串行后，HTTP 工作线程不再被多个并发高危请求
 *       同时占用最长 10 分钟。</li>
 * </ol>
 *
 * <p><b>并发正确性</b>：{@link #tryEnterWrite()} 用 CAS 登记在途写并<b>双检</b>维护标志，
 * 因此不会出现「写请求已经越过检查、闸门却以为没有在途写」的竞态：
 * 要么写请求先登记（闸门随后等待其排空），要么它看到维护标志并被拒绝。
 *
 * <p><b>作用域</b>：单 JVM 有效。本项目现场为单实例部署；若未来多实例，
 * 需把 {@code tryLock} 换成 MariaDB {@code GET_LOCK('warehouse_maintenance', 0)}，
 * 但维护标志与在途写计数仍只在本实例生效，多实例需另行设计分布式读写锁。
 */
@Service
@Slf4j
public class MaintenanceGate {

    /** 等待已进入的写请求排空的最长时间；超时宁可中止维护，也不带着窗口继续清库 */
    private static final long DRAIN_TIMEOUT_MS = 30_000L;
    private static final long DRAIN_POLL_MS = 10L;

    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicInteger inflightWrites = new AtomicInteger();

    private volatile boolean maintenance = false;
    private volatile String operation = null;

    /**
     * 在维护模式下独占执行一段高危操作。
     *
     * @param op     操作名（用于并发拒绝文案与日志）
     * @param action 完整的「快照 → 清库事务 → 回显」流程
     * @throws BusinessException 已有维护操作在执行，或在途写请求排空超时
     */
    public <T> T runExclusive(String op, Supplier<T> action) {
        if (!lock.tryLock()) {
            throw new BusinessException("系统正在执行「" + operation
                    + "」，请等待该操作完成后再重试");
        }
        maintenance = true;
        operation = op;
        try {
            drainInflightWrites(op);
            log.warn("[维护闸门] 进入维护模式（写操作暂不可用）op={}", op);
            return action.get();
        } finally {
            maintenance = false;
            operation = null;
            lock.unlock();
            log.info("[维护闸门] 退出维护模式 op={}", op);
        }
    }

    private void drainInflightWrites(String op) {
        long deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS;
        while (inflightWrites.get() > 0) {
            if (System.currentTimeMillis() > deadline) {
                throw new BusinessException("仍有 " + inflightWrites.get()
                        + " 个写请求尚未结束，「" + op + "」已中止（未修改任何数据），请稍后重试");
            }
            try {
                Thread.sleep(DRAIN_POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BusinessException("等待写请求结束被中断，「" + op + "」已中止（未修改任何数据）");
            }
        }
    }

    /**
     * 普通写请求进入时登记；维护模式下返回 {@code false} 由拦截器拒绝。
     * 双检保证与 {@link #runExclusive} 开启维护标志之间无漏网窗口。
     */
    public boolean tryEnterWrite() {
        for (;;) {
            if (maintenance) {
                return false;
            }
            int n = inflightWrites.get();
            if (!inflightWrites.compareAndSet(n, n + 1)) {
                continue;
            }
            if (maintenance) {
                inflightWrites.decrementAndGet();
                return false;
            }
            return true;
        }
    }

    /** 写请求结束（含异常路径）时释放登记 */
    public void exitWrite() {
        inflightWrites.decrementAndGet();
    }

    public boolean isMaintenance() {
        return maintenance;
    }

    public String currentOperation() {
        return operation;
    }

    public int inflightWrites() {
        return inflightWrites.get();
    }
}
