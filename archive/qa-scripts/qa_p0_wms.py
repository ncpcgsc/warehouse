#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""P0 高危用例自动化实跑 —— 入库/出库/盘点/调拨 四模块。

【来源】《WMS四模块测试用例集-52条-Top10风险点.html》中的 31 条 P0 用例：
  IN-001/009/012/013/014 · OUT-001/002/004/006/008/011/012/013/014 ·
  ST-001/002/003/007/008/010/012 · TR-001/003a/003b/005/010/012/013 ·
  XS-001/002/003
【实测修正】TR-003 按实际实现拆分：待审核单可删（a）、已执行单拒删（b）——
  调拨不动 bus_goods，已执行单据是部门分布凭证，与月度盘存同属凭证红线。

【安全纪律】
  · 测试商品「QA5P0商品」单一生命周期，普通单据日期用 1999-01（红线 §11）；
    盘点期间变动窗口内的入库必须用真实当前时间（窗口=建单~提交的真实时刻）。
  · 盘点建单是全量快照（2774 商品）：其余商品一律 updateRealNumberByBook 按账面填充，
    仅 QA5 商品产生 diff，审核只调 QA5 的账。
  · 并发用例断言写成分支鲁棒形式（结果 ∈ 合法集合 + 不变式成立）。
  · 清理：API 删单据回滚 → 末张盘点单调零 → 断言净额 0 → 物理清 + 终态恒等式。
  · 全部盘点/调拨单据 SQL 物理清理前先备份到 D:/Dwarehouse/backup/。
"""
import http.cookiejar
import json
import subprocess
import threading
import time
import urllib.parse
import urllib.request
from datetime import datetime

BASE = 'http://127.0.0.1:8081'
MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'
CENTER = 999999   # 中心仓（虚拟仓固定 ID；业务部门在连接数据库后动态选取）

results = []


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))
    return bool(ok)


def section(t):
    print('\n' + '=' * 70 + f'\n{t}\n' + '=' * 70)


def sql(q, db='warehouse'):
    p = subprocess.run(
        [MARIADB, '-h127.0.0.1', '-P3306', '-uroot', '-p123456', db, '-N', '-B', '-e', q],
        capture_output=True, text=True, encoding='utf-8', errors='replace')
    if p.returncode != 0:
        raise RuntimeError(f'SQL 失败: {p.stderr.strip()[:400]}\n{q[:300]}')
    return [l.split('\t') for l in p.stdout.strip().splitlines() if l]


def sql_one(q, default=None):
    r = sql(q)
    return r[0][0] if r and r[0] else default


class Client:
    def __init__(self, loginname, pwd='123456'):
        self.loginname = loginname
        cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
        r = self.post_form('/login/login', {'loginname': loginname, 'pwd': pwd})
        assert r.get('code') == 200, f'{loginname} 登录失败: {r}'

    def post_form(self, path, data, timeout=90):
        req = urllib.request.Request(BASE + path,
                                     data=urllib.parse.urlencode(data).encode(), method='POST')
        req.add_header('Content-Type', 'application/x-www-form-urlencoded')
        with self.opener.open(req, timeout=timeout) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))

    def post_json(self, path, obj, timeout=90):
        req = urllib.request.Request(BASE + path, data=json.dumps(obj).encode(), method='POST')
        req.add_header('Content-Type', 'application/json')
        with self.opener.open(req, timeout=timeout) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))

    def get(self, path, timeout=90):
        with self.opener.open(BASE + path, timeout=timeout) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))


def ok_code(r):
    return r.get('code') in (200, 0)


def is_denied(r):
    return '权限不足' in str(r.get('msg', ''))


def goods_num(g):
    return float(sql_one(f"SELECT number FROM bus_goods WHERE id={g}"))


def stock_of(g, cust):
    v = sql_one(f"SELECT number FROM bus_stock WHERE goods_id={g} AND customer_id={cust}")
    return float(v) if v is not None else 0.0


def flow_net(g):
    return float(sql_one(f"SELECT COALESCE(SUM(change_number),0) FROM bus_stock_flow WHERE goods_id={g}"))


def ts(y, m, d, hh=8, mm=0):
    return int(datetime(y, m, d, hh, mm).timestamp() * 1000)


def now_ms():
    return int(time.time() * 1000)


def invariant(g=None):
    """恒等式① + 负结存全局核查（XS-001/XS-003 的底层不变式）。"""
    sg = sql_one("SELECT ROUND(COALESCE(SUM(number),0),4) FROM bus_goods WHERE isdelete=0")
    ss = sql_one("SELECT ROUND(COALESCE(SUM(number),0),4) FROM bus_stock")
    neg = sql_one("SELECT COUNT(*) FROM bus_stock WHERE number < 0")
    return sg, ss, neg


# ====================================================================
# 红线 64：部门主键会随导入漂移，禁止沿用历史硬编码 1/2。
_dept_ids = [int(r[0]) for r in sql(
    "SELECT id FROM bus_customer WHERE id<>999999 ORDER BY id LIMIT 2")]
if len(_dept_ids) != 2:
    raise RuntimeError(f'P0 夹具失效：至少需要 2 个非中心仓部门，实际={_dept_ids}')
DEPT1, DEPT2 = _dept_ids

admin = Client('admin')
dept1c = Client('qa_dept1')   # 11 权限码：有 stocktaking:view 无 audit；有 transfer:create 无 execute；无 inport/outbound

section('阶段 0 · 基线与测试商品')

# 0.0 自愈：清掉可能的历史 QA5 残留（先收集 id 集合再按依赖顺序删除）
for _g in [r[0] for r in sql("SELECT id FROM bus_goods WHERE goodsname='QA5P0商品'")]:
    _sids = [r[0] for r in sql(f"SELECT DISTINCT stocktakingid FROM bus_stocktaking_item WHERE goodsid={_g}")]
    if _sids:
        _sid_str = ','.join(_sids)
        sql(f"DELETE FROM bus_stocktaking_item WHERE stocktakingid IN ({_sid_str})")
        sql(f"DELETE FROM bus_stocktaking_watermark WHERE stocktakingid IN ({_sid_str})")
        sql(f"DELETE FROM bus_stocktaking WHERE id IN ({_sid_str})")
    _tids = [r[0] for r in sql(f"SELECT DISTINCT transferid FROM bus_transfer_item WHERE goodsid={_g}")]
    if _tids:
        _tid_str = ','.join(_tids)
        sql(f"DELETE FROM bus_transfer_item WHERE transferid IN ({_tid_str})")
        sql(f"DELETE FROM bus_transfer WHERE id IN ({_tid_str})")
    for _t, _c in (('bus_inport', 'goodsid'), ('bus_sales', 'goodsid'), ('bus_salesback', 'goodsid'),
                   ('bus_outport', 'goodsid'), ('bus_stock_flow', 'goods_id'), ('bus_stock', 'goods_id')):
        sql(f"DELETE FROM {_t} WHERE {_c}={_g}")
    sql(f"DELETE FROM bus_goods WHERE id={_g}")

sg0, ss0, neg0 = invariant()
check('0.1 账本基线（恒等式①成立 + 无负结存）', sg0 == ss0 and neg0 == '0',
      f'Σgoods={sg0} Σstock={ss0} 负结存={neg0}')

r = admin.post_json('/goods/addGoods', {'goodsname': 'QA5P0商品', 'size': 'QA5',
                                        'goodspackage': '个', 'price': 10})
G = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA5P0商品'")
check('0.2 测试商品创建', ok_code(r) and G is not None and goods_num(G) == 0.0, f'id={G}')

PROV = sql_one("SELECT id FROM bus_provider WHERE providername IS NOT NULL AND providername<>'期初' LIMIT 1")
T1999 = ts(1999, 1, 5)


# ------------------------------------------------------------------
section('阶段 IN · 入库 P0（5 条）')

# IN-001 标准入库新增并审核（本系统建单即生效）
r = admin.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                          'number': 100, 'inportprice': 5, 'inporttime': T1999,
                                          'paytype': '现金'})
RK1 = sql_one(f"SELECT id FROM bus_inport WHERE goodsid={G} AND isdelete=0 ORDER BY inporttime DESC LIMIT 1")
check('IN-001 标准入库 +100：库存/流水/单据编码三账同步',
      ok_code(r) and goods_num(G) == 100.0 and flow_net(G) == 100.0 and stock_of(G, CENTER) == 100.0
      and RK1 and RK1.startswith('RK'),
      f'code={r.get("code")} RK={RK1} goods={goods_num(G)} net={flow_net(G)}')

# IN-009 幽灵商品 ID
r = admin.post_json('/inport/addInport', {'goodsid': 999999, 'providerid': int(PROV),
                                          'number': 5, 'inporttime': T1999})
check('IN-009 幽灵商品 ID 被拒（F1 幽灵 id 修复复验）',
      r.get('code') != 200 and '不存在' in str(r.get('msg', '')) and goods_num(G) == 100.0,
      f'msg={r.get("msg")}')

# IN-012 无入库保存权限调用新增
r = dept1c.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                           'number': 1, 'inporttime': T1999})
check('IN-012 低权账号（无 inport 权限）入库写操作被 RBAC 拒', is_denied(r) and goods_num(G) == 100.0,
      f'msg={r.get("msg")}')

# IN-013 无入库删除权限删单（探测写接口用不存在的单据 ID）
r = dept1c.post_form('/inport/deleteInport', {'id': 'RK999999'})
check('IN-013 低权账号删入库被 RBAC 拒（拦截在鉴权层，先于业务校验）', is_denied(r),
      f'msg={r.get("msg")}')

# IN-014 同商品两笔并发入库审核（adjustStock 原子性 + 记账幂等）
# 预先把两个登录会话建立好，避免线程内并发登录被 Sa-Token 会话管理互相影响。
_err = {}
_c1 = Client('admin')
_c2 = Client('admin')


def _thread_inport(n, client):
    try:
        _err[n] = client.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                                          'number': 50, 'inportprice': 5,
                                                          'inporttime': T1999, 'paytype': '现金'})
    except Exception as e:
        _err[n] = {'code': -999, 'msg': str(e)[:120]}


t1 = threading.Thread(target=_thread_inport, args=(1, _c1))
t2 = threading.Thread(target=_thread_inport, args=(2, _c2))
t1.start(); t2.start(); t1.join(); t2.join()
both_ok = all(ok_code(v) for v in _err.values())
check('IN-014 并发两笔入库各 +50：均成功且账实一致（无重复记账/丢记账）',
      both_ok and goods_num(G) == 200.0 and flow_net(G) == 200.0,
      f'goods={goods_num(G)} net={flow_net(G)} r1={_err.get(1, {}).get("code")}:{_err.get(1, {}).get("msg", "")} '
      f'r2={_err.get(2, {}).get("code")}:{_err.get(2, {}).get("msg", "")}')


# ------------------------------------------------------------------
section('阶段 TR-PREP · 库存布局（中心 60 / D1 140）')

r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': CENTER, 'tocustomerid': DEPT1,
                                              'items': [{'goodsid': int(G), 'number': 140}]})
TPREP = sql_one(f"SELECT id FROM bus_transfer WHERE tocustomerid={DEPT1} AND status=0 ORDER BY id DESC LIMIT 1")
r2 = admin.post_form('/transfer/executeTransfer', {'id': TPREP})
check('P-0.1 布局调拨 中心→D1 ×140：零和移库',
      ok_code(r) and ok_code(r2) and stock_of(G, CENTER) == 60.0 and stock_of(G, DEPT1) == 140.0
      and goods_num(G) == 200.0,
      f'中心={stock_of(G, CENTER)} D1={stock_of(G, DEPT1)} goods={goods_num(G)}')


# ------------------------------------------------------------------
section('阶段 OUT · 出库 P0（9 条）')

# OUT-001 部门出库 deptid 非空严格扣减
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 30, 'customerid': DEPT1,
                                              'deptid': DEPT1, 'salestime': ts(1999, 1, 6),
                                              'paytype': '现金'})
CK1 = sql_one(f"SELECT id FROM bus_sales WHERE goodsid={G} AND isdelete=0 ORDER BY salestime DESC LIMIT 1")
ck1_dept = sql_one(f"SELECT IFNULL(deptid,'NULL') FROM bus_sales WHERE id='{CK1}'")
check('OUT-001 deptid=D1 出库 30：严格只扣 D1，他部门零变化',
      ok_code(r) and stock_of(G, DEPT1) == 110.0 and stock_of(G, CENTER) == 60.0
      and stock_of(G, DEPT2) == 0.0 and goods_num(G) == 170.0 and ck1_dept == str(DEPT1),
      f'D1={stock_of(G, DEPT1)} 中心={stock_of(G, CENTER)} goods={goods_num(G)} CK1={CK1} deptid={ck1_dept}')

# OUT-006 出库数量 > 部门结存（不足报错，禁静默改道）
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 200, 'customerid': DEPT1,
                                              'deptid': DEPT1, 'salestime': ts(1999, 1, 6)})
check('OUT-006 deptid=D1 出库 200 > 结存 110：整单拒绝不改道',
      r.get('code') != 200 and stock_of(G, DEPT1) == 110.0 and goods_num(G) == 170.0
      and stock_of(G, CENTER) == 60.0,
      f'msg={str(r.get("msg"))[:80]} D1={stock_of(G, DEPT1)} 中心={stock_of(G, CENTER)}')

# OUT-008 改单售价保留（v1.8.5 F9 修复复验）+ 差值按原 deptid 回补（改单须带原 deptid）
r = admin.post_json('/outbound/updateOutbound', {'id': CK1, 'goodsid': int(G), 'number': 20,
                                                 'deptid': DEPT1, 'saleprice': 20,
                                                 'salestime': ts(1999, 1, 6)})
sp = sql_one(f"SELECT saleprice FROM bus_sales WHERE id='{CK1}'")
check('OUT-008 改单 30→20 + saleprice=20（带原 deptid）：差值回补 D1 且售价保留（F9 复验）',
      ok_code(r) and stock_of(G, DEPT1) == 120.0 and stock_of(G, CENTER) == 60.0
      and goods_num(G) == 180.0 and float(sp) == 20.0,
      f'D1={stock_of(G, DEPT1)} 中心={stock_of(G, CENTER)} goods={goods_num(G)} saleprice={sp}')

# OUT-002a deptid 空 + customerid=D1（中心仓有货 60）：自动分配优先扣中心仓
center_before = stock_of(G, CENTER)
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 50, 'customerid': DEPT1,
                                              'salestime': ts(1999, 1, 7), 'paytype': '现金'})
CK2 = sql_one(f"SELECT id FROM bus_sales WHERE goodsid={G} AND isdelete=0 AND customerid={DEPT1} ORDER BY id DESC LIMIT 1")
ck2_dept = sql_one(f"SELECT IFNULL(deptid,'NULL') FROM bus_sales WHERE id='{CK2}'")
check('OUT-002a deptid 空 + customerid=D1 出 50：自动分配优先扣中心仓（中心仓足够时不改道）',
      ok_code(r) and stock_of(G, DEPT1) == 120.0 and stock_of(G, CENTER) == center_before - 50.0
      and goods_num(G) == 130.0 and ck2_dept == 'NULL',
      f'D1={stock_of(G, DEPT1)} 中心={stock_of(G, CENTER)} goods={goods_num(G)} deptid={ck2_dept}'
      f'（实测：自动分配 = 中心仓优先，余额不足才级联其它仓位）')

# OUT-002b deptid 空 + customerid=D2（D2 无货）：级联扣中心仓
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 60, 'customerid': DEPT2,
                                              'salestime': ts(1999, 1, 8), 'paytype': '现金'})
CK3 = sql_one(f"SELECT id FROM bus_sales WHERE goodsid={G} AND isdelete=0 AND customerid={DEPT2} ORDER BY id DESC LIMIT 1")
check('OUT-002b deptid 空 + customerid=D2（无货）出 60：级联扣中心仓 60',
      ok_code(r) and stock_of(G, CENTER) == 0.0 and stock_of(G, DEPT1) == 70.0
      and goods_num(G) == 70.0,
      f'中心={stock_of(G, CENTER)} D1={stock_of(G, DEPT1)} goods={goods_num(G)}')

# OUT-013 并发出库同一部门至不足（守卫原子性，D1=70 落在竞态窗口：一笔可过、两笔必超）
_d1_before = stock_of(G, DEPT1)
_ob_res = {}


def _thread_outbound(n):
    try:
        c = Client('admin')
        _ob_res[n] = c.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 60,
                                                            'customerid': DEPT1, 'deptid': DEPT1,
                                                            'salestime': ts(1999, 1, 8)})
    except Exception as e:
        _ob_res[n] = {'code': -999, 'msg': str(e)[:120]}   # -999=HTTP异常；-1=业务拒绝码


t1 = threading.Thread(target=_thread_outbound, args=(1,))
t2 = threading.Thread(target=_thread_outbound, args=(2,))
t1.start(); t2.start(); t1.join(); t2.join()
_d1_after = stock_of(G, DEPT1)
_success_cnt = sum(1 for v in _ob_res.values() if ok_code(v))
_denied_cnt = sum(1 for v in _ob_res.values() if v.get('code') == -1)
check('OUT-013 并发 deptid=D1 各出 60（结存 70 竞态窗口）：至多一笔成功，绝不负结存（守卫原子性）',
      _success_cnt <= 1 and _d1_after in (_d1_before, _d1_before - 60) and _d1_after >= 0
      and goods_num(G) == _d1_after + stock_of(G, CENTER) + stock_of(G, DEPT2),
      f'成功={_success_cnt} 业务拒={_denied_cnt} D1: {_d1_before}→{_d1_after} goods={goods_num(G)}'
      f'（D1=70 时串行一笔本可通过；并发若守卫非原子会双双放行致 D1=-50）')

# OUT-014 并发退库至超量（退库守卫读-判-写竞态，Top10 #1 风险模式）
_ck1_number = float(sql_one(f"SELECT number FROM bus_sales WHERE id='{CK1}'"))
_rb_res = {}


def _thread_return(n):
    try:
        c = Client('admin')
        _rb_res[n] = c.post_form('/outboundReturn/addOutboundReturn', {'id': CK1, 'number': 15,
                                                                        'remark': 'QA5P0并发退库'})
    except Exception as e:
        _rb_res[n] = {'code': -999, 'msg': str(e)[:120]}


t1 = threading.Thread(target=_thread_return, args=(1,))
t2 = threading.Thread(target=_thread_return, args=(2,))
t1.start(); t2.start(); t1.join(); t2.join()
_rb_total = float(sql_one(f"SELECT COALESCE(SUM(number),0) FROM bus_salesback WHERE goodsid={G} AND isdelete=0"))
_rb_success = sum(1 for v in _rb_res.values() if ok_code(v))
_rb_denied = sum(1 for v in _rb_res.values() if v.get('code') == -1)
check('OUT-014 并发退库各 15（可退量 20）：退库总量 ≤ 20（守卫竞态不放行超退）',
      _rb_total <= _ck1_number and _rb_success <= 2 and (_rb_success + _rb_denied) == 2,
      f'退库总量={_rb_total} ≤ 单量{_ck1_number} 成功={_rb_success} 业务拒={_rb_denied}')


# OUT-004 退库按原出库单 deptid 回加
_d1_before = stock_of(G, DEPT1)
_ctr_before = stock_of(G, CENTER)
_remaining = _ck1_number - _rb_total   # 剩余可退量（必 ≥5：单量20-已退≤15）
r = admin.post_form('/outboundReturn/addOutboundReturn', {'id': CK1, 'number': 5, 'remark': 'QA5P0退库'})
rt_dept = sql_one(f"SELECT IFNULL(deptid,'NULL') FROM bus_salesback WHERE goodsid={G} AND isdelete=0 ORDER BY id DESC LIMIT 1")
check('OUT-004 退库 5 按原单 deptid=D1 回加（中心仓不动）',
      _remaining >= 5 and ok_code(r) and stock_of(G, DEPT1) == _d1_before + 5
      and stock_of(G, CENTER) == _ctr_before and rt_dept == str(DEPT1),
      f'剩余可退={_remaining} D1: {_d1_before}→{stock_of(G, DEPT1)} 中心={stock_of(G, CENTER)} 退库单deptid={rt_dept}')

# OUT-011 无出库保存权限调用新增
r = dept1c.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 1, 'customerid': DEPT1,
                                                'deptid': DEPT1, 'salestime': ts(1999, 1, 9)})
check('OUT-011 低权账号（无 outbound 权限）出库写操作被 RBAC 拒', is_denied(r),
      f'msg={r.get("msg")}')

# OUT-012 领料员尝试删除出库单（探测写接口用不存在单据 ID）
r = dept1c.post_form('/outbound/deleteOutbound', {'id': 'CK999999'})
check('OUT-012 低权账号删出库被 RBAC 拒', is_denied(r), f'msg={r.get("msg")}')


# ------------------------------------------------------------------
section('阶段 ST · 盘点 P0（7 条）')


def build_stocktake(title):
    """建盘点单（全量快照），返回单据 id。"""
    r = admin.post_json('/stocktaking/addStocktaking', {'title': title, 'stockuser': 'qa5',
                                                        'remark': 'QA5P0自动化'})
    sid = sql_one(f"SELECT id FROM bus_stocktaking WHERE title='{title}' ORDER BY id DESC LIMIT 1")
    assert ok_code(r) and sid, f'建盘点单失败: {r}'
    return int(sid)


def item_of(sid, g):
    return sql_one(f"SELECT id FROM bus_stocktaking_item WHERE stocktakingid={sid} AND goodsid={g}")


def set_real(sid, g, real):
    r = admin.post_form('/stocktaking/updateRealNumber', {'id': sid, 'itemId': item_of(sid, g),
                                                           'realNumber': real})
    return r


def by_book(sid):
    return admin.post_form('/stocktaking/updateRealNumberByBook', {'id': sid})


def diff_of(sid, g):
    v = sql_one(f"SELECT diffnumber FROM bus_stocktaking_item WHERE stocktakingid={sid} AND goodsid={g}")
    return float(v) if v is not None else None


def stocktake_flows(g):
    return int(sql_one(f"SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id={g} AND change_type='STOCKTAKE'"))


# ST-001 标准快照盘点审核调账
_g1 = goods_num(G)
T1 = build_stocktake('QA5P0-T1标准调账')
_book1 = float(sql_one(f"SELECT booknumber FROM bus_stocktaking_item WHERE stocktakingid={T1} AND goodsid={G}"))
by_book(T1)
set_real(T1, G, _book1 - 5)
r = admin.post_form('/stocktaking/submitStocktaking', {'id': T1})
r2 = admin.post_form('/stocktaking/auditStocktaking', {'id': T1}, timeout=600)
check('ST-001 盘点调账：real=book-5 → diff=-5 库存-5 STOCKTAKE 流水（唯一调账入口）',
      ok_code(r) and ok_code(r2) and goods_num(G) == _g1 - 5 and diff_of(T1, G) == -5.0
      and stocktake_flows(G) >= 1,
      f'book={_book1} diff={diff_of(T1, G)} goods: {_g1}→{goods_num(G)} STOCKTAKE流水={stocktake_flows(G)}')

# ST-002 盘点期间有入库（period_delta 水位窗口补偿）
_g2 = goods_num(G)
T2 = build_stocktake('QA5P0-T2期间变动')
_book2 = float(sql_one(f"SELECT booknumber FROM bus_stocktaking_item WHERE stocktakingid={T2} AND goodsid={G}"))
r_in = admin.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                             'number': 20, 'inportprice': 5, 'inporttime': now_ms(),
                                             'paytype': '现金'})   # 真实时间：落在 (建单,提交] 窗口内
RK2 = sql_one(f"SELECT id FROM bus_inport WHERE goodsid={G} AND isdelete=0 AND inporttime > NOW() - INTERVAL 1 DAY ORDER BY id DESC LIMIT 1")
by_book(T2)
set_real(T2, G, _book2 + 15)   # 实盘 = book + 期间入库20 - 真实盘亏5
r = admin.post_form('/stocktaking/submitStocktaking', {'id': T2})
r2 = admin.post_form('/stocktaking/auditStocktaking', {'id': T2}, timeout=600)
check('ST-002 期间入库 +20 补偿后 diff=-5（水位窗口 (建单,提交] 左开右闭，不重复扣减）',
      ok_code(r_in) and ok_code(r) and ok_code(r2)
      and diff_of(T2, G) == -5.0 and goods_num(G) == _g2 + 15,
      f'book={_book2} 期间+20 diff={diff_of(T2, G)} goods: {_g2}→{goods_num(G)}'
      f'（若误判为盘盈+15 或漏补偿-20 即 FAIL）')

# ST-003 STOCKTAKE 流水自引用排除 + ST-007 重复审核 + ST-008 删已审核单（共用 T3）
_g3 = goods_num(G)
T3 = build_stocktake('QA5P0-T3自引用')
by_book(T3)   # real = book（当前账面，期间无其他操作）
r = admin.post_form('/stocktaking/submitStocktaking', {'id': T3})
r2 = admin.post_form('/stocktaking/auditStocktaking', {'id': T3}, timeout=600)
check('ST-003 第二张盘点 period_delta 排除上一张 STOCKTAKE 流水：real=book → diff=0 零调账',
      ok_code(r2) and diff_of(T3, G) == 0.0 and goods_num(G) == _g3,
      f'diff={diff_of(T3, G)} goods: {_g3}→{goods_num(G)}（若未排除自引用会错调 +5）')

r3 = admin.post_form('/stocktaking/auditStocktaking', {'id': T3})
check('ST-007 重复审核被拒（claimAudit 原子抢占，防双倍调账）',
      r3.get('code') != 200 and '重复' in str(r.get('msg', '')) + str(r3.get('msg', ''))
      and goods_num(G) == _g3,
      f'msg={r3.get("msg")} goods={goods_num(G)}')

_flows_before = stocktake_flows(G)
r4 = admin.post_form('/stocktaking/deleteStocktaking', {'id': T3})
_t3_left = sql_one(f"SELECT COUNT(*) FROM bus_stocktaking WHERE id={T3}")
check('ST-008 删已审核盘点单被拒（仅草稿可删）且 STOCKTAKE 流水保留（凭证红线）',
      r4.get('code') != 200 and _t3_left == '1' and stocktake_flows(G) == _flows_before,
      f'msg={r4.get("msg")} 单据仍在={_t3_left} STOCKTAKE流水={stocktake_flows(G)}')

# ST-012 盘点审核与并发入库竞争
_g4 = goods_num(G)
T4 = build_stocktake('QA5P0-T4并发')
by_book(T4)
set_real(T4, G, _book4 := float(sql_one(f"SELECT booknumber FROM bus_stocktaking_item WHERE stocktakingid={T4} AND goodsid={G}")) + 10)
r = admin.post_form('/stocktaking/submitStocktaking', {'id': T4})
_st_res = {}


def _thread_concurrent_audit():
    try:
        c = Client('admin')
        _st_res['audit'] = c.post_form('/stocktaking/auditStocktaking', {'id': T4}, timeout=600)
    except Exception as e:
        _st_res['audit'] = {'code': -999, 'msg': str(e)[:120]}


def _thread_concurrent_inport():
    try:
        c = Client('admin')
        _st_res['inport'] = c.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                                              'number': 20, 'inportprice': 5,
                                                              'inporttime': now_ms(), 'paytype': '现金'})
    except Exception as e:
        _st_res['inport'] = {'code': -999, 'msg': str(e)[:120]}


ta = threading.Thread(target=_thread_concurrent_audit)
tb = threading.Thread(target=_thread_concurrent_inport)
ta.start(); tb.start(); ta.join(); tb.join()
_g4_after = goods_num(G)
_sg, _ss, _neg = invariant()
check('ST-012 并发 audit ‖ 期间入库 +20：结果 ∈ 合法时序集合且恒等式①成立',
      ok_code(r) and ok_code(_st_res.get('audit', {})) and ok_code(_st_res.get('inport', {}))
      and _g4_after in (_g4 + 10, _g4 + 30) and _sg == _ss and _neg == '0',
      f'goods: {_g4}→{_g4_after} ∈ [{_g4 + 10}, {_g4 + 30}] audit={_st_res.get("audit", {}).get("code")} '
      f'inport={_st_res.get("inport", {}).get("code")} 恒等式={_sg == _ss}')

# ST-010 无 stocktaking:audit 权限审核 + 查看放行（收权不断可用性）
r = dept1c.post_form('/stocktaking/auditStocktaking', {'id': 999999})
r_view = dept1c.get('/stocktaking/loadAllStocktaking?page=1&limit=1')
check('ST-010 低权账号（有 view 无 audit）审核被拒且查看/列表放行（收权不断可用性）',
      is_denied(r) and not is_denied(r_view) and r_view.get('code') == 0,
      f'审核msg={r.get("msg")} 查看code={r_view.get("code")} total={r_view.get("count") or r_view.get("total")}')


# ------------------------------------------------------------------
section('阶段 TR · 调拨 P0（7 条）')

# TR-001 标准调拨
_c0, _d10 = stock_of(G, CENTER), stock_of(G, DEPT1)
r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': CENTER, 'tocustomerid': DEPT1,
                                              'items': [{'goodsid': int(G), 'number': 10}]})
TR1 = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid={CENTER} AND status=0 ORDER BY id DESC LIMIT 1")
r2 = admin.post_form('/transfer/executeTransfer', {'id': TR1})
check('TR-001 中心→D1 ×10：零和移库（bus_goods 不动，moveOut+moveIn 同事务）',
      ok_code(r) and ok_code(r2) and stock_of(G, CENTER) == _c0 - 10
      and stock_of(G, DEPT1) == _d10 + 10 and goods_num(G) == _c0 + _d10,
      f'中心: {_c0}→{stock_of(G, CENTER)} D1: {_d10}→{stock_of(G, DEPT1)} goods={goods_num(G)}')

# TR-005 转出不足整单回滚
_d1 = stock_of(G, DEPT1)
r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': DEPT1, 'tocustomerid': CENTER,
                                              'items': [{'goodsid': int(G), 'number': 99999}]})
TR2 = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid={DEPT1} AND status=0 ORDER BY id DESC LIMIT 1")
r2 = admin.post_form('/transfer/executeTransfer', {'id': TR2})
check('TR-005 超量调拨执行被拒且整单回滚（转出/转入余额零变化）',
      r2.get('code') != 200 and stock_of(G, DEPT1) == _d1
      and stock_of(G, CENTER) == _c0 - 10,
      f'msg={str(r2.get("msg"))[:60]} D1={stock_of(G, DEPT1)} 中心={stock_of(G, CENTER)}')

# TR-003a 待审核调拨单可删（bus_transfer 无逻辑删列，物理删除）
r = admin.post_form('/transfer/deleteTransfer', {'id': TR2})
_tr2_left = sql_one(f"SELECT COUNT(*) FROM bus_transfer WHERE id={TR2}")
check('TR-003a 待审核超量调拨单可删（库存本就未动）',
      ok_code(r) and _tr2_left == '0' and stock_of(G, DEPT1) == _d1,
      f'code={r.get("code")} 物理残留={_tr2_left} D1={stock_of(G, DEPT1)}')

# TR-003b 已执行调拨单拒删（凭证红线）
r = admin.post_form('/transfer/deleteTransfer', {'id': TR1})
_tr1_left = sql_one(f"SELECT COUNT(*) FROM bus_transfer WHERE id={TR1}")
check('TR-003b 已执行调拨单删除被拒（仅待审核可删，已执行单是部门分布凭证）',
      r.get('code') != 200 and _tr1_left == '1',
      f'msg={r.get("msg")} 单据仍在={_tr1_left}')

# TR-010 无调拨执行权限（qa_dept1 有 transfer:create 无 execute）
r = dept1c.post_form('/transfer/executeTransfer', {'id': 999999})
check('TR-010 低权账号（有 create 无 execute）执行调拨被 RBAC 拒', is_denied(r),
      f'msg={r.get("msg")}')

# TR-013 两笔调拨同时从同一部门转出（串行建单、并发执行，避免 tid 读取竞态）
_d1b = stock_of(G, DEPT1)
if _d1b >= 2:
    _n = round(_d1b * 0.6, 4)
    # 串行建两张待审核单
    r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': DEPT1, 'tocustomerid': DEPT2,
                                                  'items': [{'goodsid': int(G), 'number': _n}]})
    TR3A = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid={DEPT1} AND tocustomerid={DEPT2} AND status=0 ORDER BY id DESC LIMIT 1")
    r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': DEPT1, 'tocustomerid': CENTER,
                                                  'items': [{'goodsid': int(G), 'number': _n}]})
    TR3B = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid={DEPT1} AND tocustomerid={CENTER} AND status=0 ORDER BY id DESC LIMIT 1")
    _tr_res = {}

    def _thread_transfer(k, tid):
        try:
            c = Client('admin')
            _tr_res[k] = c.post_form('/transfer/executeTransfer', {'id': tid})
        except Exception as e:
            _tr_res[k] = {'code': -999, 'msg': str(e)[:80]}

    t1 = threading.Thread(target=_thread_transfer, args=('A', TR3A))
    t2 = threading.Thread(target=_thread_transfer, args=('B', TR3B))
    t1.start(); t2.start(); t1.join(); t2.join()
    _d1a = stock_of(G, DEPT1)
    _succ = sum(1 for v in _tr_res.values() if ok_code(v))
    _denied = sum(1 for v in _tr_res.values() if v.get('code') == -1)
    check('TR-013 并发两笔调拨各 0.6×D1：至多一笔成功，绝不超发（守卫原子性）',
          _succ <= 1 and _d1a in (_d1b, round(_d1b - _n, 4)) and _d1a >= 0
          and goods_num(G) == _d1a + stock_of(G, CENTER) + stock_of(G, DEPT2),
          f'成功={_succ} 业务拒={_denied} D1: {_d1b}→{_d1a} goods={goods_num(G)}')
else:
    check('TR-013 并发调拨（D1 结存不足，跳过）', False, f'D1={_d1b} 布局异常')

# TR-012 并发调拨+出库同一部门（串行建调拨单，再并发执行/出库）
_d1b = stock_of(G, DEPT1)
if _d1b >= 2:
    _n = round(_d1b * 0.6, 4)
    r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': DEPT1, 'tocustomerid': CENTER,
                                                  'items': [{'goodsid': int(G), 'number': _n}]})
    TR4 = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid={DEPT1} AND tocustomerid={CENTER} AND status=0 ORDER BY id DESC LIMIT 1")
    _mix_res = {}

    def _thread_mix_transfer():
        try:
            c = Client('admin')
            _mix_res['tr'] = c.post_form('/transfer/executeTransfer', {'id': TR4})
        except Exception as e:
            _mix_res['tr'] = {'code': -999, 'msg': str(e)[:80]}

    def _thread_mix_outbound():
        try:
            c = Client('admin')
            _mix_res['ob'] = c.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': int(_n),
                                                                    'customerid': DEPT1, 'deptid': DEPT1,
                                                                    'salestime': ts(1999, 1, 10)})
        except Exception as e:
            _mix_res['ob'] = {'code': -999, 'msg': str(e)[:80]}

    t1 = threading.Thread(target=_thread_mix_transfer)
    t2 = threading.Thread(target=_thread_mix_outbound)
    t1.start(); t2.start(); t1.join(); t2.join()
    _d1a = stock_of(G, DEPT1)
    _succ = sum(1 for k in ('tr', 'ob') if k in _mix_res and ok_code(_mix_res[k]))
    _denied = sum(1 for k in ('tr', 'ob') if k in _mix_res and _mix_res[k].get('code') == -1)
    check('TR-012 并发（调拨 D1→中心 0.6×D1 ‖ 出库 deptid=D1 0.6×D1）：至多一笔成功（守卫互斥）',
          _succ <= 1 and _d1a >= 0 and goods_num(G) == _d1a + stock_of(G, CENTER) + stock_of(G, DEPT2),
          f'成功={_succ} 业务拒={_denied} D1: {_d1b}→{_d1a} goods={goods_num(G)}')
else:
    check('TR-012 并发调拨+出库（D1 结存不足，跳过）', False, f'D1={_d1b} 布局异常')


# ------------------------------------------------------------------
section('阶段 XS · 跨模块 P0（3 条）')

# XS-002 删除被单据引用的商品主数据
r = admin.post_form('/goods/deleteGoods', {'id': G})
_alive = sql_one(f"SELECT COUNT(*) FROM bus_goods WHERE id={G} AND isdelete=0")
check('XS-002 删被引用商品被拒（凭证红线：单据是凭证，守卫含引用计数文案）',
      r.get('code') != 200 and _alive == '1',
      f'msg={str(r.get("msg"))[:150]}')

# XS-003 负结存全局核查
sg, ss, neg = invariant()
check('XS-003 全局无新增负结存', neg == '0', f'负结存行={neg}')

# XS-001 四模块混合操作后恒等式①
check('XS-001 混合操作后恒等式① Σstock == Σgoods',
      sg == ss, f'Σgoods={sg} Σstock={ss}')


# ------------------------------------------------------------------
section('阶段 Z · 清理与终态')

# Z1 API 删出库单（回滚）+ 取消退库单
for _ck in [row[0] for row in sql(f"SELECT id FROM bus_sales WHERE goodsid={G} AND isdelete=0")]:
    admin.post_form('/outbound/deleteOutbound', {'id': _ck})
for _rt in [row[0] for row in sql(f"SELECT id FROM bus_salesback WHERE goodsid={G} AND isdelete=0")]:
    admin.post_form('/outboundReturn/cancelOutboundReturn', {'id': _rt})
# Z2 API 删入库单（回滚，含期间变动窗口用的真实时间单）
for _rk in [row[0] for row in sql(f"SELECT id FROM bus_inport WHERE goodsid={G} AND isdelete=0")]:
    admin.post_form('/inport/deleteInport', {'id': _rk})

# Z3 末张盘点单调零（盘点是唯一调账入口）
_gz = goods_num(G)
if _gz != 0:
    T5 = build_stocktake('QA5P0-T5调零')
    by_book(T5)
    set_real(T5, G, 0)
    admin.post_form('/stocktaking/submitStocktaking', {'id': T5})
    r = admin.post_form('/stocktaking/auditStocktaking', {'id': T5}, timeout=600)
    check('Z3 末张盘点调零 goods→0', ok_code(r) and goods_num(G) == 0.0,
          f'code={r.get("code")} goods: {_gz}→{goods_num(G)}')
else:
    check('Z3 库存已为零（无需调零）', True, f'goods={_gz}')

# Z4 断言 API 可删口径单据已清（调拨/盘点明细属于凭证，下面物理清）
api_left = sql_one(
    f"SELECT (SELECT COUNT(*) FROM bus_inport WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_sales WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_outport WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_salesback WHERE goodsid={G} AND isdelete=0)")
check('Z4 API 可删口径单据已清（调拨/盘点凭证待物理清）', api_left == '0',
      f'残留={api_left}')
check('Z5 净额归零（goods=0 且 Σflows=0，可物理清）',
      goods_num(G) == 0.0 and flow_net(G) == 0.0,
      f'goods={goods_num(G)} Σflows={flow_net(G)}')

# 备份测试调拨/盘点单据后物理清
_bk_rows = []


def _backup_rows(table, key_col, key_str):
    if not key_str:
        return ''
    return subprocess.run(
        [MARIADB, '-h127.0.0.1', '-uroot', '-p123456', 'warehouse', '-N', '-B', '-e',
         f"SELECT * FROM {table} WHERE {key_col} IN ({key_str})"],
        capture_output=True, text=True, encoding='utf-8', errors='replace').stdout


_tid_str = ','.join(str(x[0]) for x in sql(f"SELECT DISTINCT transferid FROM bus_transfer_item WHERE goodsid={G}"))
if _tid_str:
    _bk_rows.append('-- bus_transfer\n' + _backup_rows('bus_transfer', 'id', _tid_str))
    _bk_rows.append('-- bus_transfer_item\n' + _backup_rows('bus_transfer_item', 'transferid', _tid_str))
    sql(f"DELETE FROM bus_transfer_item WHERE transferid IN ({_tid_str})")
    sql(f"DELETE FROM bus_transfer WHERE id IN ({_tid_str})")

_sid_str = ','.join(str(x[0]) for x in sql(f"SELECT DISTINCT stocktakingid FROM bus_stocktaking_item WHERE goodsid={G}"))
if _sid_str:
    _bk_rows.append('-- bus_stocktaking_watermark\n' + _backup_rows('bus_stocktaking_watermark', 'stocktakingid', _sid_str))
    _bk_rows.append('-- bus_stocktaking_item\n' + _backup_rows('bus_stocktaking_item', 'stocktakingid', _sid_str))
    _bk_rows.append('-- bus_stocktaking\n' + _backup_rows('bus_stocktaking', 'id', _sid_str))
    sql(f"DELETE FROM bus_stocktaking_watermark WHERE stocktakingid IN ({_sid_str})")
    sql(f"DELETE FROM bus_stocktaking_item WHERE stocktakingid IN ({_sid_str})")
    sql(f"DELETE FROM bus_stocktaking WHERE id IN ({_sid_str})")

with open(r'D:/Dwarehouse/backup/qa_p0_wms_deleted_docs_20261010.txt', 'w', encoding='utf-8') as f:
    f.write('\n\n'.join(_bk_rows))

for _t in ('bus_inport', 'bus_sales', 'bus_outport', 'bus_salesback'):
    sql(f"DELETE FROM {_t} WHERE goodsid={G}")
sql(f"DELETE FROM bus_stock_flow WHERE goods_id={G}")
sql(f"DELETE FROM bus_stock WHERE goods_id={G}")
sql(f"DELETE FROM bus_goods WHERE id={G} AND goodsname='QA5P0商品'")
check('Z6 测试数据物理清除（含备份 qa_p0_wms_deleted_docs_20261010.txt）',
      sql_one(f"SELECT COUNT(*) FROM bus_goods WHERE id={G}") == '0'
      and sql_one(f"SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id={G}") == '0',
      '商品+流水零残留')

sg, ss, neg = invariant()
check('Z7 终态：恒等式① + 无负结存', sg == ss and neg == '0',
      f'Σgoods={sg} Σstock={ss} 负结存={neg}')

# ====================================================================
print('\n' + '=' * 70)
n_pass = sum(1 for _, ok, _ in results if ok)
n_fail = len(results) - n_pass
print(f'P0 高危用例自动化实跑完成：{n_pass} PASS / {n_fail} FAIL（共 {len(results)} 项）')
print('=' * 70)
if n_fail:
    print('\nFAIL 明细：')
    for name, ok, detail in results:
        if not ok:
            print(f'  ✗ {name} — {detail}')
