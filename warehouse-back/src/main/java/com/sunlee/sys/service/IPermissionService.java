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

    /**
     * v1.8.75 / P2-4：下一个可用排序码（当前最大值 +1，无数据或列为 NULL 时为 1）。
     *
     * <p>原 {@code MenuController#loadMenuMaxOrderNum} 与
     * {@code PermissionController#loadPermissionMaxOrderNum} 各自拼
     * {@code orderByDesc("ordernum") + page(1,1)} 并做 NULL 兜底，两处实现完全同构；
     * 现统一由本方法持有查询条件，Controller 只保留异常兜底（与
     * {@code IDeptService#nextOrderNum} 同一范式）。
     */
    Integer nextOrderNum();

    /**
     * v1.8.75 / P2-2：是否存在子节点（删除守卫与「是否有子节点」提示共用同一判定）。
     *
     * <p>原 {@code MenuController} / {@code PermissionController} 各自拼了两处同构查询：
     * 两个提示端点用 {@code eq("pid", id) + list().size() > 0}，两个删除守卫用
     * {@code count(childQw) > 0}，共四处。现统一由本方法持有查询条件，Controller 只做委托
     * （与 {@code IDeptService#hasChildren} 同一范式）。
     *
     * <p>统一后一律用 {@code count} 而非 {@code list().size()}：语义等价，但不把子节点全量行
     * 载入内存。id 为 null 时返回 false（原 {@code eq("pid", null)} 在 SQL 中恒不命中，行为一致）。
     */
    boolean hasChildren(Integer permissionId);
}
