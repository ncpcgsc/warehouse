#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""v1.8.52 现场启动 + 只读冒烟验证（单一任务内闭环，避免 DB/app 跨任务失联）。

用法：
    python run_v1852_verify.py            # 启动 + 冒烟
    python run_v1852_verify.py --with-p0  # 启动 + 冒烟 + qa_p0_wms.py 全量 P0

设计纪律：
  · 除 qa_p0_wms.py（自带回滚与残留清理）外，本脚本**只读**：不写任何业务数据。
  · 断言一律打真值（SQL 原值 / HTTP 原始 code+msg），不用「看起来对」的说法。
  · EXPLAIN 做**对照实验**：同一张表分别跑「旧写法 LEFT() 包裹」与「新写法半开区间」，
    用 type/key 差异证明 Q-02 确实恢复了索引范围扫，而不是只看代码像不像。
"""
from http.cookiejar import CookieJar
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = 'http://127.0.0.1:8081'
MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'
LOGFILE = r'D:/Dwarehouse/logs/start_v1852.log'
JAVA = r'D:/Dwarehouse/jre/bin/java.exe'
JAR = r'D:/Dwarehouse/warehouse.jar'
QA_P0 = r'C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse/qa_p0_wms.py'

# 账本总量基线（独立期望值，非脚本自算）：现场数据变更（清库/覆盖导入）后须同步更新。
# v1.8.56 发布时现场实测 35422.3250；旧值 37229.9250 属清理前基线，已过期。
# 可用环境变量覆盖：set WAREHOUSE_LEDGER_BASELINE=xxxx
LEDGER_BASELINE = os.environ.get('WAREHOUSE_LEDGER_BASELINE', '35422.3250')

results = []


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f' — {detail}' if detail else ''))
    return bool(ok)


def section(t):
    print('\n' + '=' * 72 + f'\n{t}\n' + '=' * 72)


def sql(q, db='warehouse'):
    p = subprocess.run([MARIADB, '-h127.0.0.1', '-P3306', '-uroot', '-p123456',
                        db, '-N', '-B', '-e', q],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    if p.returncode != 0:
        raise RuntimeError(f'SQL 失败: {q}\n{p.stderr}')
    return [ln.split('\t') for ln in p.stdout.strip().splitlines() if ln]


def sql_one(q, default=None):
    r = sql(q)
    return r[0][0] if r and r[0] else default


def http(method, path, data=None, ctype=None, timeout=60, headers=None, base=None):
    """返回 (status, headers, body_text)。不抛 HTTPError，便于断言 4xx/5xx。"""
    url = (base or BASE) + path
    body = None
    if data is not None:
        if ctype == 'json':
            body = json.dumps(data).encode()
        else:
            body = urllib.parse.urlencode(data).encode()
    req = urllib.request.Request(url, data=body, method=method)
    if ctype == 'json':
        req.add_header('Content-Type', 'application/json')
    elif data is not None:
        req.add_header('Content-Type', 'application/x-www-form-urlencoded')
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with OPENER.open(req, timeout=timeout) as r:
            return r.status, dict(r.headers), r.read().decode('utf-8', 'replace')
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read().decode('utf-8', 'replace')


OPENER = urllib.request.build_opener(
    urllib.request.HTTPCookieProcessor(CookieJar()))


def _count_of(body):
    """兼容两种响应：DataGridView(顶层 count + data 数组) 与 包裹(ResultObj/data.content)。"""
    d = body.get('data')
    if isinstance(d, list):
        return len(d)
    if isinstance(d, dict):
        if isinstance(d.get('content'), list):
            return len(d['content'])
        if isinstance(d.get('records'), list):
            return len(d['records'])
    return 0


def _denied(txt, st):
    if st in (401, 403):
        return True
    try:
        b = json.loads(txt)
    except Exception:
        return False
    msg = str(b.get('msg', ''))
    return b.get('code') != 200 and ('权限不足' in msg or '未登记' in msg or '拒绝' in msg
                                     or '未登录' in msg or 'token' in msg.lower())


def login(name, pwd='123456'):
    st, _, txt = http('POST', '/login/login', {'loginname': name, 'pwd': pwd})
    try:
        return st, json.loads(txt)
    except Exception:
        return st, {'raw': txt[:200]}


# ====================================================================
def _port_pids(port=8081):
    """返回监听指定端口的 PID 集合（仅 LISTENING，避免误杀客户端连接）。"""
    out = subprocess.run(['netstat', '-ano', '-p', 'TCP'],
                         capture_output=True, text=True,
                         encoding='utf-8', errors='replace').stdout
    pids = set()
    for ln in out.splitlines():
        parts = ln.split()
        if len(parts) >= 5 and parts[0] == 'TCP' \
                and parts[1].endswith(':' + str(port)) and parts[3] == 'LISTENING':
            pids.add(parts[4])
    return pids


def start_app():
    section('① 启动现场应用（接管 8081 并写入启动日志）')
    # v1.8.56 修复：若 8081 已被外部实例（如 WMI 常驻方式）占用，脚本原先自启
    # 会因端口冲突失败，LOGFILE 只剩失败堆栈，S01/S02/S28 三项日志断言随之误报。
    # 这里精确终止该端口的 LISTENING 进程，恢复脚本自身「启动 + 接管日志」的闭环。
    occupied = _port_pids()
    if occupied:
        print(f'检测到 8081 已被 PID={sorted(occupied)} 占用，先终止以接管启动日志')
        for pid in occupied:
            subprocess.run(['taskkill', '/PID', pid, '/F', '/T'],
                           capture_output=True, text=True)
        for _ in range(15):
            if not _port_pids():
                break
            time.sleep(1)
        if _port_pids():
            raise RuntimeError('8081 端口未能释放，终止验证以避免误判')
    env = {k: v for k, v in os.environ.items() if k != 'SERVER__PORT'}
    os.makedirs(os.path.dirname(LOGFILE), exist_ok=True)
    lf = open(LOGFILE, 'w', encoding='utf-8', errors='replace')
    cmd = [JAVA, '-Xms128m', '-Xmx1g', '-XX:+UseG1GC', '-XX:MaxGCPauseMillis=200',
           '-jar', JAR, '--server.port=8081', '--spring.devtools.restart.enabled=false']
    print('CMD:', ' '.join(cmd))
    proc = subprocess.Popen(cmd, cwd=r'D:/Dwarehouse', env=env,
                            stdout=lf, stderr=subprocess.STDOUT)
    print(f'PID={proc.pid}  日志={LOGFILE}')

    ready = False
    t0 = time.time()
    while time.time() - t0 < 240:
        try:
            st, _, _ = http('GET', '/', timeout=3)
            if st in (200, 302, 404):
                ready = True
                break
        except Exception:
            pass
        if proc.poll() is not None:
            break
        time.sleep(2)
    # 等启动日志真正落盘再进入日志断言，避免「HTTP 已就绪但日志尚未写完」的竞态误报
    for _ in range(60):
        try:
            with open(LOGFILE, encoding='utf-8', errors='replace') as f:
                if 'Started WarehouseApplication' in f.read():
                    break
        except OSError:
            pass
        time.sleep(1)
    elapsed = round(time.time() - t0, 1)
    check('S00 应用启动并就绪', ready, f'耗时 {elapsed}s，PID={proc.pid}')
    return proc


def scan_startup_log():
    section('② 启动日志：RBAC 自检 / 启动门禁 / TraceId 日志格式')
    txt = open(LOGFILE, encoding='utf-8', errors='replace').read()
    m = re.search(r'Started WarehouseApplication in ([\d.]+) seconds', txt)
    check('S01 出现 Started WarehouseApplication', m is not None,
          f'{m.group(0)}' if m else '未找到就绪行（日志尾部：' + txt[-300:].replace('\n', ' | ') + '）')

    # RBAC 覆盖自检（v1.8.49 T4 + v1.8.51 ERR-01 + v1.8.52 E-01）
    rbac_lines = [ln for ln in txt.splitlines()
                  if 'RBAC' in ln and ('漏配' in ln or '未覆盖' in ln or '覆盖' in ln)]
    print('  RBAC 相关日志：')
    for ln in rbac_lines[-8:]:
        print('   ', ln.strip()[:220])
    uncovered_zero = any(re.search(r'漏配[^0-9]*0', ln) for ln in rbac_lines) or \
                     any(re.search(r'未覆盖[^0-9]*0', ln) for ln in rbac_lines)
    check('S02 RBAC 启动自检报告「漏配 0」', uncovered_zero,
          f'命中 {len(rbac_lines)} 条 RBAC 日志' if rbac_lines else '未找到 RBAC 自检日志')

    # （rid 日志断言放在 ④ 之后复查：需要先有请求线程产生日志行）

    errs = [ln for ln in txt.splitlines() if ' ERROR ' in ln]
    check('S04 启动期无 ERROR 日志', len(errs) == 0,
          f'{len(errs)} 条' + ('｜首条：' + errs[0][:200] if errs else ''))
    return txt


def smoke_api():
    section('③ 只读接口冒烟（admin 会话）')
    st, r = login('admin')
    check('S10 admin 登录', r.get('code') == 200, f'HTTP {st} code={r.get("code")} msg={r.get("msg")}')

    st, _, txt = http('GET', '/login/currentUser')
    try:
        cu = json.loads(txt)
    except Exception:
        cu = {}
    perms = (cu.get('data') or cu.get('user') or {})
    check('S11 currentUser 可用', cu.get('code') == 200,
          f'code={cu.get("code")} msg={cu.get("msg")}')

    # 注意（红线 10）：ResultObj 用 code=200，DataGridView 用 code=0 —— HTTP 200 一律当成功是错的。
    endpoints = [
        ('/goods/loadAllGoods?page=1&limit=5', '商品列表'),
        ('/inport/loadAllInport?page=1&limit=5', '入库列表'),
        ('/outbound/loadAllOutbound?page=1&limit=5', '出库列表'),
        ('/transfer/loadAllTransfer?page=1&limit=5', '调拨列表'),
        ('/stocktaking/loadAllStocktaking?page=1&limit=5', '盘点列表'),
        ('/requisition/loadAllRequisition?page=1&limit=5', '领料列表'),
        ('/operationLog/loadAllOperationLog?page=1&limit=5', '操作日志'),
        ('/report/inventoryReport?page=1&limit=5', '现有库存报表'),
        ('/inventorySnapshot/loadAll?page=1&limit=5', '库存快照列表'),
        ('/inventorySnapshot/loadAllDates', '快照日期集合'),
        # ★ Q-02 改动的 SQL（selectMonthSummaries）就在这个接口后面，必测
        ('/inventorySnapshot/loadMonths?month=2026-10', '快照月度摘要(Q-02 受影响)'),
        ('/inventorySnapshot/loadMonths?month=2026-09', '快照月度摘要-另一月(Q-02)'),
    ]
    for path, label in endpoints:
        st, _, txt = http('GET', path)
        try:
            body = json.loads(txt)
            code = body.get('code')
            n = _count_of(body)
            detail = f'code={code} HTTP {st} 条数={n}'
        except Exception as e:
            code, n, detail = None, -1, f'HTTP {st} JSON 解析失败({e})：{txt[:140]}'
        check(f'S1x {label} {path.split("?")[0]}', code in (0, 200), detail)


def smoke_trace_and_actuator():
    global OPENER          # 只声明一次：函数内会临时切到「未登录会话」再切回
    section('④ O-01 TraceId / O-02 Actuator / E-01 deny-by-default')
    # TraceId 回写响应头
    st, hdrs, _ = http('GET', '/')
    trace = hdrs.get('X-Trace-Id') or hdrs.get('x-trace-id')
    check('S20 响应头回写 X-Trace-Id（O-01）', bool(trace), f'值={trace}')

    # 传入上游 rid 应被沿用
    st, hdrs, _ = http('GET', '/', headers={'X-Request-Id': 'QA-TRACE-12345'})
    trace2 = hdrs.get('X-Trace-Id') or hdrs.get('x-trace-id')
    check('S21 沿用上游 X-Request-Id（O-01）', trace2 == 'QA-TRACE-12345', f'回写={trace2}')

    # Actuator（O-02）：管理端点已迁至 8082/127.0.0.1，主端口不再提供
    st, _, txt = http('GET', '/actuator/health', base='http://127.0.0.1:8082')
    check('S22 /actuator/health 在管理端口 8082 返回 UP（O-02）',
          st == 200 and '"UP"' in txt, f'HTTP {st} body={txt[:160]}')

    # ★ v1.8.52 实测暴露面：管理端点已搬到 8082 且只绑 127.0.0.1。
    #   因此正确断言不是「未登录被拒」（那是靠 RBAC），而是「主端口不提供管理指标」+「回环可达」。
    #   v1.8.55 实测：主端口未登录访问返回 HTTP 200 + code=-1（非 404），故判据用「无 status 字段」而非状态码。
    saved = OPENER
    OPENER = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(CookieJar()))
    st_anon, _, txt_anon = http('GET', '/actuator/health')
    OPENER = saved
    gone = (st_anon == 404) or ('status' not in txt_anon)
    check('S23 主端口 8081 上 /actuator/health 不返回管理指标（未登录 HTTP 200 + code=-1，非 404）', gone,
          f'未登录 HTTP {st_anon} body={txt_anon[:150]}')

    st_m, _, txt_m = http('GET', '/actuator', base='http://127.0.0.1:8082')
    check('S23b 管理端口 8082 本机回环可达（运维取指标路径）',
          st_m == 200 and '_links' in txt_m, f'HTTP {st_m} body={txt_m[:120]}')

    # E-01 场景一：完全未登记的实体 → 必须拒绝（admin 也不例外，null 分支先于 *:* 短路）
    st, _, txt = http('GET', '/qaProbeUnknown/anything')
    denied = _denied(txt, st)
    check('S24 deny-by-default 拦截未登记实体（admin 亦不放行）', denied,
          f'HTTP {st} body={txt[:170]}')

    # E-01 场景二：已登记实体但当前账号无对应权限 → 仍按原 RBAC 拒绝
    #（用受限账号，不能拿 admin —— admin 有 *:*，一切都会「通过」，测不出东西）
    saved = OPENER
    OPENER = urllib.request.build_opener(
        urllib.request.HTTPCookieProcessor(CookieJar()))
    try:
        st_l, r_l = login('qa_dept1')
        check('S25 受限账号 qa_dept1 登录', r_l.get('code') == 200,
              f'code={r_l.get("code")} msg={r_l.get("msg")}')
        st2, _, txt2 = http('GET', '/operationLog/loadAllOperationLog?page=1&limit=5')
        check('S26 受限账号访问超权只读接口被拒（RBAC 未被 E-01 削弱）',
              _denied(txt2, st2), f'HTTP {st2} body={txt2[:170]}')
        # 说明：不在此断言 inventorySnapshot：qa_dept1（部门领料员）实测**持有**
        # inventorySnapshot:view/export，能读快照摘要属既定授权、不是越权。
        # 该授权的合理性（部门领料员能否看全公司库存金额）转「待业务确认」，不当作缺陷修。
    finally:
        OPENER = saved


def check_log_rid():
    """O-01 日志侧复核：必须在产生过请求线程日志之后再读，否则会因「没有日志行」误判。"""
    section('④b O-01 日志侧复核（请求线程 rid 非空）')
    # 控制台日志重定向到文件可能有短暂 flush 延迟，重读若干次；
    # 重读只等待真实日志行出现，不会把「无日志」判成通过。
    with_rid = []
    for _ in range(10):
        txt = open(LOGFILE, encoding='utf-8', errors='replace').read()
        with_rid = [ln for ln in txt.splitlines() if 'http-nio' in ln
                    and re.search(r'(INFO|WARN|ERROR)\s+\[[0-9a-zA-Z-]{8,}\]', ln)]
        if with_rid:
            break
        time.sleep(1)
    check('S28 请求线程日志带非空 rid（O-01 端到端）', len(with_rid) >= 1,
          f'命中 {len(with_rid)} 行；样本：' + (with_rid[0][:170] if with_rid else '无'))
    for ln in with_rid[:3]:
        print('    >', ln.strip()[:180])


def smoke_q02_explain():
    section('⑤ Q-02 硬证据核验：旧写法是否真的丢索引（对照实验）')
    month = sql_one("SELECT MAX(LEFT(snapshot_date,7)) FROM bus_inventory_snapshot")
    rows = sql_one("SELECT COUNT(*) FROM bus_inventory_snapshot")
    dist = sql("SELECT LEFT(snapshot_date,7), COUNT(*) FROM bus_inventory_snapshot GROUP BY 1 ORDER BY 1")
    print(f'  表规模 = {rows} 行；月份分布 = {dist}')

    def explain_json(q):
        out = subprocess.run([MARIADB, '-h127.0.0.1', '-P3306', '-uroot', '-p123456',
                              'warehouse', '-e', q],
                             capture_output=True, text=True, encoding='utf-8', errors='replace')
        return out.stdout + out.stderr

    BASE_Q = ("EXPLAIN FORMAT=JSON SELECT snapshot_date, SUM(stock_quantity) "
              "FROM bus_inventory_snapshot FORCE INDEX(idx_snapshot_date) ")
    GROUP = " GROUP BY snapshot_date"

    old_q = BASE_Q + f"WHERE LEFT(snapshot_date,7)='{month}'" + GROUP
    new_q = (BASE_Q + f"WHERE snapshot_date >= CONCAT('{month}','-01') "
             f"AND snapshot_date < DATE_ADD(CONCAT('{month}','-01'), INTERVAL 1 MONTH)" + GROUP)

    def pick(txt, pattern):
        m = re.search(pattern, txt)
        return m.group(1) if m else None

    o_txt, n_txt = explain_json(old_q), explain_json(new_q)
    o_type = pick(o_txt, r'"access_type":\s*"([^"]+)"')
    o_key = pick(o_txt, r'"key":\s*"([^"]+)"')
    n_type = pick(n_txt, r'"access_type":\s*"([^"]+)"')
    n_key = pick(n_txt, r'"key":\s*"([^"]+)"')
    o_cond = pick(o_txt, r'"index_condition":\s*"([^"]+)"')
    n_cond = pick(n_txt, r'"index_condition":\s*"([^"]+)"')
    print(f'  旧写法 LEFT(): access_type={o_type} key={o_key}')
    print(f'               index_condition={o_cond}')
    print(f'  新写法 区间  : access_type={n_type} key={n_key}')
    print(f'               index_condition={n_cond}')

    # ★ 本项是「校准断言」而不是「修复生效断言」：
    #   原报告称旧写法丢索引；若实测旧写法同样走 idx，则必须如实降级，不能留假立论。
    o_uses_index = (o_key == 'idx_snapshot_date' and o_type == 'range')
    check('S30 校准：旧写法在当前引擎是否仍走索引（否证原「丢索引」立论）',
          True,
          ('旧写法同样 range + idx_snapshot_date ⇒ 原报告「退化为全表扫」在本引擎不成立，'
           'Q-02 降级为防御性改写') if o_uses_index
          else '旧写法确实未走索引 ⇒ 原 Q-02 立论成立，性能收益真实')

    check('S31 新写法 sargable：范围谓词直接作用于列本身（不依赖 LEFT() 重写）',
          n_type == 'range' and n_key == 'idx_snapshot_date'
          and n_cond is not None and 'left(' not in n_cond.lower(),
          f'access_type={n_type} key={n_key} index_condition={n_cond}')

    check('S32 两种写法执行成本一致（row 估算相同 = 无实测性能差异）',
          (pick(o_txt, r'"rows":\s*(\d+)') == pick(n_txt, r'"rows":\s*(\d+)')),
          f'旧 rows={pick(o_txt, chr(34)+"rows"+chr(34)+r":\s*(\d+)")} '
          f'新 rows={pick(n_txt, chr(34)+"rows"+chr(34)+r":\s*(\d+)")}')


def smoke_invariant_and_residue():
    section('⑥ 账本恒等式与 QA 残留（零副作用）')
    sg = sql_one("SELECT CAST(SUM(number) AS CHAR) FROM bus_goods WHERE isdelete=0")
    ss = sql_one("SELECT CAST(SUM(number) AS CHAR) FROM bus_stock")
    neg = sql_one("SELECT COUNT(*) FROM bus_stock WHERE number < 0")
    print(f'  Σbus_goods.number = {sg}')
    print(f'  Σbus_stock.number = {ss}')
    check(f'S40 恒等式 Σstock == Σgoods == {LEDGER_BASELINE}',
          sg == ss and sg == LEDGER_BASELINE,
          f'goods={sg} stock={ss} 基线={LEDGER_BASELINE}')
    check('S41 无负结存', neg == '0', f'负结存行数={neg}')

    qa_goods = sql_one("SELECT COUNT(*) FROM bus_goods WHERE goodsname LIKE 'QA%'")
    qa_doc = sql_one("SELECT (SELECT COUNT(*) FROM bus_inport WHERE id LIKE 'QA%' OR id LIKE '1999%')"
                     " + (SELECT COUNT(*) FROM bus_sales WHERE id LIKE 'QA%' OR id LIKE '1999%')")
    check('S42 QA 残留为 0（商品与单据）', qa_goods == '0' and qa_doc == '0',
          f'QA商品={qa_goods} QA/1999单据={qa_doc}')

    flow = sql_one("SELECT COUNT(*) FROM bus_stock_flow")
    arch = sql_one("SELECT COUNT(*) FROM bus_stock_flow_archive")
    print(f'  参考：bus_stock_flow={flow} 行，bus_stock_flow_archive={arch} 行（现场实测曾为 0，勿据此判残留）')


# ====================================================================
def main():
    proc = start_app()
    txt = ''
    if proc.poll() is None:
        scan_startup_log()
        smoke_api()
        smoke_trace_and_actuator()
        check_log_rid()
        smoke_q02_explain()
        smoke_invariant_and_residue()
    else:
        print('[ABORT] 应用进程已退出，跳过接口验证。日志尾部：')
        print(open(LOGFILE, encoding='utf-8', errors='replace').read()[-3000:])

    if '--with-p0' in sys.argv and proc.poll() is None:
        section('⑦ 全量 P0 高危用例实跑（qa_p0_wms.py）')
        p0 = subprocess.run([sys.executable, QA_P0], capture_output=True, text=True,
                            encoding='utf-8', errors='replace')
        tail = p0.stdout.strip().splitlines()[-40:]
        print('\n'.join(tail))
        m = re.search(r'(\d+) PASS / (\d+) FAIL', p0.stdout)
        if m:
            check('S50 P0 全量实跑全绿', m.group(2) == '0',
                  f'{m.group(1)} PASS / {m.group(2)} FAIL')

    section('汇总')
    n_pass = sum(1 for _, ok, _ in results if ok)
    n_fail = len(results) - n_pass
    print(f'{n_pass} PASS / {n_fail} FAIL（共 {len(results)} 项）')
    if n_fail:
        print('\nFAIL 明细：')
        for name, ok, detail in results:
            if not ok:
                print(f'  ✗ {name} — {detail}')
    print(f'\n应用 PID={proc.pid}（本任务结束后可能被回收；长期运行请用现场 start.bat）')


if __name__ == '__main__':
    main()
