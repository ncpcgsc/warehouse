-- ============================================================
-- 备品备件库存管理系统 — 数据库迁移脚本
-- 在 warehouse.sql 主数据导入后执行，补充新增字段、表和索引
-- ============================================================

-- 1. bus_goods 表补充字段（attribute 附加属性、isdelete 逻辑删除）
ALTER TABLE `bus_goods` ADD COLUMN IF NOT EXISTS `attribute` varchar(255) DEFAULT NULL AFTER `available`;
ALTER TABLE `bus_goods` ADD COLUMN IF NOT EXISTS `isdelete` int NOT NULL DEFAULT 0 AFTER `categoryid`;

-- 2. bus_inventory_snapshot 库存盘点快照表
CREATE TABLE IF NOT EXISTS `bus_inventory_snapshot` (
    `id`              int NOT NULL AUTO_INCREMENT,
    `snapshot_date`   varchar(20) DEFAULT NULL,
    `goodsid`         int DEFAULT NULL,
    `productcode`     varchar(255) DEFAULT NULL,
    `goodsname`       varchar(255) DEFAULT NULL,
    `size`            varchar(255) DEFAULT NULL,
    `goodspackage`    varchar(255) DEFAULT NULL,
    `stock_quantity`  decimal(12,4) DEFAULT 0.0000,
    `price`           decimal(12,4) DEFAULT 0.0000,
    `stock_amount`    decimal(12,2) DEFAULT 0.00,
    `providername`    varchar(255) DEFAULT NULL,
    `create_time`     datetime DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_snapshot_date` (`snapshot_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 3. 性能索引（按时间范围查询、外键关联查询）
CREATE INDEX IF NOT EXISTS `idx_inporttime` ON `bus_inport` (`inporttime`);
CREATE INDEX IF NOT EXISTS `idx_salestime` ON `bus_sales` (`salestime`);
CREATE INDEX IF NOT EXISTS `idx_outputtime` ON `bus_outport` (`outputtime`);
CREATE INDEX IF NOT EXISTS `idx_salesbacktime` ON `bus_salesback` (`salesbacktime`);
CREATE INDEX IF NOT EXISTS `idx_inport_providerid` ON `bus_inport` (`providerid`);
CREATE INDEX IF NOT EXISTS `idx_sales_customerid` ON `bus_sales` (`customerid`);
CREATE INDEX IF NOT EXISTS `idx_outport_inportid` ON `bus_outport` (`inportid`);
CREATE INDEX IF NOT EXISTS `idx_salesback_salesid` ON `bus_salesback` (`salesid`);

-- 4. 商品编码唯一索引（如存在重复数据会报错，请先清理）
-- 如执行报错 Duplicate entry，请先执行：
-- DELETE FROM bus_goods WHERE id NOT IN (SELECT * FROM (SELECT MIN(id) FROM bus_goods GROUP BY productcode) t);
-- 然后重新执行本行
CREATE UNIQUE INDEX IF NOT EXISTS `uk_productcode` ON `bus_goods` (`productcode`);
-- 备份/恢复数据菜单与权限（v1.8.23 起仅超级管理员 type=0 可用，不授任何角色）
-- href 直接用新路由 /system/data-recovery（LoginController 的 HREF_MAP 对未命中的 href 原样返回）
-- v1.8.23：菜单改名「备份/恢复数据」，新增 287/288/289 按钮级权限码（excel:export/import/verify）
-- v1.8.24：页面内新增「清空数据」，新增 290 purge:view / 291 purge:execute（均仅超管）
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
DELETE FROM sys_role_permission
 WHERE rid = 8 AND pid IN (200,201,202,287,288,289,290,291);

-- ============================================================
-- 5. v1.1.7 功能补齐：金额 DECIMAL 统一 + 调拨/盘点模块
--    （路线图 Phase 1 · 里程碑 M1，幂等可重复执行）
--    全新安装由 setup.bat 自动执行本脚本；老库升级可直接重跑本脚本
-- ============================================================

-- 5.1 金额字段类型统一 double/double(x,2) → decimal(12,4)
--     v1.1.7 统一为 decimal(10,2)；v1.5.6 随数量 4 位化升级为 decimal(12,4)
--     （数量(4位) × 单价 → 金额无损 4 位；幂等可重复执行）
--     ★ 注意：本节是历史演进步骤，最终精度以第 11 节（v1.8.1）的 decimal(12,6)
--     为准 —— 两节按序执行即为正确终态，并非矛盾。
--     v1.8.34 已把现场库补齐到 12,6（此前现场漏跑了 v1.8.1 升级）。
ALTER TABLE `bus_goods`            MODIFY COLUMN `price`         decimal(12,4) DEFAULT NULL COMMENT '商品单价(入库价/库存均价)';
ALTER TABLE `bus_inport`           MODIFY COLUMN `inportprice`   decimal(12,4) DEFAULT NULL COMMENT '入库单价';
ALTER TABLE `bus_outport`          MODIFY COLUMN `outportprice`  decimal(12,4) DEFAULT NULL COMMENT '退库单价';
ALTER TABLE `bus_sales`            MODIFY COLUMN `saleprice`     decimal(12,4) DEFAULT NULL COMMENT '出库单价';
ALTER TABLE `bus_salesback`        MODIFY COLUMN `salebackprice` decimal(12,4) DEFAULT NULL COMMENT '出库退货单价';
ALTER TABLE `bus_requisition_item` MODIFY COLUMN `saleprice`     decimal(12,4) DEFAULT NULL COMMENT '领料单价';
ALTER TABLE `bus_inventory_snapshot`
    MODIFY COLUMN `price`        decimal(12,4) DEFAULT 0 COMMENT '快照单价(库存均价)',
    MODIFY COLUMN `stock_amount` decimal(12,2) DEFAULT 0 COMMENT '快照库存金额 = 数量 × 单价（2 位，v1.5.8）';

-- 5.2 库存调拨（部门间备件真实移库，基于部门结存 bus_stock 零和转移）
--     调拨不改变公司总量 bus_goods.number（公司内部 custody 转移）；执行时按调出部门 bus_stock
--     实时余额做零和移库（余额不足整单回滚），并快照建单余额用于识别期间库存变动（对称盘点 booknumber）。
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

CREATE TABLE IF NOT EXISTS `bus_transfer_item` (
    `id`         int NOT NULL AUTO_INCREMENT,
    `transferid` int DEFAULT NULL,
    `goodsid`    int DEFAULT NULL,
    `number`     decimal(12,4) DEFAULT NULL,
    `bookstock`  decimal(12,4) DEFAULT NULL COMMENT '建单时调出部门(bus_stock)结存余额快照，用于执行期识别期间库存变动并冲销记录（对称 bus_stocktaking_item.booknumber）',
    `remark`     varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_tritem_tid` (`transferid`),
    INDEX `idx_tritem_gid` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 幂等加列：MariaDB 不支持 ADD COLUMN IF NOT EXISTS，用 information_schema 判断（覆盖已存在旧表）
SET @exists_ts = (SELECT COUNT(*) FROM information_schema.COLUMNS
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_transfer_item' AND COLUMN_NAME = 'bookstock');
SET @sql_ts = IF(@exists_ts = 0,
    "ALTER TABLE bus_transfer_item ADD COLUMN bookstock decimal(12,4) DEFAULT NULL COMMENT '建单时调出部门(bus_stock)结存余额快照，用于执行期识别期间库存变动并冲销记录（对称 bus_stocktaking_item.booknumber）'",
    'SELECT 1');
PREPARE stmt_ts FROM @sql_ts;
EXECUTE stmt_ts;
DEALLOCATE PREPARE stmt_ts;

-- 5.3 库存盘点（账实核对：快照账面 → 录入实盘 → 提交冻结 → 审核按盈亏差额原子调整库存）
--     盈亏差额公式（v1.4.7 起）：diff = 实盘 − (建单账面快照 + 盘点期间净变动)
--     期间净变动取自 5.3.1 的库存流水账 bus_stock_flow，窗口 (stocktime, submittime]
CREATE TABLE IF NOT EXISTS `bus_stocktaking` (
    `id`            int NOT NULL AUTO_INCREMENT,
    `title`         varchar(100) DEFAULT NULL COMMENT '盘点名称',
    `stockuser`     varchar(50) DEFAULT NULL COMMENT '盘点人',
    `stocktime`     datetime DEFAULT NULL COMMENT '建单时刻(盘点期间变动窗口左端)',
    `submittime`    datetime DEFAULT NULL COMMENT '实盘数冻结(提交)时刻(变动窗口右端)',
    `status`        int NOT NULL DEFAULT 0 COMMENT '0草稿 1待审核 2已审核(已调账) 3已作废',
    `operateperson` varchar(50) DEFAULT NULL COMMENT '审核/作废人(库管员)',
    `confirmtime`   datetime DEFAULT NULL COMMENT '审核/作废时间',
    `remark`        varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_st_status` (`status`),
    INDEX `idx_st_stocktime` (`stocktime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 5.3.0 老库升级补齐 submittime 列（新建表已含该列，此处对已存在的表幂等补列）
--       历史已提交单据该列为 NULL，代码回退使用 stocktime 作为窗口右端 → 窗口退化为空区间，
--       不补偿任何期间变动，行为与升级前一致，历史单据不受影响。
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME   = 'bus_stocktaking'
    AND COLUMN_NAME  = 'submittime'
);
SET @ddl := IF(@col_exists = 0,
  'ALTER TABLE `bus_stocktaking` ADD COLUMN `submittime` datetime DEFAULT NULL COMMENT ''实盘数冻结(提交)时刻(变动窗口右端)'' AFTER `stocktime`',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 5.3.1 库存变动流水账（bus_goods.number 的每一次变动）
--       存在意义：盘点期间变动冲销需要按时间窗聚合"建单后、实盘冻结前"的净变动，
--       而本系统此前没有任何库存流水表。全部由 GoodsServiceImpl#adjustStock 同事务写入。
CREATE TABLE IF NOT EXISTS `bus_stock_flow` (
    `id`            int NOT NULL AUTO_INCREMENT,
    `goods_id`      int NOT NULL COMMENT '商品ID(bus_goods.id)',
    `change_type`   varchar(32) NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
    `change_number` decimal(12,4) NOT NULL COMMENT '变动数量(带符号,正入负出)',
    `after_number`  decimal(12,4) NOT NULL COMMENT '本次变动后的 bus_goods.number',
    `source_no`     varchar(64) DEFAULT NULL COMMENT '来源单号/单据ID',
    `operateperson` varchar(64) DEFAULT NULL COMMENT '操作人',
    `operatetime`   datetime NOT NULL COMMENT '变动时刻(期间变动窗口判定依据)',
    `remark`        varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_goods_time` (`goods_id`, `operatetime`),
    INDEX `idx_type_time` (`change_type`, `operatetime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='库存变动流水账';

CREATE TABLE IF NOT EXISTS `bus_stocktaking_item` (
    `id`            int NOT NULL AUTO_INCREMENT,
    `stocktakingid` int DEFAULT NULL,
    `goodsid`       int DEFAULT NULL,
    `productcode`   varchar(255) DEFAULT NULL COMMENT '商品编码快照',
    `goodsname`     varchar(255) DEFAULT NULL COMMENT '商品名称快照',
    `size`          varchar(255) DEFAULT NULL COMMENT '规格快照',
    `booknumber`    decimal(12,4) DEFAULT 0.0000 COMMENT '账面数量(建单时快照)',
    `realnumber`    decimal(12,4) DEFAULT NULL COMMENT '实盘数量(盘点录入)',
    `diffnumber`    decimal(12,4) DEFAULT NULL COMMENT '盈亏数量(审核时计算 real - book)',
    `remark`        varchar(255) DEFAULT NULL,
    PRIMARY KEY (`id`),
    INDEX `idx_stitem_sid` (`stocktakingid`),
    INDEX `idx_stitem_gid` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;

-- 5.4 菜单与权限（ID 段 250+，避开 200-217/229-240 已占用段）
INSERT IGNORE INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(250, 1,  'menu',      '库存调拨', NULL,                'Sort',    '', '', 0, 22, 1),
(251, 250,'menu',      '调拨管理', 'transfer:view',     'Sort',    '/business/transfer', '', 0, 1, 1),
(252, 250,'permission','审核执行', 'transfer:execute',  '', NULL, NULL, 0, 2, 1),
(253, 250,'permission','驳回申请', 'transfer:reject',   '', NULL, NULL, 0, 3, 1),
(254, 250,'permission','发起调拨', 'transfer:create',   '', NULL, NULL, 0, 4, 1),
(255, 250,'permission','删除调拨', 'transfer:delete',   '', NULL, NULL, 0, 5, 1),
(260, 1,  'menu',      '盘点与盘存', NULL,                'Finished', '', '', 0, 23, 1),
(261, 260,'menu',      '盘点管理', 'stocktaking:view',  'Finished', '/business/stocktaking', '', 0, 1, 1),
(262, 260,'permission','审核调账', 'stocktaking:adjust','', NULL, NULL, 0, 2, 1),
(263, 260,'permission','发起盘点', 'stocktaking:create','', NULL, NULL, 0, 3, 1),
(264, 260,'permission','删除盘点', 'stocktaking:delete','', NULL, NULL, 0, 4, 1),
(265, 260,'permission','提交盘点', 'stocktaking:submit','', NULL, NULL, 0, 5, 1),
(266, 260,'permission','录入实盘', 'stocktaking:update','', NULL, NULL, 0, 6, 1),
(267, 260,'permission','作废盘点', 'stocktaking:void',  '', NULL, NULL, 0, 7, 1);

-- 5.5 角色分配
--     库管员(rid=9)：调拨/盘点全部权限；部门领料员(rid=10)：可发起/查看，审核类权限不给
INSERT IGNORE INTO `sys_role_permission` (`rid`,`pid`) VALUES
(9,250),(9,251),(9,252),(9,253),(9,254),(9,255),
(9,260),(9,261),(9,262),(9,263),(9,264),(9,265),(9,266),(9,267),
(10,250),(10,251),(10,254),
(10,260),(10,261),(10,263),(10,265),(10,266);

-- 5.6 v1.4.6 修复：补齐 transfer:view / stocktaking:view 的 permission 类型权限行
--     这两个权限码原先只以 type='menu'(251/261) 存在，而会话权限集合
--     (LoginController#loadPermissions) 只收集 type='permission' 的行 →
--     权限码永远进不了 permissions 列表，导致前端路由守卫与后端接口 RBAC 恒判"权限不足"，
--     调拨/盘点模块对除超管外的所有角色完全不可用。
--     补两行 permission 记录并授予库管员(9)/部门领料员(10)，纯增量、幂等。
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(256, 250, 'permission', '查看调拨', 'transfer:view',    '', NULL, NULL, 0, 6, 1),
(268, 260, 'permission', '查看盘点', 'stocktaking:view', '', NULL, NULL, 0, 8, 1);

INSERT IGNORE INTO `sys_role_permission` (`rid`,`pid`) VALUES
(9,256),(10,256),
(9,268),(10,268);

-- 5.7 v1.4.7 修复：批量导入 / 撤销退库 独立权限码
--     修复前的问题：
--       ① /goods/importGoods、/provider/importProvider、/inport/importInport、
--          /outbound/importOutbound 四个批量导入接口在 RBAC 推导中不含 CRUD 关键词，
--          一律 fallback 成 <entity>:view —— 只要"能看"就能整批写库；
--       ② /outboundReturn/cancelOutboundReturn 同样 fallback 成 outboundReturn:view，
--          与"查看退库"共用权限点，而退库加库存、撤销退库扣库存，方向相反。
--     授权策略：按各自 :view 的现有持有者平移，保证既有可用范围零变化。
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(270, 1, 'permission', '批量导入商品',   'goods:import',          '', NULL, NULL, 0, 90, 1),
(271, 1, 'permission', '批量导入供应商', 'provider:import',       '', NULL, NULL, 0, 91, 1),
(272, 1, 'permission', '批量导入入库',   'inport:import',         '', NULL, NULL, 0, 92, 1),
(273, 1, 'permission', '批量导入出库',   'outbound:import',       '', NULL, NULL, 0, 93, 1),
(274, 1, 'permission', '撤销退库',       'outboundReturn:cancel', '', NULL, NULL, 0, 94, 1);

-- 授权写法：必须以 sys_role_permission 为驱动表（它持有 rid），再 JOIN sys_permission 取
-- percode；sys_permission 本身没有 rid 列。并用派生表包住目标表以规避自引用限制。
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'goods:view'
CROSS JOIN `sys_permission` np WHERE np.percode = 'goods:import';

INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'provider:view'
CROSS JOIN `sys_permission` np WHERE np.percode = 'provider:import';

INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'inport:view'
CROSS JOIN `sys_permission` np WHERE np.percode = 'inport:import';

INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'outbound:view'
CROSS JOIN `sys_permission` np WHERE np.percode = 'outbound:import';

INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'outboundReturn:view'
CROSS JOIN `sys_permission` np WHERE np.percode = 'outboundReturn:cancel';

-- 5.8 v1.4.7 配套授权：退库模块启用 RBAC 后，凡持有"退库管理"菜单(id=13)的角色
--     补授 outboundReturn:view，避免"菜单可见但列表加载 403"。
--     写权限（create/update/delete/cancel）不补齐，保持设计上只授予系统管理员(rid=8)。
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, pview.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
CROSS JOIN `sys_permission` pview
WHERE rp.pid = 13 AND pview.percode = 'outboundReturn:view';

-- ============================================================
-- 6. v1.4.8：出库/退货区分发货仓位 + 库存流水账归档表
--    老库升级同款改动见 mysql/update_v148_stock_dept.sql
-- ============================================================

-- 6.1 出库单发货仓位（bus_customer.id，总库=999999；NULL = 自动分配）
SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'deptid');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `deptid` int(11) DEFAULT NULL COMMENT ''发货仓位(bus_customer.id,总库=999999);NULL=自动分配'' AFTER `goodsid`',
  'SELECT ''bus_sales.deptid 已存在'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6.2 出库退货回仓仓位（与出库对称：从哪个仓位发的货就退回哪个仓位）
SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback' AND COLUMN_NAME = 'deptid');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE `bus_salesback` ADD COLUMN `deptid` int(11) DEFAULT NULL COMMENT ''回仓仓位(bus_customer.id,总库=999999);NULL=退回中心仓'' AFTER `goodsid`',
  'SELECT ''bus_salesback.deptid 已存在'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6.3 「按发货仓位 + 时间」统计用的复合索引（单列 deptid 基数低，组合才有选择性）
SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND INDEX_NAME = 'idx_sales_dept_time');
SET @ddl := IF(@has_idx = 0,
  'ALTER TABLE `bus_sales` ADD INDEX `idx_sales_dept_time` (`deptid`, `salestime`)',
  'SELECT ''idx_sales_dept_time 已存在'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback' AND INDEX_NAME = 'idx_salesback_dept_time');
SET @ddl := IF(@has_idx = 0,
  'ALTER TABLE `bus_salesback` ADD INDEX `idx_salesback_dept_time` (`deptid`, `salesbacktime`)',
  'SELECT ''idx_salesback_dept_time 已存在'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6.4 库存流水账归档表（bus_stock_flow 的历史分区）
--     归档动作由 mysql/archive_stock_flow.sql 执行（backup.bat 每日备份后调用），
--     其内部带「不归档未完结盘点单窗口内流水」的安全护栏。
CREATE TABLE IF NOT EXISTS `bus_stock_flow_archive` (
  `id`            int(11)      NOT NULL                 COMMENT '沿用主表ID，便于跨表追溯同一笔流水',
  `goods_id`      int(11)      NOT NULL                 COMMENT '商品ID（bus_goods.id）',
  `change_type`   varchar(32)  NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` decimal(12,4) NOT NULL                 COMMENT '变动数量（带符号，正入负出）',
  `after_number`  decimal(12,4) NOT NULL                 COMMENT '本次变动后的 bus_goods.number',
  `source_no`     varchar(64)           DEFAULT NULL    COMMENT '来源单号/单据ID',
  `operateperson` varchar(64)           DEFAULT NULL    COMMENT '操作人',
  `operatetime`   datetime     NOT NULL                 COMMENT '变动时刻（原值，归档不改变）',
  `remark`        varchar(255)          DEFAULT NULL    COMMENT '备注',
  `archived_at`   datetime     NOT NULL                 COMMENT '归档时刻',
  PRIMARY KEY (`id`),
  KEY `idx_arch_goods_time` (`goods_id`, `operatetime`),
  KEY `idx_arch_type_time`  (`change_type`, `operatetime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存变动流水归档表（bus_stock_flow 的历史分区）';

-- 6.5 v1.4.8 不新增权限码：
--     操作日志接口 /operationLog/** 复用既有的 info:view(73) / info:delete(74) / info:batchdelete(75)，
--     由 SaTokenConfigure 的「/operationLog → loginfo」前缀映射生效
--     （此前该路径不在白名单 → fail-open，任意登录用户可读全系统审计日志）。
--     前端 /system/operation-log 同步纳入 ROUTE_PERMISSION，与「登录日志」口径一致。

-- 7. v1.5.1 万能查询复合索引（等值列在前、范围列在后，让 goodsid/customerid + 时间范围
--    的组合过滤稳定走 range，而不是"单列索引 + 回表过滤"或索引合并）。
--    老库升级脚本：mysql/update_v151_unified_idx.sql（幂等，与这里保持同一写法）。
CREATE INDEX IF NOT EXISTS `idx_inport_goods_time` ON `bus_inport` (`goodsid`, `inporttime`);
CREATE INDEX IF NOT EXISTS `idx_sales_cust_time`  ON `bus_sales`  (`customerid`, `salestime`);

-- 8. v1.5.2 日志类表时间索引：两张日志表只增不减，列表页均按时间倒序分页，
--    无索引时随数据量增长退化为全表 filesort。
--    老库升级脚本：mysql/update_v152_log_idx.sql（幂等，与这里保持同一写法）。
CREATE INDEX IF NOT EXISTS `idx_oplog_time`    ON `bus_operation_log` (`operatetime`);
CREATE INDEX IF NOT EXISTS `idx_loginfo_login` ON `sys_loginfo`       (`logintime`);

-- =====================================================================
-- 9. v1.6.1 月度库存盘存（每月最后一天自动盘存 + 差异登记 + 确认/调账）
--    老库升级脚本：mysql/update_v161_monthly_stocktake.sql（同内容，含详细注释）
--    定时任务：MonthlyStocktakeScheduler（cron 0 0 23 L * ?，幂等，已存在即跳过）
-- =====================================================================
CREATE TABLE IF NOT EXISTS `bus_monthly_stocktake` (
  `id`           int(11)      NOT NULL AUTO_INCREMENT COMMENT '盘存单ID',
  `take_month`   varchar(7)   NOT NULL                COMMENT '盘存月份 yyyy-MM（同一月份唯一，DB 层由 uk_mst_month 唯一索引保证）',
  `status`       int(11)      NOT NULL DEFAULT 0      COMMENT '状态：0草稿 1已确认（见 MonthlyTakeStatusEnum）',
  `take_date`    datetime             DEFAULT NULL    COMMENT '盘存日期（快照生成时刻；无水位时的期间净变动窗口左端）',
  `snap_flow_id` bigint(20)            DEFAULT NULL    COMMENT '建单时的流水ID水位（快照窗口左端，开区间）。NULL=存量单据，回退时间窗',
  `operator`     varchar(64)          DEFAULT NULL    COMMENT '生成操作人（定时任务=系统自动）',
  `confirm_user` varchar(64)          DEFAULT NULL    COMMENT '确认人',
  `confirm_time` datetime             DEFAULT NULL    COMMENT '确认时间（无水位时的期间净变动窗口右端）',
  `confirm_flow_id` bigint(20)         DEFAULT NULL    COMMENT '确认时的流水ID水位（快照窗口右端，闭区间）。NULL=存量单据，回退时间窗',
  `adjust_count` int(11)              DEFAULT 0       COMMENT '确认时实际调账的商品数（仅留档=0）',
  `remark`       varchar(500)         DEFAULT NULL    COMMENT '备注',
  PRIMARY KEY (`id`),
  -- v1.8.4（P2-7b）：普通索引 idx_mst_month 升级为唯一索引 uk_mst_month ——
  -- "一月一单"原先只靠 JVM synchronized，多实例/并发建单会出现同月两单 → 重复调账。
  -- 老库升级见 14.2（同一改动，含 DROP INDEX IF EXISTS）。
  UNIQUE KEY `uk_mst_month` (`take_month`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='月度库存盘存主表（每月月底自动盘存）';

CREATE TABLE IF NOT EXISTS `bus_monthly_stocktake_item` (
  `id`           int(11)       NOT NULL AUTO_INCREMENT COMMENT '明细ID',
  `takeid`       int(11)       NOT NULL                COMMENT '盘存单ID（bus_monthly_stocktake.id）',
  `goodsid`      int(11)       NOT NULL                COMMENT '商品ID（bus_goods.id）',
  `goodsname`    varchar(200)          DEFAULT NULL    COMMENT '商品名称（快照）',
  `productcode`  varchar(100)          DEFAULT NULL    COMMENT '商品编码（快照）',
  `size`         varchar(100)          DEFAULT NULL    COMMENT '规格型号（快照）',
  `goodspackage` varchar(50)           DEFAULT NULL    COMMENT '单位/包装（快照）',
  `booknumber`   decimal(12,4) NOT NULL DEFAULT 0      COMMENT '账面库存数量（盘存日快照，永不变更）',
  `realnumber`   decimal(12,4)         DEFAULT NULL    COMMENT '实际盘点数量（生成时默认=账面）',
  `diffnumber`   decimal(12,4)         DEFAULT NULL    COMMENT '盘盈盘亏数量（确认时回填，正盈负亏）',
  `reason`       varchar(500)          DEFAULT NULL    COMMENT '差异原因',
  PRIMARY KEY (`id`),
  KEY `idx_msti_take` (`takeid`),
  KEY `idx_msti_goods` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='月度库存盘存明细表';

-- 9.1 菜单与权限码 —— v1.8.6 起【不再插入】：月度盘存模块已下线，
--     原 275~280（menu 1 行 + permission 5 行）的 INSERT 已移除。
--     老库清理用 mysql/update_v186_remove_monthly_stocktake.sql。
--     两张 bus_monthly_stocktake(_item) 表【保留】（历史盘存留档 + 删商品守卫计数 + 新老库表结构一致）。

-- 9.2 角色分配 —— v1.8.6 起随 9.1 一并移除（原授 rid 9 全量 / rid 10 仅查看，
--     授权行指向 275~280；权限行不存在则授权行无意义）。

-- =====================================================================
-- 10. 库存批次账表 bus_stock_batch（v1.7.0 引入；v1.8.0 起为【历史留档表】）
--
--     v1.8.0 已移除 FIFO 批次分批出库：不再建批、不再扣批，"批次台账"页面与
--     stockBatch:view 权限同步下线（老库用 mysql/update_v176_remove_fifo.sql 清理）。
--
--     本表与 bus_sales 的批次四列【继续保留】，原因有两条：
--       ① 历史拆分单据的批次成本信息需要留档可查；
--       ② GoodsServiceImpl#deleteGoodsById 的级联删除会执行
--          DELETE FROM bus_stock_batch WHERE goods_id = ?，
--          若新库不建此表，删除商品会直接报"表不存在"。
--     故新库仍需建表（空表即可），但不再做 FIFO 建账回填。
--     老库升级脚本（历史）：mysql/update_v170_stock_batch.sql
-- =====================================================================
CREATE TABLE IF NOT EXISTS `bus_stock_batch` (
  `id`            int(11)      NOT NULL AUTO_INCREMENT COMMENT '批次ID',
  `goods_id`      int(11)      NOT NULL                COMMENT '商品ID(bus_goods.id)',
  `customer_id`   int(11)      NOT NULL DEFAULT 999999  COMMENT '仓位(bus_customer.id，中心仓=999999)',
  `inport_id`     varchar(32)           DEFAULT NULL    COMMENT '来源入库单ID(bus_inport.id)；差额调整批次为NULL',
  `batch_no`      varchar(64)  NOT NULL                COMMENT '批次号(IN+入库单ID+商品ID)',
  `in_price`      decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '入库单价(该批次成本价)',
  `in_number`     decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '入库数量',
  `remain_number` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '剩余可用数量',
  `in_time`       datetime     NOT NULL                COMMENT '入库时间(FIFO 排序键)',
  `create_time`   datetime     NOT NULL                COMMENT '建批时间',
  `remark`        varchar(255)          DEFAULT NULL    COMMENT '备注/来源说明',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_no` (`batch_no`),
  KEY `idx_goods_time`   (`goods_id`, `in_time`),
  KEY `idx_goods_remain` (`goods_id`, `customer_id`, `remain_number`),
  KEY `idx_fifo`         (`goods_id`, `in_time`, `id`),
  KEY `idx_inport`       (`inport_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存批次账(FIFO 成本维度)';

-- 10.1 出库单表补列（FIFO 拆行三元组 + 分组键）
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `batch_id` int(11) DEFAULT NULL COMMENT ''消耗的入库批次ID'' AFTER `deptid`',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'batch_id');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `batch_no` varchar(64) DEFAULT NULL COMMENT ''批次号'' AFTER `batch_id`',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'batch_no');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `cost_price` decimal(12,4) DEFAULT NULL COMMENT ''批次成本价'' AFTER `batch_no`',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'cost_price');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `group_no` varchar(64) DEFAULT NULL COMMENT ''同单分组号'' AFTER `cost_price`',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'group_no');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD INDEX `idx_group_no` (`group_no`)',
  'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND INDEX_NAME = 'idx_group_no');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 10.2 菜单与权限码：v1.8.0 起【不再插入】
--      批次台账页面已随 FIFO 分批出库一起移除，若仍插入菜单会产生"点进去 404"的死链。
--      老库若曾插入过（如从 v1.7.0 全新安装的库），用 mysql/update_v176_remove_fifo.sql 幂等清理。

-- 10.3 历史全量建账：v1.8.0 起【已移除】
--      原逻辑按 FIFO 顺序回填 remain_number，目的是让 FIFO 分配有批次可用。
--      FIFO 已移除、批次表降级为留档表，该回填不再有任何消费方，
--      留在 setup 流程里只会让新库凭空多出一批无人使用的批次行，故整段删除。
--      新库的 bus_stock_batch 保持为空表。

-- =====================================================================
-- 第 8 节（v1.7.3）：盘点流水水位表
-- 以流水主键 MAX(id) 为「盘点期间净变动」窗口的精确边界，
-- 消除秒级 DATETIME 时间窗的同秒歧义。历史盘点单不回填（审核自动回退时间窗）。
-- =====================================================================
CREATE TABLE IF NOT EXISTS `bus_stocktaking_watermark` (
  `stocktakingid` INT NOT NULL COMMENT '盘点单ID（与 bus_stocktaking.id 一对一）',
  `snap_flow_id` BIGINT NOT NULL COMMENT '建单快照时刻水位 MAX(bus_stock_flow.id)，之后的流水不在快照里',
  `submit_flow_id` BIGINT DEFAULT NULL COMMENT '提交时刻水位，提交时回填；NULL=未提交',
  PRIMARY KEY (`stocktakingid`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '盘点单流水水位（期间变动窗口的精确边界，v1.7.3）';

-- =====================================================================
-- 第 9 节（v1.7.5）：性能优化 —— 补齐实测缺失的索引
-- EXPLAIN 实测 4 处 type=ALL 全表扫描：商品按分类筛选（前端高频）、
-- 出库/退库/退供三张单据表按 goodsid 过滤（四账核对 + 商品删除引用守卫）。
-- v1.8.34 起建表快照（warehouse.sql）已直接包含这些索引，
-- 故本节改为幂等守卫写法（同文件其他节的 information_schema + PREPARE 模式），
-- 使「warehouse.sql + init_migrations.sql」新装路径与本脚本重复执行均无冲突。
-- =====================================================================
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_goods` ADD INDEX `idx_goods_category` (`categoryid`)', 'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_goods' AND INDEX_NAME = 'idx_goods_category');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD INDEX `idx_sales_goods` (`goodsid`, `isdelete`)', 'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND INDEX_NAME = 'idx_sales_goods');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_salesback` ADD INDEX `idx_salesback_goods` (`goodsid`, `isdelete`)', 'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback' AND INDEX_NAME = 'idx_salesback_goods');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_outport` ADD INDEX `idx_outport_goods` (`goodsid`, `isdelete`)', 'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_outport' AND INDEX_NAME = 'idx_outport_goods');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;


-- =====================================================================
-- 第 11 节（v1.8.1）：单价精度统一 decimal(12,6)
-- 业务原始单价可达 17 位有效数字，decimal(12,2) 写入即四舍五入，
-- 导致「导入金额与原表不符」及库存金额长期小额偏差。
-- 放宽小数位不丢精度、不改写存量数据，幂等可重复执行。
-- =====================================================================
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_goods` MODIFY COLUMN `price` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_goods' AND COLUMN_NAME = 'price';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_inport` MODIFY COLUMN `inportprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport' AND COLUMN_NAME = 'inportprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_sales` MODIFY COLUMN `saleprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'saleprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_outport` MODIFY COLUMN `outportprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_outport' AND COLUMN_NAME = 'outportprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_salesback` MODIFY COLUMN `salebackprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback' AND COLUMN_NAME = 'salebackprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `price` decimal(12,6) DEFAULT 0',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inventory_snapshot' AND COLUMN_NAME = 'price';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_requisition_item` MODIFY COLUMN `saleprice` decimal(12,6) DEFAULT NULL COMMENT ''出库价(默认取成本价)''',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_requisition_item' AND COLUMN_NAME = 'saleprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- =====================================================================
-- 第 12 节（v1.8.2）：月度盘存扩展为「月度进销存汇总表」
--
-- 月度盘存明细按商品给出 16 列进销存指标（产品编码/名称/规格/单位/存放位置/
-- 最低库存/入库数量·均价·金额/出库数量·均价·金额/库存数量·金额/库存预警/
-- 平均出库价格），并保留原 4 列盘存登记（账面/实盘/盈亏/差异原因）。
--
-- 建单时一次性快照落库，而非查询时实时算 —— 月度盘存是月末留档，
-- 事后补录单据不得改变已确认的历史盘存表。
--
-- 口径要点（详见 mysql/update_v182_monthly_inout.sql 头部注释）：
--   入库不含期初；出库为净额（出库−退库）；
--   入库均价/出库均价是算术平均，「平均出库价格」是加权平均，三者不可混用；
--   库存金额 = 库存数量 × 商品档案价；库存预警 = 库存数量 ≤ 最低库存。
--
-- 幂等：ADD COLUMN IF NOT EXISTS，可重复执行。
-- =====================================================================

-- 12.1 bus_goods 新增「存放位置」
--      此前被拼在 description 里（"单位:台；存放位置:材料库"），现独立成列。
ALTER TABLE `bus_goods`
  ADD COLUMN IF NOT EXISTS `stocklocation` varchar(64) DEFAULT NULL COMMENT '存放位置（材料库/闲置库/劳保库）' AFTER `goodspackage`;

-- 12.2 盘存明细：商品档案快照
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `stocklocation` varchar(64)   DEFAULT NULL COMMENT '存放位置（盘存日快照）' AFTER `goodspackage`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `dangernum`     int(11)       DEFAULT NULL COMMENT '最低库存/预警下限（盘存日快照）' AFTER `stocklocation`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `price`         decimal(12,6) DEFAULT NULL COMMENT '商品档案价（盘存日快照）' AFTER `dangernum`;

-- 12.3 盘存明细：本期入库（不含期初）
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `in_number`     decimal(12,4) DEFAULT NULL COMMENT '本期入库数量（不含期初）' AFTER `price`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `in_avg_price`  decimal(12,6) DEFAULT NULL COMMENT '本期入库均价=AVG(入库单价) 算术平均' AFTER `in_number`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `in_amount`     decimal(12,2) DEFAULT NULL COMMENT '本期入库金额' AFTER `in_avg_price`;

-- 12.4 盘存明细：本期出库（净额 = 出库 − 退库）
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `out_number`    decimal(12,4) DEFAULT NULL COMMENT '本期出库净数量=出库−退库' AFTER `in_amount`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `out_avg_price` decimal(12,6) DEFAULT NULL COMMENT '本期出库均价=AVG(出库单价) 算术平均' AFTER `out_number`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `out_amount`    decimal(12,2) DEFAULT NULL COMMENT '本期出库净金额=出库−退库' AFTER `out_avg_price`;

-- 12.5 盘存明细：期末库存
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `stock_amount`  decimal(12,2) DEFAULT NULL COMMENT '库存金额=库存数量×商品档案价' AFTER `out_amount`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `stock_alert`   int(11)       DEFAULT NULL COMMENT '库存预警：1=库存数量≤最低库存 0=正常' AFTER `stock_amount`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `avg_out_price` decimal(12,6) DEFAULT NULL COMMENT '加权平均出库价格=出库金额÷出库数量（用已舍入列复算，保证与展示的两列自洽）' AFTER `stock_alert`;

-- 12.6 【刻意不做】最低库存为 NULL 时不回填 0
--      有人会想"把 NULL 补成 0 好让预警判定统一"，但两者语义不同：
--        NULL = 未设置最低库存 → 不预警
--        0    = 最低库存为 0     → 库存数量 ≤ 0 即预警（零库存商品会全部亮红）
--      现场 625 个商品净额为 0，回填成 0 会让它们集体误报预警。
--      故保持 NULL 语义，由 Java 侧判定（MonthlyStocktakeServiceImpl 中
--      `g.getDangernum() != null && ...`）。


-- =====================================================================
-- 第 13 节（v1.8.3）：月度盘存明细新增「已录入实盘」标记（P3-1 护栏）
-- =====================================================================
-- 见 mysql/update_v183_monthly_entered.sql 的完整说明。要点：
--   建单时 realnumber 预填为账面快照 booknumber，使「点过数且与账面一致」与
--   「根本没点过数」同形；而 diff = realnumber − (booknumber + 期间净变动)，
--   没人点过数时 diff 恒等于 −期间净变动 → 把盘存日至确认日之间的合法出入库
--   全部反向冲销（现场一次误操作可冲掉上百张单据）。
--   新增 entered 标记后，确认调账只作用于 entered = 1 的行，未登记的商品一律跳过。
--
-- DEFAULT 0（未录入）是安全的一侧：宁可漏调（可再盘一次），不可错调（要人工翻流水恢复）。
-- **刻意不把存量行回填为 1** —— 无从判断当年是否真的点过数，一律按未录入处理。

ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `entered` tinyint(1) NOT NULL DEFAULT 0
  COMMENT '是否已录入实盘：0=未录入（realnumber 为系统预填的账面快照）1=人工登记过。确认调账只作用于 1'
  AFTER `realnumber`;


-- =====================================================================
-- 第 14 节（v1.8.4）：一次性批量迁移 —— 权限锚点 / 孤儿页面 / 唯一索引 / 水位 / fail-open
-- =====================================================================
-- 老库升级脚本：mysql/update_v184_batch.sql（同内容，含逐项缺陷说明与实测证据）。
-- 本节把 6 项独立但都涉及 SQL 的修复合并，使现场只需一次停服。
--
-- ⚠ 本节必须在第 9 节（月度盘存建表与菜单）之后执行：§14.5 要 DELETE 第 9.2 节
--   刚写入的错误授权，靠的是"本节在 §9 之后"这一顺序。

-- 14.1 【P2-7】父菜单 260「库存盘点」→「盘点与盘存」
--      其下同时挂着 261「盘点管理」与 275「月度盘存」两个语义不同的功能，
--      叫「库存盘点」会让用户以为点开只有一个功能。仅改 title，不动 pid/href/权限码。
--      注：本行须与第 5.4 节的 (260,...) 取值一致，故同时改 5.4 处的字面量。
UPDATE `sys_permission` SET `title` = '盘点与盘存' WHERE `id` = 260 AND `title` = '库存盘点';

-- 14.2 【P2-7b】take_month 唯一索引（DB 层保证"一月一单"）
--      原先只有普通索引 idx_mst_month，唯一性仅靠 JVM synchronized；
--      多实例或并发建单会出现同月两张盘存单 → 确认时对同一批商品调账两次。
ALTER TABLE `bus_monthly_stocktake` DROP INDEX IF EXISTS `idx_mst_month`;
ALTER TABLE `bus_monthly_stocktake`
  ADD UNIQUE KEY IF NOT EXISTS `uk_mst_month` (`take_month`);

-- 14.3 【P3-2】月度盘存期间变动窗口：时间窗 → 流水 ID 水位
--      take_date / confirm_time 是秒级 DATETIME，同秒变动落进歧义区
--      （v1.7.3 已给「盘点管理」修过：StockFlowMapper#sumPeriodChange 的注释记录了
--        左闭实测多扣 100）。月度盘存当时未同步，现补齐。
--      snap_flow_id    = 建单时刻 MAX(bus_stock_flow.id)，在快照查询之前取
--      confirm_flow_id = 确认时刻 MAX(bus_stock_flow.id)
--      → 以 (snap_flow_id, confirm_flow_id] 聚合，精确无歧义。
--      两列均 NULL 表示存量单据，Java 侧回退时间窗（行为与升级前一致）。
ALTER TABLE `bus_monthly_stocktake`
  ADD COLUMN IF NOT EXISTS `snap_flow_id` bigint(20) DEFAULT NULL
  COMMENT '建单时的流水ID水位（快照窗口左端，开区间）。NULL=存量单据，回退时间窗'
  AFTER `take_date`;
ALTER TABLE `bus_monthly_stocktake`
  ADD COLUMN IF NOT EXISTS `confirm_flow_id` bigint(20) DEFAULT NULL
  COMMENT '确认时的流水ID水位（快照窗口右端，闭区间）。NULL=存量单据，回退时间窗'
  AFTER `confirm_time`;

-- 14.4 / 14.5 / 14.5b —— v1.8.6 起【整节移除】：
--      月度盘存模块下线，monthlyStocktake:* 权限码（含原 281 delete）不再插入，
--      按 stocktaking:adjust / stocktaking:view 锚点平移授权的 INSERT 也随之失去对象。
--      老库清理统一走 mysql/update_v186_remove_monthly_stocktake.sql
--      （先删 sys_role_permission 授权行、再删 sys_permission 权限行）。
--      历史口径备忘：写权限锚定管理动作 stocktaking:adjust、只读锚定 stocktaking:view
--      的原则不变，现仍适用于盘点管理本体。

-- 14.6 【P3-8 + P2-9】库存快照 /inventorySnapshot/** 纳入 RBAC，并把孤儿页面补成正式菜单
--      【P3-8】SaTokenConfigure 中检索 inventorySnapshot → 0 处命中，即不在
--        PERMISSIONED_ENTITIES 内 → deriveRequiredPercode 返回 null → fail-open 放行，
--        而 generateSnapshot 是**写库接口**（生成库存快照）→ 任意登录用户可调用。
--      【P2-9】前端 views/business/inventory-check/index.vue 无任何菜单行（页面不可达），
--        且页面标题「库存盘点」/描述「每月库存快照盘点表」/导出「盘存表」三重叫法。
--      本轮决策：保留功能并补全（补菜单 + 补权限码 + 后端纳入 RBAC + 前端术语统一）。
--
--      ⚠ 只把实体加进白名单是不够的：generateSnapshot / exportSnapshot 不含通用 CRUD
--        关键词，会 fallback 成 inventorySnapshot:view —— 写库接口只要"查看"权限即可调用，
--        等于换个方式继续越权。故 Java 侧须同时声明 SPECIAL_ACTIONS：
--        generate→create、export→export。两侧必须成对改。
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(282, 260, 'menu',       '库存快照',     'inventorySnapshot:view',   'Camera', '/business/inventory-snapshot', '', 0, 3, 1),
(283, 260, 'permission', '生成库存快照', 'inventorySnapshot:create', '', NULL, NULL, 0, 2, 1),
(284, 260, 'permission', '导出库存快照', 'inventorySnapshot:export', '', NULL, NULL, 0, 3, 1),
(285, 260, 'permission', '查看库存快照', 'inventorySnapshot:view',   '', NULL, NULL, 0, 4, 1);

-- 只读（查看 + 导出）← 持 stocktaking:view 的角色（与月度盘存 view/export 同口径）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:view'
CROSS JOIN `sys_permission` np
WHERE np.percode IN ('inventorySnapshot:view', 'inventorySnapshot:export');

-- 写（生成快照）← 持 stocktaking:adjust 的角色（管理动作锚点，与 14.5 同口径）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:adjust'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'inventorySnapshot:create';


-- =====================================================================
-- 第 15 节（v1.8.4）：补齐"新库由种子直接带 decimal 定义"这条从未兑现的约定
-- =====================================================================
-- 【缺陷】update_v154_number_decimal.sql / update_v155_number_decimal4.sql /
--   update_v158_amount_decimal2.sql 的适用说明里都写着
--   "**新库由 warehouse.sql 种子直接带 decimal 定义**"。
--   但实测安装包里的种子 warehouse.sql 带的是 **int(11)** ——
--   于是全新安装出来的库：7 个数量列是整数、快照库存数量是整数、
--   库存金额是 decimal(10,2)（v1.5.8 的目标是 decimal(12,2)）。
--   而应用全链路按 4 位小数读写数量 → 全新安装的库**功能性损坏**。
--
-- 【为什么放在迁移里而不是改种子】种子是随包发布的固定数据快照，
--   改它需要保证 CREATE TABLE 与 INSERT 的列数一致（本次已经踩过：
--   bus_goods 建表 18 列而数据 17 个值 → 导入直接 ERROR 1136）。
--   把类型收敛交给迁移脚本，则两条安装路径（老库升级 / 全新安装）
--   收敛到同一处、同一组语句，不会再各写各的。
--
-- 【与老库路径的关系】mysql/update_v184_batch.sql §7 是同一组语句。
--   对已经正确的库执行是同类型 MODIFY，无副作用。
--
-- 幂等性：MODIFY COLUMN 重复执行无副作用。
ALTER TABLE `bus_goods`              MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '库存总量（两套账主账）';
ALTER TABLE `bus_inport`             MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '入库数量';
ALTER TABLE `bus_outport`            MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '退库数量';
ALTER TABLE `bus_sales`              MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '出库数量';
ALTER TABLE `bus_salesback`          MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '出库退货数量';
ALTER TABLE `bus_stock`              MODIFY COLUMN `number` decimal(12,4) NOT NULL DEFAULT '0.0000' COMMENT '部门结存数量';
ALTER TABLE `bus_requisition_item`   MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '领料数量';
ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `stock_quantity` decimal(12,4) NULL DEFAULT '0.0000' COMMENT '快照时库存数量';
ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `stock_amount`   decimal(12,2) NULL DEFAULT '0.00'   COMMENT '快照时库存金额 = 数量 × 单价（2 位）';
-- =====================================================================
-- v1.8.9 多商品入库批次号：bus_inport 增加 batchno（可空）
-- ---------------------------------------------------------------------
-- 背景：新增「同一供应商一次性入库多种商品」功能（/inport/addInportBatch）。
--   一次提交在同一事务内逐行落 bus_inport（每行一张 RK 单，逐行走既有校验
--   + adjustStock 记账），行间共享 batchno 用于批次汇总展示。
-- 兼容性：
--   * 单商品入库（addInport / importInport）不写 batchno，保持 NULL；
--   * batchno 可空 + 无默认值，所有既有 INSERT 语句不受影响；
--   * 既有报表/守卫 SQL 均不引用该列，行为零变化。
-- 幂等性：information_schema 判列/判索引，重复执行无副作用。
-- =====================================================================

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport' AND COLUMN_NAME = 'batchno');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE `bus_inport` ADD COLUMN `batchno` varchar(32) NULL DEFAULT NULL COMMENT ''多商品入库批次号（单商品入库为NULL）'' AFTER `remark`',
  'SELECT ''batchno already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport' AND INDEX_NAME = 'idx_inport_batchno');
SET @ddl = IF(@idx_exists = 0,
  'ALTER TABLE `bus_inport` ADD KEY `idx_inport_batchno` (`batchno`)',
  'SELECT ''idx_inport_batchno already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- =====================================================================
-- v1.8.10 批量出库批次号：bus_sales 增加 batchno（可空）
-- ---------------------------------------------------------------------
-- 背景：新增「同一领用部门一次性出库多种商品」功能（/outbound/addOutboundBatch）。
--   一次提交在同一事务内逐行落 bus_sales（每行一张 CK 单，逐行复用既有校验
--   + adjustStock 扣减），行间共享 batchno 用于批次汇总展示。
-- 兼容性：
--   * 单条出库（addOutbound / importOutbound / 领料确认）不写 batchno，保持 NULL；
--   * 与历史 FIFO 列 batch_no（v1.8.0 起只读留档）语义无关、互不影响；
--   * batchno 可空 + 无默认值，所有既有 INSERT 语句不受影响；
--   * 既有报表/守卫 SQL 均不引用该列，行为零变化。
-- 幂等性：information_schema 判列/判索引，重复执行无副作用。
-- =====================================================================

SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'batchno');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `batchno` varchar(32) NULL DEFAULT NULL COMMENT ''批量出库批次号（单条出库为NULL）'' AFTER `remark`',
  'SELECT ''batchno already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND INDEX_NAME = 'idx_sales_batchno');
SET @ddl = IF(@idx_exists = 0,
  'ALTER TABLE `bus_sales` ADD KEY `idx_sales_batchno` (`batchno`)',
  'SELECT ''idx_sales_batchno already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- =====================================================================
-- v1.8.21 「月度盘存」菜单原位改造为「月末库存快照」管理页
-- ---------------------------------------------------------------------
-- 背景：v1.8.6 下线月度盘存后，菜单 275 在部分老库残留（点击 404）。
--   v1.8.21 将其原位改造为「月末库存快照」管理页入口，并把旧「库存快照」
--   单日期查看页（菜单 282）一并下线（合二为一）。
--   新装库：§14.6 插入的 282 在此被置 available=0，最终只呈现 275 一个入口。
--   老库升级：mysql/update_v1821_month_end_snapshot.sql（同内容）。
-- 幂等：所有语句可安全重复执行。
-- =====================================================================

INSERT INTO `sys_permission`
  (id, pid, type, title, percode, icon, href, target, open, ordernum, available)
VALUES
  (275, 260, 'menu', '月末库存快照', 'inventorySnapshot:view', 'Camera',
   '/business/month-end-snapshot', '', 0, 2, 1)
ON DUPLICATE KEY UPDATE
  title = VALUES(title), percode = VALUES(percode), icon = VALUES(icon),
  href = VALUES(href), ordernum = 2, available = 1;

INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES (9, 275), (10, 275);

DELETE rp FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE p.percode LIKE 'monthlyStocktake%';
DELETE FROM `sys_permission` WHERE percode LIKE 'monthlyStocktake%';

INSERT IGNORE INTO `sys_permission`
  (id, pid, type, title, percode, icon, href, target, open, ordernum, available)
VALUES
  (286, 260, 'permission', '删除库存快照', 'inventorySnapshot:delete', '', NULL, NULL, 0, 5, 1);
INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES (9, 286);

UPDATE `sys_permission` SET available = 0
WHERE id = 282 AND percode = 'inventorySnapshot:view';

-- =====================================================================
-- v1.8.29：商品分类模块纳入 RBAC（修复越权）+ 清理 cache 孤儿权限码
--   category 此前不在 PERMISSIONED_ENTITIES 白名单，/category/** 对任意
--   已登录用户放行（实测 qa_keeper1 可 updateCategory 成功）。
--   授权口径与 goods 完全对齐：读给 1/4/8/11，写给 1/4/8。
-- =====================================================================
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

INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES
  (1, 292), (4, 292), (8, 292), (11, 292);
INSERT IGNORE INTO `sys_role_permission` (rid, pid) VALUES
  (1, 293), (4, 293), (8, 293),
  (1, 294), (4, 294), (8, 294),
  (1, 295), (4, 295), (8, 295);

-- cache 模块孤儿权限码清理（父菜单节点已不存在，且从未授权）
DELETE rp FROM `sys_role_permission` rp
  JOIN `sys_permission` p ON p.id = rp.pid
  WHERE p.percode LIKE 'cache:%';
DELETE FROM `sys_permission` WHERE percode LIKE 'cache:%';
-- =====================================================================
-- v1.8.33 入库 / 出库新增「月份」字段（month，yyyyMM）
-- ---------------------------------------------------------------------
-- 背景：
--   1) 入库（bus_inport）与出库（bus_sales）此前没有月份维度，按月份维度做
--      数据整理只能靠 inporttime / salestime 的日期范围，既慢又无法表达
--      「10 月补录 9 月的账」这类跨月场景。
--   2) 导入 Excel 时为避免"重复导入导致数据翻倍／新旧混杂"，改为
--      「按月份导入」：导入前先清空本次涉及月份的全部单据，再写入新数据。
--      清空范围必须以一个明确的 month 列为口径，不能靠日期推导（跨月补录会错位）。
--
-- 取值口径（用户确认）：导入列（Excel 第 8 列）优先，留空则由单据时间自动推导。
--
-- 兼容性：
--   * month 可空 + 无默认值，所有既有 INSERT 语句不受影响；
--   * 存量数据按单据时间回填，回填后与"按时间统计"口径一致，历史报表零变化；
--   * 既有查询不引用该列，行为零变化。
--
-- 幂等性：information_schema 判列 / 判索引 + PREPARE/EXECUTE，重复执行无副作用。
--         （MariaDB 的 ADD COLUMN IF NOT EXISTS 在部分版本不可用，统一走 prepared 写法。）
-- =====================================================================

-- ---------------- 1. bus_inport 增加 month ----------------
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport' AND COLUMN_NAME = 'month');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE `bus_inport` ADD COLUMN `month` varchar(6) DEFAULT NULL COMMENT ''所属月份(yyyyMM，如202604)；导入列优先，留空按入库时间推导'' AFTER `isdelete`',
  'SELECT ''bus_inport.month already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------- 2. bus_sales 增加 month ----------------
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'month');
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `month` varchar(6) DEFAULT NULL COMMENT ''所属月份(yyyyMM，如202604)；导入列优先，留空按出库时间推导'' AFTER `isdelete`',
  'SELECT ''bus_sales.month already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------- 3. 存量数据回填 ----------------
-- 只回填 month IS NULL 的行：重复执行不会覆盖用户手工修正过的月份。
-- 现场实测：bus_inport / bus_sales 均无 inporttime/salestime 为 NULL 的行，回填后无空月份。
UPDATE `bus_inport`
SET `month` = DATE_FORMAT(`inporttime`, '%Y%m')
WHERE `month` IS NULL AND `inporttime` IS NOT NULL;

UPDATE `bus_sales`
SET `month` = DATE_FORMAT(`salestime`, '%Y%m')
WHERE `month` IS NULL AND `salestime` IS NOT NULL;

-- ---------------- 4. 月份维度索引 ----------------
-- 按月份导入的清空（SELECT ... WHERE month IN (...)）与列表月份筛选均命中该索引。
SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport' AND INDEX_NAME = 'idx_inport_month');
SET @ddl = IF(@idx_exists = 0,
  'CREATE INDEX `idx_inport_month` ON `bus_inport` (`month`)',
  'SELECT ''idx_inport_month already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND INDEX_NAME = 'idx_sales_month');
SET @ddl = IF(@idx_exists = 0,
  'CREATE INDEX `idx_sales_month` ON `bus_sales` (`month`)',
  'SELECT ''idx_sales_month already exists'' AS info');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- =====================================================================
-- 执行后自检（应全部为 0）：
--   SELECT COUNT(*) FROM bus_inport WHERE isdelete = 0 AND `month` IS NULL;
--   SELECT COUNT(*) FROM bus_sales  WHERE isdelete = 0 AND `month` IS NULL;
-- 恒等式①（应与迁移前一致，迁移只加列不改账，正常为 37229.9250）：
--   SELECT (SELECT IFNULL(SUM(number),0) FROM bus_goods) AS goods_sum,
--          (SELECT IFNULL(SUM(number),0) FROM bus_stock) AS stock_sum;
-- =====================================================================

-- =====================================================================
-- 第 16 节（v1.8.34）：RBAC 权限字典回灌（新装路径权限完整性）
--
-- 背景（v1.8.34 全项目代码审查 P1-21 衍生发现）：
--   历史版本的权限/菜单增量只打在存量库上，从未回灌初始化路径，
--   导致全新安装缺 29 条权限（210~217 领料申请模块、220~240 细粒度操作权限）。
--   本节以显式 id + NOT EXISTS 守卫回灌（幂等，可重复执行），
--   并把超级管理员（role id=1）补齐为全量授权（与 admin *:* 短路语义一致）。
--   注意：演示环境的其他角色授权保持演示语义，不在此复制存量库授权。
-- =====================================================================

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '210', '1', 'menu', '出库申请', NULL, 'Tickets', NULL, NULL, '0', '21', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '210');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '211', '210', 'menu', '我的申请', 'requisition:apply', 'EditPen', '/business/requisition/apply', NULL, '0', '1', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '211');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '212', '210', 'menu', '待办确认', 'requisition:confirm', 'Bell', '/business/requisition/todo', NULL, '0', '2', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '212');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '213', '210', 'permission', '提交申请', 'requisition:apply', NULL, NULL, NULL, '0', '3', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '213');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '214', '210', 'permission', '确认出库', 'requisition:confirm', NULL, NULL, NULL, '0', '4', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '214');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '215', '210', 'permission', '驳回申请', 'requisition:reject', NULL, NULL, NULL, '0', '5', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '215');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '216', '210', 'permission', '查看申请', 'requisition:view', NULL, NULL, NULL, '0', '6', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '216');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '217', '210', 'permission', '删除申请', 'requisition:delete', NULL, NULL, NULL, '0', '7', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '217');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '220', '1', 'permission', '入库查看', 'inport:view', NULL, NULL, NULL, NULL, '1', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '220');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '221', '1', 'permission', '入库新增', 'inport:create', NULL, NULL, NULL, NULL, '2', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '221');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '222', '1', 'permission', '入库修改', 'inport:update', NULL, NULL, NULL, NULL, '3', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '222');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '223', '1', 'permission', '入库删除', 'inport:delete', NULL, NULL, NULL, NULL, '4', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '223');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '224', '1', 'permission', '入库批量删除', 'inport:batchdelete', NULL, NULL, NULL, NULL, '5', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '224');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '225', '1', 'permission', '出库查看', 'outbound:view', NULL, NULL, NULL, NULL, '1', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '225');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '226', '1', 'permission', '出库新增', 'outbound:create', NULL, NULL, NULL, NULL, '2', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '226');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '227', '1', 'permission', '出库修改', 'outbound:update', NULL, NULL, NULL, NULL, '3', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '227');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '228', '1', 'permission', '出库删除', 'outbound:delete', NULL, NULL, NULL, NULL, '4', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '228');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '229', '1', 'permission', '出库批量删除', 'outbound:batchdelete', NULL, NULL, NULL, NULL, '5', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '229');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '230', '1', 'permission', '退货查看', 'outport:view', NULL, NULL, NULL, NULL, '1', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '230');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '231', '1', 'permission', '退货新增', 'outport:create', NULL, NULL, NULL, NULL, '2', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '231');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '232', '1', 'permission', '退货修改', 'outport:update', NULL, NULL, NULL, NULL, '3', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '232');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '233', '1', 'permission', '退货删除', 'outport:delete', NULL, NULL, NULL, NULL, '4', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '233');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '234', '1', 'permission', '退货批量删除', 'outport:batchdelete', NULL, NULL, NULL, NULL, '5', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '234');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '235', '1', 'permission', '退库查看', 'outboundReturn:view', NULL, NULL, NULL, NULL, '1', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '235');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '236', '1', 'permission', '退库新增', 'outboundReturn:create', NULL, NULL, NULL, NULL, '2', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '236');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '237', '1', 'permission', '退库修改', 'outboundReturn:update', NULL, NULL, NULL, NULL, '3', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '237');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '238', '1', 'permission', '退库删除', 'outboundReturn:delete', NULL, NULL, NULL, NULL, '4', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '238');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '239', '1', 'permission', '退库批量删除', 'outboundReturn:batchdelete', NULL, NULL, NULL, NULL, '5', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '239');

INSERT INTO `sys_permission` (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`)
SELECT '240', '1', 'permission', '报表查看', 'report:view', NULL, NULL, NULL, NULL, '1', '1' WHERE NOT EXISTS (SELECT 1 FROM `sys_permission` WHERE `id` = '240');

INSERT INTO `sys_role_permission` (`rid`,`pid`)
SELECT 1, p.`id` FROM `sys_permission` p
WHERE NOT EXISTS (SELECT 1 FROM `sys_role_permission` r WHERE r.`rid` = 1 AND r.`pid` = p.`id`);

-- =====================================================================
-- 第 17 节（v1.8.66）：H-02「完整事件口径」阶段 1 —— 账本扩展
--
-- 背景：覆盖导入当前用「Σ入库 − Σ出库」局部净额重算，且物理清空 bus_stock_flow
--   且不归档；一旦现场存在退货出库/退库/盘点/调拨就会静默错账。
--   2026-12-06 dry-run 实测：完整事件口径重建不改变余额（35422.3250），
--   但旧导入会丢 10 行流水、5 行软删出库凭证，并使 5830 行月末快照 goodsid 悬空。
--
-- 与老库路径的关系：mysql/update_v1866_ledger_rebuild.sql 是同一组语句（含自检查询）。
--   本节只保留 DDL 与权限码，全部 IF NOT EXISTS / INSERT IGNORE，幂等、可重复执行；
--   全新安装时 warehouse.sql 已带这些对象，本节等价于空操作（用于兜底与一致性核对）。
--
-- ★ v1.8.67（P0-1）：本节与 warehouse.sql 基线、update_v1866 三处必须同步，
--   改动任一处须同步另两处，并用 tools/schema_diff.py 复核结构零差异。
-- =====================================================================

-- 17.1 bus_stock_flow 增补重建元数据列（全部可空 / 带默认值，存量流水零影响）
ALTER TABLE `bus_stock_flow`
  ADD COLUMN IF NOT EXISTS `event_key` varchar(128) DEFAULT NULL
    COMMENT '稳定事件键（source_type:source_id[:detail]），重建幂等依据' AFTER `remark`,
  ADD COLUMN IF NOT EXISTS `source_type` varchar(32) DEFAULT NULL
    COMMENT '来源类型，见 StockChangeTypeEnum；NULL=历史流水' AFTER `event_key`,
  ADD COLUMN IF NOT EXISTS `source_id` varchar(64) DEFAULT NULL
    COMMENT '业务凭证ID（真实单号/单据ID，不再写「入库单」这类泛化名称）' AFTER `source_type`,
  ADD COLUMN IF NOT EXISTS `event_time` datetime DEFAULT NULL
    COMMENT '业务发生时间（盘点/调拨取审核确认时间）' AFTER `source_id`,
  ADD COLUMN IF NOT EXISTS `seq_no` int(11) DEFAULT NULL
    COMMENT '重建顺序号：仅表示确定性投影顺序，不冒充真实历史提交顺序' AFTER `event_time`,
  ADD COLUMN IF NOT EXISTS `rebuild_batch_id` varchar(64) DEFAULT NULL
    COMMENT '所属重建批次（bus_ledger_rebuild.batch_id）' AFTER `seq_no`,
  ADD COLUMN IF NOT EXISTS `is_rebuilt` tinyint(1) NOT NULL DEFAULT 0
    COMMENT '1=由重建引擎按现存凭证生成；0=业务实时写入的原始流水' AFTER `rebuild_batch_id`;

-- 17.2 唯一键：同一事件重复重建不会产生重复流水（历史行 event_key 为 NULL，不受影响）
ALTER TABLE `bus_stock_flow`
  ADD UNIQUE KEY IF NOT EXISTS `uk_stock_flow_event_key` (`event_key`);

-- 17.3 bus_custody_flow：部门仓位流水账（bus_stock 的账本）
CREATE TABLE IF NOT EXISTS `bus_custody_flow` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `goods_id` int(11) NOT NULL COMMENT '商品ID（bus_goods.id）',
  `customer_id` int(11) NOT NULL COMMENT '仓位ID（bus_customer.id；中心仓=999999）',
  `change_type` varchar(32) NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` decimal(12,4) NOT NULL COMMENT '本次仓位变动量（带符号）',
  `after_number` decimal(12,4) NOT NULL COMMENT '本次变动后该仓位的结存',
  `source_no` varchar(64) DEFAULT NULL COMMENT '来源单号/单据ID（展示用）',
  `operateperson` varchar(64) DEFAULT NULL COMMENT '操作人',
  `operatetime` datetime NOT NULL COMMENT '变动时刻',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `event_key` varchar(128) DEFAULT NULL COMMENT '稳定事件键，重建幂等依据',
  `source_type` varchar(32) DEFAULT NULL COMMENT '来源类型',
  `source_id` varchar(64) DEFAULT NULL COMMENT '业务凭证ID',
  `event_time` datetime DEFAULT NULL COMMENT '业务发生时间',
  `seq_no` int(11) DEFAULT NULL COMMENT '重建顺序号',
  `rebuild_batch_id` varchar(64) DEFAULT NULL COMMENT '所属重建批次',
  `is_rebuilt` tinyint(1) NOT NULL DEFAULT 0 COMMENT '1=重建引擎生成',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_custody_flow_event_key` (`event_key`),
  KEY `idx_custody_goods_time` (`goods_id`,`operatetime`),
  KEY `idx_custody_pos_goods` (`customer_id`,`goods_id`),
  KEY `idx_custody_type_time` (`change_type`,`operatetime`),
  KEY `idx_custody_batch` (`rebuild_batch_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci
  COMMENT='部门仓位变动流水账（bus_stock 的账本）';

-- 17.4 bus_ledger_rebuild：重建批次记录（成功/失败/回滚可追溯；dry-run 也记一行）
CREATE TABLE IF NOT EXISTS `bus_ledger_rebuild` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `batch_id` varchar(64) NOT NULL COMMENT '批次号（唯一）',
  `trigger_type` varchar(32) NOT NULL COMMENT 'DRY_RUN / IMPORT / REPAIR',
  `operator` varchar(64) DEFAULT NULL COMMENT '操作人',
  `source_file` varchar(255) DEFAULT NULL COMMENT '导入源文件绝对路径',
  `source_sha256` varchar(64) DEFAULT NULL COMMENT '导入源文件 SHA-256',
  `started_at` datetime NOT NULL COMMENT '开始时刻',
  `finished_at` datetime DEFAULT NULL COMMENT '结束时刻',
  `status` varchar(16) NOT NULL COMMENT 'RUNNING / SUCCESS / FAILED / ROLLED_BACK',
  `global_event_count` int(11) NOT NULL DEFAULT 0 COMMENT '全局库存事件数',
  `custody_event_count` int(11) NOT NULL DEFAULT 0 COMMENT '部门仓位事件数',
  `old_total` decimal(20,4) DEFAULT NULL COMMENT '重建前 Σbus_goods.number',
  `new_total` decimal(20,4) DEFAULT NULL COMMENT '重建后 Σbus_goods.number（预计值）',
  `archived_flow_rows` int(11) NOT NULL DEFAULT 0 COMMENT '归档的旧流水行数',
  `error_summary` varchar(1000) DEFAULT NULL COMMENT '错误摘要',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ledger_rebuild_batch` (`batch_id`),
  KEY `idx_ledger_rebuild_status` (`status`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci
  COMMENT='账本重建批次记录（dry-run / 导入 / 历史修复）';

-- 17.5 权限码 296 ledger:precheck（只读预检，仅超级管理员；不授予任何角色）
INSERT IGNORE INTO sys_permission (id,pid,type,title,percode,icon,href,target,open,ordernum,available) VALUES
(296,200,'permission','账本重建预检','ledger:precheck','',NULL,NULL,0,8,1);

DELETE FROM sys_role_permission
 WHERE rid = 8 AND pid IN (200,201,202,287,288,289,290,291,296);
