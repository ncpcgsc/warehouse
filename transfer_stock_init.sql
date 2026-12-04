-- =============================================================
-- 调拨真实库存改造 · 部门结存(bus_stock) 幂等初始化脚本
-- 适用版本：v1.4.2 升级 / 全新安装后，对现场库执行一次即可
-- 特性：全部语句幂等，可重复执行；不会覆盖既有 bus_stock 数据
-- 执行方式（示例）：
--   D:\Dwarehouse\mariadb\bin\mysql.exe -uroot -p<密码> warehouse < transfer_stock_init.sql
-- =============================================================

-- 1) 幂等创建部门结存表
CREATE TABLE IF NOT EXISTS `bus_stock` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `goods_id` int(11) NOT NULL,
  `customer_id` int(11) NOT NULL,
  `number` int(11) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_goods_customer` (`goods_id`, `customer_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3;

-- 2) 幂等插入「总库(中心仓)」特殊部门（id=999999，远超现场 AUTO_INCREMENT，避免与业务客户冲突）
INSERT INTO `bus_customer` (`id`, `customername`, `available`)
SELECT 999999, '总库(中心仓)', 1
WHERE NOT EXISTS (SELECT 1 FROM `bus_customer` WHERE `id` = 999999);

-- 3) 幂等灌数：仅当 bus_stock 为空时，把现有全局库存按商品归入总库
--    部门间调拨不改变公司总量，故初始全部库存归属总库，后续由调拨在部门间零和转移
INSERT INTO `bus_stock` (`goods_id`, `customer_id`, `number`)
SELECT g.`id`, 999999, g.`number`
FROM `bus_goods` g
WHERE g.`number` > 0
  AND (SELECT COUNT(*) FROM `bus_stock`) = 0;
