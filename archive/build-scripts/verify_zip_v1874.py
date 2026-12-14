#!/usr/bin/env python3
"""v1.8.74 安装包独立二次校验（与 package_v1874.py 的闸门相互独立，避免探针自指）。

只读校验：清单完整性、jar md5、口令不分发、脚本编码、jar 内关键类与前端版本串。
"""
import hashlib
import io
import os
import re
import sys
import zipfile

ROOT = r'C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse'
ZIP = os.path.join(ROOT, 'warehouse-v1.8.74-install.zip')
JAR = os.path.join(ROOT, 'warehouse-back/target/warehouse-1.8.74.jar')

problems = []
if not os.path.isfile(ZIP):
    raise SystemExit('[ABORT] 安装包不存在: ' + ZIP)

with zipfile.ZipFile(ZIP) as z:
    names = z.namelist()
    for must in ('jre/bin/java.exe', 'mariadb/bin/mariadbd.exe', 'warehouse.jar',
                 'warehouse.sql', 'application.yml', 'mysql/init_migrations.sql',
                 '安装说明.md', 'start.bat', 'setup.bat'):
        if must not in names:
            problems.append('包内缺少 ' + must)
    if any(n.startswith('mariadb/data/') for n in names):
        problems.append('包内含 mariadb/data')
    if any(n == 'db.password' or n.endswith('/db.password') for n in names):
        problems.append('包内含 db.password（口令不得分发）')
    if len(names) < 300:
        problems.append(f'条目数异常偏少: {len(names)}')

    jar_bytes = z.read('warehouse.jar')
    if hashlib.md5(jar_bytes).hexdigest() != hashlib.md5(open(JAR, 'rb').read()).hexdigest():
        problems.append('包内 warehouse.jar 与构建产物 md5 不一致')

    doc = z.read('安装说明.md').decode('utf-8', 'ignore')
    if 'v1.8.74' not in doc.splitlines()[0] or '第五轮代码评审整改' not in doc:
        problems.append('包内安装说明不是 v1.8.74 版')

    # 6 个交付脚本：GBK + CRLF + 无硬编码口令 + 读 db.password
    for bat in ('start.bat', 'setup.bat', 'backup.bat', 'backup-on-exit.bat',
                'update.bat', 'stop.bat'):
        b = z.read(bat)
        try:
            t = b.decode('gbk')
        except UnicodeDecodeError:
            problems.append(f'{bat} 非 GBK 编码')
            continue
        if b'\r\n' not in b or b.count(b'\n') != b.count(b'\r\n'):
            problems.append(f'{bat} 非纯 CRLF')
        code = '\n'.join(l for l in t.split('\r\n')
                         if l.strip() and not l.strip().lower().startswith('rem ')
                         and l.strip() != 'rem' and not l.strip().startswith('::'))
        if '-p123456' in code or 'DB_PASS=123456' in code:
            problems.append(f'{bat} 仍含硬编码口令')
        if 'db.password' not in code:
            problems.append(f'{bat} 未读取 db.password')

    if '第 17 节' not in z.read('mysql/init_migrations.sql').decode('utf-8', 'ignore'):
        problems.append('init_migrations.sql 缺少第 17 节')

    with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jz:
        jn = jz.namelist()
        for cls, kw in (
                ('com/sunlee/bus/support/ImportWriteSupport.class', b'writeProviders'),
                ('com/sunlee/bus/support/ImportSnapshotSupport.class', b'snapshotCurrentDb'),
                ('com/sunlee/sys/common/WebUtils.class', b'isSuperAdmin'),
                ('com/sunlee/sys/service/PurgeQuerySupport.class', b'isAllowedWhere'),
                ('com/sunlee/bus/service/impl/ExcelImportService.class', b'importWriteSupport'),
        ):
            p = 'BOOT-INF/classes/' + cls
            if p not in jn:
                problems.append('jar 内缺少 ' + cls)
            elif kw not in jz.read(p):
                problems.append(f'jar 内 {cls} 缺少 {kw.decode()}')
        md = 'BOOT-INF/classes/com/sunlee/sys/service/MariadbDumpSupport.class'
        if md in jn and b'123456' in jz.read(md):
            problems.append('MariadbDumpSupport.class 仍含弱默认口令')
        yml = jz.read('BOOT-INF/classes/application.yml').decode('utf-8', 'ignore')
        yml_code = '\n'.join(l for l in yml.splitlines() if not l.strip().startswith('#'))
        if 'password: ${DB_PASSWORD}' not in yml_code:
            problems.append('jar 内 application.yml 未 fail-closed')
        fe = [n for n in jn if n.startswith('BOOT-INF/classes/static/assets/')
              and n.endswith('.js')]
        if not any(b'1.8.74' in jz.read(n) for n in fe):
            problems.append('jar 内前端产物未注入 1.8.74')
        if any(b'1.8.73' in jz.read(n) for n in fe):
            problems.append('jar 内前端产物残留 1.8.73')

print(f'安装包: {os.path.basename(ZIP)}')
print(f'  条目数 {len(names)}, 大小 {os.path.getsize(ZIP)/1024/1024:.1f} MB')
print(f'  zip md5 {hashlib.md5(open(ZIP,"rb").read()).hexdigest()}')
print(f'  jar md5 {hashlib.md5(jar_bytes).hexdigest()}')
if problems:
    print(f'[FAIL] 独立校验发现 {len(problems)} 项问题:')
    for p in problems:
        print('  - ' + p)
    sys.exit(1)
print('[OK] 独立二次校验全部通过')
