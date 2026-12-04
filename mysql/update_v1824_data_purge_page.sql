-- =====================================================================
-- v1.8.24：「清空数据」上线到「备份/恢复数据」页面（数据库连接配置只读展示）
--
-- 背景：v1.8.23 已把「备份/恢复数据」收归超级管理员（菜单 200 改名 + 287/288/289）。
--       本版在该页面内新增「清空数据」能力，并明确展示当前数据库连接配置，
--       避免"连错库还在猛点确认"。
--
-- 变更内容（全文幂等，可重复执行）：
--   1) 新增权限码 290 purge:view  「查看数据库配置」
--   2) 新增权限码 291 purge:execute「清空数据（执行）」
--   3) 两个权限码均挂 pid=200（备份/恢复数据 菜单下），**不授予任何角色**
--      —— 仅超级管理员(type=0)可用，超管登录时自动获得全部菜单与 *:*
--
-- 安全口径（与 v1.8.23 的 excel:* 完全一致）：
--   - /sys/purge/config  → purge:view（只读，密码脱敏）
--   - /sys/purge/plan    → purge:execute（要求输入登录密码，生成 6 位一次性确认码）
--   - /sys/purge/execute → purge:execute（要求回填确认码，且强制先做全库快照）
--
-- 清空范围（与 Excel 覆盖导入的 PURGE_TABLES 同一份清单，7 张表）：
--   bus_sales 出库明细 / bus_inport 入库明细 / bus_stock 部门结存 /
--   bus_stock_flow 库存流水 / bus_goods 产品信息 /
--   bus_provider 供应商信息 / bus_customer 部门信息
--   ※ 月末库存快照等历史留档与 sys_* 系统配置**不在**清空范围内。
--
-- 执行前请先备份：
--   mariadb-dump -h127.0.0.1 -P3306 -uroot -p123456 --single-transaction warehouse > pre_v1824.sql
-- =====================================================================

-- ---------- 1) 新增权限码（幂等：按主键 INSERT IGNORE） ----------
INSERT IGNORE INTO sys_permission (id,pid,type,title,percode,icon,href,target,open,ordernum,available) VALUES
(290,200,'permission','查看数据库配置','purge:view','',NULL,NULL,0,6,1),
(291,200,'permission','清空数据','purge:execute','',NULL,NULL,0,7,1);

-- ---------- 2) 不授予任何角色（含系统管理员 rid=8） ----------
-- 历史说明：本菜单整棵子树（200/201/202/287/288/289/290/291）均不授角色，
-- 仅超级管理员可用。此处显式清一次，防止老库中存在 rid=8 的历史授权残留。
DELETE FROM sys_role_permission
 WHERE rid = 8 AND pid IN (200,201,202,287,288,289,290,291);

-- ---------- 3) 自检 ----------
SELECT '--- 自检 1：菜单 200 应为「备份/恢复数据」 ---' AS info;
SELECT id, pid, type, title, percode, available
  FROM sys_permission WHERE id IN (200,201,202,287,288,289,290,291) ORDER BY id;

SELECT '--- 自检 2：本菜单子树不得有任何角色授权（应为 0 行） ---' AS info;
SELECT COUNT(*) AS granted_rows
  FROM sys_role_permission WHERE pid IN (200,201,202,287,288,289,290,291);

SELECT '--- 自检 3：新增两个权限码应存在且 available=1 ---' AS info;
SELECT id, percode, title FROM sys_permission WHERE percode IN ('purge:view','purge:execute') ORDER BY id;
