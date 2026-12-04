#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
==============================================================================
 备品备件库存管理系统 —— 全量数据清空工具（purge_all_data.py）
==============================================================================

【定位】把「项目全部数据」一次性清空的**运维脚本**，不是产品代码，不参与构建。

【默认行为：只读预演】
    不带任何参数 = dry-run，只统计、不写不删。真正清空必须显式加 --execute，
    且要连续通过 5 道闸门（见下方「安全闸门」）。

【清理范围（4 类）】
    1. 数据库表：业务表 bus_*（含归档/历史表）、日志表、系统表（默认排除，见开关）
    2. 上传文件：CONFIG['paths']['uploads']
    3. 日志与临时文件：logs / temp（清空目录内容，保留目录本身）
    4. 本地缓存：cache 目录（本项目未发现独立缓存目录 → 见【假设位置】标注）

【安全闸门（缺一不可，全部在代码里硬编码，不可通过参数绕过）】
    闸门1  环境闸：CONFIG['ENVIRONMENT'] 必须声明为 dev/test/uat，prod/production 直接拒绝
    闸门2  库名白名单：目标库名必须出现在 NON_PROD_DB_WHITELIST，否则拒绝
            —— 现场库 warehouse 默认不在白名单内，即默认拒绝清空在用现场库
    闸门3  应用停机：8081 仍在监听时拒绝（除非 --allow-app-running），避免边跑边清
    闸门4  dry-run 默认：不加 --execute 一律只读
    闸门5  二次确认：交互环境下依次输入「库名」+「随机令牌」，非交互环境直接拒绝

【自动备份】
    执行前先备份，备份成功且校验通过后才允许清库：
      - 数据库：mariadb-dump 单库导出（**刻意不带 --databases / --add-drop-database**，
        避免产物自带 DROP DATABASE；这是本项目 2026-10-08 真实踩过的坑）
      - 文件：目标目录整体拷贝到备份目录
    备份目录绝不参与清理（路径黑名单二次兜底）。

【幂等性】
    - TRUNCATE 对空表是合法操作，重复运行结果一致；
    - 目录不存在/已空 → 视为已完成，不报错；
    - 单表/单目录失败 → 记录错误并继续其余步骤（--fail-fast 可改为遇错即停），
      失败时明确打印「备份完好，位置：xxx」。

【运行方式】
    python purge_all_data.py                        # ① 先跑预演（默认，只读）
    python purge_all_data.py --execute              # ② 确认预演无误后真实执行
    python purge_all_data.py --execute --include-system   # 连带清空 sys_*（会清空账号！）
    python purge_all_data.py --execute --only db    # 只清库 / --only files 只清文件
    python purge_all_data.py --execute --fail-fast  # 单步失败立即中止

【清空后验证步骤】见文末 verify() 输出，或手工执行：
    1) SELECT table_name, table_rows FROM information_schema.TABLES WHERE TABLE_SCHEMA='<库>';
    2) SELECT (SELECT SUM(number) FROM bus_goods) g, (SELECT SUM(number) FROM bus_stock) s;  -- 应均为 0/NULL
    3) 检查 upload/logs 目录为空
    4) 确认备份文件可正常导入还原（最关键的一步，务必抽验）

作者：WMS 测试工程 ｜ 适用：Spring Boot 3.5.5 + MariaDB 12.2 单体部署
"""

import argparse
import os
import random
import shutil
import socket
import string
import subprocess
import sys
import time
from datetime import datetime

# ==============================================================================
# 一、集中配置区（唯一需要修改的地方）
# ==============================================================================

CONFIG = {
    # ---------- 1.1 环境标识（闸门1）----------
    # 【必须确认】现场 D:\Dwarehouse 目前是在用现场环境（含真实账本 37229.9250），
    #             因此默认按 'prod' 处理 → 脚本默认拒绝执行。
    #             仅在「确认目标库是测试/开发库」后，才改为 'dev'/'test'/'uat'。
    'ENVIRONMENT': 'prod',
    'NON_PROD_ENVIRONMENTS': ('dev', 'test', 'uat', 'local', 'sit'),
    # 库名白名单（闸门2）：只有白名单内的库才允许清空
    #  例：先把现场库复制一份成 warehouse_test，再把 'warehouse_test' 加进来
    'NON_PROD_DB_WHITELIST': [],          # ← 默认空：一个库都不放行的保守默认

    # ---------- 1.2 数据源连接 ----------
    'db': {
        'host': '127.0.0.1',
        'port': 3306,
        'user': 'root',
        'password': '123456',
        'database': 'warehouse',
        # MariaDB 客户端路径（mariadb.exe / mariadb-dump.exe 同目录）
        'bin_dir': r'D:\Dwarehouse\mariadb\bin',
        'charset': 'utf8mb4',
    },

    # ---------- 1.3 文件路径 ----------
    'paths': {
        # 上传文件目录（现场实测存在：D:\Dwarehouse\upload）
        'uploads': [r'D:\Dwarehouse\upload'],
        # 日志目录（现场实测存在：D:\Dwarehouse\logs，19 个文件 / 532K）
        'logs': [r'D:\Dwarehouse\logs'],
        # 临时文件目录 —— 【假设位置】当前未发现独立临时目录，若后续新增请在此登记
        'temp': [],
        # 本地缓存目录 —— 【假设位置】本项目为 Spring Boot 单体，未发现磁盘缓存目录；
        #                  若改用 Redis，请在此登记 RDB/AOF 落盘目录，或在缓存层面 flush
        'cache': [],
        # 备份根目录（备份产物写入此处；该目录被黑名单保护，永不被清理）
        'backup_root': r'D:\Dwarehouse\backup',
    },

    # ---------- 1.4 应用探活（闸门3）----------
    'app': {'host': '127.0.0.1', 'port': 8081},

    # ---------- 1.5 清理策略 ----------
    'purge': {
        # 业务表前缀：库中所有以这些前缀开头的表都会被清空（动态发现，新增表自动覆盖）
        'table_prefixes': ['bus_'],
        # 明确的日志表名（不以前缀开头也一并清理）
        'extra_log_tables': ['sys_loginfo', 'loginfo'],
        # 系统/权限/组织/账号表：默认【保留】。清空后无任何账号可登录，
        # 必须重新执行 warehouse.sql 初始化；仅在 --include-system 时清理。
        'system_tables': ['sys_user', 'sys_role', 'sys_permission', 'sys_role_permission',
                          'sys_user_role', 'sys_dept', 'sys_notice'],
        # 无论任何情况都不清理的表（凭证/字典/迁移记录等）
        'never_purge_tables': [],
    },

    # ---------- 1.6 路径黑名单（二次兜底，防误删）----------
    # 命中这些路径的清理目标会被直接拒绝：程序、数据库、备份、脚本、迁移 SQL
    'path_blacklist': [
        r'D:\Dwarehouse\backup',
        r'D:\Dwarehouse\mariadb',
        r'D:\Dwarehouse\jre',
        r'D:\Dwarehouse\mysql',
        r'D:\Dwarehouse\warehouse.jar',
    ],
}

# ==============================================================================
# 二、工具函数
# ==============================================================================

ERRORS = []          # 全局错误收集器
DIGITS = string.digits + string.ascii_uppercase


def log(msg=''):
    print(msg, flush=True)


def section(title):
    log('\n' + '=' * 78)
    log(title)
    log('=' * 78)


def fail(step, exc_or_msg):
    """记录单步失败：打印清晰报错，不中断整体流程（--fail-fast 除外）。"""
    msg = f'[{step}] 失败：{exc_or_msg}'
    ERRORS.append(msg)
    log('  !! ' + msg)


def db_bin(name):
    return os.path.join(CONFIG['db']['bin_dir'], name)


def run_sql(sql_text, database=None, capture=True):
    """执行 SQL；返回 (returncode, stdout, stderr)。密码走命令行（MariaDB 惯用法）。"""
    db = CONFIG['db']
    cmd = [db_bin('mariadb.exe'), '-h', db['host'], '-P', str(db['port']),
           '-u', db['user'], f"-p{db['password']}",
           f"--default-character-set={db['charset']}", '-N', '-B']
    if database:
        cmd += [database]
    cmd += ['-e', sql_text]
    p = subprocess.run(cmd, capture_output=capture, text=True,
                       encoding='utf-8', errors='replace')
    out = (p.stdout or '').strip()
    # MariaDB 在命令行带密码时会往 stderr 打警告，需过滤，避免污染错误判定
    err = '\n'.join(l for l in (p.stderr or '').splitlines()
                    if 'password' not in l.lower() and l.strip())
    return p.returncode, out, err


def sql_rows(sql_text, database=None):
    """执行查询并按行拆成 list[list[str]]。"""
    rc, out, err = run_sql(sql_text, database)
    if rc != 0:
        raise RuntimeError(f'SQL 执行失败(rc={rc}): {err}\n{sql_text[:200]}')
    return [l.split('\t') for l in out.splitlines() if l.strip()]


def port_open(host, port, timeout=1.0):
    """探活：应用是否仍在监听（清空前应先停应用）。"""
    s = socket.socket()
    s.settimeout(timeout)
    try:
        return s.connect_ex((host, port)) == 0
    finally:
        s.close()


def dir_stats(path):
    """统计目录内文件数与总字节；不存在返回 (0, 0)。"""
    if not os.path.isdir(path):
        return 0, 0
    n = size = 0
    for root, _, files in os.walk(path):
        for f in files:
            try:
                fp = os.path.join(root, f)
                n += 1
                size += os.path.getsize(fp)
            except OSError:
                pass
    return n, size


def human(n):
    for unit in ('B', 'K', 'M', 'G'):
        if n < 1024 or unit == 'G':
            return f'{n:.0f}{unit}' if unit == 'B' else f'{n:.1f}{unit}'
        n /= 1024
    return f'{n:.1f}G'


def in_blacklist(path):
    """路径黑名单判定：目标路径本身或被黑名单路径包含 → True。"""
    p = os.path.normcase(os.path.abspath(path))
    for b in CONFIG['path_blacklist']:
        b = os.path.normcase(os.path.abspath(b))
        if p == b or p.startswith(b + os.sep) or b.startswith(p + os.sep):
            return True
    return False


# ==============================================================================
# 三、清理清单（第 1 项要求：先明确范围并列出待清理清单）
# ==============================================================================

def collect_db_targets(include_system):
    """动态发现待清空的数据库表，返回 [(表名, 行数)]。"""
    db = CONFIG['db']
    dbname = db['database']
    prefixes = tuple(CONFIG['purge']['table_prefixes'])
    extra_logs = set(CONFIG['purge']['extra_log_tables'])
    system_tables = set(CONFIG['purge']['system_tables'])
    never = set(CONFIG['purge']['never_purge_tables'])

    all_tables = [r[0] for r in sql_rows(
        f"SELECT table_name FROM information_schema.TABLES "
        f"WHERE TABLE_SCHEMA='{dbname}' AND TABLE_TYPE='BASE TABLE' ORDER BY table_name;")]

    targets, skipped = [], []
    for t in all_tables:
        if t in never:
            skipped.append(t)
            continue
        if t.startswith(prefixes) or t in extra_logs:
            targets.append(t)
        elif t in system_tables:
            # 系统表默认跳过；--include-system 时纳入
            (targets if include_system else skipped).append(t)
        else:
            skipped.append(t)
    # 行数（information_schema 的近似值即可，用于预演展示）
    counts = {}
    for r in sql_rows(f"SELECT table_name, table_rows FROM information_schema.TABLES "
                      f"WHERE TABLE_SCHEMA='{dbname}';"):
        counts[r[0]] = int(r[1]) if r[1].isdigit() else 0
    return [(t, counts.get(t, 0)) for t in targets], skipped


def collect_file_targets():
    """汇总待清理的目录（uploads/logs/temp/cache），已过滤黑名单与不存在项。"""
    p = CONFIG['paths']
    groups = {'uploads': p['uploads'], 'logs': p['logs'],
              'temp': p['temp'], 'cache': p['cache']}
    result, blocked, missing = [], [], []
    for group, dirs in groups.items():
        for d in dirs:
            if in_blacklist(d):
                blocked.append((group, d))
                continue
            if not os.path.isdir(d):
                missing.append((group, d))
                continue
            n, size = dir_stats(d)
            result.append((group, d, n, size))
    return result, blocked, missing


# ==============================================================================
# 四、安全闸门
# ==============================================================================

def gate_environment():
    env = str(CONFIG['ENVIRONMENT']).strip().lower()
    if env in ('prod', 'production', 'online', '正式', ''):
        return (False, f"ENVIRONMENT='{CONFIG['ENVIRONMENT']}' 判定为生产环境，禁止清空。"
                       "请确认目标库确为开发/测试库后，把 CONFIG['ENVIRONMENT'] 改为 dev/test/uat。")
    if env not in CONFIG['NON_PROD_ENVIRONMENTS']:
        return (False, f"ENVIRONMENT='{CONFIG['ENVIRONMENT']}' 不在允许列表 "
                       f"{CONFIG['NON_PROD_ENVIRONMENTS']} 内，拒绝执行。")
    return True, f'环境={env}（非生产）'


def gate_db_whitelist():
    dbname = CONFIG['db']['database']
    if dbname not in CONFIG['NON_PROD_DB_WHITELIST']:
        return (False, f"目标库 '{dbname}' 未列入 NON_PROD_DB_WHITELIST（当前白名单："
                       f"{CONFIG['NON_PROD_DB_WHITELIST'] or '空'}）。"
                       "请先把库复制成 *_test/_dev 并加入白名单，再执行清空。")
    return True, f"库名 '{dbname}' 在白名单内"


def gate_app_stopped(allow_running):
    app = CONFIG['app']
    if port_open(app['host'], app['port']):
        if allow_running:
            return True, f'{app["host"]}:{app["port"]} 仍在监听（已用 --allow-app-running 放行）'
        return (False, f"应用仍在 {app['host']}:{app['port']} 监听。请先停应用（stop.bat）再清空，"
                       "否则运行中写入会与清空操作冲突；确需在线清空请加 --allow-app-running。")
    return True, f'{app["host"]}:{app["port"]} 未监听（应用已停）'


def gate_interactive_confirm(dbname, dry_run):
    """二次确认：① 输入库名 ② 输入随机令牌。非交互环境直接拒绝。"""
    if dry_run:
        return True, '预演模式免确认'
    if not sys.stdin or not sys.stdin.isatty():
        return (False, '非交互环境无法完成二次确认，拒绝执行（防脚本化误触发）。')
    token = ''.join(random.choice(DIGITS) for _ in range(6))
    log('\n' + '!' * 78)
    log('  危险操作二次确认')
    log(f'  即将清空库：{dbname}（环境={CONFIG["ENVIRONMENT"]}）')
    log('!' * 78)
    a = input(f'  ① 请输入库名 "{dbname}" 以确认：').strip()
    if a != dbname:
        return False, f'库名输入不匹配（输入="{a}"），已取消。'
    b = input(f'  ② 请输入本次随机令牌 "{token}" 以最终确认：').strip()
    if b != token:
        return False, '令牌不匹配，已取消。'
    return True, '二次确认通过'


# ==============================================================================
# 五、备份（先备份、后清理；备份校验不过就不清）
# ==============================================================================

def backup_database(dest_dir):
    """导出单库 SQL。刻意不带 --databases/--add-drop-database（见文件头说明）。"""
    db = CONFIG['db']
    out_sql = os.path.join(dest_dir, f'{db["database"]}_full.sql')
    cmd = [db_bin('mariadb-dump.exe'), '-h', db['host'], '-P', str(db['port']),
           '-u', db['user'], f"-p{db['password']}",
           f"--default-character-set={db['charset']}",
           '--single-transaction', '--routines', '--events', '--hex-blob',
           db['database']]
    with open(out_sql, 'w', encoding='utf-8') as f:
        p = subprocess.run(cmd, stdout=f, stderr=subprocess.PIPE, text=True,
                           encoding='utf-8', errors='replace')
    err = '\n'.join(l for l in (p.stderr or '').splitlines() if 'password' not in l.lower())
    if p.returncode != 0:
        raise RuntimeError(f'mariadb-dump 失败(rc={p.returncode}): {err[:300]}')

    # 备份校验：非空 + 含 CREATE TABLE，避免产出静默半成品（项目曾踩过的坑）
    size = os.path.getsize(out_sql)
    if size == 0:
        raise RuntimeError('备份文件为空，疑似导出失败')
    with open(out_sql, encoding='utf-8', errors='replace') as f:
        head = f.read(200000)
    if 'CREATE TABLE' not in head.upper():
        raise RuntimeError('备份文件未发现 CREATE TABLE，疑似半成品，拒绝继续清空')
    return out_sql, size


def backup_files(dest_dir, file_targets):
    """把待清理目录整体拷贝到备份目录（保留目录结构）。"""
    copied = []
    for group, d, _, _ in file_targets:
        dest = os.path.join(dest_dir, 'files', group, os.path.basename(d.rstrip('\\/')))
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        shutil.copytree(d, dest, dirs_exist_ok=True)
        copied.append(dest)
    return copied


# ==============================================================================
# 六、清空动作（幂等）
# ==============================================================================

def purge_one_table(table, dbname):
    """清空单张表，返回实际采用的方式（TRUNCATE / DELETE 兜底）。

    【关键坑位】run_sql 每次调用都会新建一次连接（新会话），会话级变量
    FOREIGN_KEY_CHECKS **不会跨调用保留**。因此必须与 TRUNCATE 写在同一次调用里：
    分两次调用时，被外键引用的表会报 ERROR 1701
    （Cannot truncate a table referenced in a foreign key constraint）——自测实测确认。
    """
    # 首选 TRUNCATE：速度快、重置 AUTO_INCREMENT。
    # 实测（fk_probe 实验）：同会话 SET FOREIGN_KEY_CHECKS=0 下，即使该表被外键引用也能截断成功。
    rc, _, err = run_sql(f'SET FOREIGN_KEY_CHECKS=0; TRUNCATE TABLE `{table}`;', dbname)
    if rc == 0:
        return 'TRUNCATE'
    # 兜底：分区表 / 特殊存储引擎等边界下 TRUNCATE 可能失败 → 退化为 DELETE。
    # 注意：该分支在自测中【未被触发】（FK_CHECKS=0 已能覆盖外键场景），属防御性保留。
    rc2, _, err2 = run_sql(f'SET FOREIGN_KEY_CHECKS=0; DELETE FROM `{table}`;', dbname)
    if rc2 != 0:
        raise RuntimeError(f'TRUNCATE 失败：{err.strip()[:150]}；'
                           f'DELETE 兜底亦失败：{err2.strip()[:150]}')
    # DELETE 不重置自增，尽力复位（失败不影响"已清空"这一结果）
    run_sql(f'ALTER TABLE `{table}` AUTO_INCREMENT=1;', dbname)
    return 'DELETE(兜底)'


def purge_tables(tables, fail_fast):
    """逐表清空。空表同样合法 → 幂等；单表失败记录后继续（除非 fail_fast）。"""
    dbname = CONFIG['db']['database']
    ok = 0
    for t in tables:
        try:
            way = purge_one_table(t, dbname)
            ok += 1
            log(f'  · 已清空表 {t}（{way}）')
        except Exception as e:
            fail(f'清空表 {t}', e)
            if fail_fast:
                return ok
    return ok


def purge_files(file_targets, fail_fast):
    """清空目录内容（保留目录本身）。目录不存在/已空 → 视为完成，不报错（幂等）。"""
    cleaned = 0
    for group, d, _, _ in file_targets:
        try:
            if not os.path.isdir(d):
                log(f'  · {group} {d} 不存在，跳过（幂等）')
                continue
            removed = 0
            for entry in os.listdir(d):
                p = os.path.join(d, entry)
                if in_blacklist(p):     # 黑名单二次兜底
                    fail(f'跳过黑名单路径 {p}', '命中 path_blacklist')
                    continue
                try:
                    if os.path.isdir(p) and not os.path.islink(p):
                        shutil.rmtree(p)
                    else:
                        os.remove(p)
                    removed += 1
                except Exception as e:
                    fail(f'删除 {p}', e)
                    if fail_fast:
                        return cleaned
            cleaned += 1
            log(f'  · 已清空目录 {d}（移除 {removed} 项）')
        except Exception as e:
            fail(f'清空目录 {d}', e)
            if fail_fast:
                return cleaned
    return cleaned


# ==============================================================================
# 七、清空后验证
# ==============================================================================

def verify(db_tables, file_targets):
    """验证：表行数归零、账本恒等式归零、目录为空。返回是否全部通过。"""
    dbname = CONFIG['db']['database']
    all_ok = True

    log('  [DB] 表行数复查')
    remain = []
    try:
        rows = sql_rows(f"SELECT table_name, table_rows FROM information_schema.TABLES "
                        f"WHERE TABLE_SCHEMA='{dbname}';")
        counts = {r[0]: (int(r[1]) if r[1].isdigit() else 0) for r in rows}
        for t in db_tables:
            c = counts.get(t, 0)
            if c != 0:
                remain.append((t, c))
                all_ok = False
    except Exception as e:
        fail('复查表行数', e)
        all_ok = False
    log(f'        未归零表：{remain if remain else "无"}')

    log('  [DB] 账本恒等式 Σbus_goods == Σbus_stock（清空后应均无行/为 0）')
    try:
        # 先确认这两张表存在——目标库可能不含业务表（如只清了部分库），
        # 直接查会因 ERROR 1146 误报失败（自测实测发现）。
        exist = [r[0] for r in sql_rows(
            f"SELECT table_name FROM information_schema.TABLES WHERE TABLE_SCHEMA='{dbname}' "
            f"AND table_name IN ('bus_goods','bus_stock');")]
        if {'bus_goods', 'bus_stock'}.issubset(set(exist)):
            r = sql_rows(f"SELECT IFNULL((SELECT SUM(number) FROM bus_goods),0), "
                         f"IFNULL((SELECT SUM(number) FROM bus_stock),0);", dbname)
            g, s = r[0][0], r[0][1]
            ok = (g in ('0', '0.0000', 'NULL')) and (s in ('0', '0.0000', 'NULL'))
            log(f'        Σgoods={g}  Σstock={s} → {"OK" if ok else "非空，请复查"}')
            all_ok = all_ok and ok
        else:
            log('        目标库无 bus_goods/bus_stock，跳过该项（不影响结论）')
    except Exception as e:
        fail('复查恒等式', e)
        all_ok = False

    log('  [FS] 目录残留复查')
    for group, d, _, _ in file_targets:
        n, size = dir_stats(d)
        flag = 'OK' if n == 0 else f'残留 {n} 个文件'
        if n != 0:
            all_ok = False
        log(f'        {group:<8} {d} → {flag}')
    return all_ok


# ==============================================================================
# 八、主流程
# ==============================================================================

def main():
    ap = argparse.ArgumentParser(description='WMS 全量数据清空工具（默认只读预演）')
    ap.add_argument('--execute', action='store_true',
                    help='真正执行清空；不加则为 dry-run 预演（只读）')
    ap.add_argument('--include-system', action='store_true',
                    help='连带清空 sys_* 账号/权限/角色表（清空后将无法登录！）')
    ap.add_argument('--only', choices=['db', 'files'], help='只清数据库或只清文件')
    ap.add_argument('--fail-fast', action='store_true', help='单步失败立即中止')
    ap.add_argument('--allow-app-running', action='store_true', help='允许应用在线时清空')
    args = ap.parse_args()

    dry_run = not args.execute
    db = CONFIG['db']
    dbname = db['database']
    started = datetime.now()

    section(f'WMS 全量数据清空工具 · {"DRY-RUN 预演（只读）" if dry_run else "真实执行"} · {started:%Y-%m-%d %H:%M:%S}')

    # ---------- 步骤 1：连通性 ----------
    log('\n[1/7] 数据源连通性检查')
    try:
        rc, out, err = run_sql('SELECT VERSION();')
        if rc != 0:
            raise RuntimeError(err[:200])
        log(f'  · 已连接 {db["host"]}:{db["port"]}  库={dbname}  MariaDB {out}')
    except Exception as e:
        log(f'  !! 无法连接数据库：{e}')
        return 2

    # ---------- 步骤 2：生成清理清单 ----------
    log('\n[2/7] 生成待清理清单')
    try:
        db_targets, skipped_tables = collect_db_targets(args.include_system)
        file_targets, blocked, missing = collect_file_targets()
    except Exception as e:
        log(f'  !! 生成清单失败：{e}')
        return 2

    log(f'  · 数据库表 {len(db_targets)} 张：')
    total_rows = 0
    for t, c in db_targets:
        total_rows += c
        log(f'      - {t:<32} ≈{c} 行')
    log(f'      合计约 {total_rows} 行')
    if skipped_tables:
        log(f'  · 保留不清的表 {len(skipped_tables)} 张：{", ".join(skipped_tables)}')
    if args.include_system:
        log('  !! 已开启 --include-system：账号/角色/权限表将被清空，之后无法登录，'
            '需重新执行 warehouse.sql 初始化')

    log(f'  · 文件目录 {len(file_targets)} 个：')
    for group, d, n, size in file_targets:
        log(f'      - [{group}] {d}  {n} 个文件 / {human(size)}')
    for group, d in blocked:
        log(f'      - [{group}] {d}  ← 命中路径黑名单，已拒绝纳入')
    for group, d in missing:
        log(f'      - [{group}] {d}  ← 目录不存在，跳过（幂等）')
    # 缓存/临时目录为空时的显式提示（【假设位置】说明）
    if not CONFIG['paths']['temp']:
        log('  · temp 目录未配置【假设位置】：本项目暂未发现独立临时目录，如需清理请登记到 CONFIG')
    if not CONFIG['paths']['cache']:
        log('  · cache 目录未配置【假设位置】：本项目为 Spring Boot 单体、无磁盘缓存目录；'
            '若改用 Redis 请在缓存层 flush 或登记 RDB/AOF 落盘目录')

    # ---------- 步骤 3：安全闸门 ----------
    log('\n[3/7] 安全闸门检查')
    gates = [('环境闸（非生产）', gate_environment()),
             ('库名白名单闸', gate_db_whitelist()),
             ('应用停机闸', gate_app_stopped(args.allow_app_running))]
    gate_ok = True
    for name, (ok, msg) in gates:
        log(f'  · {name}：{"PASS" if ok else "BLOCK"} — {msg}')
        gate_ok = gate_ok and ok
    if not gate_ok:
        if dry_run:
            log('\n  >> 当前配置下若加 --execute 会被上述闸门拒绝；'
                '预演继续（只读），请按提示调整配置后再真实执行。')
        else:
            log('\n  !! 安全闸门未通过，终止执行（未做任何修改）。')
            return 3

    if dry_run:
        section('DRY-RUN 结束：以上为将要执行的操作，未做任何写入/删除。')
        log('确认无误后执行：python purge_all_data.py --execute'
            + (' --include-system' if args.include_system else ''))
        return 0

    # ---------- 步骤 4：二次确认 ----------
    log('\n[4/7] 二次确认')
    ok, msg = gate_interactive_confirm(dbname, dry_run)
    log(f'  · {msg}')
    if not ok:
        return 4

    # ---------- 步骤 5：备份 ----------
    stamp = started.strftime('%Y%m%d_%H%M%S')
    backup_dir = os.path.join(CONFIG['paths']['backup_root'], f'purge_{dbname}_{stamp}')
    log('\n[5/7] 自动备份')
    try:
        os.makedirs(backup_dir, exist_ok=True)
        if args.only in (None, 'db'):
            sql_path, sql_size = backup_database(backup_dir)
            log(f'  · 数据库备份：{sql_path}（{human(sql_size)}，含 CREATE TABLE 校验通过）')
        if args.only in (None, 'files') and file_targets:
            for dest in backup_files(backup_dir, file_targets):
                log(f'  · 文件备份：{dest}')
        log(f'  · 备份根目录：{backup_dir}  ← 该目录被黑名单保护，清理过程不会触碰')
    except Exception as e:
        # 备份失败 = 绝不清理
        log(f'\n  !! 备份失败，已终止，**未清理任何数据**：{e}')
        return 5

    # ---------- 步骤 6：执行清空 ----------
    log('\n[6/7] 执行清空')
    try:
        if args.only in (None, 'db'):
            purge_tables([t for t, _ in db_targets], args.fail_fast)
        if args.only in (None, 'files'):
            purge_files(file_targets, args.fail_fast)
    except Exception as e:
        fail('清空主流程', e)
    if ERRORS:
        log(f'\n  !! 有 {len(ERRORS)} 个步骤失败，备份完好于：{backup_dir}')

    # ---------- 步骤 7：验证 ----------
    log('\n[7/7] 清空后验证')
    try:
        all_ok = verify([t for t, _ in db_targets], file_targets)
    except Exception as e:
        fail('验证流程', e)
        all_ok = False

    section('执行结果')
    log(f'  耗时：{(datetime.now() - started).total_seconds():.1f}s')
    log(f'  备份位置：{backup_dir}')
    log(f'  失败步骤：{len(ERRORS)}')
    for m in ERRORS:
        log('    - ' + m)
    log(f'  验证结论：{"全部通过" if all_ok and not ERRORS else "存在异常，请按上方清单复查"}')
    log('\n  还原方法（抽验备份可用性，务必验证）：')
    log(f'    mariadb -h{db["host"]} -u{db["user"]} -p*** {dbname} < "{os.path.join(backup_dir, dbname + "_full.sql")}"')
    return 0 if (all_ok and not ERRORS) else 1


if __name__ == '__main__':
    sys.exit(main())
