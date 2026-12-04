-- ============================================================
-- v1.7.5：FIFO 启用前置 —— 批次账全量建账（幂等，可重复执行）
--
-- 【为什么必须做】
--   批次账（bus_stock_batch）的设计维护链路是「入库必建批（建批不受 fifo.enabled 控制）+
--   出库在 FIFO 开启时扣批」。但历史库存（期初建账 / 早期 Excel 导入 / 盘点调账）
--   没有对应入库单，从未建过批次。
--   v1.7.5 性能剖析实测：全库账面 37086.93，而批次余量合计仅 120.00
--   —— 2149 个商品「有账面无批次」。
--
--   后果：一旦把 fifo.enabled 置 true，FifoStockServiceImpl#allocate 对这批商品
--   会在扣完批次后 remaining > 0，抛「库存不足：当前可用 0，请求 N」
--   —— 明明账面有货却出不了库，属功能不可用级别。
--   （FIFO 关闭时不算错，但批次台账数据严重失真，且无法安全启用 FIFO。）
--
-- 【本脚本做什么】
--   1) 物化「账面库存 − 批次余量合计」到临时表（避免 UPDATE 自读同一表）；
--   2) 对差额 > 0 且尚无 ADJ 批次的商品，补一条差额批次兜底；
--      语义与 v1.7.0 建账脚本 3.2 节一致（remark='FIFO启用前置-差额建账'）。
--   不修改 bus_goods.number / bus_stock —— 只补批次记录，两套账恒等式不受影响。
--
-- 【in_time 取值】
--   取该商品最早流水时间（无流水则 NOW()）。ADJ 批次代表「历史存量」，
--   应排在 FIFO 最前（FIFO 按 in_time 升序取批），故不能用 NOW() 排到最后。
--
-- 【幂等】
--   batch_no = 'ADJ-<yyyyMMdd>-<goods_id>'，靠 uk_batch_no 唯一键 + NOT EXISTS 守卫；
--   同一天重复执行不会重复插入；差额已为 0 的商品不动。
--   ⚠ 若需要「跟随差额变化」的修正，请先删掉对应 ADJ 批次再重跑本脚本
--      （或执行 update_v175_fifo_batch_rebuild.sql）。
-- ============================================================

-- 1) 物化差额（此时 batchRemain 是「补建账前」的口径）
DROP TEMPORARY TABLE IF EXISTS tmp_fifo_backfill;
CREATE TEMPORARY TABLE tmp_fifo_backfill AS
SELECT
  g.id AS goods_id,
  (IFNULL(g.number, 0) - IFNULL(t.batch_remain, 0)) AS diff
FROM bus_goods g
LEFT JOIN (
  SELECT goods_id, SUM(remain_number) AS batch_remain
  FROM bus_stock_batch
  GROUP BY goods_id
) t ON t.goods_id = g.id
WHERE g.isdelete = 0;

-- 2) 补差额批次（仅差额 > 0 且该商品尚无 ADJ 批次）
INSERT INTO `bus_stock_batch`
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
  IFNULL((SELECT MIN(f.operatetime) FROM bus_stock_flow f WHERE f.goods_id = d.goods_id), NOW()),
  NOW(),
  'FIFO启用前置-差额建账'
FROM tmp_fifo_backfill d
JOIN bus_goods g ON g.id = d.goods_id
WHERE d.diff > 0.0001
  AND NOT EXISTS (
    SELECT 1 FROM bus_stock_batch b
    WHERE b.goods_id = d.goods_id AND b.batch_no LIKE 'ADJ-%'
  );

DROP TEMPORARY TABLE IF EXISTS tmp_fifo_backfill;

-- 3) 自检：批次余量与账面库存的差异商品数（应为 0）
SELECT
  (SELECT COUNT(*) FROM (
     SELECT g.id FROM bus_goods g
     LEFT JOIN (SELECT goods_id, SUM(remain_number) s FROM bus_stock_batch GROUP BY goods_id) t
       ON t.goods_id = g.id
     WHERE g.isdelete = 0 AND ABS(IFNULL(g.number,0) - IFNULL(t.s,0)) > 0.0001
   ) x) AS diff_goods_count,
  (SELECT COUNT(*) FROM bus_stock_batch) AS batch_total,
  (SELECT ROUND(IFNULL(SUM(remain_number),0), 4) FROM bus_stock_batch) AS remain_sum,
  (SELECT ROUND(IFNULL(SUM(number),0), 4) FROM bus_goods WHERE isdelete = 0) AS goods_sum;
