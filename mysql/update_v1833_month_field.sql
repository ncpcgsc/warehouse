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
