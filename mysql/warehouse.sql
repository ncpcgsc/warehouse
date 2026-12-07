-- =====================================================================
-- 备品备件库存管理系统 · 全新安装初始化脚本（warehouse.sql）
-- 重建于 v1.8.34（2026-10-16）：schema 取自现场最终态快照（31 表），
-- 含 v1.8.33 month 列、v1.8.34 idx_goods_del_avail 索引、decimal(12,6) 单价精度。
-- v1.8.67（P0-1）：补齐 v1.8.66 账本对象 —— bus_stock_flow 增 7 列 + uk_stock_flow_event_key、
--   新增 bus_custody_flow / bus_ledger_rebuild（33 表）、权限码 296 ledger:precheck。
--   ★ 与 mysql/update_v1866_ledger_rebuild.sql 保持同一份 DDL，勿只改一处。
--
-- ★★★ 使用限制（务必遵守）★★★
--   1. 本脚本【仅限空库/全新环境】执行 —— 会 DROP 并重建全部业务表！
--      执行前请先验证目标库为空：
--        SELECT COUNT(*) FROM information_schema.tables
--         WHERE table_schema='warehouse';   -- 必须为 0
--   2. 本脚本不再创建数据库（历史版本自带 create database/use，已移除——
--      误在已有数据的实例执行时会直接 DROP 表，属于部署级事故）。
--      请先建空库（建库语句见安装说明 / setup.bat 会自动建库）：
--       库名 warehouse、字符集 utf8mb4。
--   3. 演示数据（17 表）仅供新装环境试用；权限字典已对齐生产（138 条），
--      存量库升级请用 init_migrations.sql（勿执行本文件）。
-- ============================================================
/*!40101 SET NAMES utf8mb4 */;
/*!40014 SET FOREIGN_KEY_CHECKS = 0 */;
/*!40101 SET SQL_MODE = 'NO_AUTO_VALUE_ON_ZERO' */;

DROP TABLE IF EXISTS `bus_category`;
DROP TABLE IF EXISTS `bus_custody_flow`;
DROP TABLE IF EXISTS `bus_customer`;
DROP TABLE IF EXISTS `bus_goods`;
DROP TABLE IF EXISTS `bus_inport`;
DROP TABLE IF EXISTS `bus_inventory_snapshot`;
DROP TABLE IF EXISTS `bus_ledger_rebuild`;
DROP TABLE IF EXISTS `bus_monthly_stocktake`;
DROP TABLE IF EXISTS `bus_monthly_stocktake_item`;
DROP TABLE IF EXISTS `bus_operation_log`;
DROP TABLE IF EXISTS `bus_outport`;
DROP TABLE IF EXISTS `bus_provider`;
DROP TABLE IF EXISTS `bus_requisition`;
DROP TABLE IF EXISTS `bus_requisition_item`;
DROP TABLE IF EXISTS `bus_sales`;
DROP TABLE IF EXISTS `bus_salesback`;
DROP TABLE IF EXISTS `bus_stock`;
DROP TABLE IF EXISTS `bus_stock_batch`;
DROP TABLE IF EXISTS `bus_stock_flow`;
DROP TABLE IF EXISTS `bus_stock_flow_archive`;
DROP TABLE IF EXISTS `bus_stocktaking`;
DROP TABLE IF EXISTS `bus_stocktaking_item`;
DROP TABLE IF EXISTS `bus_stocktaking_watermark`;
DROP TABLE IF EXISTS `bus_transfer`;
DROP TABLE IF EXISTS `bus_transfer_item`;
DROP TABLE IF EXISTS `sys_dept`;
DROP TABLE IF EXISTS `sys_loginfo`;
DROP TABLE IF EXISTS `sys_notice`;
DROP TABLE IF EXISTS `sys_permission`;
DROP TABLE IF EXISTS `sys_role`;
DROP TABLE IF EXISTS `sys_role_permission`;
DROP TABLE IF EXISTS `sys_user`;
DROP TABLE IF EXISTS `sys_user_role`;

/*M!999999\- enable the sandbox mode */ 
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_category` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `catename` varchar(255) DEFAULT NULL,
  `available` int(11) DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=42 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
-- v1.8.66（H-02 阶段 1）新增：部门仓位流水账，定义与 mysql/update_v1866_ledger_rebuild.sql 完全一致
CREATE TABLE `bus_custody_flow` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `goods_id` int(11) NOT NULL COMMENT '商品ID（bus_goods.id）',
  `customer_id` int(11) NOT NULL COMMENT '仓位ID（bus_customer.id；中心仓=999999）',
  `change_type` varchar(32) NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` decimal(12,4) NOT NULL COMMENT '本次仓位变动量（带符号）',
  `after_number` decimal(12,4) NOT NULL COMMENT '本次变动后该仓位的结存',
  `source_no` varchar(64) DEFAULT NULL COMMENT '来源单号/单据ID（展示用）',
  `operateperson` varchar(64) DEFAULT NULL COMMENT '操作人',
  `operatetime` datetime NOT NULL COMMENT '变动时刻',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `event_key` varchar(128) DEFAULT NULL COMMENT '稳定事件键，重建幂等依据',
  `source_type` varchar(32) DEFAULT NULL COMMENT '来源类型',
  `source_id` varchar(64) DEFAULT NULL COMMENT '业务凭证ID',
  `event_time` datetime DEFAULT NULL COMMENT '业务发生时间',
  `seq_no` int(11) DEFAULT NULL COMMENT '重建顺序号',
  `rebuild_batch_id` varchar(64) DEFAULT NULL COMMENT '所属重建批次',
  `is_rebuilt` tinyint(1) NOT NULL DEFAULT 0 COMMENT '1=重建引擎生成',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_custody_flow_event_key` (`event_key`),
  KEY `idx_custody_goods_time` (`goods_id`,`operatetime`),
  KEY `idx_custody_pos_goods` (`customer_id`,`goods_id`),
  KEY `idx_custody_type_time` (`change_type`,`operatetime`),
  KEY `idx_custody_batch` (`rebuild_batch_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci
  COMMENT='部门仓位变动流水账（bus_stock 的账本）';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_customer` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `customername` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `zip` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `address` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `telephone` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `connectionperson` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `phone` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `bank` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `account` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `email` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `fax` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `available` int(11) DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=1000079 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_goods` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `goodsname` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `providerid` int(11) DEFAULT NULL,
  `categoryid` int(11) DEFAULT NULL,
  `isdelete` int(11) NOT NULL DEFAULT 0,
  `produceplace` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `size` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `goodspackage` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `stocklocation` varchar(64) DEFAULT NULL COMMENT '存放位置（材料库/闲置库/劳保库）',
  `productcode` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `promitcode` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `description` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `price` decimal(12,6) DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '库存总量（两套账主账）',
  `dangernum` int(11) DEFAULT NULL,
  `goodsimg` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `available` int(11) DEFAULT NULL,
  `attribute` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_productcode` (`productcode`),
  KEY `FK_sq0btr2v2lq8gt8b4gb8tlk0i` (`providerid`) USING BTREE,
  KEY `idx_goods_category` (`categoryid`),
  KEY `idx_goods_del_avail` (`isdelete`,`available`),
  CONSTRAINT `bus_goods_ibfk_1` FOREIGN KEY (`providerid`) REFERENCES `bus_provider` (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=5853 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_inport` (
  `id` varchar(32) NOT NULL COMMENT '单据ID(RK+yyyyMMddHHmmss+序号)',
  `paytype` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `inporttime` datetime DEFAULT NULL,
  `operateperson` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '入库数量',
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `batchno` varchar(32) DEFAULT NULL COMMENT '多商品入库批次号（单商品入库为NULL）',
  `inportprice` decimal(12,6) DEFAULT NULL,
  `providerid` int(11) DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `isdelete` int(11) NOT NULL DEFAULT 0,
  `month` varchar(6) DEFAULT NULL COMMENT '所属月份(yyyyMM，如202604)；导入列优先，留空按入库时间推导',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `bus_inport_ibfk_1` (`providerid`) USING BTREE,
  KEY `bus_inport_ibfk_2` (`goodsid`) USING BTREE,
  KEY `idx_inporttime` (`inporttime`),
  KEY `idx_inport_providerid` (`providerid`),
  KEY `idx_inport_goods_time` (`goodsid`,`inporttime`),
  KEY `idx_inport_batchno` (`batchno`),
  KEY `idx_inport_month` (`month`),
  CONSTRAINT `bus_inport_ibfk_1` FOREIGN KEY (`providerid`) REFERENCES `bus_provider` (`id`),
  CONSTRAINT `bus_inport_ibfk_2` FOREIGN KEY (`goodsid`) REFERENCES `bus_goods` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_inventory_snapshot` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `snapshot_date` varchar(20) DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `productcode` varchar(255) DEFAULT NULL,
  `goodsname` varchar(255) DEFAULT NULL,
  `size` varchar(255) DEFAULT NULL,
  `goodspackage` varchar(255) DEFAULT NULL,
  `stock_quantity` decimal(12,4) DEFAULT 0.0000 COMMENT '快照时库存数量',
  `price` decimal(12,6) DEFAULT 0.000000,
  `stock_amount` decimal(12,2) DEFAULT 0.00 COMMENT '快照库存金额 = 数量 × 单价（2 位，v1.5.8）',
  `providername` varchar(255) DEFAULT NULL,
  `create_time` datetime DEFAULT current_timestamp(),
  PRIMARY KEY (`id`),
  KEY `idx_snapshot_date` (`snapshot_date`)
) ENGINE=InnoDB AUTO_INCREMENT=191706 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
-- v1.8.66（H-02 阶段 1）新增：账本重建批次记录，定义与 mysql/update_v1866_ledger_rebuild.sql 完全一致
CREATE TABLE `bus_ledger_rebuild` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `batch_id` varchar(64) NOT NULL COMMENT '批次号（唯一）',
  `trigger_type` varchar(32) NOT NULL COMMENT 'DRY_RUN / IMPORT / REPAIR',
  `operator` varchar(64) DEFAULT NULL COMMENT '操作人',
  `source_file` varchar(255) DEFAULT NULL COMMENT '导入源文件绝对路径',
  `source_sha256` varchar(64) DEFAULT NULL COMMENT '导入源文件 SHA-256',
  `started_at` datetime NOT NULL COMMENT '开始时刻',
  `finished_at` datetime DEFAULT NULL COMMENT '结束时刻',
  `status` varchar(16) NOT NULL COMMENT 'RUNNING / SUCCESS / FAILED / ROLLED_BACK',
  `global_event_count` int(11) NOT NULL DEFAULT 0 COMMENT '全局库存事件数',
  `custody_event_count` int(11) NOT NULL DEFAULT 0 COMMENT '部门仓位事件数',
  `old_total` decimal(20,4) DEFAULT NULL COMMENT '重建前 Σbus_goods.number',
  `new_total` decimal(20,4) DEFAULT NULL COMMENT '重建后 Σbus_goods.number（预计值）',
  `archived_flow_rows` int(11) NOT NULL DEFAULT 0 COMMENT '归档的旧流水行数',
  `error_summary` varchar(1000) DEFAULT NULL COMMENT '错误摘要',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ledger_rebuild_batch` (`batch_id`),
  KEY `idx_ledger_rebuild_status` (`status`,`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci
  COMMENT='账本重建批次记录（dry-run / 导入 / 历史修复）';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_monthly_stocktake` (
  `id` int(11) NOT NULL AUTO_INCREMENT COMMENT '盘存单ID',
  `take_month` varchar(7) NOT NULL COMMENT '盘存月份 yyyy-MM（同一月份唯一，应用层查重保证）',
  `status` int(11) NOT NULL DEFAULT 0 COMMENT '状态：0草稿 1已确认（见 MonthlyTakeStatusEnum）',
  `take_date` datetime DEFAULT NULL COMMENT '盘存日期（快照生成时刻；期间净变动窗口左端）',
  `snap_flow_id` bigint(20) DEFAULT NULL COMMENT '建单时的流水ID水位（快照窗口左端，开区间）。NULL=存量单据，回退时间窗',
  `operator` varchar(64) DEFAULT NULL COMMENT '生成操作人（定时任务=系统自动）',
  `confirm_user` varchar(64) DEFAULT NULL COMMENT '确认人',
  `confirm_time` datetime DEFAULT NULL COMMENT '确认时间（期间净变动窗口右端）',
  `confirm_flow_id` bigint(20) DEFAULT NULL COMMENT '确认时的流水ID水位（快照窗口右端，闭区间）。NULL=存量单据，回退时间窗',
  `adjust_count` int(11) DEFAULT 0 COMMENT '确认时实际调账的商品数（仅留档=0）',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mst_month` (`take_month`)
) ENGINE=InnoDB AUTO_INCREMENT=48 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='月度库存盘存主表（每月月底自动盘存）';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_monthly_stocktake_item` (
  `id` int(11) NOT NULL AUTO_INCREMENT COMMENT '明细ID',
  `takeid` int(11) NOT NULL COMMENT '盘存单ID（bus_monthly_stocktake.id）',
  `goodsid` int(11) NOT NULL COMMENT '商品ID（bus_goods.id）',
  `goodsname` varchar(200) DEFAULT NULL COMMENT '商品名称（快照）',
  `productcode` varchar(100) DEFAULT NULL COMMENT '商品编码（快照）',
  `size` varchar(100) DEFAULT NULL COMMENT '规格型号（快照）',
  `goodspackage` varchar(50) DEFAULT NULL COMMENT '单位/包装（快照）',
  `stocklocation` varchar(64) DEFAULT NULL COMMENT '存放位置（盘存日快照）',
  `dangernum` int(11) DEFAULT NULL COMMENT '最低库存/预警下限（盘存日快照，取 bus_goods.dangernum）',
  `price` decimal(12,6) DEFAULT NULL COMMENT '商品档案价（盘存日快照，用于计算库存金额）',
  `in_number` decimal(12,4) DEFAULT NULL COMMENT '本期入库数量（不含期初）',
  `in_avg_price` decimal(12,6) DEFAULT NULL COMMENT '本期入库均价=AVG(入库单价) 算术平均',
  `in_amount` decimal(12,2) DEFAULT NULL COMMENT '本期入库金额=Σ(数量×单价)',
  `out_number` decimal(12,4) DEFAULT NULL COMMENT '本期出库净数量=出库−退库',
  `out_avg_price` decimal(12,6) DEFAULT NULL COMMENT '本期出库均价=AVG(出库单价) 算术平均（不含退库）',
  `out_amount` decimal(12,2) DEFAULT NULL COMMENT '本期出库净金额=出库−退库',
  `stock_amount` decimal(12,2) DEFAULT NULL COMMENT '库存金额=库存数量×商品档案价',
  `stock_alert` int(11) DEFAULT NULL COMMENT '库存预警：1=库存数量≤最低库存 0=正常',
  `avg_out_price` decimal(12,6) DEFAULT NULL COMMENT '加权平均出库价格=出库金额÷出库数量',
  `booknumber` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '账面库存数量（盘存日快照，永不变更）',
  `realnumber` decimal(12,4) DEFAULT NULL COMMENT '实际盘点数量（生成时默认=账面）',
  `entered` tinyint(1) NOT NULL DEFAULT 0 COMMENT '是否已录入实盘：0=未录入（realnumber 为系统预填的账面快照）1=人工登记过。确认调账只作用于 1',
  `diffnumber` decimal(12,4) DEFAULT NULL COMMENT '盘盈盘亏数量（确认时回填，正盈负亏）',
  `reason` varchar(500) DEFAULT NULL COMMENT '差异原因',
  PRIMARY KEY (`id`),
  KEY `idx_msti_take` (`takeid`),
  KEY `idx_msti_goods` (`goodsid`)
) ENGINE=InnoDB AUTO_INCREMENT=83261 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='月度库存盘存明细表';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_operation_log` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `type` varchar(20) NOT NULL COMMENT '操作类型：添加、修改、删除',
  `module` varchar(50) NOT NULL COMMENT '模块名称',
  `description` varchar(500) DEFAULT NULL COMMENT '操作描述',
  `operateperson` varchar(50) DEFAULT NULL COMMENT '操作人',
  `operatetime` datetime DEFAULT NULL COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_oplog_time` (`operatetime`)
) ENGINE=InnoDB AUTO_INCREMENT=4024 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_outport` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `providerid` int(11) DEFAULT NULL,
  `paytype` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `outputtime` datetime DEFAULT NULL,
  `operateperson` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `outportprice` decimal(12,6) DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '退库数量',
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `inportid` varchar(32) DEFAULT NULL COMMENT '来源入库单ID(bus_inport.id)',
  `isdelete` int(11) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_outputtime` (`outputtime`),
  KEY `idx_outport_inportid` (`inportid`),
  KEY `idx_outport_goods` (`goodsid`,`isdelete`)
) ENGINE=InnoDB AUTO_INCREMENT=37 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_provider` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `providername` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `zip` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `address` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `telephone` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `connectionperson` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `phone` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `bank` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `account` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `email` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `fax` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `available` int(11) DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=577 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_requisition` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `customerid` int(11) DEFAULT NULL COMMENT '领用部门(bus_customer.id)',
  `applyuser` varchar(50) DEFAULT NULL COMMENT '申请人',
  `applytime` datetime DEFAULT NULL COMMENT '申请时间',
  `status` int(11) NOT NULL DEFAULT 0 COMMENT '0待确认 1已出库 2已驳回',
  `operateperson` varchar(50) DEFAULT NULL COMMENT '确认/驳回人(库管员)',
  `confirmtime` datetime DEFAULT NULL COMMENT '确认/驳回时间',
  `rejectreason` varchar(255) DEFAULT NULL COMMENT '驳回原因',
  `remark` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_req_customerid` (`customerid`),
  KEY `idx_req_status` (`status`),
  KEY `idx_req_applytime` (`applytime`)
) ENGINE=InnoDB AUTO_INCREMENT=45 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_requisition_item` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `requisitionid` int(11) DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '领料数量',
  `saleprice` decimal(12,6) DEFAULT NULL COMMENT '出库价(默认取成本价)',
  `remark` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_reqitem_rid` (`requisitionid`),
  KEY `idx_reqitem_gid` (`goodsid`)
) ENGINE=InnoDB AUTO_INCREMENT=45 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_sales` (
  `id` varchar(32) NOT NULL COMMENT '单据ID(CK+yyyyMMddHHmmss+序号)',
  `customerid` int(11) DEFAULT NULL,
  `paytype` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `salestime` datetime DEFAULT NULL,
  `operateperson` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '出库数量',
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `batchno` varchar(32) DEFAULT NULL COMMENT '批量出库批次号（单条出库为NULL）',
  `saleprice` decimal(12,6) DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `deptid` int(11) DEFAULT NULL COMMENT '发货仓位(bus_customer.id,总库=999999);NULL=自动分配',
  `batch_id` int(11) DEFAULT NULL COMMENT '消耗的入库批次ID',
  `batch_no` varchar(64) DEFAULT NULL COMMENT '批次号(冗余，避免每行回表)',
  `cost_price` decimal(12,4) DEFAULT NULL COMMENT '批次成本价(FIFO结转成本；与saleprice售价严格分工)',
  `group_no` varchar(64) DEFAULT NULL COMMENT '同单分组号(FIFO拆行的多条明细共享)',
  `isdelete` int(11) NOT NULL DEFAULT 0,
  `month` varchar(6) DEFAULT NULL COMMENT '所属月份(yyyyMM，如202604)；导入列优先，留空按出库时间推导',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_salestime` (`salestime`),
  KEY `idx_sales_customerid` (`customerid`),
  KEY `idx_sales_dept_time` (`deptid`,`salestime`),
  KEY `idx_sales_cust_time` (`customerid`,`salestime`),
  KEY `idx_group_no` (`group_no`),
  KEY `idx_sales_goods` (`goodsid`,`isdelete`),
  KEY `idx_sales_batchno` (`batchno`),
  KEY `idx_sales_month` (`month`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_salesback` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `customerid` int(11) DEFAULT NULL,
  `paytype` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `salesbacktime` datetime DEFAULT NULL,
  `salebackprice` decimal(12,6) DEFAULT NULL,
  `operateperson` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '出库退货数量',
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `deptid` int(11) DEFAULT NULL COMMENT '回仓仓位(bus_customer.id,总库=999999);NULL=退回中心仓',
  `salesid` varchar(32) DEFAULT NULL COMMENT '来源出库单ID(bus_sales.id)',
  `isdelete` int(11) NOT NULL DEFAULT 0,
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_salesbacktime` (`salesbacktime`),
  KEY `idx_salesback_salesid` (`salesid`),
  KEY `idx_salesback_dept_time` (`deptid`,`salesbacktime`),
  KEY `idx_salesback_goods` (`goodsid`,`isdelete`)
) ENGINE=InnoDB AUTO_INCREMENT=115 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stock` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `goods_id` int(11) NOT NULL,
  `customer_id` int(11) NOT NULL,
  `number` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '部门结存数量',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_goods_customer` (`goods_id`,`customer_id`)
) ENGINE=InnoDB AUTO_INCREMENT=6076 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stock_batch` (
  `id` int(11) NOT NULL AUTO_INCREMENT COMMENT '批次ID',
  `goods_id` int(11) NOT NULL COMMENT '商品ID(bus_goods.id)',
  `customer_id` int(11) NOT NULL DEFAULT 999999 COMMENT '仓位(bus_customer.id，中心仓=999999)',
  `inport_id` varchar(32) DEFAULT NULL COMMENT '来源入库单ID(bus_inport.id)',
  `batch_no` varchar(64) NOT NULL COMMENT '批次号(IN+入库单ID+商品ID)',
  `in_price` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '入库单价(该批次成本价)',
  `in_number` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '入库数量',
  `remain_number` decimal(12,4) NOT NULL DEFAULT 0.0000 COMMENT '剩余可用数量',
  `in_time` datetime NOT NULL COMMENT '入库时间(FIFO 排序键)',
  `create_time` datetime NOT NULL COMMENT '建批时间',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注/来源说明',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_batch_no` (`batch_no`),
  KEY `idx_goods_time` (`goods_id`,`in_time`),
  KEY `idx_goods_remain` (`goods_id`,`customer_id`,`remain_number`),
  KEY `idx_inport` (`inport_id`),
  KEY `idx_fifo` (`goods_id`,`in_time`,`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='库存批次账(FIFO 成本维度)';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stock_flow` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `goods_id` int(11) NOT NULL COMMENT '商品ID（bus_goods.id）',
  `change_type` varchar(32) NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` decimal(12,4) NOT NULL COMMENT '本次变动量（带符号）',
  `after_number` decimal(12,4) NOT NULL COMMENT '本次变动后余额',
  `source_no` varchar(64) DEFAULT NULL COMMENT '来源单号/单据ID，便于追溯',
  `operateperson` varchar(64) DEFAULT NULL COMMENT '操作人',
  `operatetime` datetime NOT NULL COMMENT '变动时刻（期间变动窗口判定依据）',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `event_key` varchar(128) DEFAULT NULL COMMENT '稳定事件键（source_type:source_id[:detail]），重建幂等依据',
  `source_type` varchar(32) DEFAULT NULL COMMENT '来源类型，见 StockChangeTypeEnum；NULL=历史流水',
  `source_id` varchar(64) DEFAULT NULL COMMENT '业务凭证ID（真实单号/单据ID，不再写「入库单」这类泛化名称）',
  `event_time` datetime DEFAULT NULL COMMENT '业务发生时间（盘点/调拨取审核确认时间）',
  `seq_no` int(11) DEFAULT NULL COMMENT '重建顺序号：仅表示确定性投影顺序，不冒充真实历史提交顺序',
  `rebuild_batch_id` varchar(64) DEFAULT NULL COMMENT '所属重建批次（bus_ledger_rebuild.batch_id）',
  `is_rebuilt` tinyint(1) NOT NULL DEFAULT 0 COMMENT '1=由重建引擎按现存凭证生成；0=业务实时写入的原始流水',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stock_flow_event_key` (`event_key`),
  KEY `idx_goods_time` (`goods_id`,`operatetime`),
  KEY `idx_type_time` (`change_type`,`operatetime`)
) ENGINE=InnoDB AUTO_INCREMENT=7667 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='库存变动流水账（bus_goods.number 的每一次变动）';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stock_flow_archive` (
  `id` int(11) NOT NULL COMMENT '沿用主表ID，便于跨表追溯同一笔流水',
  `goods_id` int(11) NOT NULL COMMENT '商品ID（bus_goods.id）',
  `change_type` varchar(32) NOT NULL DEFAULT 'OTHER' COMMENT '变动类型，见 StockChangeTypeEnum',
  `change_number` decimal(12,4) NOT NULL COMMENT '本次变动量（带符号）',
  `after_number` decimal(12,4) NOT NULL COMMENT '本次变动后余额',
  `source_no` varchar(64) DEFAULT NULL COMMENT '来源单号/单据ID',
  `operateperson` varchar(64) DEFAULT NULL COMMENT '操作人',
  `operatetime` datetime NOT NULL COMMENT '变动时刻（原值，不因归档改变）',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注',
  `archived_at` datetime NOT NULL COMMENT '归档时刻',
  PRIMARY KEY (`id`),
  KEY `idx_arch_goods_time` (`goods_id`,`operatetime`),
  KEY `idx_arch_type_time` (`change_type`,`operatetime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='库存变动流水归档表（bus_stock_flow 的历史分区）';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stocktaking` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `title` varchar(100) DEFAULT NULL COMMENT '盘点名称',
  `stockuser` varchar(50) DEFAULT NULL COMMENT '盘点人',
  `stocktime` datetime DEFAULT NULL COMMENT '盘点时间',
  `submittime` datetime DEFAULT NULL COMMENT '实盘数冻结（提交）时刻，盘点期间变动窗口右端',
  `status` int(11) NOT NULL DEFAULT 0 COMMENT '0草稿 1待审核 2已审核(已调账) 3已作废',
  `operateperson` varchar(50) DEFAULT NULL COMMENT '审核/作废人(库管员)',
  `confirmtime` datetime DEFAULT NULL COMMENT '审核/作废时间',
  `remark` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_st_status` (`status`),
  KEY `idx_st_stocktime` (`stocktime`)
) ENGINE=InnoDB AUTO_INCREMENT=207 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stocktaking_item` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `stocktakingid` int(11) DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `productcode` varchar(255) DEFAULT NULL COMMENT '商品编码快照',
  `goodsname` varchar(255) DEFAULT NULL COMMENT '商品名称快照',
  `size` varchar(255) DEFAULT NULL COMMENT '规格快照',
  `booknumber` decimal(12,4) DEFAULT 0.0000 COMMENT '账面数量快照',
  `realnumber` decimal(12,4) DEFAULT NULL COMMENT '实盘数量',
  `diffnumber` decimal(12,4) DEFAULT NULL COMMENT '差异 = 实盘 - 账面',
  `remark` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_stitem_sid` (`stocktakingid`),
  KEY `idx_stitem_gid` (`goodsid`)
) ENGINE=InnoDB AUTO_INCREMENT=571649 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_stocktaking_watermark` (
  `stocktakingid` int(11) NOT NULL COMMENT '盘点单ID（与 bus_stocktaking.id 一对一）',
  `snap_flow_id` bigint(20) NOT NULL COMMENT '建单快照时刻水位 MAX(bus_stock_flow.id)，之后的流水不在快照里',
  `submit_flow_id` bigint(20) DEFAULT NULL COMMENT '提交时刻水位，提交时回填；NULL=未提交',
  PRIMARY KEY (`stocktakingid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci COMMENT='盘点单流水水位（期间变动窗口的精确边界，v1.7.3）';
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_transfer` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `fromcustomerid` int(11) DEFAULT NULL COMMENT '调出部门(bus_customer.id)',
  `tocustomerid` int(11) DEFAULT NULL COMMENT '调入部门(bus_customer.id)',
  `applyuser` varchar(50) DEFAULT NULL COMMENT '申请人',
  `applytime` datetime DEFAULT NULL COMMENT '申请时间',
  `status` int(11) NOT NULL DEFAULT 0 COMMENT '0待审核 1已执行 2已驳回',
  `operateperson` varchar(50) DEFAULT NULL COMMENT '审核人(库管员)',
  `confirmtime` datetime DEFAULT NULL COMMENT '审核时间',
  `rejectreason` varchar(255) DEFAULT NULL COMMENT '驳回原因',
  `remark` varchar(255) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_tr_from` (`fromcustomerid`),
  KEY `idx_tr_to` (`tocustomerid`),
  KEY `idx_tr_status` (`status`),
  KEY `idx_tr_applytime` (`applytime`)
) ENGINE=InnoDB AUTO_INCREMENT=312 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `bus_transfer_item` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `transferid` int(11) DEFAULT NULL,
  `goodsid` int(11) DEFAULT NULL,
  `number` decimal(12,4) DEFAULT NULL COMMENT '调拨数量',
  `remark` varchar(255) DEFAULT NULL,
  `bookstock` decimal(12,4) DEFAULT NULL COMMENT '建单时调出部门结存余额快照',
  PRIMARY KEY (`id`),
  KEY `idx_tritem_tid` (`transferid`),
  KEY `idx_tritem_gid` (`goodsid`)
) ENGINE=InnoDB AUTO_INCREMENT=312 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_dept` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `pid` int(11) DEFAULT NULL,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `open` int(11) DEFAULT NULL,
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `address` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `available` int(11) DEFAULT NULL COMMENT '状态【0不可用1可用】',
  `ordernum` int(11) DEFAULT NULL COMMENT '排序码【为了调试显示顺序】',
  `createtime` datetime DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=19 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_loginfo` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `loginname` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `loginip` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `logintime` datetime DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_loginfo_login` (`logintime`)
) ENGINE=InnoDB AUTO_INCREMENT=2070 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_notice` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `title` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `content` text CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `createtime` datetime DEFAULT NULL,
  `opername` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=24 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_permission` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `pid` int(11) DEFAULT NULL,
  `type` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL COMMENT '权限类型[menu/permission]',
  `title` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `percode` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL COMMENT '权限编码[只有type= permission才有  user:view]',
  `icon` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `href` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `target` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `open` int(11) DEFAULT NULL,
  `ordernum` int(11) DEFAULT NULL,
  `available` int(11) DEFAULT NULL COMMENT '状态【0不可用1可用】',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=297 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_role` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_general_ci DEFAULT NULL,
  `available` int(11) DEFAULT NULL,
  `createtime` datetime DEFAULT NULL,
  PRIMARY KEY (`id`) USING BTREE
) ENGINE=InnoDB AUTO_INCREMENT=12 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_role_permission` (
  `rid` int(11) NOT NULL,
  `pid` int(11) NOT NULL,
  PRIMARY KEY (`pid`,`rid`) USING BTREE,
  KEY `sys_role_permission_ibfk_1` (`pid`) USING BTREE,
  KEY `sys_role_permission_ibfk_2` (`rid`) USING BTREE,
  CONSTRAINT `sys_role_permission_ibfk_1` FOREIGN KEY (`pid`) REFERENCES `sys_permission` (`id`) ON DELETE CASCADE,
  CONSTRAINT `sys_role_permission_ibfk_2` FOREIGN KEY (`rid`) REFERENCES `sys_role` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_user` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL,
  `loginname` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL,
  `pwd` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL,
  `address` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL,
  `sex` int(11) DEFAULT NULL,
  `remark` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL,
  `deptid` int(11) DEFAULT NULL,
  `customerid` int(11) DEFAULT NULL,
  `hiredate` datetime DEFAULT NULL,
  `mgr` int(11) DEFAULT NULL COMMENT '上级领导id',
  `available` int(11) DEFAULT 1 COMMENT '是否可用，0不可用，1可用',
  `ordernum` int(11) DEFAULT NULL COMMENT '排序码',
  `type` int(11) DEFAULT NULL COMMENT '用户类型[0超级管理员，1管理员，2普通用户]',
  `imgpath` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL COMMENT '用户头像地址',
  `salt` varchar(255) CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci DEFAULT NULL COMMENT '盐',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `sys_user_loginname` (`loginname`) USING BTREE COMMENT '登陆名称唯一',
  KEY `FK_sys_dept_sys_user` (`deptid`) USING BTREE,
  KEY `idx_user_customerid` (`customerid`),
  CONSTRAINT `FK_sys_dept_sys_user` FOREIGN KEY (`deptid`) REFERENCES `sys_dept` (`id`) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB AUTO_INCREMENT=45 DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_user_role` (
  `uid` int(11) NOT NULL,
  `rid` int(11) NOT NULL,
  PRIMARY KEY (`uid`,`rid`) USING BTREE,
  KEY `FK_sys_user_role_1` (`rid`) USING BTREE,
  CONSTRAINT `FK_sys_user_role_1` FOREIGN KEY (`rid`) REFERENCES `sys_role` (`id`),
  CONSTRAINT `FK_sys_user_role_2` FOREIGN KEY (`uid`) REFERENCES `sys_user` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_uca1400_ai_ci ROW_FORMAT=DYNAMIC;
/*!40101 SET character_set_client = @saved_cs_client */;

-- ============================================================
-- 演示数据（显式列清单，与 schema 列顺序解耦）
-- ============================================================
INSERT INTO `bus_category` (`id`, `catename`, `available`)
VALUES (1, '食品饮料', 1),
       (2, '日用百货', 1),
       (3, '生鲜水果', 1),
       (4, '粮油调味', 1),
       (5, '零食糕点', 1),
       (7, '快捷创建', 1);

INSERT INTO `bus_customer` (`id`, `customername`, `zip`, `address`, `telephone`, `connectionperson`, `phone`, `bank`, `account`, `email`, `fax`, `available`)
VALUES (1, '小张超市', '430000', '武汉市武昌区中南路12号', '027-88012345', '张大明', '15279230588', '中国银行',
        '6216610100011111111', 'zhangdm@shop.com', '027-88012346', 1),
       (2, '小明超市', '518000', '深圳市南山区科技园路8号', '0755-26012345', '张小明', '13064154936', '中国银行',
        '6216610100012222222', 'zhangxm@shop.com', '0755-26012346', 1),
       (3, '快七超市', '430000', '武汉市洪山区光谷大道56号', '027-87012345', '雷文杰', '13617020687', '招商银行',
        '6225881234567777', 'leiwj@shop.com', '027-87012346', 1),
       (4, '丽云超市', '432000', '孝感市孝南区城站路103号', '0712-2801234', '射可可', '13648524759', '建设银行',
        '6227001215820444444', 'shekk@shop.com', '0712-2801235', 1),
       (5, '永辉超市（光谷店）', '430000', '武汉市东湖高新区关山大道300号', '027-87654321', '刘永辉', '15927001234',
        '中国工商银行', '6222021812005555555', 'lyh@yonghui.com', '027-87654322', 1),
       (6, '中百仓储（珞狮路店）', '430000', '武汉市洪山区珞狮路200号', '027-87650001', '王建国', '13871002345',
        '中国银行', '6216610100016666666', 'wjg@zhongbai.com', '027-87650002', 1),
       (7, '武商超市（亚贸店）', '430000', '武汉市武昌区武珞路628号', '027-87651111', '李武商', '13871112345',
        '中国建设银行', '6227001215820777777', 'lws@wushang.com', '027-87651112', 1),
       (8, '联华超市（汉口店）', '430000', '武汉市江汉区解放大道688号', '027-85660001', '赵联华', '15272001234',
        '招商银行', '6225881234568888', 'zlh@lianhua.com', '027-85660002', 1),
       (9, '华联超市（光谷步行街店）', '430000', '武汉市东湖高新区步行街101号', '027-87652222', '孙华联', '13871222345',
        '中国农业银行', '6228480402569999999', 'shl@hualian.com', '027-87652223', 1),
       (10, '物美超市（南湖店）', '430000', '武汉市洪山区南湖大道150号', '027-87653333', '周物美', '15273001234',
        '中国工商银行', '6222021812001010101', 'zwm@wumei.com', '027-87653334', 1),
       (11, '家家悦超市（江夏店）', '430000', '武汉市江夏区纸坊大街88号', '027-87990001', '钱家悦', '13871992345',
        '中国银行', '6216610100011112222', 'qjj@jiajiayue.com', '027-87990002', 1),
       (12, '芙蓉兴盛（青山店）', '430000', '武汉市青山区和平大道500号', '027-86330001', '冯兴盛', '15274001234',
        '中国建设银行', '6227001215820333333', 'fxs@furong.com', '027-86330002', 1);

INSERT INTO `bus_goods` (`id`, `goodsname`, `providerid`, `categoryid`, `produceplace`, `size`, `goodspackage`, `productcode`, `promitcode`, `description`, `price`, `number`, `dangernum`, `goodsimg`, `available`)
VALUES (1, '旺旺雪饼（大包）', 1, 5, '湖北省仙桃市', '258g/包', '袋', 'SC10120250001', 'SP10120250001',
        '经典雪饼，香脆可口', 12.5, 71, 100, NULL, 1),
       (2, '旺旺大礼包', 1, 5, '湖北省仙桃市', '500g/盒', '盒', 'SC10120250002', 'SP10120250002', '节日送礼佳品', 35,
        33, 50, NULL, 1),
       (3, '旺旺小馒头', 1, 5, '湖北省仙桃市', '210g/包', '袋', 'SC10120250003', 'SP10120250003', '入口即化，老少皆宜',
        8.5, 435, 80, NULL, 1),
       (4, '旺旺仙贝', 1, 5, '湖北省仙桃市', '200g/包', '袋', 'SC10120250004', 'SP10120250004', '仙贝脆片', 10, 274, 80,
        NULL, 1),
       (5, '娃哈哈AD钙奶', 3, 1, '浙江省杭州市', '220ML*24瓶/箱', '箱', 'SC30120250001', 'SP30120250001', '经典AD钙奶',
        28, 521, 100, NULL, 1),
       (6, '娃哈哈纯净水', 3, 1, '浙江省杭州市', '596ML*24瓶/箱', '箱', 'SC30120250002', 'SP30120250002', '纯净水', 22,
        1031, 150, NULL, 1),
       (7, '娃哈哈八宝粥', 3, 1, '浙江省杭州市', '360g*12罐/箱', '箱', 'SC30120250003', 'SP30120250003',
        '桂圆莲子八宝粥', 45, 302, 60, NULL, 1),
       (8, '达利园小面包', 2, 5, '湖北省汉川市', '400g/包', '袋', 'SC20120250001', 'SP20120250001', '软面包，早餐优选',
        9.8, 368, 100, NULL, 1),
       (9, '达利园蛋黄派', 2, 5, '湖北省汉川市', '360g/盒', '盒', 'SC20120250002', 'SP20120250002', '蛋黄夹心', 13.5,
        220, 60, NULL, 1),
       (10, '达利园好吃点', 2, 5, '湖北省汉川市', '200g/包', '袋', 'SC20120250003', 'SP20120250003', '香脆饼干', 7.5,
        260, 80, NULL, 1),
       (11, '蒙牛纯牛奶', 4, 1, '内蒙古呼和浩特', '250ML*24盒/箱', '箱', 'SC40120250001', 'SP40120250001', '纯牛奶', 58,
        466, 80, NULL, 1),
       (12, '蒙牛酸奶', 4, 1, '内蒙古呼和浩特', '200g*12杯/箱', '箱', 'SC40120250002', 'SP40120250002', '原味酸奶', 42,
        449, 60, NULL, 1),
       (13, '伊利纯牛奶', 5, 1, '内蒙古呼和浩特', '250ML*24盒/箱', '箱', 'SC50120250001', 'SP50120250001', '纯牛奶', 56,
        526, 80, NULL, 1),
       (14, '伊利安慕希', 5, 1, '内蒙古呼和浩特', '205g*12盒/箱', '箱', 'SC50120250002', 'SP50120250002', '希腊酸奶',
        52, 375, 60, NULL, 1),
       (15, '伊利金典', 5, 1, '内蒙古呼和浩特', '250ML*12盒/箱', '箱', 'SC50120250003', 'SP50120250003', '高端有机奶',
        68, 150, 40, NULL, 1),
       (16, '可口可乐', 6, 1, '上海市', '330ML*24罐/箱', '箱', 'SC60120250001', 'SP60120250001', '经典可乐', 48, 708,
        100, NULL, 1),
       (17, '百事可乐', 6, 1, '上海市', '330ML*24罐/箱', '箱', 'SC60120250002', 'SP60120250002', '百事可乐', 46, 600,
        100, NULL, 1),
       (18, '雪碧', 6, 1, '上海市', '330ML*24罐/箱', '箱', 'SC60120250003', 'SP60120250003', '柠檬味汽水', 48, 495, 100,
        NULL, 1),
       (19, '康师傅红烧牛肉面', 7, 4, '天津市', '108g*5包/袋', '袋', 'SC70120250001', 'SP70120250001', '经典红烧牛肉面',
        12.5, 1046, 120, NULL, 1),
       (20, '康师傅冰红茶', 7, 1, '天津市', '500ML*15瓶/箱', '箱', 'SC70120250002', 'SP70120250002', '冰红茶', 32, 690,
        100, NULL, 1),
       (21, '统一老坛酸菜面', 7, 4, '天津市', '110g*5包/袋', '袋', 'SC70120250003', 'SP70120250003', '老坛酸菜牛肉面',
        13, 440, 80, NULL, 1),
       (22, '农夫山泉', 8, 1, '浙江省杭州市', '550ML*24瓶/箱', '箱', 'SC80120250001', 'SP80120250001', '天然矿泉水', 36,
        1170, 150, NULL, 1),
       (23, '农夫山泉（大桶）', 8, 1, '浙江省杭州市', '4L/桶', '桶', 'SC80120250002', 'SP80120250002', '家庭装矿泉水', 12,
        427, 60, NULL, 1),
       (24, '维他命水', 8, 1, '浙江省杭州市', '500ML*15瓶/箱', '箱', 'SC80120250003', 'SP80120250003', '补充维他命', 38,
        250, 50, NULL, 1),
       (25, '红牛', 8, 1, '浙江省杭州市', '250ML*24罐/箱', '箱', 'SC80120250004', 'SP80120250004', '功能饮料', 120, 250,
        500, NULL, 1),
       (27, '燕麦', 1, 1, NULL, '1', '1', '1', '1', NULL, 11, 20, 10, NULL, 1);

INSERT INTO `bus_inport` (`id`, `paytype`, `inporttime`, `operateperson`, `number`, `remark`, `inportprice`, `providerid`, `goodsid`, `isdelete`)
VALUES (1, '银联', '2026-03-02 09:15:00', '超级管理员', 400, '月初备货', 8.5, 1, 1, 0),
       (2, '银联', '2026-03-02 09:30:00', '超级管理员', 100, '月初备货', 22, 1, 2, 0),
       (3, '银联', '2026-03-02 10:00:00', '超级管理员', 200, '月初备货', 5.5, 1, 3, 0),
       (4, '银联', '2026-03-02 10:15:00', '超级管理员', 150, '月初备货', 6, 1, 4, 0),
       (5, '支付宝', '2026-03-03 08:30:00', '落亦-', 300, '补货', 18, 3, 5, 0),
       (6, '支付宝', '2026-03-03 09:00:00', '落亦-', 400, '补货', 14, 3, 6, 0),
       (7, '支付宝', '2026-03-03 09:30:00', '落亦-', 150, '补货', 28, 3, 7, 0),
       (8, '微信', '2026-03-04 08:45:00', '李月素', 200, '常规进货', 6, 2, 8, 0),
       (9, '微信', '2026-03-04 09:00:00', '李月素', 150, '常规进货', 8.5, 2, 9, 0),
       (10, '微信', '2026-03-04 09:15:00', '李月素', 200, '常规进货', 4.5, 2, 10, 0),
       (11, '银联', '2026-03-05 08:30:00', '超级管理员', 200, '乳品备货', 38, 4, 11, 0),
       (12, '银联', '2026-03-05 09:00:00', '超级管理员', 150, '乳品备货', 28, 4, 12, 0),
       (13, '银联', '2026-03-05 09:30:00', '超级管理员', 200, '乳品备货', 37, 5, 13, 0),
       (14, '银联', '2026-03-05 10:00:00', '超级管理员', 180, '乳品备货', 34, 5, 14, 0),
       (15, '银联', '2026-03-05 10:30:00', '超级管理员', 100, '高端奶备货', 45, 5, 15, 0),
       (16, '支付宝', '2026-03-06 08:30:00', '落亦-', 250, '饮料备货', 32, 6, 16, 0),
       (17, '支付宝', '2026-03-06 09:00:00', '落亦-', 250, '饮料备货', 30, 6, 17, 0),
       (18, '支付宝', '2026-03-06 09:30:00', '落亦-', 200, '饮料备货', 32, 6, 18, 0),
       (19, '微信', '2026-03-07 08:30:00', '赵六', 300, '方便面备货', 7.5, 7, 19, 0),
       (20, '微信', '2026-03-07 09:00:00', '赵六', 250, '饮料备货', 20, 7, 20, 0),
       (21, '微信', '2026-03-07 09:30:00', '赵六', 200, '方便面备货', 8, 7, 21, 0),
       (22, '银联', '2026-03-08 08:30:00', '超级管理员', 400, '水饮备货', 22, 8, 22, 0),
       (23, '银联', '2026-03-08 09:00:00', '超级管理员', 200, '大桶水', 7, 8, 23, 0),
       (24, '银联', '2026-03-08 09:30:00', '超级管理员', 150, '维他命水', 24, 8, 24, 0),
       (25, '银联', '2026-03-08 10:00:00', '超级管理员', 100, '红牛', 78, 8, 25, 0),
       (26, '支付宝', '2026-03-15 09:00:00', '落亦-', 120, '雪饼补货', 8.5, 1, 1, 0),
       (27, '支付宝', '2026-03-15 09:30:00', '落亦-', 100, '大礼包补货', 22, 1, 2, 0),
       (28, '微信', '2026-03-18 08:30:00', '李月素', 200, 'AD钙奶补货', 18, 3, 5, 0),
       (29, '微信', '2026-03-18 09:00:00', '李月素', 100, '八宝粥补货', 28, 3, 7, 0),
       (30, '银联', '2026-03-20 08:30:00', '超级管理员', 100, '蒙牛纯牛奶补货', 38, 4, 11, 0),
       (31, '银联', '2026-03-22 09:00:00', '超级管理员', 150, '农夫山泉补货', 22, 8, 22, 0),
       (32, '支付宝', '2026-03-25 08:30:00', '落亦-', 100, '可乐补货', 32, 6, 16, 0),
       (33, '支付宝', '2026-03-25 09:00:00', '落亦-', 100, '雪碧补货', 32, 6, 18, 0),
       (34, '微信', '2026-03-28 08:30:00', '赵六', 150, '方便面补货', 7.5, 7, 19, 0),
       (35, '微信', '2026-03-28 09:00:00', '赵六', 100, '冰红茶补货', 20, 7, 20, 0),
       (36, '银联', '2026-04-01 09:00:00', '超级管理员', 150, '月初补货', 8.5, 1, 1, 0),
       (37, '银联', '2026-04-01 09:30:00', '超级管理员', 100, '月初补货', 5.5, 1, 3, 0),
       (38, '银联', '2026-04-01 10:00:00', '超级管理员', 100, '月初补货', 6, 1, 4, 0),
       (39, '支付宝', '2026-04-02 08:30:00', '落亦-', 200, 'AD钙奶进货', 18, 3, 5, 0),
       (40, '支付宝', '2026-04-02 09:00:00', '落亦-', 200, '纯净水进货', 14, 3, 6, 0),
       (41, '微信', '2026-04-03 08:30:00', '李月素', 100, '小面包进货', 6, 2, 8, 0),
       (42, '微信', '2026-04-03 09:00:00', '李月素', 100, '蛋黄派进货', 8.5, 2, 9, 0),
       (43, '银联', '2026-04-05 08:30:00', '超级管理员', 150, '蒙牛纯牛奶', 38, 4, 11, 0),
       (44, '银联', '2026-04-05 09:00:00', '超级管理员', 100, '蒙牛酸奶', 28, 4, 12, 0),
       (45, '银联', '2026-04-05 09:30:00', '超级管理员', 150, '伊利纯牛奶', 37, 5, 13, 0),
       (46, '银联', '2026-04-05 10:00:00', '超级管理员', 100, '安慕希', 34, 5, 14, 0),
       (47, '支付宝', '2026-04-07 08:30:00', '落亦-', 150, '可口可乐', 32, 6, 16, 0),
       (48, '支付宝', '2026-04-07 09:00:00', '落亦-', 150, '百事可乐', 30, 6, 17, 0),
       (49, '支付宝', '2026-04-07 09:30:00', '落亦-', 100, '雪碧', 32, 6, 18, 0),
       (50, '微信', '2026-04-08 08:30:00', '赵六', 200, '红烧牛肉面', 7.5, 7, 19, 0),
       (51, '微信', '2026-04-08 09:00:00', '赵六', 150, '冰红茶', 20, 7, 20, 0),
       (52, '微信', '2026-04-08 09:30:00', '赵六', 100, '老坛酸菜面', 8, 7, 21, 0),
       (53, '银联', '2026-04-10 08:30:00', '超级管理员', 300, '农夫山泉', 22, 8, 22, 0),
       (54, '银联', '2026-04-10 09:00:00', '超级管理员', 100, '大桶水', 7, 8, 23, 0),
       (55, '银联', '2026-04-10 09:30:00', '超级管理员', 80, '红牛', 78, 8, 25, 0),
       (56, '支付宝', '2026-04-15 09:00:00', '落亦-', 100, '旺旺雪饼补货', 8.5, 1, 1, 0),
       (57, '支付宝', '2026-04-15 09:30:00', '落亦-', 80, '旺旺仙贝补货', 6, 1, 4, 0),
       (58, '微信', '2026-04-18 08:30:00', '李月素', 150, '纯净水补货', 14, 3, 6, 0),
       (59, '微信', '2026-04-18 09:00:00', '李月素', 100, '八宝粥补货', 28, 3, 7, 0),
       (60, '银联', '2026-04-20 08:30:00', '超级管理员', 100, '金典补货', 45, 5, 15, 0),
       (61, '银联', '2026-04-22 09:00:00', '超级管理员', 100, '伊利安慕希补货', 34, 5, 14, 0),
       (62, '支付宝', '2026-04-25 08:30:00', '落亦-', 100, '可口可乐补货', 32, 6, 16, 0),
       (63, '微信', '2026-04-28 08:30:00', '赵六', 100, '方便面补货', 7.5, 7, 19, 0),
       (64, '银联', '2026-05-02 09:00:00', '超级管理员', 200, '月初备货', 8.5, 1, 1, 0),
       (65, '银联', '2026-05-02 09:30:00', '超级管理员', 100, '月初备货', 22, 1, 2, 0),
       (66, '银联', '2026-05-02 10:00:00', '超级管理员', 150, '月初备货', 5.5, 1, 3, 0),
       (67, '支付宝', '2026-05-03 08:30:00', '落亦-', 250, 'AD钙奶', 18, 3, 5, 0),
       (68, '支付宝', '2026-05-03 09:00:00', '落亦-', 300, '纯净水', 14, 3, 6, 0),
       (69, '微信', '2026-05-04 08:30:00', '李月素', 150, '小面包', 6, 2, 8, 0),
       (70, '微信', '2026-05-04 09:00:00', '李月素', 100, '好吃点', 4.5, 2, 10, 0),
       (71, '银联', '2026-05-05 08:30:00', '超级管理员', 200, '蒙牛纯牛奶', 38, 4, 11, 0),
       (72, '银联', '2026-05-05 09:00:00', '超级管理员', 150, '蒙牛酸奶', 28, 4, 12, 0),
       (73, '银联', '2026-05-05 09:30:00', '超级管理员', 200, '伊利纯牛奶', 37, 5, 13, 0),
       (74, '银联', '2026-05-05 10:00:00', '超级管理员', 150, '安慕希', 34, 5, 14, 0),
       (75, '支付宝', '2026-05-06 08:30:00', '落亦-', 200, '可口可乐', 32, 6, 16, 0),
       (76, '支付宝', '2026-05-06 09:00:00', '落亦-', 200, '百事可乐', 30, 6, 17, 0),
       (77, '支付宝', '2026-05-06 09:30:00', '落亦-', 150, '雪碧', 32, 6, 18, 0),
       (78, '微信', '2026-05-07 08:30:00', '赵六', 250, '红烧牛肉面', 7.5, 7, 19, 0),
       (79, '微信', '2026-05-07 09:00:00', '赵六', 200, '冰红茶', 20, 7, 20, 0),
       (80, '微信', '2026-05-07 09:30:00', '赵六', 150, '老坛酸菜面', 8, 7, 21, 0),
       (81, '银联', '2026-05-08 08:30:00', '超级管理员', 300, '农夫山泉', 22, 8, 22, 0),
       (82, '银联', '2026-05-08 09:00:00', '超级管理员', 150, '大桶水', 7, 8, 23, 0),
       (83, '银联', '2026-05-08 09:30:00', '超级管理员', 100, '维他命水', 24, 8, 24, 0),
       (84, '银联', '2026-05-08 10:00:00', '超级管理员', 80, '红牛', 78, 8, 25, 0),
       (85, '支付宝', '2026-05-15 09:00:00', '落亦-', 100, '旺旺雪饼补货', 8.5, 1, 1, 0),
       (86, '微信', '2026-05-15 09:30:00', '李月素', 100, '小馒头补货', 5.5, 1, 3, 0),
       (87, '银联', '2026-05-16 08:30:00', '超级管理员', 100, '蒙牛纯牛奶补货', 38, 4, 11, 0),
       (88, '支付宝', '2026-05-18 09:00:00', '落亦-', 100, '可口可乐补货', 32, 6, 16, 0),
       (89, '微信', '2026-05-19 08:30:00', '赵六', 100, '方便面补货', 7.5, 7, 19, 0),
       (90, '银联', '2026-05-19 09:00:00', '超级管理员', 150, '农夫山泉补货', 22, 8, 22, 0),
       (91, '银行卡', '2026-05-21 07:15:47', '超级管理员', 20, '1', 10, 8, 23, 0),
       (92, '现金', '2026-05-21 07:42:07', '超级管理员', 49, NULL, 2, 4, 12, 0),
       (93, '微信', '2026-05-22 04:41:43', '超级管理员', 10, NULL, 1, 1, 27, 0);

INSERT INTO `bus_operation_log` (`id`, `type`, `module`, `description`, `operateperson`, `operatetime`)
VALUES (1, '删除', '商品管理', '删除商品: 康师傅白开水', '超级管理员', '2026-05-21 08:21:25'),
       (2, '添加', '供应商管理', '添加供应商: 测试', '超级管理员', '2026-05-21 08:21:40'),
       (3, '添加', '退回供应商', '进货退货, 进货单ID=92, 数量=1', '超级管理员', '2026-05-21 08:21:54'),
       (4, '删除', '销售退回', '取消销售退货 ID=12', '超级管理员', '2026-05-21 08:23:20'),
       (5, '添加', '商品销售', '销售商品: 旺旺大礼包, 数量: 20', '超级管理员', '2026-05-21 08:27:54'),
       (6, '添加', '商品管理', '添加商品: 燕麦', '超级管理员', '2026-05-22 04:31:50'),
       (7, '修改', '商品管理', '修改商品: 燕麦', '超级管理员', '2026-05-22 04:32:02'),
       (8, '添加', '商品进货', '进货商品: 燕麦, 数量: 10', '超级管理员', '2026-05-22 04:41:43'),
       (9, '添加', '商品销售', '销售商品: 燕麦, 数量: 10', '超级管理员', '2026-05-22 04:42:05'),
       (10, '添加', '供应商管理', '添加供应商: 1', '超级管理员', '2026-05-22 05:03:59'),
       (11, '添加', '商品分类', '添加分类: 1', '超级管理员', '2026-05-22 05:04:08'),
       (12, '删除', '商品分类', '删除分类: 1', '超级管理员', '2026-05-22 05:09:49'),
       (13, '上架', '商品管理', '上架商品: null', '超级管理员', '2026-05-25 03:17:29'),
       (14, '修改', '商品管理', '修改商品: 燕麦', '超级管理员', '2026-05-25 03:17:33'),
       (15, '修改', '商品管理', '修改商品: 燕麦', '超级管理员', '2026-05-25 03:18:44'),
       (16, '修改', '供应商管理', '修改供应商: 1', '超级管理员', '2026-05-25 06:36:09'),
       (17, '添加', '商品分类', '添加分类: 快捷创建', '超级管理员', '2026-05-25 07:52:46'),
       (18, '删除', '退回供应商', '删除退货记录 ID=11', '超级管理员', '2026-05-25 08:09:21'),
       (19, '添加', '商品进货', '进货商品: 燕麦, 数量: 100', '超级管理员', '2026-05-25 08:27:03'),
       (20, '添加', '退回供应商', '进货退货, 进货单ID=94, 数量=10', '超级管理员', '2026-05-25 08:27:12'),
       (21, '删除', '商品进货', '删除进货记录 ID=94', '超级管理员', '2026-05-25 08:27:47'),
       (22, '添加', '商品进货', '进货商品: 燕麦, 数量: 100', '超级管理员', '2026-05-25 08:46:14'),
       (23, '添加', '退回供应商', '进货退货, 进货单ID=95, 数量=10', '超级管理员', '2026-05-25 08:46:26'),
       (24, '添加', '退回供应商', '进货退货, 进货单ID=95, 数量=20', '超级管理员', '2026-05-25 08:46:42'),
       (25, '删除', '退回供应商', '取消退货 ID=14', '超级管理员', '2026-05-25 08:46:48'),
       (26, '删除', '商品进货', '删除进货记录 ID=95', '超级管理员', '2026-05-25 08:47:02'),
       (27, '添加', '商品销售', '销售商品: 伊利安慕希, 数量: 100', '超级管理员', '2026-05-25 08:47:26'),
       (28, '添加', '销售退回', '销售退货, 销售单ID=125, 数量=10', '超级管理员', '2026-05-25 08:47:52'),
       (29, '添加', '销售退回', '销售退货, 销售单ID=125, 数量=20', '超级管理员', '2026-05-25 08:48:03'),
       (30, '删除', '销售退回', '取消销售退货 ID=13', '超级管理员', '2026-05-25 08:48:08'),
       (31, '删除', '商品销售', '删除销售记录 ID=1', '超级管理员', '2026-05-25 09:37:18'),
       (32, '删除', '商品销售', '删除销售记录 ID=2', '超级管理员', '2026-05-25 09:37:20'),
       (33, '删除', '商品销售', '删除销售记录 ID=7', '超级管理员', '2026-05-25 09:37:23'),
       (34, '删除', '商品销售', '删除销售记录 ID=8', '超级管理员', '2026-05-25 09:37:25'),
       (35, '删除', '商品销售', '删除销售记录 ID=9', '超级管理员', '2026-05-25 09:37:27');

INSERT INTO `bus_outport` (`id`, `providerid`, `paytype`, `outputtime`, `operateperson`, `outportprice`, `number`, `remark`, `goodsid`, `inportid`, `isdelete`)
VALUES (1, 3, '支付宝', '2026-03-12 14:30:00', '落亦-', 18.00, 20, '部分AD钙奶临期退回', 5, NULL, 0),
       (2, 1, '微信', '2026-03-20 10:15:00', '李月素', 8.50, 15, '包装破损', 1, NULL, 0),
       (3, 4, '银联', '2026-03-28 16:00:00', '超级管理员', 38.00, 10, '蒙牛纯牛奶胀包', 11, NULL, 0),
       (4, 6, '支付宝', '2026-04-05 11:30:00', '落亦-', 32.00, 8, '可口可乐罐体凹陷', 16, NULL, 0),
       (5, 2, '微信', '2026-04-12 09:45:00', '李月素', 6.00, 12, '小面包临期退回', 8, NULL, 0),
       (6, 5, '银联', '2026-04-20 15:00:00', '超级管理员', 37.00, 5, '伊利纯牛奶过期退回', 13, NULL, 0),
       (7, 7, '微信', '2026-04-28 10:30:00', '赵六', 7.50, 10, '方便面外包装损坏', 19, NULL, 0),
       (8, 8, '银联', '2026-05-05 14:00:00', '超级管理员', 22.00, 15, '农夫山泉瓶盖漏水', 22, NULL, 0),
       (9, 3, '支付宝', '2026-05-12 11:00:00', '落亦-', 28.00, 8, '八宝粥罐体生锈', 7, NULL, 0),
       (10, 5, '银联', '2026-05-18 16:30:00', '超级管理员', 45.00, 5, '金典包装破损', 15, NULL, 0);

INSERT INTO `bus_provider` (`id`, `providername`, `zip`, `address`, `telephone`, `connectionperson`, `phone`, `bank`, `account`, `email`, `fax`, `available`)
VALUES (1, '旺旺食品集团', '434000', '湖北省仙桃市旺旺工业园', '0728-4124312', '林志明', '13413441141', '中国农业银行',
        '6228480402564893017', 'wangwang@food.com', '0728-4124313', 1),
       (2, '达利园食品集团', '430000', '湖北省武汉市汉川经济开发区', '027-85861234', '陈大明', '13871234567',
        '中国工商银行', '6222021812003456789', 'daliyuan@food.com', '027-85861235', 1),
       (3, '娃哈哈集团', '310000', '浙江省杭州市清泰街160号', '0571-87026111', '王建林', '13957123456', '中国建设银行',
        '6227001215820345678', 'wahaha@group.com', '0571-87026112', 1),
       (4, '蒙牛乳业集团', '010000', '内蒙古呼和浩特市和林格尔县', '0471-7392888', '张丽华', '13617252689', '中国银行',
        '6216610100012345678', 'mengniu@dairy.com', '0471-7392889', 1),
       (5, '伊利实业集团', '010000', '内蒙古呼和浩特市金山开发区', '0471-3388888', '李雪琴', '13698560566',
        '中国建设银行', '6227001215820987654', 'yili@dairy.com', '0471-3388889', 1),
       (6, '可口可乐（中国）', '200000', '上海市闵行区紫竹科学园区', '021-23061888', '赵明强', '13816123456', '汇丰银行',
        '6222021812009876543', 'cocacola@cn.com', '021-23061889', 1),
       (7, '康师傅控股', '300000', '天津市经济技术开发区', '022-25321888', '周杰伦', '13821234567', '中国农业银行',
        '6228480402567890123', 'kangshifu@food.com', '022-25321889', 1),
       (8, '农夫山泉股份', '310000', '浙江省杭州市西湖区', '0571-87091888', '钟小慧', '13957987654', '招商银行',
        '6225881234567890', 'nongfu@water.com', '0571-87091889', 1),
       (9, '测试', NULL, '1', NULL, '1', '1', NULL, NULL, NULL, NULL, 1),
       (10, '1', NULL, '4', NULL, '2', '3', NULL, NULL, NULL, NULL, 1);

INSERT INTO `bus_sales` (`id`, `customerid`, `paytype`, `salestime`, `operateperson`, `number`, `remark`, `saleprice`, `goodsid`, `isdelete`)
VALUES (1, 1, '微信', '2026-03-03 10:20:00', '落亦-', 20, '小张超市进货', 250.00, 1, 1),
       (2, 1, '微信', '2026-03-03 10:25:00', '落亦-', 10, '小张超市进货', 350.00, 2, 1),
       (3, 3, '支付宝', '2026-03-04 09:15:00', '李月素', 30, '快七超市进货', 840.00, 5, 0),
       (4, 3, '支付宝', '2026-03-04 09:20:00', '李月素', 20, '快七超市进货', 440.00, 6, 0),
       (5, 2, '银联', '2026-03-05 14:00:00', '赵六', 15, '小明超市进货', 187.50, 1, 0),
       (6, 2, '银联', '2026-03-05 14:05:00', '赵六', 10, '小明超市进货', 125.00, 4, 0),
       (7, 5, '微信', '2026-03-06 08:45:00', '落亦-', 50, '永辉超市进货', 625.00, 1, 1),
       (8, 5, '微信', '2026-03-06 08:50:00', '落亦-', 30, '永辉超市进货', 1050.00, 2, 1),
       (9, 5, '微信', '2026-03-06 09:00:00', '落亦-', 40, '永辉超市进货', 1120.00, 5, 1),
       (10, 6, '支付宝', '2026-03-07 09:30:00', '李月素', 25, '中百仓储进货', 312.50, 1, 0),
       (11, 6, '支付宝', '2026-03-07 09:35:00', '李月素', 20, '中百仓储进货', 250.00, 3, 0),
       (12, 4, '微信', '2026-03-08 10:00:00', '落亦-', 10, '丽云超市进货', 125.00, 1, 0),
       (13, 4, '微信', '2026-03-08 10:05:00', '落亦-', 8, '丽云超市进货', 100.00, 4, 0),
       (14, 7, '银联', '2026-03-10 09:00:00', '赵六', 40, '武商超市进货', 500.00, 1, 0),
       (15, 7, '银联', '2026-03-10 09:05:00', '赵六', 25, '武商超市进货', 875.00, 2, 0),
       (16, 7, '银联', '2026-03-10 09:10:00', '赵六', 30, '武商超市进货', 840.00, 5, 0),
       (17, 8, '支付宝', '2026-03-11 08:30:00', '落亦-', 30, '联华超市进货', 375.00, 1, 0),
       (18, 8, '支付宝', '2026-03-11 08:35:00', '落亦-', 20, '联华超市进货', 700.00, 2, 0),
       (19, 9, '微信', '2026-03-12 14:00:00', '李月素', 35, '华联超市进货', 980.00, 11, 0),
       (20, 9, '微信', '2026-03-12 14:05:00', '李月素', 20, '华联超市进货', 1040.00, 14, 0),
       (21, 10, '银联', '2026-03-14 09:00:00', '赵六', 20, '物美超市进货', 250.00, 1, 0),
       (22, 10, '银联', '2026-03-14 09:05:00', '赵六', 15, '物美超市进货', 187.50, 3, 0),
       (23, 11, '微信', '2026-03-15 10:30:00', '落亦-', 25, '家家悦进货', 600.00, 16, 0),
       (24, 11, '微信', '2026-03-15 10:35:00', '落亦-', 20, '家家悦进货', 600.00, 18, 0),
       (25, 12, '支付宝', '2026-03-17 09:00:00', '李月素', 15, '芙蓉兴盛进货', 187.50, 19, 0),
       (26, 12, '支付宝', '2026-03-17 09:05:00', '李月素', 10, '芙蓉兴盛进货', 320.00, 20, 0),
       (27, 1, '微信', '2026-03-19 14:30:00', '落亦-', 15, '小张超市补货', 187.50, 1, 0),
       (28, 1, '微信', '2026-03-19 14:35:00', '落亦-', 10, '小张超市补货', 85.00, 3, 0),
       (29, 5, '银联', '2026-03-21 09:00:00', '赵六', 30, '永辉超市补货', 1740.00, 11, 0),
       (30, 5, '银联', '2026-03-21 09:05:00', '赵六', 20, '永辉超市补货', 1160.00, 13, 0),
       (31, 6, '支付宝', '2026-03-23 08:30:00', '落亦-', 20, '中百仓储补货', 250.00, 1, 0),
       (32, 6, '支付宝', '2026-03-23 08:35:00', '落亦-', 15, '中百仓储补货', 525.00, 7, 0),
       (33, 3, '微信', '2026-03-25 10:00:00', '李月素', 21, '快七超市补货', 240.00, 8, 0),
       (34, 3, '微信', '2026-03-25 10:05:00', '李月素', 15, '快七超市补货', 202.50, 9, 0),
       (35, 9, '银联', '2026-03-27 14:00:00', '赵六', 25, '华联超市补货', 350.00, 16, 0),
       (36, 9, '银联', '2026-03-27 14:05:00', '赵六', 20, '华联超市补货', 680.00, 22, 0),
       (37, 10, '微信', '2026-03-29 09:30:00', '落亦-', 15, '物美超市补货', 187.50, 19, 0),
       (38, 10, '微信', '2026-03-29 09:35:00', '落亦-', 10, '物美超市补货', 125.00, 21, 0),
       (39, 12, '支付宝', '2026-03-31 10:00:00', '李月素', 10, '芙蓉兴盛月末进货', 125.00, 1, 0),
       (40, 12, '支付宝', '2026-03-31 10:05:00', '李月素', 8, '芙蓉兴盛月末进货', 96.00, 23, 0),
       (41, 5, '银联', '2026-04-01 08:30:00', '超级管理员', 60, '永辉月初大单', 750.00, 1, 0),
       (42, 5, '银联', '2026-04-01 08:35:00', '超级管理员', 40, '永辉月初大单', 1400.00, 2, 0),
       (43, 5, '银联', '2026-04-01 08:40:00', '超级管理员', 50, '永辉月初大单', 1400.00, 5, 0),
       (44, 6, '微信', '2026-04-02 09:00:00', '落亦-', 30, '中百仓储进货', 375.00, 1, 0),
       (45, 6, '微信', '2026-04-02 09:05:00', '落亦-', 25, '中百仓储进货', 312.50, 3, 0),
       (46, 7, '支付宝', '2026-04-03 14:00:00', '李月素', 35, '武商超市进货', 437.50, 1, 0),
       (47, 7, '支付宝', '2026-04-03 14:05:00', '李月素', 20, '武商超市进货', 700.00, 2, 0),
       (48, 7, '支付宝', '2026-04-03 14:10:00', '李月素', 30, '武商超市进货', 840.00, 5, 0),
       (49, 8, '银联', '2026-04-05 09:00:00', '赵六', 40, '联华超市进货', 500.00, 1, 0),
       (50, 8, '银联', '2026-04-05 09:05:00', '赵六', 30, '联华超市进货', 1050.00, 2, 0),
       (51, 9, '微信', '2026-04-06 08:30:00', '落亦-', 30, '华联超市进货', 840.00, 11, 0),
       (52, 9, '微信', '2026-04-06 08:35:00', '落亦-', 25, '华联超市进货', 1300.00, 14, 0),
       (53, 10, '支付宝', '2026-04-07 09:30:00', '李月素', 25, '物美超市进货', 312.50, 1, 0),
       (54, 10, '支付宝', '2026-04-07 09:35:00', '李月素', 20, '物美超市进货', 680.00, 22, 0),
       (55, 11, '银联', '2026-04-08 10:00:00', '赵六', 30, '家家悦进货', 375.00, 1, 0),
       (56, 11, '银联', '2026-04-08 10:05:00', '赵六', 20, '家家悦进货', 250.00, 4, 0),
       (57, 12, '微信', '2026-04-09 14:00:00', '落亦-', 20, '芙蓉兴盛进货', 640.00, 16, 0),
       (58, 12, '微信', '2026-04-09 14:05:00', '落亦-', 15, '芙蓉兴盛进货', 450.00, 18, 0),
       (59, 1, '支付宝', '2026-04-10 09:00:00', '李月素', 20, '小张超市进货', 250.00, 1, 0),
       (60, 1, '支付宝', '2026-04-10 09:05:00', '李月素', 15, '小张超市进货', 127.50, 8, 0),
       (61, 3, '银联', '2026-04-12 10:00:00', '赵六', 25, '快七超市进货', 312.50, 1, 0),
       (62, 3, '银联', '2026-04-12 10:05:00', '赵六', 20, '快七超市进货', 560.00, 11, 0),
       (63, 5, '微信', '2026-04-14 08:30:00', '落亦-', 40, '永辉超市补货', 1120.00, 5, 0),
       (64, 5, '微信', '2026-04-14 08:35:00', '落亦-', 30, '永辉超市补货', 1560.00, 16, 0),
       (65, 6, '支付宝', '2026-04-16 09:00:00', '李月素', 25, '中百仓储补货', 875.00, 7, 0),
       (66, 6, '支付宝', '2026-04-16 09:05:00', '李月素', 20, '中百仓储补货', 270.00, 10, 0),
       (67, 8, '银联', '2026-04-18 14:00:00', '赵六', 30, '联华超市补货', 360.00, 22, 0),
       (68, 8, '银联', '2026-04-18 14:05:00', '赵六', 20, '联华超市补货', 240.00, 23, 0),
       (69, 9, '微信', '2026-04-20 09:00:00', '落亦-', 25, '华联超市补货', 700.00, 11, 0),
       (70, 9, '微信', '2026-04-20 09:05:00', '落亦-', 20, '华联超市补货', 1160.00, 15, 0),
       (71, 11, '支付宝', '2026-04-22 10:00:00', '李月素', 20, '家家悦补货', 240.00, 8, 0),
       (72, 11, '支付宝', '2026-04-22 10:05:00', '李月素', 15, '家家悦补货', 202.50, 9, 0),
       (73, 12, '银联', '2026-04-24 14:00:00', '赵六', 15, '芙蓉兴盛补货', 187.50, 19, 0),
       (74, 12, '银联', '2026-04-24 14:05:00', '赵六', 10, '芙蓉兴盛补货', 120.00, 25, 0),
       (75, 2, '微信', '2026-04-26 09:00:00', '落亦-', 20, '小明超市进货', 250.00, 1, 0),
       (76, 2, '微信', '2026-04-26 09:05:00', '落亦-', 15, '小明超市进货', 420.00, 5, 0),
       (77, 4, '支付宝', '2026-04-28 10:00:00', '李月素', 10, '丽云超市进货', 125.00, 1, 0),
       (78, 4, '支付宝', '2026-04-28 10:05:00', '李月素', 8, '丽云超市进货', 100.00, 4, 0),
       (79, 10, '银联', '2026-04-30 09:00:00', '赵六', 20, '物美超市月末', 250.00, 1, 0),
       (80, 10, '银联', '2026-04-30 09:05:00', '赵六', 15, '物美超市月末', 187.50, 3, 0),
       (81, 5, '银联', '2026-05-02 08:30:00', '超级管理员', 80, '永辉超市五月大单', 1000.00, 1, 0),
       (82, 5, '银联', '2026-05-02 08:35:00', '超级管理员', 50, '永辉超市五月大单', 1750.00, 2, 0),
       (83, 5, '银联', '2026-05-02 08:40:00', '超级管理员', 60, '永辉超市五月大单', 1680.00, 5, 0),
       (84, 5, '银联', '2026-05-02 08:45:00', '超级管理员', 40, '永辉超市五月大单', 2320.00, 11, 0),
       (85, 6, '微信', '2026-05-03 09:00:00', '落亦-', 40, '中百仓储进货', 500.00, 1, 0),
       (86, 6, '微信', '2026-05-03 09:05:00', '落亦-', 30, '中百仓储进货', 375.00, 3, 0),
       (87, 7, '支付宝', '2026-05-04 14:00:00', '李月素', 40, '武商超市进货', 500.00, 1, 0),
       (88, 7, '支付宝', '2026-05-04 14:05:00', '李月素', 30, '武商超市进货', 1050.00, 2, 0),
       (89, 7, '支付宝', '2026-05-04 14:10:00', '李月素', 35, '武商超市进货', 980.00, 5, 0),
       (90, 8, '银联', '2026-05-05 09:00:00', '赵六', 50, '联华超市进货', 625.00, 1, 0),
       (91, 8, '银联', '2026-05-05 09:05:00', '赵六', 30, '联华超市进货', 1050.00, 2, 0),
       (92, 9, '微信', '2026-05-06 08:30:00', '落亦-', 40, '华联超市进货', 1120.00, 11, 0),
       (93, 9, '微信', '2026-05-06 08:35:00', '落亦-', 30, '华联超市进货', 1560.00, 14, 0),
       (94, 10, '支付宝', '2026-05-07 09:30:00', '李月素', 30, '物美超市进货', 375.00, 1, 0),
       (95, 10, '支付宝', '2026-05-07 09:35:00', '李月素', 25, '物美超市进货', 850.00, 22, 0),
       (96, 11, '银联', '2026-05-08 10:00:00', '赵六', 35, '家家悦进货', 437.50, 1, 0),
       (97, 11, '银联', '2026-05-08 10:05:00', '赵六', 25, '家家悦进货', 875.00, 5, 0),
       (98, 12, '微信', '2026-05-09 14:00:00', '落亦-', 25, '芙蓉兴盛进货', 800.00, 16, 0),
       (99, 12, '微信', '2026-05-09 14:05:00', '落亦-', 20, '芙蓉兴盛进货', 600.00, 18, 0),
       (100, 1, '支付宝', '2026-05-10 09:00:00', '李月素', 25, '小张超市进货', 312.50, 1, 0),
       (101, 1, '支付宝', '2026-05-10 09:05:00', '李月素', 15, '小张超市进货', 127.50, 8, 0),
       (102, 3, '银联', '2026-05-11 10:00:00', '赵六', 30, '快七超市进货', 375.00, 1, 0),
       (103, 3, '银联', '2026-05-11 10:05:00', '赵六', 25, '快七超市进货', 700.00, 11, 0),
       (104, 5, '微信', '2026-05-13 08:30:00', '落亦-', 50, '永辉超市补货', 1400.00, 5, 0),
       (105, 5, '微信', '2026-05-13 08:35:00', '落亦-', 40, '永辉超市补货', 2080.00, 16, 0),
       (106, 6, '支付宝', '2026-05-14 09:00:00', '李月素', 30, '中百仓储补货', 375.00, 1, 0),
       (107, 6, '支付宝', '2026-05-14 09:05:00', '李月素', 20, '中百仓储补货', 680.00, 22, 0),
       (108, 8, '银联', '2026-05-15 14:00:00', '赵六', 35, '联华超市补货', 437.50, 1, 0),
       (109, 8, '银联', '2026-05-15 14:05:00', '赵六', 25, '联华超市补货', 875.00, 5, 0),
       (110, 9, '微信', '2026-05-16 09:00:00', '落亦-', 30, '华联超市补货', 840.00, 11, 0),
       (111, 9, '微信', '2026-05-16 09:05:00', '落亦-', 25, '华联超市补货', 1300.00, 15, 0),
       (112, 11, '支付宝', '2026-05-17 10:00:00', '李月素', 25, '家家悦补货', 312.50, 1, 0),
       (113, 11, '支付宝', '2026-05-17 10:05:00', '李月素', 20, '家家悦补货', 270.00, 10, 0),
       (114, 12, '银联', '2026-05-18 14:00:00', '赵六', 20, '芙蓉兴盛补货', 640.00, 16, 0),
       (115, 12, '银联', '2026-05-18 14:05:00', '赵六', 15, '芙蓉兴盛补货', 180.00, 23, 0),
       (116, 2, '微信', '2026-05-19 09:00:00', '落亦-', 25, '小明超市进货', 312.50, 1, 0),
       (117, 2, '微信', '2026-05-19 09:05:00', '落亦-', 20, '小明超市进货', 560.00, 5, 0),
       (118, 4, '支付宝', '2026-05-19 10:00:00', '李月素', 15, '丽云超市进货', 187.50, 1, 0),
       (119, 4, '支付宝', '2026-05-19 10:05:00', '李月素', 10, '丽云超市进货', 125.00, 4, 0),
       (120, 10, '银联', '2026-05-19 14:00:00', '赵六', 25, '物美超市进货', 312.50, 1, 0),
       (121, 2, NULL, '2026-05-21 07:40:07', '超级管理员', 5, NULL, 50.00, 2, 0),
       (122, 3, NULL, '2026-05-21 07:48:13', '超级管理员', 1, NULL, 1.00, 1, 0),
       (123, 2, NULL, '2026-05-21 08:27:54', '超级管理员', 20, '1', 10.00, 2, 0),
       (124, 2, NULL, '2026-05-22 04:42:05', '超级管理员', 10, NULL, 10.00, 27, 0),
       (125, 5, NULL, '2026-05-25 08:47:26', '超级管理员', 80, NULL, 100.00, 14, 0);

INSERT INTO `bus_salesback` (`id`, `customerid`, `paytype`, `salesbacktime`, `salebackprice`, `operateperson`, `number`, `remark`, `goodsid`, `salesid`, `isdelete`)
VALUES (1, 5, '银联', '2026-03-10 11:00:00', 12.50, '落亦-', 1, '雪饼口味不对', 1, 7, 1),
       (2, 6, '支付宝', '2026-03-15 14:30:00', 35.00, '李月素', 1, '大礼包包装破损', 2, 10, 0),
       (3, 9, '微信', '2026-03-22 10:00:00', 58.00, '赵六', 1, '蒙牛纯牛奶胀包', 11, 19, 0),
       (4, 7, '银联', '2026-04-05 16:00:00', 35.00, '超级管理员', 1, '大礼包临期退回', 2, 15, 0),
       (5, 8, '支付宝', '2026-04-12 11:30:00', 28.00, '落亦-', 1, 'AD钙奶变质', 5, 9, 1),
       (6, 10, '微信', '2026-04-18 14:00:00', 12.50, '李月素', 1, '雪饼碎了', 1, 21, 0),
       (7, 11, '银联', '2026-04-25 09:30:00', 48.00, '赵六', 1, '可口可乐漏气', 16, 23, 0),
       (8, 5, '支付宝', '2026-05-05 10:00:00', 35.00, '超级管理员', 1, '大礼包少件', 2, 42, 0),
       (9, 6, '微信', '2026-05-10 15:00:00', 22.00, '落亦-', 1, '纯净水有异味', 6, 31, 0),
       (10, 9, '银联', '2026-05-12 11:00:00', 56.00, '李月素', 1, '伊利纯牛奶过期', 13, 51, 0),
       (11, 12, '支付宝', '2026-05-15 14:30:00', 12.50, '赵六', 1, '方便面碎了', 19, 25, 0),
       (14, 5, NULL, '2026-05-25 08:48:03', 100.00, '超级管理员', 20, '', 14, 125, 0);

INSERT INTO `sys_dept` (`id`, `pid`, `name`, `open`, `remark`, `address`, `available`, `ordernum`, `createtime`)
VALUES (1, 0, '总经办', 1, '大BOSS', '深圳', 1, 1, '2019-04-10 14:06:32'),
       (2, 1, '销售部', 0, '程序员', '武汉', 1, 2, '2019-04-10 14:06:32'),
       (3, 1, '运营部', 0, '无', '武汉', 1, 3, '2019-04-10 14:06:32'),
       (4, 1, '生产部', 0, '无', '武汉', 1, 4, '2019-04-10 14:06:32'),
       (5, 2, '销售一部', 0, '销售一部', '武汉', 1, 5, '2019-04-10 14:06:32'),
       (6, 2, '销售二部', 0, '销售二部', '武汉', 1, 6, '2019-04-10 14:06:32'),
       (7, 3, '运营一部', 0, '运营一部', '武汉', 1, 7, '2019-04-10 14:06:32'),
       (8, 2, '销售三部', 0, '销售三部', '11', 1, 8, '2019-04-10 14:06:32'),
       (9, 2, '销售四部', 0, '销售四部', '222', 1, 9, '2019-04-10 14:06:32'),
       (10, 2, '销售五部', 0, '销售五部', '33', 1, 10, '2019-04-10 14:06:32'),
       (18, 4, '生产一部', 0, '生产食品', '武汉', 1, 11, '2019-04-13 09:49:38');

INSERT INTO `sys_loginfo` (`id`, `loginname`, `loginip`, `logintime`)
VALUES (1, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-02 08:25:00'),
       (2, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-02 08:30:00'),
       (3, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-02 08:35:00'),
       (4, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-02 08:40:00'),
       (5, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-03 08:28:00'),
       (6, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-03 08:32:00'),
       (7, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-03 08:38:00'),
       (8, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-04 08:20:00'),
       (9, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-04 08:35:00'),
       (10, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-04 08:40:00'),
       (11, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-05 08:15:00'),
       (12, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-05 08:30:00'),
       (13, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-05 08:42:00'),
       (14, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-06 08:22:00'),
       (15, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-06 08:35:00'),
       (16, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-07 08:18:00'),
       (17, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-07 08:30:00'),
       (18, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-07 08:38:00'),
       (19, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-08 08:25:00'),
       (20, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-08 08:35:00'),
       (21, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-10 08:20:00'),
       (22, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-10 08:30:00'),
       (23, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-10 08:40:00'),
       (24, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-11 08:22:00'),
       (25, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-11 08:28:00'),
       (26, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-11 08:35:00'),
       (27, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-12 08:18:00'),
       (28, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-12 08:30:00'),
       (29, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-12 08:42:00'),
       (30, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-13 08:25:00'),
       (31, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-13 08:35:00'),
       (32, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-14 08:20:00'),
       (33, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-14 08:30:00'),
       (34, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-14 08:38:00'),
       (35, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-15 08:22:00'),
       (36, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-15 08:35:00'),
       (37, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-17 08:18:00'),
       (38, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-17 08:30:00'),
       (39, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-18 08:20:00'),
       (40, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-18 08:32:00'),
       (41, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-19 08:22:00'),
       (42, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-19 08:30:00'),
       (43, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-20 08:18:00'),
       (44, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-20 14:30:00'),
       (45, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-21 08:20:00'),
       (46, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-21 08:35:00'),
       (47, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-22 08:22:00'),
       (48, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-23 08:18:00'),
       (49, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-23 08:30:00'),
       (50, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-25 08:20:00'),
       (51, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-25 08:28:00'),
       (52, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-25 08:35:00'),
       (53, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-27 08:22:00'),
       (54, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-27 08:30:00'),
       (55, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-28 08:18:00'),
       (56, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-03-28 08:32:00'),
       (57, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-29 08:20:00'),
       (58, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-03-29 08:30:00'),
       (59, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-03-31 08:22:00'),
       (60, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-03-31 08:35:00'),
       (61, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-01 08:15:00'),
       (62, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-01 08:28:00'),
       (63, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-01 08:35:00'),
       (64, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-01 08:42:00'),
       (65, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-02 08:20:00'),
       (66, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-02 08:30:00'),
       (67, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-02 08:38:00'),
       (68, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-03 08:18:00'),
       (69, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-03 08:30:00'),
       (70, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-05 08:15:00'),
       (71, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-05 09:00:00'),
       (72, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-05 08:30:00'),
       (73, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-05 08:38:00'),
       (74, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-06 08:22:00'),
       (75, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-06 08:28:00'),
       (76, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-07 08:18:00'),
       (77, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-07 08:30:00'),
       (78, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-07 08:38:00'),
       (79, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-08 08:20:00'),
       (80, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-08 08:32:00'),
       (81, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-09 08:22:00'),
       (82, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-09 08:30:00'),
       (83, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-10 08:18:00'),
       (84, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-10 08:30:00'),
       (85, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-12 08:20:00'),
       (86, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-12 08:35:00'),
       (87, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-14 08:18:00'),
       (88, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-14 08:30:00'),
       (89, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-15 08:22:00'),
       (90, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-15 08:28:00'),
       (91, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-16 08:20:00'),
       (92, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-16 08:35:00'),
       (93, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-18 08:18:00'),
       (94, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-18 08:30:00'),
       (95, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-20 08:22:00'),
       (96, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-20 08:30:00'),
       (97, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-22 08:18:00'),
       (98, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-22 08:32:00'),
       (99, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-24 08:20:00'),
       (100, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-24 08:35:00'),
       (101, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-26 08:22:00'),
       (102, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-04-26 08:30:00'),
       (103, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-28 08:18:00'),
       (104, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-04-28 08:30:00'),
       (105, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-04-30 08:20:00'),
       (106, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-04-30 08:35:00'),
       (107, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-02 08:15:00'),
       (108, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-02 08:25:00'),
       (109, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-02 08:35:00'),
       (110, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-05-02 08:42:00'),
       (111, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-03 08:20:00'),
       (112, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-03 08:30:00'),
       (113, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-04 08:18:00'),
       (114, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-04 08:30:00'),
       (115, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-05 08:15:00'),
       (116, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-05 08:50:00'),
       (117, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-05 08:28:00'),
       (118, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-05-05 08:38:00'),
       (119, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-06 08:22:00'),
       (120, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-06 08:30:00'),
       (121, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-07 08:18:00'),
       (122, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-05-07 08:32:00'),
       (123, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-08 08:20:00'),
       (124, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-08 09:10:00'),
       (125, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-08 08:28:00'),
       (126, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-09 08:22:00'),
       (127, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-09 08:30:00'),
       (128, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-10 08:18:00'),
       (129, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-10 08:30:00'),
       (130, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-11 08:20:00'),
       (131, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-05-11 08:35:00'),
       (132, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-13 08:18:00'),
       (133, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-13 08:28:00'),
       (134, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-14 08:22:00'),
       (135, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-14 08:35:00'),
       (136, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-15 08:20:00'),
       (137, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-15 08:30:00'),
       (138, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-16 08:18:00'),
       (139, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-16 08:28:00'),
       (140, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-17 08:22:00'),
       (141, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-17 08:35:00'),
       (142, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-18 08:20:00'),
       (143, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-05-18 08:30:00'),
       (144, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-19 08:18:00'),
       (145, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-19 08:28:00'),
       (146, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-19 08:35:00'),
       (147, '赵六-zhaoliu', '0:0:0:0:0:0:0:1', '2026-05-19 08:42:00'),
       (148, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-20 08:15:00'),
       (149, '落亦--luoyi', '0:0:0:0:0:0:0:1', '2026-05-20 08:25:00'),
       (150, '李月素-liyuesu', '0:0:0:0:0:0:0:1', '2026-05-20 08:35:00'),
       (151, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-21 07:15:25'),
       (152, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-21 07:39:32'),
       (153, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-21 08:02:46'),
       (154, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-21 08:35:26'),
       (155, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-21 08:47:17'),
       (156, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-22 04:29:50'),
       (157, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-22 07:12:01'),
       (158, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-22 07:12:51'),
       (159, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-22 07:36:29'),
       (160, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-22 09:20:58'),
       (161, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-25 00:23:38'),
       (162, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-25 02:03:06'),
       (163, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-25 03:13:08'),
       (164, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-25 03:49:13'),
       (165, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-25 06:35:44'),
       (166, '超级管理员-system', '0:0:0:0:0:0:0:1', '2026-05-25 06:53:01'),
       (167, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 06:58:09'),
       (168, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 07:43:14'),
       (169, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 08:09:08'),
       (170, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 08:26:31'),
       (171, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 08:35:35'),
       (172, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 08:46:01'),
       (173, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 09:05:54'),
       (174, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 09:36:35'),
       (175, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 09:41:50'),
       (176, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-25 10:06:01'),
       (177, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-26 04:47:30'),
       (178, '超级管理员-admin', '0:0:0:0:0:0:0:1', '2026-05-27 04:57:48');

INSERT INTO `sys_notice` (`id`, `title`, `content`, `createtime`, `opername`)
VALUES (1, '仓库管理系统上线通知',
        '各位同事，仓库管理系统已于2026年3月1日正式上线，请各部门及时登录系统完成日常业务操作。如有问题请联系系统管理员。',
        '2026-03-01 09:00:00', '超级管理员'),
       (2, '3月份盘点安排',
        '定于2026年3月15日（周日）进行仓库月度盘点，请各部门提前做好准备，确保库存数据准确。盘点期间暂停出入库操作。',
        '2026-03-10 14:00:00', '超级管理员'),
       (3, '供应商结算通知', '3月份供应商对账单已生成，请各采购负责人在3月25日前完成对账确认。如有差异请及时联系财务部。',
        '2026-03-20 10:00:00', '落亦-'),
       (4, '清明节放假安排', '清明节放假时间：4月4日至4月6日，共3天。放假期间仓库暂停收发货，请各部门提前安排好工作。',
        '2026-04-01 09:00:00', '超级管理员'),
       (5, '4月份新品上架通知', '新增商品：红牛功能饮料（250ML*24罐/箱），供应商：农夫山泉股份，已入库上架，请销售部门关注。',
        '2026-04-08 14:00:00', '落亦-'),
       (6, '系统维护通知',
        '系统将于4月12日（周日）22:00-次日02:00进行例行维护，届时系统将暂停服务，请各部门合理安排工作时间。',
        '2026-04-10 10:00:00', '超级管理员'),
       (7, '五一劳动节放假安排',
        '五一劳动节放假时间：5月1日至5月5日，共5天。放假期间仓库安排值班人员，紧急情况请联系值班经理。',
        '2026-04-28 09:00:00', '超级管理员'),
       (8, '5月份促销活动备货通知',
        '5月份将开展\"夏日清凉\"促销活动，涉及饮料、冷饮类商品，请采购部门提前备货，确保库存充足。', '2026-04-30 14:00:00',
        '落亦-'),
       (9, '库存预警提醒',
        '以下商品库存已低于安全库存线：旺旺大礼包（320件/安全线50件）、伊利金典（280件/安全线40件），请及时补货。',
        '2026-05-10 10:00:00', '超级管理员'),
       (10, '5月份供应商结算通知',
        '5月份供应商对账单已生成，请各采购负责人在5月25日前完成对账确认。本月进货量较大，请仔细核对。',
        '2026-05-18 14:00:00', '落亦-');

INSERT INTO `sys_permission` (`id`, `pid`, `type`, `title`, `percode`, `icon`, `href`, `target`, `open`, `ordernum`, `available`)
VALUES ('1', '0', 'menu', '仓库管理系统', NULL, 'Box', NULL, NULL, '1', '1', '1'),
       ('3', '1', 'menu', '采购入库管理', NULL, 'ShoppingBag', NULL, NULL, '0', '11', '1'),
       ('4', '1', 'menu', '出库管理', NULL, 'ShoppingCart', NULL, NULL, '0', '20', '1'),
       ('5', '1', 'menu', '系统管理', NULL, 'Setting', NULL, NULL, '1', '99', '1'),
       ('8', '1', 'menu', '供应商管理', NULL, 'Van', '/bus/toProviderManager', NULL, '0', '3', '1'),
       ('9', '1', 'menu', '商品管理', NULL, 'Goods', '/bus/toGoodsManager', NULL, '0', '1', '1'),
       ('10', '3', 'menu', '商品进货', NULL, 'Download', '/bus/toInportManager', NULL, '0', '11', '1'),
       ('11', '3', 'menu', '商品退货', NULL, 'Upload', '/bus/toOutportManager', NULL, '0', '11', '1'),
       ('12', '4', 'menu', '备件出库', NULL, 'Sell', '/bus/toSalesManager', NULL, '0', '12', '1'),
       ('13', '4', 'menu', '退库管理', NULL, 'RefreshLeft', '/bus/toSalesbackManager', NULL, '0', '13', '1'),
       ('14', '1', 'menu', '部门管理', NULL, 'OfficeBuilding', '/sys/toDeptManager', NULL, '0', '10', '1'),
       ('15', '5', 'menu', '菜单管理', NULL, 'Document', '/sys/toMenuManager', NULL, '0', '15', '1'),
       ('16', '5', 'menu', '权限管理', NULL, 'Lock', '/sys/toPermissionManager', NULL, '0', '16', '0'),
       ('17', '5', 'menu', '角色管理', NULL, 'UserFilled', '/sys/toRoleManager', NULL, '0', '17', '1'),
       ('18', '5', 'menu', '用户管理', NULL, 'User', '/sys/toUserManager', NULL, '0', '18', '1'),
       ('22', '5', 'menu', '系统公告', NULL, 'Bell', '/sys/toNoticeManager', NULL, '0', '22', '1'),
       ('30', '14', 'permission', '添加部门', 'dept:create', NULL, NULL, NULL, '0', '24', '1'),
       ('31', '14', 'permission', '修改部门', 'dept:update', NULL, NULL, NULL, '0', '26', '1'),
       ('32', '14', 'permission', '删除部门', 'dept:delete', NULL, NULL, NULL, '0', '27', '1'),
       ('34', '15', 'permission', '添加菜单', 'menu:create', NULL, NULL, NULL, '0', '29', '1'),
       ('35', '15', 'permission', '修改菜单', 'menu:update', NULL, NULL, NULL, '0', '30', '1'),
       ('36', '15', 'permission', '删除菜单', 'menu:delete', NULL, NULL, NULL, '0', '31', '1'),
       ('38', '16', 'permission', '添加权限', 'permission:create', NULL, NULL, NULL, '0', '33', '1'),
       ('39', '16', 'permission', '修改权限', 'permission:update', NULL, NULL, NULL, '0', '34', '1'),
       ('40', '16', 'permission', '删除权限', 'permission:delete', NULL, NULL, NULL, '0', '35', '1'),
       ('42', '17', 'permission', '添加角色', 'role:create', NULL, NULL, NULL, '0', '37', '1'),
       ('43', '17', 'permission', '修改角色', 'role:update', NULL, NULL, NULL, '0', '38', '1'),
       ('44', '17', 'permission', '删除角色', 'role:delete', NULL, NULL, NULL, '0', '39', '1'),
       ('46', '17', 'permission', '分配权限', 'role:selectPermission', NULL, NULL, NULL, '0', '41', '1'),
       ('47', '18', 'permission', '添加用户', 'user:create', NULL, NULL, NULL, '0', '42', '1'),
       ('48', '18', 'permission', '修改用户', 'user:update', NULL, NULL, NULL, '0', '43', '1'),
       ('49', '18', 'permission', '删除用户', 'user:delete', NULL, NULL, NULL, '0', '44', '1'),
       ('51', '18', 'permission', '用户分配角色', 'user:selectRole', NULL, NULL, NULL, '0', '46', '1'),
       ('52', '18', 'permission', '重置密码', 'user:resetPwd', NULL, NULL, NULL, '0', '47', '1'),
       ('53', '14', 'permission', '部门查询', 'dept:view', NULL, NULL, NULL, '0', '48', '1'),
       ('54', '15', 'permission', '菜单查询', 'menu:view', NULL, NULL, NULL, '0', '49', '1'),
       ('55', '16', 'permission', '权限查询', 'permission:view', NULL, NULL, NULL, '0', '50', '1'),
       ('56', '17', 'permission', '角色查询', 'role:view', NULL, NULL, NULL, '0', '51', '1'),
       ('57', '18', 'permission', '用户查询', 'user:view', NULL, NULL, NULL, '0', '52', '1'),
       ('68', '7', 'permission', '客户查询', 'customer:view', NULL, NULL, NULL, NULL, '60', '1'),
       ('69', '7', 'permission', '客户添加', 'customer:create', NULL, NULL, NULL, NULL, '61', '1'),
       ('70', '7', 'permission', '客户修改', 'customer:update', NULL, NULL, NULL, NULL, '62', '1'),
       ('71', '7', 'permission', '客户删除', 'customer:delete', NULL, NULL, NULL, NULL, '63', '1'),
       ('73', '21', 'permission', '日志查询', 'info:view', NULL, NULL, NULL, NULL, '65', '1'),
       ('74', '21', 'permission', '日志删除', 'info:delete', NULL, NULL, NULL, NULL, '66', '1'),
       ('75', '21', 'permission', '日志批量删除', 'info:batchdelete', NULL, NULL, NULL, NULL, '67', '1'),
       ('76', '22', 'permission', '公告查询', 'notice:view', NULL, NULL, NULL, NULL, '68', '1'),
       ('77', '22', 'permission', '公告添加', 'notice:create', NULL, NULL, NULL, NULL, '69', '1'),
       ('78', '22', 'permission', '公告修改', 'notice:update', NULL, NULL, NULL, NULL, '70', '1'),
       ('79', '22', 'permission', '公告删除', 'notice:delete', NULL, NULL, NULL, NULL, '71', '1'),
       ('81', '8', 'permission', '供应商查询', 'provider:view', NULL, NULL, NULL, NULL, '73', '1'),
       ('82', '8', 'permission', '供应商添加', 'provider:create', NULL, NULL, NULL, NULL, '74', '1'),
       ('83', '8', 'permission', '供应商修改', 'provider:update', NULL, NULL, NULL, NULL, '75', '1'),
       ('84', '8', 'permission', '供应商删除', 'provider:delete', NULL, NULL, NULL, NULL, '76', '1'),
       ('86', '22', 'permission', '公告查看', 'notice:viewnotice', NULL, NULL, NULL, NULL, '78', '1'),
       ('91', '9', 'permission', '商品查询', 'goods:view', NULL, NULL, NULL, '0', '79', '1'),
       ('92', '9', 'permission', '商品添加', 'goods:create', NULL, NULL, NULL, '0', '80', '1'),
       ('116', '9', 'permission', '商品删除', 'goods:delete', NULL, NULL, NULL, '0', '84', '1'),
       ('117', '9', 'permission', '商品修改', 'goods:update', NULL, NULL, NULL, '0', '85', '1'),
       ('118', '9', 'permission', '商品查询', 'goods:view', NULL, NULL, NULL, '0', '86', '1'),
       ('119', '22', 'permission', '公告批量删除', 'notice:batchdelete', NULL, NULL, NULL, '0', '87', '1'),
       ('125', '1', 'menu', '报表统计', NULL, 'DataAnalysis', NULL, NULL, '0', '91', '1'),
       ('126', '125', 'menu', '进销金额分析', NULL, 'Histogram', '/bus/toInportAnalysis', NULL, '0', '92', '1'),
       ('127', '125', 'menu', '进销商品分析', NULL, 'TrendCharts', '/bus/toGoodsAnalysis', NULL, '0', '93', '1'),
       ('128', '125', 'menu', '库存情况分析', NULL, 'TrendCharts', '/bus/toProfitAnalysis', NULL, '0', '94', '1'),
       ('130', '1', 'menu', '商品分类', NULL, 'Folder', '/bus/toCategoryManager', NULL, '0', '2', '1'),
       ('133', '125', 'menu', '供应商采购汇总', NULL, 'Histogram', '/bus/toPurchaseSummary', NULL, '0', '95', '1'),
       ('134', '125', 'menu', '部门出库汇总', NULL, 'Histogram', '/bus/toStockoutSummary', NULL, '0', '96', '1'),
       ('135', '125', 'menu', '月度金额汇总', NULL, 'TrendCharts', '/bus/toMonthlySummary', NULL, '0', '97', '1'),
       ('136', '125', 'menu', '统一万能查询', NULL, 'Search', '/bus/toUnifiedQuery', NULL, '0', '98', '1'),
       ('200', '5', 'menu', '备份/恢复数据', NULL, 'FolderOpened', '/system/data-recovery', NULL, '0', '24', '1'),
       ('201', '200', 'permission', '查看备份列表', 'backup:view', NULL, NULL, NULL, '0', '1', '1'),
       ('202', '200', 'permission', '恢复数据', 'backup:restore', NULL, NULL, NULL, '0', '2', '1'),
       ('210', '1', 'menu', '出库申请', NULL, 'Tickets', NULL, NULL, '0', '21', '1'),
       ('211', '210', 'menu', '我的申请', 'requisition:apply', 'EditPen', '/business/requisition/apply', NULL, '0', '1', '1'),
       ('212', '210', 'menu', '待办确认', 'requisition:confirm', 'Bell', '/business/requisition/todo', NULL, '0', '2', '1'),
       ('213', '210', 'permission', '提交申请', 'requisition:apply', NULL, NULL, NULL, '0', '3', '1'),
       ('214', '210', 'permission', '确认出库', 'requisition:confirm', NULL, NULL, NULL, '0', '4', '1'),
       ('215', '210', 'permission', '驳回申请', 'requisition:reject', NULL, NULL, NULL, '0', '5', '1'),
       ('216', '210', 'permission', '查看申请', 'requisition:view', NULL, NULL, NULL, '0', '6', '1'),
       ('217', '210', 'permission', '删除申请', 'requisition:delete', NULL, NULL, NULL, '0', '7', '1'),
       ('220', '1', 'permission', '入库查看', 'inport:view', NULL, NULL, NULL, NULL, '1', '1'),
       ('221', '1', 'permission', '入库新增', 'inport:create', NULL, NULL, NULL, NULL, '2', '1'),
       ('222', '1', 'permission', '入库修改', 'inport:update', NULL, NULL, NULL, NULL, '3', '1'),
       ('223', '1', 'permission', '入库删除', 'inport:delete', NULL, NULL, NULL, NULL, '4', '1'),
       ('224', '1', 'permission', '入库批量删除', 'inport:batchdelete', NULL, NULL, NULL, NULL, '5', '1'),
       ('225', '1', 'permission', '出库查看', 'outbound:view', NULL, NULL, NULL, NULL, '1', '1'),
       ('226', '1', 'permission', '出库新增', 'outbound:create', NULL, NULL, NULL, NULL, '2', '1'),
       ('227', '1', 'permission', '出库修改', 'outbound:update', NULL, NULL, NULL, NULL, '3', '1'),
       ('228', '1', 'permission', '出库删除', 'outbound:delete', NULL, NULL, NULL, NULL, '4', '1'),
       ('229', '1', 'permission', '出库批量删除', 'outbound:batchdelete', NULL, NULL, NULL, NULL, '5', '1'),
       ('230', '1', 'permission', '退货查看', 'outport:view', NULL, NULL, NULL, NULL, '1', '1'),
       ('231', '1', 'permission', '退货新增', 'outport:create', NULL, NULL, NULL, NULL, '2', '1'),
       ('232', '1', 'permission', '退货修改', 'outport:update', NULL, NULL, NULL, NULL, '3', '1'),
       ('233', '1', 'permission', '退货删除', 'outport:delete', NULL, NULL, NULL, NULL, '4', '1'),
       ('234', '1', 'permission', '退货批量删除', 'outport:batchdelete', NULL, NULL, NULL, NULL, '5', '1'),
       ('235', '1', 'permission', '退库查看', 'outboundReturn:view', NULL, NULL, NULL, NULL, '1', '1'),
       ('236', '1', 'permission', '退库新增', 'outboundReturn:create', NULL, NULL, NULL, NULL, '2', '1'),
       ('237', '1', 'permission', '退库修改', 'outboundReturn:update', NULL, NULL, NULL, NULL, '3', '1'),
       ('238', '1', 'permission', '退库删除', 'outboundReturn:delete', NULL, NULL, NULL, NULL, '4', '1'),
       ('239', '1', 'permission', '退库批量删除', 'outboundReturn:batchdelete', NULL, NULL, NULL, NULL, '5', '1'),
       ('240', '1', 'permission', '报表查看', 'report:view', NULL, NULL, NULL, NULL, '1', '1'),
       ('250', '1', 'menu', '库存调拨', NULL, 'Sort', NULL, NULL, '0', '22', '1'),
       ('251', '250', 'menu', '调拨管理', 'transfer:view', 'Sort', '/business/transfer', NULL, '0', '1', '1'),
       ('252', '250', 'permission', '审核执行', 'transfer:execute', NULL, NULL, NULL, '0', '2', '1'),
       ('253', '250', 'permission', '驳回申请', 'transfer:reject', NULL, NULL, NULL, '0', '3', '1'),
       ('254', '250', 'permission', '发起调拨', 'transfer:create', NULL, NULL, NULL, '0', '4', '1'),
       ('255', '250', 'permission', '删除调拨', 'transfer:delete', NULL, NULL, NULL, '0', '5', '1'),
       ('256', '250', 'permission', '查看调拨', 'transfer:view', NULL, NULL, NULL, '0', '6', '1'),
       ('260', '1', 'menu', '盘点与盘存', NULL, 'Finished', NULL, NULL, '0', '23', '1'),
       ('261', '260', 'menu', '盘点管理', 'stocktaking:view', 'Finished', '/business/stocktaking', NULL, '0', '1', '1'),
       ('262', '260', 'permission', '审核调账', 'stocktaking:adjust', NULL, NULL, NULL, '0', '2', '1'),
       ('263', '260', 'permission', '发起盘点', 'stocktaking:create', NULL, NULL, NULL, '0', '3', '1'),
       ('264', '260', 'permission', '删除盘点', 'stocktaking:delete', NULL, NULL, NULL, '0', '4', '1'),
       ('265', '260', 'permission', '提交盘点', 'stocktaking:submit', NULL, NULL, NULL, '0', '5', '1'),
       ('266', '260', 'permission', '录入实盘', 'stocktaking:update', NULL, NULL, NULL, '0', '6', '1'),
       ('267', '260', 'permission', '作废盘点', 'stocktaking:void', NULL, NULL, NULL, '0', '7', '1'),
       ('268', '260', 'permission', '查看盘点', 'stocktaking:view', NULL, NULL, NULL, '0', '8', '1'),
       ('270', '1', 'permission', '批量导入商品', 'goods:import', NULL, NULL, NULL, '0', '90', '1'),
       ('271', '1', 'permission', '批量导入供应商', 'provider:import', NULL, NULL, NULL, '0', '91', '1'),
       ('272', '1', 'permission', '批量导入入库', 'inport:import', NULL, NULL, NULL, '0', '92', '1'),
       ('273', '1', 'permission', '批量导入出库', 'outbound:import', NULL, NULL, NULL, '0', '93', '1'),
       ('274', '1', 'permission', '撤销退库', 'outboundReturn:cancel', NULL, NULL, NULL, '0', '94', '1'),
       ('275', '260', 'menu', '月末库存快照', 'inventorySnapshot:view', 'Camera', '/business/month-end-snapshot', NULL, '0', '2', '1'),
       ('282', '260', 'menu', '库存快照', 'inventorySnapshot:view', 'Camera', '/business/inventory-snapshot', NULL, '0', '3', '0'),
       ('283', '260', 'permission', '生成库存快照', 'inventorySnapshot:create', NULL, NULL, NULL, '0', '2', '1'),
       ('284', '260', 'permission', '导出库存快照', 'inventorySnapshot:export', NULL, NULL, NULL, '0', '3', '1'),
       ('285', '260', 'permission', '查看库存快照', 'inventorySnapshot:view', NULL, NULL, NULL, '0', '4', '1'),
       ('286', '260', 'permission', '删除库存快照', 'inventorySnapshot:delete', NULL, NULL, NULL, '0', '5', '1'),
       ('287', '200', 'permission', '备份数据', 'excel:export', NULL, NULL, NULL, '0', '3', '1'),
       ('288', '200', 'permission', '导入数据', 'excel:import', NULL, NULL, NULL, '0', '4', '1'),
       ('289', '200', 'permission', '高危操作二次验证', 'excel:verify', NULL, NULL, NULL, '0', '5', '1'),
       ('290', '200', 'permission', '查看数据库配置', 'purge:view', NULL, NULL, NULL, '0', '6', '1'),
       ('291', '200', 'permission', '清空数据', 'purge:execute', NULL, NULL, NULL, '0', '7', '1'),
       ('292', '9', 'permission', '分类查询', 'category:view', NULL, NULL, NULL, '0', '87', '1'),
       ('293', '9', 'permission', '分类添加', 'category:create', NULL, NULL, NULL, '0', '88', '1'),
       ('294', '9', 'permission', '分类修改', 'category:update', NULL, NULL, NULL, '0', '89', '1'),
       ('295', '9', 'permission', '分类删除', 'category:delete', NULL, NULL, NULL, '0', '90', '1'),
       ('296', '200', 'permission', '账本重建预检', 'ledger:precheck', NULL, NULL, NULL, '0', '8', '1');

INSERT INTO `sys_role` (`id`, `name`, `remark`, `available`, `createtime`)
VALUES (1, '超级管理员', '拥有所有菜单权限', 1, '2019-04-10 14:06:32'),
       (4, '基础数据管理员', '基础数据管理员', 1, '2019-04-10 14:06:32'),
       (6, '销售管理员', '销售管理员', 1, '2019-04-10 14:06:32'),
       (8, '系统管理员', '管理所有的系统设置', 1, '2020-02-24 07:46:27'),
       (10, '测试', '测试', 1, '2020-03-06 03:31:36');

INSERT INTO `sys_role_permission` (`rid`, `pid`)
VALUES (1, 1),
       (4, 1),
       (6, 1),
       (8, 1),
       (10, 1),
       (1, 5),
       (8, 5),
       (1, 8),
       (4, 8),
       (1, 9),
       (4, 9),
       (1, 10),
       (1, 11),
       (1, 12),
       (6, 12),
       (1, 13),
       (6, 13),
       (1, 14),
       (8, 14),
       (1, 15),
       (8, 15),
       (1, 16),
       (8, 16),
       (1, 17),
       (8, 17),
       (1, 18),
       (8, 18),
       (1, 22),
       (1, 30),
       (8, 30),
       (1, 31),
       (8, 31),
       (1, 32),
       (8, 32),
       (1, 34),
       (8, 34),
       (1, 35),
       (8, 35),
       (1, 36),
       (8, 36),
       (1, 38),
       (8, 38),
       (1, 39),
       (8, 39),
       (1, 40),
       (8, 40),
       (1, 42),
       (8, 42),
       (1, 43),
       (8, 43),
       (1, 44),
       (8, 44),
       (1, 46),
       (8, 46),
       (1, 47),
       (8, 47),
       (1, 48),
       (8, 48),
       (1, 49),
       (8, 49),
       (1, 51),
       (8, 51),
       (1, 52),
       (8, 52),
       (1, 53),
       (8, 53),
       (1, 54),
       (8, 54),
       (1, 55),
       (8, 55),
       (1, 56),
       (8, 56),
       (1, 57),
       (8, 57),
       (1, 68),
       (4, 68),
       (1, 69),
       (1, 70),
       (1, 71),
       (1, 73),
       (1, 74),
       (1, 75),
       (1, 76),
       (1, 77),
       (1, 78),
       (1, 79),
       (1, 81),
       (4, 81),
       (1, 82),
       (1, 83),
       (1, 84),
       (1, 86),
       (1, 91),
       (4, 91),
       (1, 92),
       (4, 92),
       (1, 116),
       (4, 116),
       (1, 117),
       (4, 117),
       (1, 118),
       (4, 118),
       (1, 125),
       (1, 126);

INSERT INTO `sys_user` (`id`, `name`, `loginname`, `pwd`, `address`, `sex`, `remark`, `deptid`, `hiredate`, `mgr`, `available`, `ordernum`, `type`, `imgpath`, `salt`)
VALUES (1, '超级管理员', 'admin', '532ac00e86893901af5f0be6b704dbc7', '系统深处的男人', 1, '超级管理员', 1,
        '2018-06-25 11:06:34', NULL, 1, 1, 0, '2020-02-24/8258FCECC0D64A1DB3B457E7D51D6AB5.jpg',
        '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (2, '夕阳', 'sunlee', '532ac00e86893901af5f0be6b704dbc7', '广东', 1, 'me', 1, '2019-11-23 20:52:16', NULL, 1, 2,
        0, '2020-03-08/0F8C9E01C1DF4A60BB0E2747F67D03BF.jpg', '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (3, '李月素', 'liyuesu', '532ac00e86893901af5f0be6b704dbc7', '广东', 1, '否', 2, '2020-02-12 12:22:23', 5, 1, 3,
        1, '2020-02-24/BF25CC186DA14E89BDA0FB061404E527.jpg', '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (4, '李四', 'lisi', '532ac00e86893901af5f0be6b704dbc7', '广东', 1, '普通用户', 3, '2020-02-09 15:46:55', 3, 1, 4,
        1, '2020-02-24/795D8302F654489C8FA3E06F0DA8C141.jpg', '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (5, '王五', 'wangwu', '532ac00e86893901af5f0be6b704dbc7', '上海', 1, '普通用户', 5, '2019-12-02 18:57:42', 4, 1,
        5, 1, '2020-02-24/014938189D454F95BAEB3AC439CD6703.jpg', '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (6, '赵六', 'zhaoliu', '532ac00e86893901af5f0be6b704dbc7', '广州', 1, '普通用户', 5, '2019-12-02 18:59:05', 5, 1,
        6, 1, '2020-02-24/25E8E9C743844A5185BCE55D52CF7141.jpg', '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (7, '陈七', 'chengqi', '532ac00e86893901af5f0be6b704dbc7', '深圳', 1, '普遍用户', 4, '2019-12-03 09:52:18', 3, 1,
        7, 1, '2020-02-24/8258FCECC0D64A1DB3B457E7D51D6AB5.jpg', '04A93C74C8294AA09A8B974FD1F4ECBB'),
       (10, '苏北旦', 'subeidan', 'b661f48dc70d448773be54874198788c', '猎户座旋臂', 0, '将军', 3, '2019-12-03 00:00:00',
        3, 1, 9, 1, '2020-02-24/8258FCECC0D64A1DB3B457E7D51D6AB5.jpg', '950289EBDBA24C7789E392E1D0254635'),
       (11, '斯嘉丽约翰逊', 'sijialiyuehanxun', 'f8408d1ccc3f83e4f035de3896569b76', '美国', 0, '演员', 7,
        '2019-12-03 14:23:35', 10, 1, 10, 1, '2020-02-24/8258FCECC0D64A1DB3B457E7D51D6AB5.jpg',
        '85DB5F84987146559A75B4B0DCB7DE4F'),
       (12, '托尼', 'tuoni', '1403e113a2936d4509e9c13b8849f4b5', '美国', 1, '钢铁侠', 7, '2019-12-03 00:00:00', 11, 1,
        11, 1, '2020-02-24/8258FCECC0D64A1DB3B457E7D51D6AB5.jpg', '571059AF59E64A7D92FECB93FA1B0AEF'),
       (13, '贾维斯', 'jiaweisi', '98f28b861888f4274cb423345dce4bcc', '美国', 1, '人工智能', 3, '2019-12-03 00:00:00',
        12, 1, 12, 1, '2020-02-24/8258FCECC0D64A1DB3B457E7D51D6AB5.jpg', '7258E2D93A3F429085B34BBD8E345CE7'),
       (14, '李九', 'lijiu', '9356d33c67f21e23b448d6198e414f77', '九江', 1, '测试', 4, '2020-03-05 16:00:00', 10, 1, 13,
        1, '/images/defaultusertitle.jpg', 'D3FBF5E33F4D42FDACE85178FE84E95A'),
       (17, '张十', 'zhangshi', 'e99ddd2f81f17319e7a767573c674975', '南昌', 1, '测试', 4, '2020-03-06 03:30:12', 11, 1,
        14, 1, '/images/defaultUserTitle.jpg', '5C6E7D2E2D8C4A8CB9DD4A9DF64DDB57');

INSERT INTO `sys_user_role` (`uid`, `rid`)
VALUES (1, 1),
       (6, 6),
       (7, 6),
       (3, 8),
       (17, 10);
