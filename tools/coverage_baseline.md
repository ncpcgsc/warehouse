# 覆盖率量化基线（P0 / A2，2026-12-15 首测）

## 怎么复现

前提：起隔离的测试库（不要动生产 3306），用 `TEST_DB_*` 指过去（本次 3307），然后：

```bash
cd warehouse-back
export TEST_DB_HOST=127.0.0.1 TEST_DB_PORT=3307 TEST_DB_USER=root TEST_DB_PASSWORD=123456 TEST_DB_NAME=warehouse_test
mvn -o -B -Pcoverage test -Dmaven.test.failure.ignore=true
# 报告：warehouse-back/target/site/jacoco/index.html（构建产物，不入库）
```

- `-Pcoverage` 是 opt-in profile（默认 `mvn -o clean package` 不带 JaCoCo，jar 指纹不变）。
- `-Dmaven.test.failure.ignore=true` 是因为测试库夹具数据缺失会让 9 个用例失败（6 failures + 3 errors），
  但覆盖率报告仍在 test 阶段末尾生成。**这不是把失败洗绿**：失败原因已知且与本次覆盖数据无关。
- 棘轮检查：`python tools/verify_coverage.py`（读 `target/site/jacoco/jacoco.csv`）。

## 总指标（2026-12-15，v1.8.83 / HEAD ce56382）

| 指标 | 覆盖 / 总数 | 覆盖率 | 棘轮基线（只升不降） |
|---|---|---:|---:|
| 行 LINE | 4096 / 8398 | **48.77%** | 48.7 |
| 分支 BRANCH | 1804 / 4627 | **38.99%** | 38.9 |
| 方法 METHOD | 728 / 1301 | **55.96%** | 55.9 |
| 类 | 188 个被统计 | — | ≥150（活性检查） |

测试口径：913 用例，904 通过 / 6 failures + 3 errors（全部为测试库夹具数据缺失）/ 1 skipped。

## 各包覆盖率（行 / 分支）

| 包 | 行覆盖 | 分支覆盖 |
|---|---:|---:|
| entity | 100.0% | — |
| cache | 85.9% | 61.4% |
| config | 73.6% | 59.2% |
| ledger | 71.9% | 53.8% |
| common | 60.4% | 50.6% |
| handler | 59.1% | 42.3% |
| impl（Service 实现） | 58.7% | 48.0% |
| enums | 50.5% | 11.8% |
| support | 50.4% | 37.5% |
| service | 38.8% | 39.3% |
| controller | **19.8%** | **14.0%** |
| vo | 0.0% | — |

## 盲区（未覆盖行最多 Top 10）

| 类 | 未覆盖行 | 覆盖率 |
|---|---:|---:|
| `SnapshotRestoreService` | 150 | 8% |
| `PurgeQuerySupport` | 147 | 10% |
| `OutboundController` | 135 | 6% |
| `ExcelImportParseSupport` | 127 | 1% |
| `TransferServiceImpl` | 124 | 24% |
| `InportController` | 120 | 2% |
| `UserController` | 112 | 25% |
| `LedgerEventProjector` | 108 | 60% |
| `ProviderController` | 107 | 2% |
| `RequisitionServiceImpl` | 102 | 43% |

## 解读（重要）

1. **这是"首测基线"，不是"达标线"**。48.77% 行 / 38.99% 分支只说明"现在覆盖到哪儿"，不是质量合格判定。
2. **controller 层 19.8% 是最大盲区**：控制器端点大部分靠静态门禁（wire format 170 端点登记 + RBAC 覆
   盖）与人工/接口验证兜底，几乎没有单测直连。这是后续补测试的首选方向（便宜、无账本风险）。
3. **账本核心链路（ledger 71.9%、impl 58.7%）尚可**，但 `SnapshotRestoreService`（8%）、
   `PurgeQuerySupport`（10%）等清理/恢复类几乎裸奔——它们是低风险补测的优先目标。
4. **棘轮纪律**：`verify_coverage.py` 只允许覆盖率**升**（低于基线即 FAIL）；基线不因偶然波动下调，
   确有理由需同步改脚本常量并留说明。不接 CI 默认步骤（CI 无 DB，跑不了全量测试），
   属于"本地/发布前 opt-in 门禁"。

---

## 阶段 1 更新（2026-12-16）：Controller 补测 + 覆盖率入 CI

**补测范围**：13 个 Controller 的行为直连单测（Mockito，不启 Spring / 不连 DB），新增 13 个测试类 / 114 用例：
Category、Customer、Stocktaking、Transfer、Outport、OutboundReturn、Provider、Outbound（接入页）、
User、Role、Notice、OperationLog、LedgerPrecheck（鉴权门）。

**新基线**（`mvn -o -B -Pcoverage test -Dmaven.test.failure.ignore=true`，3307 隔离库，1027 用例）：

| 指标 | 阶段 1 后 | 首测基线（12-15） | 棘轮常量 |
|---|---:|---:|---:|
| 行 LINE | **56.59%** | 48.79% | 56.5 |
| 分支 BRANCH | **45.32%** | 38.99% | 45.2 |
| 方法 METHOD | **63.34%** | 56.06% | 63.2 |
| 类 | 190 | 190 | ≥150（活性） |

**controller 包**：bus.controller 57.1% 行 / 43.4% 分支；sys.controller 53.0% 行 / 41.9% 分支
（补测前整包 19.8% 行 / 14.0% 分支）。

**尚未补测的 Controller（后续批次）**：InportController（1.6%）、GoodsController（2.1%）、
FileController（35%）、MenuController、ReportController（27.7%）、InventorySnapshotController、
LoginController、DataBackupController、DataPurgeController、LoginfoController、DeptController、PermissionController。

**CI 强制化**：`.github/workflows/ci.yml` 后端步骤改为 `mvn -B -Pcoverage -f warehouse-back/pom.xml test`，
新增 `python tools/verify_coverage.py`（`if: always()`）与 `--self-test` 两步；
`tools/verify_ci.py` 契约由 21 项升至 23 项（R1 字面量同步 + R22/R23 覆盖率棘轮）。

**已知环境噪声（非本轮引入）**：`dist-package/` 为本地产物目录（未入库），
`CredentialAndXssHardeningV1869Test` / `StartBatConsoleLogV1865Test` 读其下 `start.bat`，
目录缺失时这些用例失败；重新打包（`package.py`）会重建该目录。与 3307 夹具缺失的
`OutboundReturnServiceImplIdempotencyTest`（3E）同属环境夹具问题，不计入覆盖率判定。

## 阶段 4 复核（2026-12-16，B2 拆分后）

| 指标 | 拆分前（阶段 1） | 拆分后 | 棘轮常量 |
|---|---:|---:|---:|
| 行 LINE | 56.59% | **56.64%** | 56.5 |
| 分支 BRANCH | 45.32% | **45.32%** | 45.2 |
| 方法 METHOD | 63.34% | **63.57%** | 63.2 |
| 用例数 | 1027 | **1032** | — |

拆分只做机械搬移 + 薄委托，覆盖率不降（三项持平或微升），可视为行为等价的数据侧证据；
棘轮常量本轮不上调（56.5 / 45.2 / 63.2 保留一位余量，待剩余 Controller 盲区补齐后再提）。

## 3307 隔离测试库（启停说明，运维备忘）

- 数据目录：`D:\WorkBuddy\2026-12-15-18-55-41\_testdb\data`（**在工作区外部的会话工作目录，不随仓库走**）；端口 3307，root/123456，库名 `warehouse_test`，由 `warehouse/mysql/warehouse.sql` + `init_migrations.sql` 初始化。
- 启动：`/d/Dwarehouse/mariadb/bin/mariadbd.exe --defaults-file=<my.ini> --port=3307`（后台常驻，勿动生产 3306 / `D:\Dwarehouse\mariadb`）。
- 停止：`mariadb-admin.exe -h 127.0.0.1 -P 3307 -u root -p123456 shutdown`。
- 该库为**一次性夹具库**：`OutboundReturnServiceImplIdempotencyTest` / `TransferServiceImplExecuteTest` 会在其上留下写入痕迹，重复跑全量后夹具可能漂移（本轮实测二次运行后 4 条用例因库存行被消耗而失败，重导 SQL 即恢复）。需要干净结果时重导 `warehouse.sql`。
- 现有失败噪声 12 条 = 4 条 Transfer 夹具（中心仓无余额行）+ 4 条 OutboundReturn 夹具（同上，含 1 条计数断言）+ 1 条 OpeningPaytype 夹具（无「期初」供应商）+ 3 条 `dist-package/start.bat` 缺失；均非代码缺陷。
