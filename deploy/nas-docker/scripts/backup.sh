#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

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
BACKUP_KEEP_DAYS="${BACKUP_KEEP_DAYS:-14}"

if docker compose version >/dev/null 2>&1; then
  DC=(docker compose)
elif command -v docker-compose >/dev/null 2>&1; then
  DC=(docker-compose)
else
  echo "错误：未检测到 Docker Compose v2 或 docker-compose 命令。" >&2
  exit 1
fi

mkdir -p backups
STAMP="$(date +%Y%m%d_%H%M%S)"
TMP="backups/.warehouse_${STAMP}.sql.gz.tmp"
OUT="backups/warehouse_${STAMP}.sql.gz"

# 单库逻辑备份，禁止使用 --databases，避免把 CREATE/DROP DATABASE 带入恢复链。
"${DC[@]}" exec -T -e "MYSQL_PWD=${MARIADB_ROOT_PASSWORD}" db \
  mariadb-dump -u root \
    --single-transaction --routines --triggers --events \
    --default-character-set=utf8mb4 \
    "$MARIADB_DATABASE" | gzip -c > "$TMP"

gzip -t "$TMP"
if [ ! -s "$TMP" ]; then
  rm -f "$TMP"
  echo "错误：备份文件为空，已删除临时文件。" >&2
  exit 1
fi
mv "$TMP" "$OUT"

if [[ "$BACKUP_KEEP_DAYS" =~ ^[0-9]+$ ]]; then
  find backups -maxdepth 1 -type f -name 'warehouse_*.sql.gz' -mtime "+$BACKUP_KEEP_DAYS" -delete
fi

echo "备份完成：$ROOT/$OUT"
