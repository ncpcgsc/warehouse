package com.sunlee.sys.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.mapper.PermissionMapper;
import com.sunlee.sys.service.IPermissionService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.sys.vo.PermissionVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-01-20
 */
@Service
@Transactional
public class PermissionServiceImpl extends ServiceImpl<PermissionMapper, Permission> implements IPermissionService {

    @Override
    public boolean removeById(Serializable id) {

        //根据权限ID或菜单ID删除sys_role_permission表中的数据
        PermissionMapper permissionMapper = this.getBaseMapper();
        permissionMapper.deleteRolePermissionByPid(id);
        //删除权限表中的数据
        return super.removeById(id);
    }

    // ------------------------------------------------------------------
    // A-01 第三批：sys 域查询条件下沉。以下 build* 均为包级纯函数（无 DB / 无 Spring），
    // 条件逐行搬自 Controller，参数与排序保持原样，便于零 DB 断言下沉前后等价。
    // ------------------------------------------------------------------

    @Override
    public IPage<Permission> pageMenus(long pageNo, long limit, PermissionVo vo) {
        return page(new Page<>(pageNo, limit), buildMenuCondition(vo));
    }

    /**
     * 菜单列表条件。★{@code and(w -> eq(id).or().eq(pid))} 的整体包裹不可拆：
     * 拆成两个 eq 会因 AND/OR 优先级让 id/pid 命中行绕过 type 与 title 过滤。
     */
    static QueryWrapper<Permission> buildMenuCondition(PermissionVo vo) {
        QueryWrapper<Permission> qw = new QueryWrapper<>();
        if (vo != null) {
            Integer id = vo.getId();
            qw.and(id != null, w -> w.eq("id", id).or().eq("pid", id));
        }
        qw.eq("type", Constast.TYPE_MENU);
        String title = vo == null ? null : vo.getTitle();
        qw.like(StringUtils.isNotBlank(title), "title", title);
        qw.orderByAsc("ordernum");
        return qw;
    }

    @Override
    public IPage<Permission> pagePermissions(long pageNo, long limit, PermissionVo vo) {
        return page(new Page<>(pageNo, limit), buildPermissionCondition(vo));
    }

    /** 权限列表条件。★树节点点击传 id，但列表过滤的是 {@code pid}（不是 id），不可"顺手修正"。 */
    static QueryWrapper<Permission> buildPermissionCondition(PermissionVo vo) {
        QueryWrapper<Permission> qw = new QueryWrapper<>();
        qw.eq("type", Constast.TYPE_PERMISSION);
        if (vo != null) {
            String title = vo.getTitle();
            String percode = vo.getPercode();
            qw.like(StringUtils.isNotBlank(title), "title", title);
            qw.like(StringUtils.isNotBlank(percode), "percode", percode);
            // 原Controller：eq(vo.getId()!=null, "pid", vo.getId())
            qw.eq(vo.getId() != null, "pid", vo.getId());
        }
        qw.orderByAsc("ordernum");
        return qw;
    }

    @Override
    public List<Permission> listUserMenus(boolean superUser, Collection<Integer> permissionIds) {
        // 普通用户无角色权限时原Controller直接返回空列表（不发 SQL），此处保持。
        if (!superUser && (permissionIds == null || permissionIds.isEmpty())) {
            return Collections.emptyList();
        }
        return list(buildCurrentUserMenuCondition(superUser, permissionIds));
    }

    /** 当前用户可见菜单条件（login/currentUser 与 menu/loadIndexLeftMenuJson 共用同一语义）。 */
    static QueryWrapper<Permission> buildCurrentUserMenuCondition(boolean superUser,
                                                                  Collection<Integer> permissionIds) {
        QueryWrapper<Permission> qw = new QueryWrapper<>();
        qw.eq("type", Constast.TYPE_MENU);
        qw.eq("available", Constast.AVAILABLE_TRUE);
        qw.orderByAsc("ordernum");
        if (!superUser && permissionIds != null && !permissionIds.isEmpty()) {
            qw.in("id", permissionIds);
        }
        return qw;
    }

    @Override
    public List<String> listPermissionCodes(Collection<Integer> permissionIds) {
        if (permissionIds == null || permissionIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> codes = new ArrayList<>();
        for (Permission p : list(buildPermissionCodeCondition(permissionIds))) {
            if (p.getPercode() != null) {
                codes.add(p.getPercode());
            }
        }
        return codes;
    }

    /** 权限码条件：type=permission + available + id IN（三者缺一即可能把菜单/停用项当权限码下发）。 */
    static QueryWrapper<Permission> buildPermissionCodeCondition(Collection<Integer> permissionIds) {
        QueryWrapper<Permission> qw = new QueryWrapper<>();
        qw.in("id", permissionIds);
        qw.eq("type", Constast.TYPE_PERMISSION);
        qw.eq("available", Constast.AVAILABLE_TRUE);
        return qw;
    }

    /**
     * v1.8.75 / P2-4：最大排序码 +1；无数据或列为 NULL 时从 1 开始（原 Controller 口径不变）。
     *
     * <p>{@code sys_permission.ordernum} 为 {@code DEFAULT NULL}，原实现直接 {@code max + 1}
     * 会拆箱 NPE（v1.1.10 已修），此处保持同一兜底语义。
     */
    @Override
    public Integer nextOrderNum() {
        QueryWrapper<Permission> qw = new QueryWrapper<>();
        qw.orderByDesc("ordernum");
        List<Permission> list = page(new Page<>(1, 1), qw).getRecords();
        Integer max = list.isEmpty() ? null : list.get(0).getOrdernum();
        return max == null ? 1 : max + 1;
    }

    @Override
    public boolean hasChildren(Integer permissionId) {
        if (permissionId == null) {
            return false;
        }
        QueryWrapper<Permission> qw = new QueryWrapper<>();
        qw.eq("pid", permissionId);
        return count(qw) > 0;
    }
}
