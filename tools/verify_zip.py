#!/usr/bin/env python3
"""安装包独立二次校验（v1.8.83-fix / R1-1 参数化，版本唯一真源 = pom.xml）。

★ 与 tools/package.py 的闸门相互独立；由 verify_zip_v1883.py 参数化而来，
  累计只读断言逐条保留，仅把版本/路径字面量收敛为运行时推导。
★ 原始版本说明原样保留：

v1.8.83 安装包独立二次校验（与 package_v1883.py 的闸门相互独立，避免探针自指）。

新增独立校验：三项依赖版本（hutool/druid/connector）到位且旧版不残留、迁移清单与校验器进包、
依赖版本门禁测试类存在。其余只读校验同历史版本。


只读校验：清单完整性、jar md5、口令不分发、脚本编码、jar 内关键类与前端版本串。
"""
import hashlib
import io
import os
import re
import sys
import zipfile

from package_config import resolve

CFG = resolve()
ROOT = CFG['root']
V = CFG['version']
ZIP = CFG['zip']
JAR = CFG['jar']
if '--zip' in sys.argv:
    ZIP = sys.argv[sys.argv.index('--zip') + 1]


def _has_self_referential_zip_md5(doc: str) -> bool:
    """包内文档写 zip 自身 md5 即为自指：任何改动都会让指纹不可收敛。"""
    return bool(re.search(r'zip\s*(?:md5|校验值)[^\n]{0,80}?\b[0-9a-f]{32}\b', doc, re.I))


def _self_test_doc_gate() -> int:
    good = '当前版本 v1.8.83，jar md5 48349e978216049b56fcfe74396a1bf2，zip 校验值见发布报告'
    bad = '当前版本 v1.8.83，交付 zip md5 a9d1a09e0733acb07575228af73ec6fe（409 项）'
    if _has_self_referential_zip_md5(good) or not _has_self_referential_zip_md5(bad):
        print('[FAIL] 自指门禁 self-test 未通过（负向断言恒真风险）', file=sys.stderr)
        return 1
    print('[verify-zip self-test] 自指门禁 OK：正常文档 PASS / 写 zip 自身 md5 FAIL')
    return 0


if '--doc-self-test' in sys.argv:
    raise SystemExit(_self_test_doc_gate())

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
    if V not in doc.splitlines()[0] or '迁移' not in doc:
        problems.append(f'包内安装说明不是 {V} 版')
    # R2-3 换包补强：安装说明在包内白名单，写 zip 自身 md5 会造成「改文档→md5 变→再改文档」
    # 的循环依赖，交付指纹永不收敛。历史上从未写过 zip md5，这里把它固化为硬断言。
    if _has_self_referential_zip_md5(doc):
        problems.append('包内安装说明含 zip 自身 md5（32 位十六进制）—— 自指陷阱，指纹不可收敛')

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
        if not any(V.encode() in jz.read(n) for n in fe):
            problems.append(f'jar 内前端产物未注入 {V}')
        if any(b'1.8.73' in jz.read(n) for n in fe):
            problems.append('jar 内前端产物残留 1.8.73')

        # ---- v1.8.83-fix：与 package_v1883.py 相互独立地校验入口页版本串 ----
        _entry_name = 'BOOT-INF/classes/static/index.html'
        if _entry_name not in jn:
            problems.append('jar 内缺少 static/index.html')
        else:
            _entry_html = jz.read(_entry_name).decode('utf-8', 'ignore')
            if f'name="app-version" content="{V}"' not in _entry_html:
                problems.append(f'jar 内入口页未带 app-version={V}（版本串修复未进包）')
            if '%APP_VERSION%' in _entry_html:
                problems.append('jar 内入口页残留 %APP_VERSION% 占位符')

        # ---- v1.8.75 第六轮：与 package_v1875.py 相互独立的校验项 ----
        # ---- v1.8.79 第七轮：与 package_v1879.py 相互独立的校验项 ----
        _oc76 = 'BOOT-INF/classes/com/sunlee/bus/controller/OutboundController.class'
        if _oc76 in jz.namelist() and b'buildErrorResult' not in jz.read(_oc76):
            problems.append('jar 内 OutboundController 未引用 buildErrorResult（错误码会被吞）')
        for cls in ('com/sunlee/sys/common/ValueResult.class',
                    'com/sunlee/sys/common/ExistsResult.class',
                    'com/sunlee/sys/common/BatchSaveResult.class',
                    'com/sunlee/sys/common/UploadResult.class',
                    'com/sunlee/bus/support/BatchRemarkSupport.class'):
            if 'BOOT-INF/classes/' + cls not in jn:
                problems.append('jar 内缺少 ' + cls + '（P2-1/P2-2 未生效）')
        pi = 'BOOT-INF/classes/com/sunlee/sys/service/IPermissionService.class'
        if pi in jn and b'hasChildren' not in jz.read(pi):
            problems.append('IPermissionService.class 缺少 hasChildren（P2-2 未生效）')
        for cc in ('com/sunlee/sys/controller/MenuController.class',
                   'com/sunlee/sys/controller/PermissionController.class'):
            cp = 'BOOT-INF/classes/' + cc
            if cp in jn and b'childQw' in jz.read(cp):
                problems.append(f'jar 内 {cc} 仍含 childQw（P2-2 未下沉）')
        sr = 'BOOT-INF/classes/com/sunlee/sys/service/SessionRevocationSupport.class'
        if sr in jn:
            for kw in (b'consecutiveStatusFailures', b'FAIL_CLOSED_THRESHOLD', b'isWriteRequest'):
                if kw not in jz.read(sr):
                    problems.append(f'SessionRevocationSupport.class 缺少 {kw.decode()}（P1-3 未生效）')
        tpl = 'BOOT-INF/classes/com/sunlee/bus/support/ImportParseTemplate.class'
        if tpl in jn and b'buildImportResult' not in jz.read(tpl):
            problems.append('ImportParseTemplate.class 缺少 buildImportResult（P2-2 合并回退）')
        # ---- v1.8.79 独立校验（与 package_v1879.py 相互独立）----
        wu = 'BOOT-INF/classes/com/sunlee/sys/common/WebUtils.class'
        if wu in jn:
            _wu = jz.read(wu)
            for kw in (b'getRequest', b'getHttpServletRequest'):
                if kw not in _wu:
                    problems.append('WebUtils.class 缺少 ' + kw.decode() + '（v1.8.79 去重回退）')
        cu_src = os.path.join(ROOT, 'warehouse-back/src/main/java/com/sunlee/sys/common/CollectUtils.java')
        if os.path.isfile(cu_src):
            _cu = open(cu_src, encoding='utf-8', errors='ignore').read()
            if 'Integer.MAX_VALUE - 8' not in _cu:
                problems.append('CollectUtils 缺少容量溢出保护（v1.8.79 回退）')
            _ss = open(os.path.join(ROOT, 'warehouse-back/src/main/java/com/sunlee/sys/service/SnapshotRestoreService.java'), encoding='utf-8', errors='ignore').read()
            import re as _re
            _ss = _re.sub(r'/\*.*?\*/', '', _ss, flags=_re.S)  # 剥块注释（红线 80/89：注释里的"原 readAllLines"会误报）
            _ss = _re.sub(r'//[^\n]*', '', _ss)
            if 'readAllLines' in _ss:
                problems.append('SnapshotRestoreService 仍用 readAllLines 全量读（v1.8.79 回退）')
            if 'newBufferedReader' not in _ss:
                problems.append('SnapshotRestoreService 缺少 newBufferedReader 逐行读（v1.8.79 回退）')
        # ---- v1.8.79 独立校验（P0 + P1，与 package_v1879.py 相互独立）----
        geh = 'BOOT-INF/classes/com/sunlee/sys/handler/GlobalExceptionHandler.class'
        if geh in jn:
            if b'sanitizeQuery' not in jz.read(geh):
                problems.append('GlobalExceptionHandler.class 缺少 sanitizeQuery（P0 日志脱敏回退）')
        else:
            problems.append('包内 jar 缺少 GlobalExceptionHandler.class（P0 未生效）')
        if 'BOOT-INF/lib/poi-ooxml-5.4.1.jar' not in jn:
            problems.append('包内 jar 缺少 poi-ooxml-5.4.1.jar（CVE-2025-31672 未修复）')
        if 'BOOT-INF/lib/poi-ooxml-5.2.5.jar' in jn:
            problems.append('包内 jar 仍含旧 POI 5.2.5（CVE-2025-31672 未修复）')
        _pom = os.path.join(ROOT, 'warehouse-back/pom.xml')
        if os.path.isfile(_pom):
            _pomtxt = open(_pom, encoding='utf-8', errors='ignore').read()
            if '<version>5.4.1</version>' not in _pomtxt or '<version>5.2.5</version>' in _pomtxt:
                problems.append('pom.xml 中 POI 版本不是 5.4.1（P1 回退）')
        _bak = os.path.join(ROOT, 'warehouse-front/src/api/backup.ts')
        if os.path.isfile(_bak):
            import re as _re2
            _btxt = open(_bak, encoding='utf-8', errors='ignore').read()
            _btxt = _re.sub(r'//[^\n]*', '', _btxt)
            if 'params: { password' in _btxt or 'params: { code' in _btxt:
                problems.append('backup.ts 凭据仍走 query（P0 回退）')
        _fixture = os.path.join(ROOT, 'warehouse-back/src/test/resources/security/duplicate_entry.xlsx')
        if not os.path.isfile(_fixture):
            problems.append('缺少 CVE-2025-31672 恶意夹具 duplicate_entry.xlsx（判别断言丢失）')
        # ---- v1.8.80 独立校验（与 package_v1880.py 相互独立）----
        bca = 'BOOT-INF/classes/com/sunlee/bus/cache/BusinessCacheAspect.class'
        if bca in jn and b'log' not in jz.read(bca):
            problems.append('BusinessCacheAspect.class 缺少 log 字段（O2 回退）')
        _bca_src = os.path.join(ROOT, 'warehouse-back/src/main/java/com/sunlee/bus/cache/BusinessCacheAspect.java')
        if os.path.isfile(_bca_src):
            _b = open(_bca_src, encoding='utf-8', errors='ignore').read()
            if 'private static final Log log' not in _b:
                problems.append('BusinessCacheAspect.log 非 static final（O2 回退）')
        _ts_src = os.path.join(ROOT, 'warehouse-back/src/main/java/com/sunlee/bus/service/impl/TransferServiceImpl.java')
        if os.path.isfile(_ts_src):
            _t = open(_ts_src, encoding='utf-8', errors='ignore').read()
            if 'preloadBalances(' not in _t:
                problems.append('TransferServiceImpl 缺少 preloadBalances 公共骨架（O4 回退）')
            if 'Function<Object, BigDecimal> converter' not in _t:
                problems.append('TransferServiceImpl 缺少 converter（O4 去重回退）')
        _gs_src = os.path.join(ROOT, 'warehouse-back/src/main/java/com/sunlee/bus/service/impl/GoodsServiceImpl.java')
        if os.path.isfile(_gs_src):
            _g = open(_gs_src, encoding='utf-8', errors='ignore').read()
            if 'return baseMapper.loadAllWarning();' not in _g:
                problems.append('loadAllWarning 未直接 return（O1 回退）')
        _rb_src = os.path.join(ROOT, 'warehouse-back/src/main/java/com/sunlee/bus/support/ReportBuildSupport.java')
        if os.path.isfile(_rb_src):
            _r = open(_rb_src, encoding='utf-8', errors='ignore').read()
            _rcode = re.sub(r'/\*.*?\*/', '', _r, flags=re.S)
            _rcode = re.sub(r'//[^\n]*', '', _rcode)
            if 'LocalDate[] parsed' not in _rcode:
                problems.append('validateDateRange 未复用解析结果（O3 回退）')

        # ---- v1.8.81 独立校验：D1/D2/D（与 package_v1881.py 相互独立）----
        def _raw81(rel):
            p = os.path.join(ROOT, 'warehouse-back/src/main/java', rel)
            if not os.path.isfile(p):
                return ''
            t = open(p, encoding='utf-8', errors='ignore').read()
            t = re.sub(r'/\*.*?\*/', '', t, flags=re.S)
            return re.sub(r'//[^\n]*', '', t)
        _uis81 = _raw81('com/sunlee/sys/service/UploadImageService.java')
        _m81 = re.search(r'public void deleteAfterCommit\([^)]*\)[\s\S]*?\n    }', _uis81) if _uis81 else None
        if not _m81 or 'catch (Exception e)' not in _m81.group(0):
            problems.append('D1 回退：deleteAfterCommit 未 catch(Exception)')
        _ts81 = _raw81('com/sunlee/bus/service/impl/TransferServiceImpl.java')
        if not _ts81 or 'SqlRowReader::decimalOf' not in _ts81 or 'SqlRowReader::decimalOrNull' not in _ts81:
            problems.append('D2 回退：preload 未走 SqlRowReader 无损口径')
        _pu81 = _raw81('com/sunlee/sys/common/PasswordUtil.java')
        if not _pu81 or 'public static boolean verify(' not in _pu81:
            problems.append('D 回退：PasswordUtil 缺少 verify')

        # ---- v1.8.82 独立校验：三项依赖版本 + 迁移门禁（与 package_v1882.py 相互独立）----
        _libs82 = [n.split('/')[-1] for n in jn if n.startswith('BOOT-INF/lib/')]
        for _dep, _want, _stale in (
                ('hutool-all', 'hutool-all-5.8.42.jar', 'hutool-all-5.8.25.jar'),
                ('druid-spring-boot-3-starter', 'druid-spring-boot-3-starter-1.2.27.jar', 'druid-spring-boot-3-starter-1.2.20.jar'),
                ('mysql-connector-j', 'mysql-connector-j-9.5.0.jar', 'mysql-connector-j-9.4.0.jar')):
            if _want not in _libs82:
                problems.append(f'jar 内缺少 {_want}（v1.8.82 依赖升版未生效）')
            if _stale in _libs82:
                problems.append(f'jar 内仍含 {_stale}（v1.8.82 依赖升版回退）')
        if 'mysql/MIGRATION_MANIFEST.md' not in names:
            problems.append('包内缺少 mysql/MIGRATION_MANIFEST.md（v1.8.82 迁移清单未进包）')
        for _vr82 in ('tools/verify_migrations.py', 'tools/verify-all.bat'):
            if not os.path.isfile(os.path.join(ROOT, _vr82)):
                problems.append(f'仓库缺少 {_vr82}（v1.8.82 门禁工具丢失）')
        _dep_test = os.path.join(ROOT, 'warehouse-back/src/test/java/com/sunlee/sys/service/DependencyVersionV1882Test.java')
        if not os.path.isfile(_dep_test):
            problems.append('缺少 DependencyVersionV1882Test.java（依赖门禁断言丢失）')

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
