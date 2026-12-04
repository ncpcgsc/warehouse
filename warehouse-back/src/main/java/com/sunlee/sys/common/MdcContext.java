package com.sunlee.sys.common;

import org.slf4j.MDC;

import java.util.Map;
import java.util.concurrent.Callable;

/**
 * MDC 上下文跨线程传递（v1.8.52 / O-01）。
 *
 * <p><b>为什么需要</b>：{@link MDC} 是 {@link ThreadLocal} 实现的，线程切换即丢失。
 * 本项目的操作日志走异步有界线程池（{@code OperationLogSupport}），备份恢复走
 * 独立读取池（{@code SnapshotRestoreService}）——若不显式传递，
 * 子线程写出的日志<b>没有请求关联 ID</b>，排障时无法把它与触发它的 HTTP 请求对上。
 *
 * <p>用法：提交任务时用 {@code executor.execute(MdcContext.wrap(task))}。
 * 调色板（copy of context map）在<b>提交线程</b>捕获，在<b>执行线程</b>恢复，
 * 执行结束（含异常）后清除，避免污染线程池中复用到的下一个任务。
 *
 * <p><b>为什么不用 Spring 的 {@code TaskDecorator}</b>：本项目的线程池是
 * {@code new ThreadPoolExecutor(...)} 手工构造的（见 OperationLogSupport:82），
 * 没有走 {@code ThreadPoolTaskExecutor}，因此拿不到 {@code setTaskDecorator}。
 * 用静态包装器在调用点显式包裹，更直接、也不依赖具体执行器实现。
 */
public final class MdcContext {

    private MdcContext() {
    }

    /**
     * 包装 {@link Runnable}：捕获当前线程 MDC，在执行线程恢复，执行后还原。
     */
    public static Runnable wrap(Runnable task) {
        if (task == null) {
            return null;
        }
        Map<String, String> snapshot = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> before = MDC.getCopyOfContextMap();
            try {
                applyOrClear(snapshot);
                task.run();
            } finally {
                applyOrClear(before);
            }
        };
    }

    /**
     * 包装 {@link Callable}：语义同 {@link #wrap(Runnable)}。
     */
    public static <T> Callable<T> wrap(Callable<T> task) {
        if (task == null) {
            return null;
        }
        Map<String, String> snapshot = MDC.getCopyOfContextMap();
        return () -> {
            Map<String, String> before = MDC.getCopyOfContextMap();
            try {
                applyOrClear(snapshot);
                return task.call();
            } finally {
                applyOrClear(before);
            }
        };
    }

    private static void applyOrClear(Map<String, String> ctx) {
        if (ctx == null || ctx.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(ctx);
        }
    }
}
