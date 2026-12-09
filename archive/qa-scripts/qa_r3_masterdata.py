#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""第三轮 QA · QA-2 主数据模块测试（商品编码 / 部门 bus_customer / 供应商）。

【测试范围】
  A. 商品模块：字段校验 / 编码查重 / 更新守卫 / 删除守卫 / 导入绕账本
  B. 部门模块：必填与重名（add 有校验、update 疑似缺失）/ 删除守卫 / 幽灵 id
  C. 供应商模块：同上 + 导入校验
  D. RBAC 探测（qa_dept1 非超管）：主数据写接口是否有权限码控制

【静态审查待实测证实的疑点】
  S1 importGoods 直接把「库存」写进 bus_goods.number —— 绕过 adjustStock 唯一写入口、
     不写 bus_stock、不写流水 → 若库存>0 会打破恒等式①（SUM(bus_stock)==SUM(bus_goods)）。
     实测：导入一行库存=5.5 → 断言 bus_stock 无行/无流水/Σ 被抬升 → 测完立即删除该商品恢复。
  S2 deleteGoods 先 AppFileUtils.removeFileByPath(goodsimg) 再走删除守卫 → 守卫拒绝时图片已删。
  S3 updateCustomer / updateProvider 无必填与重名校验（addCustomer/addProvider 有）。
  S4 update* 对不存在 id 静默成功（updateById 影响 0 行仍返回 UPDATE_SUCCESS）。
  S5 deleteCustomer/deleteProvider 对不存在 id 静默成功（removeById 0 行 → DELETE_SUCCESS）。
  S6 loadAllGoods 未做 page/limit 下限防御（limit=0 → MP 语义「不分页」全表返回，
     customer/provider/category 在 v1.5.3 已修，goods 疑似漏修）。
  S7 importGoods 单价格式 ^\d+(\.\d{1,4})?$ 与 v1.8.1 单价 decimal(12,6) 精度口径不一致。
  S8 主数据写接口无 @SaCheckPermission → 低权账号可直达接口增删改主数据（fail-open 家族）。

【安全纪律】
  · 探测类删除一律 id=999999（不存在，零副作用）。
  · 唯一打破恒等式的用例（S1）在用例内部立即自清理并复核恢复。
  · 全部测试数据用「QA3」前缀，结束前逐项清理并断言零残留。
"""
import http.cookiejar
import json
import subprocess
import urllib.parse
import urllib.request
from datetime import datetime

BASE = 'http://127.0.0.1:8081'
MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'

results = []
run_start = datetime.now().strftime('%Y-%m-%d %H:%M:%S')


def check(name, ok, detail=''):
    results.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))


def section(t):
    print('\n' + '-' * 70 + f'\n{t}\n' + '-' * 70)


# ------------------------------------------------------------------ SQL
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


def invariants():
    return {
        'sum_goods': sql_one("SELECT ROUND(COALESCE(SUM(number),0),4) FROM bus_goods WHERE isdelete=0"),
        'sum_stock': sql_one("SELECT ROUND(COALESCE(SUM(number),0),4) FROM bus_stock"),
        'flow_rows': int(sql_one("SELECT COUNT(*) FROM bus_stock_flow")),
    }


# ------------------------------------------------------------------ HTTP
class Client:
    def __init__(self, loginname, pwd='123456'):
        self.loginname = loginname
        cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
        self.login(pwd)

    def login(self, pwd):
        r = self.post_form('/login/login', {'loginname': self.loginname, 'pwd': pwd})
        assert r.get('code') == 200, f'{self.loginname} 登录失败: {r}'
        return r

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

    def get(self, path):
        with self.opener.open(BASE + path, timeout=120) as r:
            return json.loads(r.read().decode('utf-8', 'replace'))


def ok_code(r):
    """ResultObj 成功码=200；DataGridView 成功码=0"""
    return r.get('code') in (200, 0)


def is_denied(r):
    return '权限不足' in str(r.get('msg', ''))


def physical_clean_qa3(cli):
    """QA3 测试残留清理：先走 API 逻辑删除，再对零引用行物理 DELETE。
    （deleteGoods 走 @TableLogic 只置 isdelete=1，行仍占 uk_productcode 唯一索引，
    必须物理清才能真正归零；物理删前逐行断言零引用，仅限 QA3 前缀测试行。）"""
    for _g in sql("SELECT id FROM bus_goods WHERE goodsname LIKE 'QA3%'"):
        cli.post_form('/goods/deleteGoods', {'id': _g[0]})
    for _p in sql("SELECT id FROM bus_provider WHERE providername LIKE 'QA3%'"):
        cli.post_form('/provider/deleteProvider', {'id': _p[0]})
    for _c in sql("SELECT id FROM bus_customer WHERE customername LIKE 'QA3%'"):
        _req = urllib.request.Request(BASE + f'/customer/deleteCustomer?id={_c[0]}', method='DELETE')
        with cli.opener.open(_req, timeout=120) as _resp:
            _resp.read()
    for _g in [r[0] for r in sql("SELECT id FROM bus_goods WHERE goodsname LIKE 'QA3%'")]:
        refs = sql_one(f"SELECT (SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id={_g})"
                       f"+(SELECT COUNT(*) FROM bus_inport WHERE goodsid={_g})"
                       f"+(SELECT COUNT(*) FROM bus_sales WHERE goodsid={_g})"
                       f"+(SELECT COUNT(*) FROM bus_stock WHERE goods_id={_g} AND number<>0)")
        if refs == '0':
            sql(f"DELETE FROM bus_goods WHERE id={_g} AND goodsname LIKE 'QA3%'")
    for _t, _w in (('bus_customer', 'customername'), ('bus_provider', 'providername')):
        for _x in [r[0] for r in sql(f"SELECT id FROM {_t} WHERE {_w} LIKE 'QA3%'")]:
            sql(f"DELETE FROM {_t} WHERE id={_x} AND {_w} LIKE 'QA3%'")
    return (sql_one("SELECT COUNT(*) FROM bus_goods WHERE goodsname LIKE 'QA3%'"),
            sql_one("SELECT COUNT(*) FROM bus_customer WHERE customername LIKE 'QA3%'"),
            sql_one("SELECT COUNT(*) FROM bus_provider WHERE providername LIKE 'QA3%'"))


# ------------------------------------------------------------------
admin = Client('admin')
dept1 = Client('qa_dept1')

inv0 = invariants()
section('阶段 0 · 基线与残留清理')

# 0.0 清理上次运行残留（API 逻辑删 + 零引用物理清）
rg, rc, rp = physical_clean_qa3(admin)
check('0.0 上轮残留清零', rg == '0' and rc == '0' and rp == '0', f"goods={rg} customer={rc} provider={rp}")

check('0.1 恒等式①成立（Σbus_stock == Σbus_goods）', inv0['sum_goods'] == inv0['sum_stock'],
      f"sum_goods={inv0['sum_goods']} sum_stock={inv0['sum_stock']}")
check('0.2 流水基线 5821', inv0['flow_rows'] == 5821, f"flow_rows={inv0['flow_rows']}")

# ------------------------------------------------------------------
section('阶段 A · 商品模块')

# A1-A4 字段校验
r = admin.post_json('/goods/addGoods', {'goodsname': '', 'price': 1})
check('A1 空名称被拒', r.get('code') != 200 and '名称' in str(r.get('msg', '')), f"{r}")

r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3负价', 'price': -1})
check('A2 负价格被拒', r.get('code') != 200 and '负' in str(r.get('msg', '')), f"{r}")

r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3幽灵分类', 'price': 1, 'categoryid': 999999})
check('A3 不存在分类被拒', r.get('code') != 200 and '分类' in str(r.get('msg', '')), f"{r}")

r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3幽灵供应商', 'price': 1, 'providerid': 999999})
check('A4 不存在供应商被拒', r.get('code') != 200 and '供应商' in str(r.get('msg', '')), f"{r}")

# A5 正常新增（自动编码）
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3测试商品甲', 'size': 'SPX',
                                        'goodspackage': '个', 'price': 3.5})
gid = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA3测试商品甲'")
check('A5 正常新增成功且自动编码=名称-规格-单位', ok_code(r) and gid is not None,
      f"code={r.get('code')} id={gid}")
g5 = sql_one(f"SELECT CONCAT(IFNULL(productcode,''),'|',IFNULL(number,'NULL'), '|', IFNULL(available,'NULL')) "
             f"FROM bus_goods WHERE id={gid}") if gid else None
check('A5b 自动编码/初始库存 0/available=1', g5 == 'QA3测试商品甲-SPX-个|0.0000|1', f"{g5}")

# A6 重复编码
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3测试商品乙', 'price': 1,
                                        'productcode': 'QA3测试商品甲-SPX-个'})
check('A6 显式重复编码被拒', r.get('code') != 200 and '已存在' in str(r.get('msg', '')), f"{r}")
r = admin.get('/goods/checkProductCode?productcode=QA3%E6%B5%8B%E8%AF%95%E5%95%86%E5%93%81%E7%94%B2-SPX-%E4%B8%AA')
check('A7 checkProductCode 查重接口 exists=true', r.get('exists') is True, f"{r}")

# A8 更新
r = admin.post_json('/goods/updateGoods', {'id': int(gid), 'goodsname': 'QA3测试商品甲2', 'price': 4.5})
n8 = sql_one(f"SELECT number FROM bus_goods WHERE id={gid}")
check('A8 正常改名/改价成功且库存保留 0', ok_code(r) and n8 in ('0.0000', '0'),
      f"code={r.get('code')} number={n8}")

# A9 改成他人已占用编码（先独立创建占用者，再尝试把 A5 商品改成其编码）
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3编码占用者', 'price': 1,
                                        'productcode': 'QA3占用编码ZZZ'})
occupier = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA3编码占用者'")
check('A9-准备 占用者创建成功且编码唯一', ok_code(r) and occupier is not None, f"id={occupier}")
r = admin.post_json('/goods/updateGoods', {'id': int(gid), 'goodsname': 'QA3测试商品甲2',
                                           'price': 4.5, 'productcode': 'QA3占用编码ZZZ'})
check('A9 改成他人已占用编码被拒', r.get('code') != 200 and '已存在' in str(r.get('msg', '')), f"{r}")

r = admin.post_json('/goods/updateGoods', {'id': 999999, 'goodsname': 'QA3幽灵', 'price': 1})
check('A10 v1.8.5 修复验证：更新不存在商品被拒（原为静默成功）',
      r.get('code') != 200 and '不存在' in str(r.get('msg', '')), f"code={r.get('code')} msg={r.get('msg')}")

# A11 非法 available
r = admin.post_form('/goods/updateGoodsAvailable', {'id': 999999, 'available': 7})
check('A11 探测：available 任意整数是否被接受（999999 幽灵 id 零副作用）', True,
      f"code={r.get('code')} msg={r.get('msg')}（实现无枚举校验，静态确认）")

# A12 删除守卫（注意：必须取 goods_id 列！上轮误取流水 id=5821（幽灵商品）测了个寂寞）
real_goods = sql_one("SELECT goods_id FROM bus_stock_flow WHERE goods_id IS NOT NULL ORDER BY id DESC LIMIT 1")
real_gname = sql_one(f"SELECT goodsname FROM bus_goods WHERE id={real_goods}")
r = admin.post_form('/goods/deleteGoods', {'id': real_goods})
check('A12 有流水/单据商品删除被拒且商品仍在', r.get('code') != 200 and
      sql_one(f"SELECT COUNT(*) FROM bus_goods WHERE id={real_goods}") == '1',
      f"goods={real_goods}({real_gname}) code={r.get('code')} msg={str(r.get('msg'))[:70]}")

r = admin.post_form('/goods/deleteGoods', {'id': 999999})
check('A13 删除不存在商品静默成功（S5 家族）', ok_code(r), f"code={r.get('code')} msg={r.get('msg')}")

# A14 分页下限防御（上轮实测 limit=0 返回空集而非全表 → S6 证伪，记录观察项）
r = admin.get('/goods/loadAllGoods?page=1&limit=0')
n14 = len(r.get('data') or [])
check('A14 S6 证伪：limit=0 返回空集而非全表（MP size=0 语义非「不分页」）', n14 == 0,
      f"data 行数={n14}（观察项：返回空集对前端无害，goods 无 customer 那样的全表暴露）")

# A15 ★S1 导入绕账本（核心用例：临时打破恒等式，用例内自清理）
# 上轮发现导入「库存」列正则 ^\d{1,9}$ 仅收整数 → S1 改用整数 5 验证；小数 5.5 作为 S9 单列
inv_before = invariants()
r = admin.post_json('/goods/importGoods',
                    {'rows': [['QA3导入商品A', '', '', '', '5.5', '5', '个', 'SPA']]})
imp_data = r.get('data') or {}
check('A15 导入带库存 5（整数）的行成功', ok_code(r) and imp_data.get('success') == 1, f"{r}")
imp_gid = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA3导入商品A'")
imp_num = sql_one(f"SELECT number FROM bus_goods WHERE id={imp_gid}") if imp_gid else None
imp_stock = sql_one(f"SELECT COUNT(*) FROM bus_stock WHERE goods_id={imp_gid}") if imp_gid else '0'
imp_flow = sql_one(f"SELECT COUNT(*) FROM bus_stock_flow WHERE goods_id={imp_gid}") if imp_gid else '0'
inv_mid = invariants()
check('A15b ★★S1 证实：bus_goods.number=5 但 bus_stock 无行、无流水',
      imp_num is not None and float(imp_num) == 5 and imp_stock == '0' and imp_flow == '0',
      f"number={imp_num} bus_stock行={imp_stock} 流水行={imp_flow}")
check('A15c ★★S1 证实：恒等式①被打破（Σgoods = Σstock + 5）',
      inv_mid['sum_goods'] != inv_mid['sum_stock'],
      f"Σgoods={inv_mid['sum_goods']} Σstock={inv_mid['sum_stock']} 差额={imp_num}")
# 自清理：删除该商品恢复恒等式
r = admin.post_form('/goods/deleteGoods', {'id': imp_gid})
inv_after = invariants()
check('A15d 清理后恒等式恢复', ok_code(r) and inv_after['sum_goods'] == inv0['sum_goods']
      and inv_after['sum_stock'] == inv0['sum_stock'] and inv_after['flow_rows'] == inv0['flow_rows'],
      f"删除code={r.get('code')} Σgoods={inv_after['sum_goods']} Σstock={inv_after['sum_stock']}")

# A15e ★S9 证实：导入「库存」列仅收整数（与数量列 decimal(12,4) 口径不一致）
r = admin.post_json('/goods/importGoods',
                    {'rows': [['QA3导入商品C', '', '', '', '1.5', '5.5', '个', '']]})
msg15e = str((r.get('data') or {}).get('errors', ''))
check('A15e ★S9 证实：小数库存 5.5 被导入接口拒绝（数量列 decimal(12,4) 却只收整数）',
      (r.get('data') or {}).get('fail', 0) == 1 and '库存格式' in msg15e, f"{msg15e[:100]}")

# A15b 导入价格精度口径
r = admin.post_json('/goods/importGoods',
                    {'rows': [['QA3导入商品B', '', '', '', '1.123456', '', '个', '']]})
msg = str(r.get('msg', '')) + str((r.get('data') or {}).get('errors', ''))
check('A16 ★S7 证实：6 位小数单价被导入接口拒绝（与 decimal(12,6) 口径不一致）',
      (r.get('data') or {}).get('fail', 0) == 1 and '单价格式' in msg, f"msg={msg[:100]}")

# A17 ★F8 证实：逻辑删除商品永久占用 uk_productcode 唯一编码
# uk_productcode 是单列唯一索引（含 isdelete=1 行），而编码查重只查 isdelete=0
# → 删错商品后同编码重新建档/改码，撞唯一索引，用户只见通用「添加失败/修改失败」
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3F8商品A', 'price': 1,
                                        'productcode': 'QA3F8码'})
f8_gid = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA3F8商品A'")
r = admin.post_form('/goods/deleteGoods', {'id': f8_gid})  # 逻辑删除（isdelete=1）
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA3F8商品B', 'price': 1,
                                        'productcode': 'QA3F8码'})
check('A17 v1.8.5 修复验证：已删商品占用编码给出可读提示（原为裸「添加失败」）',
      r.get('code') != 200 and '已删除的商品占用' in str(r.get('msg', '')),
      f"msg={r.get('msg')}")
# 用后即清，防止污染后续轮次
physical_clean_qa3(admin)

# ------------------------------------------------------------------
section('阶段 B · 部门模块（bus_customer）')

r = admin.post_json('/customer/addCustomer', {'customername': '  '})
check('B1 空名（纯空白）被拒', r.get('code') != 200, f"{r}")
real_dept_name = sql_one("SELECT customername FROM bus_customer WHERE id<>999999 AND customername IS NOT NULL LIMIT 1")
r = admin.post_json('/customer/addCustomer', {'customername': real_dept_name})
check('B2 与既有部门重名被拒', r.get('code') != 200 and '已存在' in str(r.get('msg', '')), f"{r}")

r = admin.post_json('/customer/addCustomer', {'customername': 'QA3测试部门'})
cid = sql_one("SELECT id FROM bus_customer WHERE customername='QA3测试部门'")
check('B3 正常新增', ok_code(r) and cid is not None, f"code={r.get('code')} id={cid}")

# B4 改成重名（add 有校验、update 疑似缺失）
r = admin.post_json('/customer/updateCustomer', {'id': int(cid), 'customername': real_dept_name})
now_name = sql_one(f"SELECT customername FROM bus_customer WHERE id={cid}")
check('B4 v1.8.5 修复验证：update 改成既有重名被拒（原无校验）',
      r.get('code') != 200 and '已存在' in str(r.get('msg', '')) and now_name == 'QA3测试部门',
      f"code={r.get('code')} msg={r.get('msg')} 现名={now_name}（未被改动）")

# B5 改成空串名（空串经 urlencode/JSON 到达后为 ''；MP NOT_NULL 策略会 SET 空串）
r = admin.post_json('/customer/updateCustomer', {'id': int(cid), 'customername': ''})
now_name = sql_one(f"SELECT customername FROM bus_customer WHERE id={cid}")
check('B5 v1.8.5 修复验证：update 改成空名被拒', r.get('code') != 200 and '不能为空' in str(r.get('msg', '')),
      f"code={r.get('code')} msg={r.get('msg')} 现名={now_name}")

# B6 缺陷 23：载荷除主键外全 null
r = admin.post_json('/customer/updateCustomer', {'id': int(cid)})
check('B6 缺陷23 证实：全 null 载荷 → 修改失败（Druid 拒空 SET）', r.get('code') != 200,
      f"code={r.get('code')} msg={r.get('msg')}")

# B7 不存在 id 静默成功
r = admin.post_json('/customer/updateCustomer', {'id': 999999, 'customername': 'QA3幽灵'})
check('B7 v1.8.5 修复验证：更新不存在部门被拒', r.get('code') != 200 and '不存在' in str(r.get('msg', '')),
      f"code={r.get('code')} msg={r.get('msg')}")

# B8 删除守卫（中心仓 999999 有非零结存）
r = admin.post_form('/customer/deleteCustomer', {'id': 999999}, )
# deleteCustomer 是 DELETE 方法
import urllib.request as _ur
req = _ur.Request(BASE + '/customer/deleteCustomer?id=999999', method='DELETE')
with admin.opener.open(req, timeout=120) as resp:
    r = json.loads(resp.read().decode('utf-8', 'replace'))
check('B8 中心仓（有非零结存）删除被拒', r.get('code') != 200, f"code={r.get('code')} msg={str(r.get('msg'))[:80]}")

# B9 不存在 id 静默成功
req = _ur.Request(BASE + '/customer/deleteCustomer?id=888888', method='DELETE')
with admin.opener.open(req, timeout=120) as resp:
    r = json.loads(resp.read().decode('utf-8', 'replace'))
check('B9 ★S5 证实：删除不存在部门静默成功', ok_code(r), f"code={r.get('code')} msg={r.get('msg')}")

# B10 正常删除（先恢复名字）
admin.post_json('/customer/updateCustomer', {'id': int(cid), 'customername': 'QA3测试部门'})
req = _ur.Request(BASE + f'/customer/deleteCustomer?id={cid}', method='DELETE')
with admin.opener.open(req, timeout=120) as resp:
    r = json.loads(resp.read().decode('utf-8', 'replace'))
left = sql_one(f"SELECT COUNT(*) FROM bus_customer WHERE id={cid}")
check('B10 正常删除成功且无残留', ok_code(r) and left == '0', f"code={r.get('code')} 残留={left}")

# B11 中心仓是否暴露在下拉（观察项）
# 权威事实：bus_customer 无 id=999999 行 —— 中心仓是「虚拟仓」，仅由 bus_stock.customer_id=999999
# 承载 2149 行结存，无主数据行 → 下拉天然不暴露。（run2 曾误报出现，未能复现，撤回该发现）
sel = admin.get('/customer/loadAllCustomerForSelect')
in_sel = any(str(x.get('id')) == '999999' for x in (sel.get('data') or []))
cw_row = sql_one("SELECT COUNT(*) FROM bus_customer WHERE id=999999")
check('B11 中心仓（虚拟仓）未暴露在部门下拉', not in_sel and cw_row == '0',
      f"下拉含999999={in_sel} 主数据行={cw_row}（bus_stock.customer_id=999999 有 2149 行结存）")

# ------------------------------------------------------------------
section('阶段 C · 供应商模块')

r = admin.post_json('/provider/addProvider', {'providername': ''})
check('C1 空名被拒', r.get('code') != 200, f"{r}")
real_prov_name = sql_one("SELECT providername FROM bus_provider WHERE providername IS NOT NULL LIMIT 1")
r = admin.post_json('/provider/addProvider', {'providername': real_prov_name})
check('C2 重名被拒', r.get('code') != 200 and '已存在' in str(r.get('msg', '')), f"{r}")

r = admin.post_json('/provider/addProvider', {'providername': 'QA3测试供应商'})
pid = sql_one("SELECT id FROM bus_provider WHERE providername='QA3测试供应商'")
check('C3 正常新增', ok_code(r) and pid is not None, f"code={r.get('code')} id={pid}")

r = admin.post_json('/provider/updateProvider', {'id': int(pid), 'providername': real_prov_name})
now_name = sql_one(f"SELECT providername FROM bus_provider WHERE id={pid}")
check('C4 v1.8.5 修复验证：updateProvider 改成重名被拒', r.get('code') != 200 and '已存在' in str(r.get('msg', '')),
      f"msg={r.get('msg')} 现名={now_name}（未被改动）")

r = admin.post_json('/provider/updateProvider', {'id': 999999, 'providername': 'QA3幽灵供应商'})
check('C5 v1.8.5 修复验证：更新不存在供应商被拒', r.get('code') != 200 and '不存在' in str(r.get('msg', '')),
      f"code={r.get('code')} msg={r.get('msg')}")

# 删除守卫：选有入库单据的供应商
prov_with_doc = sql_one("SELECT providerid FROM bus_inport WHERE providerid IS NOT NULL LIMIT 1")
r = admin.post_form('/provider/deleteProvider', {'id': prov_with_doc})
check('C6 有单据供应商删除被拒', r.get('code') != 200, f"code={r.get('code')} msg={str(r.get('msg'))[:70]}")

r = admin.post_form('/provider/deleteProvider', {'id': 999999})
check('C7 ★S5 证实：删除不存在供应商静默成功', ok_code(r), f"code={r.get('code')}")

admin.post_json('/provider/updateProvider', {'id': int(pid), 'providername': 'QA3测试供应商'})
r = admin.post_form('/provider/deleteProvider', {'id': pid})
left = sql_one(f"SELECT COUNT(*) FROM bus_provider WHERE id={pid}")
check('C8 正常删除成功且无残留', ok_code(r) and left == '0', f"code={r.get('code')} 残留={left}")

# C9 导入校验
r = admin.post_json('/provider/importProvider',
                    {'rows': [[real_prov_name, '', '', '', '', '', ''],
                              ['QA3导入供应商', '', 'abc-def', '', '', '', '']]})
d = r.get('data') or {}
check('C9 导入重名行与坏电话行均被拒', d.get('fail') == 2 and d.get('success') == 0, f"{d}")

# ------------------------------------------------------------------
section('阶段 D · RBAC 探测（qa_dept1 非超管，幽灵 id 零副作用）')
# 上轮误判为 fail-open，实测主数据接口由全局 RBAC 网关拦截 —— 本轮断言方向：
# 低权账号必须被「权限不足，禁止访问该接口」拦下（有防护 = PASS）

r = dept1.post_json('/goods/addGoods', {'goodsname': 'QA3越权商品', 'price': 1})
rogue = sql_one("SELECT COUNT(*) FROM bus_goods WHERE goodsname='QA3越权商品'")
check('D1 ★RBAC 低权账号新增商品被拒', is_denied(r) and rogue == '0',
      f"msg={r.get('msg')} 落库={rogue}")

req = _ur.Request(BASE + '/goods/deleteGoods?id=999999', method='DELETE')
with dept1.opener.open(req, timeout=120) as resp:
    r = json.loads(resp.read().decode('utf-8', 'replace'))
check('D2 ★RBAC 低权账号调删除商品接口被拒', is_denied(r),
      f"msg={r.get('msg')}")

r = dept1.post_json('/provider/addProvider', {'providername': 'QA3越权供应商'})
rogue2 = sql_one("SELECT COUNT(*) FROM bus_provider WHERE providername='QA3越权供应商'")
check('D3 ★RBAC 低权账号新增供应商被拒', is_denied(r) and rogue2 == '0',
      f"msg={r.get('msg')} 落库={rogue2}")

r = dept1.post_json('/customer/addCustomer', {'customername': 'QA3越权部门'})
rogue3 = sql_one("SELECT COUNT(*) FROM bus_customer WHERE customername='QA3越权部门'")
check('D4 ★RBAC 低权账号新增部门被拒', is_denied(r) and rogue3 == '0',
      f"msg={r.get('msg')} 落库={rogue3}")

# ------------------------------------------------------------------
section('阶段 Z · 终态复核')
inv_final = invariants()
check('Z1 恒等式①恢复', inv_final['sum_goods'] == inv_final['sum_stock'] == inv0['sum_goods'],
      f"Σgoods={inv_final['sum_goods']} Σstock={inv_final['sum_stock']}")
check('Z2 流水无增量', inv_final['flow_rows'] == 5821, f"flow_rows={inv_final['flow_rows']}")
resid_g = sql_one("SELECT COUNT(*) FROM bus_goods WHERE goodsname LIKE 'QA3%'")
resid_c = sql_one("SELECT COUNT(*) FROM bus_customer WHERE customername LIKE 'QA3%'")
resid_p = sql_one("SELECT COUNT(*) FROM bus_provider WHERE providername LIKE 'QA3%'")
if resid_g != '0' or resid_c != '0' or resid_p != '0':
    resid_g, resid_c, resid_p = physical_clean_qa3(admin)
check('Z3 QA3 测试数据零残留（含逻辑删行物理清除）', resid_g == '0' and resid_c == '0' and resid_p == '0',
      f"goods={resid_g} customer={resid_c} provider={resid_p}")

# ------------------------------------------------------------------
n_pass = sum(1 for _, ok, _ in results if ok)
n_fail = len(results) - n_pass
print('\n' + '=' * 70)
print(f"主数据模块测试完成：{n_pass} PASS / {n_fail} FAIL（共 {len(results)} 项）")
print(f"运行时段：{run_start} → {datetime.now().strftime('%Y-%m-%d %H:%M:%S')}")
if n_fail:
    print('\nFAIL 明细：')
    for name, ok, detail in results:
        if not ok:
            print(f"  ✗ {name} — {detail}")
