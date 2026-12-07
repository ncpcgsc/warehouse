package com.sunlee.sys.mapper;

import com.sunlee.sys.entity.Role;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB Mapper 接口
 * </p>
 *
 * @author sunlee
 * @since 2026-03-01
 */
@Mapper
public interface RoleMapper extends BaseMapper<Role> {

    /**
     * 根据角色ID删除sys_role_permission表中的数据
     * @param id 角色的id
     */
    void deleteRolePermissionByRid(@Param("rid") Serializable id);

    /**
     * 根据角色ID删除sys_user_role表中的数据
     * @param id 角色的id
     */
    void deleteUserRoleByRid(@Param("rid") Serializable id);

    /**
     * 根据角色ID查询当前角色拥有的菜单ID和权限ID
     * @param roleId
     * @return
     */
    List<Integer> queryRolePermissionIdsByRid(@Param("roleId") Integer roleId);

    /**
     * 批量查询多个角色拥有的菜单ID和权限ID（一次 IN 查询替代循环逐个查询，消灭 N+1）
     * @param roleIds 角色ID集合（不可为空集合）
     * @return
     */
    List<Integer> queryRolePermissionIdsByRids(@Param("roleIds") List<Integer> roleIds);

    /**
     * 保存角色和菜单权限之间的关系
     * @param rid
     * @param pid
     */
    void saveRolePermission(@Param("rid") Integer rid,@Param("pid") Integer pid);

    /**
     * 批量保存角色和菜单/权限之间的关系（单条 {@code INSERT ... VALUES (),(),()} 替代逐条插入）。
     *
     * @param rid  角色ID
     * @param pids 菜单/权限ID数组（调用方须保证非空且无重复元素）
     */
    void saveRolePermissions(@Param("rid") Integer rid, @Param("pids") Integer[] pids);

    /**
     * 根据用户id删除用户角色中间表的数据
     * @param id
     */
    void deleteRoleUserByUid(@Param("id") Serializable id);

    /**
     * 查询当前用户拥有的角色ID集合
     * @param id
     * @return
     */
    List<Integer> queryUserRoleIdsByUid(@Param("id") Integer id);

    /**
     * 保存用户和角色的关系
     * @param uid 用户的ID
     * @param rid 用户拥有的角色的ID的数组
     */
    void insertUserRole(@Param("uid") Integer uid,@Param("rid") Integer rid);

    /**
     * 批量保存用户和角色的关系（单条 {@code INSERT ... VALUES (),(),()} 替代逐条插入）。
     *
     * @param uid  用户ID
     * @param rids 角色ID数组（调用方须保证非空且无重复元素）
     */
    void insertUserRoles(@Param("uid") Integer uid, @Param("rids") Integer[] rids);

    /**
     * 统计仍挂接某角色的用户数量（删除角色前的在用校验，
     * 防止误删导致这些用户被静默解除角色关联、批量失权）。
     */
    @Select("SELECT COUNT(*) FROM sys_user_role WHERE rid = #{rid}")
    long countUserRoleByRid(@Param("rid") Integer rid);

    /**
     * v1.8.73 / P1-3：查询挂接某角色的用户 ID 集合。
     * 角色权限变更后据此逐个撤销会话，避免权限快照最长驻留 24 小时。
     */
    @Select("SELECT uid FROM sys_user_role WHERE rid = #{rid}")
    List<Integer> queryUserIdsByRid(@Param("rid") Integer rid);
}
