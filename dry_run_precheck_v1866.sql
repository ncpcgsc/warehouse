-- H-02 完整事件口径 dry-run 预检（只读）
-- 用法：mariadb --protocol=TCP -h 127.0.0.1 -P 3306 -u root -p warehouse < dry_run_precheck_v1866.sql
-- 约束：仅 SELECT；不创建临时表、不写业务数据、不修改会话持久配置。
SET NAMES utf8mb4;
SET SESSION TRANSACTION READ ONLY;
START TRANSACTION READ ONLY;

SELECT '01_ENV' AS section;
SELECT VERSION() AS db_version, @@sql_mode AS sql_mode, @@read_only AS server_read_only, @@transaction_read_only AS session_read_only;

SELECT '02_EXACT_COUNTS' AS section;
SELECT 'bus_goods' AS tbl, COUNT(*) AS total, SUM(isdelete=0) AS active, SUM(isdelete<>0) AS deleted FROM bus_goods
UNION ALL SELECT 'bus_provider', COUNT(*), NULL, NULL FROM bus_provider
UNION ALL SELECT 'bus_customer', COUNT(*), NULL, NULL FROM bus_customer
UNION ALL SELECT 'bus_inport', COUNT(*), SUM(isdelete=0), SUM(isdelete<>0) FROM bus_inport
UNION ALL SELECT 'bus_sales', COUNT(*), SUM(isdelete=0), SUM(isdelete<>0) FROM bus_sales
UNION ALL SELECT 'bus_outport', COUNT(*), SUM(isdelete=0), SUM(isdelete<>0) FROM bus_outport
UNION ALL SELECT 'bus_salesback', COUNT(*), SUM(isdelete=0), SUM(isdelete<>0) FROM bus_salesback
UNION ALL SELECT 'bus_stocktaking', COUNT(*), SUM(status=2), SUM(status IN (0,1)) FROM bus_stocktaking
UNION ALL SELECT 'bus_stocktaking_item', COUNT(*), NULL, NULL FROM bus_stocktaking_item
UNION ALL SELECT 'bus_stocktaking_watermark', COUNT(*), NULL, NULL FROM bus_stocktaking_watermark
UNION ALL SELECT 'bus_transfer', COUNT(*), SUM(status=1), SUM(status=0) FROM bus_transfer
UNION ALL SELECT 'bus_transfer_item', COUNT(*), NULL, NULL FROM bus_transfer_item
UNION ALL SELECT 'bus_requisition', COUNT(*), SUM(status=1), SUM(status=0) FROM bus_requisition
UNION ALL SELECT 'bus_requisition_item', COUNT(*), NULL, NULL FROM bus_requisition_item
UNION ALL SELECT 'bus_stock', COUNT(*), NULL, NULL FROM bus_stock
UNION ALL SELECT 'bus_stock_flow', COUNT(*), NULL, NULL FROM bus_stock_flow
UNION ALL SELECT 'bus_stock_flow_archive', COUNT(*), NULL, NULL FROM bus_stock_flow_archive
UNION ALL SELECT 'bus_inventory_snapshot', COUNT(*), NULL, NULL FROM bus_inventory_snapshot;

SELECT '03_TOTALS' AS section;
SELECT
  (SELECT IFNULL(SUM(number),0) FROM bus_goods WHERE isdelete=0) AS goods_qty,
  (SELECT IFNULL(SUM(number),0) FROM bus_stock) AS stock_qty,
  (SELECT IFNULL(SUM(number),0) FROM bus_inport WHERE isdelete=0) AS in_qty,
  (SELECT IFNULL(SUM(number),0) FROM bus_sales WHERE isdelete=0) AS out_qty,
  (SELECT IFNULL(SUM(number),0) FROM bus_salesback WHERE isdelete=0) AS salesback_qty,
  (SELECT IFNULL(SUM(number),0) FROM bus_outport WHERE isdelete=0) AS outport_qty,
  (SELECT IFNULL(SUM(diffnumber),0) FROM bus_stocktaking_item si JOIN bus_stocktaking st ON st.id=si.stocktakingid WHERE st.status=2) AS stocktake_delta,
  (SELECT IFNULL(SUM(change_number),0) FROM bus_stock_flow) AS flow_net,
  (SELECT IFNULL(SUM(number),0) FROM bus_inport WHERE isdelete=0)
    - (SELECT IFNULL(SUM(number),0) FROM bus_sales WHERE isdelete=0)
    + (SELECT IFNULL(SUM(number),0) FROM bus_salesback WHERE isdelete=0)
    - (SELECT IFNULL(SUM(number),0) FROM bus_outport WHERE isdelete=0)
    + (SELECT IFNULL(SUM(diffnumber),0) FROM bus_stocktaking_item si JOIN bus_stocktaking st ON st.id=si.stocktakingid WHERE st.status=2) AS projected_qty;

SELECT '04_FLOW_TYPES' AS section;
SELECT change_type, COUNT(*) AS rows_cnt, SUM(change_number) AS net_qty, MIN(id) AS min_id, MAX(id) AS max_id
FROM bus_stock_flow GROUP BY change_type ORDER BY change_type;

SELECT '05_FLOW_ROWS' AS section;
SELECT id, goods_id, change_type, change_number, after_number, source_no, operateperson, operatetime, remark
FROM bus_stock_flow ORDER BY id;

SELECT '06_FLOW_LEGACY_OR_UNKNOWN' AS section;
SELECT id, goods_id, change_type, change_number, source_no, remark
FROM bus_stock_flow
WHERE change_type NOT IN ('INPORT','OUTBOUND','REQUISITION','OUTBOUND_RETURN','OUTPORT','STOCKTAKE')
   OR change_type='OTHER'
ORDER BY id;

SELECT '07_MASTER_KEY_ANOMALIES' AS section;
SELECT 'bus_goods' AS tbl, COUNT(*) AS bad_rows FROM bus_goods WHERE productcode IS NULL OR TRIM(productcode)=''
UNION ALL SELECT 'bus_goods_duplicate_code', COUNT(*) FROM (SELECT productcode FROM bus_goods WHERE productcode IS NOT NULL AND TRIM(productcode)<>'' GROUP BY productcode HAVING COUNT(*)>1) x
UNION ALL SELECT 'bus_provider_empty_name', COUNT(*) FROM bus_provider WHERE providername IS NULL OR TRIM(providername)=''
UNION ALL SELECT 'bus_provider_duplicate_name', COUNT(*) FROM (SELECT providername FROM bus_provider WHERE providername IS NOT NULL AND TRIM(providername)<>'' GROUP BY providername HAVING COUNT(*)>1) x
UNION ALL SELECT 'bus_customer_empty_name', COUNT(*) FROM bus_customer WHERE customername IS NULL OR TRIM(customername)=''
UNION ALL SELECT 'bus_customer_duplicate_name', COUNT(*) FROM (SELECT customername FROM bus_customer WHERE customername IS NOT NULL AND TRIM(customername)<>'' GROUP BY customername HAVING COUNT(*)>1) x;

SELECT '08_REFERENCE_ANOMALIES' AS section;
SELECT 'inport_goods' AS ref_name, COUNT(*) AS bad_rows FROM bus_inport d LEFT JOIN bus_goods g ON g.id=d.goodsid WHERE d.isdelete=0 AND g.id IS NULL
UNION ALL SELECT 'inport_provider', COUNT(*) FROM bus_inport d LEFT JOIN bus_provider p ON p.id=d.providerid WHERE d.isdelete=0 AND d.providerid IS NOT NULL AND p.id IS NULL
UNION ALL SELECT 'sales_goods', COUNT(*) FROM bus_sales d LEFT JOIN bus_goods g ON g.id=d.goodsid WHERE d.isdelete=0 AND g.id IS NULL
UNION ALL SELECT 'sales_customer', COUNT(*) FROM bus_sales d LEFT JOIN bus_customer c ON c.id=d.customerid WHERE d.isdelete=0 AND d.customerid IS NOT NULL AND c.id IS NULL
UNION ALL SELECT 'sales_dept', COUNT(*) FROM bus_sales d LEFT JOIN bus_customer c ON c.id=d.deptid WHERE d.isdelete=0 AND d.deptid IS NOT NULL AND c.id IS NULL
UNION ALL SELECT 'outport_goods', COUNT(*) FROM bus_outport d LEFT JOIN bus_goods g ON g.id=d.goodsid WHERE d.isdelete=0 AND g.id IS NULL
UNION ALL SELECT 'outport_source_inport', COUNT(*) FROM bus_outport d LEFT JOIN bus_inport s ON s.id=d.inportid WHERE d.isdelete=0 AND d.inportid IS NOT NULL AND s.id IS NULL
UNION ALL SELECT 'salesback_goods', COUNT(*) FROM bus_salesback d LEFT JOIN bus_goods g ON g.id=d.goodsid WHERE d.isdelete=0 AND g.id IS NULL
UNION ALL SELECT 'salesback_customer', COUNT(*) FROM bus_salesback d LEFT JOIN bus_customer c ON c.id=d.customerid WHERE d.isdelete=0 AND d.customerid IS NOT NULL AND c.id IS NULL
UNION ALL SELECT 'salesback_dept', COUNT(*) FROM bus_salesback d LEFT JOIN bus_customer c ON c.id=d.deptid WHERE d.isdelete=0 AND d.deptid IS NOT NULL AND c.id IS NULL
UNION ALL SELECT 'salesback_source_sales', COUNT(*) FROM bus_salesback d LEFT JOIN bus_sales s ON s.id=d.salesid WHERE d.isdelete=0 AND d.salesid IS NOT NULL AND s.id IS NULL
UNION ALL SELECT 'stocktake_item_goods', COUNT(*) FROM bus_stocktaking_item i LEFT JOIN bus_goods g ON g.id=i.goodsid LEFT JOIN bus_stocktaking st ON st.id=i.stocktakingid WHERE st.status=2 AND g.id IS NULL
UNION ALL SELECT 'stocktake_item_parent', COUNT(*) FROM bus_stocktaking_item i LEFT JOIN bus_stocktaking st ON st.id=i.stocktakingid WHERE st.id IS NULL
UNION ALL SELECT 'transfer_from_customer', COUNT(*) FROM bus_transfer t LEFT JOIN bus_customer c ON c.id=t.fromcustomerid WHERE t.status=1 AND c.id IS NULL
UNION ALL SELECT 'transfer_to_customer', COUNT(*) FROM bus_transfer t LEFT JOIN bus_customer c ON c.id=t.tocustomerid WHERE t.status=1 AND c.id IS NULL
UNION ALL SELECT 'transfer_item_goods', COUNT(*) FROM bus_transfer_item i LEFT JOIN bus_transfer t ON t.id=i.transferid LEFT JOIN bus_goods g ON g.id=i.goodsid WHERE t.status=1 AND g.id IS NULL
UNION ALL SELECT 'transfer_item_parent', COUNT(*) FROM bus_transfer_item i LEFT JOIN bus_transfer t ON t.id=i.transferid WHERE t.id IS NULL
UNION ALL SELECT 'requisition_customer', COUNT(*) FROM bus_requisition r LEFT JOIN bus_customer c ON c.id=r.customerid WHERE r.status=1 AND c.id IS NULL
UNION ALL SELECT 'requisition_item_goods', COUNT(*) FROM bus_requisition_item i LEFT JOIN bus_requisition r ON r.id=i.requisitionid LEFT JOIN bus_goods g ON g.id=i.goodsid WHERE r.status=1 AND g.id IS NULL
UNION ALL SELECT 'requisition_item_parent', COUNT(*) FROM bus_requisition_item i LEFT JOIN bus_requisition r ON r.id=i.requisitionid WHERE r.id IS NULL
UNION ALL SELECT 'stock_goods', COUNT(*) FROM bus_stock s LEFT JOIN bus_goods g ON g.id=s.goods_id WHERE g.id IS NULL
UNION ALL SELECT 'stock_customer', COUNT(*) FROM bus_stock s LEFT JOIN bus_customer c ON c.id=s.customer_id WHERE s.customer_id<>999999 AND c.id IS NULL
UNION ALL SELECT 'flow_goods', COUNT(*) FROM bus_stock_flow f LEFT JOIN bus_goods g ON g.id=f.goods_id WHERE g.id IS NULL
UNION ALL SELECT 'snapshot_goods_id', COUNT(*) FROM bus_inventory_snapshot s LEFT JOIN bus_goods g ON g.id=s.goodsid WHERE g.id IS NULL;

SELECT '09_OPEN_DOCUMENTS_AND_WATERMARKS' AS section;
SELECT 'stocktaking' AS doc_type, id, status, title, stocktime, submittime, confirmtime FROM bus_stocktaking WHERE status IN (0,1)
UNION ALL SELECT 'transfer', id, status, remark, applytime, confirmtime, NULL FROM bus_transfer WHERE status=0
UNION ALL SELECT 'requisition', id, status, remark, applytime, confirmtime, NULL FROM bus_requisition WHERE status=0;
SELECT w.stocktakingid, w.snap_flow_id, w.submit_flow_id, st.status AS st_status, st.title
FROM bus_stocktaking_watermark w LEFT JOIN bus_stocktaking st ON st.id=w.stocktakingid ORDER BY w.stocktakingid;

SELECT '10_AUDITED_STOCKTAKE_INTEGRITY' AS section;
SELECT COUNT(*) AS audited_items,
       SUM(diffnumber IS NULL) AS null_diff_items,
       SUM(diffnumber<>0) AS nonzero_diff_items,
       SUM(COALESCE(diffnumber,0)) AS total_diff
FROM bus_stocktaking_item i JOIN bus_stocktaking st ON st.id=i.stocktakingid WHERE st.status=2;

SELECT '11_GOODS_VS_PROJECTED_AND_STOCK' AS section;
WITH ev AS (
  SELECT goodsid AS gid, SUM(delta) AS qty FROM (
    SELECT goodsid, number AS delta FROM bus_inport WHERE isdelete=0
    UNION ALL SELECT goodsid, -number FROM bus_sales WHERE isdelete=0
    UNION ALL SELECT goodsid, number FROM bus_salesback WHERE isdelete=0
    UNION ALL SELECT goodsid, -number FROM bus_outport WHERE isdelete=0
    UNION ALL SELECT i.goodsid, i.diffnumber FROM bus_stocktaking_item i JOIN bus_stocktaking st ON st.id=i.stocktakingid WHERE st.status=2
  ) x GROUP BY goodsid
), stk AS (
  SELECT goods_id AS gid, SUM(number) AS qty FROM bus_stock GROUP BY goods_id
)
SELECT COUNT(*) AS goods_rows,
       SUM(g.number IS NULL) AS null_goods_qty,
       SUM(g.number<0) AS negative_goods_qty,
       SUM(ABS(COALESCE(g.number,0)-COALESCE(ev.qty,0))>0.00005) AS goods_projected_mismatch,
       SUM(ABS(COALESCE(g.number,0)-COALESCE(stk.qty,0))>0.00005) AS goods_stock_mismatch,
       SUM(ABS(COALESCE(ev.qty,0)-COALESCE(stk.qty,0))>0.00005) AS projected_stock_mismatch
FROM bus_goods g LEFT JOIN ev ON ev.gid=g.id LEFT JOIN stk ON stk.gid=g.id WHERE g.isdelete=0;

SELECT '12_GOODS_MISMATCH_DETAIL' AS section;
WITH ev AS (
  SELECT goodsid AS gid, SUM(delta) AS qty FROM (
    SELECT goodsid, number AS delta FROM bus_inport WHERE isdelete=0
    UNION ALL SELECT goodsid, -number FROM bus_sales WHERE isdelete=0
    UNION ALL SELECT goodsid, number FROM bus_salesback WHERE isdelete=0
    UNION ALL SELECT goodsid, -number FROM bus_outport WHERE isdelete=0
    UNION ALL SELECT i.goodsid, i.diffnumber FROM bus_stocktaking_item i JOIN bus_stocktaking st ON st.id=i.stocktakingid WHERE st.status=2
  ) x GROUP BY goodsid
), stk AS (
  SELECT goods_id AS gid, SUM(number) AS qty FROM bus_stock GROUP BY goods_id
)
SELECT g.id, g.productcode, g.goodsname, g.number AS goods_qty, COALESCE(ev.qty,0) AS projected_qty, COALESCE(stk.qty,0) AS stock_qty,
       COALESCE(g.number,0)-COALESCE(ev.qty,0) AS goods_minus_projected,
       COALESCE(g.number,0)-COALESCE(stk.qty,0) AS goods_minus_stock
FROM bus_goods g LEFT JOIN ev ON ev.gid=g.id LEFT JOIN stk ON stk.gid=g.id
WHERE g.isdelete=0 AND (ABS(COALESCE(g.number,0)-COALESCE(ev.qty,0))>0.00005 OR ABS(COALESCE(g.number,0)-COALESCE(stk.qty,0))>0.00005)
ORDER BY g.id LIMIT 200;

SELECT '13_DATE_AND_NULL_ANOMALIES' AS section;
SELECT 'inport' AS tbl, COUNT(*) AS active_rows, SUM(inporttime IS NULL) AS null_time, SUM(number IS NULL) AS null_qty, MIN(inporttime) AS min_time, MAX(inporttime) AS max_time FROM bus_inport WHERE isdelete=0
UNION ALL SELECT 'sales', COUNT(*), SUM(salestime IS NULL), SUM(number IS NULL), MIN(salestime), MAX(salestime) FROM bus_sales WHERE isdelete=0
UNION ALL SELECT 'outport', COUNT(*), SUM(outputtime IS NULL), SUM(number IS NULL), MIN(outputtime), MAX(outputtime) FROM bus_outport WHERE isdelete=0
UNION ALL SELECT 'salesback', COUNT(*), SUM(salesbacktime IS NULL), SUM(number IS NULL), MIN(salesbacktime), MAX(salesbacktime) FROM bus_salesback WHERE isdelete=0;

SELECT '14_SNAPSHOT_CODE_MISMATCH' AS section;
SELECT COUNT(*) AS snapshot_rows,
       SUM(g.id IS NULL) AS orphan_goods_id,
       SUM(g.id IS NOT NULL AND BINARY s.productcode<>BINARY g.productcode) AS code_mismatch
FROM bus_inventory_snapshot s LEFT JOIN bus_goods g ON g.id=s.goodsid;

COMMIT;
