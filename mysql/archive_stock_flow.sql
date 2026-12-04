-- ============================================================================
--  备品备件库存管理系统 — 库存流水账归档
--  作者：sunlee    日期：2026-09-12    随 v1.4.8 引入
--
--  为什么需要
--  ----------
--  bus_stock_flow 是 bus_goods.number 的每一次变动的账本，随业务量<b>线性增长</b>，
--  且没有任何清理机制。长期运行后：表体积与索引体积持续膨胀，全表扫描类核对变慢。
--
--  归档策略
--  --------
--  把「足够老」的流水搬到同构的 bus_stock_flow_archive，主表只保留近期数据。
--  主表保留期默认 365 天，可用下面 @retention_days 调整。
--
--  ⚠ 安全护栏（关键，不要删）
--  --------------------------
--  盘点审核时用 bus_stock_flow 聚合「期间变动」：
--      period_delta = SUM(change_number) WHERE operatetime ∈ (stocktime, submittime]
--  若把某个「尚未审核」的盘点单窗口内的流水归档走，该单审核时 period_delta 会算少，
--  差额 diff = real − (book + period_delta) 随之算错 —— 造成审计错误，且不可逆。
--
--  因此归档截止时间取两者的<b>较早者</b>：
--      cutoff = LEAST( NOW() − 保留期 , 最老未完结盘点单的 stocktime )
--  只要存在未完结盘点单(status IN (0,1))，就绝不动它窗口内的任何流水。
--  注意：已审核（status=2）的单据不再参与聚合，不构成约束。
--
--  幂等性
--  ------
--  INSERT IGNORE + DELETE 组合可重复执行；若中途中断（已 INSERT 未 DELETE），
--  下次运行会因主键重复跳过 INSERT、继续 DELETE，不会产生重复行或数据丢失。
--
--  归档后的账实核对口径变化
--  ------------------------
--  归档前：当前余额 == 初始余额 + SUM(bus_stock_flow.change_number)
--  归档后：当前余额 == 初始余额 + SUM(主表) + SUM(归档表)
--  核对时务必把两张表一起算，否则会误判为"账实不符"。
-- ============================================================================

USE warehouse;

-- ---------------------------------------------------------------------------
-- 0) 归档表（同构 + archived_at），幂等创建
-- ---------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `bus_stock_flow_archive` (
  `id`            int(11)      NOT NULL                COMMENT '沿用主表ID，便于跨表追溯同一笔流水',
  `goods_id`      int(11)      NOT NULL                COMMENT '商品ID（bus_goods.id）',
  `change_type`   varchar(32)  NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` int(11)      NOT NULL                COMMENT '变动数量（带符号，正入负出）',
  `after_number`  int(11)      NOT NULL                COMMENT '本次变动后的 bus_goods.number',
  `source_no`     varchar(64)           DEFAULT NULL   COMMENT '来源单号/单据ID',
  `operateperson` varchar(64)           DEFAULT NULL   COMMENT '操作人',
  `operatetime`   datetime     NOT NULL                COMMENT '变动时刻（原值，不因归档改变）',
  `remark`        varchar(255)          DEFAULT NULL   COMMENT '备注',
  `archived_at`   datetime     NOT NULL                COMMENT '归档时刻',
  PRIMARY KEY (`id`),
  KEY `idx_arch_goods_time` (`goods_id`, `operatetime`),
  KEY `idx_arch_type_time`  (`change_type`, `operatetime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='库存变动流水归档表（bus_stock_flow 的历史分区）';

-- ---------------------------------------------------------------------------
-- 1) 计算归档截止时间
--    保留期：365 天。改这里即可调整（也可由外部脚本以 -e 参数覆盖）。
-- ---------------------------------------------------------------------------
SET @retention_days     := 365;
SET @retention_cutoff   := DATE_SUB(NOW(), INTERVAL @retention_days DAY);

-- 最老未完结盘点单的建单时刻（NULL = 没有未完结单，不受此约束）
SET @min_open_stocktime := (SELECT MIN(stocktime) FROM bus_stocktaking WHERE status IN (0, 1));

SET @cutoff := CASE
    WHEN @min_open_stocktime IS NULL          THEN @retention_cutoff
    WHEN @min_open_stocktime < @retention_cutoff THEN @min_open_stocktime
    ELSE @retention_cutoff
END;

-- ---------------------------------------------------------------------------
-- 2) 预览（正式执行前先看清要搬多少）
-- ---------------------------------------------------------------------------
SELECT '=== 归档参数 ===' AS '';
SELECT @retention_days                      AS retention_days,
       @retention_cutoff                    AS retention_cutoff,
       @min_open_stocktime                  AS oldest_open_stocktaking,
       @cutoff                              AS effective_cutoff;

SELECT '=== 待归档行数 ===' AS '';
SELECT COUNT(*) AS rows_to_archive,
       MIN(operatetime) AS earliest,
       MAX(operatetime) AS latest
FROM bus_stock_flow
WHERE operatetime < @cutoff;

-- ---------------------------------------------------------------------------
-- 3) 归档（先搬后删；INSERT IGNORE 保证中断后可重入）
-- ---------------------------------------------------------------------------
INSERT IGNORE INTO bus_stock_flow_archive
    (id, goods_id, change_type, change_number, after_number,
     source_no, operateperson, operatetime, remark, archived_at)
SELECT id, goods_id, change_type, change_number, after_number,
       source_no, operateperson, operatetime, remark, NOW()
FROM bus_stock_flow
WHERE operatetime < @cutoff;

DELETE FROM bus_stock_flow WHERE operatetime < @cutoff;

-- ---------------------------------------------------------------------------
-- 4) 结果与自检
-- ---------------------------------------------------------------------------
SELECT '=== 归档结果 ===' AS '';
SELECT (SELECT COUNT(*) FROM bus_stock_flow)         AS flow_rows_now,
       (SELECT COUNT(*) FROM bus_stock_flow_archive) AS archive_rows_total;

SELECT '=== 两套账一致性（diff 必须为 0）===' AS '';
SELECT (SELECT COALESCE(SUM(number),0) FROM bus_goods) AS goods_total,
       (SELECT COALESCE(SUM(number),0) FROM bus_stock) AS stock_total,
       (SELECT COALESCE(SUM(number),0) FROM bus_goods)
     - (SELECT COALESCE(SUM(number),0) FROM bus_stock) AS diff;

SELECT '=== 未完结盘点单（归档护栏依据，须仍能看到其窗口内流水）===' AS '';
SELECT id, title, status, stocktime, submittime
FROM bus_stocktaking
WHERE status IN (0, 1)
ORDER BY stocktime;
