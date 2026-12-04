-- =====================================================================
-- v1.6.1 月度库存盘存（bus_monthly_stocktake / bus_monthly_stocktake_item）
-- =====================================================================
-- 【功能】每月最后一天 23:00 定时任务自动对全部在库商品盘存（账面快照），
--         生成当月盘存表：商品名称/编码/规格/账面库存数量/实际盘点数量/
--         盘盈盘亏数量/差异原因 + 盘存日期/操作人；支持查看历史各月、
--         导出 Excel、打印；确认时可选择「仅留档」或「按盈亏差额调账」。
--
-- 【与既有盘点（bus_stocktaking）的关系】两者调账都走 GoodsServiceImpl#adjustStock
--         全局唯一写入口，变动类型同为 STOCKTAKE（sumPeriodChange 聚合时排除，
--         不会自我引用）。月度盘存面向"定期自动留档"，盘点面向"手工账实核对"。
--
-- 【幂等】CREATE TABLE IF NOT EXISTS + INSERT IGNORE，可重复执行。
-- 【执行时机】老库升级必须执行；全新安装由 mysql/init_migrations.sql 第 9 节内置。
-- =====================================================================

-- 1. 盘存单主表
CREATE TABLE IF NOT EXISTS `bus_monthly_stocktake` (
  `id`           int(11)      NOT NULL AUTO_INCREMENT COMMENT '盘存单ID',
  `take_month`   varchar(7)   NOT NULL                COMMENT '盘存月份 yyyy-MM（同一月份唯一，应用层查重保证）',
  `status`       int(11)      NOT NULL DEFAULT 0      COMMENT '状态：0草稿 1已确认（见 MonthlyTakeStatusEnum）',
  `take_date`    datetime             DEFAULT NULL    COMMENT '盘存日期（快照生成时刻；期间净变动窗口左端）',
  `operator`     varchar(64)          DEFAULT NULL    COMMENT '生成操作人（定时任务=系统自动）',
  `confirm_user` varchar(64)          DEFAULT NULL    COMMENT '确认人',
  `confirm_time` datetime             DEFAULT NULL    COMMENT '确认时间（期间净变动窗口右端）',
  `adjust_count` int(11)              DEFAULT 0       COMMENT '确认时实际调账的商品数（仅留档=0）',
  `remark`       varchar(500)         DEFAULT NULL    COMMENT '备注',
  PRIMARY KEY (`id`),
  KEY `idx_mst_month` (`take_month`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='月度库存盘存主表（每月月底自动盘存）';

-- 2. 盘存明细表（商品名称/编码/规格为盘存日快照，商品改名不影响历史盘存表）
CREATE TABLE IF NOT EXISTS `bus_monthly_stocktake_item` (
  `id`           int(11)       NOT NULL AUTO_INCREMENT COMMENT '明细ID',
  `takeid`       int(11)       NOT NULL                COMMENT '盘存单ID（bus_monthly_stocktake.id）',
  `goodsid`      int(11)       NOT NULL                COMMENT '商品ID（bus_goods.id）',
  `goodsname`    varchar(200)          DEFAULT NULL    COMMENT '商品名称（快照）',
  `productcode`  varchar(100)          DEFAULT NULL    COMMENT '商品编码（快照）',
  `size`         varchar(100)          DEFAULT NULL    COMMENT '规格型号（快照）',
  `goodspackage` varchar(50)           DEFAULT NULL    COMMENT '单位/包装（快照）',
  `booknumber`   decimal(12,4) NOT NULL DEFAULT 0      COMMENT '账面库存数量（盘存日快照，永不变更）',
  `realnumber`   decimal(12,4)         DEFAULT NULL    COMMENT '实际盘点数量（生成时默认=账面）',
  `diffnumber`   decimal(12,4)         DEFAULT NULL    COMMENT '盘盈盘亏数量（确认时回填，正盈负亏）',
  `reason`       varchar(500)          DEFAULT NULL    COMMENT '差异原因',
  PRIMARY KEY (`id`),
  KEY `idx_msti_take` (`takeid`),
  KEY `idx_msti_goods` (`goodsid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='月度库存盘存明细表';

-- 3. 菜单与权限码（ID 275-280，挂在"库存盘点"父菜单 id=260 下）
--    【注意】menu 行 + permission 行必须同时插入：
--    loadPermissions 只收 permission 行，只建 menu 行的 percode 永远进不了会话权限
--    （历史缺陷：只建菜单行导致"功能不可用"）。
--    【v1.8.4 修正】补 id=281 monthlyStocktake:delete —— 原先漏建该码，
--    导致 /monthlyStocktake/deleteMonthly 对库管员恒 403、前端删除按钮永不渲染。
--    详见 mysql/update_v184_batch.sql §4。
INSERT IGNORE INTO `sys_permission`
  (`id`,`pid`,`type`,`title`,`percode`,`icon`,`href`,`target`,`open`,`ordernum`,`available`) VALUES
(275, 260, 'menu',       '月度盘存',     'monthlyStocktake:view',    'Calendar', '/business/monthly-stocktake', '', 0, 2, 1),
(276, 260, 'permission', '生成月度盘存', 'monthlyStocktake:create',  '', NULL, NULL, 0, 2, 1),
(277, 260, 'permission', '录入盘存结果', 'monthlyStocktake:update',  '', NULL, NULL, 0, 3, 1),
(278, 260, 'permission', '确认盘存',     'monthlyStocktake:confirm', '', NULL, NULL, 0, 4, 1),
(279, 260, 'permission', '导出月度盘存', 'monthlyStocktake:export',  '', NULL, NULL, 0, 5, 1),
(280, 260, 'permission', '查看月度盘存', 'monthlyStocktake:view',    '', NULL, NULL, 0, 6, 1),
(281, 260, 'permission', '删除月度盘存', 'monthlyStocktake:delete',  '', NULL, NULL, 0, 7, 1);

-- 4. 授权平移（与 v1.4.7 相同策略：保证既有可用范围零变化）
--    4.1 查看/导出 ← 持有 stocktaking:view 的角色（原来能看盘点的，升级后能看/导月度盘存）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:view'
CROSS JOIN `sys_permission` np
WHERE np.percode IN ('monthlyStocktake:view', 'monthlyStocktake:export');

--    4.2 生成/录入/确认（**写权限，其中"确认"会调整全局库存**）
--        【v1.8.4 修正 —— 原锚点选错，造成越权】
--        原写法：把三个写权限一并平移给"持有 stocktaking:create（发起盘点）的角色"。
--        缺陷：stocktaking:create 是**基层动作**，而 monthlyStocktake:confirm
--              （确认并调整库存）与 stocktaking:adjust（审核调账）同属**管理动作**；
--              用"能发起盘点"当作"能确认盘存调账"的依据，权限被放大了一档。
--        实测后果：角色 10「部门领料员」持有 stocktaking:create 却**没有**
--              stocktaking:adjust（盘点侧"能发起但不能调账"），却在盘存侧
--              拿到了 create/update/confirm → 可「生成 → 录入 → 确认调账」直接改全局库存。
--        现改为：写权限一律对齐管理动作 stocktaking:adjust。
--              这与 mysql/init_migrations.sql 第 9.2 节的既定设计
--              （"库管员全量；部门领料员仅查看/导出"）完全一致 ——
--              该设计此前只在新装路径生效，老库因跑过本节旧版而偏离。
--        注：本节只做 INSERT IGNORE，**无法收回已经发出去的旧授权**；
--            老库必须再跑 mysql/update_v184_batch.sql §5（DELETE + 重新授予）收敛。
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:adjust'
CROSS JOIN `sys_permission` np
WHERE np.percode IN ('monthlyStocktake:create', 'monthlyStocktake:update', 'monthlyStocktake:confirm');

--    4.3 删除 ← 持有 stocktaking:delete 的角色（"能删盘点的角色才能删盘存"）
INSERT IGNORE INTO `sys_role_permission` (`rid`, `pid`)
SELECT DISTINCT rp.rid, np.id
FROM (SELECT rid, pid FROM `sys_role_permission`) rp
JOIN `sys_permission` p ON p.id = rp.pid AND p.percode = 'stocktaking:delete'
CROSS JOIN `sys_permission` np
WHERE np.percode = 'monthlyStocktake:delete';

-- 5. 结果自检（验证脚本请核对行数而非 stderr）
SELECT p.id, p.title, p.percode, GROUP_CONCAT(r.name ORDER BY r.id) AS granted_roles
FROM `sys_permission` p
LEFT JOIN `sys_role_permission` rp ON rp.pid = p.id
LEFT JOIN `sys_role` r ON r.id = rp.rid
WHERE p.percode LIKE 'monthlyStocktake:%' OR p.id = 275
GROUP BY p.id, p.title, p.percode
ORDER BY p.id;
