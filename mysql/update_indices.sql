-- 2026-07-21 性能优化：关键查询列添加索引
-- 入库/出库/退货/退库按时间范围查询（分析报表、业务查询）
ALTER TABLE bus_inport ADD INDEX idx_inporttime (inporttime);
ALTER TABLE bus_sales ADD INDEX idx_salestime (salestime);
ALTER TABLE bus_outport ADD INDEX idx_outputtime (outputtime);
ALTER TABLE bus_salesback ADD INDEX idx_salesbacktime (salesbacktime);
-- 外键/关联列（按供应商、部门查询，退货退库额度反算）
ALTER TABLE bus_inport ADD INDEX idx_inport_providerid (providerid);
ALTER TABLE bus_sales ADD INDEX idx_sales_customerid (customerid);
ALTER TABLE bus_outport ADD INDEX idx_outport_inportid (inportid);
ALTER TABLE bus_salesback ADD INDEX idx_salesback_salesid (salesid);
