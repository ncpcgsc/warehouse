-- 2026-07-21 为 bus_goods.productcode 增加唯一约束，从数据库层面杜绝重复商品编码。
-- 注意：若历史数据已存在重复 productcode，请先清理重复数据再执行本语句，否则会报 Duplicate entry 错误。
-- 应用层（GoodsController.checkProductCode / addGoods / updateGoods）已做去重校验，
-- 本唯一索引作为兜底，确保并发场景下的数据一致性。
ALTER TABLE `bus_goods` ADD UNIQUE KEY `uk_productcode` (`productcode`);
