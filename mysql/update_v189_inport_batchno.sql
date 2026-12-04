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
