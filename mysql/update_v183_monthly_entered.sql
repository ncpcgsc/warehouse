-- =====================================================================
-- v1.8.3 月度盘存明细新增「已录入实盘」标记列（P3-1 护栏）
-- =====================================================================
-- 【要解决的缺陷 P3-1】
--   建单时 bus_monthly_stocktake_item.realnumber 被**预填为账面快照** booknumber，
--   于是「人工点过数、且结果恰好与账面一致」与「根本没人点过数」在数据上**完全同形**。
--   而确认调账的公式是：
--       diff = realnumber − (booknumber + 期间净变动)
--   一旦没人点过数，diff 就恒等于 −期间净变动
--   → 把盘存日至确认日之间（通常 1~5 天）的合法出入库**全部反向冲销**。
--   实测口径：现场 2026-09 期间有 137 张入库单 + 208 张出库单，
--   误操作一次即把这批业务全部冲掉，且流水里留下 source_no='月度盘存#YYYY-MM' 的痕迹，
--   必须人工逐条辨认才能恢复。
--   公式本身没错 —— 错在系统分不清上面两种情形。
--
-- 【修法】新增 entered 标记，把「人工登记过」与「系统预填」分开：
--   entered = 0 → 未录入实盘（realnumber 是系统自动填的账面快照，不代表有人点过数）
--   entered = 1 → 已录入实盘（有人显式登记过该行）
--   确认调账只作用于 entered = 1 的行；未登记的商品一律跳过、库存分文不动。
--
-- 【默认值与回填】DEFAULT 0 = 未录入，是安全的一侧
--   （宁可漏调，不可错调：漏调可再盘一次，错调要人工翻流水恢复）。
--   **刻意不把存量行的 entered 回填为 1** —— 存量行无从判断当年是否真的点过数，
--   一律按「未录入」处理，宁可要求重新确认。
--
-- 【幂等】ADD COLUMN IF NOT EXISTS（MariaDB 10.0+ / MySQL 8.0.29+ 语法），可重复执行。
-- 【执行时机】老库升级必须执行；全新安装由 mysql/init_migrations.sql 第 13 节内置。
-- =====================================================================

ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `entered` tinyint(1) NOT NULL DEFAULT 0
  COMMENT '是否已录入实盘：0=未录入（realnumber 为系统预填的账面快照）1=人工登记过。确认调账只作用于 1'
  AFTER `realnumber`;

-- ===== 结果自检 =====
SELECT 'bus_monthly_stocktake_item.entered' AS 对象,
       COUNT(*) AS 列是否存在
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE()
  AND TABLE_NAME = 'bus_monthly_stocktake_item'
  AND COLUMN_NAME = 'entered'
UNION ALL
SELECT '存量行中 entered=1 的行数（应为 0：刻意不回填存量）',
       COUNT(*)
FROM bus_monthly_stocktake_item
WHERE entered = 1;
