-- 备份/恢复数据菜单与权限（v1.8.23 起仅超级管理员 type=0 可用）
-- href 直接用新路由 /system/data-recovery（LoginController 的 HREF_MAP 对未命中的 href 原样返回）
-- v1.8.23：菜单改名「备份/恢复数据」，新增 287/288/289 按钮级权限码
--          （excel:export 备份数据 / excel:import 导入数据 / excel:verify 高危操作二次验证）。
-- v1.8.24：页面内新增「清空数据」，新增 290 purge:view / 291 purge:execute
--          （查看数据库配置 / 执行清空，均仅超级管理员）。
--          本菜单整棵子树不授任何角色 —— 超管登录时自动获得全部菜单与 *:*，
--          系统管理员角色(rid=8)的既有授权已由 update_v1823_excel_backup_import.sql 撤回。
INSERT IGNORE INTO sys_permission (id,pid,type,title,percode,icon,href,target,open,ordernum,available) VALUES
(200,5,'menu','备份/恢复数据',NULL,'FolderOpened','/system/data-recovery','',0,24,1),
(201,200,'permission','查看备份列表','backup:view','',NULL,NULL,0,1,1),
(202,200,'permission','恢复数据','backup:restore','',NULL,NULL,0,2,1),
(287,200,'permission','备份数据','excel:export','',NULL,NULL,0,3,1),
(288,200,'permission','导入数据','excel:import','',NULL,NULL,0,4,1),
(289,200,'permission','高危操作二次验证','excel:verify','',NULL,NULL,0,5,1),
(290,200,'permission','查看数据库配置','purge:view','',NULL,NULL,0,6,1),
(291,200,'permission','清空数据','purge:execute','',NULL,NULL,0,7,1);

-- 不授予任何角色（含系统管理员 rid=8）：仅超级管理员可用。
-- 历史说明：v1.8.22 及以前曾授 (8,200),(8,201),(8,202)，v1.8.23 收归超管时全撤。
