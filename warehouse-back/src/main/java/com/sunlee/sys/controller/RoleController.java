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
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.Role;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.service.IRoleService;
import com.sunlee.sys.service.SessionRevocationSupport;
import com.sunlee.sys.vo.RoleVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import com.sunlee.sys.exception.BusinessException;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-03-01
 */
@RestController
@RequestMapping("/role")
@Slf4j
public class RoleController {

    @Autowired
    private IRoleService roleService;

    @Autowired
    private IPermissionService permissionService;

    /** v1.8.73 / P1-3：角色变更成功后撤销受影响用户的会话 */
    @Autowired
    private SessionRevocationSupport sessionRevocationSupport;

    /**
     * 查询所有角色
     *
     * @param roleVo
     * @return
     */
    @RequestMapping("loadAllRole")
    public DataGridView loadAllRole(RoleVo roleVo) {
        // A-01 第三批：条件构造下沉 RoleServiceImpl.buildCondition；分页口径（DEFAULT_LIMIT）不变。
        IPage<Role> page = roleService.pageByCondition(
                PaginationUtil.safePage(roleVo.getPage()),
                PaginationUtil.safeLimit(roleVo.getLimit(), PaginationUtil.DEFAULT_LIMIT), roleVo);
        return new DataGridView(page.getTotal(), page.getRecords());
    }

    /**
     * 添加角色
     *
     * @param roleVo
     * @return
     */
    @PostMapping("addRole")
    public ResultObj addRole(RoleVo roleVo) {
        roleVo.setCreatetime(new Date());
        roleService.save(roleVo);
        return ResultObj.ADD_SUCCESS;
    }

    /**
     * 修改角色
     *
     * @param roleVo
     * @return
     */
    @PostMapping("updateRole")
    public ResultObj updateRole(RoleVo roleVo) {
        Role existing = (roleVo != null && roleVo.getId() != null)
                ? roleService.getById(roleVo.getId()) : null;
        roleService.updateById(roleVo);
        // v1.8.73 / P1-3：角色被停用时，其下所有用户的旧会话必须立即失效
        if (existing != null && Constast.AVAILABLE_TRUE.equals(existing.getAvailable())
                && roleVo != null && Constast.AVAILABLE_FALSE.equals(roleVo.getAvailable())) {
            if (sessionRevocationSupport != null) sessionRevocationSupport.revokeByRole(roleVo.getId());
        }
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 删除角色
     *
     * @param id
     * @return
     */
    @PostMapping("deleteRole")
    public ResultObj deleteRole(Integer id) {
        // v1.5.1: id 判空 + 在用校验。删除角色会级联解除所有用户的该角色关联
        // （RoleServiceImpl.removeById 已级联清理两张关联表），有用户挂接时拒绝删除，
        // 避免误删导致这些用户被静默失权
        if (id == null) {
            return new ResultObj(Constast.ERROR, "角色ID不能为空");
        }
        long userCount = roleService.countUserRoleByRid(id);
        if (userCount > 0) {
            return new ResultObj(Constast.ERROR, "该角色下存在 " + userCount + " 个用户，请先移除这些用户的角色关联后再删除");
        }
        this.roleService.removeById(id);
        return ResultObj.DELETE_SUCCESS;
    }

    /**
     * 根据角色ID加载菜单和权限的树的json串
     *
     * @param roleId
     * @return
     */
    @RequestMapping("initPermissionByRoleId")
    public DataGridView initPermissionByRoleId(Integer roleId) {
        //查询所有可用的菜单和权限
        QueryWrapper<Permission> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("available", Constast.AVAILABLE_TRUE);
        List<Permission> allPermissions = permissionService.list(queryWrapper);
        //1.首先根据角色id查询出当前角色所拥有的所有菜单的ID和权限的ID
        List<Integer> currentRolePermissions = roleService.queryRolePermissionIdsByRid(roleId);
        //2.根据查询出来的菜单ID和权限ID，再查询出菜单的数据和权限的数据
        List<Permission> currentPermissions = null;
        //如果根据角色id查询出来了菜单ID或权限ID，就去查询
        // v1.5.1: currentRolePermissions 可能为 null（Mapper 返回 null 的防御），原写法直接 size() 触发 NPE
        if (currentRolePermissions != null && currentRolePermissions.size() > 0) {
            queryWrapper.in("id", currentRolePermissions);
            currentPermissions = permissionService.list(queryWrapper);
        } else {
            currentPermissions = new ArrayList<>();
        }
        //构造List<TreeNode>
        List<TreeNode> nodes = new ArrayList<>();
        for (Permission allPermission : allPermissions) {
            String checkArr = "0";
            for (Permission currentPermission : currentPermissions) {
                if (allPermission.getId().equals(currentPermission.getId())) {
                    checkArr = "1";
                    break;
                }
            }
            Boolean spread = (allPermission.getOpen() == null || allPermission.getOpen() == 1) ? true : false;
            nodes.add(new TreeNode(allPermission.getId(), allPermission.getPid(), allPermission.getTitle(), spread, checkArr));
        }
        return new DataGridView(nodes);
    }

    /**
     * 保存角色和菜单权限之间的关系
     *
     * @param rid
     * @param ids
     * @return
     */
    @PostMapping("saveRolePermission")
    public ResultObj saveRolePermission(Integer rid, Integer[] ids) {
        roleService.saveRolePermission(rid, ids);
        // v1.8.73 / P1-3：角色权限变更后，挂接该角色的用户旧权限快照立即失效
        if (sessionRevocationSupport != null) sessionRevocationSupport.revokeByRole(rid);
        return ResultObj.DISPATCH_SUCCESS;

    }

}

