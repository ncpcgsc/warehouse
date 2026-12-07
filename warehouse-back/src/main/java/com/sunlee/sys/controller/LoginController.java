package com.sunlee.sys.controller;


import lombok.extern.slf4j.Slf4j;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.sys.common.*;
import com.sunlee.sys.entity.Loginfo;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.ILoginfoService;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.service.IRoleService;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.service.LoginAttemptGuard;
import com.sunlee.sys.vo.UserVo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;

/**
 * 登陆前端控制器
 * @Author: sunlee
 * @Date: 2026/01/15 21:33
 */
@RestController
@RequestMapping("login")
@Slf4j
public class LoginController {

    /**
     * 旧Thymeleaf路由 → 新Vue路由映射
     */
    private static final Map<String, String> HREF_MAP = new HashMap<>();
    static {
        HREF_MAP.put("/sys/toDeskManager", "/dashboard");
        HREF_MAP.put("/sys/toUserManager", "/system/user");
        HREF_MAP.put("/sys/toRoleManager", "/system/role");
        HREF_MAP.put("/sys/toDeptManager", "/system/dept");
        HREF_MAP.put("/sys/toMenuManager", "/system/menu");
        HREF_MAP.put("/sys/toPermissionManager", "/system/permission");
        HREF_MAP.put("/sys/toNoticeManager", "/system/notice");
        HREF_MAP.put("/sys/toLoginfoManager", "/system/loginfo");
        HREF_MAP.put("../resources/page/icon.html", "/system/icon");
        HREF_MAP.put("/bus/toCustomerManager", "/business/customer");
        HREF_MAP.put("/bus/toProviderManager", "/business/provider");
        HREF_MAP.put("/bus/toCategoryManager", "/business/category");
        HREF_MAP.put("/bus/toGoodsManager", "/business/goods");
        HREF_MAP.put("/bus/toInportManager", "/business/inport");
        HREF_MAP.put("/bus/toOutportManager", "/business/outport");
        HREF_MAP.put("/bus/toSalesManager", "/business/outbound");
        HREF_MAP.put("/bus/toSalesbackManager", "/business/outboundReturn");
        HREF_MAP.put("/bus/toReportManager", "/business/report");
        HREF_MAP.put("/bus/toInportAnalysis", "/business/inport-analysis");
        HREF_MAP.put("/bus/toGoodsAnalysis", "/business/goods-analysis");
        HREF_MAP.put("/bus/toProfitAnalysis", "/business/profit-analysis");
        // P0 报表：供应商采购汇总 / 部门出库汇总 / 月度金额汇总
        HREF_MAP.put("/bus/toPurchaseSummary", "/business/purchase-summary");
        HREF_MAP.put("/bus/toStockoutSummary", "/business/stockout-summary");
        HREF_MAP.put("/bus/toMonthlySummary", "/business/monthly-summary");
        // P1 报表：统一万能查询（入库 + 出库 流水合并）
        HREF_MAP.put("/bus/toUnifiedQuery", "/business/unified-query");
    }

    @Autowired
    private ILoginfoService loginfoService;

    @Autowired
    private IPermissionService permissionService;

    @Autowired
    private IRoleService roleService;

    @Autowired
    private IUserService userService;

    /** v1.8.60 Major-1：登录失败计数与临时锁定（纯内存，见 {@link LoginAttemptGuard}） */
    @Autowired
    private LoginAttemptGuard loginAttemptGuard;

    @PostMapping("login")
    public ResultObj login(UserVo userVo) {
        // v1.5.1: 入口判空——pwd 为 null 时旧 MD5 分支 getBytes NPE，被 catch 重抛后冒泡成
        // "系统繁忙"而非"用户名或密码错误"；空登录名/密码本就应判登录失败
        if (userVo.getLoginname() == null || userVo.getLoginname().isEmpty()
                || userVo.getPwd() == null || userVo.getPwd().isEmpty()) {
            return ResultObj.LOGIN_ERROR_PASS;
        }
        String loginname = userVo.getLoginname();

        // v1.8.60 Major-1：锁定检查必须放在查库之前 —— 锁定期间的高频请求不应再消耗数据库连接。
        // 锁定期间即使密码正确也一律拒绝，这是防爆破的预期行为。
        long remainSeconds = loginAttemptGuard.remainingLockSeconds(loginname);
        if (remainSeconds > 0) {
            return new ResultObj(Constast.ERROR, "登录失败次数过多，请 " + remainSeconds + " 秒后再试");
        }

        // A-01 第三批：登录名等值条件下沉 IUserService.getByLoginname；登录流程其余逻辑不动。
        User user = userService.getByLoginname(loginname);
        // 验证密码：兼容旧系统 MD5 哈希，并支持已升级的 PBKDF2 哈希
        String hashedPwd = user == null ? null : user.getPwd();
        boolean passwordOk = false;
        if (user != null) {
            if (PasswordUtil.isLegacy(hashedPwd)) {
                // 旧系统 Shiro Md5Hash: 第1次 md5(salt+source)，后续 md5(二进制结果)
                // v1.5.3: salt 列 DEFAULT NULL——旧账户 salt 为 NULL 时 getBytes 直接 NPE，
                // 冒泡成"系统繁忙"而非"密码错误"；null 按空串处理（v1.8.43 收敛到 PasswordUtil）
                String salt = user.getSalt() != null ? user.getSalt() : "";
                // v1.5.3: isLegacy 接受大写十六进制存储，而计算结果恒为小写——
                // 大写形式存储的旧账户恒判"密码错误"。改用忽略大小写比较
                passwordOk = PasswordUtil.legacyMd5Hash(userVo.getPwd(), salt, Constast.HASHITERATIONS)
                        .equalsIgnoreCase(hashedPwd);
            } else {
                passwordOk = PasswordUtil.matches(userVo.getPwd(), hashedPwd);
            }
        }
        // v1.8.60 Major-1：用户不存在与密码错误走同一出口 —— 既不泄露账号是否存在，
        // 也让「枚举账号名」同样消耗失败额度。
        if (!passwordOk) {
            loginAttemptGuard.recordFailure(loginname);
            return ResultObj.LOGIN_ERROR_PASS;
        }
        // v1.8.73 / P1-3：停用账号即便口令正确也不允许登录。
        // 放在口令校验之后，避免泄露「账号是否存在」；已停用账号的旧会话由
        // SessionRevocationSupport 的请求期兜底校验拒绝。
        if (!Constast.AVAILABLE_TRUE.equals(user.getAvailable())) {
            log.warn("[登录拒绝] 账号已停用 loginname={} id={}", loginname, user.getId());
            return new ResultObj(Constast.ERROR, "账号已停用，请联系管理员");
        }

        // 成功后清零失败计数，必须在 StpUtil.login 之前（后续步骤可能抛异常）
        loginAttemptGuard.reset(loginname);

        // SA-Token 登录
        StpUtil.login(user.getId());
        // 将用户信息存入 SA-Token 会话
        StpUtil.getSession().set("user", user);
        // 将权限码列表存入会话，供接口级 RBAC 拦截器校验
        StpUtil.getSession().set("permissions", loadPermissions(user));
        // 旧 MD5 哈希账户在首次成功登录时升级为 PBKDF2，避免长期暴露弱哈希
        if (PasswordUtil.isLegacy(hashedPwd)) {
            user.setPwd(PasswordUtil.hash(userVo.getPwd()));
            userService.updateById(user);
        }
        // 记录登陆日志
        Loginfo entity = new Loginfo();
        entity.setLoginname(user.getName() + "-" + user.getLoginname());
        entity.setLoginip(WebUtils.getRequest().getRemoteAddr());
        entity.setLogintime(new Date());
        loginfoService.save(entity);

        return ResultObj.LOGIN_SUCCESS;
    }

    /**
     * 获取当前登录用户信息、菜单树、权限列表
     */
    @GetMapping("currentUser")
    public Map<String, Object> currentUser() {
        Map<String, Object> map = new HashMap<>();
        if (!StpUtil.isLogin()) {
            map.put("code", -1);
            map.put("msg", "未登录");
            return map;
        }
        User user = (User) StpUtil.getSession().get("user");
        if (user == null) {
            map.put("code", -1);
            map.put("msg", "未登录");
            return map;
        }
        map.put("code", 200);
        map.put("user", user);

        // A-01 第三批：菜单可见性条件（type/available/ordernum + id IN）下沉
        // IPermissionService.listUserMenus；登录态判定与角色 ID 收集仍留 Controller。
        List<Permission> list;
        // 常量前置，避免 user.type 为 null 时 NPE
        if (Constast.USER_TYPE_SUPER.equals(user.getType())) {
            list = permissionService.listUserMenus(true, java.util.Collections.<Integer>emptySet());
        } else {
            Integer userId = user.getId();
            List<Integer> currentUserRoleIds = roleService.queryUserRoleIdsByUid(userId);
            // 批量 IN 查询一次拿全部角色的菜单/权限ID，替代循环逐角色查询（v1.1.6 loadPermissions 同模式）
            Set<Integer> pids = new HashSet<>(roleService.queryRolePermissionIdsByRids(currentUserRoleIds));
            list = permissionService.listUserMenus(false, pids);
        }

        List<TreeNode> treeNodes = new ArrayList<>();
        for (Permission p : list) {
            Integer id = p.getId();
            Integer pid = p.getPid();
            String title = p.getTitle();
            String icon = p.getIcon();
            String href = p.getHref();
            if (href != null && HREF_MAP.containsKey(href)) {
                href = HREF_MAP.get(href);
            }
            Boolean spread = p.getOpen() != null && p.getOpen().equals(Constast.OPEN_TRUE);
            treeNodes.add(new TreeNode(id, pid, title, icon, href, spread));
        }
        List<TreeNode> menuTree = TreeNodeBuilder.build(treeNodes, 1);
        map.put("menus", menuTree);

        // 查询权限码列表（与登录时写入会话的逻辑保持一致）
        map.put("permissions", loadPermissions(user));
        // v1.8.70 / P1-1：原先这里 catch (Exception) 后塞 code=-1 + 固定文案，
        //   异常被吞在方法内 —— 全局处理器拿不到 URI 与操作人，日志里只剩一句无上下文的 error。
        //   现改为直接抛出：GlobalExceptionHandler 兜底返回 HTTP 200 + ResultObj{code:-1}，
        //   前端 request.ts 对 code === -1 的处理与改造前完全一致（reject + 跳过弹窗）。
        return map;
    }

    /**
     * 退出登录
     */
    @PostMapping("logout")
    public ResultObj logout() {
        StpUtil.logout();
        return new ResultObj(Constast.OK, "退出成功");
    }

    /**
     * 根据用户角色计算其权限码列表（超级管理员返回 *:*）。
     * 登录时写入会话供拦截器校验，currentUser 返回给前端做按钮级控制。
     */
    private List<String> loadPermissions(User user) {
        List<String> permissions = new ArrayList<>();
        if (Constast.USER_TYPE_SUPER.equals(user.getType())) {
            permissions.add("*:*");
            return permissions;
        }
        List<Integer> roleIds = roleService.queryUserRoleIdsByUid(user.getId());
        // 批量 IN 查询一次拿全部角色的菜单/权限ID，替代循环逐角色查询
        Set<Integer> pids = new HashSet<>(roleService.queryRolePermissionIdsByRids(roleIds));
        // A-01 第三批：权限码查询条件（id IN + type=permission + available）与 null 过滤
        // 下沉 IPermissionService.listPermissionCodes；*:* 超管短路逻辑保持原样。
        permissions.addAll(permissionService.listPermissionCodes(pids));
        return permissions;
    }

}
