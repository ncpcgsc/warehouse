-- =====================================================================
-- v1.8.23 Excel 数据备份 / 覆盖导入 + 「备份/恢复数据」收归超级管理员
-- 对应代码改动：
--   后端：新增 DataExcelController（/sys/excel/export|import|verify，仅超管）、
--         DataExcelService（导出 xlsx / 覆盖导入 / 导入前 SQL 快照 / 净额重算）、
--         PasswordVerifyService（高危操作前再次输入登录密码的二次验证）、
--         ExcelDataSchema（sheet↔表↔列集中配置）；
--         SaTokenConfigure 三处登记：PERMISSIONED_ENTITIES + "excel"、
--         ENTITY_BY_PREFIX "/sys/excel"→"excel"、
--         SPECIAL_ACTIONS excel: export→export / import→import / verify→verify；
--         DataBackupController#isAdmin → isSuperAdmin（SQL 恢复同步收紧为仅超管）。
--   前端：数据恢复页改造为「备份/恢复数据」——新增「备份数据」「导入数据」按钮，
--         三个高危操作（备份/导入/恢复）使用前均须再次输入登录密码。
--
-- 【为什么必须跑（不只换 jar）】
--   ① 权限模型变更：菜单 200 及其子权限(201/202/287/288) 原授给系统管理员角色
--      rid=8，本版收归超级管理员专属 → 必须撤回角色授权，否则角色 8 仍可见可操作；
--   ② 新增按钮级权限码 287/288 与二次验证码 289；
--   ③ /sys/excel/** 挂 /sys 前缀下，seg[1]="sys" 不在白名单，不登记 ENTITY_BY_PREFIX
--      就会整条 fail-open（违背项目 RBAC 纪律）。
--
-- 【本脚本明确不做的事（数据安全红线）】
--   ✗ 不创建/修改任何业务表结构（本功能零 schema 变更）
--   ✗ 不动任何出入库单据、库存、结存、流水、快照数据
--   ✗ 不删除任何权限行（只撤回角色授权与改标题，权限码保留备查）
--
-- 【执行前必须备份】
--   mariadb-dump -uroot -p123456 --single-transaction warehouse \
--     sys_permission sys_role_permission > pre_v1823_perms.sql
--
-- 【执行】
--   mariadb -uroot -p123456 warehouse < update_v1823_excel_backup_import.sql
--   幂等：所有语句可安全重复执行（UPDATE 按 id+pid+href 定位，INSERT 均为 IGNORE，
--         DELETE 按 rid+pid 精确删除）。
-- =====================================================================

-- 1. 菜单 200 原位改名：数据恢复 → 备份/恢复数据（菜单位置/icon/href 均不变）
UPDATE `sys_permission`
SET title = '备份/恢复数据'
WHERE id = 200 AND pid = 5 AND href = '/system/data-recovery';

-- 2. 新增三个权限码（挂菜单 200 下）
--    287 excel:export  → 「备份数据」按钮
--    288 excel:import  → 「导入数据」按钮
--    289 excel:verify  → 高危操作前「再次输入登录密码」二次验证接口
INSERT IGNORE INTO `sys_permission`
  (id, pid, type, title, percode, icon, href, target, open, ordernum, available)
VALUES
  (287, 200, 'permission', '备份数据', 'excel:export', '', NULL, NULL, 0, 3, 1),
  (288, 200, 'permission', '导入数据', 'excel:import', '', NULL, NULL, 0, 4, 1),
  (289, 200, 'permission', '高危操作二次验证', 'excel:verify', '', NULL, NULL, 0, 5, 1);

-- 3. 收归超级管理员：撤回系统管理员角色(rid=8)对菜单 200 整棵子树的授权。
--    超管 type=0 登录时自动获得全部菜单 + *:*，不受影响；
--    角色 8 将不再看到「备份/恢复数据」菜单，其接口调用也会被 isSuperAdmin 拒绝。
DELETE FROM `sys_role_permission`
WHERE rid = 8 AND pid IN (200, 201, 202, 287, 288, 289);

-- =====================================================================
-- 4. 自检（期望值）：
--    menu200_renamed  = 1
--    perm287/288/289  = 各 1
--    grant_r8         = 0（角色 8 授权已全撤）
--    grant_other      = 0（其它角色本就未授权，保持不变）
--    dup_percode      = 0（无重复权限码）
-- =====================================================================
SELECT
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=200 AND title='备份/恢复数据'
     AND href='/system/data-recovery' AND available=1)                    AS menu200_renamed,
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=287 AND percode='excel:export') AS perm287,
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=288 AND percode='excel:import') AS perm288,
  (SELECT COUNT(*) FROM `sys_permission` WHERE id=289 AND percode='excel:verify') AS perm289,
  (SELECT COUNT(*) FROM `sys_role_permission` WHERE pid IN (200,201,202,287,288,289) AND rid=8)  AS grant_r8,
  (SELECT COUNT(*) FROM `sys_role_permission` WHERE pid IN (200,201,202,287,288,289) AND rid<>8) AS grant_other,
  (SELECT COUNT(*) FROM (SELECT percode FROM `sys_permission`
     WHERE percode LIKE 'excel:%' GROUP BY percode HAVING COUNT(*)>1) t)  AS dup_percode;
