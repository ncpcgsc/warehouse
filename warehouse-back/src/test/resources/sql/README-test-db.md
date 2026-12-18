# 测试库 warehouse_test 构建与维护

批次 5（T1）起，`@SpringBootTest` 集成测试默认连 **独立测试库 `warehouse_test`**，
与现场库 `warehouse` 物理隔离。`AbstractDbTest` 内置生产库守卫：误连 `warehouse` 即 FAIL。

## 一、从现场库刷新夹具（标准流程）

现场库数据是测试夹具的唯一事实源（红线 64：测试动态选取真实存在的主键，
不硬编码 id）。刷新 = 把现场库整库快照灌进测试库：

```bash
mysql -uroot -p123456 -h127.0.0.1 -e "DROP DATABASE IF EXISTS warehouse_test; CREATE DATABASE warehouse_test DEFAULT CHARACTER SET utf8mb4;"
mysqldump -uroot -p123456 -h127.0.0.1 --single-transaction --routines --triggers warehouse > /tmp/warehouse_copy.sql
mysql -uroot -p123456 -h127.0.0.1 warehouse_test < /tmp/warehouse_copy.sql
```

刷新后核对恒等式（应与现场库同值，v1.8.49 基线 = **37229.9250**）：

```sql
SELECT (SELECT SUM(number) FROM warehouse_test.bus_stock)  AS sum_stock,
       (SELECT SUM(number) FROM warehouse_test.bus_goods)  AS sum_goods;
```

## 二、何时需要刷新

| 场景 | 是否刷新 |
|---|---|
| 现场库主数据区间漂移（bus_goods.id 范围变化）导致夹具失效 | 必须 |
| 测试报「夹具失效」precheck 失败 | 必须 |
| 只改业务代码、现场数据没变 | 不需要 |
| 测试库被误写（守卫失效等小概率事件） | 必须 |

## 三、环境变量覆盖

| 变量 | 默认 | 说明 |
|---|---|---|
| `TEST_DB_HOST` | 127.0.0.1 | |
| `TEST_DB_PORT` | 3306 | |
| `TEST_DB_NAME` | **warehouse_test** | 勿设为 warehouse（守卫会 FAIL） |
| `TEST_DB_USER` | root | |
| `TEST_DB_PASSWORD` | **无默认值（v1.8.84 / P2-4）** | 必须显式导出，缺失即启动失败 |

> **v1.8.84 / P2-4**：`TEST_DB_PASSWORD` 去掉默认值（原为 `123456`），与生产
> `application.yml` 的 v1.8.69 / P1-3 处置同源 —— 弱口令默认值随仓库分发，
> 且「忘记设环境变量」会静默连上弱口令实例。本地跑测试前请先导出：

```bash
export TEST_DB_PASSWORD=<本机测试库口令>
```

CI 已在 `.github/workflows/ci.yml` 中显式注入 `TEST_DB_PASSWORD`，无需改动。

## 四、Testcontainers 路径（T1-②，中期，待 Docker 就绪）

本机当前无 Docker，二期目标是 CI 完全离线跑：

1. `pom.xml` 加 `org.testcontainers:mariadb` + `org.testcontainers:junit-jupiter`（test scope）；
2. 新建 `com.sunlee.support.MariaDbContainerSupport`：
   `@Container static MariaDBContainer<?> DB = new MariaDBContainer<>("mariadb:11")`，
   `@DynamicPropertySource` 把 `spring.datasource.druid.url/username/password` 指向容器；
3. 夹具 SQL 固化：把本目录下 `fixtures.sql`（现场库结构 + 最小夹具）挂到
   `/docker-entrypoint-initdb.d/`，让容器启动即建账；
4. `AbstractDbTest` 增加 `@Testcontainers` 变体（或按 CI 环境变量切换）。

届时本 README 第一节的 mysqldump 流程降级为「本地开发想用真实规模数据时的可选项」。
