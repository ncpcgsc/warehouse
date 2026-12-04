# 备品备件库存管理系统 v1.8.64 — NAS Docker 部署包

本目录面向支持 Docker Compose v2 的 x86_64 / ARM64 NAS。应用为单 jar（内嵌前端），数据库独立运行；无需再部署旧仓库中的 Nginx 前端容器。

## 1. 目录结构

```text
nas-docker/
├── Dockerfile                    # Java 21 运行镜像 + MariaDB 客户端兼容垫片
├── docker-compose.yml            # db + app 双容器编排
├── .env.example                  # 环境变量模板
├── .dockerignore
├── .gitignore
├── SHA256SUMS                    # jar 与初始化 SQL 校验值
├── app/
│   ├── warehouse.jar             # v1.8.64，md5 9bd4cbd250fe23ebd907e39e777109f5
│   └── mariadb/bin/              # Linux 下兼容 Windows 命令名的垫片
├── initdb/
│   ├── 01-warehouse.sql          # 31 表空库初始化（含演示数据，仅限首次初始化）
│   └── 02-init_migrations.sql    # 结构/权限累积迁移，按文件名顺序执行
├── scripts/
│   ├── backup.sh                 # 单库逻辑备份
│   └── restore.sh                # 带前置备份与确认闸门的恢复
├── data/                         # 持久化目录，部署时创建
│   ├── mariadb/                  # 数据库数据目录
│   ├── upload/                   # 商品图片，对应 jar 内 ./upload/
│   ├── backup/                   # 系统内快照/清空前快照
│   ├── import/                   # 全量 Excel 导入文件
│   └── logs/                     # v1.8.64 应用日志（logs/warehouse.log）
└── backups/                      # NAS 侧定时备份输出
```

## 2. 镜像与架构依据

- `mariadb:12.2.2`：与现场文档记录的 MariaDB 12.2.2 对齐。官方镜像文档说明 11.4–12.3 的 Ubuntu 24.04 镜像支持 amd64 / arm64，并说明 `MARIADB_DATABASE`、`MARIADB_USER`、`MARIADB_PASSWORD`、`MARIADB_ROOT_PASSWORD` 及 `/docker-entrypoint-initdb.d` 的行为。来源：Docker Hub 官方 MariaDB 镜像文档 <https://hub.docker.com/_/mariadb>。
- `eclipse-temurin:21-jre-jammy`：Java 21 运行时。标签规则来源：Eclipse Adoptium 官方容器文档 <https://adoptium.net/zh-CN/installation/containers>。
- 不支持 32 位 ARM NAS；不支持不带 Docker Compose v2 的老旧 Container Manager。

## 3. 首次部署（空库/演示数据）

1. 将整个 `nas-docker` 目录复制到 NAS，例如 `/volume1/docker/warehouse`。
2. 在 NAS SSH 中进入该目录：

```bash
cp .env.example .env
chmod +x scripts/*.sh
mkdir -p data/mariadb data/upload data/backup data/import data/logs backups
sha256sum -c SHA256SUMS
```

3. 编辑 `.env`，**必须替换** `MARIADB_PASSWORD` 与 `MARIADB_ROOT_PASSWORD` 两处 `CHANGE_ME` 值；口令建议仅用字母和数字。
4. 启动：

```bash
docker compose up -d --build
docker compose ps
docker compose logs -f app
```

5. 浏览器访问 `http://<NAS_IP>:8081`。全新安装默认账号为 `admin / 123456`，**首次登录后必须修改**。
6. 健康检查：

```bash
docker compose ps                         # db / app 均 healthy
curl -sS -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8081/
```

`initdb/*.sql` 只在 `data/mariadb` 为全新空目录时执行；若数据目录已存在 `mysql` 子目录，初始化脚本与环境变量中的建库/建用户设置会被跳过。此设计可防止重启时重复 `DROP TABLE`。

## 4. 从现有 Windows 现场迁移数据

这是推荐的生产迁移方式，不使用物理复制 `mariadb/data`。

1. 在 Windows 现场启动 MariaDB，导出**单库逻辑备份**：

```bat
D:\Dwarehouse\mariadb\bin\mariadb-dump.exe -u root -p --single-transaction --routines --triggers --events warehouse > warehouse_migration.sql
```

**禁止使用 `--databases`**；恢复脚本会拒绝含 `CREATE DATABASE` / `DROP DATABASE` 的多库导出。

2. 将 `warehouse_migration.sql` 复制到 NAS 的 `backups/` 目录。
3. 先完成第 3 节的首次启动，让容器与初始化结构就绪；然后执行恢复：

```bash
RESTORE_CONFIRM=YES ./scripts/restore.sh backups/warehouse_migration.sql
```

恢复脚本会依次：校验 SQL 类型 → 自动备份当前库 → 暂停 `app` → 导入 → 重启 `app` → 输出表数。导入后请人工核对：

```sql
SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='warehouse';
SELECT FORMAT(SUM(number),4) FROM bus_goods WHERE isdelete=0;
SELECT FORMAT(SUM(number),4) FROM bus_stock;
SELECT COUNT(*) FROM bus_goods WHERE goodsname LIKE '%QA%' OR goodsname LIKE '1999%' OR goodsname LIKE 'QA%';
```

前两项库存汇总必须相等；如存在 QA 探针数据，按项目红线确认是否已冲销/逻辑删除。

## 5. 日常备份与恢复

```bash
./scripts/backup.sh
```

- 输出：`backups/warehouse_YYYYMMDD_HHMMSS.sql.gz`
- 使用单库 `mariadb-dump`，不包含 `CREATE DATABASE`
- 按 `.env` 中 `BACKUP_KEEP_DAYS` 清理旧文件
- 建议用 NAS 任务计划每日执行，并把 `backups/` 同步到外部存储

恢复命令与第 4 节相同，必须设置 `RESTORE_CONFIRM=YES`。

## 6. 升级与回滚

**升级（无 SQL 迁移时）**：

```bash
cp /path/to/new/warehouse.jar app/warehouse.jar
docker compose up -d --build
docker compose logs -f app
```

**回滚**：先执行 `./scripts/backup.sh`，再换回上一版 jar 并 `docker compose up -d --build`。若新版本附带 SQL 迁移，需按发布包中的回滚 SQL 单独执行后再回滚 jar。

## 7. 兼容性与限制

- jar 内 `file.properties` 已为 `filepath=./upload/`；容器将 `/app/upload` 映射到 `data/upload`，商品图片可持久化。
- v1.8.62 的系统内「清空数据 / 导入前快照 / 快照恢复」仍调用 `mariadb-dump.exe` 与 `mariadb.exe`。镜像已安装 `mariadb-client` 并提供同路径 Linux 垫片，自动补充数据库主机名、端口、TCP 协议与字符集。
- 全量 Excel 导入的源码路径固定为 `D:\Dwarehouse\出入库管理系统2026.xlsx`；在 Linux 下等价于 `/app` 中的一个含反斜杠文件名。镜像已建立指向 `/app/import/出入库管理系统2026.xlsx` 的符号链接。使用该功能时，文件名必须完全一致，放在 `data/import/` 下。
- 管理端口 8082 在应用容器内只绑 `127.0.0.1`，NAS 主机不映射；业务端口仅映射 8081，数据库 3306 不对外暴露。
- 容器默认以 root 运行，以适配不同 NAS 的共享目录权限；请勿把 8081 直接暴露到公网，建议置于 NAS 防火墙/VPN/反向代理之后。
- 初始化 SQL 含演示数据。生产环境必须通过第 4 节恢复现场备份，或另行清空演示数据后再录入。
- 本部署包不改源码、不改现场 `D:\Dwarehouse`、不改 Windows 安装包；如后续源码调整了上传路径或备份命令，需同步更新 Dockerfile 中的垫片逻辑。

## 8. 常用命令

```bash
docker compose ps
docker compose logs --tail=200 app
docker compose logs --tail=200 db
docker compose restart app
docker compose down
docker compose up -d --build
```

`docker compose down` 不会删除 `data/` 与 `backups/`；只有删除 `data/mariadb` 内容才会触发下一次全新初始化，该操作会丢失数据库，执行前必须先做逻辑备份并人工确认。
