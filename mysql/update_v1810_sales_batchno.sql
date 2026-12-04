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
