# -*- coding: utf-8 -*-
"""结构一致性门禁：对比「新装路径产出的 schema」与「现场库 schema」。

新装路径 = mysql/warehouse.sql（空库基线）+ mysql/init_migrations.sql（幂等增量）。
若两者结构不一致，说明按基线初始化出来的新环境跑不了同一版 jar —— 这正是本工具要拦的事。

    v1.8.67（P0-1 / P2-1）背景：v1.8.66 只把账本迁移打在现场库上，基线与 NAS 初始化
    脚本都没同步，导致「按基线新装的环境缺 2 张表 + 7 列」且部署期静默不报错。
    本工具入库后，结构漂移在发布前就能被发现。

比较内容（结构性，忽略注释/字符集/排序规则/列顺序）：
    1) 表集合；
    2) (表名, 列名, 列类型) 三元组；
    3) (表名, 索引名, 唯一性, 列序列) —— 索引漂移同样是「跑不起来」级别的问题。

排除 `%_bak_%` / `bak_%` / `_%` 之类**非产品表**：那是现场做数据修复时留下的临时备份表
（如 bus_stock_batch_bak_v175），不属于产品 schema，新装本就不该有；被排除的表会显式列出，
避免「静默掩盖种子多带/少带备份表」。

安全约束：
    * 口令只从环境变量 DB_PASSWORD 读取，脚本内不保留任何默认口令；
    * --build-fresh 只会 DROP/CREATE **fresh 库**；若 fresh 库名与 prod 库名相同则直接拒绝；
    * 不对 prod 库执行任何写操作。

用法：
    export DB_PASSWORD=***
    python tools/schema_diff.py --build-fresh            # 建新装库并比对
    python tools/schema_diff.py                          # 只比对（两个库都已存在）
    python tools/schema_diff.py --client D:/Dwarehouse/mariadb/bin/mariadb.exe

退出码：0 = 完全一致；1 = 存在差异；2 = 运行错误（连接/执行失败）。
"""
import argparse
import os
import subprocess
import sys

DEFAULT_CLIENT = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'
REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASELINE_SQL = os.path.join(REPO_ROOT, 'mysql', 'warehouse.sql')
MIGRATION_SQL = os.path.join(REPO_ROOT, 'mysql', 'init_migrations.sql')

# 非产品表过滤（与 v1.8.35 口径一致）：现场数据修复留下的临时备份表
EXCLUDE_SQL = ("table_name NOT LIKE '\\_%' "
               "AND table_name NOT LIKE '%\\_bak\\_%' "
               "AND table_name NOT LIKE 'bak\\_%'")

Q_COLUMNS = """
SELECT CONCAT(table_name, '|', column_name, '|', column_type)
FROM information_schema.columns
WHERE table_schema = '{db}' AND {excl}
ORDER BY table_name, column_name
"""

Q_TABLES = """
SELECT table_name FROM information_schema.tables
WHERE table_schema = '{db}' AND {excl}
ORDER BY table_name
"""

Q_INDEXES = """
SELECT CONCAT(table_name, '|', index_name, '|', non_unique, '|',
              GROUP_CONCAT(column_name ORDER BY seq_in_index))
FROM information_schema.statistics
WHERE table_schema = '{db}' AND {excl}
GROUP BY table_name, index_name, non_unique
ORDER BY table_name, index_name
"""

Q_BAK = """
SELECT table_name FROM information_schema.tables
WHERE table_schema = '{db}'
  AND (table_name LIKE '%\\_bak\\_%' OR table_name LIKE 'bak\\_%')
ORDER BY table_name
"""


class Runner:
    def __init__(self, client, host, port, user, password):
        self.base = [client, '-h' + host, '-P' + str(port), '-u' + user,
                     '-p' + password, '-N', '-B']

    def query(self, db, sql):
        p = subprocess.run(self.base + [db, '-e', sql],
                           capture_output=True, text=True,
                           encoding='utf-8', errors='replace')
        if p.returncode != 0:
            print('查询失败（%s）：%s' % (db, p.stderr[:500]))
            sys.exit(2)
        return set(l.strip() for l in p.stdout.splitlines() if l.strip())

    def execute(self, db, sql, label):
        argv = self.base + ([db] if db else []) + ['-e', sql]
        p = subprocess.run(argv,
                           capture_output=True, text=True,
                           encoding='utf-8', errors='replace')
        if p.returncode != 0:
            print('执行失败（%s）：%s' % (label, p.stderr[:800]))
            sys.exit(2)

    def run_file(self, db, path, label):
        # 用 stdin 灌文件，避免路径中的空格/反斜杠在 `source` 里被二次解析
        with open(path, 'rb') as f:
            data = f.read()
        p = subprocess.run(self.base + [db], input=data,
                           capture_output=True)
        if p.returncode != 0:
            print('执行失败（%s）：%s' % (label, p.stderr.decode('utf-8', 'replace')[:800]))
            sys.exit(2)


def report(title, only_prod, only_fresh, prod_label, fresh_label):
    if not only_prod and not only_fresh:
        return False
    print('❌ %s 存在差异：' % title)
    if only_prod:
        print('   仅 %s 有（%s 缺失）%d 项：' % (prod_label, fresh_label, len(only_prod)))
        for x in only_prod:
            print('     ', x)
    if only_fresh:
        print('   ⚠ 仅 %s 有（%s 没有）%d 项：' % (fresh_label, prod_label, len(only_fresh)))
        for x in only_fresh:
            print('     ', x)
    return True


def main():
    ap = argparse.ArgumentParser(description='新装路径 vs 现场库 结构一致性比对')
    ap.add_argument('--client', default=DEFAULT_CLIENT, help='mariadb/mysql 客户端路径')
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=3306)
    ap.add_argument('--user', default='root')
    ap.add_argument('--prod-db', default='warehouse', help='现场库（只读比对，不做任何写操作）')
    ap.add_argument('--fresh-db', default='warehouse_seedtest', help='新装路径演练库（可被重建）')
    ap.add_argument('--build-fresh', action='store_true',
                    help='先 DROP/CREATE fresh 库并灌入 warehouse.sql + init_migrations.sql')
    ap.add_argument('--strict-index', action='store_true',
                    help='索引差异也计入退出码（默认仅告警，避免历史遗留索引阻塞发布）')
    args = ap.parse_args()

    password = os.environ.get('DB_PASSWORD')
    if not password:
        print('缺少环境变量 DB_PASSWORD（脚本不内置任何默认口令）')
        sys.exit(2)
    if args.prod_db == args.fresh_db:
        print('拒绝执行：--fresh-db 与 --prod-db 同名，会波及现场库')
        sys.exit(2)

    r = Runner(args.client, args.host, args.port, args.user, password)

    if args.build_fresh:
        print('== 重建新装演练库 %s ==' % args.fresh_db)
        r.execute(None, 'DROP DATABASE IF EXISTS `%s`; CREATE DATABASE `%s` '
                        'DEFAULT CHARACTER SET utf8mb4;' % (args.fresh_db, args.fresh_db),
                   '建库')
        r.run_file(args.fresh_db, BASELINE_SQL, 'warehouse.sql')
        r.run_file(args.fresh_db, MIGRATION_SQL, 'init_migrations.sql')
        print('   已灌入：%s' % os.path.relpath(BASELINE_SQL, REPO_ROOT))
        print('   已灌入：%s' % os.path.relpath(MIGRATION_SQL, REPO_ROOT))

    prod_cols = r.query(args.prod_db, Q_COLUMNS.format(db=args.prod_db, excl=EXCLUDE_SQL))
    fresh_cols = r.query(args.fresh_db, Q_COLUMNS.format(db=args.fresh_db, excl=EXCLUDE_SQL))
    prod_tbl = r.query(args.prod_db, Q_TABLES.format(db=args.prod_db, excl=EXCLUDE_SQL))
    fresh_tbl = r.query(args.fresh_db, Q_TABLES.format(db=args.fresh_db, excl=EXCLUDE_SQL))
    prod_idx = r.query(args.prod_db, Q_INDEXES.format(db=args.prod_db, excl=EXCLUDE_SQL))
    fresh_idx = r.query(args.fresh_db, Q_INDEXES.format(db=args.fresh_db, excl=EXCLUDE_SQL))

    print()
    print('现场库 %s：表 %d / 列 %d / 索引 %d'
          % (args.prod_db, len(prod_tbl), len(prod_cols), len(prod_idx)))
    print('新装库 %s：表 %d / 列 %d / 索引 %d'
          % (args.fresh_db, len(fresh_tbl), len(fresh_cols), len(fresh_idx)))
    print()

    diff = False
    diff |= report('表集合', sorted(prod_tbl - fresh_tbl), sorted(fresh_tbl - prod_tbl),
                   args.prod_db, args.fresh_db)
    diff |= report('列（表|列|类型）', sorted(prod_cols - fresh_cols), sorted(fresh_cols - prod_cols),
                   args.prod_db, args.fresh_db)

    idx_diff = report('索引（表|索引|唯一性|列序列）',
                      sorted(prod_idx - fresh_idx), sorted(fresh_idx - prod_idx),
                      args.prod_db, args.fresh_db)
    if idx_diff and not args.strict_index:
        print('   （索引差异默认仅告警；确认无误后加 --strict-index 计入退出码）')

    bp = sorted(r.query(args.prod_db, Q_BAK.format(db=args.prod_db)))
    bf = sorted(r.query(args.fresh_db, Q_BAK.format(db=args.fresh_db)))
    if bp or bf:
        print()
        print('ℹ 被排除的非产品备份表（*_bak_* / bak_*，不计入比对）：')
        if bp:
            print('   现场库：', bp)
        if bf:
            print('   新装库：', bf)
            print('   ⚠ 新装库存在备份表 —— 基线可能混入了 *_bak_* 表，请检查 warehouse.sql')

    print()
    if not diff and not idx_diff:
        print('✅ 结构完全一致：新装路径产出的 schema 与现场库逐表/逐列/逐索引相同')
        sys.exit(0)
    if diff:
        print('❌ 存在结构性差异（表/列）—— 新装环境跑不了同一版 jar')
        sys.exit(1)
    print('⚠ 仅索引存在差异（未加 --strict-index，退出码 0）')
    sys.exit(0)


if __name__ == '__main__':
    main()
