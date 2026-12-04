-- =====================================================================
-- v1.8.29：商品分类模块纳入 RBAC（修复越权）
--
-- 背景（2026-10-14 实测）：
--   `category` 此前完全不在 SaTokenConfigure.PERMISSIONED_ENTITIES 白名单中，
--   于是 /category/** 五个接口（loadAllCategory / addCategory / updateCategory /
--   deleteCategory / loadAllCategoryForSelect）对【任意已登录用户】放行。
--   实测证据：qa_keeper1（rid=9 库管员，连 goods:view 都没有）调
--   updateCategory 返回 {"code":200,"msg":"修改成功"}。
--
--   同时 sys_permission 里从未存在 category:* 权限码，前端
--   ROUTE_PERMISSION 也没有 /business/category 条目 —— 前后端双重失守。
--
-- 本脚本做三件事：
--   ① 补 category:view / create / update / delete 四个权限码（type='permission'）
--   ② 按 goods 的既有授权模式授权（rid 1/4/8/11 可读；rid 1/4/8 可写；
--      rid 11「QA主数据只读」只给 view，与 goods 口径一致）
--   ③ 清理 cache 模块的孤儿权限码（pid=122 的父菜单已不存在）
--
-- 幂等：权限码用 INSERT ... ON DUPLICATE KEY UPDATE；授权用 INSERT IGNORE。
-- MariaDB 不支持 ADD COLUMN IF NOT EXISTS，本脚本无 DDL，无需 PREPARE。
-- =====================================================================

-- ① 分类权限码（挂在「商品管理」pid=9 下，与 goods:* 同级，不新增顶层菜单）
INSERT INTO `sys_permission`
  (id, pid, type, title, percode, icon, href, target, open, ordernum, available)
VALUES
  (292, 9, 'permission', '分类查询', 'category:view',   '', NULL, NULL, 0, 87, 1),
  (293, 9, 'permission', '分类添加', 'category:create', '', NULL, NULL, 0, 88, 1),
  (294, 9, 'permission', '分类修改', 'category:update', '', NULL, NULL, 0, 89, 1),
  (295, 9, 'permission', '分类删除', 'category:delete', '', NULL, NULL, 0, 90, 1)
ON DUPLICATE KEY UPDATE
  pid = VALUES(pid), type = VALUES(type), title = VALUES(title),
  percode = VALUES(percode), ordernum = VALUES(ordernum), available = 1;

-- ② 授权：读给 1/4/8/11（与 goods:view 的既有角色集合完全一致）
INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES
  (1, 292), (4, 292), (8, 292), (11, 292);
-- 写给 1/4/8（rid 11 是只读角色，与 goods:create/update/delete 口径一致）
INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES
  (1, 293), (4, 293), (8, 293),
  (1, 294), (4, 294), (8, 294),
  (1, 295), (4, 295), (8, 295);

-- ③ 清理 cache 模块孤儿权限码：其父菜单节点（原 id=122）已被此前的迁移删除，
--    123/124 自此悬挂（pid 指向不存在的行）且从未授权给任何角色。
--    后端白名单仍含 cache、前端仍有 /system/cache 路由，但无菜单入口、
--    缓存池实测为空 —— 属「删了一半」的残留，本版一并清掉。
--
--    ★ 影响评估（以迁移前全库快照 backup/qa_pre_v1824.sql 复核，非推断）：
--      sys_role_permission 共 236 条，其中**没有任何一条**指向 pid 123/124
--      ⇒ 删除这两个权限码对**所有角色零影响**（此前无从获得、此后亦无从获得）；
--      admin 依赖通配 `*:*` 短路放行，页面与接口仍可访问。
--      ⚠ 同时须注意：后端 PERMISSIONED_ENTITIES 仍含 cache、前端 /system/cache 仍映射
--      cache:view，而权限码已不存在 ⇒ 这两个端点对非超管为 **deny-by-default（403）**，
--      与此前「无授权」的实际效果一致，方向是 fail-closed（安全侧）而非 fail-open。
--      若要整模块下线，须**三处同改**（前端路由 + 后端白名单 + CacheController），
--      属产品决策，本轮不做，已记入安装说明「待确认事项」。
DELETE rp FROM `sys_role_permission` rp
  JOIN `sys_permission` p ON p.id = rp.pid
  WHERE p.percode LIKE 'cache:%';
DELETE FROM `sys_permission` WHERE percode LIKE 'cache:%';

-- ④ 自检（只读，可重复执行）：三项均应命中，否则说明脚本未生效
SELECT '① 分类权限码' AS chk, id, percode, available
  FROM `sys_permission` WHERE percode LIKE 'category:%' ORDER BY id;
SELECT '② 分类授权' AS chk, rid, pid
  FROM `sys_role_permission` WHERE pid BETWEEN 292 AND 295 ORDER BY pid, rid;
SELECT '③ cache 孤儿残留（应为 0 行）' AS chk, id, percode
  FROM `sys_permission` WHERE percode LIKE 'cache:%';
