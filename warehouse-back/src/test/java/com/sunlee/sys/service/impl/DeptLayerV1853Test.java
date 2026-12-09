package com.sunlee.sys.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.ValueResult;
import com.sunlee.sys.controller.DeptController;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.service.IDeptService;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.vo.DeptVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * v1.8.53 候选 / A-01：Dept 模块查询条件下沉试点。
 *
 * <p>两组断言：① Controller 只传参、不再自行拼 QueryWrapper（Mockito 行为门禁 + 静态门禁）；
 * ② 下沉后 QueryWrapper 的 SQL 语义与旧实现逐项等价（纯函数 {@code buildCondition}，零 DB）。
 * 全部零 DB 写入，避免 QA 残留。
 */
@DisplayName("A-01 Dept 模块查询条件下沉")
class DeptLayerV1853Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");

    private static DeptController controller(IDeptService ds, IUserService us) {
        DeptController c = new DeptController();
        ReflectionTestUtils.setField(c, "deptService", ds);
        ReflectionTestUtils.setField(c, "userService", us);
        return c;
    }

    private static DeptVo vo() {
        DeptVo vo = new DeptVo();
        vo.setPage(1);
        vo.setLimit(10);
        return vo;
    }

    private static String read(String rel) throws IOException {
        return Files.readString(MAIN_JAVA.resolve(rel), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    // ── Controller 行为：只传参 ─────────────────────────────────────────

    @Test
    @DisplayName("★ A-01-01 loadAllDept 调 Service 分页方法并原样回显 count/data")
    void listDelegatesToService() {
        IDeptService ds = mock(IDeptService.class);
        IUserService us = mock(IUserService.class);
        DeptVo vo = vo();
        Page<Dept> page = new Page<>(1, 10);
        page.setTotal(2L);
        page.setRecords(List.of(new Dept(), new Dept()));
        when(ds.pageByCondition(1L, 10L, vo)).thenReturn(page);

        DataGridView grid = controller(ds, us).loadAllDept(vo);
        assertEquals(0, grid.getCode(), "DataGridView 成功码为 0（不是 200）");
        assertEquals(2L, grid.getCount());
        assertEquals(2, ((List<?>) grid.getData()).size());
        verify(ds).pageByCondition(1L, 10L, vo);
        verifyNoInteractions(us);
    }

    @Test
    @DisplayName("A-01-02 loadDeptMaxOrderNum 调 nextOrderNum，异常时仍兜底为 1")
    void nextOrderNumDelegatesAndFallsBack() {
        IDeptService ok = mock(IDeptService.class);
        when(ok.nextOrderNum()).thenReturn(7);
        assertEquals(7, controller(ok, mock(IUserService.class)).loadDeptMaxOrderNum().getValue());

        IDeptService broken = mock(IDeptService.class);
        when(broken.nextOrderNum()).thenThrow(new RuntimeException("db down"));
        assertEquals(1, controller(broken, mock(IUserService.class)).loadDeptMaxOrderNum().getValue());
    }

    @Test
    @DisplayName("A-01-03 子节点提示与删除守卫共用 hasChildren")
    void childCheckDelegates() {
        IDeptService ds = mock(IDeptService.class);
        DeptVo vo = vo();
        vo.setId(7);
        when(ds.hasChildren(7)).thenReturn(true);
        ValueResult<Boolean> r = controller(ds, mock(IUserService.class)).checkDeptHasChildrenNode(vo);
        assertEquals(true, r.getValue());
        verify(ds).hasChildren(7);
    }

    @Test
    @DisplayName("★ A-01-04 删除：有子部门时拒绝，且不查用户、不删")
    void deleteRejectsWhenChildrenExist() {
        IDeptService ds = mock(IDeptService.class);
        IUserService us = mock(IUserService.class);
        DeptVo vo = vo();
        vo.setId(7);
        when(ds.hasChildren(7)).thenReturn(true);
        ResultObj r = controller(ds, us).deleteDept(vo);
        assertEquals(Constast.ERROR, r.getCode());
        assertTrue(String.valueOf(r.getMsg()).contains("子部门"));
        verify(us, never()).countByDept(any());
        verify(ds, never()).removeById(any());
    }

    @Test
    @DisplayName("★ A-01-05 删除：用户计数走 countByDept，非空时拒绝")
    void deleteRejectsWhenUsersExist() {
        IDeptService ds = mock(IDeptService.class);
        IUserService us = mock(IUserService.class);
        DeptVo vo = vo();
        vo.setId(7);
        when(ds.hasChildren(7)).thenReturn(false);
        when(us.countByDept(7)).thenReturn(3L);
        ResultObj r = controller(ds, us).deleteDept(vo);
        assertEquals(Constast.ERROR, r.getCode());
        assertTrue(String.valueOf(r.getMsg()).contains("3 个用户"));
        verify(ds, never()).removeById(any());
    }

    @Test
    @DisplayName("A-01-06 删除：两道守卫都通过才真正删除")
    void deleteSucceedsWhenNoReferences() {
        IDeptService ds = mock(IDeptService.class);
        IUserService us = mock(IUserService.class);
        DeptVo vo = vo();
        vo.setId(7);
        when(ds.hasChildren(7)).thenReturn(false);
        when(us.countByDept(7)).thenReturn(0L);
        assertEquals(ResultObj.DELETE_SUCCESS.getCode(), controller(ds, us).deleteDept(vo).getCode());
        verify(ds).removeById(7);
    }

    @Test
    @DisplayName("A-01-07 部门 ID 为空在接触 DB 之前拒绝")
    void blankIdRejectedBeforeDb() {
        IDeptService ds = mock(IDeptService.class);
        IUserService us = mock(IUserService.class);
        assertEquals(Constast.ERROR, controller(ds, us).deleteDept(vo()).getCode());
        verifyNoInteractions(ds, us);
    }

    // ── SQL 语义：下沉前后必须等价 ──────────────────────────────────────

    @Test
    @DisplayName("★ A-01-08 空条件只保留 ORDER BY，不产生悬挂 OR")
    void emptyConditionHasNoDanglingOr() {
        String seg = DeptServiceImpl.buildCondition(vo()).getSqlSegment();
        assertTrue(seg.contains("ordernum"), seg);
        assertFalse(seg.contains("LIKE"), seg);
        assertFalse(seg.matches("(?s).*\\sOR\\s.*"), "不得出现悬挂 OR：" + seg);
    }

    @Test
    @DisplayName("★ A-01-09 模糊条件与参数值按原口径生成")
    void likeConditionAndParamValue() {
        DeptVo vo = vo();
        vo.setName("仓");
        vo.setRemark("库");
        var qw = DeptServiceImpl.buildCondition(vo);
        String seg = qw.getSqlSegment();
        assertTrue(seg.contains("name LIKE"), seg);
        assertTrue(seg.contains("remark LIKE"), seg);
        assertTrue(qw.getParamNameValuePairs().containsValue("%仓%"), "like 参数须带双侧通配符");
        assertTrue(qw.getParamNameValuePairs().containsValue("%库%"));
    }

    @Test
    @DisplayName("★ A-01-10 id/pid 条件必须被 and(...) 整体包裹（防 AND/OR 优先级回归）")
    void idPidConditionIsWrapped() {
        DeptVo vo = vo();
        vo.setName("仓");
        vo.setId(7);
        var qw = DeptServiceImpl.buildCondition(vo);
        String seg = qw.getSqlSegment().toUpperCase();
        int likePos = seg.indexOf("NAME LIKE");
        int orPos = seg.indexOf(" OR ");
        assertTrue(likePos >= 0, seg);
        assertTrue(orPos > likePos, "id/pid 的 OR 必须出现在模糊条件之后：" + seg);
        assertTrue(seg.contains("AND ("), "必须用括号整体包裹 id/pid 分支：" + seg);
    }

    @Test
    @DisplayName("A-01-11 vo 为 null 时退化为无条件 + 排序，不抛异常")
    void nullVoIsSafe() {
        String seg = DeptServiceImpl.buildCondition(null).getSqlSegment();
        assertTrue(seg.contains("ordernum"), seg);
        assertFalse(seg.contains("LIKE"), seg);
    }

    @Test
    @DisplayName("A-01-12 hasChildren(null) 为 false，countByDept(null) 为 0（不查库）")
    void nullDeptIdGuards() {
        DeptServiceImpl ds = new DeptServiceImpl();
        assertFalse(ds.hasChildren(null));
        assertEquals(0L, new UserServiceImpl().countByDept(null));
    }

    // ── 静态门禁 ────────────────────────────────────────────────────────

    @Test
    @DisplayName("★ A-01-13 DeptController 源码不得再出现 QueryWrapper")
    void controllerHasNoQueryWrapper() throws IOException {
        String src = read("com/sunlee/sys/controller/DeptController.java");
        assertFalse(src.contains("new QueryWrapper"), "Controller 不得自行拼装查询条件");
        assertFalse(src.contains("QueryWrapper<"), "Controller 不得持有 QueryWrapper 类型");
        assertTrue(src.contains("pageByCondition"));
        assertTrue(src.contains("countByDept"));
    }

    @Test
    @DisplayName("A-01-14 新 Service 契约三个方法均已声明并实现")
    void serviceContractIsComplete() throws IOException {
        String iface = read("com/sunlee/sys/service/IDeptService.java");
        assertTrue(iface.contains("IPage<Dept> pageByCondition"));
        assertTrue(iface.contains("Integer nextOrderNum"));
        assertTrue(iface.contains("boolean hasChildren"));
        String impl = read("com/sunlee/sys/service/impl/DeptServiceImpl.java");
        assertTrue(impl.contains("static QueryWrapper<Dept> buildCondition"));
        assertTrue(read("com/sunlee/sys/service/IUserService.java").contains("long countByDept"));
        assertTrue(read("com/sunlee/sys/service/impl/UserServiceImpl.java").contains("public long countByDept"));
    }

    @Test
    @DisplayName("★ A-01-15 活性反证：静态算子能识别旧 Controller 里的 QueryWrapper")
    void staticOperatorDetectsLegacyController() {
        String legacy = "public DataGridView loadAllDept(DeptVo vo){\n"
                + "    QueryWrapper<Dept> queryWrapper = new QueryWrapper<>();\n"
                + "    queryWrapper.like(true, \"name\", vo.getName());\n"
                + "    return null;\n}\n";
        assertTrue(legacy.contains("new QueryWrapper"), "活性失败：算子连旧写法都检测不到");
        assertTrue(legacy.contains("QueryWrapper<"));
    }
}
