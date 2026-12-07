package com.sunlee.sys.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.entity.Role;
import com.sunlee.sys.mapper.RoleMapper;
import com.sunlee.sys.service.IRoleService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.sys.vo.RoleVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-01
 */
@Service
@Transactional
public class RoleServiceImpl extends ServiceImpl<RoleMapper, Role> implements IRoleService {

    /**
     * 删除角色时同时删除sys_user_role表和sys_role_permission表中的数据
     * @param id    角色id
     * @return
     */
    @Override
    public boolean removeById(Serializable id) {
        //根据角色ID删除sys_role_permission表中的数据
        this.getBaseMapper().deleteRolePermissionByRid(id);
        //根据角色ID删除sys_user_role表中的数据
        this.getBaseMapper().deleteUserRoleByRid(id);
        return super.removeById(id);
    }

    /**
     * 根据角色ID查询当前角色拥有的菜单ID和权限ID
     * @param roleId    角色id
     * @return
     */
    @Override
    public List<Integer> queryRolePermissionIdsByRid(Integer roleId) {
        return this.getBaseMapper().queryRolePermissionIdsByRid(roleId);
    }

    /**
     * 批量查询多个角色拥有的菜单ID和权限ID（一次 IN 查询，替代循环逐角色查询）
     * @param roleIds 角色id集合
     * @return
     */
    @Override
    public List<Integer> queryRolePermissionIdsByRids(List<Integer> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return java.util.Collections.emptyList();
        }
        return this.getBaseMapper().queryRolePermissionIdsByRids(roleIds);
    }

    /**
     * 保存角色和菜单权限之间的关系
     * @param rid
     * @param ids
     */
    @Override
    public void saveRolePermission(Integer rid, Integer[] ids) {
        RoleMapper roleMapper = this.getBaseMapper();
        //根据rid删除sys_role_permission
        roleMapper.deleteRolePermissionByRid(rid);
        if (ids!=null&&ids.length>0){
            // 2026-09-06 性能：原为 for 循环逐条 insert，授权 100 个菜单/权限 = 100 次往返。
            // 改为单条多值 INSERT，往返次数降为 1（同事务内语义等价：要么全成功要么全回滚）。
            roleMapper.saveRolePermissions(rid, ids);
        }
    }

    /**
     * 查询当前用户拥有的角色ID集合
     * @param id    角色id
     * @return
     */
    @Override
    public List<Integer> queryUserRoleIdsByUid(Integer id) {
        return getBaseMapper().queryUserRoleIdsByUid(id);
    }

    /**
     * 统计仍挂接某角色的用户数量（删除角色前的在用校验）
     * @param rid 角色ID
     * @return 用户数量
     */
    @Override
    public long countUserRoleByRid(Integer rid) {
        return getBaseMapper().countUserRoleByRid(rid);
    }

    /** v1.8.73 / P1-3：角色权限变更后撤销会话所需的关联用户集合 */
    @Override
    public List<Integer> queryUserIdsByRid(Integer rid) {
        return rid == null ? java.util.Collections.emptyList() : getBaseMapper().queryUserIdsByRid(rid);
    }

    /** A-01 第三批：角色列表条件下沉（原 RoleController.loadAllRole 逐行搬移，行为零改动）。 */
    @Override
    public IPage<Role> pageByCondition(long pageNo, long limit, RoleVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 包级纯函数：name/remark 模糊 + available 等值 + createtime 闭区间 + 创建时间倒序。 */
    static QueryWrapper<Role> buildCondition(RoleVo vo) {
        QueryWrapper<Role> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.like(StringUtils.isNotBlank(vo.getName()), "name", vo.getName());
            qw.like(StringUtils.isNotBlank(vo.getRemark()), "remark", vo.getRemark());
            qw.eq(vo.getAvailable() != null, "available", vo.getAvailable());
            qw.ge(vo.getStartTime() != null, "createtime", vo.getStartTime());
            qw.le(vo.getEndTime() != null, "createtime", vo.getEndTime());
        }
        qw.orderByDesc("createtime");
        return qw;
    }
}
