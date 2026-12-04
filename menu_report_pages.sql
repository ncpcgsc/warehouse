-- 将 P0/P1 四张报表页接入「报表统计」菜单（父菜单 id=125）
-- 前提：后端 LoginController.HREF_MAP 已映射下列 href 到真实前端路由。
-- 执行后重启后端（或重新登录使菜单树刷新）即可在「报表统计」下看到这四项。
-- 若 id 133~136 与现网数据冲突，请改用未被占用的 id。

INSERT INTO `sys_permission`
  (`id`, `pid`, `type`, `title`, `percode`, `icon`, `href`, `target`, `open`, `ordernum`, `available`)
VALUES
  (133, 125, 'menu', '供应商采购汇总', NULL, 'Histogram',   '/bus/toPurchaseSummary', NULL, 0, 95, 1),
  (134, 125, 'menu', '部门出库汇总',   NULL, 'Histogram',   '/bus/toStockoutSummary', NULL, 0, 96, 1),
  (135, 125, 'menu', '月度金额汇总',   NULL, 'TrendCharts', '/bus/toMonthlySummary', NULL, 0, 97, 1),
  (136, 125, 'menu', '统一万能查询',   NULL, 'Search',      '/bus/toUnifiedQuery',  NULL, 0, 98, 1);
