package com.sunlee.sys.common;

import com.sunlee.bus.support.BizMonthUtils;
import com.sunlee.bus.support.ImportParseTemplate;
import com.sunlee.sys.exception.BusinessException;
import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ExcelUtils 单元测试用例。
 * 覆盖单元格读取（空安全/裁剪/类型转换）、金额精度（BigDecimal）与导入结果结构，
 * 作为“导入逻辑重构”的回归防护网——保证抽取/复用后行为不变。
 */
class ExcelUtilsTest {

    @Test
    void cellStr_returnsEmptyForMissingOrNull() {
        List<Object> row = Arrays.asList("a", null, "  b  ");
        assertEquals("", ExcelUtils.cellStr(row, 9), "越界索引应返回空串");
        assertEquals("", ExcelUtils.cellStr(row, 1), "null 单元格应返回空串");
        assertEquals("a", ExcelUtils.cellStr(row, 0));
        assertEquals("b", ExcelUtils.cellStr(row, 2), "应去除两端空白");
    }

    @Test
    void cellInt_parsesAndDefaultsToZero() {
        List<Object> row = Arrays.asList("10", "3.9", "x", "", null);
        assertEquals(10, ExcelUtils.cellInt(row, 0));
        assertEquals(3, ExcelUtils.cellInt(row, 1), "小数应向下取整");
        // 空单元格/空串视为 0（合法的"未填写"）
        assertEquals(0, ExcelUtils.cellInt(row, 3));
        assertEquals(0, ExcelUtils.cellInt(row, 4));
        // 格式非法不再静默返回 0，而是抛业务异常（由导入流程捕获并标记"格式错误已跳过"）
        assertThrows(BusinessException.class, () -> ExcelUtils.cellInt(row, 2),
                "非法值应抛出业务异常，避免被静默当成 0");
    }

    @Test
    void cellDouble_parsesAndDefaultsToZero() {
        List<Object> row = Arrays.asList("3.14", "bad", "");
        assertEquals(3.14, ExcelUtils.cellDouble(row, 0), 1e-9);
        assertEquals(0.0, ExcelUtils.cellDouble(row, 2), 1e-9);
        assertThrows(BusinessException.class, () -> ExcelUtils.cellDouble(row, 1),
                "非法值应抛出业务异常");
    }

    @Test
    void cellBigDecimal_keepsPrecisionAndDefaultsToZero() {
        List<Object> row = Arrays.asList("19.99", "0.1", "bad", "");
        // 关键：必须使用 BigDecimal 解析金额，避免 double 的二进制浮点误差
        assertEquals(new BigDecimal("19.99"), ExcelUtils.cellBigDecimal(row, 0));
        assertEquals(new BigDecimal("0.1"), ExcelUtils.cellBigDecimal(row, 1), "0.1 用 double 会有误差，BigDecimal 无误差");
        // 空单元格仍为 ZERO（合法），但"填了却填错"必须报错，
        // 否则金额会被静默记为 0 并成功入库，导致库存金额与报表失真。
        assertEquals(BigDecimal.ZERO, ExcelUtils.cellBigDecimal(row, 3), "空单元格应为 ZERO");
        assertThrows(BusinessException.class, () -> ExcelUtils.cellBigDecimal(row, 2),
                "非法金额应抛出业务异常，不能静默按 0 入库");
    }

    @Test
    void cellDate_handlesTypesAndBounds() {
        List<Object> row = Arrays.asList(new Date(0), "2026-01-01", "", null);
        assertNotNull(ExcelUtils.cellDate(row, 0), "Date 类型原样返回");
        assertNotNull(ExcelUtils.cellDate(row, 1), "字符串按 Hutool 解析");
        assertNull(ExcelUtils.cellDate(row, 2), "空串返回 null");
        assertNull(ExcelUtils.cellDate(row, 3));
        assertNull(ExcelUtils.cellDate(row, 9), "越界返回 null");
    }

    @Test
    void buildImportResult_hasExpectedStructure() {
        Map<String, Object> result = new LinkedHashMap<>();
        ExcelUtils.buildImportResult(result, 3, 1, Arrays.asList("行2:编码重复"));

        assertEquals(Constast.OK, result.get("code"));
        assertEquals("导入完成：成功 3 条，失败 1 条", result.get("msg"));

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.get("data");
        assertEquals(3, data.get("success"));
        assertEquals(1, data.get("fail"));
        assertEquals(1, ((List<?>) data.get("errors")).size());
    }

    @Test
    void errorEntry_hasRowAndMessage() {
        Map<String, Object> e = ExcelUtils.errorEntry(3, "编码重复");
        assertEquals(3, e.get("row"));
        assertEquals("编码重复", e.get("msg"));
    }

    @Test
    void setExcelResponseHeader_setsDownloadHeaders() throws Exception {
        org.springframework.mock.web.MockHttpServletResponse resp = new org.springframework.mock.web.MockHttpServletResponse();
        ExcelUtils.setExcelResponseHeader(resp, "商品导入模板");
        String expectedEnc = java.net.URLEncoder.encode("商品导入模板", "UTF-8");
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet;charset=utf-8", resp.getContentType());
        assertEquals("attachment; filename=\"" + expectedEnc + ".xlsx\"; filename*=UTF-8''" + expectedEnc + ".xlsx",
                resp.getHeader("Content-Disposition"));
    }

    // ------------------------------------------------------------------
    // v1.8.53 / E-01：日期列静默失败 → 月份漂移 的防回归网
    // ------------------------------------------------------------------

    @Test
    void cellDate_rejectsMalformedDate_E01() {
        // 修复前：这些值全部被 catch(Exception){return null} 吞掉，调用点用 new Date()
        // 兜底并据此推导月份，使该行被悄悄归到当前月。
        for (String bad : Arrays.asList("abc", "2026/13/01", "2026-02-30", "not-a-date")) {
            List<Object> row = Collections.singletonList(bad);
            BusinessException ex = assertThrows(BusinessException.class,
                    () -> ExcelUtils.cellDate(row, 0), "非法日期必须显式报错：" + bad);
            assertTrue(ex.getMessage().contains("日期"), "错误文案应指明日期列，实际：" + ex.getMessage());
        }
    }

    @Test
    void cellDate_emptyIsLegalButMalformedIsNot_E01() {
        // 活性对照：断言必须能区分「合法的空单元格」与「非法的非空值」，
        // 否则「全部抛异常」或「全部返回 null」都可能让本测试假绿。
        assertNull(ExcelUtils.cellDate(Collections.singletonList(""), 0), "空串是合法的未填写");
        assertNull(ExcelUtils.cellDate(Collections.singletonList("   "), 0), "纯空白视为未填写");
        assertNull(ExcelUtils.cellDate(Collections.emptyList(), 0), "越界索引返回 null");
        assertNotNull(ExcelUtils.cellDate(Collections.singletonList("2026-10-31"), 0), "合法日期应解析成功");
        assertThrows(BusinessException.class,
                () -> ExcelUtils.cellDate(Collections.singletonList("2026-13-01"), 0),
                "非空但非法必须抛异常");
    }

    @Test
    void bizMonthContract_noCurrentMonthFallback_E01() {
        // BizMonthUtils 的契约：无法确定月份时返回 null，由调用方报错跳过，
        // 严禁用当前月兜底（否则下一次按月份覆盖导入会误删）。
        assertNull(BizMonthUtils.resolve(null, null), "月份与日期都为空时必须返回 null");
        assertNull(BizMonthUtils.resolve("", null), "月份空串与日期为空时必须返回 null");
        assertEquals("202604", BizMonthUtils.resolve("202604", null),
                "显式月份有效时应优先采用，与日期是否为空无关");
        Date known = ExcelUtils.cellDate(Collections.singletonList("2026-10-31"), 0);
        assertEquals("202610", BizMonthUtils.resolve(null, known),
                "显式月份缺失但日期有效时应按日期推导，与「无日期返回 null」并存");
        assertNull(BizMonthUtils.resolve("202613", null), "非法显式月份必须返回 null 而非兜底");
    }

    @Test
    void readTypedRows_countsAndSkipsMalformedDateRow_E01() throws Exception {
        // 行为断言：cellDate 抛出的 BusinessException 由模板逐行捕获，
        // 结果是「该行计一次失败并跳过」，而不是整批导入崩溃或静默落库。
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.writeRow(Collections.singletonList("日期"), true);
            writer.writeRow(Collections.singletonList("2026/13/01"), true);
            writer.writeRow(Collections.singletonList("2026-10-31"), true);
            writer.flush(buf);
        }
        MockMultipartFile file = new MockMultipartFile("file", "t.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", buf.toByteArray());

        List<String> errors = new ArrayList<>();
        ImportParseTemplate.Counters c = new ImportParseTemplate.Counters();
        List<Date> rows = ImportParseTemplate.readTypedRows(file, errors, c,
                (lineNo, cells) -> ExcelUtils.cellDate(cells, 0));

        assertEquals(1, rows.size(), "只有合法日期行应进入待落库集合");
        assertEquals(1, errors.size(), "非法日期行应计一条错误");
        assertEquals(1, c.getFail(), "错误条目与失败计数必须同进同退");
        assertTrue(errors.get(0).contains("已跳过"), "错误文案应明确「已跳过」");
    }
}
