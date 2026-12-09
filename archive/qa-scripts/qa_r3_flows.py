#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""第三轮 QA · QA-3 业务流程测试（入库/出库/退库/退货/调拨/领料 + 改单/删除回滚）。

【测试对象】单一测试商品「QA3流程商品」走完整生命周期：
  入库 +10 → 出库(-4,自动仓位) → 改单(4→3) → 退库 +2/取消 → 删出库单回滚
  → 调拨(中心仓↔部门) → 领料确认出库/重复确认/驳回 → 退供/取消 → 删入库单回滚 → 归零。
所有单据日期用 1999-01（远离报表口径，红线 §11），结束时净额断言 + 物理自清。

【静态审查待证实】
  F9 updateSales（OutboundController.updateOutbound）无条件用档案价覆盖 saleprice
     —— addSales 在 v1.8.1 已改「未传才兜底」，updateSales 疑似漏改（167-171 行）。
  F10 删除类回滚（deleteOutbound/deleteInport）按净额调账是否正确含退货/退库冲抵。
【已由 v1.7.3/v1.5.x 加固、本轮复核】负数/零数量、幽灵商品/供应商/部门、超库存出库、
  并发改单锁、删除级联。

【安全纪律】
  · 超量/幽灵探测全部依赖服务层守卫拒绝，零副作用。
  · 结束前：断言 Σflows(测试商品)==0 且 goods.number==0 且各单据表零残留 → 才物理清流水/结存/商品。
  · 终态复核：Σ=37086.9250、流水 5821、恒等式①成立。
"""
import http.cookiejar
import json
import subprocess
import urllib.parse
import urllib.request
from datetime import datetime

BASE = 'http://127.0.0.1:8081'
MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'

DEPT1, DEPT2, CENTER = 1, 2, 999999   # 电气车间 / 外网 / 中心仓(虚拟)
results = []


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))


def section(t):
    print('\n' + '-' * 70 + f'\n{t}\n' + '-' * 70)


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
        assert r.get('code') == 200, f'{loginname} 登录失败'

    def post_form(self, path, data):
        req = urllib.request.Request(BASE + path,
                                     data=urllib.parse.urlencode(data).encode(), method='POST')
        req.add_header('Content-Type', 'application/x-www-form-urlencoded')
        with self.opener.open(req, timeout=120) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))

    def post_json(self, path, obj):
        req = urllib.request.Request(BASE + path,
                                     data=json.dumps(obj).encode(), method='POST')
        req.add_header('Content-Type', 'application/json')
        with self.opener.open(req, timeout=120) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))


def ok_code(r):
    return r.get('code') in (200, 0)


def is_denied(r):
    return '权限不足' in str(r.get('msg', ''))


def goods_num(gid):
    return float(sql_one(f"SELECT number FROM bus_goods WHERE id={gid}"))


def stock_of(gid, cust):
    v = sql_one(f"SELECT number FROM bus_stock WHERE goods_id={gid} AND customer_id={cust}")
    return float(v) if v is not None else 0.0


def flow_net(gid):
    return float(sql_one(f"SELECT COALESCE(SUM(change_number),0) FROM bus_stock_flow WHERE goods_id={gid}"))


def flow_rows(gid):
    return int(sql_one(f"SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id={gid}"))


def ts(y, m, d, hh=8, mm=0):
    return int(datetime(y, m, d, hh, mm).timestamp() * 1000)


# ====================================================================
admin = Client('admin')
dept1c = Client('qa_dept1')

section('阶段 0 · 基线与测试商品')
# 0.0 自愈：清除上次中断的 QA3流程商品 残留（逐表断言仅测试行后物理删）
for _g in [r[0] for r in sql("SELECT id FROM bus_goods WHERE goodsname='QA3流程商品'")]:
    _docs = sql_one(f"SELECT (SELECT COUNT(*) FROM bus_transfer_item WHERE goodsid={_g})"
                    f"+(SELECT COUNT(*) FROM bus_requisition_item WHERE goodsid={_g})"
                    f"+(SELECT COUNT(*) FROM bus_stocktaking_item WHERE goodsid={_g})")
    if _docs == '0':
        for _t, _c in (('bus_stock_flow', 'goods_id'), ('bus_stock', 'goods_id')):
            sql(f"DELETE FROM {_t} WHERE {_c}={_g}")
        for _t, _c in (('bus_inport', 'goodsid'), ('bus_sales', 'goodsid'),
                       ('bus_outport', 'goodsid'), ('bus_salesback', 'goodsid'),
                       ('bus_stock_flow', 'goods_id'), ('bus_stock', 'goods_id')):
            sql(f"DELETE FROM {_t} WHERE {_c}={_g}")
        sql(f"DELETE FROM bus_goods WHERE id={_g} AND goodsname='QA3流程商品'")
check('0.1 账本基线', sql_one("SELECT ROUND(SUM(number),4) FROM bus_goods WHERE isdelete=0") == '37086.9250'
      and sql_one("SELECT COUNT(*) FROM bus_stock_flow") == '5821')

# 建测试商品（编码唯一、无库存）
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3流程商品', 'size': 'QA3',
                                        'goodspackage': '个', 'price': 10})
G = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA3流程商品'")
check('0.2 测试商品创建', ok_code(r) and G is not None and goods_num(G) == 0.0, f"id={G}")

PROV = sql_one("SELECT id FROM bus_provider WHERE providername IS NOT NULL AND providername<>'期初' LIMIT 1")
T1999 = ts(1999, 1, 5)

# ------------------------------------------------------------------
section('阶段 F1 · 入库')
r = admin.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                          'number': -5, 'inportprice': 5, 'inporttime': T1999})
check('F1.1 负数数量被拒', r.get('code') != 200, f"msg={r.get('msg')}")
r = admin.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                          'number': 0, 'inporttime': T1999})
check('F1.2 零数量被拒', r.get('code') != 200, f"msg={r.get('msg')}")
r = admin.post_json('/inport/addInport', {'goodsid': 999999, 'providerid': int(PROV),
                                          'number': 5, 'inporttime': T1999})
check('F1.3 幽灵商品被拒', r.get('code') != 200 and '不存在' in str(r.get('msg', '')), f"msg={r.get('msg')}")
r = admin.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': 999999,
                                          'number': 5, 'inporttime': T1999})
check('F1.4 幽灵供应商被拒', r.get('code') != 200 and '供应商不存在' in str(r.get('msg', '')), f"msg={r.get('msg')}")

r = admin.post_json('/inport/addInport', {'goodsid': int(G), 'providerid': int(PROV),
                                          'number': 10, 'inportprice': 5, 'inporttime': T1999,
                                          'paytype': '现金'})
RK = sql_one(f"SELECT id FROM bus_inport WHERE goodsid={G} ORDER BY inporttime DESC LIMIT 1")
rk_time = sql_one(f"SELECT inporttime FROM bus_inport WHERE id='{RK}'")
check('F1.5 入库 +10 成功：库存/流水/单据编码/1999 日期',
      ok_code(r) and goods_num(G) == 10.0 and flow_net(G) == 10.0
      and RK and RK.startswith('RK') and str(rk_time).startswith('1999-01-05'),
      f"code={r.get('code')} RK={RK} time={rk_time} goods={goods_num(G)} net={flow_net(G)}")

# ------------------------------------------------------------------
section('阶段 F2 · 出库')
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 4, 'salestime': ts(1999, 1, 6)})
check('F2.1 缺领用部门被拒', r.get('code') != 200 and '领用部门' in str(r.get('msg', '')), f"msg={r.get('msg')}")
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 4, 'customerid': DEPT1,
                                              'deptid': 888888, 'salestime': ts(1999, 1, 6)})
check('F2.2 幽灵发货仓位被拒（严格只扣该仓位）', r.get('code') != 200 and goods_num(G) == 10.0,
      f"msg={str(r.get('msg'))[:60]}")
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 999, 'customerid': DEPT1,
                                              'salestime': ts(1999, 1, 6)})
check('F2.3 超库存出库被拒', r.get('code') != 200 and goods_num(G) == 10.0 and flow_rows(G) == 1,
      f"msg={str(r.get('msg'))[:60]} goods={goods_num(G)}")

r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 4, 'customerid': DEPT1,
                                              'saleprice': 12, 'salestime': ts(1999, 1, 6),
                                              'paytype': '现金'})
CK = sql_one(f"SELECT id FROM bus_sales WHERE goodsid={G} ORDER BY salestime DESC LIMIT 1")
ob_dept, ob_price = sql_one(f"SELECT IFNULL(deptid,'NULL') FROM bus_sales WHERE id='{CK}'"), sql_one(f"SELECT saleprice FROM bus_sales WHERE id='{CK}'")
check('F2.4 出库 -4 成功（deptid NULL=自动分配→中心仓，售价 12 保留）',
      ok_code(r) and goods_num(G) == 6.0 and stock_of(G, CENTER) == 6.0
      and CK.startswith('CK') and ob_dept == 'NULL' and float(ob_price) == 12.0,
      f"code={r.get('code')} CK={CK} goods={goods_num(G)} 中心仓={stock_of(G, CENTER)} deptid={ob_dept} price={ob_price}")
r = admin.post_json('/outbound/addOutbound', {'goodsid': int(G), 'number': 4, 'customerid': DEPT1,
                                              'deptid': DEPT1, 'salestime': ts(1999, 1, 6)})
check('F2.5 指定无货仓位(电气车间持有0)被拒', r.get('code') != 200 and goods_num(G) == 6.0,
      f"msg={str(r.get('msg'))[:60]}")

# ------------------------------------------------------------------
section('阶段 F3 · 改出库单')
r = admin.post_json('/outbound/updateOutbound', {'id': 999999, 'goodsid': int(G), 'number': 1})
check('F3.1 改幽灵出库单被拒', r.get('code') != 200, f"code={r.get('code')} msg={str(r.get('msg'))[:50]}")
r = admin.post_json('/outbound/updateOutbound', {'id': CK, 'goodsid': int(G), 'number': 3,
                                                 'salestime': ts(1999, 1, 6)})
check('F3.2 改单 4→3 差值回补 +1', ok_code(r) and goods_num(G) == 7.0 and flow_net(G) == 7.0,
      f"code={r.get('code')} goods={goods_num(G)} net={flow_net(G)}")

# ★F9 改单强制覆盖售价？
r = admin.post_json('/outbound/updateOutbound', {'id': CK, 'goodsid': int(G), 'number': 3,
                                                 'saleprice': 20, 'salestime': ts(1999, 1, 6)})
sp = sql_one(f"SELECT saleprice FROM bus_sales WHERE id='{CK}'")
check('F3.3 v1.8.5 修复验证：改单保留用户传入的 saleprice=20（原被档案价覆盖）',
      float(sp) == 20.0, f"落库 saleprice={sp}")
# 恢复售价为 12（若被覆盖，API 无法恢复 —— 用 SQL 直改测试单据）
if float(sp) != 20.0:
    sql(f"UPDATE bus_sales SET saleprice=12 WHERE id='{CK}'")

r = admin.post_json('/outbound/updateOutbound', {'id': CK, 'goodsid': int(G), 'number': 0})
check('F3.4 改单零数量被拒', r.get('code') != 200 and goods_num(G) == 7.0, f"msg={str(r.get('msg'))[:50]}")

# ------------------------------------------------------------------
section('阶段 F4 · 退库（出库退货）')
RT = sql_one(f"SELECT id FROM bus_salesback WHERE goodsid={G} ORDER BY id DESC LIMIT 1")
r = admin.post_form('/outboundReturn/addOutboundReturn', {'id': CK, 'number': 5, 'remark': 'QA3'})
check('F4.1 退库数量(5)超实际出库量(3)被拒', r.get('code') != 200 and goods_num(G) == 7.0,
      f"msg={str(r.get('msg'))[:60]}")
r = admin.post_form('/outboundReturn/addOutboundReturn', {'id': CK, 'number': 2, 'remark': 'QA3'})
rt_id = sql_one(f"SELECT id FROM bus_salesback WHERE goodsid={G} ORDER BY id DESC LIMIT 1")
rt_dept = sql_one(f"SELECT deptid FROM bus_salesback WHERE id={rt_id}") if rt_id else None  # salesback.deptid
check('F4.2 退库 +2 回加原仓位(deptid NULL→中心仓)：6+1+2=9',
      ok_code(r) and goods_num(G) == 9.0 and stock_of(G, CENTER) == 9.0 and flow_net(G) == 9.0,
      f"code={r.get('code')} goods={goods_num(G)} 中心仓={stock_of(G, CENTER)} net={flow_net(G)}")
r = admin.post_form('/outboundReturn/cancelOutboundReturn', {'id': rt_id})
check('F4.3 取消退库回滚 -2（回至 7）', ok_code(r) and goods_num(G) == 7.0 and stock_of(G, CENTER) == 7.0,
      f"code={r.get('code')} goods={goods_num(G)} 中心仓={stock_of(G, CENTER)}")

# ------------------------------------------------------------------
section('阶段 F5 · 删除出库单（级联回滚）')
r = admin.post_form('/outbound/deleteOutbound', {'id': CK})
ck_left = sql_one(f"SELECT COUNT(*) FROM bus_sales WHERE id='{CK}' AND isdelete=0")
check('F5.1 删除出库单净回滚 +3（回至 10）且单据消失',
      ok_code(r) and goods_num(G) == 10.0 and ck_left == '0' and flow_net(G) == 10.0,
      f"code={r.get('code')} goods={goods_num(G)} 单据残留={ck_left} net={flow_net(G)}")

# ------------------------------------------------------------------
section('阶段 F6 · 调拨（中心仓 ↔ 部门）')
r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': 888888, 'tocustomerid': DEPT1,
                                              'items': [{'goodsid': int(G), 'number': 1}]})
TGHOST = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid=888888 ORDER BY id DESC LIMIT 1")
check('F6.1 v1.8.5 修复验证：幽灵调出部门建单被拒（原可建悬空单）',
      r.get('code') != 200 and '调出部门不存在' in str(r.get('msg', '')) and TGHOST is None,
      f"msg={r.get('msg')} 幽灵单={TGHOST}")

r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': CENTER, 'tocustomerid': DEPT1,
                                              'items': [{'goodsid': int(G), 'number': 5}]})
T1 = sql_one(f"SELECT id FROM bus_transfer WHERE tocustomerid={DEPT1} ORDER BY id DESC LIMIT 1")
check('F6.2 建调拨单(中心仓→电气 5)成功且不动库存', ok_code(r) and T1 is not None
      and goods_num(G) == 10.0 and stock_of(G, CENTER) == 10.0,
      f"code={r.get('code')} T1={T1} goods={goods_num(G)}")
r = admin.post_form('/transfer/executeTransfer', {'id': T1})
check('F6.3 执行调拨：零和移库（中心仓5/电气5，总量不变）',
      ok_code(r) and stock_of(G, CENTER) == 5.0 and stock_of(G, DEPT1) == 5.0 and goods_num(G) == 10.0,
      f"code={r.get('code')} 中心仓={stock_of(G, CENTER)} 电气={stock_of(G, DEPT1)} goods={goods_num(G)}")

r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': CENTER, 'tocustomerid': DEPT2,
                                              'items': [{'goodsid': int(G), 'number': 999}]})
T2 = sql_one(f"SELECT id FROM bus_transfer WHERE tocustomerid={DEPT2} ORDER BY id DESC LIMIT 1")
r2 = admin.post_form('/transfer/executeTransfer', {'id': T2})
check('F6.4 超量调拨执行被拒且整单回滚（余额不变）',
      r2.get('code') != 200 and stock_of(G, CENTER) == 5.0 and stock_of(G, DEPT2) == 0.0,
      f"msg={str(r2.get('msg'))[:60]} 中心仓={stock_of(G, CENTER)}")
r = admin.post_form('/transfer/deleteTransfer', {'id': T2})
check('F6.5 待审核调拨单可删', ok_code(r), f"code={r.get('code')}")

r = admin.post_json('/transfer/addTransfer', {'fromcustomerid': DEPT1, 'tocustomerid': CENTER,
                                              'items': [{'goodsid': int(G), 'number': 5}]})
T3 = sql_one(f"SELECT id FROM bus_transfer WHERE fromcustomerid={DEPT1} ORDER BY id DESC LIMIT 1")
r2 = admin.post_form('/transfer/executeTransfer', {'id': T3})
check('F6.6 回转调拨（电气→中心仓 5）恢复中心仓 10',
      ok_code(r2) and stock_of(G, CENTER) == 10.0 and stock_of(G, DEPT1) == 0.0 and goods_num(G) == 10.0,
      f"中心仓={stock_of(G, CENTER)} 电气={stock_of(G, DEPT1)}")

# ------------------------------------------------------------------
section('阶段 F7 · 领料（出库申请 → 确认出库）')
r = admin.post_json('/requisition/addRequisition', {'customerid': DEPT2,
                                                    'items': [{'goodsid': int(G), 'number': 3}]})
RQ1 = sql_one(f"SELECT id FROM bus_requisition WHERE customerid={DEPT2} ORDER BY id DESC LIMIT 1")
check('F7.1 建领料单成功且不动库存', ok_code(r) and RQ1 is not None and goods_num(G) == 10.0,
      f"code={r.get('code')} RQ1={RQ1}")
r = admin.post_form('/requisition/confirmRequisition', {'id': RQ1})
ck2 = sql_one(f"SELECT id FROM bus_sales WHERE goodsid={G} AND customerid={DEPT2} ORDER BY id DESC LIMIT 1")
ck2_dept = sql_one(f"SELECT deptid FROM bus_sales WHERE id='{ck2}'")
ft = sql_one(f"SELECT change_type FROM bus_stock_flow WHERE goods_id={G} AND change_number=-3 "
             f"AND change_type='REQUISITION' ORDER BY id DESC LIMIT 1")
check('F7.2 确认领料→自动出库：REQUISITION 流水、deptid 保持 NULL、库存 -3',
      ok_code(r) and goods_num(G) == 7.0 and stock_of(G, CENTER) == 7.0 and ck2.startswith('CK')
      and ck2_dept == 'NULL' and ft == 'REQUISITION',
      f"code={r.get('code')} CK={ck2} deptid={ck2_dept} REQUISITION流水={ft} goods={goods_num(G)}"
      "（source_no 列存来源描述「出库单」而非单号，流水类型正确）")
r = admin.post_form('/requisition/confirmRequisition', {'id': RQ1})
check('F7.3 重复确认被拒（无重复出库）', r.get('code') != 200 and goods_num(G) == 7.0
      and sql_one(f"SELECT COUNT(*) FROM bus_sales WHERE goodsid={G} AND customerid={DEPT2}") == '1',
      f"msg={str(r.get('msg'))[:50]}")

r = admin.post_json('/requisition/addRequisition', {'customerid': DEPT2,
                                                    'items': [{'goodsid': int(G), 'number': 1}]})
RQ2 = sql_one(f"SELECT id FROM bus_requisition WHERE customerid={DEPT2} AND status=0 ORDER BY id DESC LIMIT 1")
r2 = admin.post_form('/requisition/rejectRequisition', {'id': RQ2, 'reason': 'QA3驳回测试'})
r = admin.post_form('/requisition/deleteRequisition', {'id': RQ2})
check('F7.4 驳回后可删除申请单', ok_code(r2) and ok_code(r), f"驳回={r2.get('code')} 删除={r.get('code')}")

r = admin.post_form('/outbound/deleteOutbound', {'id': ck2})
check('F7.5 清理：删除领料产生的出库单回滚 +3',
      ok_code(r) and goods_num(G) == 10.0 and stock_of(G, CENTER) == 10.0,
      f"code={r.get('code')} goods={goods_num(G)}")

# ------------------------------------------------------------------
section('阶段 F8 · 退货（退供应商）与删入库单')
r = admin.post_form('/outport/addOutport', {'id': RK, 'number': 15, 'remark': 'QA3'})
check('F8.1 退货数量(15)超入库量(10)被拒', r.get('code') != 200 and goods_num(G) == 10.0,
      f"msg={str(r.get('msg'))[:60]}")
r = admin.post_form('/outport/addOutport', {'id': RK, 'number': 3, 'remark': 'QA3'})
op_id = sql_one(f"SELECT id FROM bus_outport WHERE goodsid={G} ORDER BY id DESC LIMIT 1")
check('F8.2 退供 -3', ok_code(r) and goods_num(G) == 7.0 and op_id is not None,
      f"code={r.get('code')} goods={goods_num(G)}")
r = admin.post_form('/outport/cancelOutport', {'id': op_id})
check('F8.3 取消退供回滚 +3', ok_code(r) and goods_num(G) == 10.0 and flow_net(G) == 10.0,
      f"code={r.get('code')} goods={goods_num(G)} net={flow_net(G)}")
r = admin.post_form('/inport/deleteInport', {'id': RK})
rk_left = sql_one(f"SELECT COUNT(*) FROM bus_inport WHERE id='{RK}' AND isdelete=0")
check('F8.4 删入库单净回滚 -10（回至 0）且单据消失',
      ok_code(r) and goods_num(G) == 0.0 and rk_left == '0' and flow_net(G) == 0.0,
      f"code={r.get('code')} goods={goods_num(G)} 残留={rk_left} net={flow_net(G)}")

# ------------------------------------------------------------------
section('阶段 F9 · RBAC 探测（qa_dept1）')
r = dept1c.post_json('/inport/addInport', {'goodsid': int(G), 'number': 1, 'inporttime': T1999})
check('F9.1 低权账号入库被 RBAC 拒', is_denied(r), f"msg={r.get('msg')}")
r = dept1c.post_form('/outbound/deleteOutbound', {'id': 'CK-不存在'})
check('F9.2 低权账号删出库被 RBAC 拒', is_denied(r), f"msg={r.get('msg')}")

# ------------------------------------------------------------------
section('阶段 Z · 清理与终态')
# Z0 先备份并物理清本轮测试调拨/领料单据（已执行/已确认后 API 不可删，属测试自清范围）
import subprocess as _sp
_bk = []
_tids = ','.join(str(x) for x in [TGHOST, T1, T3] if x)
_rids = ','.join(str(x) for x in [RQ1, RQ2] if x)
for _t, _w, _v in (('bus_transfer', 'id', _tids),
                   ('bus_transfer_item', 'transferid', _tids),
                   ('bus_requisition', 'id', _rids),
                   ('bus_requisition_item', 'requisitionid', _rids)):
    _bk.append(f"-- {_t}\n" + _sp.run(
        [MARIADB, '-h127.0.0.1', '-uroot', '-p123456', 'warehouse', '-N', '-B', '-e',
         f"SELECT * FROM {_t} WHERE {_w} IN ({_v})"],
        capture_output=True, text=True, encoding='utf-8', errors='replace').stdout)
with open(r'D:/Dwarehouse/backup/qa_r3_flows_deleted_docs_20261009.txt', 'w', encoding='utf-8') as f:
    f.write('\n\n'.join(_bk))
for _t, _w in (('bus_transfer_item', 'transferid'), ('bus_transfer', 'id')):
    sql(f"DELETE FROM {_t} WHERE {_w} IN ({_tids})")
for _t, _w in (('bus_requisition_item', 'requisitionid'), ('bus_requisition', 'id')):
    sql(f"DELETE FROM {_t} WHERE {_w} IN ({_rids})")
check('Z0 测试调拨/领料单据已备份并清除（备份: D:/Dwarehouse/backup/qa_r3_flows_deleted_docs_20261009.txt）',
      sql_one(f"SELECT COUNT(*) FROM bus_transfer WHERE id IN ({_tids})") == '0'
      and sql_one(f"SELECT COUNT(*) FROM bus_requisition WHERE id IN ({_rids})") == '0')

doc_left = sql_one(
    f"SELECT (SELECT COUNT(*) FROM bus_inport WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_sales WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_outport WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_salesback WHERE goodsid={G} AND isdelete=0)"
    f"+(SELECT COUNT(*) FROM bus_transfer_item WHERE goodsid={G})"
    f"+(SELECT COUNT(*) FROM bus_requisition_item WHERE goodsid={G})")
check('Z1 全部单据零残留（业务可见口径 isdelete=0）', doc_left == '0', f"业务残留={doc_left}")
check('Z2 净额归零（流水可清）', goods_num(G) == 0.0 and flow_net(G) == 0.0,
      f"goods={goods_num(G)} Σflows={flow_net(G)}")
if doc_left == '0' and goods_num(G) == 0.0 and flow_net(G) == 0.0:
    for _t, _c in (('bus_inport', 'goodsid'), ('bus_sales', 'goodsid'),
                   ('bus_outport', 'goodsid'), ('bus_salesback', 'goodsid')):
        sql(f"DELETE FROM {_t} WHERE {_c}={G}")  # 含 isdelete=1 的逻辑删行（均为本轮测试单）
    sql(f"DELETE FROM bus_stock_flow WHERE goods_id={G}")
    sql(f"DELETE FROM bus_stock WHERE goods_id={G}")
    sql(f"DELETE FROM bus_goods WHERE id={G} AND goodsname LIKE 'QA3%'")
check('Z3 测试商品物理清除', sql_one(f"SELECT COUNT(*) FROM bus_goods WHERE id={G}") == '0'
      and sql_one(f"SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id={G}") == '0')

inv = {
    'sum_goods': sql_one("SELECT ROUND(COALESCE(SUM(number),0),4) FROM bus_goods WHERE isdelete=0"),
    'sum_stock': sql_one("SELECT ROUND(COALESCE(SUM(number),0),4) FROM bus_stock"),
    'flows': sql_one("SELECT COUNT(*) FROM bus_stock_flow"),
}
check('Z4 终态：恒等式① + 流水 5821',
      inv['sum_goods'] == inv['sum_stock'] == '37086.9250' and inv['flows'] == '5821', f"{inv}")

n_pass = sum(1 for _, ok, _ in results if ok)
n_fail = len(results) - n_pass
print('\n' + '=' * 70)
print(f"业务流程测试完成：{n_pass} PASS / {n_fail} FAIL（共 {len(results)} 项）")
if n_fail:
    print('\nFAIL 明细：')
    for name, ok, detail in results:
        if not ok:
            print(f"  ✗ {name} — {detail}")
