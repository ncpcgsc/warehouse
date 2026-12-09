package com.sunlee.bus.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.ValueResult;
import com.sunlee.sys.controller.MenuController;
import com.sunlee.sys.controller.PermissionController;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.vo.PermissionVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.75 / P2-2：跨文件重复代码去重（第二轮）。
 *
 * <p>第一轮已收敛「导入报告拼装」（Inport/Outbound 复用
 * {@link ImportParseTemplate#rollbackMessage} 等）与「排序码下沉」（P2-4）。
 * 本轮覆盖剩余三处真实重复：
 *
 * <ol>
 *   <li><b>C1/C2 子节点判定</b>：{@code MenuController} / {@code PermissionController}
 *       各持两个同构查询（提示端点 {@code list().size() > 0}、删除守卫
 *       {@code count(childQw) > 0}），共四处 → 统一到
 *       {@code IPermissionService#hasChildren}。</li>
 *   <li><b>C3 行级备注</b>：{@code InportServiceImpl} / {@code OutboundServiceImpl}
 *       各持一份逐字相同的私有 {@code rowRemark} → 抽到 {@link BatchRemarkSupport}。</li>
 *   <li><b>C4 导入成功响应</b>：{@link ImportParseTemplate#buildImportResult} 与
 *       {@code ExcelUtils#buildImportResult} 两套并行等价实现 → 前者委托后者。</li>
 * </ol>
 *
 * <p>三组断言：① 行为等价（委托 + 边界）；② JSON 逐字断言（期望值为手写字面量，
 * 不使用「序列化 DTO vs 序列化 Map」这种自证恒真写法，红线 73/75）；
 * ③ 静态门禁防回退（剥注释前先屏蔽字符串字面量，红线 80）。
 * 全部零 DB 写入。
 */
@DisplayName("P2-2 跨文件重复代码去重（第二轮）")
class DupGuardV1875Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static String read(String rel) throws IOException {
        return Files.readString(MAIN_JAVA.resolve(rel), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** 剥注释前先屏蔽字符串字面量，避免注释/文案里的关键字造成误判（红线 80）。 */
    private static String stripForGate(String src) {
        String s = src.replaceAll("\"(\\\\.|[^\"\\\\])*\"", "\"\"");
        s = s.replaceAll("'.'", "''");
        s = s.replaceAll("/\\*.*?\\*/", "");
        s = s.replaceAll("//[^\\n]*", "");
        return s;
    }

    /** 截取指定方法体（从签名到其后第一个「行首右花括号」）。 */
    private static String methodBody(String src, String signature) {
        int start = src.indexOf(signature);
        if (start < 0) {
            throw new IllegalStateException("未找到方法签名：" + signature);
        }
        int end = src.indexOf("\n    }", start);
        return src.substring(start, end < 0 ? src.length() : end);
    }

    private static PermissionVo vo(Integer id) {
        PermissionVo v = new PermissionVo();
        v.setId(id);
        return v;
    }

    private static MenuController menuController(IPermissionService ps) {
        MenuController c = new MenuController();
        ReflectionTestUtils.setField(c, "permissionService", ps);
        return c;
    }

    private static PermissionController permissionController(IPermissionService ps) {
        PermissionController c = new PermissionController();
        ReflectionTestUtils.setField(c, "permissionService", ps);
        return c;
    }

    // ── ① C1/C2 子节点判定：行为等价 ──────────────────────────────────────

    @Test
    @DisplayName("★ P2-2-01 两个提示端点均委托 hasChildren，返回值原样透传")
    void checkEndpointsDelegate() {
        IPermissionService yes = mock(IPermissionService.class);
        when(yes.hasChildren(7)).thenReturn(true);
        when(yes.hasChildren(8)).thenReturn(false);

        ValueResult<Boolean> menuYes = menuController(yes).checkMenuHasChildrenNode(vo(7));
        ValueResult<Boolean> permNo = permissionController(yes).checkPermissionHasChildrenNode(vo(8));

        assertTrue(menuYes.getValue(), "有子菜单时应返回 true");
        assertFalse(permNo.getValue(), "无子权限时应返回 false");
        verify(yes).hasChildren(7);
        verify(yes).hasChildren(8);
    }

    @Test
    @DisplayName("★ P2-2-02 两个删除守卫在有子节点时拦截，且文案与合并前逐字一致")
    void deleteGuardsBlockWhenHasChildren() {
        IPermissionService has = mock(IPermissionService.class);
        when(has.hasChildren(3)).thenReturn(true);

        ResultObj menu = menuController(has).deleteMenu(vo(3));
        ResultObj perm = permissionController(has).deletePermission(vo(3));

        assertEquals(Constast.ERROR, menu.getCode());
        assertEquals("该菜单下存在子菜单，请先删除子菜单后再删除本菜单", menu.getMsg());
        assertEquals(Constast.ERROR, perm.getCode());
        assertEquals("该权限下存在子权限，请先删除子权限后再删除本权限", perm.getMsg());
        // 守卫必须拦在物理删除之前
        verify(has, org.mockito.Mockito.never()).removeById(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("★ P2-2-03 无子节点时删除放行；id 为 null 时仍走前置判空（不触碰 Service）")
    void deleteGuardsPassWhenNoChildren() {
        IPermissionService none = mock(IPermissionService.class);
        when(none.hasChildren(5)).thenReturn(false);

        assertEquals(Constast.OK, menuController(none).deleteMenu(vo(5)).getCode());
        assertEquals(Constast.OK, permissionController(none).deletePermission(vo(5)).getCode());

        IPermissionService untouched = mock(IPermissionService.class);
        assertEquals("菜单ID不能为空", menuController(untouched).deleteMenu(vo(null)).getMsg());
        assertEquals("权限ID不能为空", permissionController(untouched).deletePermission(vo(null)).getMsg());
        verify(untouched, org.mockito.Mockito.never()).hasChildren(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("★ P2-2-04 hasChildren 语义：null 返回 false 且不发查询；有子节点 count>0 为 true")
    void hasChildrenSemantics() {
        com.sunlee.sys.service.impl.PermissionServiceImpl svc =
                org.mockito.Mockito.spy(new com.sunlee.sys.service.impl.PermissionServiceImpl());
        org.mockito.Mockito.doReturn(0L).when(svc).count(org.mockito.ArgumentMatchers.any());
        assertFalse(svc.hasChildren(null), "id 为 null 时应直接返回 false");
        verify(svc, org.mockito.Mockito.never()).count(org.mockito.ArgumentMatchers.any());

        org.mockito.Mockito.doReturn(2L).when(svc).count(org.mockito.ArgumentMatchers.any());
        assertTrue(svc.hasChildren(9), "count=2 时应为 true");
    }

    // ── ② C3 行级备注：行为等价 ───────────────────────────────────────────

    @Test
    @DisplayName("★ P2-2-05 rowRemark 五种边界与合并前逐项等价")
    void rowRemarkBoundaries() {
        // 行备注优先
        assertEquals("行备注", BatchRemarkSupport.rowRemark("整单备注", "行备注"));
        // 行备注为空白 → 回落整单备注
        assertEquals("整单备注", BatchRemarkSupport.rowRemark("整单备注", "   "));
        assertEquals("整单备注", BatchRemarkSupport.rowRemark("整单备注", null));
        // 整单备注为 null → 空串而非 null
        assertEquals("", BatchRemarkSupport.rowRemark(null, null));
        assertEquals("", BatchRemarkSupport.rowRemark(null, "  "));
        // 整单备注两端空白被 trim
        assertEquals("整单备注", BatchRemarkSupport.rowRemark("  整单备注  ", ""));
        // 恰好 255 不截断
        String exact = "x".repeat(255);
        assertEquals(255, BatchRemarkSupport.rowRemark(null, exact).length());
        // 256 截断到 255
        assertEquals(255, BatchRemarkSupport.rowRemark(null, "y".repeat(256)).length());
        assertEquals("y".repeat(255), BatchRemarkSupport.rowRemark(null, "y".repeat(256)));
    }

    // ── ③ C4 导入成功响应：JSON 逐字断言 ──────────────────────────────────

    @Test
    @DisplayName("★ P2-2-06 buildImportResult 委托后 JSON 与合并前逐字一致（手写期望值）")
    void buildImportResultJsonUnchanged() throws Exception {
        Set<String> months = new LinkedHashSet<>(List.of("2026-11", "2026-12"));
        ObjectMapper mapper = new ObjectMapper();

        String json = mapper.writeValueAsString(
                ImportParseTemplate.buildImportResult(3, 2, List.of("第2行：编码重复"), 5, months));

        // 期望值为手写字面量：字段顺序与字段集都是契约的一部分
        assertEquals("{\"code\":200,"
                + "\"msg\":\"导入完成：成功 3 条，失败 2 条\","
                + "\"data\":{\"success\":3,\"fail\":2,\"errors\":[\"第2行：编码重复\"],"
                + "\"purged\":5,\"months\":[\"2026-11\",\"2026-12\"]}}", json);
    }

    @Test
    @DisplayName("★ P2-2-07 purged 为 null 时回落 0，months 保持原样（含空集）")
    void buildImportResultNullPurged() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        String json = mapper.writeValueAsString(
                ImportParseTemplate.buildImportResult(0, 0, List.of(), null, new LinkedHashSet<>()));

        assertEquals("{\"code\":200,"
                + "\"msg\":\"导入完成：成功 0 条，失败 0 条\","
                + "\"data\":{\"success\":0,\"fail\":0,\"errors\":[],\"purged\":0,\"months\":[]}}", json);
    }

    // ── ④ 静态门禁：防回退 ───────────────────────────────────────────────

    @Test
    @DisplayName("★ P2-2-08 四个方法体内不得再自行查子节点（防回退）")
    void controllersNoLongerQueryChildren() throws IOException {
        String[][] targets = {
                {"com/sunlee/sys/controller/MenuController.java", "public ValueResult<Boolean> checkMenuHasChildrenNode("},
                {"com/sunlee/sys/controller/MenuController.java", "public ResultObj deleteMenu("},
                {"com/sunlee/sys/controller/PermissionController.java", "public ValueResult<Boolean> checkPermissionHasChildrenNode("},
                {"com/sunlee/sys/controller/PermissionController.java", "public ResultObj deletePermission("},
        };
        for (String[] t : targets) {
            String body = stripForGate(methodBody(read(t[0]), t[1]));
            assertFalse(body.contains("QueryWrapper"), t[0] + " 不得再拼 QueryWrapper：" + body);
            assertFalse(body.contains("permissionService.list("), t[0] + " 不得再自行 list 子节点：" + body);
            assertFalse(body.contains("permissionService.count("), t[0] + " 不得再自行 count 子节点：" + body);
            assertTrue(body.contains("hasChildren("), t[0] + " 必须委托 hasChildren：" + body);
        }
    }

    @Test
    @DisplayName("★ P2-2-09 接口须声明 hasChildren；两个 ServiceImpl 不得再持私有 rowRemark")
    void contractAnchorsIntact() throws IOException {
        String iface = read("com/sunlee/sys/service/IPermissionService.java");
        assertTrue(iface.contains("boolean hasChildren(Integer permissionId);"),
                "IPermissionService 须声明 hasChildren");

        for (String rel : new String[]{
                "com/sunlee/bus/service/impl/InportServiceImpl.java",
                "com/sunlee/bus/service/impl/OutboundServiceImpl.java"}) {
            String src = stripForGate(read(rel));
            assertFalse(src.contains("private String rowRemark("), rel + " 不得再持私有 rowRemark");
            assertTrue(src.contains("BatchRemarkSupport.rowRemark("), rel + " 必须委托 BatchRemarkSupport");
        }
    }

    @Test
    @DisplayName("★ P2-2-10 ImportParseTemplate 不得再自行拼 code/msg（须委托 ExcelUtils）")
    void templateDelegatesToExcelUtils() throws IOException {
        String body = stripForGate(methodBody(read("com/sunlee/bus/support/ImportParseTemplate.java"),
                "public static Map<String, Object> buildImportResult("));
        assertTrue(body.contains("ExcelUtils.buildImportResult("), "必须委托 ExcelUtils：" + body);
        assertFalse(body.contains("Constast.OK"), "不得再自行 put code：" + body);
        assertFalse(body.contains("导入完成"), "不得再自行拼 msg：" + body);
    }

    @Test
    @DisplayName("★ P2-2-11 活性反证：门禁能识别被回退的写法")
    void gateHasTeeth() {
        String legacy = "public ResultObj deleteMenu(PermissionVo permissionVo){\n"
                + "  QueryWrapper<Permission> childQw = new QueryWrapper<>();\n"
                + "  childQw.eq(\"pid\", permissionVo.getId());\n"
                + "  if (permissionService.count(childQw) > 0) {\n"
                + "    return new ResultObj(Constast.ERROR, \"x\");\n"
                + "  }\n"
                + "  return ResultObj.DELETE_SUCCESS;\n}\n";
        String stripped = stripForGate(legacy);
        assertTrue(stripped.contains("QueryWrapper"), "门禁应能识别 QueryWrapper 回退");
        assertTrue(stripped.contains("permissionService.count("), "门禁应能识别自行 count 回退");
        assertFalse(stripped.contains("hasChildren("), "回退写法不应含 hasChildren");
    }
}
