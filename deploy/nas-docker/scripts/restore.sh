#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

RESTORE_FILE="${1:-}"
if [ -z "$RESTORE_FILE" ]; then
  echo "用法：RESTORE_CONFIRM=YES ./scripts/restore.sh <backup.sql|backup.sql.gz>" >&2
  exit 2
fi
if [ ! -f "$RESTORE_FILE" ]; then
  echo "错误：恢复文件不存在：$RESTORE_FILE" >&2
  exit 1
fi
case "$RESTORE_FILE" in
  *.sql|*.sql.gz) ;;
  *) echo "错误：仅支持 .sql 或 .sql.gz 文件。" >&2; exit 1 ;;
esac
if [ "${RESTORE_CONFIRM:-}" != "YES" ]; then
  echo "危险操作：该命令会用备份覆盖当前 warehouse 库。" >&2
  echo "确认前会自动备份当前库；确认执行请设置 RESTORE_CONFIRM=YES。" >&2
  exit 1
fi
if [ ! -f .env ]; then
  echo "错误：缺少 .env；请先执行 cp .env.example .env 并修改口令。" >&2
  exit 1
fi
set -a
# shellcheck disable=SC1091
. ./.env
set +a

: "${MARIADB_ROOT_PASSWORD:?请在 .env 中设置 MARIADB_ROOT_PASSWORD}"
MARIADB_DATABASE="${MARIADB_DATABASE:-warehouse}"

if docker compose version >/dev/null 2>&1; then
  DC=(docker compose)
elif command -v docker-compose >/dev/null 2>&1; then
  DC=(docker-compose)
else
  echo "错误：未检测到 Docker Compose v2 或 docker-compose 命令。" >&2
  exit 1
fi

# 取样检查：拒绝 --databases 导出的多库 SQL，避免误建/误删数据库。
if [[ "$RESTORE_FILE" == *.gz ]]; then
  gzip -t "$RESTORE_FILE"
  SAMPLE="$(gzip -dc "$RESTORE_FILE" 2>/dev/null | head -c 1048576 || true)"
else
  SAMPLE="$(head -c 1048576 "$RESTORE_FILE" || true)"
fi
if printf '%s' "$SAMPLE" | grep -Eiq '^[[:space:]]*(CREATE|DROP)[[:space:]]+DATABASE'; then
  echo "错误：检测到 CREATE/DROP DATABASE；请使用不带 --databases 的单库备份。" >&2
  exit 1
fi
if ! printf '%s' "$SAMPLE" | grep -Eiq 'DROP TABLE|CREATE TABLE|INSERT INTO'; then
  echo "错误：文件前 1MB 未发现有效建表或插入语句，疑似不是数据库备份。" >&2
  exit 1
fi

echo "恢复前自动备份当前库..."
if ! ./scripts/backup.sh; then
  echo "错误：恢复前备份失败，已中止恢复。" >&2
  exit 1
fi

echo "暂停应用容器，开始导入：$RESTORE_FILE"
"${DC[@]}" stop app >/dev/null
trap '"${DC[@]}" start app >/dev/null 2>&1 || true' EXIT

if [[ "$RESTORE_FILE" == *.gz ]]; then
  gzip -dc "$RESTORE_FILE" | "${DC[@]}" exec -T -e "MYSQL_PWD=${MARIADB_ROOT_PASSWORD}" db \
    mariadb -u root --default-character-set=utf8mb4 "$MARIADB_DATABASE"
else
  "${DC[@]}" exec -T -e "MYSQL_PWD=${MARIADB_ROOT_PASSWORD}" db \
    mariadb -u root --default-character-set=utf8mb4 "$MARIADB_DATABASE" < "$RESTORE_FILE"
fi

TABLE_COUNT="$("${DC[@]}" exec -T -e "MYSQL_PWD=${MARIADB_ROOT_PASSWORD}" db \
  mariadb -u root -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='${MARIADB_DATABASE}';")"

echo "导入完成；当前库表数：$TABLE_COUNT"
echo "请继续核对业务数据、账本恒等式与 QA 探针数据后再开放使用。"
