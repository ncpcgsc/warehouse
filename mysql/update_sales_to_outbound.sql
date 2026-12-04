-- ============================================
-- "销售" → "出库" 权限码迁移
-- 将现有 sys_permission.percode 中的 sales:*/salesback:*
-- 改为 outbound:*/outboundReturn:*，与后端 PERMISSIONED_ENTITIES 一致。
--
-- 不修改 sys_role_permission.pid 引用（pid 仍指向原 id 225-239）。
-- 已存在的菜单标题(title)和 href 不变（href 走 HREF_MAP 已映射）。
-- ============================================

UPDATE sys_permission SET percode = REPLACE(percode, 'salesback:', 'outboundReturn:')
  WHERE percode LIKE 'salesback:%';
UPDATE sys_permission SET percode = REPLACE(percode, 'sales:', 'outbound:')
  WHERE percode LIKE 'sales:%';

-- 验证：列出修改后的相关权限码
SELECT id, title, percode FROM sys_permission
  WHERE percode LIKE 'outbound%' OR percode LIKE 'sales%'
  ORDER BY id;