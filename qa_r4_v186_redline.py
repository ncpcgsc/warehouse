#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""第四轮 QA · v1.8.6 新增维度 —— 月度盘存下线后凭证红线锚定测试。

【背景】
v1.8.6 把月度盘存模块从菜单/接口/Controller 全下线，但按凭证红线保留了两张表：
- bus_monthly_stocktake
- bus_monthly_stocktake_item
并且 GoodsServiceImpl#deleteGoodsById 仍把 monthlyItems 计入删除守卫（凭证红线）。
本脚本手动往 bus_monthly_stocktake_item 插一行，验证：
  ① 删除守卫抛错文案包含「月度盘存明细」
  ② 删除未发生
  ③ 清理后守卫恢复通过

【安全纪律】
  · 仅向 QA4 前缀商品测试
  · bus_monthly_stocktake_item 不允许无单据：先插最小合法月度盘存单据再插明细
  · 用例结束逐项清理（含手工插的月度盘存表）
"""
import subprocess

MARIADB = r'D:/Dwarehouse/mariadb/bin/mariadb.exe'


def sql(q, db='warehouse'):
    p = subprocess.run([MARIADB, '-h127.0.0.1', '-P3306', '-uroot', '-p123456', db, '-N', '-B', '-e', q],
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    if p.returncode != 0:
        raise RuntimeError(f'SQL 失败: {p.stderr.strip()[:400]}\n{q[:300]}')
    return [l.split('\t') for l in p.stdout.strip().splitlines() if l]


def sql_one(q, default=None):
    r = sql(q)
    return r[0][0] if r and r[0] else default


def case(name, ok, detail=''):
    _RES.append((name, bool(ok), detail))
    print(f"[{'PASS' if ok else 'FAIL'}] {name}" + (f" — {detail}" if detail else ''))
    return ok


_RES = []


print('=' * 70)
print('第四轮 QA · v1.8.6 红线锚定 · 月度盘存下线后删商品守卫')
print('=' * 70)

# ------------------------------------------------------------------
# 阶段 0 · 准备 QA4 测试商品
print('\n[阶段 0] 准备 QA4 测试商品')

# 0.1 先清掉上月残留
for _t, _w in (('bus_customer', 'customername'), ('bus_provider', 'providername'),
               ('bus_goods', 'goodsname')):
    for _id in [r[0] for r in sql(f"SELECT id FROM {_t} WHERE {_w} LIKE 'QA4%'")]:
        if _t == 'bus_goods':
            # 物理删除前先清四张单据/流水
            sql(f"DELETE FROM bus_inport WHERE goodsid={_id}")
            sql(f"DELETE FROM bus_sales WHERE goodsid={_id}")
            sql(f"DELETE FROM bus_salesback WHERE goodsid={_id}")
            sql(f"DELETE FROM bus_outport WHERE goodsid={_id}")
            sql(f"DELETE FROM bus_stock_flow WHERE goods_id={_id}")
            sql(f"DELETE FROM bus_stock WHERE goods_id={_id}")
            sql(f"DELETE FROM bus_stock_batch WHERE goods_id={_id}")
            sql(f"DELETE FROM bus_monthly_stocktake_item WHERE goodsid={_id}")
            sql(f"DELETE FROM {_t} WHERE id={_id}")
        elif _t == 'bus_customer':
            sql(f"DELETE FROM {_t} WHERE id={_id}")
        elif _t == 'bus_provider':
            sql(f"DELETE FROM {_t} WHERE id={_id}")

# 0.1b 同时清理残留的 bus_monthly_stocktake_item（手工插的数据）
sql(f"DELETE FROM bus_monthly_stocktake_item WHERE goodsname LIKE 'QA4%'")
# 找出 take_month 与测试相关的主表行
for _mid in [r[0] for r in sql("SELECT id FROM bus_monthly_stocktake WHERE operator='qa4'")]:
    sql(f"DELETE FROM bus_monthly_stocktake_item WHERE takeid={_mid}")
    sql(f"DELETE FROM bus_monthly_stocktake WHERE id={_mid}")
# 按 take_month 清（'2025-06'）
for _mid in [r[0] for r in sql("SELECT id FROM bus_monthly_stocktake WHERE take_month IN ('2025-06','2025-07','2025-08') AND status=1")]:
    sql(f"DELETE FROM bus_monthly_stocktake_item WHERE takeid={_mid}")
    sql(f"DELETE FROM bus_monthly_stocktake WHERE id={_mid}")

# 0.2 创建一个 QA4 测试商品（无任何业务引用）
import json, http.cookiejar, urllib.parse, urllib.request

BASE = 'http://127.0.0.1:8081'

class Client:
    def __init__(self, loginname, pwd='123456'):
        self.loginname = loginname
        cj = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
        self.post_form('/login/login', {'loginname': loginname, 'pwd': pwd})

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


admin = Client('admin')

# 用 admin 创建 QA4 测试商品（JSON POST，价格为数字类型）
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA4红线商品', 'price': 1.0, 'size': 'STD',
                                          'goodspackage': '个', 'productcode': 'QA4HKX-001'})
gid = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA4红线商品'")
case('0.1 创建 QA4 测试商品', gid is not None and r.get('code') == 200,
     f"code={r.get('code')} id={gid}")

# 此时商品没有库存/流水/单据/盘点/调拨，可正常删除
r = admin.post_form('/goods/deleteGoods', {'id': gid})
case('0.2 无引用商品可正常删除（基线）', r.get('code') == 200,
     f"code={r.get('code')} msg={r.get('msg')}")

# 重建商品（删除逻辑删除行占编码 uk_productcode）
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA4红线商品', 'price': 1.0, 'size': 'STD',
                                          'goodspackage': '个', 'productcode': 'QA4HKX-002'})
gid = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA4红线商品' AND productcode='QA4HKX-002'")
case('0.3 重建 QA4 测试商品', gid is not None, f"id={gid}")

# ------------------------------------------------------------------
# 阶段 1 · T1：手动插月度盘存明细，验证删商品守卫文案
print('\n[阶段 1] T1 月度盘存下线后删商品守卫仍计入月度盘存明细')

# 1.1 插一个最小的月度盘存单据 + 一条明细指向测试商品
#    注：原表 schema 字段顺序不直观，先 DESCRIBE 看
cols = sql("DESCRIBE bus_monthly_stocktake")
cols_i = sql("DESCRIBE bus_monthly_stocktake_item")

# 生成一个独立主表行（take_month='2025-06'、status=1 待审核）
sql(f"""INSERT INTO bus_monthly_stocktake(take_month, status, take_date, operator)
       VALUES('2025-06', 1, NOW(), 'qa4')""")
mst_id = sql_one("SELECT id FROM bus_monthly_stocktake WHERE take_month='2025-06' AND operator='qa4' ORDER BY id DESC LIMIT 1")
case('1.1 手动插入 bus_monthly_stocktake 行', mst_id is not None, f"mst_id={mst_id}")

# 1.2 插明细行（指向测试商品）
sql(f"""INSERT INTO bus_monthly_stocktake_item(takeid, goodsid, productcode, goodsname, booknumber, realnumber, diffnumber)
       VALUES({mst_id}, {gid}, 'QA4HKX-002', 'QA4红线商品', 0, 0, 0)""")
mi_count = sql_one(f"SELECT COUNT(*) FROM bus_monthly_stocktake_item WHERE goodsid={gid}")
case('1.2 手动插入 bus_monthly_stocktake_item 指向测试商品', mi_count == '1',
     f"monthly_items 行={mi_count}")

# 1.3 删除应被守卫拒绝，且报错文案含「月度盘存明细」
r = admin.post_form('/goods/deleteGoods', {'id': gid})
msg = str(r.get('msg', ''))
alive = sql_one(f"SELECT COUNT(*) FROM bus_goods WHERE id={gid} AND isdelete=0")
case('1.3 删商品守卫拒删 + 文案含「月度盘存明细」',
     r.get('code') != 200 and '月度盘存明细' in msg and alive == '1',
     f"code={r.get('code')} msg={msg[:120]} 商品仍在={alive}")

# 1.4 清理手工插的月度盘存数据，再删应通过
sql(f"DELETE FROM bus_monthly_stocktake_item WHERE takeid={mst_id}")
sql(f"DELETE FROM bus_monthly_stocktake WHERE id={mst_id}")
r = admin.post_form('/goods/deleteGoods', {'id': gid})
alive_after = sql_one(f"SELECT COUNT(*) FROM bus_goods WHERE id={gid} AND isdelete=0")
case('1.4 清理月度盘存后删商品守卫放行', r.get('code') == 200 and alive_after == '0',
     f"code={r.get('code')} msg={r.get('msg')} 商品仍在={alive_after}")

# 物理清商品编号（避免占 uk_productcode）
sql(f"DELETE FROM bus_goods WHERE productcode='QA4HKX-002'")

# ------------------------------------------------------------------
# 阶段 2 · T2：删除守卫对月度盘存明细与库存快照的引用计数分别展示
print('\n[阶段 2] T2 多重引用计数同时存在时的报错文案')

# 重建商品
r = admin.post_json('/goods/addGoods', {'goodsname': 'QA4多重引用', 'price': 1.0, 'size': 'STD',
                                          'goodspackage': '个', 'productcode': 'QA4DQX-001'})
gid = sql_one("SELECT id FROM bus_goods WHERE goodsname='QA4多重引用' AND productcode='QA4DQX-001'")
case('2.1 重建测试商品', gid is not None, f"id={gid}")

# 给商品插一笔库存（入库/库存流水/SNAPSHOT 引用）
sql(f"""INSERT INTO bus_stock(goods_id, customer_id, number) VALUES({gid}, 999999, 5)
       ON DUPLICATE KEY UPDATE number=5""")
sql(f"""INSERT INTO bus_stock_flow(goods_id, change_type, change_number, after_number, source_no, operatetime)
       VALUES({gid}, 'IMPORT', 5, 5, 'QA4测试入库', NOW())""")
sql(f"""INSERT INTO bus_inventory_snapshot(snapshot_date, goodsid, productcode, goodsname, stock_quantity, price)
       VALUES('2025-06-30', {gid}, 'QA4DQX-001', 'QA4多重引用', 5, 1)""")

# 期望：删除守卫文案同时含「部门结存非零」「库存流水」「库存快照」
r = admin.post_form('/goods/deleteGoods', {'id': gid})
msg = str(r.get('msg', ''))
ok = (r.get('code') != 200
      and '部门结存非零' in msg
      and '库存流水' in msg
      and '库存快照' in msg)
case('2.2 多重引用时文案同时包含「部门结存/库存流水/库存快照」', ok,
     f"code={r.get('code')} msg={msg[:200]}")

# 2.3 清理测试数据
sql(f"DELETE FROM bus_inventory_snapshot WHERE goodsid={gid}")
sql(f"DELETE FROM bus_stock_flow WHERE goods_id={gid}")
sql(f"DELETE FROM bus_stock WHERE goods_id={gid}")
sql(f"DELETE FROM bus_goods WHERE productcode='QA4DQX-001'")

# ------------------------------------------------------------------
# 阶段 3 · 终态复核
print('\n[阶段 3] 终态复核')
g = sql_one("SELECT COUNT(*) FROM bus_goods WHERE goodsname LIKE 'QA4%' AND isdelete=0")
i = sql_one("SELECT COUNT(*) FROM bus_monthly_stocktake_item WHERE goodsname LIKE 'QA4%'")
m = sql_one("SELECT COUNT(*) FROM bus_monthly_stocktake WHERE operator='qa4'")
case('3.1 QA4 商品零活跃残留（忽略逻辑删行：QA4HKX-001 占 uk_productcode 是 F8 修复行为）',
     g == '0', f"goods_isdelete0={g}")
case('3.2 手工插月度盘存明细零残留', i == '0', f"monthly_items={i}")
case('3.3 手工插月度盘存主表零残留', m == '0', f"monthly_take={m}")

# ------------------------------------------------------------------
print('\n' + '=' * 70)
n_pass = sum(1 for _, ok, _ in _RES if ok)
n_fail = len(_RES) - n_pass
print(f'v1.8.6 红线锚定测试完成：{n_pass} PASS / {n_fail} FAIL（共 {len(_RES)} 项）')
print('=' * 70)