package com.sunlee.sys.service;

import com.sunlee.sys.entity.Role;
import com.sunlee.sys.vo.RoleVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-01
 */
public interface IRoleService extends IService<Role> {

    /** A-01 第三批：角色分页列表（name/remark 模糊、available 等值、createtime 闭区间）。 */
    IPage<Role> pageByCondition(long pageNo, long limit, RoleVo vo);

    /**
     * 根据角色ID查询当前角色拥有的菜单ID和权限ID
     * @param roleId
     * @return
     */
    List<Integer> queryRolePermissionIdsByRid(Integer roleId);

    /**
     * 批量查询多个角色拥有的菜单ID和权限ID（一次 IN 查询，替代循环逐角色查询）
     * @param roleIds 角色ID集合
     * @return 去重后的菜单/权限ID列表
     */
    List<Integer> queryRolePermissionIdsByRids(List<Integer> roleIds);

    /**
     * 保存角色和菜单权限之间的关系
     * @param rid
     * @param ids
     */
    void saveRolePermission(Integer rid, Integer[] ids);

    /**
     * 查询当前用户拥有的角色ID集合
     * @param id
     * @return
     */
    List<Integer> queryUserRoleIdsByUid(Integer id);

    /**
     * 统计仍挂接某角色的用户数量（删除角色前的在用校验）
     * @param rid 角色ID
     * @return 用户数量
     */
    long countUserRoleByRid(Integer rid);

    /**
     * v1.8.73 / P1-3：挂接某角色的用户 ID 集合（角色权限变更后据此撤销会话）。
     */
    List<Integer> queryUserIdsByRid(Integer rid);
}
