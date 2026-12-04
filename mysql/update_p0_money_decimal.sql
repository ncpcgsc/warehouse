-- ============================================================
-- P0 金额字段类型修正：double/double(x,2) → decimal(10,2)
-- 在 warehouse.sql 主数据导入后、其他增量迁移之后执行（可重复执行，幂等）
--
-- 背景：MySQL/MariaDB 的 double 为二进制浮点，无法精确表示 0.1 类十进制
-- 金额，累计计算会产生分位误差；double(10,2) 仅是显示宽度约束，
-- 底层仍是二进制浮点（MySQL 8.0.17+ 已废弃该写法）。
-- 金额字段统一修正为 decimal(10,2)（精确十进制，与后端 BigDecimal 对应）。
--
-- 执行方式（在 D:\Dwarehouse 目录下）：
--   mariadb\bin\mariadb.exe --defaults-extra-file=<认证文件> warehouse < mysql\update_p0_money_decimal.sql
-- 或登录 mariadb 客户端后：source D:/Dwarehouse/mysql/update_p0_money_decimal.sql
--
-- ⚠️ 执行前请先备份数据库（backup.bat），MODIFY 会按四舍五入转换存量数据。
-- ============================================================

-- 1. 商品成本价（全系统价格源头）
ALTER TABLE `bus_goods`
    MODIFY COLUMN `price` decimal(10,2) DEFAULT NULL COMMENT '成本价';

-- 2. 入库单价
ALTER TABLE `bus_inport`
    MODIFY COLUMN `inportprice` decimal(10,2) DEFAULT NULL COMMENT '入库单价';

-- 3. 采购退货单价（原 double(10,2)）
ALTER TABLE `bus_outport`
    MODIFY COLUMN `outportprice` decimal(10,2) DEFAULT NULL COMMENT '退货单价';

-- 4. 出库退回单价（原 double(10,2)）
ALTER TABLE `bus_salesback`
    MODIFY COLUMN `salebackprice` decimal(10,2) DEFAULT NULL COMMENT '退回单价';

-- 5. 出库申请明细·出库价（update_requisition.sql 引入时误用 double）
ALTER TABLE `bus_requisition_item`
    MODIFY COLUMN `saleprice` decimal(10,2) DEFAULT NULL COMMENT '出库价(默认取成本价)';

-- 6. 库存快照表·单价与库存金额（init_migrations.sql 引入）
ALTER TABLE `bus_inventory_snapshot`
    MODIFY COLUMN `price` decimal(10,2) DEFAULT 0 COMMENT '单价',
    MODIFY COLUMN `stock_amount` decimal(10,2) DEFAULT 0 COMMENT '库存金额';

-- （bus_sales.saleprice 建表时已是 decimal(10,2)，无需修改）

-- ============================================================
-- 验证：列出全部金额相关字段的最终类型，应全部为 decimal
-- ============================================================
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND (COLUMN_NAME IN ('price','inportprice','outportprice','saleprice','salebackprice','stock_amount','amount')
       OR COLUMN_NAME LIKE '%price%' OR COLUMN_NAME LIKE '%amount%')
ORDER BY TABLE_NAME, COLUMN_NAME;
