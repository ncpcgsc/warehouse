package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * v1.8.53 候选 · 批次 3 / D-05：防御性默认值与预警查询投影的静态门禁。
 *
 * <p>红线 66：XML 注释里保留着「select *」等历史说明，必须先剥离注释再判断，
 * 否则会把自己写的说明当成真实 SQL 而误判。同时用同类 SQL 做活性反证，
 * 证明「按 select id 抽取语句块」的算子确实有分辨力。
 */
@DisplayName("v1.8.53 / D-05：Mapper 防御性默认值与投影")
class MapperDefaultsV1853Test {

    private static final Path MAPPER = Paths.get("src/main/resources/mapper/bus");
    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static String read(Path p) throws IOException {
        return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 剥离 XML 注释（源码里刻意保留了历史写法说明）。 */
    private static String code(Path p) throws IOException {
        return read(p).replaceAll("(?s)<!--.*?-->", "");
    }

    /** 按 id 抽取一个 select 语句块，避免把同文件其它 SQL 的形态算进来。 */
    private static String selectBlock(String xml, String id) {
        int start = xml.indexOf("<select id=\"" + id + "\"");
        assertTrue(start >= 0, "找不到 select id=" + id + "（路径/编号变更需同步本测试）");
        int end = xml.indexOf("</select>", start);
        assertTrue(end > start, "select id=" + id + " 未闭合");
        return xml.substring(start, end);
    }

    private static int count(String text, String needle) {
        int n = 0;
        int i = 0;
        while ((i = text.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    @Test
    @DisplayName("★ T-D05-01 入库 TopN：limit 漏传时有字面量缺省 500")
    void inportTopNHasDefaultLimit() throws IOException {
        String xml = code(MAPPER.resolve("InportMapper.xml"));
        String block = selectBlock(xml, "queryInportGoodsAnalysis");
        assertTrue(block.contains("<choose>"));
        assertTrue(block.contains("<otherwise>"));
        assertTrue(block.contains("LIMIT #{limit}"));
        assertTrue(block.contains("LIMIT 500"));
        // 活性反证：同文件的成本趋势 SQL 不应带这个缺省，说明抽取算子有分辨力
        assertFalse(selectBlock(xml, "queryInportCostAnalysis").contains("LIMIT 500"));
    }

    @Test
    @DisplayName("★ T-D05-02 出库 TopN：同口径缺省 500")
    void outboundTopNHasDefaultLimit() throws IOException {
        String xml = code(MAPPER.resolve("OutboundMapper.xml"));
        String block = selectBlock(xml, "querySalesGoodsAnalysis");
        assertTrue(block.contains("<choose>"));
        assertTrue(block.contains("LIMIT #{limit}"));
        assertTrue(block.contains("LIMIT 500"));
        assertFalse(selectBlock(xml, "querySalesRevenueAnalysis").contains("LIMIT 500"));
    }

    @Test
    @DisplayName("T-D05-03 Java 侧两个 TopN 都夹紧到 maxLimit（双保险）")
    void javaSideClampsBothTopN() throws IOException {
        String support = read(MAIN_JAVA.resolve("com/sunlee/bus/support/ReportQuerySupport.java"))
                .replaceAll("(?s)/\\*.*?\\*/", "");
        assertEquals(2, count(support, "PaginationUtil.safeLimit(limit, PaginationUtil.MAX_LIMIT)"));
        // 活性锚点：unifiedQuery 使用不同的默认页大小，说明算子不是恒真
        assertTrue(support.contains("PaginationUtil.safeLimit(limit, 10)"));
    }

    @Test
    @DisplayName("★ T-D05-04 预警查询不再 select *，且保留消费方所需列")
    void warningQueryUsesExplicitProjection() throws IOException {
        String xml = code(MAPPER.resolve("GoodsMapper.xml"));
        String block = selectBlock(xml, "loadAllWarning");
        assertFalse(block.contains("select *"), "预警查询不得回退到全字段");
        assertTrue(block.contains("goodsname"));
        assertFalse(block.contains("providername"), "providername 是 exist=false，由 fillProviderNames 回填");
        assertTrue(block.contains("providerid"), "fillProviderNames 需要 providerid");
        assertTrue(block.contains("number"));
        assertTrue(block.contains("dangernum"));
        assertTrue(block.contains("isdelete = 0"), "逻辑删过滤不得丢失");
    }

    @Test
    @DisplayName("★ 活性反证：注释剥离与「select *」检测算子都确实有效")
    void detectorsAreAlive() throws IOException {
        String raw = read(MAPPER.resolve("GoodsMapper.xml"));
        assertTrue(raw.contains("select *"), "未剥离的原文注释里确有历史说明");
        String stripped = code(MAPPER.resolve("GoodsMapper.xml"));
        assertFalse(stripped.contains("select *"), "剥离后不应再有全字段查询");
        assertTrue("select * from bus_goods".contains("select *"),
                "旧写法检测算子能识别历史形态");
        assertTrue(selectBlock(stripped, "loadAllWarning").contains("from bus_goods"));
    }
}
