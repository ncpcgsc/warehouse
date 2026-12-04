-- =====================================================================
-- v1.7.0 库存批次账（bus_stock_batch）+ FIFO 出库批次拆分 —— 历史全量建账
-- =====================================================================
-- 【功能】出库按先进先出（FIFO）匹配入库批次：同一商品多次入库且价格不一致时，
--         单次出库超过最早批次可用量则自动拆成多条出库明细，每条独立记录
--         入库批次 / 入库成本价 / 售价 / 数量，并同步扣减各批次余量。
--
-- 【表职责】
--   bus_goods.number / bus_stock  → 数量账（不改造）
--   bus_stock_batch              → 成本账（本次新增，FIFO 维度）
--   强不变量：SUM(bus_stock_batch.remain_number) == bus_goods.number
--
-- 【口径决策（2026-10-03）】
--   ① 售价沿用档案价（用户已对账的月度汇总数字不变），批次成本写入新列 cost_price；
--   ② 库存报表金额两列并存（stockValue 档案价 + 新增批次剩余成本）；
--   ③ 历史数据全量建账（旧库存无批次则 FIFO 是假的）；
--   ④ fifo.enabled 开关默认 false，关闭时行为与改造前完全一致，可随时回滚。
--
-- 【幂等】CREATE TABLE IF NOT EXISTS + INSERT IGNORE，可重复执行。
--         建账 INSERT 使用 NOT EXISTS 守卫，重复执行不会产生重复批次。
-- 【执行时机】老库升级必须执行；全新安装由 mysql/init_migrations.sql 第 10 节内置
--         （新库为全新空库，无需历史建账）。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 批次账表
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `bus_stock_batch` (
  `id`            int(11)      NOT NULL AUTO_INCREMENT COMMENT '批次ID',
  `goods_id`      int(11)      NOT NULL                COMMENT '商品ID(bus_goods.id)',
  `customer_id`   int(11)      NOT NULL DEFAULT 999999  COMMENT '仓位(bus_customer.id，中心仓=999999)',
  `inport_id`     int(11)               DEFAULT NULL    COMMENT '来源入库单ID(bus_inport.id)；差额调整批次为NULL',
  `batch_no`      varchar(64)  NOT NULL                COMMENT '批次号(IN+入库单ID+商品ID)',
  `in_price`      decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '入库单价(该批次成本价)',
  `in_number`     decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '入库数量',
  `remain_number` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '剩余可用数量',
  `in_time`       datetime     NOT NULL                COMMENT '入库时间(FIFO 排序键)',
  `create_time`   datetime     NOT NULL                COMMENT '建批时间',
  `remark`        varchar(255)          DEFAULT NULL    COMMENT '备注/来源说明',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_no` (`batch_no`),
  KEY `idx_goods_time`   (`goods_id`, `in_time`),
  KEY `idx_goods_remain` (`goods_id`, `customer_id`, `remain_number`),
  KEY `idx_inport`       (`inport_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存批次账(FIFO 成本维度)';

-- ---------------------------------------------------------------------
-- 2. 出库单表补列（batch_id / batch_no / cost_price / group_no）
--    幂等加列：MariaDB 不支持 ADD COLUMN IF NOT EXISTS，
--    用 information_schema 判定 + PREPARE/EXECUTE（项目既有惯例）
-- ---------------------------------------------------------------------
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `batch_id` int(11) DEFAULT NULL COMMENT ''消耗的入库批次ID'' AFTER `deptid`',
  'SELECT ''bus_sales.batch_id 已存在'' AS msg')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'batch_id');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `batch_no` varchar(64) DEFAULT NULL COMMENT ''批次号(冗余，避免每行回表)'' AFTER `batch_id`',
  'SELECT ''bus_sales.batch_no 已存在'' AS msg')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'batch_no');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `cost_price` decimal(12,4) DEFAULT NULL COMMENT ''批次成本价(FIFO结转成本；与saleprice售价严格分工)'' AFTER `batch_no`',
  'SELECT ''bus_sales.cost_price 已存在'' AS msg')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'cost_price');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD COLUMN `group_no` varchar(64) DEFAULT NULL COMMENT ''同单分组号(FIFO拆行的多条明细共享)'' AFTER `cost_price`',
  'SELECT ''bus_sales.group_no 已存在'' AS msg')
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND COLUMN_NAME = 'group_no');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_sales` ADD INDEX `idx_group_no` (`group_no`)',
  'SELECT ''bus_sales.idx_group_no 已存在'' AS msg')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_sales' AND INDEX_NAME = 'idx_group_no');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 批次查询主序索引（FIFO 取批：商品 + in_time 升序）
SET @ddl = (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE `bus_stock_batch` ADD INDEX `idx_fifo` (`goods_id`, `in_time`, `id`)',
  'SELECT ''bus_stock_batch.idx_fifo 已存在'' AS msg')
  FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_stock_batch' AND INDEX_NAME = 'idx_fifo');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ---------------------------------------------------------------------
-- 3. 历史全量建账（核心，两步）
--    ⚠ 关键设计：批次余量不能直接等于入库量！
--      历史入库已被历史出库消耗，若 remain_number = in_number，
--      Σ余量(81,457) 会远大于账面库存(37,087)，FIFO 分配将给出错误的可用量。
--    正确做法（与方案 §3.5 一致）：
--      ① 每个入库单行建一个批次，in_time 保留原入库时间 → FIFO 天然按真实入库先后；
--         remain_number 先置 0（占位）；
--      ② 用窗口函数按 FIFO 顺序把「当前账面库存」回填到各批次：
--           remain_i = LEAST(in_number_i, GREATEST(0, 当前库存 − 前面批次累计入库量))
--         即"最早的批次先被消耗完，消耗不完才轮到下一批"。
--    幂等：插入有 NOT EXISTS + 唯一键双保险；步骤 ② 为覆盖式重算，可重复执行。
--    【安全守卫】步骤 ② 只在「批次账尚未被业务动过」时执行：
--      一旦存在 remark='入库建批' 的行，说明系统已在跑 FIFO 出库，
--      此时重算会把真实批次余量篡改成"按当前库存重新分配"，必须跳过。
-- ---------------------------------------------------------------------
INSERT IGNORE INTO `bus_stock_batch`
  (`goods_id`, `customer_id`, `inport_id`, `batch_no`, `in_price`, `in_number`,
   `remain_number`, `in_time`, `create_time`, `remark`)
SELECT
  i.goodsid,
  999999,
  i.id,
  CONCAT('IN', i.id, '-', i.goodsid),
  IFNULL(i.inportprice, 0),
  IFNULL(i.number, 0),
  0,
  IFNULL(i.inporttime, NOW()),
  NOW(),
  '历史入库建账'
FROM `bus_inport` i
WHERE i.isdelete = 0
  AND i.goodsid IS NOT NULL
  AND IFNULL(i.number, 0) > 0
  AND NOT EXISTS (
    SELECT 1 FROM (SELECT `batch_no` FROM `bus_stock_batch`) b
    WHERE b.batch_no = CONCAT('IN', i.id, '-', i.goodsid)
  );

-- 3.1 FIFO 顺序回填余量（安全守卫：无业务建批时才执行）
SET @guard = (SELECT IF(COUNT(*) = 0, 1, 0) FROM `bus_stock_batch` WHERE remark = '入库建批');
SET @sql = IF(@guard = 1,
 'UPDATE bus_stock_batch b
  JOIN (
    SELECT id, LEAST(t.in_number, GREATEST(0, t.cur - t.cum_before)) AS new_remain
    FROM (
      SELECT b1.id, b1.in_number,
             IFNULL(g.number, 0) AS cur,
             IFNULL(SUM(b1.in_number) OVER (PARTITION BY b1.goods_id ORDER BY b1.in_time, b1.id
                  ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING), 0) AS cum_before
      FROM bus_stock_batch b1
      LEFT JOIN bus_goods g ON g.id = b1.goods_id
    ) t
  ) n ON n.id = b.id
  SET b.remain_number = n.new_remain',
 'SELECT ''已有业务建批批次，跳过余量回填（避免篡改真实 FIFO 余量）'' AS msg');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 3.2 差额调整批次：账面库存与「已建批入库量合计」的差
--     差在哪里：① 早期直接改 goods.number 的历史数据 ② 盘点调账
--     这些差额没有对应入库单，建 ADJ 批次兜底，单价取商品档案价（此时无更精确来源）。
INSERT IGNORE INTO `bus_stock_batch`
  (`goods_id`, `customer_id`, `inport_id`, `batch_no`, `in_price`, `in_number`,
   `remain_number`, `in_time`, `create_time`, `remark`)
SELECT
  d.goods_id,
  999999,
  NULL,
  CONCAT('ADJ-', DATE_FORMAT(NOW(), '%Y%m%d'), '-', d.goods_id),
  IFNULL(g.price, 0),
  d.diff,
  d.diff,
  NOW(),
  NOW(),
  '历史建账-差额调整'
FROM (
  SELECT g.id AS goods_id,
         (IFNULL(g.number, 0) - IFNULL(t.total_remain, 0)) AS diff
  FROM bus_goods g
  LEFT JOIN (
    SELECT goods_id, SUM(remain_number) AS total_remain FROM bus_stock_batch GROUP BY goods_id
  ) t ON t.goods_id = g.id
) d
JOIN bus_goods g ON g.id = d.goods_id
WHERE d.diff > 0.0001;

-- ---------------------------------------------------------------------
-- 4. 建账结果自检（验证脚本必须核对行数，不要把 stderr 丢 /dev/null）
-- ---------------------------------------------------------------------
-- 4.1 批次余量合计与账面库存的差异（应为 0 行）
SELECT COUNT(*) AS diff_goods_count
FROM (
  SELECT g.id
  FROM bus_goods g
  LEFT JOIN (SELECT goods_id, SUM(remain_number) AS s FROM bus_stock_batch GROUP BY goods_id) t
    ON t.goods_id = g.id
  WHERE ABS(IFNULL(g.number, 0) - IFNULL(t.s, 0)) > 0.0001
) x;

-- 4.2 批次分布概览
SELECT
  (SELECT COUNT(*) FROM bus_stock_batch) AS batch_total,
  (SELECT COUNT(*) FROM bus_stock_batch WHERE remark = '历史入库建账') AS from_inport,
  (SELECT COUNT(*) FROM bus_stock_batch WHERE batch_no LIKE 'ADJ-%') AS from_adjust,
  (SELECT COUNT(*) FROM bus_stock_batch WHERE remain_number > 0) AS with_remain,
  (SELECT ROUND(SUM(remain_number), 4) FROM bus_stock_batch) AS remain_sum,
  (SELECT ROUND(SUM(number), 4) FROM bus_goods) AS goods_sum;

-- 4.3 菜单与权限（ID 281-282，挂在"库存盘点"父菜单 id=260 下）
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(281, 260, 'menu',       '批次台账', 'stockBatch:view', 'Coin', '/business/stock-batch', '', 0, 3, 1),
(282, 260, 'permission', '查看批次台账', 'stockBatch:view', '', NULL, NULL, 0, 7, 1);

-- 4.4 授权：按 stocktaking:view 持有者平移（与 v1.4.7/v1.6.1 相同策略）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:view'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'stockBatch:view';
