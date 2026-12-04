-- =====================================================================
-- v1.8.1：单价精度统一为 decimal(12,6)（老库升级专用，可重复执行）
--
-- 背景：
--   业务原始单价存在多达 17 位有效数字（如 0.023456789017341），
--   导入时按「金额 ÷ 数量」折算并保留 6 位小数。
--   而建库时所有单价列都是 decimal(12,2)，写入即被四舍五入到 2 位，
--   反向乘回数量得到的金额与原始单据金额对不上 —— 表现为
--   「导入结果和原表不一致」以及库存金额与流水金额长期小额偏差。
--
--   本脚本把全库 7 处单价列统一放宽到 decimal(12,6)：
--     bus_goods.price                 商品档案价
--     bus_inport.inportprice          入库单价
--     bus_sales.saleprice             出库单价
--     bus_outport.outportprice        退供单价
--     bus_salesback.salebackprice     退库单价
--     bus_inventory_snapshot.price    月度盘存快照单价
--     bus_requisition_item.saleprice  领料单价
--
-- 安全性：
--   decimal(12,2) → decimal(12,6) 是「放宽小数位」，整数位不变、不丢精度、
--   不改写任何存量数据（MySQL/MariaDB 只改元数据），可安全重复执行。
--   若某列小数位已 >= 6（例如手工先改过），则跳过。
--
-- MariaDB 不支持 ADD/MODIFY COLUMN IF NOT EXISTS，
-- 故统一用 information_schema 判定 + PREPARE/EXECUTE 做幂等。
-- =====================================================================

-- 1. bus_goods.price
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_goods` MODIFY COLUMN `price` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_goods' AND COLUMN_NAME = 'price';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2. bus_inport.inportprice
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_inport` MODIFY COLUMN `inportprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inport' AND COLUMN_NAME = 'inportprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3. bus_sales.saleprice
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_sales` MODIFY COLUMN `saleprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'saleprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4. bus_outport.outportprice（退供）
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_outport` MODIFY COLUMN `outportprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_outport' AND COLUMN_NAME = 'outportprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5. bus_salesback.salebackprice（退库）
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_salesback` MODIFY COLUMN `salebackprice` decimal(12,6) DEFAULT NULL',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback' AND COLUMN_NAME = 'salebackprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6. bus_inventory_snapshot.price（月度盘存快照）
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `price` decimal(12,6) DEFAULT 0',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_inventory_snapshot' AND COLUMN_NAME = 'price';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 7. bus_requisition_item.saleprice（领料明细）
SELECT IF(COUNT(*) = 1 AND MAX(NUMERIC_SCALE) < 6,
         'ALTER TABLE `bus_requisition_item` MODIFY COLUMN `saleprice` decimal(12,6) DEFAULT NULL COMMENT ''出库价(默认取成本价)''',
         'DO 0')
  INTO @ddl
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_requisition_item' AND COLUMN_NAME = 'saleprice';
SET @ddl = IFNULL(@ddl, 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- =====================================================================
-- 说明：本脚本只放宽列宽，不做数据回填。
-- 若希望存量商品档案价也带上 6 位小数，另执行（可选，幂等）：
--
--   UPDATE bus_goods g
--     LEFT JOIN (
--       SELECT i.goodsid, i.inportprice
--         FROM bus_inport i
--         JOIN (SELECT goodsid, MAX(id) AS mid FROM bus_inport
--                WHERE inportprice IS NOT NULL GROUP BY goodsid) m
--           ON i.id = m.mid
--     ) p ON p.goodsid = g.id
--    SET g.price = p.inportprice
--  WHERE p.inportprice IS NOT NULL AND g.price <> p.inportprice;
-- =====================================================================
