-- ============================================================
-- update_v154_number_decimal.sql
-- v1.5.4：数量字段支持小数 —— 全部数量列 int → decimal(12,2)
--
-- 背景：Excel 台账存在小数计量（吨/米等），原 int 列被迫四舍五入。
-- 本脚本把两套账全链路的数量列统一为 decimal(12,2)，与金额 decimal(10,2)
-- 的两位小数口径一致，保证 SUM/change_number/after_number 无舍入误差。
--
-- 幂等性：MODIFY COLUMN 重复执行无副作用，可安全重复运行。
-- 适用：v1.5.3 及更早的老库；新库由新 warehouse.sql 种子直接带 decimal 定义。
-- ============================================================
USE warehouse;

ALTER TABLE bus_goods                MODIFY COLUMN number        decimal(12,2) NULL COMMENT '库存总量（两套账主账）';
ALTER TABLE bus_inport               MODIFY COLUMN number        decimal(12,2) NULL COMMENT '入库数量';
ALTER TABLE bus_outport              MODIFY COLUMN number        decimal(12,2) NULL COMMENT '退库数量';
ALTER TABLE bus_sales                MODIFY COLUMN number        decimal(12,2) NULL COMMENT '出库数量';
ALTER TABLE bus_salesback            MODIFY COLUMN number        decimal(12,2) NULL COMMENT '出库退货数量';
ALTER TABLE bus_stock                MODIFY COLUMN number        decimal(12,2) NOT NULL DEFAULT '0.00' COMMENT '部门结存数量';
ALTER TABLE bus_requisition_item     MODIFY COLUMN number        decimal(12,2) NULL COMMENT '领料数量';
ALTER TABLE bus_transfer_item        MODIFY COLUMN number        decimal(12,2) NULL COMMENT '调拨数量';
ALTER TABLE bus_transfer_item        MODIFY COLUMN bookstock     decimal(12,2) NULL COMMENT '建单时调出部门结存余额快照';
ALTER TABLE bus_stocktaking_item     MODIFY COLUMN booknumber    decimal(12,2) NULL DEFAULT '0.00' COMMENT '建单时账面数量快照';
ALTER TABLE bus_stocktaking_item     MODIFY COLUMN realnumber    decimal(12,2) NULL COMMENT '实盘数量';
ALTER TABLE bus_stocktaking_item     MODIFY COLUMN diffnumber    decimal(12,2) NULL COMMENT '差异 = 实盘 - 账面';
ALTER TABLE bus_stock_flow           MODIFY COLUMN change_number decimal(12,2) NOT NULL COMMENT '本次变动量（带符号）';
ALTER TABLE bus_stock_flow           MODIFY COLUMN after_number  decimal(12,2) NOT NULL COMMENT '本次变动后余额';
ALTER TABLE bus_stock_flow_archive   MODIFY COLUMN change_number decimal(12,2) NOT NULL COMMENT '本次变动量（带符号）';
ALTER TABLE bus_stock_flow_archive   MODIFY COLUMN after_number  decimal(12,2) NOT NULL COMMENT '本次变动后余额';
ALTER TABLE bus_inventory_snapshot   MODIFY COLUMN stock_quantity decimal(12,2) NULL DEFAULT '0.00' COMMENT '快照时库存数量';

-- ------------------------------------------------------------
-- 核验：全部数量列应为 decimal(12,2)
-- ------------------------------------------------------------
SELECT CONCAT(table_name, '.', column_name, ' -> ', column_type) AS changed_columns
FROM information_schema.columns
WHERE table_schema = 'warehouse' AND (
  (table_name IN ('bus_goods','bus_inport','bus_outport','bus_sales','bus_salesback',
                  'bus_stock','bus_requisition_item','bus_transfer_item')
   AND column_name IN ('number','bookstock'))
  OR (table_name IN ('bus_stock_flow','bus_stock_flow_archive')
      AND column_name IN ('change_number','after_number'))
  OR (table_name = 'bus_stocktaking_item'
      AND column_name IN ('booknumber','realnumber','diffnumber'))
  OR (table_name = 'bus_inventory_snapshot' AND column_name = 'stock_quantity'))
ORDER BY table_name, ordinal_position;
