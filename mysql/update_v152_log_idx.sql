-- =====================================================================
-- v1.5.2 日志类表时间索引（老库升级脚本，幂等可重复执行）
-- 新库由 init_migrations.sql 第 8 节直接建出，两者保持同一写法。
--
-- 背景：bus_operation_log / sys_loginfo 均为只增不减的日志表，
--   列表页（OperationLogController / LoginfoController）按 operatetime / logintime
--   倒序分页。此前两表均无时间列索引，数据量增长后退化为全表 filesort。
-- =====================================================================

-- MariaDB 12.2 支持 CREATE INDEX IF NOT EXISTS（与 init_migrations.sql 先例一致）
CREATE INDEX IF NOT EXISTS `idx_oplog_time`    ON `bus_operation_log` (`operatetime`);
CREATE INDEX IF NOT EXISTS `idx_loginfo_login` ON `sys_loginfo`       (`logintime`);

SELECT 'v1.5.2 日志时间索引核验：' AS msg
  UNION ALL
SELECT CONCAT('  bus_operation_log.idx_oplog_time = ',
              COUNT(*)) FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'bus_operation_log' AND index_name = 'idx_oplog_time'
  UNION ALL
SELECT CONCAT('  sys_loginfo.idx_loginfo_login = ',
              COUNT(*)) FROM information_schema.statistics
 WHERE table_schema = DATABASE() AND table_name = 'sys_loginfo' AND index_name = 'idx_loginfo_login';
