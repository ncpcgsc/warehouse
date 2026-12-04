-- =====================================================================
-- v1.8.2 月度盘存表扩展为「月度进销存汇总表」
-- =====================================================================
-- 【需求】月度盘存表需按商品给出 16 列进销存指标：
--   产品编码 / 产品名称 / 规格型号 / 单位 / 存放位置 / 最低库存 /
--   入库数量 / 入库均价 / 入库金额 /
--   出库数量 / 出库均价 / 出库金额 /
--   库存数量 / 库存金额 / 库存预警 / 加权平均出库价格
--   并保留原有 4 列盘存登记：账面库存数量 / 实际盘存数量 / 盘盈盘亏数量 / 差异原因
--
-- 【为什么建单时快照落库，而不是查询时实时算】
--   月度盘存是**月末留档**。若实时算，用户在 10 月补录一张 9 月的入库单，
--   已确认的 9 月盘存表数值就会变 —— 留档表不能随事后补录而变。
--   故在 generateMonthlyTake 时一次性固化到明细行。
--
-- 【口径】
--   入库数量/金额：不含期初（paytype='期初' 是历史存量导入，非当期采购）
--   出库数量/金额：净额 = 出库 − 退库
--   入库均价：AVG(入库单价) 算术平均       出库均价：AVG(出库单价) 算术平均
--   加权平均出库价格：出库金额 ÷ 出库数量（加权平均）★ 与「出库均价」不是同一个数，两列都保留
--   库存金额：库存数量 × 商品档案价（与"现有库存报表"同口径）
--   库存预警：库存数量 ≤ 最低库存 → 1，否则 0
--
-- 【幂等】ADD COLUMN IF NOT EXISTS（MariaDB 10.0+ / MySQL 8.0.29+ 语法），可重复执行。
-- 【执行时机】老库升级必须执行；全新安装由 mysql/init_migrations.sql 第 12 节内置。
-- =====================================================================

-- ===== 1. bus_goods 新增「存放位置」 =====
-- 此前该信息被拼在 description 里（导入脚本注释原文：
-- "产品单位/存放位置：bus_goods 无对应字段，记入 description"），现独立成列。
-- 存量数据回填见 mysql/backfill_goods_location_2026.sql。
ALTER TABLE `bus_goods`
  ADD COLUMN IF NOT EXISTS `stocklocation` varchar(64) DEFAULT NULL COMMENT '存放位置（材料库/闲置库/劳保库）' AFTER `goodspackage`;

-- ===== 2. bus_monthly_stocktake_item 新增进销存快照列 =====
-- 2.1 商品档案快照
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `stocklocation` varchar(64)   DEFAULT NULL COMMENT '存放位置（盘存日快照）' AFTER `goodspackage`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `dangernum`     int(11)       DEFAULT NULL COMMENT '最低库存/预警下限（盘存日快照，取 bus_goods.dangernum）' AFTER `stocklocation`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `price`         decimal(12,6) DEFAULT NULL COMMENT '商品档案价（盘存日快照，用于计算库存金额）' AFTER `dangernum`;

-- 2.2 本期入库（不含期初）
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `in_number`     decimal(12,4) DEFAULT NULL COMMENT '本期入库数量（不含期初）' AFTER `price`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `in_avg_price`  decimal(12,6) DEFAULT NULL COMMENT '本期入库均价=AVG(入库单价) 算术平均' AFTER `in_number`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `in_amount`     decimal(12,2) DEFAULT NULL COMMENT '本期入库金额=Σ(数量×单价)' AFTER `in_avg_price`;

-- 2.3 本期出库（净额 = 出库 − 退库）
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `out_number`    decimal(12,4) DEFAULT NULL COMMENT '本期出库净数量=出库−退库' AFTER `in_amount`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `out_avg_price` decimal(12,6) DEFAULT NULL COMMENT '本期出库均价=AVG(出库单价) 算术平均（不含退库）' AFTER `out_number`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `out_amount`    decimal(12,2) DEFAULT NULL COMMENT '本期出库净金额=出库−退库' AFTER `out_avg_price`;

-- 2.4 期末库存
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `stock_amount`  decimal(12,2) DEFAULT NULL COMMENT '库存金额=库存数量×商品档案价' AFTER `out_amount`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `stock_alert`   int(11)       DEFAULT NULL COMMENT '库存预警：1=库存数量≤最低库存 0=正常' AFTER `stock_amount`;
ALTER TABLE `bus_monthly_stocktake_item`
  ADD COLUMN IF NOT EXISTS `avg_out_price` decimal(12,6) DEFAULT NULL COMMENT '加权平均出库价格=出库金额÷出库数量（用已舍入列复算，保证与展示的两列自洽）' AFTER `stock_alert`;

-- ===== 3. 结果自检 =====
SELECT 'bus_goods.stocklocation' AS 对象,
       COUNT(*) AS 列是否存在
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_goods' AND COLUMN_NAME = 'stocklocation'
UNION ALL
SELECT 'bus_monthly_stocktake_item 进销存列数（应为 12）',
       COUNT(*)
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_monthly_stocktake_item'
  AND COLUMN_NAME IN ('stocklocation','dangernum','price',
                      'in_number','in_avg_price','in_amount',
                      'out_number','out_avg_price','out_amount',
                      'stock_amount','stock_alert','avg_out_price');
