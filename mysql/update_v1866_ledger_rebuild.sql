-- =====================================================================
-- v1.8.66：H-02「完整事件口径」阶段 1 —— 账本扩展 + 只读预检
--
-- 背景：覆盖导入当前用「Σ入库 − Σ出库」局部净额重算，且物理清空 bus_stock_flow
--       且不归档；一旦现场存在退货出库/退库/盘点/调拨就会静默错账。
--       2026-12-06 dry-run 实测：完整事件口径重建不改变余额（35422.3250），
--       但旧导入会丢 10 行流水、5 行软删出库凭证，并使 5830 行月末快照 goodsid 悬空。
--
-- 本版范围（阶段 1，**不切换导入行为**）：
--   1) bus_stock_flow 增补重建元数据列（event_key / source_type / source_id /
--      event_time / seq_no / rebuild_batch_id / is_rebuilt），全部可空，零行为变化；
--   2) 新增 bus_custody_flow（部门仓位流水账，bus_stock 的账本）；
--   3) 新增 bus_ledger_rebuild（重建批次记录）；
--   4) 新增权限码 296 ledger:precheck（只读预检），挂 pid=200，**不授予任何角色**。
--
-- 幂等：全部使用 IF NOT EXISTS / INSERT IGNORE，可重复执行。
-- 执行前请先备份：
--   mariadb-dump -h127.0.0.1 -P3306 -uroot -p123456 --single-transaction warehouse > pre_v1866.sql
-- =====================================================================

-- ---------- 1) bus_stock_flow 增补重建元数据列 ----------
-- 全部可空 / 带默认值：现有 10 行历史流水与 adjustStock 写入路径零影响。
-- is_rebuilt=0 表示「原始流水」；重建引擎写入的行置 1，界面与文档须注明
-- 「按现存凭证重建」，不得伪装成从未中断的原始流水。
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

-- 唯一键：保证同一事件重复重建不会产生重复流水。
-- 现有历史行 event_key 为 NULL，MySQL/MariaDB 唯一索引允许多个 NULL，不会误伤。
ALTER TABLE `bus_stock_flow`
  ADD UNIQUE KEY IF NOT EXISTS `uk_stock_flow_event_key` (`event_key`);

-- ---------- 2) bus_custody_flow：部门仓位流水账（新增） ----------
-- 没有这张表只能保证公司总量正确，无法证明部门结存（bus_stock）没有漂移。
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

-- ---------- 3) bus_ledger_rebuild：重建批次记录（新增） ----------
-- 成功、失败、回滚均可追溯；dry-run 也写一行（trigger_type=DRY_RUN）以便审计。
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

-- ---------- 4) 权限码 296 ledger:precheck（只读预检） ----------
-- 只读端点，但按红线「鉴权映射不许隐式依赖 fallback」仍显式成码；
-- 与 excel:*/purge:* 同口径：挂 pid=200（备份/恢复数据），不授予任何角色，仅超管可用。
INSERT IGNORE INTO sys_permission (id,pid,type,title,percode,icon,href,target,open,ordernum,available) VALUES
(296,200,'permission','账本重建预检','ledger:precheck','',NULL,NULL,0,8,1);

-- 显式清一次，防止老库存在 rid=8 的历史授权残留（本菜单子树仅超管可用）。
DELETE FROM sys_role_permission
 WHERE rid = 8 AND pid IN (200,201,202,287,288,289,290,291,296);

-- ---------- 5) 自检 ----------
SELECT '--- 自检 1：bus_stock_flow 新增列应全部存在 ---' AS info;
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_stock_flow'
   AND COLUMN_NAME IN ('event_key','source_type','source_id','event_time','seq_no','rebuild_batch_id','is_rebuilt')
 ORDER BY ORDINAL_POSITION;

SELECT '--- 自检 2：两张新表应存在 ---' AS info;
SELECT TABLE_NAME, TABLE_ROWS
  FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME IN ('bus_custody_flow','bus_ledger_rebuild')
 ORDER BY TABLE_NAME;

SELECT '--- 自检 3：event_key 唯一键应存在 ---' AS info;
SELECT INDEX_NAME, NON_UNIQUE, COLUMN_NAME
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_stock_flow'
   AND INDEX_NAME = 'uk_stock_flow_event_key';

SELECT '--- 自检 4：权限码 296 应存在且未被授予任何角色 ---' AS info;
SELECT id, pid, percode, title, available FROM sys_permission WHERE id = 296;
SELECT COUNT(*) AS granted_rows FROM sys_role_permission WHERE pid = 296;

SELECT '--- 自检 5：存量数据零变更（应与迁移前一致） ---' AS info;
SELECT (SELECT COUNT(*) FROM bus_stock_flow) AS flow_rows,
       (SELECT IFNULL(SUM(change_number),0) FROM bus_stock_flow) AS flow_net,
       (SELECT IFNULL(SUM(number),0) FROM bus_goods WHERE isdelete=0) AS goods_sum,
       (SELECT IFNULL(SUM(number),0) FROM bus_stock) AS stock_sum;
