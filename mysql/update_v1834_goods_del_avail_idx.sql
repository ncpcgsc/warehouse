-- =====================================================================
-- v1.8.34：bus_goods 补 (isdelete, available) 复合索引（幂等，可重复执行）
--
-- 背景（v1.8.34 全项目代码审查 P2-10）：
--   bus_goods 是全系统引用最频繁的主数据表，但仅 4 个索引
--   （PRIMARY / uk_productcode / FK providerid / idx_goods_category）。
--   以下高频查询均带 `isdelete = 0 AND available = ?` 组合条件，全部走全表扫描：
--     1) GoodsController.loadDashboardStats —— 两条统计计数（首屏 dashboard）
--     2) 商品列表分页 / 商品选择弹窗（GoodsPickerDialog）
--     3) selectForDropdown / selectCurrentStockForOutbound 等 Mapper 查询
--   逻辑删行与活跃行同表存放（2774 活跃 + 软删行），随时间推移扫描劣化放大。
--
-- 索引设计：(isdelete, available) 低基数在前用于等值过滤，覆盖全部上述组合。
--
-- 幂等说明：MariaDB 不支持 CREATE INDEX IF NOT EXISTS，
--   用 information_schema.STATISTICS 判定 + PREPARE/EXECUTE。
-- ============================================================

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_goods` ADD INDEX `idx_goods_del_avail` (`isdelete`, `available`)',
  'DO 0')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_goods'
    AND INDEX_NAME = 'idx_goods_del_avail');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
