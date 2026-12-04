-- =============================================================
-- 备品备件库存管理系统 v1.3.5 金额精度迁移
-- 将金额/价格字段由 double 改为 decimal(12,2)，消除浮点精度误差。
-- 说明：double 存储的旧值在 ALTER 时由 MySQL 自动转换为 decimal，
--       已存在的近似值会被「定格」为最接近的两位小数（无法恢复原始精确值，
--       但后续新增数据将精确）。
-- 执行方式：对已部署环境的 warehouse 库执行一次即可（幂等，可重复执行）。
-- =============================================================

ALTER TABLE `bus_goods`             MODIFY COLUMN `price`         decimal(12,2) DEFAULT NULL;
ALTER TABLE `bus_inport`            MODIFY COLUMN `inportprice`   decimal(12,2) DEFAULT NULL;
ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `price`        decimal(12,2) DEFAULT 0;
ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `stock_amount` decimal(12,2) DEFAULT 0;
ALTER TABLE `bus_outport`           MODIFY COLUMN `outportprice`  decimal(12,2) DEFAULT NULL;
ALTER TABLE `bus_requisition_item`  MODIFY COLUMN `saleprice`     decimal(12,2) DEFAULT NULL;
ALTER TABLE `bus_salesback`         MODIFY COLUMN `salebackprice` decimal(12,2) DEFAULT NULL;
ALTER TABLE `bus_sales`             MODIFY COLUMN `saleprice`     decimal(12,2) DEFAULT NULL;
