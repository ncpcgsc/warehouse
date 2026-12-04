package com.sunlee.sys.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 统一时间源（v1.8.52 / T-02）。
 *
 * <p><b>为什么需要</b>：改造前全项目有 10 处直接调用
 * {@code LocalDate.now()} / {@code LocalDateTime.now()}，分布在月末快照调度、
 * 单据编号日期段、报表默认区间、备份文件命名等处。这些逻辑在
 * <b>跨月 / 跨年边界</b>的行为只能靠「改操作系统时间」来测 —— 实际上等于测不了。
 *
 * <p>注入 {@link Clock} 后，测试侧只需 {@code Clock.fixed(Instant.parse("2026-01-31T23:59:59Z"), zone)}
 * 就能把「1 月 31 日 23:59 触发月末快照」变成一行可复现的断言。
 *
 * <p><b>生产语义零变更</b>：默认 Bean 就是 {@code Clock.systemDefaultZone()}，
 * 与直接调用 {@code LocalDate.now()} 完全等价（同样的默认时区、同样的系统时钟）。
 *
 * <p><b>静态工具类的处理</b>：{@code BusNoGenerator}、{@code ReportBuildSupport}
 * 的方法是 {@code static} 且被大量静态调用，无法字段注入。它们改为
 * 「新增带 {@link Clock} 参数的重载 + 原签名委托系统时钟」——既保持全部既有调用点
 * 不变，又让测试可以直接驱动时间。
 */
@Configuration
public class ClockConfig {

    /**
     * 系统时钟 Bean。
     *
     * <p>用 {@code systemDefaultZone()} 而非 {@code systemUTC()}：项目里所有业务日期
     * 都按 JVM 默认时区（现场为 Asia/Shanghai）计算，换成 UTC 会让
     * 「今天」在 08:00 之前错位一天，属于静默的语义变更。
     */
    @Bean
    public Clock systemClock() {
        return Clock.systemDefaultZone();
    }
}
