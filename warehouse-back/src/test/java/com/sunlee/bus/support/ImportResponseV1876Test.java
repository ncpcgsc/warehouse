package com.sunlee.bus.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunlee.bus.controller.OutboundController;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ExcelUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * v1.8.76：导入端点响应契约与跨文件重复治理的门禁。
 *
 * <p><b>缺陷背景（真实静默失败）</b>：出库导入端解析文件失败时，原实现先预设
 * {@code code=Constast.ERROR} 与错误文案，再把这个 map 交给
 * {@link ExcelUtils#buildImportResult} 拼装 —— 而该方法会<b>无条件</b>
 * {@code put("code", Constast.OK)} 覆盖调用方预设的错误码，并把 msg 改成「导入完成」。
 * 前端 {@code request.ts} 按 {@code code === -1} 判定失败，收到 200 便走成功分支，
 * 用户看到「导入完成：成功 0 条，失败 0 条」，<b>真实错误被静默吞掉</b>。
 *
 * <p><b>本测试的断言纪律（红线 73/75）</b>：
 * <ol>
 *   <li>期望值全部为<b>手写字面量</b>（如 {@code -1}、{@code "文件解析失败：..."}），
 *       不引用被测代码的常量，也不做「序列化 A 再与序列化 B 比较」这种自证恒真写法；</li>
 *   <li>反向断言：修复后仍须与「修复前的等价目标形态」逐字一致，
 *       即错误响应必须是 {@code {code:-1, msg:...}} 且<b>不含 data 字段</b>；</li>
 *   <li>静态门禁：源码里不得再出现「预设 code 后又交给 buildImportResult」的反模式，
 *       也不得再出现手搓的 {@code {row,msg}} / {@code {success,fail,errors}} 结构。</li>
 * </ol>
 *
 * <p>全部零 DB 写入。
 */
@DisplayName("v1.8.76 导入响应契约 + 导入端点去重门禁")
class ImportResponseV1876Test {

    private final ObjectMapper mapper = new ObjectMapper();

    /** 源码根（静态门禁用）。 */
    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static String read(String rel) throws IOException {
        return Files.readString(MAIN_JAVA.resolve(rel), StandardCharsets.UTF_8);
    }

    /**
     * 剥注释前先屏蔽字符串字面量（红线 80）：
     * 否则 {@code "/*.js"} 之类的字符串内容会被当成块注释起点，一路吞掉真实代码，
     * 导致正向断言假失败。
     */
    private static String stripComments(String src) {
        String s = src.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\"\"")
                .replaceAll("'(?:\\\\.|[^'\\\\])*'", "''");
        // 块注释可能跨行，必须带 DOTALL，否则残留的注释尾缀会干扰后续字面量匹配
        s = java.util.regex.Pattern.compile("/\\*.*?\\*/", java.util.regex.Pattern.DOTALL)
                .matcher(s).replaceAll("");
        s = s.replaceAll("//[^\n]*", "");
        return s;
    }
    private static OutboundController controller(OutboundImportSupport support) {
        OutboundController c = new OutboundController();
        ReflectionTestUtils.setField(c, "outboundImportSupport", support);
        ReflectionTestUtils.setField(c, "outboundService", mock(IOutboundService.class));
        ReflectionTestUtils.setField(c, "customerService", mock(ICustomerService.class));
        ReflectionTestUtils.setField(c, "goodsService", mock(IGoodsService.class));
        ReflectionTestUtils.setField(c, "operationLogService", mock(IOperationLogService.class));
        return c;
    }

    // ─────────────────────────────────────────────────────────────
    // 1. 缺陷回归：解析失败必须返回 code=-1，而不是被覆盖成 200
    // ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ 出库导入解析失败必须返回 code=-1（修复前被 buildImportResult 覆盖成 200）")
    void outboundImportParseFailureMustReturnErrorCode() throws Exception {
        // 构造一个必然解析失败的输入：内容不是 Excel，getInputStream 之后由 POI 抛异常
        MockMultipartFile file = new MockMultipartFile(
                "file", "broken.xlsx", "application/vnd.ms-excel", "这不是 Excel".getBytes(StandardCharsets.UTF_8));

        // 让 parse 直接抛 IOException，模拟文件读取/解析异常
        OutboundImportSupport support = mock(OutboundImportSupport.class);
        org.mockito.Mockito.doThrow(new IOException("模拟文件损坏"))
                .when(support).parse(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyList());

        OutboundController c = controller(support);
        Map<String, Object> res = c.importSales(file);

        assertEquals(-1, res.get("code"),
                "解析失败的导入必须返回 code=-1；前端 request.ts 按 code===-1 判定失败，"
                        + "返回 200 会让用户看到「导入完成：成功 0 条」而真实错误被吞掉");
        assertEquals("文件解析失败：模拟文件损坏", res.get("msg"),
                "错误文案必须是服务端原始原因，不能被「导入完成」覆盖");
        assertFalse(res.containsKey("data"),
                "失败响应不应带 data 字段（与入库端 ImportParseTemplate.buildErrorResult 一致）");
    }

    @Test
    @DisplayName("★ 失败响应不得含成功语义的 msg（防止再次被 buildImportResult 覆盖）")
    void errorResponseMustNotSayCompleted() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "broken.xlsx", "application/vnd.ms-excel", "x".getBytes(StandardCharsets.UTF_8));
        OutboundImportSupport support = mock(OutboundImportSupport.class);
        org.mockito.Mockito.doThrow(new IOException("boom"))
                .when(support).parse(org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyList());

        Map<String, Object> res = controller(support).importSales(file);
        String msg = String.valueOf(res.get("msg"));
        assertFalse(msg.contains("导入完成"),
                "失败响应 msg 不得出现「导入完成」，否则用户会误以为导入成功");
        assertFalse(msg.contains("成功 0 条"),
                "失败响应 msg 不得出现「成功 0 条」");
    }

    // ─────────────────────────────────────────────────────────────
    // 2. 反向断言：成功响应的 data 结构与字段顺序不得改变
    // ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ 导入成功响应 data 字段顺序必须为 success→fail→errors→purged→months")
    void importSuccessDataKeepsFieldOrder() throws Exception {
        Map<String, Object> res = ImportParseTemplate.buildImportResult(
                3, 1, List.of("第2行：数量必须大于0"), 7, new java.util.LinkedHashSet<>(Arrays.asList("202604")));

        String json = mapper.writeValueAsString(res);
        // 手写期望字面量（独立于被测实现生成）
        assertEquals("{\"code\":200,\"msg\":\"导入完成：成功 3 条，失败 1 条\","
                        + "\"data\":{\"success\":3,\"fail\":1,\"errors\":[\"第2行：数量必须大于0\"],"
                        + "\"purged\":7,\"months\":[\"202604\"]}}",
                json, "导入成功响应的 JSON 必须逐字不变（前端读 data.purged / data.months / data.fail）");

        int iSuccess = json.indexOf("\"success\"");
        int iFail = json.indexOf("\"fail\"");
        int iErrors = json.indexOf("\"errors\"");
        int iPurged = json.indexOf("\"purged\"");
        int iMonths = json.indexOf("\"months\"");
        assertTrue(iSuccess < iFail, "success 必须先于 fail");
        assertTrue(iFail < iErrors, "fail 必须先于 errors");
        assertTrue(iErrors < iPurged, "errors 必须先于 purged");
        assertTrue(iPurged < iMonths, "purged 必须先于 months");
    }

    @Test
    @DisplayName("★ ExcelUtils.errorEntry 必须产出 {row,msg} 且顺序为 row→msg")
    void errorEntryKeepsShapeAndOrder() throws Exception {
        String json = mapper.writeValueAsString(ExcelUtils.errorEntry(12, "名称重复"));
        assertEquals("{\"row\":12,\"msg\":\"名称重复\"}", json);
    }

    @Test
    @DisplayName("★ buildImportResult 泛型重载：字符串错误项与结构化错误项的 data 结构一致")
    void buildImportResultAcceptsBothErrorShapes() throws Exception {
        List<String> strErrors = new ArrayList<>();
        strErrors.add("第3行：数量必须大于0");
        Map<String, Object> r1 = ExcelUtils.buildImportResult(new LinkedHashMap<>(), 1, 1, strErrors);

        List<Map<String, Object>> mapErrors = new ArrayList<>();
        mapErrors.add(ExcelUtils.errorEntry(3, "数量必须大于0"));
        Map<String, Object> r2 = ExcelUtils.buildImportResult(new LinkedHashMap<>(), 1, 1, mapErrors);

        // 两者的 data 键集合与顺序必须一致（仅 errors 元素类型不同）
        @SuppressWarnings("unchecked")
        Map<String, Object> d1 = (Map<String, Object>) r1.get("data");
        @SuppressWarnings("unchecked")
        Map<String, Object> d2 = (Map<String, Object>) r2.get("data");
        assertEquals(new ArrayList<>(d1.keySet()), new ArrayList<>(d2.keySet()));
        assertEquals(200, r1.get("code"));
        assertEquals(200, r2.get("code"));
        assertEquals(r1.get("msg"), r2.get("msg"));
    }

    // ─────────────────────────────────────────────────────────────
    // 3. 静态门禁：防回退
    // ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ 静态门禁：出库导入端不得再出现「预设 code 后交给 buildImportResult」反模式")
    void outboundControllerHasNoCodeOverrideAntiPattern() throws Exception {
        String src = stripComments(read("com/sunlee/bus/controller/OutboundController.java"));
        assertFalse(src.contains("result.put(\"code\", Constast.ERROR)"),
                "出库导入端不得再预设 code=ERROR —— 该预设会被 buildImportResult 覆盖成 200");
        assertFalse(src.contains("ExcelUtils.buildImportResult(result"),
                "出库导入端不得再把手工 result map 交给 buildImportResult；"
                        + "统一走 ImportParseTemplate.buildImportResult");
    }

    @Test
    @DisplayName("★ 静态门禁：导入端不得再手搓 {row,msg} 与 {success,fail,errors} 结构")
    void noHandmadeErrorStructuresRemain() throws Exception {
        for (String rel : new String[]{
                "com/sunlee/bus/controller/ProviderController.java",
                "com/sunlee/bus/support/GoodsImportSupport.java"}) {
            String src = stripComments(read(rel));
            assertFalse(src.contains("put(\"row\","),
                    rel + " 不得再手搓 {row,msg}，统一用 ExcelUtils.errorEntry");
            assertFalse(src.contains("data.put(\"success\""),
                    rel + " 不得再手搓 {success,fail,errors}，统一用 ExcelUtils.buildImportResult");
            assertFalse(src.contains("data.put(\"fail\""),
                    rel + " 不得再手搓 {success,fail,errors}，统一用 ExcelUtils.buildImportResult");
        }
    }

    @Test
    @DisplayName("★ 静态门禁：ExcelUtils 只应存在一份 buildImportResult 实现（防重载退化为两份拷贝）")
    void excelUtilsHasSingleBuildImportResultImplementation() throws Exception {
        String src = stripComments(read("com/sunlee/sys/common/ExcelUtils.java"));
        // 方法签名中夹着泛型参数 <E>，故不能按固定子串匹配；
        // 改为统计「buildImportResult(」出现次数（调用方不在本文件内，不会误计）
        int count = 0;
        int idx = src.indexOf("buildImportResult(");
        while (idx >= 0) {
            count++;
            idx = src.indexOf("buildImportResult(", idx + 1);
        }
        assertEquals(1, count,
                "buildImportResult 只能有一份实现（字符串版与结构化错误项版应合并为一个泛型方法），"
                        + "避免再次出现两份逐字相同的拷贝");
    }

    @Test
    @DisplayName("★ 出库导入端成功路径必须走 ImportParseTemplate（与入库端同一出口）")
    void outboundImportUsesSharedTemplate() throws Exception {
        String src = stripComments(read("com/sunlee/bus/controller/OutboundController.java"));
        assertTrue(src.contains("ImportParseTemplate.buildImportResult("),
                "出库导入端必须使用 ImportParseTemplate.buildImportResult 统一出口");
        assertTrue(src.contains("ImportParseTemplate.buildErrorResult("),
                "出库导入端的失败出口必须使用 ImportParseTemplate.buildErrorResult");
        // 入库端同样口径，两端不得再分叉
        String inport = stripComments(read("com/sunlee/bus/controller/InportController.java"));
        assertTrue(inport.contains("buildErrorResult("),
                "入库端失败出口必须使用 buildErrorResult");
    }
}
