package com.sunlee.sys.controller;



import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.TreeNode;
import com.sunlee.sys.common.TreeNodeBuilder;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.vo.PermissionVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;

import org.springframework.web.bind.annotation.RestController;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.sunlee.sys.exception.BusinessException;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-01-20
 */
@RestController
@RequestMapping("permission")
@Slf4j
public class PermissionController {

    @Autowired
    private IPermissionService permissionService;

    /**
     * 加载权限左边的权限树
     * @param permissionVo
     * @return
     */
    @RequestMapping("loadPermissionManagerLeftTreeJson")
    public DataGridView loadPermissionManagerLeftTreeJson(PermissionVo permissionVo){
        try {
            QueryWrapper<Permission> queryWrapper = new QueryWrapper<Permission>();
            queryWrapper.eq("type", Constast.TYPE_MENU);
            //查询出所有的权限，存放进list中
            List<Permission> list = permissionService.list(queryWrapper);
            List<TreeNode> treeNodes = new ArrayList<TreeNode>();
            //将权限放入treeNodes中，组装成json
            // v1.1.10: sys_permission.open 为 DEFAULT NULL，原写法 permission.getOpen()==1 会拆箱 NPE，
            // 冒泡到全局异常后前端只显示"系统繁忙"；改为常量前置，null 视为不展开。
            for (Permission permission : list) {
                Boolean open = Constast.OPEN_TRUE.equals(permission.getOpen());
                treeNodes.add(new TreeNode(permission.getId(),permission.getPid(),permission.getTitle(),open));
            }
            //构造层级关系
            List<TreeNode> tree = TreeNodeBuilder.build(treeNodes, 1);
            return new DataGridView(tree);
        } catch (Exception e) {
            // 兜底：返回空树，避免异常冒泡成"系统繁忙"，同时在日志留痕便于排查
            log.error("加载权限管理左侧权限树失败", e);
            return new DataGridView(new ArrayList<TreeNode>());
        }
    }

    /**
     * 查询所有权限数据
     * @param permissionVo
     * @return
     */
    @RequestMapping("loadAllPermission")
    public DataGridView loadAllPermission(PermissionVo permissionVo){
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆
        int safePage = PaginationUtil.safePage(permissionVo.getPage());
        long safeLimit = PaginationUtil.safeLimit(permissionVo.getLimit(), 10);
        // A-01 第三批：条件构造下沉 PermissionServiceImpl.buildPermissionCondition
        // （★树节点传 id、列表过滤 pid 的历史口径原样保留）；Controller 只夹紧分页并组装响应。
        IPage<Permission> page = permissionService.pagePermissions(safePage, safeLimit, permissionVo);
        return new DataGridView(page.getTotal(),page.getRecords());
    }

    /**
     * 添加权限
     * @param permissionVo
     * @return
     */
    @RequestMapping("addPermission")
    public ResultObj addPermission(PermissionVo permissionVo){
        try {
            //设置添加类型为 permission
            permissionVo.setType(Constast.TYPE_PERMISSION);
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
    @RequestMapping("loadPermissionMaxOrderNum")
    public Map<String,Object> loadPermissionMaxOrderNum(){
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
            log.error("加载权限最大排序码失败", e);
            map.put("value", 1);
        }
        return map;
    }

    /**
     * 更新权限
     * @param permissionVo
     * @return
     */
    @RequestMapping("updatePermission")
    public ResultObj updatePermission(PermissionVo permissionVo){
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
     * 检查当前权限是否有子权限
     * @param permissionVo
     * @return
     */
    @RequestMapping("checkPermissionHasChildrenNode")
    public Map<String,Object> checkPermissionHasChildrenNode(PermissionVo permissionVo){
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
     * 删除权限
     * @param permissionVo
     * @return
     */
    @RequestMapping("deletePermission")
    public ResultObj deletePermission(PermissionVo permissionVo){
        try {
            // v1.5.1: id 判空 + 子节点校验（与 deleteMenu 同一守卫）——删除有子节点的权限
            // 会让子节点悬空成孤儿（前端只表现为空白列，属静默数据损坏）
            if (permissionVo == null || permissionVo.getId() == null) {
                return new ResultObj(Constast.ERROR, "权限ID不能为空");
            }
            QueryWrapper<Permission> childQw = new QueryWrapper<>();
            childQw.eq("pid", permissionVo.getId());
            if (permissionService.count(childQw) > 0) {
                return new ResultObj(Constast.ERROR, "该权限下存在子权限，请先删除子权限后再删除本权限");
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

