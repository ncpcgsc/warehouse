-- ============================================================================
--  备品备件库存管理系统 — v1.4.8 升级脚本
--  主题：出库/退货区分发货仓位（部门）
--  适用：老库升级（全新安装请走 warehouse.sql + mysql/init_migrations.sql）
--  作者：sunlee    日期：2026-09-12
--
--  背景
--  ----
--  出库（bus_sales）与出库退货（bus_salesback）此前只记录「销售客户」，
--  不记录「货从哪个仓位发出」。库存扣减因此只能走"中心仓优先 + 按持有量级联
--  其它仓位"的自动分配策略 —— 单子能成功，但账面回答不了"这批货是哪个部门发的"，
--  部门成本核算无从谈起。
--
--  本次为两张单据表各增加一列 deptid：
--    NULL      = 自动分配（保持历史行为，兼容升级前的老单据与领料出库）
--    指定值    = 严格从该仓位扣减/回加，结存不足直接报错，不静默改换仓位
--
--  取值维度与 bus_stock.customer_id 一致（即 bus_customer.id），
--  总库(中心仓) = 999999 —— 与 transfer_stock_init.sql / GoodsServiceImpl 中的常量必须一致。
--
--  幂等性
--  ----
--  MariaDB 不支持 ADD COLUMN IF NOT EXISTS，故用 information_schema 判定 + PREPARE。
--  本脚本可重复执行，重复执行只会输出"已存在，跳过"。
-- ============================================================================

-- ---------------------------------------------------------------------------
-- 1) bus_sales.deptid —— 出库发货仓位
-- ---------------------------------------------------------------------------
SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME   = 'bus_sales'
                   AND COLUMN_NAME  = 'deptid');
SET @ddl := IF(@has_col = 0,
    'ALTER TABLE bus_sales ADD COLUMN deptid INT NULL COMMENT ''发货仓位(bus_customer.id,总库=999999);NULL=自动分配'' AFTER goodsid',
    'SELECT ''bus_sales.deptid 已存在，跳过'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------------
-- 2) bus_salesback.deptid —— 退货回仓仓位
--    与出库对称：从哪个仓位发的货，就退回哪个仓位，
--    否则部门结存会被「出库扣 A、退货加中心仓」悄悄转移。
-- ---------------------------------------------------------------------------
SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME   = 'bus_salesback'
                   AND COLUMN_NAME  = 'deptid');
SET @ddl := IF(@has_col = 0,
    'ALTER TABLE bus_salesback ADD COLUMN deptid INT NULL COMMENT ''回仓仓位(bus_customer.id,总库=999999);NULL=退回中心仓'' AFTER goodsid',
    'SELECT ''bus_salesback.deptid 已存在，跳过'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------------
-- 3) 索引 —— 支撑「按发货仓位 + 时间」统计出库量/额
--    单列 deptid 基数低、选择性差，故建组合索引 (deptid, salestime)。
--    幂等：先查 information_schema.STATISTICS 再决定是否创建。
-- ---------------------------------------------------------------------------
SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME   = 'bus_sales'
                   AND INDEX_NAME   = 'idx_sales_dept_time');
SET @ddl := IF(@has_idx = 0,
    'ALTER TABLE bus_sales ADD INDEX idx_sales_dept_time (deptid, salestime)',
    'SELECT ''idx_sales_dept_time 已存在，跳过'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE()
                   AND TABLE_NAME   = 'bus_salesback'
                   AND INDEX_NAME   = 'idx_salesback_dept_time');
SET @ddl := IF(@has_idx = 0,
    'ALTER TABLE bus_salesback ADD INDEX idx_salesback_dept_time (deptid, salesbacktime)',
    'SELECT ''idx_salesback_dept_time 已存在，跳过'' AS msg');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------------
-- 4) 自检
-- ---------------------------------------------------------------------------
SELECT '--- 列检查（应为 2 行）---' AS '' ;
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_COMMENT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND ((TABLE_NAME = 'bus_sales'     AND COLUMN_NAME = 'deptid')
    OR (TABLE_NAME = 'bus_salesback' AND COLUMN_NAME = 'deptid'));

SELECT '--- 索引检查（应为 2 行）---' AS '' ;
SELECT TABLE_NAME, INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS cols
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE()
  AND INDEX_NAME IN ('idx_sales_dept_time', 'idx_salesback_dept_time')
GROUP BY TABLE_NAME, INDEX_NAME;

SELECT '--- 存量单据的仓位分布（升级后全部为 NULL=自动分配）---' AS '' ;
SELECT 'bus_sales 总单数' AS metric, COUNT(*) AS cnt FROM bus_sales WHERE isdelete = 0
UNION ALL
SELECT 'bus_sales 已指定仓位', COUNT(*) FROM bus_sales WHERE isdelete = 0 AND deptid IS NOT NULL
UNION ALL
SELECT 'bus_salesback 总单数', COUNT(*) FROM bus_salesback WHERE isdelete = 0
UNION ALL
SELECT 'bus_salesback 已指定仓位', COUNT(*) FROM bus_salesback WHERE isdelete = 0 AND deptid IS NOT NULL;

SELECT '--- 两套账一致性（diff 必须为 0）---' AS '' ;
SELECT (SELECT COALESCE(SUM(number),0) FROM bus_goods) AS goods_total,
       (SELECT COALESCE(SUM(number),0) FROM bus_stock) AS stock_total,
       (SELECT COALESCE(SUM(number),0) FROM bus_goods)
     - (SELECT COALESCE(SUM(number),0) FROM bus_stock) AS diff;
