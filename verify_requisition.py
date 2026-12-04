import urllib.request, urllib.parse, json, http.cookiejar, subprocess, sys

BASE = "http://127.0.0.1:8081"
MARIADB = "C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse/mariadb/bin/mariadb.exe"

def sql(q):
    out = subprocess.run([MARIADB, "-uroot", "-p123456", "warehouse", "-e", q],
                         capture_output=True, text=True)
    return out.stdout.strip()

def req(session, method, path, data=None, json_body=None, headers=None):
    url = BASE + path
    h = {"Accept": "application/json"}
    if headers: h.update(headers)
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
            try: return json.loads(txt)
            except: return {"_raw": txt, "_code": resp.status}
    except urllib.error.HTTPError as e:
        return {"_error": e.read().decode("utf-8","ignore"), "_code": e.code}

def new_session():
    cj = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))

def login(session, loginname, pwd):
    return req(session, "POST", "/login/login", data={"loginname": loginname, "pwd": pwd})

print("=== 1. 登录 admin ===")
s = new_session()
print(login(s, "admin", "123456"))

print("=== 2. 提交申请前库存 ===")
print(sql("SELECT number FROM bus_goods WHERE id=1;"))

print("=== 3. 提交出库申请 (customerid=1, goodsid=1 x3) ===")
r = req(s, "POST", "/requisition/addRequisition",
        json_body={"customerid": 1, "remark": "E2E测试",
                   "items": [{"goodsid": 1, "number": 3, "saleprice": 12.5, "remark": "急用"}]})
print(r)
rid = None
if r.get("code") == 200:
    row = sql("SELECT id,status,customerid,applyuser FROM bus_requisition ORDER BY id DESC LIMIT 1;")
    print("DB requisition:", row)
    rid = row.split("\n")[1].split("\t")[0]

print("=== 4. 查看明细 ===")
if rid:
    print(req(s, "GET", "/requisition/loadRequisitionItems", data={"requisitionid": rid}))

print("=== 5. 库管员确认出库 ===")
if rid:
    print(req(s, "POST", "/requisition/confirmRequisition", data={"id": rid}))
    print("确认后状态:", sql(f"SELECT status,operateperson FROM bus_requisition WHERE id={rid};"))
    print("出库后库存(应 71-3=68):", sql("SELECT number FROM bus_goods WHERE id=1;"))
    print("bus_sales 新出库记录:", sql(f"SELECT id,customerid,goodsid,number FROM bus_sales WHERE customerid=1 ORDER BY id DESC LIMIT 1;"))

print("=== 6. 创建 部门领料员 + 库管员 测试账号 ===")
# 用 admin 调 addUser 创建，默认密码123456
u1 = req(s, "POST", "/user/addUser", data={"loginname":"qa_dept1","name":"QA部门","customerid":1,"type":2,"available":1})
u2 = req(s, "POST", "/user/addUser", data={"loginname":"qa_keeper1","name":"QA库管","type":2,"available":1})
print("addUser dept:", u1, "| keeper:", u2)
uid1 = sql("SELECT id FROM sys_user WHERE loginname='qa_dept1';").split("\n")[-1]
uid2 = sql("SELECT id FROM sys_user WHERE loginname='qa_keeper1';").split("\n")[-1]
print("uid dept:", uid1, "| uid keeper:", uid2)
print("分配角色 部门领料员(10):", req(s, "POST", "/user/saveUserRole", data={"uid": uid1, "ids": [10]}))
print("分配角色 库管员(9):", req(s, "POST", "/user/saveUserRole", data={"uid": uid2, "ids": [9]}))

print("=== 7. 部门领料员提交(不传customerid,应强制本部门1) ===")
sd = new_session()
print(login(sd, "qa_dept1", "123456"))
r2 = req(sd, "POST", "/requisition/addRequisition",
         json_body={"remark":"部门自助","items":[{"goodsid":2,"number":2}]})
print("submit:", r2)
print("DB 该申请 customerid(应=1):", sql("SELECT customerid,status FROM bus_requisition WHERE applyuser='QA部门' ORDER BY id DESC LIMIT 1;"))
print("部门用户只能看本部门:", req(sd, "GET", "/requisition/loadAllRequisition", data={"page":1,"limit":10}))

print("=== 8. 库管员待办可见 + 确认 ===")
sk = new_session()
print(login(sk, "qa_keeper1", "123456"))
menus = req(sk, "GET", "/menu/loadIndexLeftMenuJson")
titles = []
def walk(nodes):
    for n in nodes:
        titles.append((n.get("title"), n.get("href")))
        walk(n.get("children") or [])
walk(menus.get("data") or menus.get("menus") or [])
print("库管员可见菜单含'出库申请'?:", any(t[0]=="出库申请" for t in titles), "| 待办确认href:", any(t[1]=="/business/requisition/todo" for t in titles))
pending = req(sk, "GET", "/requisition/loadAllRequisition", data={"page":1,"limit":10,"status":0})
print("库管员待办(全部部门):", pending)
pid = None
if pending.get("data"):
    pid = pending["data"][0]["id"]
    print("库管员确认待办 #", pid, ":", req(sk, "POST", "/requisition/confirmRequisition", data={"id": pid}))

print("=== 9. 清理测试数据 ===")
if rid: sql(f"DELETE FROM bus_requisition WHERE id={rid};")
sql("DELETE FROM bus_requisition WHERE applyuser IN ('QA部门');")
sql("DELETE FROM sys_user WHERE loginname IN ('qa_dept1','qa_keeper1');")
print("cleanup done")
print("DONE")
