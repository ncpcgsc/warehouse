-- =====================================================================
-- v1.8.6 下线「月度盘存」—— 删除菜单与 monthlyStocktake:* 权限码
-- 对应代码改动：删除 MonthlyStocktakeScheduler / MonthlyStocktakeController /
--              IMonthlyStocktakeService / MonthlyStocktakeServiceImpl /
--              MonthlyStocktake(Item) 实体与 Mapper / MonthlyTakeStatusEnum、
--              SaTokenConfigure 白名单与 SPECIAL_ACTIONS 条目、
--              前端页面/路由/API（同步重建）。
-- 库存快照（inventorySnapshot，行 282~285）【保留】，调度升级为
--   「月末 23:55 准点生成 + 次日 00:40 补检 + 启动补检」三入口。
--
-- 【为什么必须跑】
--   月度盘存页面（/business/monthly-stocktake）已随模块删除。若菜单项与
--   权限码仍留在库里：
--     ① 用户点「月度盘存」菜单会因前端页面不存在而白屏（死链）；
--     ② 后端 /monthlyStocktake/** 接口已删除（404），残留权限码无对应实体。
--   老库若从未插入过（早期迁移 INSERT IGNORE 被跳过），本脚本命中 0 行即结束
--   —— 幂等，可安全重复执行。
--
-- 【本脚本明确不做的事（数据安全红线）】
--   ✗ 不 DROP bus_monthly_stocktake / bus_monthly_stocktake_item 表
--   ✗ 不删除两表的任何数据行（历史盘存留档，删商品守卫仍按其计数）
--   ✗ 不修改任何出入库单据、库存、结存、流水
--   ✗ 不动库存快照的菜单/权限行（282~285）与 bus_inventory_snapshot 数据
--   理由：口径同 v1.8.0 移除 FIFO——「移除功能、保留表结构与历史数据」。
--   逻辑删商品引用计数守卫（GoodsMapper#countGoodsReferencesByGoodsId）
--   仍统计 bus_monthly_stocktake_item，历史引用继续拦截删商品。
--
-- 【执行】
--   mariadb -uroot -p123456 warehouse < update_v186_remove_monthly_stocktake.sql
--   新库无需执行：init_migrations.sql 已不再插入这批菜单与权限（§9.1/§9.2/§14.4 已移除）。
-- =====================================================================

-- 1. 先删角色授权行
--    sys_role_permission.pid 有指向 sys_permission(id) 的外键，
--    必须先删授权、再删权限行，否则外键会拦住删除。
DELETE rp FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE p.percode LIKE 'monthlyStocktake%';

-- 2. 再删菜单行与权限行（type='menu' 一行 + 'permission' 六行，共用 monthlyStocktake 前缀）
DELETE FROM `sys_permission` WHERE percode LIKE 'monthlyStocktake%';

-- =====================================================================
-- 3. 自检：期望 left_permissions = 0、left_grants = 0，
--    kept_mst_rows 应 > 0（历史盘存留档未被误删）、
--    snapshot_rows / snapshot_perms 应 > 0（库存快照完好）、stock_goods > 0
-- =====================================================================
SELECT
  (SELECT COUNT(*) FROM `sys_permission` WHERE percode LIKE 'monthlyStocktake%')          AS left_permissions,
  (SELECT COUNT(*) FROM `sys_role_permission` rp
     LEFT JOIN `sys_permission` p ON p.id = rp.pid
     WHERE p.percode LIKE 'monthlyStocktake%')                                            AS left_grants,
  (SELECT COUNT(*) FROM `bus_monthly_stocktake`)                                          AS kept_mst_rows,
  (SELECT COUNT(*) FROM `bus_monthly_stocktake_item`)                                     AS kept_mst_item_rows,
  (SELECT COUNT(*) FROM `bus_inventory_snapshot`)                                         AS snapshot_rows,
  (SELECT COUNT(*) FROM `sys_permission` WHERE percode LIKE 'inventorySnapshot%')         AS snapshot_perms_kept,
  (SELECT COUNT(*) FROM `bus_goods` WHERE isdelete = 0 AND IFNULL(`number`, 0) > 0)       AS stock_goods;
