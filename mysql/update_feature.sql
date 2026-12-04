-- 2026-05-27 为 bus_goods 表新增 attribute（附加属性）字段
ALTER TABLE `bus_goods` ADD COLUMN `attribute` varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL AFTER `available`;

-- 2026-07-21 为 bus_goods 表新增 isdelete（逻辑删除标记），与 bus_inport/sales 等表保持一致，
-- 使商品主档删除也走软删除，统一删除策略、保留历史。
ALTER TABLE `bus_goods` ADD COLUMN `isdelete` int NOT NULL DEFAULT 0 AFTER `categoryid`;
