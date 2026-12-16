package com.sunlee.sys.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.TreeNode;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.Role;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.service.IRoleService;
import com.sunlee.sys.service.SessionRevocationSupport;
import com.sunlee.sys.vo.RoleVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：RoleController 端点行为直连单测。
 * 重点：删除前在用校验、角色停用/授权变更后的会话撤销（v1.8.73 P1-3）、菜单树勾选构建。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RoleController：在用校验 / 停用撤销会话 / 权限树勾选")
class RoleControllerBehaviorTest {

    @Mock
    private IRoleService roleService;

    @Mock
    private IPermissionService permissionService;

    @Mock
    private SessionRevocationSupport sessionRevocationSupport;

    @InjectMocks
    private RoleController controller;

    @Test
    void loadAllRole_returnsPage() {
        Page<Role> page = new Page<>(1, 10);
        page.setTotal(1L);
        page.setRecords(List.of(new Role()));
        when(roleService.pageByCondition(anyLong(), anyLong(), any(RoleVo.class))).thenReturn(page);

        assertEquals(1L, controller.loadAllRole(new RoleVo()).getCount());
    }

    @Test
    void addRole_setsCreatetimeAndSaves() {
        RoleVo vo = new RoleVo();
        assertSame(ResultObj.ADD_SUCCESS, controller.addRole(vo));
        assertNotNull(vo.getCreatetime());
        verify(roleService).save(vo);
    }

    @Test
    void updateRole_disablingRoleRevokesSessions() {
        Role existing = new Role();
        existing.setAvailable(Constast.AVAILABLE_TRUE);
        when(roleService.getById(5)).thenReturn(existing);
        RoleVo vo = new RoleVo();
        vo.setId(5);
        vo.setAvailable(Constast.AVAILABLE_FALSE);

        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateRole(vo));

        verify(roleService).updateById(vo);
        verify(sessionRevocationSupport).revokeByRole(5);
    }

    @Test
    void updateRole_keepsSessionsWhenStillAvailableOrUnknown() {
        Role existing = new Role();
        existing.setAvailable(Constast.AVAILABLE_TRUE);
        when(roleService.getById(6)).thenReturn(existing);
        RoleVo keepEnabled = new RoleVo();
        keepEnabled.setId(6);
        keepEnabled.setAvailable(Constast.AVAILABLE_TRUE);

        controller.updateRole(keepEnabled);
        verify(sessionRevocationSupport, never()).revokeByRole(any());

        RoleVo ghost = new RoleVo();
        ghost.setId(7);
        when(roleService.getById(7)).thenReturn(null);
        controller.updateRole(ghost);
        verify(sessionRevocationSupport, never()).revokeByRole(any());
    }

    @Test
    void deleteRole_rejectsNullOrInUse_andDeletesWhenUnused() {
        assertEquals("角色ID不能为空", controller.deleteRole(null).getMsg());

        when(roleService.countUserRoleByRid(2)).thenReturn(3L);
        ResultObj inUse = controller.deleteRole(2);
        assertEquals(Constast.ERROR, inUse.getCode());
        assertEquals("该角色下存在 3 个用户，请先移除这些用户的角色关联后再删除", inUse.getMsg());
        verify(roleService, never()).removeById(2);

        when(roleService.countUserRoleByRid(3)).thenReturn(0L);
        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteRole(3));
        verify(roleService).removeById(3);
    }

    @Test
    void initPermissionByRoleId_marksCheckedNodes() {
        Permission p1 = permission(1, 0, "系统管理", 1);
        Permission p2 = permission(2, 0, "业务管理", null);
        when(permissionService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(p1, p2))
                .thenReturn(List.of(p2));
        when(roleService.queryRolePermissionIdsByRid(9)).thenReturn(List.of(2));

        DataGridView view = controller.initPermissionByRoleId(9);

        @SuppressWarnings("unchecked")
        List<TreeNode> nodes = (List<TreeNode>) view.getData();
        assertEquals(2, nodes.size());
        assertEquals("0", nodes.get(0).getCheckArr());
        assertEquals("1", nodes.get(1).getCheckArr());
        assertTrue(nodes.get(0).getSpread());
        assertTrue(nodes.get(1).getSpread());
    }

    @Test
    void initPermissionByRoleId_handlesNullRolePermissions() {
        Permission p1 = permission(1, 0, "系统管理", 0);
        when(permissionService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(p1));
        when(roleService.queryRolePermissionIdsByRid(9)).thenReturn(null);

        @SuppressWarnings("unchecked")
        List<TreeNode> nodes = (List<TreeNode>) controller.initPermissionByRoleId(9).getData();

        assertEquals(1, nodes.size());
        assertEquals("0", nodes.get(0).getCheckArr());
        assertFalse(nodes.get(0).getSpread());
        verify(permissionService).list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
    }

    @Test
    void saveRolePermission_delegatesAndRevokes() {
        assertSame(ResultObj.DISPATCH_SUCCESS, controller.saveRolePermission(4, new Integer[]{1, 2}));
        verify(roleService).saveRolePermission(4, new Integer[]{1, 2});
        verify(sessionRevocationSupport).revokeByRole(4);
    }

    private static Permission permission(int id, int pid, String title, Integer open) {
        Permission p = new Permission();
        p.setId(id);
        p.setPid(pid);
        p.setTitle(title);
        p.setOpen(open);
        return p;
    }
}
