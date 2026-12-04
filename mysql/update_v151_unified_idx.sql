-- =====================================================================
-- v1.5.1 万能查询复合索引（老库升级脚本，幂等可重复执行）
-- 新库由 init_migrations.sql 第 7 节直接建出，两者保持同一写法。
--
-- 背景：ReportMapper 的统一查询（countInportUnified / queryUnifiedTransactions）
--   入库分支 WHERE goodsid=? AND inporttime>=? AND inporttime<?，
--   出库分支 WHERE customerid=? AND salestime>=? AND salestime<?。
--   此前 bus_inport/bus_sales 只有 goodsid/customerid 单列索引与时间单列索引，
--   等值 + 范围组合无法被单一索引完全覆盖（索引合并或范围退化）。
--   复合索引按「等值列在前、范围列在后」排列即可稳定走 range。
-- =====================================================================

-- MariaDB 12.2 支持 CREATE INDEX IF NOT EXISTS（与 init_migrations.sql 先例一致）
CREATE INDEX IF NOT EXISTS `idx_inport_goods_time` ON `bus_inport` (`goodsid`, `inporttime`);
CREATE INDEX IF NOT EXISTS `idx_sales_cust_time`  ON `bus_sales`  (`customerid`, `salestime`);

SELECT 'v1.5.1 复合索引核验：' AS msg
  UNION ALL
SELECT CONCAT('  bus_inport.idx_inport_goods_time = ',
              COUNT(*)) FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'bus_inport' AND index_name = 'idx_inport_goods_time'
  UNION ALL
SELECT CONCAT('  bus_sales.idx_sales_cust_time = ',
              COUNT(*)) FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'bus_sales' AND index_name = 'idx_sales_cust_time';
