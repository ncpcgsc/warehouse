-- ============================================================
-- update_v157_amount_decimal3.sql
-- v1.5.7：金额精度统一 3 位小数（入库金额/出库金额/库存金额）
--
-- 价格（入库价/出库价/库存均价）与数量保持 decimal(12,4) 不变；
-- 金额 = 数量 × 价格，仅在落库与展示环节舍入 3 位。
--
-- 幂等性：MODIFY COLUMN 重复执行无副作用，可安全重复运行。
-- 适用：v1.5.6 老库；新库由 warehouse.sql 种子直接带 decimal(12,3)。
-- ============================================================
USE warehouse;

ALTER TABLE bus_inventory_snapshot
    MODIFY COLUMN stock_amount decimal(12,3) NULL DEFAULT '0.000' COMMENT '快照时库存金额 = 数量 × 单价（3 位）';

-- ------------------------------------------------------------
-- 核验：金额列应为 decimal(12,3)；价格/数量列保持 decimal(12,4)
-- ------------------------------------------------------------
SELECT CONCAT(table_name, '.', column_name, ' -> ', column_type) AS check_columns
FROM information_schema.columns
WHERE table_schema = 'warehouse' AND (
  (table_name = 'bus_inventory_snapshot' AND column_name IN ('price','stock_amount','stock_quantity'))
  OR (table_name = 'bus_goods' AND column_name IN ('price','number')))
ORDER BY table_name, ordinal_position;
