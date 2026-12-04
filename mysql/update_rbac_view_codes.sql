-- ============================================================
-- v1.4.6 增量迁移：补齐 transfer:view / stocktaking:view 的「permission 类型」权限行
-- 幂等，可重复执行；全新安装亦已并入 mysql/init_migrations.sql（5.4/5.5 段）。
-- ============================================================
-- 【问题】
--   sys_permission 中 transfer:view(id=251) 与 stocktaking:view(id=261) 只以 type='menu'
--   存在，没有对应的 type='permission' 行。而登录时组装会话权限集合的
--   LoginController#loadPermissions 只收集 type='permission' 的行 →
--   这两个权限码永远进不了 permissions 列表，导致：
--     · 前端路由守卫 ROUTE_PERMISSION（/business/transfer→transfer:view、
--       /business/stocktaking→stocktaking:view）恒判"权限不足"，非超管点击菜单即被弹回首页；
--     · 后端接口级 RBAC 恒判"权限不足"（v1.4.6 已将这两个实体纳入白名单）。
--   即：调拨/盘点模块对除超管外的所有角色完全不可用，与
--   update_transfer_stocktaking.sql 中"库管员全量、部门领料员可发起/查看"的授权意图相悖。
--
-- 【修复】为两个权限码各补一行 permission 类型记录，并授予库管员(rid=9)与部门领料员(rid=10)。
--   纯增量：不修改/不删除任何既有行；菜单行(251/261)保持原样用于左侧菜单渲染。
--   ID 取 256 / 268（分属调拨 250 段、盘点 260 段内的空号，避开 200-217/229-247 已占用段）。
-- ============================================================

INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(256, 250, 'permission', '查看调拨', 'transfer:view',    '', NULL, NULL, 0, 6, 1),
(268, 260, 'permission', '查看盘点', 'stocktaking:view', '', NULL, NULL, 0, 8, 1);

-- 授权：库管员(9) 与 部门领料员(10) 均可查看调拨/盘点（与既有菜单授权语义一致）
INSERT IGNORE INTO `sys_role_permission` (`rid`,`pid`) VALUES
(9,256),(10,256),
(9,268),(10,268);

-- ============================================================
-- 验证
-- ============================================================
SELECT id, pid, type, title, percode FROM sys_permission WHERE id IN (256,268) ORDER BY id;

SELECT srp.rid, r.name, p.percode
FROM sys_role_permission srp
JOIN sys_role r ON r.id = srp.rid
JOIN sys_permission p ON p.id = srp.pid
WHERE srp.pid IN (256,268)
ORDER BY srp.rid, p.percode;
