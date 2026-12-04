-- ============================================================
-- update_v156_money_decimal4.sql
-- v1.5.6：金额/价格精度升级 decimal(10,2)/(12,2) → decimal(12,4)
--
-- 入库价格、出库价格、库存均价（商品价格）与各金额字段统一 4 位小数；
-- 与 v1.5.5 的数量 decimal(12,4) 配套：数量(4位) × 单价 → 金额无损 4 位。
--
-- 幂等性：MODIFY COLUMN 重复执行无副作用，可安全重复运行。
-- 适用：v1.5.5（金额 2 位）老库；新库由 warehouse.sql 种子直接带 decimal(12,4)。
-- ============================================================
USE warehouse;

ALTER TABLE bus_goods                MODIFY COLUMN price          decimal(12,4) NULL COMMENT '商品单价（入库价/库存均价）';
ALTER TABLE bus_inport               MODIFY COLUMN inportprice    decimal(12,4) NULL COMMENT '入库单价';
ALTER TABLE bus_outport              MODIFY COLUMN outportprice   decimal(12,4) NULL COMMENT '退库单价';
ALTER TABLE bus_sales                MODIFY COLUMN saleprice      decimal(12,4) NULL COMMENT '出库单价';
ALTER TABLE bus_salesback            MODIFY COLUMN salebackprice  decimal(12,4) NULL COMMENT '出库退货单价';
ALTER TABLE bus_requisition_item     MODIFY COLUMN saleprice      decimal(12,4) NULL COMMENT '领料单价';
ALTER TABLE bus_inventory_snapshot   MODIFY COLUMN price          decimal(12,4) NULL DEFAULT '0.0000' COMMENT '快照时单价（库存均价）';
ALTER TABLE bus_inventory_snapshot   MODIFY COLUMN stock_amount   decimal(12,4) NULL DEFAULT '0.0000' COMMENT '快照时库存金额 = 数量 × 单价';

-- ------------------------------------------------------------
-- 核验：全部金额/价格列应为 decimal(12,4)
-- ------------------------------------------------------------
SELECT CONCAT(table_name, '.', column_name, ' -> ', column_type) AS changed_columns
FROM information_schema.columns
WHERE table_schema = 'warehouse' AND (
  (table_name IN ('bus_goods','bus_inport','bus_outport','bus_sales',
                  'bus_salesback','bus_requisition_item')
   AND column_name IN ('price','inportprice','outportprice','saleprice','salebackprice'))
  OR (table_name = 'bus_inventory_snapshot'
      AND column_name IN ('price','stock_amount')))
ORDER BY table_name, ordinal_position;
