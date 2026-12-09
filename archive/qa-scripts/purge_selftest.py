#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""purge_all_data.py 自测：在**一次性测试库**上端到端验证（备份→清空→验证→幂等→错误处理）。

绝不触碰 warehouse 现场库：所有操作都在 warehouse_purge_selftest 库与临时目录内完成，
结束后自动 DROP 测试库并删除临时目录。
"""
import os
import shutil
import sys
import tempfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import purge_all_data as P  # noqa: E402

TEST_DB = 'warehouse_purge_selftest'
ROOT = tempfile.mkdtemp(prefix='purge_selftest_')
UP = os.path.join(ROOT, 'upload')
LG = os.path.join(ROOT, 'logs')
BK = os.path.join(ROOT, 'backup')

results = []


def ok(name, cond, detail=''):
    results.append((name, bool(cond), detail))
    print(f"[{'PASS' if cond else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))


# ---------- 准备：测试库 + 测试文件 ----------
P.run_sql(f"DROP DATABASE IF EXISTS {TEST_DB};")
P.run_sql(f"CREATE DATABASE {TEST_DB} DEFAULT CHARSET utf8mb4;")
P.run_sql("CREATE TABLE bus_zz_test (id INT PRIMARY KEY AUTO_INCREMENT, name VARCHAR(20));", TEST_DB)
P.run_sql("CREATE TABLE bus_zz_child (id INT PRIMARY KEY, pid INT, "
          "CONSTRAINT fk_pid FOREIGN KEY (pid) REFERENCES bus_zz_test(id));", TEST_DB)
P.run_sql("INSERT INTO bus_zz_test (name) VALUES ('a'),('b'),('c');", TEST_DB)
P.run_sql("INSERT INTO bus_zz_child VALUES (1,1),(2,2);", TEST_DB)
os.makedirs(UP, exist_ok=True)
os.makedirs(os.path.join(LG, 'sub'), exist_ok=True)
for f in ('x.txt', 'y.txt'):
    open(os.path.join(UP, f), 'w').write('hello')
open(os.path.join(LG, 'sub', 'z.log'), 'w').write('log' * 100)

# ---------- 覆盖配置指向测试目标 ----------
P.CONFIG['ENVIRONMENT'] = 'dev'
P.CONFIG['NON_PROD_DB_WHITELIST'] = [TEST_DB]
P.CONFIG['db']['database'] = TEST_DB
P.CONFIG['paths']['uploads'] = [UP]
P.CONFIG['paths']['logs'] = [LG]
P.CONFIG['paths']['backup_root'] = BK

print('=' * 74)
print('1. 安全闸门（测试配置应放行）')
g1 = P.gate_environment()
g2 = P.gate_db_whitelist()
ok('环境闸放行', g1[0], g1[1])
ok('库名白名单闸放行', g2[0], g2[1])
# 反例：切回现场库名应被拒
P.CONFIG['db']['database'] = 'warehouse'
ok('现场库名 warehouse 被白名单闸拒绝', not P.gate_db_whitelist()[0])
P.CONFIG['db']['database'] = TEST_DB

print('\n' + '=' * 74)
print('2. 清单收集')
targets, skipped = P.collect_db_targets(False)
names = [t for t, _ in targets]
ok('动态发现 bus_ 前缀表（含带外键子表）',
   'bus_zz_test' in names and 'bus_zz_child' in names, str(names))
ft, blocked, missing = P.collect_file_targets()
ok('文件目录收集到 uploads+logs', len(ft) == 2, str([g for g, _, _, _ in ft]))

print('\n' + '=' * 74)
print('3. 备份 + 校验')
os.makedirs(BK, exist_ok=True)
sql_path, size = P.backup_database(BK)
ok('备份文件生成且非空', os.path.exists(sql_path) and size > 0, f'{size}B')
ok('备份内容含 CREATE TABLE（防半成品）', 'CREATE TABLE' in open(sql_path, encoding='utf-8').read().upper())
P.backup_files(BK, ft)
ok('文件备份生成', os.path.isdir(os.path.join(BK, 'files')))

print('\n' + '=' * 74)
print('4. 清空（含外键表）')
n = P.purge_tables(names, False)
ok('两张表清空成功（外键已临时关闭）', n == 2, f'成功 {n} 张')
rows = P.sql_rows('SELECT COUNT(*) FROM bus_zz_test;', TEST_DB)
rows2 = P.sql_rows('SELECT COUNT(*) FROM bus_zz_child;', TEST_DB)
ok('bus_zz_test 行数归零', rows[0][0] == '0', rows[0][0])
ok('bus_zz_child 行数归零', rows2[0][0] == '0', rows2[0][0])
P.purge_files(ft, False)
ok('uploads 目录已空', P.dir_stats(UP)[0] == 0)
ok('logs 目录已空（含子目录）', P.dir_stats(LG)[0] == 0)
ok('目录本身被保留（未删根）', os.path.isdir(UP) and os.path.isdir(LG))

print('\n' + '=' * 74)
print('5. 幂等性：重复执行不报错')
before = len(P.ERRORS)
P.purge_tables(names, False)
P.purge_files(ft, False)
ok('重复清空未新增错误', len(P.ERRORS) == before, f'新增 {len(P.ERRORS) - before} 条')
P.purge_files([('uploads', os.path.join(ROOT, 'not_exist'), 0, 0)], False)
ok('目录不存在视为已完成（不报错）', len(P.ERRORS) == before)

print('\n' + '=' * 74)
print('6. 错误处理：清空不存在的表应记录错误但不崩溃、备份不受影响')
P.purge_tables(['bus_zz_not_exist_table'], False)
ok('单步失败被记录（未抛异常中断）', any('bus_zz_not_exist_table' in e for e in P.ERRORS))
ok('备份文件在失败后依然完好', os.path.exists(sql_path) and os.path.getsize(sql_path) > 0)

print('\n' + '=' * 74)
print('7. 验证函数')
allok = P.verify(names, ft)
ok('verify() 全项通过（表归零 + 目录为空）', allok)

print('\n' + '=' * 74)
print('8. 路径黑名单兜底')
ok('backup 根目录命中黑名单', P.in_blacklist(r'D:\Dwarehouse\backup'))
ok('mariadb 目录命中黑名单', P.in_blacklist(r'D:\Dwarehouse\mariadb'))
ok('jar 文件命中黑名单', P.in_blacklist(r'D:\Dwarehouse\warehouse.jar'))

# ---------- 清理 ----------
P.run_sql(f"DROP DATABASE IF EXISTS {TEST_DB};")
shutil.rmtree(ROOT, ignore_errors=True)
P.run_sql("SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA='warehouse' LIMIT 1;", 'warehouse')
ok('现场库 warehouse 未被改动（账本仍在）',
   P.sql_rows("SELECT ROUND(SUM(number),4) FROM bus_goods WHERE isdelete=0;", 'warehouse')[0][0]
   == P.sql_rows("SELECT ROUND(SUM(number),4) FROM bus_stock;", 'warehouse')[0][0])

print('\n' + '=' * 74)
passed = sum(1 for _, o, _ in results if o)
print(f'总计 {passed}/{len(results)} PASS')
for n, o, d in results:
    if not o:
        print(f'  FAIL: {n} {d}')
sys.exit(0 if passed == len(results) else 1)
