package com.sunlee.bus.support;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 单据 ID 生成器（v1.7.3）——入库单 {@code RK+yyMMddHHmm+序号}、
 * 出库单 {@code CK+yyMMddHHmm+序号}。
 *
 * <p><b>v1.8.40 格式调整</b>：日期时间部分由「秒级」缩短为「分钟级」、年份由 4 位缩为 2 位，
 * 序号由「3 位秒内序号」改为「2 位分钟内流水号」。格式固定为
 * 「前缀 + 分钟级时间戳（yyMMddHHmm，10 位）+ 2 位顺序号」，
 * 例如 {@code RK260929135901}；序号超 99 时自然扩位（%02d 对更大数按实际位数输出），
 * 单分钟上限实际可达 9999 张，远超业务峰值。
 *
 * <p><b>为什么带序号</b>：同一分钟内可能连续生成多张单据，纯时间戳会撞 ID。
 *
 * <p><b>线程安全与唯一性</b>：{@code synchronized} 保证并发下分钟内序号严格递增；
 * 同一 JVM 内永不重复。系统为单实例部署（内网 8081），无多节点竞争。
 * 时间回拨场景（NTP 校时）：回拨后时间戳变小可能与历史 ID 重叠——
 * 序号从 1 重新计数，理论上存在撞 ID 可能；可接受（现场无自动校时，
 * 且撞 ID 时主键冲突会显式报错，不会静默覆盖）。
 *
 * <p><b>历史数据兼容</b>：老单据 id 为自增数字（如 {@code 134}）或旧格式
 * {@code RKyyyyMMddHHmmss+3位序号}，新单据为 {@code RKyyMMddHHmm+2位序号}，
 * 多段格式在 varchar 列内共存互不影响；按字典序排序时新单据按时间正序排列
 * （同前缀同长度），老数字单据排在前部。
 *
 * @author sunlee
 */
public final class BusNoGenerator {

    /** 入库单前缀 */
    public static final String PREFIX_INPORT = "RK";
    /** 出库单前缀 */
    public static final String PREFIX_OUTBOUND = "CK";
    /** 多商品入库批次号前缀（v1.8.9）：PC + yyMMddHHmm + 序号，写入 bus_inport.batchno */
    public static final String PREFIX_INPORT_BATCH = "PC";
    /** 批量出库批次号前缀（v1.8.10）：CB + yyMMddHHmm + 序号，写入 bus_sales.batchno */
    public static final String PREFIX_OUTBOUND_BATCH = "CB";

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyMMddHHmm");

    private static final Object LOCK = new Object();
    private static String lastMinute = "";
    private static long seq = 0;

    private BusNoGenerator() {
    }

    /**
     * 生成下一个单据 ID：{@code prefix + yyMMddHHmm + 2位分钟内顺序号}。
     *
     * @param prefix 前缀（{@link #PREFIX_INPORT} / {@link #PREFIX_OUTBOUND} 等）
     * @return 全局唯一单据 ID
     */
    public static String next(String prefix) {
        return next(prefix, java.time.Clock.systemDefaultZone());
    }

    /**
     * 生成下一个单据 ID（v1.8.52 / T-02：显式传入时间源）。
     *
     * <p>原实现直接读 {@code LocalDateTime.now()}，导致「同一分钟内序号递增」
     * 与「跨分钟重置」这条关键逻辑<b>无法在测试里稳定复现</b>——必须撞上真实的分钟跳变。
     * 传入 {@code Clock.fixed(...)} 即可精确构造「同分钟第 1/2 条」与「下一分钟第 1 条」。
     *
     * @param prefix 前缀
     * @param clock  时间源（生产传系统时钟；测试传 {@code Clock.fixed}）
     */
    public static String next(String prefix, java.time.Clock clock) {
        synchronized (LOCK) {
            String minute = LocalDateTime.now(clock).format(FMT);
            if (minute.equals(lastMinute)) {
                seq++;
            } else {
                lastMinute = minute;
                seq = 1;
            }
            return prefix + minute + String.format("%02d", seq);
        }
    }
}
