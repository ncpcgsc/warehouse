-- =====================================================================
-- v1.8.4 一次性批量迁移（一次停机做完 6 件事）
-- =====================================================================
-- 【为什么合并成一版】以下 6 项彼此独立但都涉及 SQL 迁移，分散发版＝连续多次停服换包。
--   合并后现场只需一次「停服 → 换 jar → 跑本脚本 → 起服 → 回归」。
--
--   编号    级别      内容                                        本文件章节
--   P2-7    低        父菜单 id=260「库存盘点」→「盘点与盘存」      §1
--   P2-7b   低        bus_monthly_stocktake.take_month 改唯一索引  §2
--   P3-2    中        月度盘存期间变动窗口升级为流水 ID 水位        §3
--   P3-6    功能不可用 monthlyStocktake:delete 权限码缺失            §4
--   P3-7    越权      monthlyStocktake 写权限的授权锚点选错          §5
--   P3-8    越权      /inventorySnapshot/** 未纳入 RBAC（fail-open） §6
--   P3-8    孤儿      views/business/inventory-check 页面无菜单入口  §6
--
-- 【与源码的配对改动】本脚本只解决"数据/权限"部分，配套的 Java 与前端改动见：
--   SaTokenConfigure        — PERMISSIONED_ENTITIES 增 inventorySnapshot；
--                             SPECIAL_ACTIONS 增 generateSnapshot→create、exportSnapshot→export
--   MonthlyStocktake*       — 实体增 snapFlowId/confirmFlowId；建单打水位、确认走 ID 区间
--   warehouse-front         — inventory-check → inventory-snapshot（路由/目录/术语统一）
--
-- 【幂等】全文可重复执行，执行两次结果完全一致：
--   · DDL 用 MariaDB 的 ADD COLUMN IF NOT EXISTS / ADD UNIQUE KEY IF NOT EXISTS /
--     DROP INDEX IF EXISTS（已在本机 MariaDB 12.2 实测通过）
--   · DML 用 INSERT IGNORE；§5 的"改锚点"用「先 DELETE 再 INSERT IGNORE」保证收敛
--
-- 【执行时机】老库升级必须执行；全新安装由 mysql/init_migrations.sql 第 14 节内置。
-- 【执行前】务必已备份（backup.bat 或 mariadb-dump）——§5 含 DELETE 语句。
-- =====================================================================

SET NAMES utf8mb4;


-- =====================================================================
-- §1  P2-7：父菜单 260「库存盘点」改名为「盘点与盘存」
-- =====================================================================
-- 父菜单 260 叫「库存盘点」，其下同时挂着 261「盘点管理」与 275「月度盘存」两个
-- 语义不同的功能 —— 点开「库存盘点」会看到两套东西，层级混用。
-- 改名是零风险方案：不动 pid / href / 权限码，仅一行数据。
--
-- 带 `AND title='库存盘点'` 使本语句天然幂等：第二次执行匹配 0 行。
UPDATE `sys_permission`
SET `title` = '盘点与盘存'
WHERE `id` = 260 AND `title` = '库存盘点';


-- =====================================================================
-- §2  P2-7b：take_month 唯一索引（DB 层保证"一月一单"）
-- =====================================================================
-- 原先只有普通索引 idx_mst_month，唯一性仅靠 JVM 内 synchronized 保证 ——
-- 多实例部署或并发建单时会出现同月两张盘存单，且确认时会对同一批商品调账两次。
-- 现场该表当前 0 行 → 零风险窗口。
--
-- 前置守卫：若已存在同月重复（例如现场手工插过测试数据），ADD UNIQUE 会失败。
-- 先把它打印出来，避免只看到一个语焉不详的 "Duplicate entry" 报错。
SELECT '§2 前置守卫：take_month 重复月份（应为空集）' AS check_item;
SELECT `take_month`, COUNT(*) AS dup_count
FROM `bus_monthly_stocktake`
GROUP BY `take_month`
HAVING COUNT(*) > 1;

ALTER TABLE `bus_monthly_stocktake` DROP INDEX IF EXISTS `idx_mst_month`;
ALTER TABLE `bus_monthly_stocktake`
  ADD UNIQUE KEY IF NOT EXISTS `uk_mst_month` (`take_month`);


-- =====================================================================
-- §3  P3-2：月度盘存期间变动窗口 —— 时间窗 → 流水 ID 水位
-- =====================================================================
-- 现状：MonthlyStocktakeServiceImpl#loadPeriodDeltas 用 (takeDate, confirmTime] 时间窗。
-- take_date / confirm_time 都是秒级 DATETIME，同秒内的变动会落进歧义区 ——
-- 这正是 v1.7.3 给「盘点管理」做过的那次修复（StockFlowMapper#sumPeriodChange
-- 的注释记录了实测：左闭会多扣 100）。盘点管理当时改为流水 ID 水位，
-- 月度盘存没跟上，属于"已知历史局限未同步升级"。
--
-- 水位语义（与盘点管理一致，只是右端取点不同）：
--   snap_flow_id    = 建单时刻 MAX(bus_stock_flow.id)，**在快照查询之前取**
--                     （晚于水位的流水必然不在 booknumber 快照里 → 不会重复补偿）
--   confirm_flow_id = 确认时刻 MAX(bus_stock_flow.id)
--                     （不晚于它的变动必然发生在确认之前 → 不会漏补偿）
--   → 以 (snap_flow_id, confirm_flow_id] 聚合，精确无歧义。
--
-- 盘点管理的右端用 submit（提交即冻结实盘数）；月度盘存没有独立提交动作，
-- 确认即调账，故右端取 confirm。
--
-- 【存量单据】两列均 NULL → Java 侧回退时间窗，行为与升级前完全一致。
-- 现场该表 0 行，实际不存在存量单据；保留回退路径是为其它环境与将来兜底。
--
-- 注：bus_stock_flow 主键自增与写入先后一致，因此 ID 区间天然等于"写入先后区间"。
--     建单时"先取水位再查快照"的顺序与 StocktakingServiceImpl:117 完全一致。
ALTER TABLE `bus_monthly_stocktake`
  ADD COLUMN IF NOT EXISTS `snap_flow_id` bigint(20) DEFAULT NULL
  COMMENT '建单时的流水ID水位（快照窗口左端，开区间）。NULL=存量单据，回退时间窗'
  AFTER `take_date`;

ALTER TABLE `bus_monthly_stocktake`
  ADD COLUMN IF NOT EXISTS `confirm_flow_id` bigint(20) DEFAULT NULL
  COMMENT '确认时的流水ID水位（快照窗口右端，闭区间）。NULL=存量单据，回退时间窗'
  AFTER `confirm_time`;


-- =====================================================================
-- §4  P3-6：补 monthlyStocktake:delete 权限码（删除功能此前完全不可用）
-- =====================================================================
-- 症状：① 后端 /monthlyStocktake/deleteMonthly 对库管员恒 403
--             （SaTokenConfigure#deriveAction 推出 monthlyStocktake:delete，
--              而库中无此码 → hasPermission 恒 false）；
--       ② 前端 canDelete = hasPermission('monthlyStocktake:delete') 恒 false
--             → 删除按钮永不渲染。
-- 不对称证据：盘点管理有 stocktaking:delete（id=264）且已授给库管员。
--
-- 编号 281 取自 §现场实测的空闲段（当前 MAX(id)=280，269 与 281+ 均空）。
-- 锚点用 stocktaking:delete（"能删盘点的角色才能删盘存"），语义最贴切。
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(281, 260, 'permission', '删除月度盘存', 'monthlyStocktake:delete', '', NULL, NULL, 0, 7, 1);

INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:delete'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'monthlyStocktake:delete';


-- =====================================================================
-- §5  P3-7：月度盘存三个写权限的授权锚点统一为「审核调账」
-- =====================================================================
-- 缺陷：update_v161 §4.2 把 create/update/confirm 三个写权限，按
--       「持有 stocktaking:create（发起盘点）的角色」平移。
--       但 stocktaking:create 是**基层动作**，monthlyStocktake:confirm
--       （确认并调整库存）是**管理动作** —— 用"能发起盘点"当作"能确认盘存调账"
--       的依据，权限被放大了一档。
--
-- 实测放大结果（字符出在角色 10 部门领料员）：
--   角色 9  库管员     → view/create/update/confirm/export（合理）
--   角色 10 部门领料员 → view/create/update/confirm/export（越权！）
-- 对照：盘点管理链路上角色 10 持有 create/submit/update/view，但**没有**
--       stocktaking:adjust（审核调账）与 stocktaking:delete ——
--       即"能发起盘点但不能调账"；到盘存这条链上却把"确认调账"也拿到了。
-- 后果：部门领料员可「生成盘存单 → 录入实盘 → 确认并调整库存」，直接改全局库存；
--       叠加 P3-1 后一次误操作即可污染账本。
--
-- 修法：写权限一律对齐**管理动作** stocktaking:adjust（= 盘点侧的"审核调账"）。
--       这同时与 init_migrations §9.2 的既定设计（"库管员全量；部门领料员仅查看/导出"）
--       完全一致 —— 该设计此前只在新装路径生效，老库因跑过 update_v161 §4.2 而偏离。
--
-- ⚠ 顺序不可颠倒：必须先 DELETE 再重新 INSERT。
--   若只 INSERT IGNORE，库存里角色 10 的旧授权不会被收回，改锚点等于没改。
--   DELETE 同时清掉角色 9 的旧授权，随后按新锚点重新授给它，净效果对角色 9 不变。
--
-- 【幂等性验证】连跑两次：
--   第 1 次 DELETE 掉 {9,10} 的 276/277/278 → 重新授予角色 9 → 终态 {9}
--   第 2 次 仍 DELETE 掉 {9} 的 276/277/278 → 重新授予角色 9 → 终态 {9}  ✓ 收敛
DELETE rp FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE p.percode IN ('monthlyStocktake:create',
                    'monthlyStocktake:update',
                    'monthlyStocktake:confirm');

INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:adjust'
CROSS JOIN `sys_permission` np
WHERE np.percode IN ('monthlyStocktake:create',
                     'monthlyStocktake:update',
                     'monthlyStocktake:confirm');


-- =====================================================================
-- §6  P3-8 + P2-9：库存快照（/inventorySnapshot/**）
-- =====================================================================
-- 【P3-8 越权】SaTokenConfigure 中检索 inventorySnapshot → 0 处命中，
--   即该实体不在 PERMISSIONED_ENTITIES 内 → deriveRequiredPercode 返回 null
--   → **fail-open（默认放行）**，仅打一条 WARN 日志。
--   而 InventorySnapshotController#generateSnapshot 是**写库接口**（生成库存快照）
--   → 任意登录用户均可调用。四类库存核对机制中，只有它完全无保护。
--
-- 【P2-9 孤儿】前端 views/business/inventory-check/index.vue 页面标题「库存盘点」、
--   描述「每月库存快照盘点表」、导出文件名「盘存表_日期.xlsx」—— 同一页面三种叫法；
--   且它在 sys_permission 中**没有任何菜单行**（实测 href LIKE '%inventory-check%'
--   只命中父菜单 260），页面不可达但可通过 URL 直达。
--
-- 【本轮决策】保留该功能并补全（而非下线）：
--   补菜单行 + 补权限码 + 后端纳入 RBAC + 前端页面/路由/术语统一为「库存快照」。
--   注意 282–285 是**新增**权限码；不做这一步而只把实体加进白名单，
--   四个接口会全部推导为 inventorySnapshot:view（generate/export 不含通用 CRUD 关键词，
--   会 fallback 成 view）—— 写库接口只要"查看"权限就能调，等于换个方式继续越权。
--   故 Java 侧必须同时声明 SPECIAL_ACTIONS：generateSnapshot→create、exportSnapshot→export。
--
-- 菜单挂在 260（P2-7 已改名为「盘点与盘存」）下，与「盘点管理」「月度盘存」并列。
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(282, 260, 'menu',       '库存快照',     'inventorySnapshot:view',   'Camera', '/business/inventory-snapshot', '', 0, 3, 1),
(283, 260, 'permission', '生成库存快照', 'inventorySnapshot:create', '', NULL, NULL, 0, 2, 1),
(284, 260, 'permission', '导出库存快照', 'inventorySnapshot:export', '', NULL, NULL, 0, 3, 1),
(285, 260, 'permission', '查看库存快照', 'inventorySnapshot:view',   '', NULL, NULL, 0, 4, 1);

-- 只读（查看 + 导出）← 持 stocktaking:view 的角色（与月度盘存 view/export 同口径）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:view'
CROSS JOIN `sys_permission` np
WHERE np.percode IN ('inventorySnapshot:view', 'inventorySnapshot:export');

-- 写（生成快照）← 持 stocktaking:adjust 的角色（管理动作锚点，与 §5 同口径）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:adjust'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'inventorySnapshot:create';


-- =====================================================================
-- §7  补欠账：两套账的数量/金额列类型对齐（数量 decimal(12,4) / 金额 decimal(12,2)）
-- =====================================================================
-- 这一节不是新功能，是把**历史上漏跑的迁移**补上，并用同一条语句把
-- "老库升级"与"全新安装"两条路径收敛到完全相同的列类型。
--
-- 【为什么必须补】现场实测发现两处欠账：
--   ① bus_inventory_snapshot.stock_amount 当前是 decimal(10,2)；
--      而 update_v158_amount_decimal2.sql 的**全部内容**就是把它改成 decimal(12,2)
--      —— 说明该版迁移从未在此库落地。该表当前 0 行，改动零风险。
--   ② 数量列的目标类型是 decimal(12,4)（v1.5.5 定稿）。
--      本脚本把这些语句重述一遍：对已经正确的库是无副作用的空操作
--      （MODIFY 同类型幂等），对不正确的库则一次修好 —— 迁移脚本应当"自足"，
--      不能依赖"调用方恰好记得先跑过哪一版"。
--
-- 【与新装路径的关系】init_migrations.sql 第 15 节是同一组语句。
--   原先两边都指望"新库由 warehouse.sql 种子直接带 decimal 定义"，
--   但实测种子带的是 int(11) —— 全新安装出来的库数量列全是整数，
--   而应用处处按 4 位小数写入，属功能性损坏。第 15 节已补齐。
--
-- 幂等性：MODIFY COLUMN 重复执行无副作用，可安全重复运行。
ALTER TABLE `bus_goods`              MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '库存总量（两套账主账）';
ALTER TABLE `bus_inport`             MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '入库数量';
ALTER TABLE `bus_outport`            MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '退库数量';
ALTER TABLE `bus_sales`              MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '出库数量';
ALTER TABLE `bus_salesback`          MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '出库退货数量';
ALTER TABLE `bus_stock`              MODIFY COLUMN `number` decimal(12,4) NOT NULL DEFAULT '0.0000' COMMENT '部门结存数量';
ALTER TABLE `bus_requisition_item`   MODIFY COLUMN `number` decimal(12,4)     NULL                COMMENT '领料数量';
ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `stock_quantity` decimal(12,4) NULL DEFAULT '0.0000' COMMENT '快照时库存数量';
ALTER TABLE `bus_inventory_snapshot` MODIFY COLUMN `stock_amount`   decimal(12,2) NULL DEFAULT '0.00'   COMMENT '快照时库存金额 = 数量 × 单价（2 位）';


-- =====================================================================
-- §8  自检（核对下列结果，而不是 stderr）
-- =====================================================================
SELECT '§1 父菜单应已改名' AS check_item;
SELECT id, title, href FROM `sys_permission` WHERE id = 260;

SELECT '§2 take_month 应为 UNIQUE 且索引名 uk_mst_month' AS check_item;
SELECT INDEX_NAME, NON_UNIQUE, COLUMN_NAME
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_monthly_stocktake'
ORDER BY INDEX_NAME, SEQ_IN_INDEX;

SELECT '§3 水位列应存在（snap_flow_id / confirm_flow_id）' AS check_item;
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'bus_monthly_stocktake'
  AND COLUMN_NAME IN ('snap_flow_id','confirm_flow_id');

SELECT '§4/§5/§6 权限行与授权结果（roles 应为 9,9,9 / 9,10 / 9,9,10）' AS check_item;
SELECT p.id, p.type, p.percode, p.title,
       GROUP_CONCAT(rp.rid ORDER BY rp.rid) AS granted_rids,
       GROUP_CONCAT(r.id ORDER BY r.id)     AS granted_role_names
FROM `sys_permission` p
LEFT JOIN `sys_role_permission` rp ON rp.pid = p.id
LEFT JOIN `sys_role` r ON r.id = rp.rid
WHERE p.id BETWEEN 275 AND 285 OR p.percode LIKE 'inventorySnapshot:%'
GROUP BY p.id, p.type, p.percode, p.title
ORDER BY p.id;

SELECT '§5 关键断言：角色 10 不得再持有任何 monthlyStocktake 写权限' AS check_item;
SELECT r.id AS rid, r.name, p.percode
FROM `sys_role_permission` rp
JOIN `sys_role` r ON r.id = rp.rid
JOIN `sys_permission` p ON p.id = rp.pid
WHERE r.id = 10
  AND p.percode IN ('monthlyStocktake:create',
                    'monthlyStocktake:update',
                    'monthlyStocktake:confirm',
                    'monthlyStocktake:delete')
ORDER BY p.id;

-- 上面这条 SELECT 期望返回 0 行。
SELECT IF(COUNT(*) = 0, 'OK 角色10 已无 monthlyStocktake 写权限', 'FAIL 仍存在越权授权') AS rule_p3_7
FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE rp.rid = 10
  AND p.percode IN ('monthlyStocktake:create',
                    'monthlyStocktake:update',
                    'monthlyStocktake:confirm',
                    'monthlyStocktake:delete');

SELECT '§6 关键断言：角色 9 应持有 inventorySnapshot:create' AS check_item;
SELECT IF(COUNT(*) = 1, 'OK 库管员可生成库存快照', 'FAIL 锚点未生效') AS rule_p3_8
FROM `sys_role_permission` rp
JOIN `sys_permission` p ON p.id = rp.pid
WHERE rp.rid = 9 AND p.percode = 'inventorySnapshot:create';

-- 台账不变量（迁移不得影响账本；改动前后应完全一致）
SELECT '§8 账本不变量（改动前后必须一致）' AS check_item;
SELECT
  (SELECT ROUND(COALESCE(SUM(number),0),4) FROM `bus_stock`)     AS sum_bus_stock,
  (SELECT ROUND(COALESCE(SUM(number),0),4) FROM `bus_goods`)     AS sum_bus_goods,
  (SELECT COUNT(*) FROM `bus_stock` WHERE number < 0)            AS neg_stock_rows,
  (SELECT COUNT(*) FROM `bus_stock_flow`)                        AS flow_rows,
  (SELECT COUNT(*) FROM `bus_monthly_stocktake`)                 AS mtake_rows;
