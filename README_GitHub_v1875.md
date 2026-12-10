<div align="center">

# 备品备件库存管理系统

**Spare Parts Inventory Management System · v1.8.75**

一个开箱即用的备品备件进销存管理系统。前后端分离开发、单体部署，**内置 JRE 与 MariaDB，解压即用，无需配置环境**。

[![version](https://img.shields.io/badge/version-v1.8.75-blue.svg)](https://github.com)
[![license](https://img.shields.io/badge/license-MIT-green.svg)](./LICENSE)
[![Java](https://img.shields.io/badge/Java-21-orange.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.5-brightgreen.svg)](https://spring.io/)
[![Vue](https://img.shields.io/badge/Vue-3.5-41b883.svg)](https://vuejs.org/)
[![tests](https://img.shields.io/badge/tests-865%2B865%20passed-success.svg)](./warehouse-back/src/test)

</div>

---

## ✨ 为什么选择它

| 痛点 | 本系统的做法 |
|---|---|
| 部署要装 JDK、数据库、配环境变量 | **JRE 21 + MariaDB 12.2 全部内置**，解压后双击 `setup.bat` → `start.bat` 即可 |
| 进销存账对不上 | 统一库存写入口 + 账本恒等式校验，**Σ库存 = Σ结存 = 35422.3250，逐商品/逐仓位差异 0** |
| 部门领料全靠口头找库管员 | 内置**出库申请工作流**：领料员提交 → 库管员确认出库 → 自动扣减库存 |
| 月度盘点数据对不上 | 月末库存快照 + 唯一审核调账，**价格口径统一为加权平均入库价（6 位）** |
| 数据是命根子，怕误删 | 清空/恢复双重密码 + 一次性确认码 + 强制前置全库快照，**四道服务端守卫** |
| 界面认不出是哪个系统 | 自有齿轮品牌标识 + 侧栏版本号，**截图与交付版本一一对应** |

---

## 📸 界面预览

> 以下截图均取自 **v1.8.75 隔离演示环境**，与实际交付版本完全一致。

### 🏠 后台首页 · 数据看板

![后台首页看板](./img/v1875/01-首页看板.png)

商品总量、库存总量、库存预警、今日入库/出库五项指标一屏掌握；库存状态分布饼图与近 7 日出入库趋势图实时渲染。

### 📦 基础数据管理

| 供应商管理 | 备件分类 |
|:---:|:---:|
| ![供应商管理](./img/v1875/02-供应商管理.png) | ![备件分类](./img/v1875/03-备件分类.png) |

| 备品备件管理 | 客户（部门）管理 |
|:---:|:---:|
| ![备品备件管理](./img/v1875/04-备品备件管理.png) | ![客户管理](./img/v1875/05-客户管理.png) |

支持 Excel 批量导入、预览校验与错误行报告；产品编码唯一约束（含逻辑删除行），保证导入匹配不串货。

### 📥 入库 · 📤 出库

| 入库管理 | 进货退货 |
|:---:|:---:|
| ![入库管理](./img/v1875/06-入库管理.png) | ![进货退货](./img/v1875/07-进货退货.png) |

| 出库管理 | 出库退货 |
|:---:|:---:|
| ![出库管理](./img/v1875/08-出库管理.png) | ![出库退货](./img/v1875/09-出库退货.png) |

多商品批量录入最多 100 行/单，任一行失败整批回滚；库存原子扣减，库存不足直接报错，不会超卖。

### 📊 报表统计

| 进销金额分析 | 进销商品分析 | 利润分析 |
|:---:|:---:|:---:|
| ![进销金额分析](./img/v1875/10-进销金额分析.png) | ![进销商品分析](./img/v1875/11-进销商品分析.png) | ![利润分析](./img/v1875/12-利润分析.png) |

| 供应商采购汇总 | 部门出库汇总 | 月度金额汇总 |
|:---:|:---:|:---:|
| ![供应商采购汇总](./img/v1875/13-供应商采购汇总.png) | ![部门出库汇总](./img/v1875/14-部门出库汇总.png) | ![月度金额汇总](./img/v1875/15-月度金额汇总.png) |

| 统一万能查询 | 月末库存快照 |
|:---:|:---:|
| ![统一万能查询](./img/v1875/16-统一万能查询.png) | ![月末快照](./img/v1875/17-月末快照.png) |

全部报表支持今天/昨天/本周/本月/本季/本年/自定义时间范围，图表 + 表格双视图，一键导出 Excel。

### ⚙️ 系统管理

| 用户管理 | 角色管理 | 部门管理 |
|:---:|:---:|:---:|
| ![用户管理](./img/v1875/18-用户管理.png) | ![角色管理](./img/v1875/19-角色管理.png) | ![部门管理](./img/v1875/20-部门管理.png) |

| 菜单管理 | 权限管理 | 操作日志 |
|:---:|:---:|:---:|
| ![菜单管理](./img/v1875/21-菜单管理.png) | ![权限管理](./img/v1875/22-权限管理.png) | ![操作日志](./img/v1875/24-操作日志.png) |

| 公告管理 | 备份 / 恢复数据 |
|:---:|:---:|
| ![公告管理](./img/v1875/23-公告管理.png) | ![备份恢复](./img/v1875/25-备份恢复.png) |

基于 RBAC 的权限体系，角色/权限变更后用户立即踢下线；所有高危操作密码二次确认 + 一次性验证码。

---

## 🎯 功能模块

<details>
<summary><b>⚙️ 系统管理</b></summary>

- 用户、角色、部门、菜单、权限（RBAC）灵活配置
- 公告管理、登录日志、操作日志、缓存管理
- 个人信息、修改密码（PBKDF2 加盐存储，10 万次迭代）
- 会话撤销：用户删除/停用、角色停用/改权限后立即踢下线

</details>

<details>
<summary><b>📦 基础数据</b></summary>

- 客户管理、供应商管理、备件分类、备品备件档案
- Excel 批量导入：模板下载 → 拖拽上传 → 预览 → 校验 → 错误报告
- 档案价采用加权平均入库价，无单回落档案价

</details>

<details>
<summary><b>📥 采购入库 / 📤 出库领用</b></summary>

- 多商品入库：供应商 + 商品多选 + 实时金额合计 + 批次号追溯
- 多商品出库：部门领用 + 仓位指定/自动级联 + 加权均价默认出库价
- 入库退货、出库退货、按月份覆盖的 Excel 批量导入
- 出库申请工作流：部门领料员提交 → 库管员确认/驳回

</details>

<details>
<summary><b>📊 报表统计</b></summary>

- 进销金额分析（柱状图）、进销商品分析（柱状图 + 分页表格）
- 利润分析（销售额 / 成本 / 毛利率，柱线组合图）
- 供应商采购汇总、部门出库汇总、月度金额汇总、统一万能查询
- 月末库存快照留档，支持 Excel 导出

</details>

<details>
<summary><b>🔒 数据安全</b></summary>

- Excel 五 Sheet 全量备份/导入、SQL 全库快照、每日 23:00 定时备份
- 清空数据：双闸门（登录密码 + 6 位一次性确认码）+ 强制前置快照
- 快照恢复：内容预检 + 缩水标红 + 高风险拦截 + 逐项对照
- 快照整理：智能勾选测试态快照，四道服务端守卫（至少保留一份快照与一份完整备份、路径白名单、清单校验）

</details>

---

## 🛠️ 技术栈

| 层次 | 技术 |
|---|---|
| 后端 | Spring Boot 3.5.5 · Java 21 · MyBatis-Plus 3.5.5 · Sa-Token 1.38.0 · Druid 1.2.20 · Caffeine |
| 前端 | Vue 3.5 · TypeScript 5.6 · Vite 6 · Element Plus 2.9 · Pinia · ECharts |
| 数据库 | MariaDB 12.2（33 表 / 331 列 / 104 索引） |
| 测试 | JUnit 5 + Mockito（后端 865 用例）· Vitest 19 用例 |
| 部署 | Windows 一键安装包（内置 JRE + DB）· NAS Docker（可选） |

---

## 🚀 快速开始

### 方式 A：独立安装包（推荐，面向最终用户）

1. 下载 Release 中的 `warehouse-v1.8.75-install.zip`（约 151 MB）
2. 解压到固定目录，例如 `D:\Dwarehouse`
3. 双击 `setup.bat` 初始化数据库 —— **仅需执行一次**，按提示设置数据库口令
4. 双击 `start.bat` 启动系统，脚本会自动拉起数据库、应用并打开浏览器
5. 访问 <http://localhost:8081>，默认账号 `admin` / 初始口令 `123456`
6. 登录后请立即在「个人中心 → 修改密码」更改默认口令

日常操作：`start.bat` 启动、`stop.bat` 停止（退出前自动备份）、`backup.bat` 手动备份、`update.bat` 升级。

> 📖 完整图文说明见 [备品备件库存管理系统 v1.8.75 安装使用说明](./备品备件库存管理系统v1.8.75安装使用说明.docx)（含 25 张当前版本截图）。

### 方式 B：源码开发（面向开发者）

```bash
# 1. 初始化数据库
mysql -u root -p < mysql/warehouse.sql
mysql -u root -p warehouse < mysql/init_migrations.sql

# 2. 后端（默认端口 8081，口令由环境变量提供）
export DB_PASSWORD=your_password       # Windows: set DB_PASSWORD=your_password
mvn -f warehouse-back/pom.xml clean package
java -jar warehouse-back/target/warehouse-1.8.75.jar

# 3. 前端开发服务器
cd warehouse-front
npm install
npm run dev
```

> ⚠️ `DB_PASSWORD` 无默认值，缺失时启动直接失败（fail-closed），这是刻意的安全设计。

### 方式 C：NAS Docker

见 [`deploy/nas-docker/README.md`](./deploy/nas-docker/README.md)。单 jar 内嵌前端 + MariaDB 12.2 + Temurin 21 JRE，仅暴露 8081。

---

## 🧪 测试

```bash
# 后端全量（需数据库在线，测试库 warehouse_test）
mvn -f warehouse-back/pom.xml clean test

# 前端
cd warehouse-front && npm run test    # vitest 19/19
npx vue-tsc -b --force                # 类型检查零错误

# 一键验证（Windows）
tools\verify-all.bat
```

> 测试库 `warehouse_test` 与生产库严格隔离；QA 探针写入后会冲销并逻辑删除。

---

## 📁 项目结构

```
warehouse/
├── warehouse-back/       # Spring Boot 后端（Maven）
├── warehouse-front/      # Vue 3 前端（Vite）
├── mysql/                # 基线 SQL 与迁移脚本
├── img/                  # 功能截图（v1875/ 为当前版本）
├── deploy/nas-docker/    # NAS Docker 部署方案
├── tools/                # 验证与运维脚本、git hooks
├── dist-package/         # 安装包物料目录
└── archive/              # 历史安装包、脚本与报告归档
```

---

## 🔑 默认账号

| 用户名 | 初始口令 | 角色 |
|---|---|---|
| admin | 123456 | 超级管理员 |

> 首次登录后请立即修改口令。口令采用 PBKDF2WithHmacSHA256（10 万次迭代 + 16 字节盐）存储。

---

## 📄 许可证

本项目采用 [MIT 许可证](./LICENSE)。

- ✅ 免费使用、学习研究、自行修改
- ❌ **禁止将本软件（含修改版）直接作为商品出售**

---

<div align="center">

如果这个项目对你有帮助，欢迎 ⭐ Star、🍴 Fork 或提交 Pull Request。

</div>
