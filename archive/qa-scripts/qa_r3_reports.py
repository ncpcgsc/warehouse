#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""第三轮 QA · QA-4 报表统计核对（接口返回 vs 独立 SQL 复算）。

【核对窗口】2026-09（真实业务数据月）+ 2026-01（期初单据集中月，2122 条 / ¥290.8 万）。

【静态审查待证实】
  F12 queryInportAnalysis / queryInportGoodsAnalysis / queryProviderPurchaseSummary
      未排除 paytype='期初'（v1.5.9 仅月度汇总 queryMonthlyPurchaseSummary 排除了，
      且用的是 NULL 安全写法 IFNULL(paytype,'')<>'期初'）→ 期初 ¥290.8 万混入采购分析。
  F13 queryInportCostAnalysis（profitAnalysis 成本侧）同样未排除期初 → 1 月利润被期初扭曲。
【复验已知】profitAnalysis type=year/quarter 不传日期返回全 0（红线 §12 P3，只记录不修）。
"""
import http.cookiejar
import json
import subprocess
import urllib.parse
import urllib.request

BASE = 'http://127.0.0.1:8081'
MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'
results = []


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))


def section(t):
    print('\n' + '-' * 70 + f'\n{t}\n' + '-' * 70)


def sql_one(q, default=None):
    p = subprocess.run(
        [MARIADB, '-h127.0.0.1', '-P3306', '-uroot', '-p123456', 'warehouse', '-N', '-B', '-e', q],
        capture_output=True, text=True, encoding='utf-8', errors='replace')
    if p.returncode != 0:
        raise RuntimeError(f'SQL 失败: {p.stderr.strip()[:300]}\n{q[:200]}')
    r = [l.split('\t') for l in p.stdout.strip().splitlines() if l]
    return r[0][0] if r and r[0] else default


class Client:
    def __init__(self, loginname, pwd='123456'):
        cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
        r = self.post_form('/login/login', {'loginname': loginname, 'pwd': pwd})
        assert r.get('code') == 200

    def post_form(self, path, data):
        req = urllib.request.Request(BASE + path,
                                     data=urllib.parse.urlencode(data).encode(), method='POST')
        req.add_header('Content-Type', 'application/x-www-form-urlencoded')
        with self.opener.open(req, timeout=180) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))

    def get(self, path):
        with self.opener.open(BASE + path, timeout=180) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))


admin = Client('admin')
QS = urllib.parse.quote

# ====================================================================
section('阶段 R1 · 采购分析（inportAnalysis）与期初混入')
r = admin.get(f'/report/inportAnalysis?type=custom&startDate=2026-01-01&endDate=2026-01-31')
api_total = sum(float(v) for v in (r.get('values') or []))
gt_all = float(sql_one("SELECT ROUND(COALESCE(SUM(inportprice*number),0),2) FROM bus_inport "
                       "WHERE isdelete=0 AND inporttime>='2026-01-01' AND inporttime<'2026-02-01'"))
gt_no_qc = float(sql_one("SELECT ROUND(COALESCE(SUM(inportprice*number),0),2) FROM bus_inport "
                         "WHERE isdelete=0 AND inporttime>='2026-01-01' AND inporttime<'2026-02-01' "
                         "AND IFNULL(paytype,'')<>'期初'"))
check('R1.1 接口总额 = SQL 不含期初复算（v1.8.5 起口径）', abs(api_total - gt_no_qc) < 0.01,
      f"api={api_total:.2f} sql_不含期初={gt_no_qc:.2f}（sql_全量={gt_all:.2f} 备查）")
check('R1.2 v1.8.5 修复验证：期初 ¥290.8 万已从采购分析排除（原混入）',
      abs(api_total - gt_no_qc) < 0.01 and gt_all - gt_no_qc > 2900000,
      f"api={api_total:.2f} 不含期初={gt_no_qc:.2f} 期初贡献={gt_all - gt_no_qc:.2f}")

# ------------------------------------------------------------------
section('阶段 R2 · 利润分析（profitAnalysis）与期初扭曲')
r = admin.get(f'/report/profitAnalysis?type=custom&startDate=2026-01-01&endDate=2026-01-31')
cost_total = sum(float(v) for v in (r.get('inportValues') or []))
rev_total = sum(float(v) for v in (r.get('outboundValues') or []))
gt_cost_no_qc = gt_no_qc
gt_rev = float(sql_one("SELECT ROUND(COALESCE(SUM(saleprice*number),0),2) FROM bus_sales "
                       "WHERE isdelete=0 AND salestime>='2026-01-01' AND salestime<'2026-02-01'"))
check('R2.1 收入侧 = SQL 复算', abs(rev_total - gt_rev) < 0.01,
      f"api={rev_total:.2f} sql={gt_rev:.2f}")
check('R2.2 v1.8.5 修复验证：利润分析成本侧已排除期初（原 ¥290.8 万混入扭曲利润）',
      abs(cost_total - gt_cost_no_qc) < 0.01,
      f"api成本={cost_total:.2f} 不含期初成本={gt_cost_no_qc:.2f}")

# ------------------------------------------------------------------
section('阶段 R3 · 出库分析（outboundAnalysis）2026-09 独立复算')
r = admin.get(f'/report/outboundAnalysis?type=custom&startDate=2026-09-01&endDate=2026-09-30')
api_out = sum(float(v) for v in (r.get('values') or []))
gt_out = float(sql_one("SELECT ROUND(COALESCE(SUM(saleprice*number),0),2) FROM bus_sales "
                       "WHERE isdelete=0 AND salestime>='2026-09-01' AND salestime<'2026-10-01'"))
check('R3.1 出库分析 = SQL 复算（含 isdelete/日期边界）', abs(api_out - gt_out) < 0.01,
      f"api={api_out:.2f} sql={gt_out:.2f}")

r = admin.get(f'/report/outboundGoodsAnalysis?type=custom&startDate=2026-09-01&endDate=2026-09-30')
rows = r.get('data') or []
api_og = sum(float(x.get('totalAmount') or x.get('total') or 0) for x in rows)
gt_og = gt_out
check('R3.2 出库商品分析合计 = SQL 复算', abs(api_og - gt_og) < 0.05,
      f"api={api_og:.2f} sql={gt_og:.2f} 行数={len(rows)}")

# ------------------------------------------------------------------
section('阶段 R4 · 月度汇总（monthlySummary）滚动与期初口径')
r = admin.get('/report/monthlySummary?year=2026')
dl = r.get('dataList') or r.get('data') or []
jan = next((x for x in dl if str(x.get('yearMonth')) == '2026-01' and not x.get('opening')), None)
keys = list(dl[0].keys()) if dl else []
jan_purchase = None
for k in ('purchaseAmount', 'inportAmount', 'totalPurchase', 'purchase'):
    if jan and k in jan:
        jan_purchase = float(jan[k]); break
gt_jan_no_qc = gt_no_qc
if jan_purchase is not None:
    check('R4.1 月度汇总 1 月采购额不含期初（v1.5.9 口径在位）',
          abs(jan_purchase - gt_jan_no_qc) < 0.05,
          f"api={jan_purchase:.2f} sql_不含期初={gt_jan_no_qc:.2f} 行键={keys}")
else:
    check('R4.1 月度汇总 1 月采购额字段可读', False, f"行键={keys} 1月行={jan}")

# 滚动累计独立复算：inv_m = 期初 + Σ(入-出-退货+退库)（对每月最后一行验证 12 月/最新月）
gt_ret = float(sql_one("SELECT ROUND(COALESCE(SUM(outportprice*number),0),2) FROM bus_outport WHERE isdelete=0")) if \
    sql_one("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='warehouse' "
            "AND table_name='bus_outport' AND column_name='outportprice'") == '1' else None
check('R4.2 期初金额行存在（openingAmount）',
      r.get('openingAmount') is not None or any('期初' in str(x) for x in dl[:2]),
      f"openingAmount={r.get('openingAmount')} 首行={dl[0] if dl else None}")

# ------------------------------------------------------------------
section('阶段 R5 · 供应商/部门汇总 2026-09')
r = admin.get('/report/providerPurchaseSummary?year=2026&month=09')
pv = r.get('detail') or r.get('data') or r.get('rows') or []
if not pv and isinstance(r, dict):
    for k, v in r.items():
        if isinstance(v, list) and v and isinstance(v[0], dict):
            pv = v; break
api_p = sum(float(x.get('totalAmount') or x.get('total') or 0) for x in pv)
gt_p = float(sql_one("SELECT ROUND(COALESCE(SUM(inportprice*number),0),2) FROM bus_inport "
                     "WHERE isdelete=0 AND inporttime>='2026-09-01' AND inporttime<'2026-10-01'"))
check('R5.1 供应商采购汇总(2026-09) = SQL 复算', abs(api_p - gt_p) < 0.05,
      f"api={api_p:.2f} sql={gt_p:.2f} 行数={len(pv)}")
qc_row = [x for x in pv if str(x.get('providerName') or x.get('providername') or '') == '期初']
check('R5.2 2026-09 无期初供应商行（期初单据全在 1 月）', len(qc_row) == 0,
      f"期初行={qc_row[:1]}")

r = admin.get('/report/deptOutboundSummary?year=2026&month=09')
dv = r.get('detail') or []
if not dv:
    for k, v in r.items():
        if isinstance(v, list) and v and isinstance(v[0], dict):
            dv = v; break
api_d = sum(float(x.get('totalAmount') or x.get('total') or 0) for x in dv)
gt_d = float(sql_one("SELECT ROUND(COALESCE(SUM(saleprice*number),0),2) FROM bus_sales "
                     "WHERE isdelete=0 AND salestime>='2026-09-01' AND salestime<'2026-10-01'"))
check('R5.3 部门出库汇总(2026-09) = SQL 复算', abs(api_d - gt_d) < 0.05,
      f"api={api_d:.2f} sql={gt_d:.2f} 行数={len(dv)}")

# ------------------------------------------------------------------
section('阶段 R6 · 库存报表（inventoryReport）与统一查询')
r = admin.get('/report/inventoryReport?page=1&limit=500')
ir = r.get('data') or []
ir_total = sum(float(x.get('stockAmount') or 0) for x in ir)
ir_cnt = r.get('count')
gt_cnt = sql_one("SELECT COUNT(*) FROM bus_goods WHERE isdelete=0")
check('R6.1 库存报表 count = 未删除商品数', str(ir_cnt) == str(gt_cnt),
      f"count={ir_cnt} goods={gt_cnt} 本页行={len(ir)}")

r = admin.get(f'/report/unifiedQuery?startDate=2026-09-01&endDate=2026-09-30&page=1&limit=20')
uq = r.get('data') or []
uq_cnt = r.get('count')
check('R6.2 统一查询返回结构有效（count/data 同源）',
      uq_cnt is not None and isinstance(uq, list), f"count={uq_cnt} 首页行={len(uq)}")

# ------------------------------------------------------------------
section('阶段 R7 · 已知 P3 缺口复验与边界')
r = admin.get('/report/profitAnalysis?type=year')
vals = [float(v) for v in (r.get('profitValues') or [])]
check('R7.1 已知 P3 复验：type=year 不传日期 → 利润全 0 且不报错',
      r.get('code') is None and all(v == 0 for v in vals),
      f"profitValues 非零项={sum(1 for v in vals if v != 0)}（P3 接口层缺口，红线 §12 待业务确认）")
r = admin.get('/report/inportAnalysis?type=custom')
check('R7.2 type=custom 缺日期参数的行为（观察）', True,
      f"resp_keys={list(r.keys())[:6] if isinstance(r, dict) else type(r).__name__}")
r = admin.get('/report/inportAnalysis?type=quarter&startDate=2026-07-01&endDate=2026-09-30')
q_total = sum(float(v) for v in (r.get('values') or []))
q_labels = r.get('labels') or []
gt_q = float(sql_one("SELECT ROUND(COALESCE(SUM(inportprice*number),0),2) FROM bus_inport "
                     "WHERE isdelete=0 AND inporttime>='2026-07-01' AND inporttime<'2026-10-01'"))
check('R7.3 v1.8.5 修复验证：quarter 按查询窗口月份填标签（Q3 → 7/8/9 月，原按系统季度恒空图）',
      abs(q_total - gt_q) < 0.01 and '7月' in q_labels and '9月' in q_labels,
      f"api={q_total:.2f} sql={gt_q:.2f} labels={q_labels}")

# ------------------------------------------------------------------
n_pass = sum(1 for _, ok, _ in results if ok)
n_fail = len(results) - n_pass
print('\n' + '=' * 70)
print(f"报表核对完成：{n_pass} PASS / {n_fail} FAIL（共 {len(results)} 项）")
if n_fail:
    print('\nFAIL 明细：')
    for name, ok, detail in results:
        if not ok:
            print(f"  ✗ {name} — {detail}")
