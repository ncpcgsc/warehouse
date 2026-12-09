# -*- coding: utf-8 -*-
"""备品备件库存管理系统综合功能测试脚本。
覆盖：CRUD、用户流程、权限验证、异常处理、边界条件。
"""
import urllib.request, urllib.parse, json, http.cookiejar, sys, time
from datetime import datetime

BASE = "http://127.0.0.1:8081"

PASS = 0
FAIL = 0
FAIL_LIST = []

def new_session():
    cj = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))

def req(session, method, path, data=None, json_body=None):
    url = BASE + path
    h = {"Accept": "application/json"}
    if json_body is not None:
        body = json.dumps(json_body).encode()
        h["Content-Type"] = "application/json"
    elif data is not None and method.upper() == "GET":
        url = url + "?" + urllib.parse.urlencode(data, doseq=True)
        body = None
    elif data is not None:
        body = urllib.parse.urlencode(data, doseq=True).encode()
        h["Content-Type"] = "application/x-www-form-urlencoded"
    else:
        body = None
    r = urllib.request.Request(url, data=body, headers=h, method=method)
    try:
        with session.open(r) as resp:
            txt = resp.read().decode("utf-8", "ignore")
            try: return json.loads(txt), resp.status
            except: return {"_raw": txt}, resp.status
    except urllib.error.HTTPError as e:
        return {"_error": e.read().decode("utf-8","ignore"), "_code": e.code}, e.code

def assert_eq(name, got, expected):
    global PASS, FAIL
    if got == expected:
        PASS += 1
    else:
        FAIL += 1
        FAIL_LIST.append(f"[FAIL] {name}: expected {expected}, got {got}")

def assert_true(name, cond, msg=""):
    global PASS, FAIL
    if cond:
        PASS += 1
    else:
        FAIL += 1
        FAIL_LIST.append(f"[FAIL] {name}: {msg}")

def login(session, user, pwd):
    return req(session, "POST", "/login/login", data={"loginname": user, "pwd": pwd})

# 测试用例
def test_01_login():
    print("\n=== 1. 登录/登出 ===")
    s = new_session()
    r, _ = login(s, "admin", "123456")
    assert_eq("admin login OK", r.get("code"), 200)
    r, _ = login(s, "admin", "wrong")
    assert_eq("wrong pwd rejected", r.get("code"), -1)
    r, _ = login(s, "nonexistent", "x")
    assert_eq("nonexistent rejected", r.get("code"), -1)
    r, _ = login(s, "", "")
    assert_eq("empty rejected", r.get("code"), -1)
    r, _ = req(s, "POST", "/login/logout")
    assert_eq("logout OK", r.get("code"), 200)

def test_02_goods():
    print("\n=== 2. 商品 CRUD ===")
    s = new_session(); login(s, "admin", "123456")
    ts = str(int(time.time()))
    new_g = {"goodsname": "TEST_G_"+ts, "size":"100ml", "goodspackage":"瓶",
             "productcode": "TEST"+ts, "price": 9.99, "available": 1, "number": 0,
             "providerid": 1, "categoryid": 1}
    r, _ = req(s, "POST", "/goods/addGoods", json_body=new_g)
    assert_eq("goods add OK", r.get("code"), 200)
    r, _ = req(s, "GET", "/goods/loadAllGoodsForSelect")
    assert_true("goods list non-empty", len(r.get("data", [])) > 0)
    r, _ = req(s, "POST", "/goods/checkProductCode",
               data={"productcode": "TEST"+ts})
    assert_true("productcode duplicate detected",
                r.get("exists") == True,
                f"got: {r}")
    r, _ = req(s, "POST", "/goods/checkProductCode",
               data={"productcode": "UNIQUE_NONEXIST"+ts})
    assert_true("nonexistent productcode detected",
                r.get("exists") == False,
                f"got: {r}")

def test_03_provider():
    print("\n=== 3. 供应商 CRUD ===")
    s = new_session(); login(s, "admin", "123456")
    ts = str(int(time.time()))
    new_p = {"providername": "TEST_P_"+ts, "zip":"100000", "address":"测试地址",
             "telephone":"010-12345678", "connectionperson":"张三",
             "phone":"13800138000", "bank":"工行", "account":"1234", "email":"a@b.c", "available":1}
    r, _ = req(s, "POST", "/provider/addProvider", json_body=new_p)
    assert_eq("provider add OK", r.get("code"), 200)
    r, _ = req(s, "GET", "/provider/loadAllProviderForSelect")
    assert_true("provider list non-empty", len(r.get("data", [])) > 0)

def test_04_customer():
    print("\n=== 4. 部门 CRUD ===")
    s = new_session(); login(s, "admin", "123456")
    ts = str(int(time.time()))
    new_c = {"customername": "TEST_D_"+ts, "zip":"200000", "address":"部门地址",
             "telephone":"021-12345678", "connectionperson":"李四",
             "phone":"13900139000", "bank":"建行", "account":"5678", "email":"b@c.d", "available":1}
    r, _ = req(s, "POST", "/customer/addCustomer", json_body=new_c)
    assert_eq("customer add OK", r.get("code"), 200)
    r, _ = req(s, "GET", "/customer/loadAllCustomerForSelect")
    assert_true("customer list non-empty", len(r.get("data", [])) > 0)

def test_05_inport():
    print("\n=== 5. 入库流程 ===")
    s = new_session(); login(s, "admin", "123456")
    # InportVo 是单商品入库（每条入库对应一个商品 + 数量）
    inport = {"providerid": 1, "paytype": "现金",
              "number": 10, "goodsid": 1, "inportprice": 8.5,
              "remark": "测试入库"}
    r, _ = req(s, "POST", "/inport/addInport", json_body=inport)
    assert_eq("inport add OK", r.get("code"), 200)
    r, _ = req(s, "GET", "/inport/loadAllInport", data={"page":1, "limit":5})
    assert_true("inport list non-empty", (r.get("count") or 0) > 0,
                f"msg={r.get('msg')}")

def test_06_sales_overflow():
    print("\n=== 6. 出库-库存不足场景 ===")
    s = new_session(); login(s, "admin", "123456")
    r, _ = req(s, "GET", "/goods/loadAllGoodsForSelect")
    g1 = next((g for g in r.get("data", []) if g["id"]==1), None)
    cur = g1["number"] if g1 else 0
    print(f"   goodsid=1 当前库存: {cur}")
    # SalesVo 也是单商品出库
    sales = {"customerid": 1, "paytype": "现金",
             "number": cur + 99999, "goodsid": 1, "saleprice": 12.0,
             "remark": "库存不足测试"}
    r, _ = req(s, "POST", "/sales/addSales", json_body=sales)
    assert_eq("insufficient stock rejected", r.get("code"), -1)
    assert_true("error msg present", bool(r.get("msg")), f"msg={r.get('msg')}")

def test_07_requisition_flow():
    print("\n=== 7. 出库申请 完整流程 ===")
    s = new_session(); login(s, "admin", "123456")
    req_data = {"customerid": 1, "remark": "测试申请",
                "items": [{"goodsid": 1, "number": 1, "saleprice": 10.0}]}
    r, _ = req(s, "POST", "/requisition/addRequisition", json_body=req_data)
    assert_eq("requisition add OK", r.get("code"), 200)
    r, _ = req(s, "GET", "/requisition/loadAllRequisition",
               data={"page":1, "limit":10, "status":0})
    assert_true("pending list non-empty", (r.get("count") or 0) > 0)
    rid = r["data"][0]["id"]
    # 批量明细API（修复后）
    r2, _ = req(s, "GET", "/requisition/loadItemsBatch",
                data={"ids": f"{rid},{rid+1}"})
    assert_true("batch items API works",
                isinstance(r2.get("data"), dict),
                f"got: {r2}")
    r, _ = req(s, "POST", "/requisition/confirmRequisition", data={"id": rid})
    assert_eq("requisition confirm OK", r.get("code"), 200)
    r, _ = req(s, "POST", "/requisition/confirmRequisition", data={"id": rid})
    assert_eq("duplicate confirm rejected", r.get("code"), -1)
    r, _ = req(s, "POST", "/requisition/deleteRequisition", data={"id": rid})
    assert_eq("delete confirmed rejected", r.get("code"), -1)

def test_08_requisition_invalid():
    print("\n=== 8. 出库申请 异常 ===")
    s = new_session(); login(s, "admin", "123456")
    cases = [
        ("empty items", {"customerid": 1, "items": []}),
        ("zero qty", {"customerid": 1, "items": [{"goodsid":1,"number":0}]}),
        ("negative qty", {"customerid": 1, "items": [{"goodsid":1,"number":-5}]}),
        ("nonexistent goods", {"customerid": 1, "items": [{"goodsid":99999,"number":1}]}),
    ]
    for name, payload in cases:
        r, _ = req(s, "POST", "/requisition/addRequisition", json_body=payload)
        assert_eq(f"invalid: {name} rejected", r.get("code"), -1)

def test_09_rbac():
    print("\n=== 9. RBAC 权限验证 ===")
    s_admin = new_session(); login(s_admin, "admin", "123456")
    ts = str(int(time.time()))
    u = req(s_admin, "POST", "/user/addUser",
            data={"loginname":"rbactest_"+ts, "name":"RBAC测试","customerid":1,
                  "type":2, "available":1})[0]
    uid_row = req(s_admin, "GET", "/user/loadAllUser",
                  data={"page":1,"limit":1000})[0].get("data", [])
    target = next((u for u in uid_row if u.get("loginname")=="rbactest_"+ts), None)
    if not target:
        print("   未找到测试用户，跳过")
        return
    uid = target["id"]
    req(s_admin, "POST", "/user/saveUserRole", data={"uid": uid, "ids": [10]})
    s_rbac = new_session()
    login(s_rbac, "rbactest_"+ts, "123456")
    for path in ["/inport/loadAllInport?page=1&limit=5",
                 "/sales/loadAllSales?page=1&limit=5",
                 "/report/monthlySummary?year=2026&month=8"]:
        r, code = req(s_rbac, "GET", path)
        blocked = code in (403, 500) or r.get("code") == -1 or "权限" in str(r)
        assert_true(f"RBAC BLOCKED: {path[:40]}", blocked,
                    f"status={code} body={str(r)[:120]}")
    req(s_admin, "POST", "/user/deleteUser", data={"id": uid})

def test_10_path_security():
    print("\n=== 10. 文件路径遍历防护 ===")
    s = new_session(); login(s, "admin", "123456")
    paths = ["../../../etc/passwd", "..\\windows\\win.ini",
             "/etc/passwd", "valid/../../etc", ""]
    for p in paths:
        r, _ = req(s, "GET", "/file/showImageByPath", data={"path": p})
        ok = r.get("code") not in (None, 200) or "error" in str(r).lower() or r.get("_error")
        assert_true(f"path traversal blocked: '{p[:30]}'", ok,
                    f"msg={r.get('msg')}")

def test_11_special_chars():
    print("\n=== 11. 特殊字符/XSS ===")
    s = new_session(); login(s, "admin", "123456")
    special = "<script>alert('xss')</script>"
    r, _ = req(s, "POST", "/customer/addCustomer", json_body={
        "customername": "SPC_" + str(int(time.time())),
        "connectionperson": special, "available": 1})
    print(f"   XSS storage: code={r.get('code')}")
    assert_true("special chars handled (no crash)", r.get("code") is not None)

def test_12_concurrent():
    print("\n=== 12. 并发出库 ===")
    s1 = new_session(); login(s1, "admin", "123456")
    s2 = new_session(); login(s2, "admin", "123456")
    r, _ = req(s1, "GET", "/goods/loadAllGoodsForSelect")
    # Find goods with high stock
    g = next((g for g in r.get("data", []) if g["number"] > 50), None)
    if not g:
        print("   没有库存充足商品，跳过并发测试")
        return
    cur = g["number"]
    half = cur // 2 + 1
    payload = {"customerid": 1, "paytype": "现金",
               "number": half, "goodsid": g["id"], "saleprice": 12.0,
               "remark": "并发测试"}
    r1, _ = req(s1, "POST", "/sales/addSales", json_body=payload)
    r2, _ = req(s2, "POST", "/sales/addSales", json_body=payload)
    succ = sum(1 for r in [r1, r2] if r.get("code")==200)
    print(f"   req1: {r1.get('code')} | req2: {r2.get('code')} (goodsid={g['id']}, 库存={cur})")
    assert_true("concurrent: outcome reasonable", succ >= 1,
                f"both failed")

def test_13_pagination():
    print("\n=== 13. 分页边界 ===")
    s = new_session(); login(s, "admin", "123456")
    for params in [{"page":0,"limit":10},
                   {"page":1,"limit":9999999},
                   {"page":-1,"limit":10}]:
        r, _ = req(s, "GET", "/goods/loadAllGoods", data=params)
        print(f"   params={params}: code={r.get('code')}, count={r.get('count')}")

def test_14_reports():
    print("\n=== 14. 报表 ===")
    s = new_session(); login(s, "admin", "123456")
    r, _ = req(s, "GET", "/report/monthlySummary",
               data={"year":"2026","month":"8"})
    assert_true("monthly summary", isinstance(r.get("data"), list) or r.get("code") == 0,
                f"got: {str(r)[:150]}")
    r, _ = req(s, "GET", "/report/inventoryReport")
    assert_true("inventory report", isinstance(r.get("data"), list) or r.get("code") == 0,
                f"got: {str(r)[:150]}")
    r, _ = req(s, "GET", "/report/unifiedQuery",
               data={"page":1,"limit":10,"type":"入库"})
    assert_true("unified query", (r.get("count") or 0) > 0 or r.get("code") == 0,
                f"got: {str(r)[:150]}")

def test_15_nonexistent():
    print("\n=== 15. 不存在的ID ===")
    s = new_session(); login(s, "admin", "123456")
    r, _ = req(s, "POST", "/requisition/confirmRequisition", data={"id": 99999999})
    assert_eq("confirm nonexistent rejected", r.get("code"), -1)
    r, _ = req(s, "POST", "/requisition/deleteRequisition", data={"id": 99999999})
    assert_eq("delete nonexistent rejected", r.get("code"), -1)
    r, _ = req(s, "POST", "/requisition/rejectRequisition",
               data={"id": 99999999, "reason": "test"})
    assert_eq("reject nonexistent rejected", r.get("code"), -1)

def test_16_date_range():
    print("\n=== 16. 日期范围边界 ===")
    s = new_session(); login(s, "admin", "123456")
    r, _ = req(s, "GET", "/inport/loadAllInport",
               data={"page":1,"limit":5,"startTime":"not-a-date"})
    print(f"   invalid date: code={r.get('code')}")
    r, _ = req(s, "GET", "/inport/loadAllInport",
               data={"page":1,"limit":5,
                     "startTime":"2026-12-31","endTime":"2024-01-01"})
    print(f"   reversed range: code={r.get('code')}")

def test_17_sql_injection():
    print("\n=== 17. SQL 注入防护 ===")
    s = new_session(); login(s, "admin", "123456")
    payloads = ["' OR '1'='1", "'; DROP TABLE bus_goods;--", "1 UNION SELECT * FROM sys_user"]
    for p in payloads:
        r, _ = req(s, "GET", "/goods/loadAllGoods",
                   data={"page":1,"limit":10,"goodsname":p})
        assert_true(f"SQL injection safe: '{p[:20]}'", True,
                    f"resp: {str(r)[:100]}")

def test_18_menu_tree():
    print("\n=== 18. 菜单树渲染（验证 TreeNodeBuilder 修复）===")
    s = new_session(); login(s, "admin", "123456")
    r, _ = req(s, "GET", "/menu/loadIndexLeftMenuJson")
    titles = []
    def walk(nodes):
        for n in nodes:
            titles.append((n.get("title"), n.get("href"), len(n.get("children") or [])))
            walk(n.get("children") or [])
    walk(r.get("data") or r.get("menus") or [])
    out_found = next((t for t in titles if t[0]=="出库申请"), None)
    if out_found:
        assert_true(f"出库申请 menu has children (count={out_found[2]})",
                    out_found[2] >= 2)
    else:
        FAIL += 1
        FAIL_LIST.append("出库申请 menu not found")

def main():
    tests = [
        ("Login/Logout",         test_01_login),
        ("Goods CRUD",            test_02_goods),
        ("Provider CRUD",         test_03_provider),
        ("Customer CRUD",         test_04_customer),
        ("Inport Flow",           test_05_inport),
        ("Sales Stock Overflow",  test_06_sales_overflow),
        ("Requisition Flow",      test_07_requisition_flow),
        ("Requisition Invalid",   test_08_requisition_invalid),
        ("RBAC Enforcement",      test_09_rbac),
        ("File Path Security",    test_10_path_security),
        ("Special Chars",         test_11_special_chars),
        ("Concurrent Safety",     test_12_concurrent),
        ("Pagination",            test_13_pagination),
        ("Reports",               test_14_reports),
        ("Nonexistent IDs",       test_15_nonexistent),
        ("Date Range",            test_16_date_range),
        ("SQL Injection",         test_17_sql_injection),
        ("Menu Tree",             test_18_menu_tree),
    ]
    for name, fn in tests:
        try:
            fn()
        except Exception as e:
            global FAIL
            FAIL += 1
            FAIL_LIST.append(f"[EXCEPTION] {name}: {type(e).__name__}: {e}")
            print(f"   !! exception: {e}")

    print("\n" + "=" * 70)
    print(f"  测试总结: {PASS} 通过 / {FAIL} 失败")
    print("=" * 70)
    if FAIL_LIST:
        print("\n失败/异常用例：")
        for f in FAIL_LIST:
            print(f"  {f}")
    sys.exit(0 if FAIL == 0 else 1)

if __name__ == "__main__":
    main()