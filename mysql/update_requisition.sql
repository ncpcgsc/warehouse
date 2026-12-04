-- ============================================================
-- 出库申请单（领料部门自助申请 → 库管员待办确认出库）
-- 在 warehouse.sql 主数据导入后执行
-- ============================================================

-- 1. 用户绑定所属领用部门（bus_customer.id）
ALTER TABLE `sys_user` ADD COLUMN IF NOT EXISTS `customerid` int DEFAULT NULL AFTER `deptid`;
ALTER TABLE `sys_user` ADD INDEX IF NOT EXISTS `idx_user_customerid` (`customerid`);

-- 2. 出库申请单主表
CREATE TABLE IF NOT EXISTS `bus_requisition` (
    `id`           int NOT NULL AUTO_INCREMENT,
    `customerid`   int DEFAULT NULL COMMENT '领用部门(bus_customer.id)',
    `applyuser`    varchar(50) DEFAULT NULL COMMENT '申请人',
    `applytime`    datetime DEFAULT NULL COMMENT '申请时间',
    `status`       int NOT NULL DEFAULT 0 COMMENT '0待确认 1已出库 2已驳回',
    `operateperson` varchar(50) DEFAULT NULL COMMENT '确认/驳回人(库管员)',
    `confirmtime`  datetime DEFAULT NULL COMMENT '确认/驳回时间',
    `rejectreason` varchar(255) DEFAULT NULL COMMENT '驳回原因',
    `remark`       varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_req_customerid` (`customerid`),
    INDEX `idx_req_status` (`status`),
    INDEX `idx_req_applytime` (`applytime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 3. 出库申请单明细
CREATE TABLE IF NOT EXISTS `bus_requisition_item` (
    `id`            int NOT NULL AUTO_INCREMENT,
    `requisitionid` int DEFAULT NULL,
    `goodsid`       int DEFAULT NULL,
    `number`        int DEFAULT NULL,
    `saleprice`     double DEFAULT NULL COMMENT '出库价(默认取成本价)',
    `remark`        varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_reqitem_rid` (`requisitionid`),
    INDEX `idx_reqitem_gid` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 4. 角色：库管员(确认/驳回)、部门领料员(提交申请)
INSERT IGNORE INTO `sys_role` (`id`, `name`, `remark`, `available`, `createtime`) VALUES
(9, '库管员', '确认/驳回各部门出库申请单并生成出库', 1, NOW()),
(10, '部门领料员', '各部门自行提交出库申请单', 1, NOW());

-- 5. 菜单与权限（href 直接使用新路由，MenuController 对未命中 HREF_MAP 的 href 原样返回）
-- 父菜单：出库申请 (pid=1 顶层)
INSERT IGNORE INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(210, 1,  'menu',      '出库申请', NULL,               'Tickets', '', '', 0, 21, 1),
(211, 210,'menu',      '我的申请', 'requisition:apply',   'EditPen', '/business/requisition/apply', '', 0, 1, 1),
(212, 210,'menu',      '待办确认', 'requisition:confirm', 'Bell',    '/business/requisition/todo',   '', 0, 2, 1),
(213, 210,'permission','提交申请', 'requisition:apply',   '', NULL, NULL, 0, 3, 1),
(214, 210,'permission','确认出库', 'requisition:confirm', '', NULL, NULL, 0, 4, 1),
(215, 210,'permission','驳回申请', 'requisition:reject',  '', NULL, NULL, 0, 5, 1),
(216, 210,'permission','查看申请', 'requisition:view',    '', NULL, NULL, 0, 6, 1),
(217, 210,'permission','删除申请', 'requisition:delete',  '', NULL, NULL, 0, 7, 1);

-- 6. 角色权限分配
-- 库管员：可见出库申请菜单 + 我的申请/待办确认 + 全部操作权限
INSERT IGNORE INTO `sys_role_permission` (`rid`,`pid`) VALUES
(9, 210),(9, 211),(9, 212),(9, 213),(9, 214),(9, 215),(9, 216),(9, 217);
-- 部门领料员：可见出库申请菜单 + 我的申请 + 提交/查看/删除
INSERT IGNORE INTO `sys_role_permission` (`rid`,`pid`) VALUES
(10, 210),(10, 211),(10, 213),(10, 216),(10, 217);
