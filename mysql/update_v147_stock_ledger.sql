-- =====================================================================
-- v1.4.7 库存变动流水账 + 盘点期间变动冲销 + 两套账一致性校正
-- =====================================================================
-- 【背景】本脚本修复两个 P1 级账实缺陷：
--
--   bug#1 盘点期间库存变动被吞（auditStocktaking）
--         原公式 diff = 实盘数 − 建单快照，而盘点从"建单"到"提交实盘数"之间
--         仍可能发生正常入库/出库/退库；这些变动已经反映在实盘数里，
--         却又被 diff 当成"盘盈/盘亏"二次入账，导致库存在账上被凭空增减。
--         正确公式 diff = 实盘数 − (建单快照 + 期间净变动)。
--         算"期间净变动"必须有账本 —— 本系统此前没有任何库存流水表，
--         所以第一步先建账。
--
--   bug#2 两套账永久漂移（bus_goods.number 与 bus_stock）
--         bus_goods.number 是"公司总量"，bus_stock 是"库存的部门分布"，
--         恒等式 SUM(bus_stock.number) == SUM(bus_goods.number) 本应始终成立。
--         但 bus_stock 只被调拨(moveOut/moveIn)修改，入库/出库/退库/盘点调账
--         全部只改 bus_goods.number 而不触碰 bus_stock —— 恒等式被破坏，
--         且 breach 会随时间累积。
--         危害：调拨 moveOut 的 `number >= #{number}` 守卫读的是 bus_stock，
--         当总库结存虚高时守卫会放行"实际已无货"的调拨（超发）。
--         现场实测：SUM(bus_goods.number)=11377，SUM(bus_stock.number)=11437，
--         总库 999999 虚高 60 件，且 27 个商品只有 25 行结存。
--
-- 【本脚本动作】
--   1) 新建 bus_stock_flow 库存变动流水账（时间窗聚合的账本基础）
--   2) bus_stocktaking 增加 submittime —— 实盘数冻结时刻，作为期间变动窗口右端
--   3) 校正总库(999999)结存，令恒等式重新成立
--   4) 清理商品已不存在的孤儿结存行
--
-- 【幂等】可重复执行：CREATE TABLE IF NOT EXISTS / information_schema 判列 /
--         INSERT IGNORE / 校正语句本身幂等（按绝对值重算，非增量累加）
--
-- 【执行时机】老库升级：停应用 → 跑本脚本 → 换 jar → 起应用
--             全新安装：由 mysql/init_migrations.sql 内置同等结构，无需本脚本
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 库存变动流水账
-- ---------------------------------------------------------------------
-- 设计要点：
--   * 只记"带符号变动量 + 变动后余额"，变动前余额可由 after − change 推出，
--     少存一列以减少每笔出入库的写入放大。
--   * idx_goods_time (goods_id, operatetime) 服务于"某商品在时间窗内的净变动"
--     聚合（盘点期间变动冲销的核心查询）。
--   * 全部通过 GoodsServiceImpl#adjustStock 唯一收口写入，业务表无需各自埋点。
CREATE TABLE IF NOT EXISTS `bus_stock_flow` (
  `id`            INT(11)      NOT NULL AUTO_INCREMENT,
  `goods_id`      INT(11)      NOT NULL                COMMENT '商品ID（bus_goods.id）',
  `change_type`   VARCHAR(32)  NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` INT(11)      NOT NULL                COMMENT '变动数量（带符号，正入负出）',
  `after_number`  INT(11)      NOT NULL                COMMENT '本次变动后的 bus_goods.number',
  `source_no`     VARCHAR(64)  DEFAULT NULL            COMMENT '来源单号/单据ID，便于追溯',
  `operateperson` VARCHAR(64)  DEFAULT NULL            COMMENT '操作人',
  `operatetime`   DATETIME     NOT NULL                COMMENT '变动时刻（期间变动窗口判定依据）',
  `remark`        VARCHAR(255) DEFAULT NULL            COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_goods_time` (`goods_id`, `operatetime`),
  KEY `idx_type_time`  (`change_type`, `operatetime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存变动流水账（bus_goods.number 的每一次变动）';

-- ---------------------------------------------------------------------
-- 2. bus_stocktaking 增加 submittime
-- ---------------------------------------------------------------------
-- 原 claimSubmit 把 stocktime 覆盖为"提交时刻"，建单时间随之丢失，
-- 且无法区分"建单时间"与"实盘数冻结时间"两个语义。
-- 现拆开：stocktime 恒为建单时间，submittime 为提交（实盘冻结）时刻。
-- 历史数据兼容：已提交/已审核的老单 submittime 为 NULL，代码回退用 stocktime
-- （老单的 stocktime 正是被覆盖后的提交时刻，语义恰好正确）。
SET @col_exists := (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE()
    AND TABLE_NAME   = 'bus_stocktaking'
    AND COLUMN_NAME  = 'submittime'
);
SET @ddl := IF(@col_exists = 0,
  'ALTER TABLE `bus_stocktaking` ADD COLUMN `submittime` DATETIME NULL COMMENT ''实盘数冻结（提交）时刻，盘点期间变动窗口右端'' AFTER `stocktime`',
  'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------
-- 3. 两套账一致性校正
-- ---------------------------------------------------------------------
-- 3.1 清理孤儿行：商品已物理删除（或已逻辑删除）却仍留在结存表里
--     残留行会让 SUM(bus_stock) 大于实际，必须先清掉
DELETE bs FROM `bus_stock` bs
LEFT JOIN `bus_goods` g ON g.id = bs.goods_id AND g.isdelete = 0
WHERE g.id IS NULL;

-- 3.2 为每个有效商品补齐总库(999999)结存行（缺失时先插 0）
INSERT IGNORE INTO `bus_stock` (`goods_id`, `customer_id`, `number`)
SELECT g.id, 999999, 0 FROM `bus_goods` g WHERE g.isdelete = 0;

-- 3.3 重算总库余额 = 商品总量 − 其它部门已持有量
--     用派生表包一层，规避 MariaDB "不能在 UPDATE 的子查询中引用被更新表" 限制。
--
--     【为什么不钳到 0】原实现写法为 GREATEST(0, ...)，实测发现会把"负库存商品"的
--     总库结存强行抬到 0，反而让恒等式 SUM(bus_stock) == SUM(bus_goods.number) 差出
--     恰好等于欠账量的缺口（现场商品27 的 number = -60，导致差额 60）。
--     负结存在业务上是"欠账/超发"的显式表达，钳零等于把它伪装成"刚好没有"，
--     既掩盖了脏数据，又让两套账对不上。故此处如实保留负值 —— 恒等式严格成立，
--     且资产为负的商品在调拨/出库时会被余额守卫自然拒绝（本来就是没货）。
--     3.4 会把这些商品单独列出来，提示人工核对。
UPDATE `bus_stock` bs
JOIN `bus_goods` g ON g.id = bs.goods_id
SET bs.number = COALESCE(g.number, 0) - COALESCE((
        SELECT SUM(s2.number) FROM (SELECT goods_id, customer_id, number FROM `bus_stock`) s2
        WHERE s2.goods_id = bs.goods_id AND s2.customer_id <> 999999
      ), 0)
WHERE bs.customer_id = 999999 AND g.isdelete = 0;

-- 3.4 负库存商品清单（需人工核对；正常情况下应为空结果）
--     这些商品的账面总量为负，通常源于历史超发或漏记入库。本脚本不做业务判断，
--     只如实标注，避免"自动修正"掩盖真实业务问题。
SELECT bs.goods_id,
       g.goodsname,
       bs.number AS center_balance_negative,
       g.number  AS goods_total_negative
FROM `bus_stock` bs
JOIN `bus_goods` g ON g.id = bs.goods_id
WHERE bs.customer_id = 999999 AND (bs.number < 0 OR g.number < 0)
ORDER BY g.number;

-- ---------------------------------------------------------------------
-- 4. 校正结果自检（执行后可人工核对，正常应为 diff = 0）
-- ---------------------------------------------------------------------
SELECT
  (SELECT COALESCE(SUM(number), 0) FROM bus_goods WHERE isdelete = 0) AS goods_total,
  (SELECT COALESCE(SUM(bs.number), 0) FROM bus_stock bs
     JOIN bus_goods g ON g.id = bs.goods_id AND g.isdelete = 0)          AS stock_total,
  (SELECT COALESCE(SUM(bs.number), 0) FROM bus_stock bs
     JOIN bus_goods g ON g.id = bs.goods_id AND g.isdelete = 0)
    - (SELECT COALESCE(SUM(number), 0) FROM bus_goods WHERE isdelete = 0) AS diff_must_be_zero;
