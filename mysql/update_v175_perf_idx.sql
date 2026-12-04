-- ============================================================
-- v1.7.5 性能优化：补齐实测缺失的索引（幂等，可重复执行）
--
-- 背景：v1.7.5 性能剖析中对真实查询做 EXPLAIN，发现 4 处 type=ALL 全表扫描：
--   1) bus_goods      WHERE categoryid = ?        —— 商品列表「按分类筛选」，前端高频
--   2) bus_sales      WHERE goodsid = ?           —— 四账核对、商品删除引用守卫
--   3) bus_salesback  WHERE goodsid = ?           —— 同上
--   4) bus_outport    WHERE goodsid = ?           —— 同上
-- 现场数据量（2775 商品 / 5864 流水）下扫描耗时被掩盖，但随单据量增长会线性劣化；
-- 发票类单据表按 goodsid 的过滤在删除守卫里是 4 个子查询连跑，放大效应明显。
--
-- 幂等说明：MariaDB 不支持 CREATE INDEX IF NOT EXISTS，
--   故用 information_schema.STATISTICS 判定 + PREPARE/EXECUTE。
--   判定口径：同名索引「已存在任意一列」即视为已建，避免重复创建报 1061。
-- ============================================================

-- 1) 商品：按分类筛选（高价值，前端列表页高频）
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_goods` ADD INDEX `idx_goods_category` (`categoryid`)',
  'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_goods'
    AND INDEX_NAME = 'idx_goods_category');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 出库单：按商品查（四账核对 / 商品删除引用守卫）
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD INDEX `idx_sales_goods` (`goodsid`, `isdelete`)',
  'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales'
    AND INDEX_NAME = 'idx_sales_goods');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3) 退库单：按商品查
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_salesback` ADD INDEX `idx_salesback_goods` (`goodsid`, `isdelete`)',
  'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_salesback'
    AND INDEX_NAME = 'idx_salesback_goods');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4) 退供单：按商品查
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_outport` ADD INDEX `idx_outport_goods` (`goodsid`, `isdelete`)',
  'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_outport'
    AND INDEX_NAME = 'idx_outport_goods');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 校验输出
SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND INDEX_NAME IN ('idx_goods_category','idx_sales_goods','idx_salesback_goods','idx_outport_goods')
GROUP BY TABLE_NAME, INDEX_NAME ORDER BY TABLE_NAME;
