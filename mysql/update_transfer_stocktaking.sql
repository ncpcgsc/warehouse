-- ============================================================
-- 调拨 / 盘点模块建表 + 菜单权限
-- 在 warehouse.sql 主数据导入、init_migrations.sql、update_requisition.sql
-- 之后执行（可重复执行，幂等）
--
-- 业务语义：
--   调拨（Transfer）：部门间备件真实移库，基于「部门结存(bus_stock)」零和转移。
--     调拨不改变公司总量 bus_goods.number（公司内部 custody 转移）；执行时按调出部门
--     bus_stock 实时余额做零和移库（余额不足整单回滚），并快照建单余额(bookstock)用于
--     识别「建单→执行期间」库存变动并冲销记录（对称盘点 bookNumber）。
--   盘点（Stocktaking）：账实核对流程。
--     新建盘点单 → 快照账面数量(bookNumber) → 录入实盘数量(realNumber)
--     → 提交 → 库管员审核：按盈亏差额(realNumber - bookNumber)原子调整
--     bus_goods.number，盈亏同时可追溯。
--
-- 执行方式：同 update_p0_money_decimal.sql
-- ============================================================

-- ============================================================
-- 一、库存调拨
-- ============================================================

-- 1. 调拨单主表
CREATE TABLE IF NOT EXISTS `bus_transfer` (
    `id`             int NOT NULL AUTO_INCREMENT,
    `fromcustomerid` int DEFAULT NULL COMMENT '调出部门(bus_customer.id)',
    `tocustomerid`   int DEFAULT NULL COMMENT '调入部门(bus_customer.id)',
    `applyuser`      varchar(50) DEFAULT NULL COMMENT '申请人',
    `applytime`      datetime DEFAULT NULL COMMENT '申请时间',
    `status`         int NOT NULL DEFAULT 0 COMMENT '0待审核 1已执行 2已驳回',
    `operateperson`  varchar(50) DEFAULT NULL COMMENT '审核人(库管员)',
    `confirmtime`    datetime DEFAULT NULL COMMENT '审核时间',
    `rejectreason`   varchar(255) DEFAULT NULL COMMENT '驳回原因',
    `remark`         varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_tr_from` (`fromcustomerid`),
    INDEX `idx_tr_to` (`tocustomerid`),
    INDEX `idx_tr_status` (`status`),
    INDEX `idx_tr_applytime` (`applytime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 2. 调拨单明细
CREATE TABLE IF NOT EXISTS `bus_transfer_item` (
    `id`         int NOT NULL AUTO_INCREMENT,
    `transferid` int DEFAULT NULL,
    `goodsid`    int DEFAULT NULL,
    `number`     int DEFAULT NULL,
    `bookstock`  int DEFAULT NULL COMMENT '建单时调出部门(bus_stock)结存余额快照，用于执行期识别期间库存变动并冲销记录（对称 bus_stocktaking_item.booknumber）',
    `remark`     varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_tritem_tid` (`transferid`),
    INDEX `idx_tritem_gid` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 幂等加列：MariaDB 不支持 ADD COLUMN IF NOT EXISTS，用 information_schema 判断（覆盖已存在旧表）
SET @exists_ti = (SELECT COUNT(*) FROM information_schema.COLUMNS
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_transfer_item' AND COLUMN_NAME = 'bookstock');
SET @sql_ti = IF(@exists_ti = 0,
    "ALTER TABLE bus_transfer_item ADD COLUMN bookstock int DEFAULT NULL COMMENT '建单时调出部门(bus_stock)结存余额快照，用于执行期识别期间库存变动并冲销记录（对称 bus_stocktaking_item.booknumber）'",
    'SELECT 1');
PREPARE stmt_ti FROM @sql_ti;
EXECUTE stmt_ti;
DEALLOCATE PREPARE stmt_ti;

-- ============================================================
-- 二、库存盘点
-- ============================================================

-- 3. 盘点单主表
CREATE TABLE IF NOT EXISTS `bus_stocktaking` (
    `id`            int NOT NULL AUTO_INCREMENT,
    `title`         varchar(100) DEFAULT NULL COMMENT '盘点名称',
    `stockuser`     varchar(50) DEFAULT NULL COMMENT '盘点人',
    `stocktime`     datetime DEFAULT NULL COMMENT '盘点时间',
    `status`        int NOT NULL DEFAULT 0 COMMENT '0草稿 1待审核 2已审核(已调账) 3已作废',
    `operateperson` varchar(50) DEFAULT NULL COMMENT '审核/作废人(库管员)',
    `confirmtime`   datetime DEFAULT NULL COMMENT '审核/作废时间',
    `remark`        varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_st_status` (`status`),
    INDEX `idx_st_stocktime` (`stocktime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 4. 盘点单明细（bookNumber 为建单时账面快照，防止审核前库存变动导致差额失真）
CREATE TABLE IF NOT EXISTS `bus_stocktaking_item` (
    `id`            int NOT NULL AUTO_INCREMENT,
    `stocktakingid` int DEFAULT NULL,
    `goodsid`       int DEFAULT NULL,
    `productcode`   varchar(255) DEFAULT NULL COMMENT '商品编码快照',
    `goodsname`     varchar(255) DEFAULT NULL COMMENT '商品名称快照',
    `size`          varchar(255) DEFAULT NULL COMMENT '规格快照',
    `booknumber`    int DEFAULT 0 COMMENT '账面数量(建单时快照)',
    `realnumber`    int DEFAULT NULL COMMENT '实盘数量(盘点录入)',
    `diffnumber`    int DEFAULT NULL COMMENT '盈亏数量(审核时计算 real - book)',
    `remark`        varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_stitem_sid` (`stocktakingid`),
    INDEX `idx_stitem_gid` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- ============================================================
-- 三、菜单与权限（ID 段 250+，避开 200-217/229-240 已占用段）
-- ============================================================
-- 父菜单：库存调拨（pid=1 顶层，ordernum 排在出库申请 21 之后）
INSERT IGNORE INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(250, 1,  'menu',      '库存调拨', NULL,                'Sort',    '', '', 0, 22, 1),
(251, 250,'menu',      '调拨管理', 'transfer:view',     'Sort',    '/business/transfer', '', 0, 1, 1),
(252, 250,'permission','审核执行', 'transfer:execute',  '', NULL, NULL, 0, 2, 1),
(253, 250,'permission','驳回申请', 'transfer:reject',   '', NULL, NULL, 0, 3, 1),
(254, 250,'permission','发起调拨', 'transfer:create',   '', NULL, NULL, 0, 4, 1),
(255, 250,'permission','删除调拨', 'transfer:delete',   '', NULL, NULL, 0, 5, 1),
(260, 1,  'menu',      '库存盘点', NULL,                'Finished', '', '', 0, 23, 1),
(261, 260,'menu',      '盘点管理', 'stocktaking:view',  'Finished', '/business/stocktaking', '', 0, 1, 1),
(262, 260,'permission','审核调账', 'stocktaking:adjust','', NULL, NULL, 0, 2, 1),
(263, 260,'permission','发起盘点', 'stocktaking:create','', NULL, NULL, 0, 3, 1),
(264, 260,'permission','删除盘点', 'stocktaking:delete','', NULL, NULL, 0, 4, 1),
(265, 260,'permission','提交盘点', 'stocktaking:submit','', NULL, NULL, 0, 5, 1),
(266, 260,'permission','录入实盘', 'stocktaking:update','', NULL, NULL, 0, 6, 1),
(267, 260,'permission','作废盘点', 'stocktaking:void',  '', NULL, NULL, 0, 7, 1);

-- ============================================================
-- 四、角色分配
-- 库管员(rid=9)：调拨/盘点全部权限
-- 部门领料员(rid=10)：可发起/查看调拨、查看盘点（审核类权限不给）
-- ============================================================
INSERT IGNORE INTO `sys_role_permission` (`rid`,`pid`) VALUES
-- 库管员
(9,250),(9,251),(9,252),(9,253),(9,254),(9,255),
(9,260),(9,261),(9,262),(9,263),(9,264),(9,265),(9,266),(9,267),
-- 部门领料员（可发起/查看；审核、删除、作废不给）
(10,250),(10,251),(10,254),
(10,260),(10,261),(10,263),(10,265),(10,266);

-- ============================================================
-- 验证
-- ============================================================
SELECT id, pid, type, title, percode, href FROM sys_permission
  WHERE id BETWEEN 250 AND 267 ORDER BY id;

SELECT rid, pid FROM sys_role_permission WHERE pid BETWEEN 250 AND 267 ORDER BY rid, pid;
