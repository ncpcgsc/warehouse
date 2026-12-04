-- ============================================================
-- v1.7.3 盘点流水水位表（幂等，可重复执行）
-- 作用：以流水主键 MAX(id) 为「盘点期间净变动」窗口的精确边界，
--       消除秒级 DATETIME 时间窗的同秒歧义（左开漏补偿 / 左闭重复补偿）。
-- 老库：由 setup.bat 或手工执行本脚本；新库：init_migrations.sql 已内置同节。
-- ============================================================

CREATE TABLE IF NOT EXISTS `bus_stocktaking_watermark` (
  `stocktakingid` INT NOT NULL COMMENT '盘点单ID（与 bus_stocktaking.id 一对一）',
  `snap_flow_id` BIGINT NOT NULL COMMENT '建单快照时刻水位 MAX(bus_stock_flow.id)，之后的流水不在快照里',
  `submit_flow_id` BIGINT DEFAULT NULL COMMENT '提交时刻水位，提交时回填；NULL=未提交',
  PRIMARY KEY (`stocktakingid`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4
  COMMENT = '盘点单流水水位（期间变动窗口的精确边界，v1.7.3）';

-- 说明：历史盘点单不回填水位（无从考证当时的流水边界），审核时自动回退
-- 时间窗算法 (stocktime, submittime]，行为与升级前一致。
SELECT 'v1.7.3 水位表迁移完成' AS msg;
