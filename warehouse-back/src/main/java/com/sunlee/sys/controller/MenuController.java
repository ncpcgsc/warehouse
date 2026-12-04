package com.sunlee.sys.controller;


import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.*;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.IDeptService;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.service.IRoleService;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.vo.DeptVo;
import com.sunlee.sys.vo.PermissionVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
import com.sunlee.sys.exception.BusinessException;

/**
 * @Author: sunlee
 * @Date: 2026/01/20 15:35
 */
@RestController
@RequestMapping("/menu")
@Slf4j
public class MenuController {

    @Autowired
    private IPermissionService permissionService;

    @Autowired
    private IUserService userService;

    @Autowired
    private IRoleService roleService;

    @RequestMapping("loadIndexLeftMenuJson")
    public DataGridView loadIndexLeftMenuJson(PermissionVo permissionVo){
        // A-01 第三批：菜单可见性条件（type/available/ordernum + id IN）已下沉到
        // IPermissionService.listUserMenus；Controller 只做登录态判定与角色 ID 收集。
        // 2026-08-07: currentUserOrNull()，未登录返回 null 走默认空菜单，避免 NPE
        User user = WebUtils.currentUserOrNull();
        List<Permission> list;
        if (user == null) {
            // 未登录用户直接返回空菜单树（理论上拦截器已挡住，但双保险）
            list = new ArrayList<>();
        } else if (user.getType() != null && user.getType().equals(Constast.USER_TYPE_SUPER)) {
            list = permissionService.listUserMenus(true, java.util.Collections.<Integer>emptySet());
        } else {
            List<Integer> currentUserRoleIds = roleService.queryUserRoleIdsByUid(user.getId());
            // 一次 IN 查询替代循环逐角色查询；Set 去重
            Set<Integer> pids = new HashSet<>(roleService.queryRolePermissionIdsByRids(currentUserRoleIds));
            list = permissionService.listUserMenus(false, pids);
        }

        List<TreeNode> treeNodes = new ArrayList<TreeNode>();
        for (Permission p : list) {
            Integer id =p.getId();
            Integer pid = p.getPid();
            String title = p.getTitle();
            String icon = p.getIcon();
            String href = p.getHref();
            // open 可能为 null，常量前置避免 NPE
            Boolean spread = Constast.OPEN_TRUE.equals(p.getOpen()) ? true : false;
            treeNodes.add(new TreeNode(id,pid,title,icon,href,spread));
        }

        //构造层级关系
        List<TreeNode> list2 = TreeNodeBuilder.build(treeNodes,1);
        return new DataGridView(list2);

    }
    
    
    /************************菜单管理*********************************/

    /**
     * 加载菜单左边的菜单树
     * @param permissionVo
     * @return
     */
    @RequestMapping("loadMenuManagerLeftTreeJson")
    public DataGridView loadMenuManagerLeftTreeJson(PermissionVo permissionVo){
        try {
            QueryWrapper<Permission> queryWrapper = new QueryWrapper<>();
            queryWrapper.eq("type",Constast.TYPE_MENU);
            queryWrapper.orderByAsc("ordernum");
            //查询出所有的菜单，存放进list中
            List<Permission> list = permissionService.list(queryWrapper);
            List<TreeNode> treeNodes = new ArrayList<>();
            //将菜单放入treeNodes中，组装成json
            // v1.1.10: sys_permission.open 为 DEFAULT NULL，原写法 menu.getOpen()==1 会拆箱 NPE，
            // 冒泡到全局异常后前端只显示"系统繁忙"；改为常量前置，null 视为不展开。
            for (Permission menu : list) {
                Boolean open = Constast.OPEN_TRUE.equals(menu.getOpen());
                treeNodes.add(new TreeNode(menu.getId(),menu.getPid(),menu.getTitle(),open));
            }
            //构造层级关系
            List<TreeNode> tree = TreeNodeBuilder.build(treeNodes, 1);
            //添加根节点
            TreeNode rootNode = new TreeNode(1, 0, "顶级菜单", true);
            rootNode.setChildren(tree);
            List<TreeNode> result = new ArrayList<>();
            result.add(rootNode);
            return new DataGridView(result);
        } catch (Exception e) {
            // 兜底：返回仅含根节点的空树，避免任何异常冒泡成"系统繁忙"，同时在日志留痕便于排查
            log.error("加载菜单管理左侧菜单树失败", e);
            TreeNode rootNode = new TreeNode(1, 0, "顶级菜单", true);
            List<TreeNode> result = new ArrayList<>();
            result.add(rootNode);
            return new DataGridView(result);
        }
    }

    /**
     * 查询所有菜单数据
     * @param permissionVo
     * @return
     */
    @RequestMapping("loadAllMenu")
    public DataGridView loadAllMenu(PermissionVo permissionVo){
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆
        int safePage = PaginationUtil.safePage(permissionVo.getPage());
        long safeLimit = PaginationUtil.safeLimit(permissionVo.getLimit(), 10);
        // A-01 第三批：条件构造（含 id/pid 整体包裹）已下沉 PermissionServiceImpl.buildMenuCondition；
        // 此处只保留分页夹紧与 DataGridView 组装。
        IPage<Permission> page = permissionService.pageMenus(safePage, safeLimit, permissionVo);
        return new DataGridView(page.getTotal(),page.getRecords());
    }

    /**
     * 添加菜单
     * @param permissionVo
     * @return
     */
    @RequestMapping("addMenu")
    public ResultObj addMenu(PermissionVo permissionVo){
        try {
            //设置添加类型为 menu
            permissionVo.setType(Constast.TYPE_MENU);
            permissionService.save(permissionVo);
            return ResultObj.ADD_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 加载排序码
     * @return
     */
    @RequestMapping("loadMenuMaxOrderNum")
    public Map<String,Object> loadMenuMaxOrderNum(){
        Map<String,Object> map = new HashMap<String,Object>();
        try {
            QueryWrapper<Permission> queryWrapper = new QueryWrapper<>();
            queryWrapper.orderByDesc("ordernum");
            IPage<Permission> page = new Page<>(1,1);
            List<Permission> list = permissionService.page(page,queryWrapper).getRecords();
            // v1.1.10: sys_permission.ordernum 为 DEFAULT NULL，原写法直接 +1 会拆箱 NPE
            Integer max = list.size() > 0 ? list.get(0).getOrdernum() : null;
            map.put("value", max == null ? 1 : max + 1);
        } catch (Exception e) {
            log.error("加载菜单最大排序码失败", e);
            map.put("value", 1);
        }
        return map;
    }

    /**
     * 更新菜单
     * @param permissionVo
     * @return
     */
    @RequestMapping("updateMenu")
    public ResultObj updateMenu(PermissionVo permissionVo){
        try {
            permissionService.updateById(permissionVo);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 检查当前菜单是否有子菜单
     * @param permissionVo
     * @return
     */
    @RequestMapping("checkMenuHasChildrenNode")
    public Map<String,Object> checkMenuHasChildrenNode(PermissionVo permissionVo){
        Map<String,Object> map = new HashMap<String, Object>();
        QueryWrapper<Permission> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("pid",permissionVo.getId());
        List<Permission> list = permissionService.list(queryWrapper);
        if (list.size()>0){
            map.put("value",true);
        }else {
            map.put("value",false);
        }
        return map;
    }

    /**
     * 删除菜单
     *
     * <p>删除前必须校验是否存在子菜单：`sys_permission` 的树形结构靠 `pid` 维护，
     * 删掉父节点而留下子节点会产生"孤儿菜单"——它既不会出现在左侧菜单树
     * （TreeNodeBuilder 无法把它挂到已不存在的父节点上），也无法在界面上被选中删除，
     * 属于典型的静默数据丢失。前端此前虽提供了 {@code checkMenuHasChildrenNode} 接口，
     * 但删除按钮直接调用了本接口、从未做过该校验，故在此补齐服务端防线。
     *
     * @param permissionVo 至少需携带 id
     * @return 删除结果；存在子菜单时返回可读的业务提示
     */
    @RequestMapping("deleteMenu")
    public ResultObj deleteMenu(PermissionVo permissionVo){
        try {
            if (permissionVo == null || permissionVo.getId() == null) {
                return new ResultObj(Constast.ERROR, "菜单ID不能为空");
            }
            QueryWrapper<Permission> childQw = new QueryWrapper<>();
            childQw.eq("pid", permissionVo.getId());
            if (permissionService.count(childQw) > 0) {
                return new ResultObj(Constast.ERROR, "该菜单下存在子菜单，请先删除子菜单后再删除本菜单");
            }
            permissionService.removeById(permissionVo.getId());
            return ResultObj.DELETE_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }
    
    
}
