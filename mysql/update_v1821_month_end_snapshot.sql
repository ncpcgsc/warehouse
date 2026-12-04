-- =====================================================================
-- v1.8.21 「月度盘存」菜单原位改造为「月末库存快照」管理页
-- 对应代码改动：
--   后端：InventorySnapshotController 新增 loadMonths / deleteSnapshot，
--         loadAll 扩展 month+keyword 参数（向后兼容）；
--         SaTokenConfigure SPECIAL_ACTIONS 补 delete→delete。
--   前端：新增 /business/month-end-snapshot 管理页（月份筛选/搜索/明细/
--         删除/生成/导出）；下线旧 /business/inventory-snapshot 页面与路由。
--
-- 【为什么必须跑】
--   v1.8.6 已删除月度盘存前端路由与后端模块，但现场库 sys_permission 仍残留
--   菜单 275（href=/business/monthly-stocktake）与权限码 276~280
--   （update_v186_remove_monthly_stocktake.sql 未在现场执行）→ 点菜单即 404。
--   本脚本不删菜单 275，而是原位改造为「月末库存快照」入口，用户已熟悉的
--   菜单位置（盘点与盘存 → 第二项）保持不变。
--
-- 【本脚本明确不做的事（数据安全红线）】
--   ✗ 不动 bus_inventory_snapshot 的任何数据行（历史月末留档，删除只能
--     由授权用户在页面按快照日期逐个执行并二次确认）
--   ✗ 不动 bus_monthly_stocktake(_item)（v1.8.6 起历史留档）
--   ✗ 不修改任何出入库单据、库存、结存、流水
--
-- 【执行前必须备份】
--   mariadb-dump -uroot -p123456 --single-transaction warehouse \
--     sys_permission sys_role_permission > pre_v1821_perms.sql
--
-- 【执行】
--   mariadb -uroot -p123456 warehouse < update_v1821_month_end_snapshot.sql
--   幂等：所有语句可安全重复执行。
-- =====================================================================

-- 1. 菜单 275 原位改造：月度盘存 → 月末库存快照
--    角色 9/10 对 275 的既有授权行保持有效，菜单位置（ordernum=2）不变。
UPDATE `sys_permission`
SET title   = '月末库存快照',
    percode = 'inventorySnapshot:view',
    icon    = 'Camera',
    href    = '/business/month-end-snapshot',
    ordernum = 2,
    available = 1
WHERE id = 275 AND pid = 260;

-- 2. 兜底清理 monthlyStocktake:* 旧权限码（v1.8.6 遗留，模块已不存在）
--    先删授权再删权限行（sys_role_permission.pid 有外键）。
DELETE rp FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE p.percode LIKE 'monthlyStocktake%';
DELETE FROM `sys_permission` WHERE percode LIKE 'monthlyStocktake%';

-- 3. 新增删除权限码 286（仅授角色 9，与「生成库存快照」283 同口径）
INSERT IGNORE INTO `sys_permission`
  (id, pid, type, title, percode, icon, href, target, open, ordernum, available)
VALUES
  (286, 260, 'permission', '删除库存快照', 'inventorySnapshot:delete', '', NULL, NULL, 0, 5, 1);
INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES (9, 286);

-- 4. 保证持有原「月度盘存」菜单的角色（9/10）能继续看到改造后的菜单
--    （两者均已持有 inventorySnapshot:view=285，路由守卫可通过）
INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES (9, 275), (10, 275);

-- 5. 旧「库存快照」菜单 282 下线（合二为一：功能并入新管理页，
--    其权限码 283~285 保留——新页面的生成/导出/查看仍使用这三个码）
UPDATE `sys_permission` SET available = 0
WHERE id = 282 AND percode = 'inventorySnapshot:view';

-- =====================================================================
-- 6. 自检（期望值）：
--    menu275_new      = 1（月末库存快照）
--    left_monthly     = 0（monthlyStocktake:* 全清）
--    perm286          = 1；grant286_r9 = 1；grant286_other = 0
--    menu282_off      = 1（旧菜单已置 available=0）
--    snapshot_rows > 0（快照数据未动）
-- =====================================================================
SELECT
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=275 AND percode='inventorySnapshot:view'
     AND href='/business/month-end-snapshot' AND available=1)                 AS menu275_new,
  (SELECT COUNT(*) FROM `sys_permission` WHERE percode LIKE 'monthlyStocktake%') AS left_monthly,
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=286 AND percode='inventorySnapshot:delete') AS perm286,
  (SELECT COUNT(*) FROM `sys_role_permission` WHERE pid=286 AND rid=9)        AS grant286_r9,
  (SELECT COUNT(*) FROM `sys_role_permission` WHERE pid=286 AND rid<>9)       AS grant286_other,
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=282 AND available=0)        AS menu282_off,
  (SELECT COUNT(*) FROM `bus_inventory_snapshot`)                             AS snapshot_rows;
