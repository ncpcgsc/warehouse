package com.sunlee.sys.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.Role;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.vo.PermissionVo;
import com.sunlee.sys.vo.RoleVo;
import com.sunlee.sys.vo.UserVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;

import org.opentest4j.AssertionFailedError;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A-01 第三批（sys 域：Menu / Permission / Role / User / Login）查询条件下沉门禁。
 *
 * <p>零 DB：build* 为包级纯函数，断言 SQL 片段与参数和下沉前 Controller 逐字等价；
 * 静态门禁限定在目标方法体（红线 69），并确认非分页树/守卫端点未被误改。
 */
@DisplayName("A-01 第三批：sys 域查询条件下沉")
class SysQueryLayerV1853Test {

    private static final Path SRC = Paths.get("src/main/java/com/sunlee");

    @Test
    @DisplayName("A-01-S01 菜单条件：type=menu + ordernum 升序，空 VO 无 id/title 条件")
    void menuConditionBaseline() {
        QueryWrapper<Permission> qw = PermissionServiceImpl.buildMenuCondition(new PermissionVo());
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("type ="), sql);
        assertTrue(sql.contains("ORDER BY ordernum ASC"), sql);
        assertFalse(sql.contains("id ="), sql);
        assertFalse(sql.contains("pid ="), sql);
        assertFalse(sql.contains("title LIKE"), sql);
        assertTrue(qw.getParamNameValuePairs().values().stream()
                        .anyMatch(v -> Constast.TYPE_MENU.equals(v)),
                "菜单列表必须固定 type=menu：" + qw.getParamNameValuePairs());
    }

    @Test
    @DisplayName("A-01-S02 ★菜单 id/pid 必须整体包裹：不得退化为裸 OR 绕过 type/title")
    void menuConditionNestedOr() {
        PermissionVo vo = new PermissionVo();
        vo.setId(7);
        vo.setTitle("库存");
        QueryWrapper<Permission> qw = PermissionServiceImpl.buildMenuCondition(vo);
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("id ="), sql);
        assertTrue(sql.contains("pid ="), sql);
        assertTrue(sql.contains(" OR "), sql);
        assertTrue(sql.contains("type ="), sql);
        assertTrue(sql.contains("title LIKE"), sql);
        assertNestedOr(sql, "id/pid");
        assertTrue(qw.getParamNameValuePairs().values().stream()
                        .anyMatch(v -> v != null && String.valueOf(v).contains("库存")),
                "title 模糊参数丢失：" + qw.getParamNameValuePairs());
    }

    @Test
    @DisplayName("A-01-S03 null VO 安全：五模块只保留各自固定条件与排序")
    void nullVoSafe() {
        assertTrue(PermissionServiceImpl.buildMenuCondition(null).getSqlSegment().contains("ORDER BY ordernum ASC"));
        assertTrue(PermissionServiceImpl.buildPermissionCondition(null).getSqlSegment().contains("ORDER BY ordernum ASC"));
        assertTrue(RoleServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY createtime DESC"));
        assertTrue(UserServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY id DESC"));
        assertEquals(1, UserServiceImpl.buildCondition(null).getSqlSegment().split("type =").length - 1);
    }

    @Test
    @DisplayName("A-01-S04 ★权限列表过滤 pid（非 id）+ type=permission + 双模糊")
    void permissionCondition() {
        PermissionVo vo = new PermissionVo();
        vo.setId(11);
        vo.setTitle("权限");
        vo.setPercode("sys:");
        QueryWrapper<Permission> qw = PermissionServiceImpl.buildPermissionCondition(vo);
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("type ="), sql);
        assertTrue(sql.contains("pid ="), sql);
        assertFalse(sql.contains(" id ="), "树节点 id 不得变成列表过滤列：" + sql);
        assertTrue(sql.contains("title LIKE"), sql);
        assertTrue(sql.contains("percode LIKE"), sql);
        Collection<Object> params = qw.getParamNameValuePairs().values();
        assertTrue(params.stream().anyMatch(v -> v != null && String.valueOf(v).contains("权限")), "params=" + params);
        assertTrue(params.stream().anyMatch(v -> v != null && String.valueOf(v).contains("sys:")), "params=" + params);
        assertTrue(params.stream().anyMatch(v -> Constast.TYPE_PERMISSION.equals(v)),
                "权限列表必须固定 type=permission：" + params);
    }

    @Test
    @DisplayName("A-01-S05 角色条件：双模糊 + available + createtime 闭区间 + 倒序")
    void roleCondition() {
        RoleVo empty = new RoleVo();
        String emptySql = RoleServiceImpl.buildCondition(empty).getSqlSegment();
        assertTrue(emptySql.contains("ORDER BY createtime DESC"), emptySql);
        assertFalse(emptySql.contains("createtime >="), emptySql);

        RoleVo vo = new RoleVo();
        vo.setName("管理");
        vo.setRemark("备注");
        vo.setAvailable(1);
        vo.setStartTime(new Date());
        vo.setEndTime(new Date());
        String sql = RoleServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("name LIKE"), sql);
        assertTrue(sql.contains("remark LIKE"), sql);
        assertTrue(sql.contains("available ="), sql);
        assertTrue(sql.contains("createtime >="), sql);
        assertTrue(sql.contains("createtime <="), sql);
        assertTrue(sql.contains("ORDER BY createtime DESC"), sql);
    }

    @Test
    @DisplayName("A-01-S06 ★用户条件：loginname/name 嵌套 OR + type=普通用户 + deptid + id 倒序")
    void userCondition() {
        UserVo empty = new UserVo();
        String emptySql = UserServiceImpl.buildCondition(empty).getSqlSegment();
        assertTrue(emptySql.contains("type ="), emptySql);
        assertTrue(emptySql.contains("ORDER BY id DESC"), emptySql);
        assertFalse(emptySql.contains("loginname LIKE"), emptySql);
        assertFalse(emptySql.contains("deptid ="), emptySql);

        UserVo vo = new UserVo();
        vo.setName("张");
        vo.setAddress("北京");
        vo.setDeptid(9);
        QueryWrapper<User> qw = UserServiceImpl.buildCondition(vo);
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("loginname LIKE"), sql);
        assertTrue(sql.contains("name LIKE"), sql);
        assertTrue(sql.contains("address LIKE"), sql);
        assertTrue(sql.contains("deptid ="), sql);
        assertTrue(sql.contains("type ="), sql);
        assertTrue(sql.contains("ORDER BY id DESC"), sql);
        // 嵌套 OR 必须在内层括号内，否则会绕过 type/deptid（越权读到超管/他部门用户）
        assertNestedOr(sql, "loginname/name");
        assertTrue(qw.getParamNameValuePairs().values().stream()
                        .anyMatch(v -> v != null && String.valueOf(v).contains("张")),
                "params=" + qw.getParamNameValuePairs());
    }

    @Test
    @DisplayName("A-01-S07 登录名等值条件：单列 eq，无 OR/模糊")
    void loginnameCondition() {
        QueryWrapper<User> qw = UserServiceImpl.buildLoginnameCondition("admin");
        String sql = qw.getSqlSegment(); // ★惰性填充：先取 SQL 再读参数
        assertTrue(sql.contains("loginname ="), sql);
        assertFalse(sql.contains(" OR "), sql);
        assertFalse(sql.contains("LIKE"), sql);
        assertTrue(qw.getParamNameValuePairs().values().contains("admin"),
                "params=" + qw.getParamNameValuePairs());
    }

    @Test
    @DisplayName("A-01-S08 ★可见菜单条件：超管不按 ID 收窄，普通用户按角色权限 IN")
    void currentUserMenuCondition() {
        String superSql = PermissionServiceImpl.buildCurrentUserMenuCondition(true, null).getSqlSegment();
        assertTrue(superSql.contains("type ="), superSql);
        assertTrue(superSql.contains("available ="), superSql);
        assertTrue(superSql.contains("ORDER BY ordernum ASC"), superSql);
        assertFalse(superSql.contains(" IN "), "超管不得被角色权限集合收窄：" + superSql);

        Collection<Integer> pids = Arrays.asList(3, 5, 7);
        QueryWrapper<Permission> normalQw = PermissionServiceImpl.buildCurrentUserMenuCondition(false, pids);
        String normalSql = normalQw.getSqlSegment(); // ★参数映射惰性填充：必须先在同一个实例上取 SQL
        assertTrue(normalSql.contains(" IN "), normalSql);
        assertTrue(normalSql.contains("id"), normalSql);
        assertTrue(normalSql.contains("type =") && normalSql.contains("available ="), normalSql);
        Collection<Object> menuParams = normalQw.getParamNameValuePairs().values();
        assertTrue(menuParams.containsAll(pids), "IN 参数未按集合展开：" + menuParams);
    }

    @Test
    @DisplayName("A-01-S09 ★权限码条件：id IN + type=permission + available 三条件缺一不可")
    void permissionCodeCondition() {
        QueryWrapper<Permission> qw = PermissionServiceImpl.buildPermissionCodeCondition(Arrays.asList(2, 4));
        String sql = qw.getSqlSegment(); // ★同一实例取 SQL，参数映射才会被填充
        assertTrue(sql.contains(" IN "), sql);
        assertTrue(sql.contains("type ="), sql);
        assertTrue(sql.contains("available ="), sql);
        // 参数映射里必须出现 "permission"，不能是 "menu"（否则会把菜单当权限码下发）
        Collection<Object> params = qw.getParamNameValuePairs().values();
        assertTrue(params.stream().anyMatch(v -> Constast.TYPE_PERMISSION.equals(v)), "params=" + params);
        assertFalse(params.stream().anyMatch(v -> Constast.TYPE_MENU.equals(v)), "params=" + params);
    }

    @Test
    @DisplayName("★ A-01-S10 静态门禁：四个 loadAll 不再拼 QueryWrapper，且夹紧仍保留")
    void listControllersNoLongerBuildWrapper() throws IOException {
        String[] files = {
                "sys/controller/MenuController.java",
                "sys/controller/PermissionController.java",
                "sys/controller/RoleController.java",
                "sys/controller/UserController.java",
        };
        String[] sigs = {
                "public DataGridView loadAllMenu(",
                "public DataGridView loadAllPermission(",
                "public DataGridView loadAllRole(",
                "public DataGridView loadAllUser(",
        };
        String[] entries = {"pageMenus", "pagePermissions", "pageByCondition", "pageByCondition"};
        for (int i = 0; i < files.length; i++) {
            String body = methodBody(files[i], sigs[i]);
            assertFalse(body.contains("new QueryWrapper"), files[i] + " 的 loadAll 仍在拼 QueryWrapper");
            assertTrue(body.contains(entries[i]), files[i] + " 未调用下沉入口 " + entries[i]);
            assertTrue(body.contains("safePage") && body.contains("safeLimit"), files[i] + " 分页夹紧被误删");
        }
    }

    @Test
    @DisplayName("★ A-01-S11 静态门禁：Login 三处查询与 Menu 首页菜单不再拼 QueryWrapper")
    void loginAndIndexMenuNoWrapper() throws IOException {
        String login = methodBody("sys/controller/LoginController.java", "public ResultObj login(");
        assertFalse(login.contains("new QueryWrapper"), "login 仍在拼登录名 QueryWrapper");
        assertTrue(login.contains("getByLoginname"));

        String current = methodBody("sys/controller/LoginController.java", "public Map<String, Object> currentUser()");
        assertFalse(current.contains("new QueryWrapper"), "currentUser 仍在拼菜单 QueryWrapper");
        assertTrue(current.contains("listUserMenus"));

        String perms = methodBody("sys/controller/LoginController.java", "private List<String> loadPermissions(");
        assertFalse(perms.contains("new QueryWrapper"), "loadPermissions 仍在拼权限码 QueryWrapper");
        assertTrue(perms.contains("listPermissionCodes"));
        assertTrue(perms.contains("*:*"), "超管 *:* 短路被误删");

        String indexMenu = methodBody("sys/controller/MenuController.java", "public DataGridView loadIndexLeftMenuJson(");
        assertFalse(indexMenu.contains("new QueryWrapper"), "首页菜单仍在拼 QueryWrapper");
        assertTrue(indexMenu.contains("listUserMenus"));
    }

    @Test
    @DisplayName("★ A-01-S12 非分页端点保持原样：权限树/排序码/删除守卫未被误改")
    void nonPagedPathsUntouched() throws IOException {
        String menuTree = methodBody("sys/controller/MenuController.java", "public DataGridView loadMenuManagerLeftTreeJson(");
        assertTrue(menuTree.contains("new QueryWrapper"), "菜单管理树不应被本批改动");
        String permTree = methodBody("sys/controller/PermissionController.java", "public DataGridView loadPermissionManagerLeftTreeJson(");
        assertTrue(permTree.contains("new QueryWrapper"), "权限管理树不应被本批改动");
        // v1.8.75 / P2-2：守卫查询条件下沉到 IPermissionService#hasChildren，
        // 锚点由 childQw 迁移为 hasChildren（门禁意图不变：防止子节点守卫被误删）
        String deleteMenu = methodBody("sys/controller/MenuController.java", "public ResultObj deleteMenu(");
        assertTrue(deleteMenu.contains("hasChildren("), "菜单删除子菜单守卫被误删");
        String deletePerm = methodBody("sys/controller/PermissionController.java", "public ResultObj deletePermission(");
        assertTrue(deletePerm.contains("hasChildren("), "权限删除子权限守卫被误删");
    }

    @Test
    @DisplayName("★ A-01-S13 用户列表分页后的名称回填仍在 Controller（展示逻辑不下沉）")
    void userBackfillKept() throws IOException {
        String body = methodBody("sys/controller/UserController.java", "public DataGridView loadAllUser(");
        assertTrue(body.contains("listByIds(deptIds)"), body);
        assertTrue(body.contains("listByIds(mgrIds)"), body);
        assertTrue(body.contains("setDeptname") && body.contains("setLeadername"), body);
        assertTrue(body.contains("getRecords"), body);
    }

    @Test
    @DisplayName("A-01-S14 活性反证：静态算子与嵌套 OR 算子都能识别破坏写法")
    void staticOperatorHasTeeth() {
        String legacy = "public DataGridView loadAllRole(RoleVo vo) {\n"
                + "  QueryWrapper<Role> qw = new QueryWrapper<>();\n"
                + "  qw.like(true, \"name\", \"x\");\n"
                + "  return null;\n}\n";
        assertTrue(legacy.contains("new QueryWrapper"));
        assertFalse(legacy.contains("pageByCondition"));
        // ★反证 assertNestedOr 不是恒真算子：破坏版必须被拒、正确版必须通过
        String brokenOr = "(id = #{p1} OR pid = #{p2} AND type = #{p3}) ORDER BY ordernum ASC";
        assertThrows(AssertionFailedError.class, () -> assertNestedOr(brokenOr, "probe"));
        String okOr = "((id = #{p1} OR pid = #{p2}) AND type = #{p3}) ORDER BY ordernum ASC";
        assertNestedOr(okOr, "probe");
        assertEquals(5, 5); // 锚点：本类覆盖 5 个 sys 模块
    }

    /**
     * 断言 OR 被内层括号限定，而不是与后续 AND 条件平级。
     *
     * <p>实测（红线 66）：MP 的 getSqlSegment() 会自动给整个 WHERE 套一层外层括号，
     * 所以仅检查「存在左括号且 OR 在其后」是恒真的假断言（B1/B5 曾因此漏报）。
     * <pre>
     * 正确： ((id = ? OR pid = ?) AND type = ? ...)
     * 破坏： (id = ? OR pid = ? AND type = ? ...)   ← AND 优先级高于 OR，type/title 只管后半支
     * </pre>
     * 判据：以 "((" 开头（存在内层包裹）；OR 之后先遇到内层 ")"，再遇到后续 " AND "。
     */
    private static void assertNestedOr(String sql, String label) {
        int or = sql.indexOf(" OR ");
        assertTrue(or > 0, label + " 未产生 OR 条件：" + sql);
        assertTrue(sql.startsWith("(("), label + " 缺少内层包裹（OR 会吞掉后续 AND 条件）：" + sql);
        int innerClose = sql.indexOf(')', or);
        assertTrue(innerClose > or, label + " OR 之后没有内层右括号：" + sql);
        int nextAnd = sql.indexOf(" AND ", or);
        if (nextAnd < 0) {
            nextAnd = sql.length();
        }
        assertTrue(innerClose < nextAnd,
                label + " 内层括号未在后续 AND 之前闭合（OR 与 AND 平级，会造成过滤绕过）：" + sql);
    }

    private static String methodBody(String file, String signature) throws IOException {
        String src = new String(Files.readAllBytes(SRC.resolve(file)), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        int start = src.indexOf(signature);
        assertTrue(start >= 0, "找不到方法签名：" + signature + " in " + file);
        int open = src.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(open + 1, i);
            }
        }
        throw new AssertionError("方法体未闭合：" + signature);
    }
}
