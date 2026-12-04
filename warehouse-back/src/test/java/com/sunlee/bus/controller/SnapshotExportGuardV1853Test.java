package com.sunlee.bus.controller;

import com.sunlee.bus.service.IInventorySnapshotService;
import com.sunlee.sys.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 · 批次 3 / D-02：快照导出参数闸门与行数上限。
 *
 * <p>被守护的缺陷：{@code qw.eq(snapshotDate != null && !isEmpty, ...)} 在参数缺失时
 * 生成无 WHERE 的全表查询，随后 {@code List<Map>} 与全内存 ExcelWriter 一起驻留堆。
 */
@DisplayName("v1.8.53 / D-02：快照导出闸门")
class SnapshotExportGuardV1853Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path CONTROLLER =
            MAIN_JAVA.resolve("com/sunlee/bus/controller/InventorySnapshotController.java");

    @Test
    @DisplayName("★ T-D02-01 完全不传范围 → 拒绝（原实现会导出全表）")
    void blankScopeIsRejected() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> InventorySnapshotController.resolveExportScope(null, null));
        assertTrue(e.getMessage().contains("全表导出已禁用"));
        assertThrows(BusinessException.class,
                () -> InventorySnapshotController.resolveExportScope("", "  "));
    }

    @Test
    @DisplayName("T-D02-02 合法快照日期被接受并规范化")
    void validDateIsAccepted() {
        InventorySnapshotController.ExportScope s =
                InventorySnapshotController.resolveExportScope(" 2026-03-01 ", null);
        assertEquals("2026-03-01", s.date);
        assertEquals("", s.month);
    }

    @Test
    @DisplayName("T-D02-03 非法日期被严格拒绝（红线 68：不靠宽松解析判断合法性）")
    void invalidDateIsRejected() {
        assertThrows(BusinessException.class,
                () -> InventorySnapshotController.resolveExportScope("2026-02-30", null));
        assertThrows(BusinessException.class,
                () -> InventorySnapshotController.resolveExportScope("2026/03/01", null));
    }

    @Test
    @DisplayName("T-D02-04 月份必须是严格 yyyy-MM，13 月/单数字月均拒绝")
    void monthIsStrictlyValidated() {
        InventorySnapshotController.ExportScope ok =
                InventorySnapshotController.resolveExportScope(null, "2026-03");
        assertEquals("", ok.date);
        assertEquals("2026-03", ok.month);
        assertThrows(BusinessException.class,
                () -> InventorySnapshotController.resolveExportScope(null, "2026-13"));
        assertThrows(BusinessException.class,
                () -> InventorySnapshotController.resolveExportScope(null, "2026-3"));
    }

    @Test
    @DisplayName("T-D02-05 date 与 month 同传时都保留（月份作为额外前缀条件）")
    void bothScopesAreRetained() {
        InventorySnapshotController.ExportScope s =
                InventorySnapshotController.resolveExportScope("2026-03-01", "2026-03");
        assertEquals("2026-03-01", s.date);
        assertEquals("2026-03", s.month);
    }

    @Test
    @DisplayName("★ T-D02-06 结果集超过上限时拒绝导出，且未写出任何 Excel 响应头")
    void oversizedResultIsRejectedBeforeWritingResponse() throws Exception {
        InventorySnapshotController controller = new InventorySnapshotController();
        IInventorySnapshotService service = mock(IInventorySnapshotService.class);
        when(service.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(Collections.nCopies(InventorySnapshotController.MAX_EXPORT_ROWS + 1, null));
        Field f = InventorySnapshotController.class.getDeclaredField("inventorySnapshotService");
        f.setAccessible(true);
        f.set(controller, service);

        MockHttpServletResponse response = new MockHttpServletResponse();
        BusinessException e = assertThrows(BusinessException.class,
                () -> controller.exportSnapshot("2026-03-01", null, response));
        assertTrue(e.getMessage().contains("行上限"));
        assertEquals(200, response.getStatus(), "拒绝时不应已开始写 Excel 响应");
        assertEquals(0, response.getContentAsByteArray().length);
    }

    @Test
    @DisplayName("T-D02-07 静态门禁：导出路径含参数闸门 + LIMIT + 行数拒绝")
    void exportPathIsGuarded() throws IOException {
        String code = code(CONTROLLER);
        String export = exportBlock(code);
        assertTrue(export.contains("resolveExportScope(snapshotDate, month)"));
        assertTrue(export.contains("qw.last(\"LIMIT \""));
        assertTrue(export.contains("list.size() > MAX_EXPORT_ROWS"));
        assertFalse(hasOldUnboundedForm(export), "不得回退到「条件 eq」的无 WHERE 全表查询");
        assertTrue(code.contains("generateSnapshot"), "活性锚点：同文件其它端点确实存在");
    }

    @Test
    @DisplayName("★ 活性反证：旧写法检测算子能识别出历史形态，下沉后的 ServiceImpl 同形写法是合法正例")
    void oldFormDetectorIsAlive() throws IOException {
        assertTrue(hasOldUnboundedForm(
                "qw.eq(snapshotDate != null && !snapshotDate.isEmpty(), \"snapshot_date\", snapshotDate);"));
        String code = code(CONTROLLER);
        String serviceCode = code(Paths.get(
                "src/main/java/com/sunlee/bus/service/impl/InventorySnapshotServiceImpl.java"));
        // A-01 第二批后，分页查询的同形写法已迁到 ServiceImpl；算子命中它说明不是空转（红线 66）。
        // 「无 WHERE 全表导出」的判定范围仍必须收窄到 exportSnapshot 方法体。
        assertTrue(hasOldUnboundedForm(serviceCode), "Service 端的分页条件应被算子识别为合法正例");
        assertFalse(hasOldUnboundedForm(exportBlock(code)));
    }

    /** 只取 exportSnapshot 方法体：同文件 loadAll 也有条件 eq，整文件扫描会误报。 */
    private static String exportBlock(String code) {
        int start = code.indexOf("public void exportSnapshot(");
        if (start < 0) {
            throw new AssertionError("找不到 exportSnapshot 方法（签名变更需同步本测试）");
        }
        int next = code.indexOf("@RequestMapping(", start);
        return code.substring(start, next > start ? next : code.length());
    }

    private static boolean hasOldUnboundedForm(String text) {
        // 兼容下沉后 VO 取值写法：qw.eq(vo.getSnapshotDate() != null, ...)。
        return Pattern.compile("qw\\.eq\\([^;]*snapshotDate[^;]*!= null",
                        Pattern.DOTALL | Pattern.CASE_INSENSITIVE)
                .matcher(text).find();
    }

    private static String code(Path p) throws IOException {
        String t = Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
        t = t.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }
}
