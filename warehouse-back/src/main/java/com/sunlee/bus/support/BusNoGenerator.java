package com.sunlee.bus.support;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import java.util.function.ToIntFunction;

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
 * <p><b>v1.8.72 / P1-5</b>：原实现只靠 JVM 内存序号，重启后同一分钟会从 01 重新计数，
 * 与重启前生成的单据主键冲突。现在每个前缀、每分钟第一次使用时，先从数据库恢复
 * 该分钟已有最大序号；批次号额外增加随机后缀，避免重启后把两批单据归到同一批次。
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
    private static String lastPrefix = "";
    private static String lastMinute = "";
    private static long seq = 0;

    private BusNoGenerator() {
    }

    /**
     * 生成下一个单据 ID：{@code prefix + yyMMddHHmm + 2位分钟内顺序号}。
     *
     * @param prefix         前缀
     * @param maxExistingSeq 入参为 {@code prefix + yyMMddHHmm}，返回该分钟已占用的最大序号
     */
    public static String next(String prefix, ToIntFunction<String> maxExistingSeq) {
        return next(prefix, Clock.systemDefaultZone(), maxExistingSeq);
    }

    /** 生成下一个单据 ID（显式时间源，供确定性测试）。 */
    public static String next(String prefix, Clock clock, ToIntFunction<String> maxExistingSeq) {
        synchronized (LOCK) {
            String minute = LocalDateTime.now(clock).format(FMT);
            if (!prefix.equals(lastPrefix) || !minute.equals(lastMinute)) {
                lastPrefix = prefix;
                lastMinute = minute;
                seq = Math.max(0L, maxExistingSeq.applyAsInt(prefix + minute));
            }
            seq++;
            return prefix + minute + String.format(Locale.ROOT, "%02d", seq);
        }
    }

    /**
     * 批次号不落主键，但重启后同分钟重复会把两批单据归到同一批次。
     * 增加随机后缀，保留原有前缀与时间可读性。
     */
    public static String nextBatch(String prefix) {
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        return next(prefix, key -> 0) + "-" + suffix;
    }

    /** 从历史单据 ID 中解析分钟内序号；空值、旧格式或非数字后缀返回 0。 */
    public static int parseSequence(String id, String prefix) {
        if (id == null || prefix == null || !id.startsWith(prefix)) {
            return 0;
        }
        String suffix = id.substring(prefix.length());
        if (suffix.length() <= 10 || suffix.length() >= 17 || !suffix.chars().allMatch(Character::isDigit)) {
            return 0;
        }
        try {
            return Integer.parseInt(suffix.substring(10));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
