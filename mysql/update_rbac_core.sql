-- ============================================
-- 核心业务接口 RBAC 权限码迁移
-- 将入库/出库/退货/退库/报表纳入权限控制
-- 
-- 执行条件：系统管理员角色(rid=8)会自动获得所有权限；
-- 超级管理员(type=0)已有 *:*，不受影响。
-- 其他角色如需操作这些业务，需手动在角色管理中分配。
-- ============================================

-- 入库 inport (采购入库)
INSERT IGNORE INTO sys_permission (id, pid, type, title, percode, available, ordernum) VALUES
(220, 1, 'permission', '入库查看',  'inport:view',        1, 1),
(221, 1, 'permission', '入库新增',  'inport:create',      1, 2),
(222, 1, 'permission', '入库修改',  'inport:update',      1, 3),
(223, 1, 'permission', '入库删除',  'inport:delete',      1, 4),
(224, 1, 'permission', '入库批量删除', 'inport:batchdelete', 1, 5);

-- 出库 outbound (部门领用)
INSERT IGNORE INTO sys_permission (id, pid, type, title, percode, available, ordernum) VALUES
(225, 1, 'permission', '出库查看',  'outbound:view',        1, 1),
(226, 1, 'permission', '出库新增',  'outbound:create',      1, 2),
(227, 1, 'permission', '出库修改',  'outbound:update',      1, 3),
(228, 1, 'permission', '出库删除',  'outbound:delete',      1, 4),
(229, 1, 'permission', '出库批量删除', 'outbound:batchdelete', 1, 5);

-- 退货 outport (退回供应商)
INSERT IGNORE INTO sys_permission (id, pid, type, title, percode, available, ordernum) VALUES
(230, 1, 'permission', '退货查看',  'outport:view',       1, 1),
(231, 1, 'permission', '退货新增',  'outport:create',     1, 2),
(232, 1, 'permission', '退货修改',  'outport:update',     1, 3),
(233, 1, 'permission', '退货删除',  'outport:delete',     1, 4),
(234, 1, 'permission', '退货批量删除', 'outport:batchdelete', 1, 5);

-- 退库 outboundReturn (部门退回库房)
INSERT IGNORE INTO sys_permission (id, pid, type, title, percode, available, ordernum) VALUES
(235, 1, 'permission', '退库查看',  'outboundReturn:view',       1, 1),
(236, 1, 'permission', '退库新增',  'outboundReturn:create',     1, 2),
(237, 1, 'permission', '退库修改',  'outboundReturn:update',     1, 3),
(238, 1, 'permission', '退库删除',  'outboundReturn:delete',     1, 4),
(239, 1, 'permission', '退库批量删除', 'outboundReturn:batchdelete', 1, 5);

-- 报表 report
INSERT IGNORE INTO sys_permission (id, pid, type, title, percode, available, ordernum) VALUES
(240, 1, 'permission', '报表查看',  'report:view',        1, 1);

-- 将以上权限全部授予系统管理员角色(rid=8)
INSERT IGNORE INTO sys_role_permission (rid, pid)
SELECT 8, id FROM sys_permission WHERE id BETWEEN 220 AND 240;

-- 注：如果其他角色（如普通用户、部门管理员）也需要操作这些业务，
-- 请在系统「角色管理」中手动分配对应权限码。
