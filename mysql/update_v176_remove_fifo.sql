-- =====================================================================
-- v1.8.0 移除 FIFO 分批出库 —— 下线「批次台账」菜单与 stockBatch:view 权限
-- 对应代码改动：删除 FifoProperties / FifoAllocation / StockBatchController /
--              IStockBatchService / StockBatchServiceImpl / StockBatchMapper /
--              StockBatch 实体、application.yml 的 fifo.enabled 开关、
--              前端批次台账页面与路由；出库恢复"一次出库一行"。
--
-- 【为什么必须跑】
--   批次台账页面（/business/stock-batch）已随 FIFO 一起删除。若菜单项与权限码仍留在库里：
--     ① 用户点「批次台账」会因前端页面不存在而 404（死链）；
--     ② 前端路由权限表也已删除该条目，即便手工输入 URL 也进不去，菜单形同虚设。
--   老库若从未插入过（v1.7.0 迁移的 INSERT IGNORE 因主键区被占用而跳过），
--   本脚本命中 0 行即结束 —— 幂等，可安全重复执行。
--
-- 【本脚本明确不做的事（数据安全红线）】
--   ✗ 不 DROP bus_stock_batch 表
--   ✗ 不删除 bus_stock_batch 的任何数据行（历史批次成本留档）
--   ✗ 不删除 bus_sales 的 batch_id / batch_no / cost_price / group_no 四列
--   ✗ 不修改任何出入库单据、库存、结存、流水
--   理由：用户明确选择"移除功能、保留表结构与历史数据"，且历史拆分单据的
--         批次溯源信息仍需可查（出库列表接口仍会返回这些列的历史值）。
--
-- 【执行】
--   mysql -uroot -p123456 warehouse < update_v176_remove_fifo.sql
--   新库无需执行：init_migrations.sql 已不再插入这批菜单与权限（见其第 10.2 节）。
-- =====================================================================

-- 1. 先删角色授权行
--    sys_role_permission.pid 有指向 sys_permission(id) 的外键（sys_role_permission_ibfk_1），
--    必须先删授权、再删权限行，否则外键会拦住删除。
DELETE rp FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE p.percode LIKE 'stockBatch%';

-- 2. 再删菜单行与权限行（type='menu' 与 'permission' 各一行，都用同一个 percode）
DELETE FROM `sys_permission` WHERE percode LIKE 'stockBatch%';

-- =====================================================================
-- 3. 自检：期望 left_permissions = 0、left_grants = 0，
--    而 kept_batch_rows / kept_batch_cols / stock_goods 均应 > 0（证明留档数据未被误删）
-- =====================================================================
SELECT
  (SELECT COUNT(*) FROM `sys_permission` WHERE percode LIKE 'stockBatch%')                AS left_permissions,
  (SELECT COUNT(*) FROM `sys_role_permission` rp
     LEFT JOIN `sys_permission` p ON p.id = rp.pid
     WHERE p.percode LIKE 'stockBatch%')                                                   AS left_grants,
  (SELECT COUNT(*) FROM `bus_stock_batch`)                                                 AS kept_batch_rows,
  (SELECT COUNT(*) FROM information_schema.COLUMNS
     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales'
       AND COLUMN_NAME IN ('batch_id','batch_no','cost_price','group_no'))                 AS kept_batch_cols,
  (SELECT COUNT(*) FROM `bus_goods` WHERE isdelete = 0 AND IFNULL(`number`, 0) > 0)        AS stock_goods,
  (SELECT COUNT(*) FROM `sys_permission` WHERE percode LIKE 'stocktaking%')                AS stocktaking_perms_kept;
