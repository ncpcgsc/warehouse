#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""v1.8.18 现场部署 + 功能验证 + P0 回归（单一后台任务闭环）。

相对 v1.8.17：
  - 恢复备品备件管理/供应商管理工具栏「添加」按钮（v1.8.15 误删还原：按钮+handleAdd+provider Plus import），
    「添加」删除范围收敛为入库管理/出库管理 2 页；后端仅 pom 1.8.17 -> 1.8.18，无 schema/权限/菜单变更。
流程：
  1. 备份 D:\Dwarehouse\warehouse.jar
  2. 替换为 target/warehouse-1.8.18.jar
  3. MariaDB 已在运行则复用，否则启动
  4. 启动应用（8081，占用预检 + 登录就绪探测）
  5. 运行 qa_v1810_outbound_batch.py（功能回归 26 断言）
  6. 运行 qa_p0_wms.py（P0 回归 40 断言）
  7. 停应用（MariaDB 保持运行供弹窗实测）
  8. 写日志到 D:\Dwarehouse\run_v1818_verify.log
"""
import os
import shutil
import socket
import subprocess
import sys
import time
import zipfile

ROOT = r'C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse'
DW = r'D:/Dwarehouse'
JAR_SRC = os.path.join(ROOT, 'warehouse-back/target/warehouse-1.8.18.jar')
JAR_DST = os.path.join(DW, 'warehouse.jar')
QA_FEATURE = os.path.join(ROOT, 'qa_v1810_outbound_batch.py')
QA_P0 = os.path.join(ROOT, 'qa_p0_wms.py')
LOG = os.path.join(DW, 'run_v1818_verify.log')

MARIADB_BIN = os.path.join(DW, 'mariadb/bin/mariadbd.exe')
MARIADB_CLI = os.path.join(DW, 'mariadb/bin/mariadb.exe')
MARIADB_MYINI = os.path.join(DW, 'mariadb/my.ini')
JRE_BIN = os.path.join(DW, 'jre/bin/java.exe')

PROCS = []


def log(msg):
    line = f'[{time.strftime("%Y-%m-%d %H:%M:%S")}] {msg}'
    print(line)
    with open(LOG, 'a', encoding='utf-8') as f:
        f.write(line + '\n')


def port_listening(port):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=1):
            return True
    except Exception:
        return False


def wait_port(port, timeout=120):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if port_listening(port):
            return True
        time.sleep(0.5)
    return False


def stop_proc(p, name):
    if p is None:
        return
    try:
        p.terminate()
        p.wait(timeout=10)
        log(f'{name} 已终止（PID {p.pid}）')
    except Exception as e:
        log(f'{name} 终止超时/失败: {e}，尝试 kill')
        try:
            p.kill()
        except Exception:
            pass


def read_jar_version(path):
    with zipfile.ZipFile(path) as zf:
        for n in zf.namelist():
            if n.endswith('pom.properties'):
                text = zf.read(n).decode('utf-8', 'ignore')
                for line in text.splitlines():
                    if line.startswith('version='):
                        return line.split('=', 1)[1].strip()
    return None


def run_qa(path, timeout):
    qa_env = os.environ.copy()
    qa_env.pop('SERVER__PORT', None)
    qa_env['PYTHONUNBUFFERED'] = '1'
    qa = subprocess.run(
        [sys.executable, '-u', path],
        cwd=ROOT, env=qa_env,
        capture_output=True, text=True, encoding='utf-8', errors='replace',
        timeout=timeout
    )
    log(f'--- {os.path.basename(path)} stdout ---')
    for line in qa.stdout.splitlines():
        log(line)
    if qa.stderr:
        log(f'--- {os.path.basename(path)} stderr ---')
        for line in qa.stderr.splitlines():
            log(line)
    log(f'{os.path.basename(path)} 退出码: {qa.returncode}')
    return qa.returncode


def main():
    for k in ('http_proxy', 'https_proxy', 'HTTP_PROXY', 'HTTPS_PROXY',
              'all_proxy', 'ALL_PROXY'):
        os.environ.pop(k, None)
    os.environ['NO_PROXY'] = '*'
    os.environ['no_proxy'] = '*'
    if os.path.exists(LOG):
        os.remove(LOG)
    log('=== v1.8.18 现场部署 + 功能验证 + P0 回归（恢复备品备件/供应商「添加」按钮，删除范围收敛为入库/出库 2 页）开始 ===')

    if not os.path.exists(JAR_SRC):
        log(f'ERROR: 构建产物不存在 {JAR_SRC}')
        sys.exit(1)

    # 1. 备份旧 jar
    backup_dir = os.path.join(DW, 'backup')
    os.makedirs(backup_dir, exist_ok=True)
    old_ver = read_jar_version(JAR_DST) or 'unknown'
    backup_path = os.path.join(backup_dir, f'warehouse.jar.v{old_ver}.bak')
    if not os.path.exists(backup_path):
        shutil.copy2(JAR_DST, backup_path)
        log(f'已备份旧 jar: {backup_path} (原版本 {old_ver})')

    # 2. 替换 jar
    shutil.copy2(JAR_SRC, JAR_DST)
    log(f'已替换 jar: {JAR_DST} ({os.path.getsize(JAR_DST)} bytes)')
    ver = read_jar_version(JAR_DST)
    log(f'现场 jar 版本: {ver}')
    if ver != '1.8.18':
        log('ERROR: jar 版本不是 1.8.18，停止部署')
        sys.exit(1)

    # 3. MariaDB（已运行则复用）
    db_proc = None
    if port_listening(3306):
        log('MariaDB 3306 已在运行，复用现有实例')
    else:
        log('启动 MariaDB...')
        db_env = os.environ.copy()
        db_env.pop('SERVER__PORT', None)
        db_proc = subprocess.Popen(
            [MARIADB_BIN, f'--defaults-file={MARIADB_MYINI}'],
            cwd=DW, env=db_env,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            creationflags=subprocess.CREATE_NEW_PROCESS_GROUP
        )
        PROCS.append(('MariaDB', db_proc))
        if not wait_port(3306, timeout=60):
            log('ERROR: MariaDB 3306 未就绪')
            return 1
        log('MariaDB 3306 已就绪')

    # batchno 列前置自检（v1.8.10/v1.8.9 迁移应已生效，期望 2）
    col = subprocess.run(
        [MARIADB_CLI, '-h127.0.0.1', '-P3306', '-uroot', '-p123456', 'warehouse', '-N', '-B', '-e',
         "SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() "
         "AND (TABLE_NAME='bus_sales' OR TABLE_NAME='bus_inport') AND COLUMN_NAME='batchno'"],
        capture_output=True, text=True)
    log(f'batchno 列前置自检（期望 2）: {col.stdout.strip()}')

    # 4. 启动应用（8081 占用预检）
    if port_listening(8081):
        log('ERROR: 端口 8081 已被占用（残留进程），请先清理后重试')
        stop_proc(db_proc, 'MariaDB')
        return 1
    log('启动 warehouse 应用...')
    app_env = os.environ.copy()
    app_env.pop('SERVER__PORT', None)
    app_log = open(os.path.join(DW, 'app_v1818_verify.log'), 'a', encoding='utf-8')
    app_proc = subprocess.Popen(
        [JRE_BIN, '-Xms128m', '-Xmx1g', '-XX:+UseG1GC', '-XX:MaxGCPauseMillis=200',
         '-jar', 'warehouse.jar', '--server.port=8081', '--spring.devtools.restart.enabled=false'],
        cwd=DW, env=app_env,
        stdout=app_log, stderr=subprocess.STDOUT,
        creationflags=subprocess.CREATE_NEW_PROCESS_GROUP
    )
    PROCS.append(('warehouse', app_proc))
    if not wait_port(8081, timeout=120):
        log('ERROR: 应用 8081 未就绪')
        return 1
    log('应用 8081 已就绪')
    time.sleep(20)
    # 就绪探测：admin 登录确认"本实例 + DB 可用"
    import json
    import http.cookiejar
    import urllib.parse
    import urllib.request
    probe_ok = False
    for attempt in range(5):
        try:
            cj = http.cookiejar.CookieJar()
            op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
            req = urllib.request.Request('http://127.0.0.1:8081/login/login',
                                         data=urllib.parse.urlencode({'loginname': 'admin', 'pwd': '123456'}).encode(),
                                         method='POST')
            req.add_header('Content-Type', 'application/x-www-form-urlencoded')
            with op.open(req, timeout=30) as r:
                body = json.loads(r.read().decode('utf-8', 'replace'))
            if body.get('code') == 200:
                probe_ok = True
                break
            log(f'就绪探测第 {attempt + 1} 次未过: {body}')
        except Exception as e:
            log(f'就绪探测第 {attempt + 1} 次异常: {e!r}')
        time.sleep(10)
    if not probe_ok:
        log('ERROR: 应用就绪探测失败（登录不可用），停止验证')
        stop_proc(app_proc, 'warehouse')
        return 1
    log('就绪探测通过（admin 登录 OK）')

    # 5. 功能验证 + 6. P0 回归
    rc_feature = run_qa(QA_FEATURE, 600)
    rc_p0 = run_qa(QA_P0, 600)

    # 7. 停应用（MariaDB 留给弹窗实测用）
    stop_proc(app_proc, 'warehouse')

    log(f'=== 结果: qa_v1810 退出码 {rc_feature} | qa_p0 退出码 {rc_p0} ===')
    return 0 if (rc_feature == 0 and rc_p0 == 0) else 1


if __name__ == '__main__':
    sys.exit(main())
