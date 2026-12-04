-- ============================================================
-- v1.7.3 单据 ID 编码改造：入库单 RK + 出库单 CK + 时间戳（幂等）
--   bus_inport.id        int AUTO_INCREMENT -> varchar(32)（代码生成 RK+yyyyMMddHHmmss+序号）
--   bus_sales.id         int AUTO_INCREMENT -> varchar(32)（代码生成 CK+yyyyMMddHHmmss+序号）
--   bus_outport.inportid int -> varchar(32)   （引用入库单ID）
--   bus_salesback.salesid int -> varchar(32)  （引用出库单ID）
--   bus_stock_batch.inport_id int -> varchar(32)（引用入库单ID）
-- 说明：现场库无外键引用这些列（已核查），可直接 ALTER；历史自增数字 ID
--       转为字符串后原样保留，与新版编码在 varchar 列内共存。
-- ============================================================

-- 1) 入库单主键
SET @ddl = (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE `bus_inport` MODIFY `id` varchar(32) NOT NULL COMMENT ''单据ID(RK+yyyyMMddHHmmss+序号)''',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport'
    AND COLUMN_NAME = 'id' AND DATA_TYPE <> 'varchar');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 出库单主键
SET @ddl = (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE `bus_sales` MODIFY `id` varchar(32) NOT NULL COMMENT ''单据ID(CK+yyyyMMddHHmmss+序号)''',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales'
    AND COLUMN_NAME = 'id' AND DATA_TYPE <> 'varchar');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3) 退供单 -> 入库单
SET @ddl = (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE `bus_outport` MODIFY `inportid` varchar(32) DEFAULT NULL COMMENT ''来源入库单ID(bus_inport.id)''',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_outport'
    AND COLUMN_NAME = 'inportid' AND DATA_TYPE <> 'varchar');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4) 退库单 -> 出库单
SET @ddl = (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE `bus_salesback` MODIFY `salesid` varchar(32) DEFAULT NULL COMMENT ''来源出库单ID(bus_sales.id)''',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback'
    AND COLUMN_NAME = 'salesid' AND DATA_TYPE <> 'varchar');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5) 库存批次账 -> 入库单
SET @ddl = (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE `bus_stock_batch` MODIFY `inport_id` varchar(32) DEFAULT NULL COMMENT ''来源入库单ID(bus_inport.id)''',
  'DO 0')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_stock_batch'
    AND COLUMN_NAME = 'inport_id' AND DATA_TYPE <> 'varchar');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SELECT 'v1.7.3 单据ID编码改造完成（入RK/出CK）' AS msg;
