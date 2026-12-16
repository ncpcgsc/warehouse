# God class 渐进拆分方案（P1 / B1，2026-12-14 复评）

## 结论：本批只出方案，不动主源码

复评识别 17 个 >350 行主源码。经逐类评估，**本批不执行任何主源码拆分**，原因四条，均为硬约束：

1. **源码 ≠ 现场 jar 的 drift**：现场运行 v1.8.83 已发布 jar（`48349e97…`）。本轮用户只要求 P1–P3 优化，未要求重新打包换包。改主源码而不换包，会造成"仓库源码"与"现场运行版本"不一致，后续排查/回滚失去唯一真源。
2. **缺乏覆盖率基线（P0 / A2 未做）**：JaCoCo 仅 `-Pcoverage` opt-in，默认无覆盖率数据。此时"913 个测试全绿"无法证明拆分未丢失未被测试覆盖的分支——拆分安全性不可证。
3. **源码文本门禁锚定**：`RbacPercodeMapping.java` 被 `Nit2RbacSplitV1860Test`、`LedgerRebuildV1866StaticGateTest` 两个测试类直接读源码做结构断言，拆分即破坏门禁锚点（须同步改测试断言，属于削弱既有防回归网）。
4. **核心写入风险**：`GoodsServiceImpl`（库存写入核心，`adjustStock` 4 个重载）、`TransferServiceImpl`、`OutboundServiceImpl`、`InportServiceImpl`、`StocktakingServiceImpl` 均含 `@Transactional` 与写库调用，是账本不变量（Σ=Σ=35488.3250）的直接守护者，机械拆分亦需逐方法等价审查。

## 候选风险矩阵（17 类）

| 行数 | 类 | @Transactional | 特征 | 拆分风险 |
|---:|---|---:|---|---|
| 525 | GoodsServiceImpl | 9 | 库存写入核心，adjustStock 4 重载 | **极高** |
| 506 | TransferServiceImpl | 3 | 调拨执行 + 权限范围 + 预载余额 | 高 |
| 503 | LedgerEventProjector | 0 | 账本投影纯计算，无写库 | 中（账本逻辑敏感） |
| 477 | OutboundServiceImpl | 1 | 销售出库 + 导入替换 | 高 |
| 459 | InportServiceImpl | 2 | 入库 + provider 预查 | 高 |
| 438 | StocktakingServiceImpl | 2 | 盘点提交/审核/作废 | 高 |
| 425 | RbacPercodeMapping | 0 | 纯静态数据构建，无状态 | 低，但**被 2 个源码断言门禁锚定** |
| 422 | RequisitionServiceImpl | 2 | 领料单 + 部门权限 | 高 |
| 414 | UserController | 0 | 用户管理入口 | 中 |
| 399 | RbacCoverageRunner | 0 | RBAC 覆盖检查 | 中（安全门禁） |
| 397 | ReportBuildSupport | 0 | 报表构建 | 低-中 |
| 394 | GoodsController | 0 | 商品入口（被 C1 试点类断言） | 中 |
| 393 | PurgeQuerySupport | 0 | 清理查询 | 低-中 |
| 376 | OutboundController | 0 | 出库入口 | 中 |
| 375 | ReportQuerySupport | 0 | 报表查询 | 低-中 |
| 371 | SnapshotRestoreService | 0 | 快照恢复（2 处写库） | 高 |
| 355 | GoodsMapper | 0 | Mapper 接口集合 | 低（接口拆分影响面广） |

## 推荐拆分顺序（满足前置条件后执行）

**前置条件（缺一不可）**：①A2 覆盖率基线就位（行/分支覆盖率可量化）；②拆分与换包在同一次发布闭环内完成，避免 drift；③每个类独立 PR + 全量测试 + 覆盖率对比（不得下降）。

1. **第一批（低风险）**：`ReportBuildSupport`、`ReportQuerySupport`、`PurgeQuerySupport` — 提取纯查询/构建 helper 到同包 support，保留原方法薄委托。无事务、无写库，覆盖率对比最容易证明等价。
2. **第二批（中风险）**：`UserController`、`OutboundController` — 按"查询方法组 / 写方法组"拆为两个协作者，Controller 保留端点签名（wire format 门禁不变）。
3. **第三批（高风险，最后做）**：`GoodsServiceImpl`、`TransferServiceImpl` 等核心写入类 — 必须先补账本不变量的集成测试（Σ=Σ、水位 8900），再逐方法做"提取私有 helper → 行为等价对比 → 覆盖率对比"三步。
4. **不拆分**：`RbacPercodeMapping`（源码断言锚定，拆分收益 < 门禁改写风险）；`GoodsMapper`（接口拆分的调用面改动远大于收益）。

## 拆分手法（统一纪律）

- **只做机械提取**：原方法体原样搬到新私有 helper / support 类，签名参数不变，调用处改为薄委托；不改任何业务逻辑、判断顺序、异常口径。
- **断言先行**：每拆一个类，先跑 `mvn -o clean test` 全绿 + JaCoCo 覆盖率不低于拆分前；任一回退立即 `git restore` 该类。
- **门禁同步**：若类被源码文本断言锚定（如 C1 基线 44 类），先在测试中确认锚点语义，拆分后断言仍成立；不成立则先改断言为语义化再拆。
- **逐类提交**：一类一提交，便于二分回滚；禁止一次提交拆多个类。

## 本批产出

- 本方案文档（`tools/godclass_split_plan.md`）— 供 A2 覆盖率就位后按序执行。
- **未改动任何主源码**，现场 jar 与仓库源码保持一致，零 drift。

---

## B1 执行记录（2026-12-15，A2 就位后）

**前置**：A2 覆盖率基线已就位（`tools/coverage_baseline.md`，行 48.77 / 分支 38.99 / 方法 55.96）；`tools/verify_coverage.py` 棘轮门禁 PASS。
**验证口径**：每次拆分均在 3307 隔离库运行 `mvn -o -B -Pcoverage test -Dmaven.test.failure.ignore=true` → 913 用例（与基线同样的 6F+3E 已知夹具缺失，失败集合逐条比对一致）+ `verify_coverage.py` 不降；提交前 pre-commit 静态门禁 OK。

| 提交 | 动作 | 结果 |
|---|---|---|
| `96d7860` | `ReportBuildSupport` → 新建 `ReportPivotSupport`（396→320 行） | 行 48.79% / 分支 38.99% / 方法 56.02% |
| `7ef9d6e` | `ReportQuerySupport.monthlySummary` 计算核心 → `ReportMonthlySummarySupport`（374→301 行） | 行 48.79% / 分支 38.99% / 方法 56.06%，类 190 |

**未拆 `PurgeQuerySupport`（决策：不拆）**：该类被 3 组源码断言锚定——`PurgeQueryWhitelistV1874Test.GATE-01` 要求 `long countWhere(` 留在原文件且白名单校验出现在 `queryForObject` 之前；`Nit2PurgeSplitV1860Test` 要求原文件含 `SELECT COUNT(*)` 且不得含 `DELETE FROM` 等写操作；白名单静态入口 `isAllowedWhere` 被同包测试直接调用。拆分须先改写/削弱既有安全门禁，收益小于风险，维持原状。

**drift 说明**：B1 已改主源码但现场仍运行 v1.8.83 已发布 jar（`48349e97…`）；本轮不换包，后续发布闭环须把这两处拆分一并纳入，避免仓库源码与现场版本长期分歧。

---

## B2 执行记录（2026-12-16，阶段 4：UserController / OutboundController）

**前置**：阶段 1 覆盖率基线已就位（行 56.59 / 分支 45.32 / 方法 63.34，1027 用例，13 个 Controller 行为直连单测），满足「拆分前后覆盖率可量化对比」。
**验证口径**：3307 隔离库 `mvn -o -B -Pcoverage test -Dmaven.test.failure.ignore=true` → **1032 用例**，失败集合与基线逐条一致（12 条夹具/缺失 `dist-package` 环境噪声），**新增失败 0**；`verify_coverage.py` PASS：行 56.64% / 分支 45.32% / 方法 63.57%（三项均不降）。

| 提交 | 动作 | 行数 | 结果 |
|---|---|---|---|
| `b400696` | `OutboundController.exportSalesTemplate/exportSales` → 新建 `bus.support.OutboundExportSupport`（`writeTemplate`/`export`，逐字搬运） | 375→326 | 覆盖率 56.64 / 45.32 / 63.57 |
| `b400696` | `UserController.changePassword/updateUserInfo/getNowUser` → 新建 `sys.service.UserCredentialSupport` | 413→340 | 同上 |

**端点签名零变更**：`verify_wire_format.py` PASS（170 端点登记数、信封 135 / 裸形态 35 不变）；`verify_source_assertions.py` PASS（44 类基线不变）。

**测试调整（断言随实现迁移，语义不弱化）**：

- `OutboundControllerBehaviorTest`（20）、`UserControllerBehaviorTest`（20）：原细节用例改为委托断言（`verify(xxxSupport).method(...)`）；原细节用例逐条平移至新建 `OutboundExportSupportTest`（3）与 `UserCredentialSupportTest`（6）。
- `ImportResponseV1876Test`：删除对已移除字段 `customerService` 的反射注入（改为注入 `outboundExportSupport` 空 mock），9 用例仍全绿。
- `BusQueryLayerV1853Test.exportPathsUntouched`：方法体锚点由 `OutboundController.exportSales` 迁至 `OutboundExportSupport.export`，仍断言「自行拼 QueryWrapper / 不含 deptid / orderByDesc("salestime")」。
- `SessionRevocationV1873Test.managementActionsRevokeSessions`：改密一处撤销会话随实现迁至 `UserCredentialSupport`，断言改为 UserController 3 处 + 支撑类 1 处、合计仍为 4。

**打包核实（clean 重建）**：`mvn -o -B -DskipTests clean package` → `warehouse-1.8.83.jar` 64,638,603 B；`BOOT-INF/classes/static/` 103 个文件与 `dist/` 逐一对应；无 `spring-boot-devtools`。

**发现（打包卫生）**：不带 `clean` 的 `mvn package` 会把 `target/classes/static` 里的旧 hash 产物（本次实测 166 个文件，多出 63 个）一并打进 jar。**发布换包必须 `clean package`**（`tools/package.py` 复用 `target/warehouse-1.8.83.jar` 时同理）。

**drift 说明**：B1 + B2 + 阶段 1/3/5 全部只入仓库，现场 `/d/Dwarehouse/warehouse.jar` 仍为 v1.8.83 旧包（2026-12-15 14:29，64,780,772 B）；需在发布窗口用 clean 重建的 jar 一并换包。
