-- =====================================================================
-- v1.4.7 批量导入 / 撤销退库 独立权限码
-- =====================================================================
-- 【背景】接口级 RBAC 由 SaTokenConfigure#deriveRequiredPercode 从 URL 推导
-- `<entity>:<action>`。推导器的通用关键词只认 CRUD（save|add→create、
-- update|edit→update、delete→delete 等），其余一律 fallback 成 view。
-- 由此产生两类真实缺陷：
--
--   bug#3 批量导入接口 fallback 到 view（越权写入）
--         /goods/importGoods、/provider/importProvider、/inport/importInport、
--         /outbound/importOutbound 的路径里不含任何 CRUD 关键词，
--         全部被推导为 `<entity>:view` —— 只要"能看"就能批量写库。
--         一次性可导入成千上万条主数据，破坏面远大于单个新增接口。
--
--   bug#4 撤销退库 fallback 到 view（越权扣库存）
--         /outboundReturn/cancelOutboundReturn 同样 fallback 到 view。
--         而"退库"是加库存、"撤销退库"是扣库存，两者方向相反却共用同一个
--         `outboundReturn:view` 权限点，最小权限原则完全失效。
--
-- 【本脚本动作】新增 5 个独立权限码，并把它们按"修复前的实际放行范围"平移授权。
--
-- 【授权策略 —— 为什么按 :view 持有者平移】
--   修复前：4 个导入接口的实际门槛是 `<entity>:view`；撤销退库因白名单大小写死项
--   (见 update_v147_*.sql 说明与 SaTokenConfigure 注释) 处于完全放行状态。
--   因此把新码授予各自 `:view` 的现有持有者，可保证**既有可用范围零变化**
--   （不会出现"升级后原本能用的人突然 403"），同时权限点独立出来，
--   管理员此后可以在角色管理界面按需单独收回，而不是只能连"查看"一起给。
--
-- 【幂等】INSERT IGNORE + 复合主键 (rid,pid) 天然去重，可重复执行。
--
-- 【执行时机】老库升级必须执行；全新安装由 mysql/init_migrations.sql 内置。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 新增权限码（ID 段 270+，避开 200-217 / 229-240 / 250-268 已占用段）
-- ---------------------------------------------------------------------
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(270, 1, 'permission', '批量导入商品',   'goods:import',          '', NULL, NULL, 0, 90, 1),
(271, 1, 'permission', '批量导入供应商', 'provider:import',       '', NULL, NULL, 0, 91, 1),
(272, 1, 'permission', '批量导入入库',   'inport:import',         '', NULL, NULL, 0, 92, 1),
(273, 1, 'permission', '批量导入出库',   'outbound:import',       '', NULL, NULL, 0, 93, 1),
(274, 1, 'permission', '撤销退库',       'outboundReturn:cancel', '', NULL, NULL, 0, 94, 1);

-- ---------------------------------------------------------------------
-- 2. 按既有 :view 持有者平移授权
-- ---------------------------------------------------------------------
-- 写法说明：必须以 sys_role_permission 为驱动表（它持有 rid），
-- 再 JOIN sys_permission 取 percode。sys_permission 本身没有 rid 列。
-- 同时用派生表包住目标表，规避"INSERT ... SELECT 自引用同一张表"的限制。

-- 2.1 goods:import ← 持有 goods:view 的角色
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p  ON p.id = rp.pid AND p.percode = 'goods:view'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'goods:import';

-- 2.2 provider:import ← 持有 provider:view 的角色
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p  ON p.id = rp.pid AND p.percode = 'provider:view'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'provider:import';

-- 2.3 inport:import ← 持有 inport:view 的角色
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p  ON p.id = rp.pid AND p.percode = 'inport:view'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'inport:import';

-- 2.4 outbound:import ← 持有 outbound:view 的角色
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p  ON p.id = rp.pid AND p.percode = 'outbound:view'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'outbound:import';

-- 2.5 outboundReturn:cancel ← 持有 outboundReturn:view 的角色
--     注意：白名单大小写死项修复后 /outboundReturn/** 才真正受 RBAC 保护，
--     届时仅有 outboundReturn:view 的角色才能访问该模块（修复前是"人人可访问"）。
--     这是有意的行为收紧：授权矩阵显示退库**写**权限在设计上只授予系统管理员(rid=8)。
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p  ON p.id = rp.pid AND p.percode = 'outboundReturn:view'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'outboundReturn:cancel';

-- ---------------------------------------------------------------------
-- 2.6 退库模块启用 RBAC 的配套授权（关键：避免"菜单可见但页面打不开"）
-- ---------------------------------------------------------------------
-- 背景：/outboundReturn/** 此前因白名单大小写死项而完全放行，本次修复后才真正受
-- RBAC 保护。而"退库管理"菜单(id=13，percode 为 NULL)在设计上授予了
-- 超级管理员(rid=1) 与 基础数据管理员(rid=4)，这两个角色却从未被授予
-- outboundReturn:view(235)。若不补齐，升级后他们点开退库页会因接口 403 而无法加载列表
-- —— 那就不是"关闭越权"，而是"破坏既有可用性"了。
--
-- 处置：凡持有该菜单的角色，补授 outboundReturn:view，与"菜单可见即可查看"的既有
-- 配置意图对齐。
--
-- 边界说明：新增/修改/删除/撤销退库等**写权限不在此补齐范围内**。授权矩阵显示这些码
-- 在设计上只授予系统管理员(rid=8)，本次修复只是让这一设计意图真正生效；
-- 若业务上确实需要给别的角色开放写权限，请在"系统管理 → 角色管理"中按需勾选，
-- 而不是靠"接口裸奔"来实现。
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, pview.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp          -- 持有"退库管理"菜单的角色
CROSS JOIN `sys_permission` pview
WHERE rp.pid = 13 AND pview.percode = 'outboundReturn:view';

-- ---------------------------------------------------------------------
-- 3. 结果自检
-- ---------------------------------------------------------------------
-- 3.1 新增权限码的授权情况
SELECT p.id, p.title, p.percode, GROUP_CONCAT(r.name ORDER BY r.id) AS granted_roles
FROM `sys_permission` p
LEFT JOIN `sys_role_permission` rp ON rp.pid = p.id
LEFT JOIN `sys_role` r            ON r.id  = rp.rid
WHERE p.id BETWEEN 270 AND 274
GROUP BY p.id, p.title, p.percode
ORDER BY p.id;

-- 3.2 退库模块启用 RBAC 后的授权现状（确认角色 1/4 已补上 view）
SELECT p.id, p.title, p.percode, GROUP_CONCAT(r.name ORDER BY r.id) AS granted_roles
FROM `sys_permission` p
LEFT JOIN `sys_role_permission` rp ON rp.pid = p.id
LEFT JOIN `sys_role` r            ON r.id  = rp.rid
WHERE p.percode LIKE 'outboundReturn%'
GROUP BY p.id, p.title, p.percode
ORDER BY p.id;
