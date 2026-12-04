package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.enums.PermCodeEnum;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.service.IPermissionService;
import com.sunlee.sys.service.IRoleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 权限判定支撑组件：判断当前用户是否为"库管员"（持有某业务权限码）或超级管理员。
 *
 * <p><b>抽取动机</b>：原 {@code TransferServiceImpl#isPrivileged} 与
 * {@code RequisitionServiceImpl#isKeeperOrSuper + #isKeeper} 是两份逻辑完全相同的实现：
 * <ol>
 *   <li>超级管理员（{@code user.type == 0}）直接放行；</li>
 *   <li>查用户的角色 ID 集合；</li>
 *   <li>批量查这些角色持有的全部权限 ID（一次 IN 查询，避免循环 N+1）；</li>
 *   <li>按 {@code percode} 查出权限行（只 select id 列减少 I/O），与用户权限集合求交集。</li>
 * </ol>
 * 两份实现并存意味着并发优化/缓存策略的任何改进都要同时改两处。
 *
 * <p><b>性能说明</b>：本组件不做缓存，每次调用会走 2～3 次查询。
 * 它仅在列表查询的分页入口被调用一次（不在明细循环内），开销可接受。
 *
 * @author sunlee
 */
@Component
public class PrivilegeSupport {

    @Autowired
    private IRoleService roleService;

    @Autowired
    private IPermissionService permissionService;

    /**
     * 判定用户是否为超级管理员，或持有指定业务权限码。
     *
     * @param user    当前用户，为 null 时返回 false
     * @param permCode 业务权限码枚举，如 {@link PermCodeEnum#TRANSFER_EXECUTE}
     * @return 有权限返回 true
     */
    public boolean isSuperOrPermitted(User user, PermCodeEnum permCode) {
        if (user == null) {
            return false;
        }
        // 超管直接放行（常量前置，避免 Integer 拆箱 NPE）
        if (Constast.USER_TYPE_SUPER.equals(user.getType())) {
            return true;
        }
        return hasPermission(user, permCode);
    }

    /**
     * 判定用户是否持有指定权限码（不含超管判定）。
     *
     * @param user     当前用户，为 null 时返回 false
     * @param permCode 业务权限码枚举
     * @return 持有返回 true
     */
    public boolean hasPermission(User user, PermCodeEnum permCode) {
        if (user == null || user.getId() == null || permCode == null) {
            return false;
        }
        Set<Integer> userPermIds = queryUserPermissionIds(user.getId());
        if (userPermIds.isEmpty()) {
            return false;
        }
        Set<Integer> targetPermIds = queryPermissionIdsByCode(permCode.getCode());
        return targetPermIds.stream().anyMatch(userPermIds::contains);
    }

    /**
     * 查询用户通过角色间接持有的全部权限 ID。
     *
     * @param userId 用户ID
     * @return 权限ID集合，无角色/无权限时返回空集合（永不返回 null）
     */
    public Set<Integer> queryUserPermissionIds(Integer userId) {
        if (userId == null) {
            return Collections.emptySet();
        }
        List<Integer> roleIds = roleService.queryUserRoleIdsByUid(userId);
        if (CollectionUtils.isEmpty(roleIds)) {
            return Collections.emptySet();
        }
        // 一次 IN 查询拿到全部角色的权限，替代逐角色循环查询
        List<Integer> permIds = roleService.queryRolePermissionIdsByRids(roleIds);
        if (CollectionUtils.isEmpty(permIds)) {
            return Collections.emptySet();
        }
        return new HashSet<>(permIds);
    }

    /**
     * 按 percode 查询权限行 ID。
     *
     * <p>注意：percode 在库中可能同时存在于菜单行与权限行，故返回的是集合而非单个 ID；
     * 只 select id 列以减少 I/O 与对象创建。
     *
     * @param percode 权限码
     * @return 匹配行的 id 集合，无匹配返回空集合（永不返回 null）
     */
    public Set<Integer> queryPermissionIdsByCode(String percode) {
        if (percode == null || percode.trim().isEmpty()) {
            return Collections.emptySet();
        }
        List<Permission> rows = permissionService.list(
                new QueryWrapper<Permission>().select("id").eq("percode", percode));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptySet();
        }
        return rows.stream().map(Permission::getId).filter(Objects::nonNull).collect(Collectors.toSet());
    }
}
