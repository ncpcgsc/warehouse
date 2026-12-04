#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""v1.8.59 安装包完整性校验。

纪律（红线 12/53 + 66）：
  · 每条负向断言都要能「真的 FAIL」——`--self-test` 会喂入回退/缺陷样本证明断言非恒真。
  · 关键判据写成**纯函数**（只吃字符串/字节），这样 self-test 才能对同一函数喂坏样本，
    避免「assert 写在 main 里、self-test 另写一套」导致两套逻辑分叉、拦截实验空转。
  · 前端资源在 jar 内 BOOT-INF/classes/static/，不在 zip 顶层；按顶层找 static 必然误报。

用法：
    python verify_zip_v1859.py              # 校验产物
    python verify_zip_v1859.py --self-test  # 拦截实验
"""
import hashlib
import io
import os
import re
import sys
import zipfile

ROOT = r'C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse'
ZIP = os.path.join(ROOT, 'warehouse-v1.8.59-install.zip')
BUILT_JAR = os.path.join(ROOT, 'warehouse-back/target/warehouse-1.8.59.jar')

VERSION = '1.8.59'
PREV_VERSION = '1.8.58'

TOP_REQUIRED = [
    'warehouse.jar', 'warehouse.sql', '安装说明.md',
    'setup.bat', 'start.bat', 'stop.bat', 'update.bat', 'backup.bat',
    'backup-on-exit.bat', 'install_backup_task.bat', 'build.bat',
]
TOP_REQUIRED_DIRS = ['jre', 'mariadb', 'mysql', 'upload']

# 包内必须存在的类（本版新增/迁移）
CLASSES_REQUIRED = [
    'BOOT-INF/classes/com/sunlee/bus/support/StockLockOrderGuard.class',
    'BOOT-INF/classes/com/sunlee/bus/support/DeadlockRetry.class',
    'BOOT-INF/classes/com/sunlee/bus/support/DeadlockRetryAspect.class',
    'BOOT-INF/classes/com/sunlee/bus/support/StockSettleSupport.class',
    'BOOT-INF/classes/com/sunlee/sys/common/MdcContext.class',
    'BOOT-INF/classes/com/sunlee/sys/config/TraceIdFilter.class',
    'BOOT-INF/classes/com/sunlee/sys/config/ClockConfig.class',
    'BOOT-INF/classes/com/sunlee/bus/service/impl/ExcelImportService.class',
    'BOOT-INF/classes/com/sunlee/bus/service/impl/StockRecomputeService.class',
    'BOOT-INF/classes/com/sunlee/bus/config/OperationLogAspect.class',
    'BOOT-INF/classes/com/sunlee/bus/support/ExcelImportParseSupport.class',
    # v1.8.53 四批新增/关键变更类
    'BOOT-INF/classes/com/sunlee/bus/support/GoodsLockOrder.class',
    'BOOT-INF/classes/com/sunlee/bus/support/ReplayContext.class',
    'BOOT-INF/classes/com/sunlee/bus/support/ReportScopeGuard.class',
    'BOOT-INF/classes/com/sunlee/bus/support/ReportBuildSupport.class',
    'BOOT-INF/classes/com/sunlee/sys/common/PinyinUtils.class',
    'BOOT-INF/classes/com/sunlee/sys/service/impl/DeptServiceImpl.class',
    # v1.8.56 期初 paytype 修复 + A-01 第二批新增/关键变更类
    'BOOT-INF/classes/com/sunlee/bus/vo/InventorySnapshotVo.class',
    # v1.8.57 期初单 paytype 口径修复
    'BOOT-INF/classes/com/sunlee/sys/common/PayTypeConst.class',
    'BOOT-INF/classes/com/sunlee/bus/service/impl/InportServiceImpl.class',
    # v1.8.57 报表 Excel 导出
    'BOOT-INF/classes/com/sunlee/bus/support/ReportExportSupport.class',
    # v1.8.58 批量出库默认价修复涉及类
    'BOOT-INF/classes/com/sunlee/bus/mapper/GoodsMapper.class',
    'BOOT-INF/classes/com/sunlee/bus/service/impl/GoodsServiceImpl.class',
    'BOOT-INF/classes/com/sunlee/bus/service/impl/OutboundServiceImpl.class',
    'BOOT-INF/classes/com/sunlee/bus/controller/OutboundController.class',
]
# 迁移后旧路径必须消失
CLASSES_FORBIDDEN = [
    'BOOT-INF/classes/com/sunlee/sys/service/ExcelImportService.class',
    'BOOT-INF/classes/com/sunlee/sys/service/StockRecomputeService.class',
    'BOOT-INF/classes/com/sunlee/sys/service/ExcelImportParseSupport.class',
    'BOOT-INF/classes/com/sunlee/sys/config/OperationLogAspect.class',
]

results = []


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f' — {detail}' if detail else ''))
    return bool(ok)


# ==================== 纯函数判据（供 main 与 self-test 共用）====================

def jar_version_ok(props_text):
    """pom.properties 必须是本版；出现上一版即视为漏改。"""
    m = re.search(r'^version=(.+)$', props_text, re.M)
    if not m:
        return False, 'pom.properties 无 version 行'
    got = m.group(1).strip()
    return got == VERSION, f'version={got}'


def doc_version_ok(doc_text):
    """安装说明：标题与「当前版本」都必须是本版，且当前版本段不能再写上一版。"""
    if f'v{VERSION}' not in doc_text:
        return False, f'未出现 v{VERSION}'
    if f'**当前版本：v{VERSION}**' not in doc_text:
        return False, '缺少「当前版本：v' + VERSION + '」'
    if f'**当前版本：v{PREV_VERSION}**' in doc_text:
        return False, f'仍有「当前版本：v{PREV_VERSION}」，版本段未降级'
    return True, 'ok'


def actuator_isolation_ok(yml_text):
    """O-02 硬判据：管理端口独立 + 只绑回环 + 只暴露 health/metrics。

    这是本轮实测暴露面的唯一有效闸门：actuator 端点不经 Sa-Token 拦截器，
    因此「有没有登记 ADMIN_ONLY」不能作为判据，必须是端口/地址隔离。
    """
    problems = []
    if not re.search(r'^management:', yml_text, re.M):
        problems.append('缺 management 段')
    if not re.search(r'^\s+server:\s*$', yml_text, re.M):
        problems.append('缺 management.server（管理端口未独立）')
    if not re.search(r'^\s+port:\s*8082\s*$', yml_text, re.M):
        problems.append('管理端口非 8082')
    if not re.search(r'^\s+address:\s*127\.0\.0\.1\s*$', yml_text, re.M):
        problems.append('未绑定 127.0.0.1（对网络暴露）')
    m = re.search(r'exposure:\s*\n\s+include:\s*(.+)$', yml_text, re.M)
    if not m:
        problems.append('未显式配置 exposure.include')
    else:
        inc = m.group(1).strip()
        if inc == '*':
            problems.append('exposure.include 为 *（严禁）')
        for need in ('health', 'metrics'):
            if need not in inc:
                problems.append(f'exposure.include 缺 {need}')
    return (not problems), ('; '.join(problems) if problems else 'port=8082 addr=127.0.0.1')


def deny_by_default_ok(yml_text):
    """E-01：运行时默认拒绝必须开启，dry-run 必须关闭。

    用「逐行解析」而不是正则：本项目 yml 同时存在
      rbac.deny-by-default: true        （扁平写法）
      rbac:\n  deny-by-default: true    （嵌套写法，实际采用）
    两种合法形态，行解析对两者都成立，且不必和转义符较劲。
    """
    vals = {}
    for ln in yml_text.splitlines():
        t = ln.strip()
        if not t or t.startswith('#'):
            continue
        if ':' not in t:
            continue
        k, v = t.split(':', 1)
        k = k.strip()
        v = v.split('#')[0].strip().strip('"').strip("'")
        for key in ('deny-by-default', 'deny-dry-run'):
            if k == key or k.endswith('.' + key):
                vals[key] = v
    problems = []
    if vals.get('deny-by-default', '').lower() != 'true':
        problems.append('deny-by-default 未开启（实际=' + repr(vals.get('deny-by-default')) + '）')
    if vals.get('deny-dry-run', '').lower() != 'false':
        problems.append('deny-dry-run 未关闭（实际=' + repr(vals.get('deny-dry-run')) + '）')
    return (not problems), ('; '.join(problems) if problems else 'deny=true dry-run=false')


def snapshot_sql_ok(xml_text):
    """Q-02：WHERE 里不得再用函数包裹索引列；半开区间必须存在。

    注意必须先剥 XML 注释——本文件把「原写法」作为修复说明写在注释里，
    直接扫原文会把说明文字误判成回归（v1.8.53 首跑即踩，属红线 66 同类）。
    """
    stripped = re.sub(r'(?s)<!--.*?-->', '', xml_text)
    problems = []
    if 'LEFT(snapshot_date, 7) = #{month}' in stripped:
        problems.append('WHERE 仍用 LEFT(...)=#{month}')
    if 'snapshot_date &gt;= CONCAT(#{month}' not in stripped:
        problems.append('缺下界')
    if 'DATE_ADD(CONCAT(#{month}' not in stripped:
        problems.append('缺上界')
    return (not problems), ('; '.join(problems) if problems else 'sargable 半开区间')


def chunk_scan(chunk_bytes, keywords):
    """在 index-*.js 字节里统计关键词命中（正/负断言共用同一扫描器）。"""
    if not chunk_bytes:
        return {}
    txt = chunk_bytes.decode('utf-8', 'ignore')
    return {k: (k in txt) for k in keywords}


# ==================== v1.8.59 本轮证据（纯函数）====================
# 回退样本：真实 v1.8.58 jar（本轮改动前的现场运行包），证明断言非恒真（红线 66/70/73）。
PREV_JAR = r'D:/Dwarehouse/warehouse.jar.v1.8.58.bak'
V1859_DOC_KEYS = ['100 条', '其余 14 个列表页保持 10 条不变', '零后端改动']


def v1859_jar_wiring_ok(js_texts):
    """jar 内 CrudTable chunk 必须声明 prop，且恰好 2 个页面 chunk 传 100。"""
    if not js_texts:
        return False, '未读到任何 js 字节'
    comp = [n.rsplit('/', 1)[-1] for n, t in js_texts.items()
            if '__name:"CrudTable"' in t and 'defaultPageSize' in t]
    p100 = [n.rsplit('/', 1)[-1] for n, t in js_texts.items()
            if re.search(r'"default-page-size"\s*:\s*100|defaultPageSize\s*:\s*100', t)]
    problems = []
    if not comp:
        problems.append('CrudTable chunk 未声明 defaultPageSize')
    if len(p100) != 2:
        problems.append(f'传 100 的页面 chunk 数={len(p100)}，期望 2')
    return (not problems), ('; '.join(problems) if problems
                            else f'组件 chunk={comp} 页面 chunk={p100}')


def v1859_doc_ok(doc_text):
    miss = [k for k in V1859_DOC_KEYS if k not in doc_text]
    return (not miss), ('安装说明 100 条口径齐备' if not miss else f'缺口径={miss}')


# ==================== v1.8.58 本轮证据（纯函数）====================
# 用真实旧版 jar 作为「回退样本」，证明这些断言不是恒真（红线 66/70）。
OLD_JAR = r'D:/Dwarehouse/warehouse.jar.v1.8.57.bak'
SITE_JAR = r'D:/Dwarehouse/warehouse.jar'

V1858_EVIDENCE = {
    'BOOT-INF/classes/com/sunlee/bus/mapper/GoodsMapper.class': [b'selectWeightedAvgInportPrices'],
    'BOOT-INF/classes/com/sunlee/bus/service/impl/GoodsServiceImpl.class': [b'weightedAvgInportPriceMap'],
    'BOOT-INF/classes/com/sunlee/bus/service/impl/OutboundServiceImpl.class': [
        b'weightedAvgInportPriceMap', '未找到加权平均入库价'.encode('utf-8')],
    'BOOT-INF/classes/com/sunlee/bus/controller/OutboundController.class': [
        b'weightedAvgInportPriceMap', b'defaultOutboundPrice'],
}
NEW_TERMS = ['加权入库均价', '默认加权入库价']
OLD_TERMS = ['默认档案价']


def v1858_evidence_ok(class_bytes):
    """逐点回读 class 常量池；缺类、缺符号、空字节都必须判 FAIL。"""
    problems = []
    for path, keys in V1858_EVIDENCE.items():
        b = class_bytes.get(path, b'')
        short = path.rsplit('/', 1)[-1]
        if not b:
            problems.append(f'{short} 未读到字节')
            continue
        for k in keys:
            if k not in b:
                problems.append(f'{short} 缺 {k[:32]!r}')
    return (not problems), ('; '.join(problems) if problems
                            else f'{len(V1858_EVIDENCE)} 个类 / {sum(len(x) for x in V1858_EVIDENCE.values())} 项符号齐备')


def front_terms_ok(js_texts):
    joined = '\n'.join(js_texts)
    if not joined.strip():
        return False, '未读到任何 js 字节'
    miss = [t for t in NEW_TERMS if t not in joined]
    left = [t for t in OLD_TERMS if t in joined]
    if miss or left:
        return False, f'缺新文案={miss} 残留旧文案={left}'
    return True, f'新文案 {len(NEW_TERMS)} 项命中，旧文案 0 项残留'


def doc_price_ok(doc_text):
    return ('加权平均入库价' in doc_text,
            '安装说明含加权平均入库价口径' if '加权平均入库价' in doc_text else '缺加权平均入库价口径')


def self_test():
    print('=' * 70)
    print('断言有效性拦截实验（--self-test）：证明下列断言不是恒真')
    print('=' * 70)
    cases = []

    # ① jar 版本
    cases.append(('jar 版本：真实本版 → 应 PASS',
                  jar_version_ok(f'artifactId=warehouse\ngroupId=com.sunlee\nversion={VERSION}\n')[0]))
    cases.append((f'jar 版本：回退成 {PREV_VERSION} → 应 FAIL',
                  not jar_version_ok(f'version={PREV_VERSION}\n')[0]))
    cases.append(('jar 版本：无 version 行 → 应 FAIL',
                  not jar_version_ok('artifactId=warehouse\n')[0]))

    # ② 安装说明
    good_doc = (f'# 系统 v{VERSION}\n> **当前版本：v{VERSION}**（2026-11-23）\n'
                f'> **上一版 v{PREV_VERSION}**')
    bad_doc = f'# 系统 v{VERSION}\n> **当前版本：v{PREV_VERSION}**（2026-11-22）'
    cases.append(('安装说明：正确形态 → 应 PASS', doc_version_ok(good_doc)[0]))
    cases.append((f'安装说明：当前版本仍写 {PREV_VERSION} → 应 FAIL', not doc_version_ok(bad_doc)[0]))

    # ③ actuator 隔离
    good_yml = ('management:\n'
                '  server:\n'
                '    port: 8082\n'
                '    address: 127.0.0.1\n'
                '  endpoints:\n'
                '    web:\n'
                '      exposure:\n'
                '        include: health,metrics\n')
    no_port = good_yml.replace('  server:\n    port: 8082\n    address: 127.0.0.1\n', '')
    open_all = good_yml.replace('include: health,metrics', 'include: "*"')
    cases.append(('actuator：独立端口+回环 → 应 PASS', actuator_isolation_ok(good_yml)[0]))
    cases.append(('actuator：退回主端口（缺 management.server）→ 应 FAIL',
                  not actuator_isolation_ok(no_port)[0]))
    cases.append(('actuator：exposure.include 为 * → 应 FAIL',
                  not actuator_isolation_ok(open_all)[0]))

    # ④ deny-by-default
    good_rbac = 'rbac.deny-by-default: true\nrbac.deny-dry-run: false\n'
    bad_rbac = 'rbac.deny-by-default: false\nrbac.deny-dry-run: true\n'
    nested_rbac = ('rbac:\n  coverage:\n    fail-on-uncovered: true\n'
                   '  deny-by-default: true\n  deny-dry-run: false\n')
    cases.append(('RBAC：扁平写法 → 应 PASS', deny_by_default_ok(good_rbac)[0]))
    cases.append(('RBAC：嵌套写法（本项目实际形态）→ 应 PASS', deny_by_default_ok(nested_rbac)[0]))
    cases.append(('RBAC：deny=false（回到 fail-open）→ 应 FAIL',
                  not deny_by_default_ok(bad_rbac)[0]))

    # ⑤ Q-02 SQL（含「注释里有历史写法」的真实形态）
    good_xml = ('<where>\n<!--\n  原写法 LEFT(snapshot_date, 7) = #{month}\n-->\n'
                '<if test="month != null">\n'
                'AND snapshot_date &gt;= CONCAT(#{month}, \'-01\')\n'
                'AND snapshot_date &lt;  DATE_ADD(CONCAT(#{month}, \'-01\'), INTERVAL 1 MONTH)\n'
                '</if>\n</where>')
    bad_xml = good_xml.replace("AND snapshot_date &gt;= CONCAT(#{month}, '-01')\n", '')
    bad_xml = bad_xml.replace('</if>', "AND LEFT(snapshot_date, 7) = #{month}\n</if>")
    cases.append(('Q-02：注释含旧写法但 WHERE 已修 → 应 PASS（剥离注释生效）',
                  snapshot_sql_ok(good_xml)[0]))
    cases.append(('Q-02：WHERE 真的回退成 LEFT() → 应 FAIL', not snapshot_sql_ok(bad_xml)[0]))

    # ⑥ chunk 扫描器活性 + 负向
    kw = ['transfer', 'noSuchKeywordXyz']
    hit = chunk_scan(b'...business/transfer...', kw)
    empty = chunk_scan(b'', kw)
    cases.append(('chunk：命中已知词 → 应为 True', hit.get('transfer') is True))
    cases.append(('chunk：空字节（未读到文件）→ 全部 False，断言不会假通过',
                  all(v is False for v in empty.values())))

    # ⑦ v1.8.58 类常量证据：以真实 v1.8.57 jar 作为回退样本
    if os.path.exists(OLD_JAR):
        with zipfile.ZipFile(OLD_JAR) as oz:
            old_names = set(oz.namelist())
            old_ev = {p: (oz.read(p) if p in old_names else b'') for p in V1858_EVIDENCE}
        cases.append(('v1.8.58 类证据：回退到 v1.8.57 真实 jar → 应 FAIL',
                      not v1858_evidence_ok(old_ev)[0]))
    else:
        cases.append(('v1.8.58 类证据：回退样本 jar 存在（前置条件）', False))
    cases.append(('v1.8.58 类证据：空字节 → 应 FAIL', not v1858_evidence_ok({})[0]))
    cases.append(('v1.8.58 类证据：只给一个类 → 应 FAIL',
                  not v1858_evidence_ok({list(V1858_EVIDENCE)[0]:
                                        b'selectWeightedAvgInportPrices'})[0]))
    cases.append(('前端文案：新文案齐备 → 应 PASS', front_terms_ok(['加权入库均价默认加权入库价'])[0]))
    cases.append(('前端文案：旧文案残留 → 应 FAIL',
                  not front_terms_ok(['加权入库均价默认加权入库价默认档案价'])[0]))
    cases.append(('前端文案：空字节 → 应 FAIL', not front_terms_ok([''])[0]))
    cases.append(('安装说明口径：含加权平均入库价 → 应 PASS', doc_price_ok('采用加权平均入库价')[0]))
    cases.append(('安装说明口径：删掉口径 → 应 FAIL', not doc_price_ok('采用档案价')[0]))

    # ⑧ v1.8.59 本轮前端证据：以真实 v1.8.58 jar 作为回退样本
    with zipfile.ZipFile(ZIP) as _z:
        _nm = set(_z.namelist())
        _cur = {n: _z.read(n).decode('utf-8', 'ignore') for n in _nm
                if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')}
        # 安装包内 jar 才是校验对象；此处从内嵌 jar 再读一次
        _inner = zipfile.ZipFile(io.BytesIO(_z.read('warehouse.jar')))
        _cur = {n: _inner.read(n).decode('utf-8', 'ignore') for n in _inner.namelist()
                if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')}
        _inner.close()
    cases.append(('v1.8.59 前端证据：本版包内 jar → 应 PASS', v1859_jar_wiring_ok(_cur)[0]))
    cases.append(('v1.8.59 前端证据：空字节 → 应 FAIL', not v1859_jar_wiring_ok({})[0]))
    cases.append(('v1.8.59 前端证据：只留组件 chunk → 应 FAIL',
                  not v1859_jar_wiring_ok({k: t for k, t in _cur.items()
                                          if '__name:"CrudTable"' in t})[0]))
    if os.path.exists(PREV_JAR):
        with zipfile.ZipFile(PREV_JAR) as _oz:
            _old = {n: _oz.read(n).decode('utf-8', 'ignore') for n in _oz.namelist()
                    if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')}
        cases.append(('v1.8.59 前端证据：回退真实 v1.8.58 jar → 应 FAIL',
                      not v1859_jar_wiring_ok(_old)[0]))
    else:
        cases.append(('v1.8.59 前端证据：回退样本 jar 存在（前置条件）', False))
    cases.append(('安装说明口径：含 100 条与 14 页不变 → 应 PASS',
                  v1859_doc_ok('默认每页 100 条 其余 14 个列表页保持 10 条不变 零后端改动')[0]))
    cases.append(('安装说明口径：删掉作用范围 → 应 FAIL',
                  not v1859_doc_ok('默认每页 100 条 零后端改动')[0]))

    n_pass = sum(1 for _, ok in cases if ok)
    for name, ok in cases:
        print(f"[{'PASS' if ok else 'FAIL'}] {name}")
    print(f'\n拦截实验：{n_pass}/{len(cases)} 通过')
    if n_pass != len(cases):
        print('!! 有断言疑似恒真/恒假，必须先修断言再发布')
    return 0 if n_pass == len(cases) else 1


# ==================== 主校验 ====================

def main():
    if not os.path.exists(ZIP):
        print(f'[ABORT] 产物不存在: {ZIP}')
        return 1
    zf = zipfile.ZipFile(ZIP)
    names = zf.namelist()
    print(f'产物: {ZIP}\n大小: {os.path.getsize(ZIP)/1024/1024:.1f} MB  条目: {len(names)}\n')

    check('Z01 ZIP CRC 全量校验通过（无损坏条目）', zf.testzip() is None, f'testzip={zf.testzip()}')

    for f in TOP_REQUIRED:
        check(f'Z02 顶层文件存在 {f}', f in names)
    tops = {n.split('/')[0] for n in names}
    for d in TOP_REQUIRED_DIRS:
        check(f'Z03 顶层目录存在 {d}/', d in tops)

    # 排除项（红线：不得把开发产物/业务数据打进包）
    def any_prefix(p):
        return any(n == p or n.startswith(p + '/') for n in names)

    for bad in ('mariadb/data', 'target', '_release_v1853', '_release_v1851'):
        check(f'Z04 已排除 {bad}/', not any_prefix(bad))
    for bad in ('package_v1853.py', 'verify_zip_v1853.py', 'run_v1853_verify.py',
                'probe_actuator_v1853.py', '_verify1853.log', '_verify1853_p0.log',
                '_probe_actuator.log', '_build1853.log', '_build1853b.log', '_build1853c.log',
                'qa_p0_wms.py', 'warehouse-v1.8.52-install.zip'):
        check(f'Z05 已排除开发文件 {bad}', bad not in names)

    # jar 本体
    jar_bytes = zf.read('warehouse.jar')
    built_md5 = hashlib.md5(open(BUILT_JAR, 'rb').read()).hexdigest()
    pkg_md5 = hashlib.md5(jar_bytes).hexdigest()
    check('Z06 包内 jar 与构建产物 md5 一致', built_md5 == pkg_md5,
          f'built={built_md5} pkg={pkg_md5}')
    check('Z07 包内 jar 字节数合理（>70,000,000 B）', len(jar_bytes) > 70_000_000,
          f'{len(jar_bytes):,} bytes')

    inner = zipfile.ZipFile(io.BytesIO(jar_bytes))
    inames = set(inner.namelist())

    props = inner.read('META-INF/maven/com.sunlee/warehouse/pom.properties').decode()
    ok, detail = jar_version_ok(props)
    check('Z08 包内 jar 版本标识正确', ok, detail)

    for c in CLASSES_REQUIRED:
        check(f'Z09 jar 内含 {c.rsplit("/", 1)[-1]}', c in inames)
    for c in CLASSES_FORBIDDEN:
        check(f'Z10 jar 内旧路径已消失 {c.split("classes/")[1]}', c not in inames)

    # application.yml 关键项
    yml = inner.read('BOOT-INF/classes/application.yml').decode('utf-8', 'ignore')
    ok, detail = actuator_isolation_ok(yml)
    check('Z11 Actuator 独立端口 8082 + 仅回环（O-02 闸门）', ok, detail)
    ok, detail = deny_by_default_ok(yml)
    check('Z12 RBAC 运行时 deny-by-default 已开启（E-01）', ok, detail)
    check('Z13 日志格式含 traceId 占位 %X{rid}（O-01）', '%X{rid}' in yml,
          'logging.pattern 含 [%X{rid}]' if '%X{rid}' in yml else '缺 %X{rid}')

    # Q-02 SQL
    xml_path = 'BOOT-INF/classes/mapper/bus/InventorySnapshotMapper.xml'
    if xml_path in inames:
        ok, detail = snapshot_sql_ok(inner.read(xml_path).decode('utf-8', 'ignore'))
        check('Z14 快照月度筛选为 sargable 半开区间（Q-02）', ok, detail)
    else:
        check('Z14 快照月度筛选为 sargable 半开区间（Q-02）', False, 'jar 内找不到 ' + xml_path)

    # 前端入口
    idx_html = inner.read('BOOT-INF/classes/static/index.html').decode('utf-8', 'ignore')
    m = re.search(r'assets/(index-[A-Za-z0-9_-]+\.js)', idx_html)
    check('Z15 index.html 能解析出入口 chunk', m is not None, m.group(1) if m else '未匹配')
    if m:
        entry = 'BOOT-INF/classes/static/assets/' + m.group(1)
        check('Z16 入口 chunk 实际存在于 jar 内（防「菜单能看见、点开 404」）',
              entry in inames, entry)
        chunk = inner.read(entry) if entry in inames else b''
        kw = ['transfer', 'stocktaking', 'requisition', 'inventorySnapshot',
              'noSuchKeywordXyzNeverExists']
        hits = chunk_scan(chunk, kw)
        check('Z17 入口 chunk 可读且关键词扫描器有效（活性）',
              chunk and hits.get('noSuchKeywordXyzNeverExists') is False,
              f'chunk {len(chunk):,} bytes')
        for k in kw[:-1]:
            check(f'Z18 入口 chunk 含业务路由关键字 {k}', hits.get(k) is True)

    # 安装说明
    doc = zf.read('安装说明.md').decode('utf-8', 'ignore')
    ok, detail = doc_version_ok(doc)
    check('Z19 安装说明版本段正确（本版在前、上一版降级）', ok, detail)
    check('Z20 安装说明含管理端口 8082 升级提示', '8082' in doc, '已写明 8082/127.0.0.1')

    # warehouse.sql 危险语句（红线 9）
    seed = zf.read('warehouse.sql').decode('utf-8', 'ignore')
    for bad in ('DROP DATABASE', 'CREATE DATABASE', 'USE `warehouse`'):
        check(f'Z21 warehouse.sql 不含危险语句「{bad}」', bad not in seed)

    # ---- v1.8.58 本轮证据 ----
    ev = {p: (inner.read(p) if p in inames else b'') for p in V1858_EVIDENCE}
    ok, detail = v1858_evidence_ok(ev)
    check('Z22 jar 内加权均价 / 兜底 / fail-closed 类常量证据齐备（v1.8.58）', ok, detail)
    js_texts = [inner.read(n).decode('utf-8', 'ignore') for n in inames
                if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')]
    ok, detail = front_terms_ok(js_texts)
    check('Z23 前端新文案齐备且旧文案「默认档案价」无残留', ok, detail)
    ok, detail = doc_price_ok(doc)
    check('Z24 安装说明写明加权平均入库价口径', ok, detail)
    if os.path.exists(SITE_JAR):
        site_md5 = hashlib.md5(open(SITE_JAR, 'rb').read()).hexdigest()
        check('Z25 包内 jar 与现场运行 jar md5 一致', site_md5 == pkg_md5,
              f'site={site_md5} pkg={pkg_md5}')
    else:
        check('Z25 包内 jar 与现场运行 jar md5 一致', False, '现场 jar 不存在')

    # ---- v1.8.59 本轮证据 ----
    js_map = {n: inner.read(n).decode('utf-8', 'ignore') for n in inames
              if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')}
    ok, detail = v1859_jar_wiring_ok(js_map)
    check('Z26 jar 内 CrudTable prop 与 2 个页面 chunk 传 100 齐备（v1.8.59）', ok, detail)
    if os.path.exists(PREV_JAR):
        with zipfile.ZipFile(PREV_JAR) as pz:
            prev_js = {n: pz.read(n).decode('utf-8', 'ignore') for n in pz.namelist()
                       if n.startswith('BOOT-INF/classes/static/assets/') and n.endswith('.js')}
        check('Z27 回退样本 v1.8.58 jar 不含本轮证据（证据可区分）',
              not v1859_jar_wiring_ok(prev_js)[0], 'v1.8.58 jar 未命中')
    else:
        check('Z27 回退样本 v1.8.58 jar 不含本轮证据（证据可区分）', False, '回退样本不存在')
    ok, detail = v1859_doc_ok(doc)
    check('Z28 安装说明写明 100 条、其余 14 页不变、零后端改动', ok, detail)

    n_pass = sum(1 for _, ok, _ in results if ok)
    n_fail = len(results) - n_pass
    print('\n' + '=' * 70)
    print(f'v{VERSION} 安装包校验：{n_pass} PASS / {n_fail} FAIL（共 {len(results)} 项）')
    print('=' * 70)
    if n_fail:
        print('\nFAIL 明细：')
        for name, ok, detail in results:
            if not ok:
                print(f'  ✗ {name} — {detail}')
    return 0 if n_fail == 0 else 1


if __name__ == '__main__':
    sys.exit(self_test() if '--self-test' in sys.argv else main())
