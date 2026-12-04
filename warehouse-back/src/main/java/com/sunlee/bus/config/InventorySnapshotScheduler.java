package com.sunlee.bus.config;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.service.IInventorySnapshotService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 库存快照调度（v1.8.6）：每月月末自动生成 + 缺失自动补生成。
 *
 * <p><b>三个入口，同一出口</b>：全部收敛到
 * {@code generateMonthlySnapshot}（准点/手动，先删后重建）或
 * {@code generateMonthEndSnapshotIfAbsent}（补生成，只补缺不动已有行）。
 *
 * <ol>
 *   <li><b>月末准点</b>：cron {@code L}（本月最后一天）23:55 生成当月快照——
 *       {@code L} 由调度器按日历计算，28/29/30/31 大小月/闰年不会错位；</li>
 *   <li><b>每日补检</b>：每天 00:40 检查「昨天是否为某月最后一天」，是且该日无快照 → 补生成。
 *       月底当天服务器未开机/任务未触发时，最迟次日凌晨 00:40 自动补上
 *       （业务语义即「月底没生成、月初自动补生成」）；</li>
 *   <li><b>启动补检</b>：应用就绪后检查「最近一个已结束的自然月末」是否有快照，
 *       缺失则补——覆盖服务器连续停机跨过整个月初的情形。v1.8.51 起可用配置关闭。</li>
 * </ol>
 *
 * <p><b>补生成的口径</b>：快照的是<b>补跑时刻</b>的库存结存，归属到缺失的月末日期。
 * 月底 23:55 与次日凌晨 00:40 之间通常无出入库，两者结果一致；
 * 若月末深夜确有单据，补生成记录的是最新结存（历史余额不可恢复，这是最优近似）。
 * 只补「最近一个缺失的月末」，更早的月末已无法用当前结存近似，宁缺毋滥。
 *
 * <p><b>幂等</b>：同日期重复生成被命名锁串行化 + 先删后插（准点/手动），
 * 补生成路径先查存在性、有则跳过，任意入口重复执行均无重复行。
 */
@Component
@Slf4j
public class InventorySnapshotScheduler {

    @Autowired
    private IInventorySnapshotService inventorySnapshotService;

    /**
     * v1.8.52 / T-02：统一时间源。
     *
     * <p>字段初值给 {@code systemDefaultZone()} 而非留 null：本类存在被直接
     * {@code new} 出来做纯单元测试的用法（Spring 不注入），留 null 会在
     * {@code LocalDate.now(clock)} 处 NPE。有 Spring 容器时 {@code @Autowired}
     * 覆盖为容器内的 {@code systemClock} Bean，语义完全一致。
     */
    @Autowired
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    /**
     * v1.8.51 / OBS-01：启动补检开关。
     *
     * <p>{@link ApplicationReadyEvent} 在<b>每次 Spring 上下文就绪</b>时都会触发，
     * 包含 {@code mvn test} 里的 {@code @SpringBootTest} —— 实测测试启动会打印
     * 「最近月末快照缺失，启动时补生成」并真的写一行快照，污染测试基线、
     * 且结果依赖「上次测试跑到哪天」，难以复现。
     *
     * <p>生产默认 {@code true}，保持既有行为不变；{@code application-test.yml}
     * 显式置 {@code false}，测试启动零写库副作用。需要临时关闭生产补检时
     * 也可用启动参数 {@code --warehouse.snapshot.backfill-on-startup=false} 覆盖。
     */
    @Value("${warehouse.snapshot.backfill-on-startup:true}")
    private boolean backfillOnStartup = true;

    /** 月末准点生成：每月最后一天 23:55（Asia/Shanghai）。 */
    @Scheduled(cron = "0 55 23 L * ?", zone = "Asia/Shanghai")
    public void autoGenerateMonthlySnapshot() {
        try {
            String snapshotDate = LocalDate.now(clock).format(DateTimeFormatter.ISO_LOCAL_DATE);
            inventorySnapshotService.generateMonthlySnapshot(snapshotDate);
            log.info("[库存快照] 月末快照生成成功: {}", snapshotDate);
        } catch (Exception e) {
            log.error("[库存快照] 月末快照生成失败", e);
        }
    }

    /** 每日补检：昨天是某月最后一天且该日无快照 → 补生成（00:40）。 */
    @Scheduled(cron = "0 40 0 * * ?", zone = "Asia/Shanghai")
    public void backfillYesterdayMonthEnd() {
        try {
            LocalDate yesterday = LocalDate.now(clock).minusDays(1);
            if (!isMonthEnd(yesterday)) {
                return;
            }
            boolean created = inventorySnapshotService
                    .generateMonthEndSnapshotIfAbsent(yesterday.format(DateTimeFormatter.ISO_LOCAL_DATE));
            if (created) {
                log.info("[库存快照] 月末快照缺失，已于次日补生成: {}", yesterday);
            }
        } catch (Exception e) {
            log.error("[库存快照] 次日补检失败", e);
        }
    }

    /**
     * 启动补检：应用就绪后检查「最近一个已结束的自然月末」是否缺快照。
     * 覆盖停机跨过月初、每日补检连续未触发的情形；已有快照则零副作用。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void backfillOnStartup() {
        if (!backfillOnStartup) {
            log.info("[库存快照] 启动补检已关闭（warehouse.snapshot.backfill-on-startup=false）");
            return;
        }
        try {
            LocalDate lastMonthEnd = LocalDate.now(clock).withDayOfMonth(1).minusDays(1);
            boolean created = inventorySnapshotService
                    .generateMonthEndSnapshotIfAbsent(lastMonthEnd.format(DateTimeFormatter.ISO_LOCAL_DATE));
            if (created) {
                log.info("[库存快照] 最近月末快照缺失，启动时补生成: {}", lastMonthEnd);
            }
        } catch (Exception e) {
            log.error("[库存快照] 启动补检失败", e);
        }
    }

    private static boolean isMonthEnd(LocalDate date) {
        return date.getDayOfMonth() == date.lengthOfMonth();
    }
}
