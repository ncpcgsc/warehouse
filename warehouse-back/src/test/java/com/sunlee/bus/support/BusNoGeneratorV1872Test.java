package com.sunlee.bus.support;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.72 / P1-5：单据号必须跨重启续号，批次号必须避免重启后同分钟重号。
 */
class BusNoGeneratorV1872Test {

    private static final Clock FIXED = Clock.fixed(
            Instant.parse("2026-12-07T10:30:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test
    void next_resumesFromDatabaseMaxAfterRestart() throws Exception {
        reset();
        String id = BusNoGenerator.next("RK", FIXED, key -> 7);
        assertEquals("RK261207183008", id);
    }

    @Test
    void next_sameMinuteIncrementsWithoutExtraDbLookup() throws Exception {
        reset();
        int[] lookups = {0};
        String first = BusNoGenerator.next("CK", FIXED, key -> {
            lookups[0]++;
            return 0;
        });
        String second = BusNoGenerator.next("CK", FIXED, key -> {
            lookups[0]++;
            return 0;
        });
        assertEquals("CK261207183001", first);
        assertEquals("CK261207183002", second);
        assertEquals(1, lookups[0], "同一分钟只应恢复一次数据库序号");
    }

    @Test
    void parseSequence_handlesCurrentAndLegacyFormats() {
        assertEquals(7, BusNoGenerator.parseSequence("RK261207183007", "RK"));
        assertEquals(100, BusNoGenerator.parseSequence("RK2612071830100", "RK"));
        assertEquals(1, BusNoGenerator.parseSequence("RK260929135901", "RK"));
        assertEquals(0, BusNoGenerator.parseSequence("RK20260929135901001", "RK"));
        assertEquals(0, BusNoGenerator.parseSequence("134", "RK"));
        assertEquals(0, BusNoGenerator.parseSequence(null, "RK"));
    }

    @Test
    void mapperQueries_orderByLengthBeforeDesc() throws Exception {
        for (String mapper : new String[]{"InportMapper.java", "OutboundMapper.java"}) {
            String src = Files.readString(Paths.get(
                    "src/main/java/com/sunlee/bus/mapper/" + mapper));
            // C1 加固：剥离注释，避免历史写法注释造成假绿/假红；活性断言先证明读到了真源码。
            String code = src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
            assertTrue(code.contains("interface " + mapper.replace(".java", "")),
                    "活性断言：" + mapper + " 源码未读到，禁止恒真通过");
            assertTrue(code.contains("ORDER BY CHAR_LENGTH(id) DESC, id DESC LIMIT 1"),
                    mapper + " 必须先按长度排序，避免序号超过 99 后 MAX(id) 字典序回退");
        }
    }

    @Test
    void nextBatch_hasRandomSuffixAndSurvivesSimulatedRestart() throws Exception {
        reset();
        String first = BusNoGenerator.nextBatch("PC");
        reset();
        String second = BusNoGenerator.nextBatch("PC");
        assertTrue(first.matches("PC\\d{10}\\d{2}-[0-9A-F]{6}"), first);
        assertTrue(second.matches("PC\\d{10}\\d{2}-[0-9A-F]{6}"), second);
        assertNotEquals(first, second, "重启后同分钟批次号不得相同");
    }

    private static void reset() throws Exception {
        Field prefix = BusNoGenerator.class.getDeclaredField("lastPrefix");
        Field minute = BusNoGenerator.class.getDeclaredField("lastMinute");
        Field seq = BusNoGenerator.class.getDeclaredField("seq");
        prefix.setAccessible(true);
        minute.setAccessible(true);
        seq.setAccessible(true);
        prefix.set(null, "");
        minute.set(null, "");
        seq.setLong(null, 0L);
    }
}
