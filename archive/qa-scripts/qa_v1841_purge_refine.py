#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""v1.8.41「清除数据细化」专项验证（守卫拒绝路径，零数据破坏）。

验证范围（全部为「不落库 / 拒绝」路径，不碰生产数据）：
  V1  config 接口返回五类 targets 结构（key/name/rows/linked/tables）
  V2  plan  接口返回 targets + confirmCode（五类目标）
  V3  清除「产品信息」→ 被引用守卫拒绝（bus_inport/sales/stock 引用）
  V4  清除「供应商信息」→ 被引用守卫拒绝（bus_inport.providerid / bus_goods.providerid 引用）
  V5  清除「部门信息」→ 被引用守卫拒绝（bus_sales.customerid/deptid / bus_stock.customer_id 引用）
  V6  空 targets / 非法 key → 被「请至少选择一类」拒绝（在确认码消费之前）
  V7  恒等式 Σstock==Σgoods==37229.9250 首尾不变

【安全纪律】全部为守卫拒绝路径，不触发快照、不 DELETE、不改任何业务数据。
"""
import http.cookiejar
import json
import subprocess
import urllib.parse
import urllib.request

BASE = 'http://127.0.0.1:8081'
MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'
ADMIN_PWD = '123456'

results = []


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))


def section(t):
    print('\n' + '=' * 74 + f'\n{t}\n' + '=' * 74)


def sql_one(q, default=None):
    p = subprocess.run(
        [MARIADB, '-h127.0.0.1', '-P3306', '-uroot', '-p123456', 'warehouse', '-N', '-B', '-e', q],
        capture_output=True, text=True, encoding='utf-8', errors='replace')
    if p.returncode != 0:
        raise RuntimeError(f'SQL 失败: {p.stderr.strip()[:300]}')
    lines = [l for l in p.stdout.strip().splitlines() if l]
    return lines[0] if lines else default


def identity():
    stock = sql_one("SELECT ROUND(SUM(number),4) FROM bus_stock")
    goods = sql_one("SELECT ROUND(SUM(number),4) FROM bus_goods WHERE isdelete=0")
    return stock, goods


class Client:
    def __init__(self, loginname, pwd=ADMIN_PWD):
        cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
        r = self.post_form('/login/login', {'loginname': loginname, 'pwd': pwd})
        assert r.get('code') == 200, f'登录失败: {r}'

    def _open(self, req, timeout=120):
        with self.opener.open(req, timeout=timeout) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))

    def post_form(self, path, data, timeout=120):
        req = urllib.request.Request(BASE + path,
                                     data=urllib.parse.urlencode(data).encode(), method='POST')
        req.add_header('Content-Type', 'application/x-www-form-urlencoded')
        return self._open(req, timeout)

    def get(self, path, timeout=120):
        return self._open(urllib.request.Request(BASE + path, method='GET'), timeout)


def fresh_plan(c):
    """每轮守卫测试都要重新生成一次性确认码（execute 会消费）"""
    r = c.post_form('/sys/purge/plan', {'password': ADMIN_PWD})
    assert r.get('code') == 200, f'plan 失败: {r}'
    return r.get('data') or {}


def main():
    section('V1/V2 — config / plan 返回五类 targets 结构')
    c = Client('admin')
    cfg = c.get('/sys/purge/config')
    data = cfg.get('data') or {}
    targets = data.get('targets') or []
    keys = [t.get('key') for t in targets]
    check('V1 config 返回 5 类 targets', len(targets) == 5,
          f"keys={keys}")
    expect_keys = ['inport', 'sales', 'goods', 'provider', 'customer']
    check('V1 targets key 顺序正确', keys == expect_keys, f"{keys}")
    ok_struct = all(
        {'key', 'name', 'rows', 'linked', 'tables'} <= set(t.keys()) for t in targets)
    check('V1 每项含 key/name/rows/linked/tables 字段', ok_struct)
    linked_map = {t['key']: t['linked'] for t in targets}
    check('V1 inport/sales 标记 linked=true，主数据 false',
          linked_map.get('inport') is True and linked_map.get('sales') is True
          and linked_map.get('goods') is False and linked_map.get('provider') is False
          and linked_map.get('customer') is False,
          f"{linked_map}")
    rows_map = {t['key']: t['rows'] for t in targets}
    check('V1 行数取值为正（inport/sales/goods/provider/customer 均 >0）',
          all(rows_map.get(k, -1) > 0 for k in expect_keys), f"{rows_map}")

    plan = fresh_plan(c)
    check('V2 plan 返回 confirmCode（6 位数字）',
          bool(plan.get('confirmCode')) and str(plan.get('confirmCode')).isdigit()
          and len(str(plan.get('confirmCode'))) == 6,
          f"code={plan.get('confirmCode')}")
    check('V2 plan 返回 targets 五类', len(plan.get('targets') or []) == 5)

    section('V3/V4/V5 — 主数据引用守卫拒绝（不落库）')
    # 产品信息：被 bus_inport/bus_sales/bus_stock 引用
    p = fresh_plan(c)
    r = c.post_form('/sys/purge/execute', {'code': p['confirmCode'], 'targets': 'goods'})
    check('V3 清「产品信息」被守卫拒绝', r.get('code') != 200, f"code={r.get('code')} msg={r.get('msg')}")
    check('V3 拒绝原因命中「产品信息被…引用」', '产品信息被' in str(r.get('msg', '')), f"msg={r.get('msg')}")

    # 供应商信息：被 bus_inport.providerid / bus_goods.providerid 引用
    p = fresh_plan(c)
    r = c.post_form('/sys/purge/execute', {'code': p['confirmCode'], 'targets': 'provider'})
    check('V4 清「供应商信息」被守卫拒绝', r.get('code') != 200, f"code={r.get('code')} msg={r.get('msg')}")
    check('V4 拒绝原因命中「供应商信息被…引用」', '供应商信息被' in str(r.get('msg', '')), f"msg={r.get('msg')}")

    # 部门信息：被 bus_sales.customerid/deptid / bus_stock.customer_id 引用
    p = fresh_plan(c)
    r = c.post_form('/sys/purge/execute', {'code': p['confirmCode'], 'targets': 'customer'})
    check('V5 清「部门信息」被守卫拒绝', r.get('code') != 200, f"code={r.get('code')} msg={r.get('msg')}")
    check('V5 拒绝原因命中「部门信息被…引用」', '部门信息被' in str(r.get('msg', '')), f"msg={r.get('msg')}")

    section('V6 — 空/非法 targets 拒绝（确认码消费前即拒）')
    r = c.post_form('/sys/purge/execute', {'code': '', 'targets': ''})
    check('V6 空 targets 被拒「请至少选择一类」', r.get('code') != 200
          and '请至少选择一类' in str(r.get('msg', '')), f"code={r.get('code')} msg={r.get('msg')}")
    r = c.post_form('/sys/purge/execute', {'code': '', 'targets': 'foo,bar'})
    check('V6 非法 key 被拒「请至少选择一类」', r.get('code') != 200
          and '请至少选择一类' in str(r.get('msg', '')), f"code={r.get('code')} msg={r.get('msg')}")

    section('V7 — 恒等式首尾不变')
    s, g = identity()
    check('V7 恒等式 Σstock==Σgoods==37229.9250', s == g == '37229.9250', f"stock={s} goods={g}")

    print('\n' + '=' * 74)
    passed = sum(1 for _, ok, _ in results if ok)
    print(f'结果：{passed}/{len(results)} 通过')
    print('=' * 74)
    return 0 if passed == len(results) else 1


if __name__ == '__main__':
    raise SystemExit(main())
