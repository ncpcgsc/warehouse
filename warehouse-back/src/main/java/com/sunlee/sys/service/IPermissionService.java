package com.sunlee.sys.service;

import com.sunlee.sys.entity.Permission;
import com.sunlee.sys.vo.PermissionVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-01-20
 */
public interface IPermissionService extends IService<Permission> {

    /**
     * A-01 第三批：菜单分页列表（type=menu、id/pid 自身或子节点、title 模糊、ordernum 升序）。
     * <p>与 {@link #pagePermissions} 共用 PermissionVo 但条件不同，故分成两个入口，
     * 禁止用 VO 里的 type 字段做分支（两个端点都强制覆盖 type 常量）。
     */
    IPage<Permission> pageMenus(long pageNo, long limit, PermissionVo vo);

    /** A-01 第三批：权限分页列表（type=permission、title/percode 模糊、pid 等值）。 */
    IPage<Permission> pagePermissions(long pageNo, long limit, PermissionVo vo);

    /**
     * A-01 第三批：当前用户可见菜单（type=menu + available + ordernum 升序；
     * 普通用户再按角色权限 ID 集合收窄）。空 ID 集合返回空列表，不发起 DB 查询。
     * <p>登录态判定（谁超管、取哪些角色 ID）仍由 Controller 负责，Service 只持有查询条件。
     */
    List<Permission> listUserMenus(boolean superUser, Collection<Integer> permissionIds);

    /** A-01 第三批：按权限 ID 集合取可用的权限码列表（非 null 的 percode）。 */
    List<String> listPermissionCodes(Collection<Integer> permissionIds);
}
