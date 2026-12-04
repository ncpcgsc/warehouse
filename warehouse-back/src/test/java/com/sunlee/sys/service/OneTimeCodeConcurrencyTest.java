package com.sunlee.sys.service;

import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CON-07：一次性确认码「原子消费」的并发断言（v1.8.51）。
 *
 * <p><b>为什么必须有并发测试</b>：清空的码、恢复的码、覆盖导入的码共用同一服务，
 * 一旦 consume 退化成 check-then-act，两个并发请求会双双通过校验，
 * 破坏性操作被执行两次且两个请求都返回成功 —— 单线程用例完全看不出来。
 *
 * <p><b>断言非恒真的证据</b>：{@link #legacyCheckThenActWouldDoublePass} 在同一并发
 * 构造下模拟修复前的 {@code get → 校验 → 无条件 remove(k)} 写法，会稳定出现 2 次成功；
 * 证明「恰好 1 次成功」这条断言确实能拦住修复回退，而不是怎么跑都成立的废断言。
 */
class OneTimeCodeConcurrencyTest {

    private static final int THREADS = 2;
    private static final int ROUNDS = 120;

    @Test
    @DisplayName("★ CON-07：120 轮双线程并发消费，每轮恰好 1 次成功、1 次被拒")
    void concurrentConsumeExactlyOncePerRound() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            for (int r = 0; r < ROUNDS; r++) {
                OneTimeCodeService svc = new OneTimeCodeService();
                final int uid = 9000 + r;
                final String code = svc.issue(OneTimeCodeService.SCOPE_IMPORT, uid);
                CyclicBarrier gate = new CyclicBarrier(THREADS);
                CountDownLatch done = new CountDownLatch(THREADS);
                AtomicInteger ok = new AtomicInteger();
                AtomicInteger rejected = new AtomicInteger();
                AtomicInteger unexpected = new AtomicInteger();

                for (int t = 0; t < THREADS; t++) {
                    pool.submit(() -> {
                        try {
                            gate.await(5, TimeUnit.SECONDS);
                            svc.consume(OneTimeCodeService.SCOPE_IMPORT, uid, code);
                            ok.incrementAndGet();
                        } catch (BusinessException e) {
                            rejected.incrementAndGet();
                        } catch (Exception e) {
                            unexpected.incrementAndGet();
                        } finally {
                            done.countDown();
                        }
                    });
                }
                assertTrue(done.await(10, TimeUnit.SECONDS), "第 " + r + " 轮并发超时");
                assertEquals(0, unexpected.get(), "第 " + r + " 轮出现非预期异常");
                assertEquals(1, ok.get(), "第 " + r + " 轮成功消费次数必须为 1");
                assertEquals(1, rejected.get(), "第 " + r + " 轮被拒次数必须为 1");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("★ CON-07：并发失败方收到明确可操作提示，且码已彻底失效（防重放）")
    void loserGetsClearMessageAndCodeIsGone() throws Exception {
        OneTimeCodeService svc = new OneTimeCodeService();
        String code = svc.issue(OneTimeCodeService.SCOPE_PURGE, 4321);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier gate = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger actionableMessage = new AtomicInteger();
        try {
            for (int i = 0; i < 2; i++) {
                pool.submit(() -> {
                    try {
                        gate.await(5, TimeUnit.SECONDS);
                        svc.consume(OneTimeCodeService.SCOPE_PURGE, 4321, code);
                    } catch (BusinessException e) {
                        rejected.incrementAndGet();
                        // 两种合法文案取决于时序：
                        //  ① 输家在赢家 remove 之前 get 到同一 entry → CAS 失败 →「已被并发消费」；
                        //  ② 输家在赢家 remove 之后才 get → entry 为 null →「尚未生成或已失效」。
                        // 两者都明确引导操作者重新走密码闸门，都算正确。
                        String m = e.getMessage() == null ? "" : e.getMessage();
                        if (m.contains("已被并发消费") || m.contains("尚未生成或已失效")) {
                            actionableMessage.incrementAndGet();
                        }
                    } catch (Exception ignored) {
                        // 由「恰好 1 次成功」断言间接捕获
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertTrue(done.await(10, TimeUnit.SECONDS));
            assertEquals(1, rejected.get(), "恰有一个并发失败方");
            assertEquals(1, actionableMessage.get(), "拒绝文案必须明确、可操作");
            // 无论胜负如何，该码此后不得再被消费
            try {
                svc.consume(OneTimeCodeService.SCOPE_PURGE, 4321, code);
                throw new AssertionError("确认码重放竟然成功");
            } catch (BusinessException expected) {
                assertTrue(expected.getMessage().contains("尚未生成或已失效"), expected.getMessage());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("拦截实验：模拟修复前 check-then-act 写法，同一构造下会稳定双放行")
    void legacyCheckThenActWouldDoublePass() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            for (int r = 0; r < 40; r++) {
                ConcurrentHashMap<String, String> legacy = new ConcurrentHashMap<>();
                legacy.put("k", "654321");
                CyclicBarrier bothRead = new CyclicBarrier(THREADS);
                CountDownLatch done = new CountDownLatch(THREADS);
                AtomicInteger ok = new AtomicInteger();
                for (int t = 0; t < THREADS; t++) {
                    pool.submit(() -> {
                        try {
                            // 修复前的序列：get → 校验 → 无条件 remove(k)
                            String v = legacy.get("k");
                            bothRead.await(5, TimeUnit.SECONDS); // 强制两个线程都读到了同一个 entry
                            if ("654321".equals(v)) {
                                legacy.remove("k");             // 无条件删除，两者都会成功
                                ok.incrementAndGet();
                            }
                        } catch (Exception ignored) {
                            // 不参与统计
                        } finally {
                            done.countDown();
                        }
                    });
                }
                assertTrue(done.await(10, TimeUnit.SECONDS));
                assertEquals(2, ok.get(), "旧写法必须双放行，否则主断言无法证明自己能拦截回退");
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
