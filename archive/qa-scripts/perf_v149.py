#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v1.4.9 性能实证：索引审计 + 端点延迟基准。

为什么要有这个脚本 —— 静态扫描"猜 N+1"噪音极大（v1.4.9 首次扫描 6 处候选经复核全部假阳性），
故性能维度改为**只测可观测的事实**：
  A. 索引审计：从 mapper XML 里提取 WHERE/JOIN/ORDER BY 真正用到的 (表, 列)，
     对照数据库 SHOW INDEX 的实际索引，找出"被频繁过滤却不是任何索引首列"的列 —— 这才是缺失索引。
     仅对行数较大的表报告（小表全表扫描比索引查找更快，报出来是噪音）。
  B. 端点延迟：对全部无参/分页 GET 接口各跑 N 次，统计 min/中位/max，
     找出真正的慢接口（>200ms）。慢接口才是优化的起点，不是"看起来像 N+1"。
"""
import json
import os
import re
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import http.cookiejar

BASE = "http://localhost:8081"
MDB = r"D:/Dwarehouse/mariadb/bin/mariadb.exe"
WARE = r"C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse"
JAVA_SRC = os.path.join(WARE, "warehouse-back/src/main/java")
MAPPER_DIR = os.path.join(WARE, "warehouse-back/src/main/resources/mapper")

SLOW_MS = 200.0
BIG_ROWS = 200          # 只对超过此行的表报"缺索引"
ROUNDS = 7

PASS, FAIL, WARN, INFO = [], [], [], []


def ok(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(f"  [{'PASS' if cond else 'FAIL'}] {name}" + (f"  -- {detail}" if detail else ""))


def warn(name, detail=""):
    WARN.append(name)
    print(f"  [WARN] {name}" + (f"  -- {detail}" if detail else ""))


def info(name, detail=""):
    INFO.append(name)
    print(f"  [INFO] {name}" + (f"  -- {detail}" if detail else ""))


def section(t):
    print(f"\n{'=' * 78}\n{t}\n{'=' * 78}")


def sql(q):
    r = subprocess.run(
        [MDB, "-uroot", "-p123456", "--default-character-set=utf8mb4", "warehouse", "-e", q],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode != 0:
        return {"__error__": (r.stderr or "").strip()}
    lines = [l for l in (r.stdout or "").splitlines() if l.strip()]
    if not lines:
        return []
    head = lines[0].split("\t")
    return [dict(zip(head, l.split("\t"))) for l in lines[1:]]


class Session:
    def __init__(self):
        self.cj = http.cookiejar.CookieJar()
        self.op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cj))

    def _do(self, req):
        try:
            with self.op.open(req, timeout=60) as r:
                return r.status, r.read().decode("utf-8", "replace")
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode("utf-8", "replace")
        except Exception as e:  # noqa: BLE001
            return -1, f"__EXC__ {e}"

    def post_form(self, path, data):
        body = urllib.parse.urlencode(data, doseq=True).encode()
        return self._do(urllib.request.Request(
            BASE + path, data=body,
            headers={"Content-Type": "application/x-www-form-urlencoded"}))

    def post_json(self, path, obj):
        body = json.dumps(obj).encode()
        return self._do(urllib.request.Request(
            BASE + path, data=body, headers={"Content-Type": "application/json"}))

    def get(self, path, params=None):
        url = BASE + path
        if params:
            url += "?" + urllib.parse.urlencode(params)
        return self._do(urllib.request.Request(url))

    def timed(self, path, params=None):
        """返回 (耗时ms, HTTP状态, 响应体)"""
        t0 = time.perf_counter()
        st, txt = self.get(path, params)
        return (time.perf_counter() - t0) * 1000.0, st, txt


# =====================================================================
# A. 索引审计
# =====================================================================

def collect_predicate_columns():
    """从 mapper XML 提取 (表, 涉及列)。

    按 <select|update|delete|insert> **逐条语句**解析：先在语句内定位表名，
    再收集该语句里出现比较/排序的列 —— 有别名限定时取别名对应表，
    无别名且语句只涉及单表时归给该表（多表时无法判定，丢弃以免误报）。
    """
    usage = {}
    if not os.path.isdir(MAPPER_DIR):
        return usage
    for dp, _dn, fn in os.walk(MAPPER_DIR):
        for f in fn:
            if not f.endswith(".xml"):
                continue
            t = open(os.path.join(dp, f), encoding="utf-8", errors="replace").read()
            t = re.sub(r"<!--.*?-->", " ", t, flags=re.S)
            for st in re.finditer(
                    r"<(select|update|delete)\b[^>]*>(.*?)</\1>", t, re.S | re.I):
                # 必须先剥掉 XML 标签再取列名 —— 否则 <foreach collection="ids" item="id"
                # open="(" close=")" separator=","> 里的属性会被当成 "列 = 值" 的比较式，
                # 于是报出一堆 sys_role_permission.close/foreach/item 之类的假缺陷。
                body = re.sub(r"<[^>]*>", " ", st.group(2))
                tables = {}
                # 表名 → 别名（FROM t / JOIN t [AS] alias）
                for m in re.finditer(
                        r"\b(?:from|join)\s+([a-zA-Z_][a-zA-Z0-9_]*)"
                        r"(?:\s+(?:as\s+)?([a-zA-Z_][a-zA-Z0-9_]*))?", body, re.I):
                    tb = m.group(1).lower()
                    if tb in ("select", "where", "dual"):
                        continue
                    tables[tb] = tb
                    alias = (m.group(2) or "").lower()
                    if alias and alias not in ("on", "where", "left", "inner", "join", "group",
                                               "order", "having", "set", "and", "or", "as"):
                        tables[alias] = tb
                if not tables:
                    continue
                real = set(v for k, v in tables.items() if k == v)
                cols = set()

                def add(alias_or_col, col=None):
                    if col is None:
                        if len(real) == 1:
                            cols.add((next(iter(real)), alias_or_col.lower()))
                        return
                    tb = tables.get(alias_or_col.lower())
                    if tb:
                        cols.add((tb, col.lower()))

                for m in re.finditer(
                        r"\b([a-zA-Z_][a-zA-Z0-9_]*)(?:\.([a-zA-Z_][a-zA-Z0-9_]*))?"
                        r"\s*(?:=|<>|!=|>=|<=|>|<|\blike\b|\bin\b)", body, re.I):
                    add(m.group(1), m.group(2))
                for m in re.finditer(r"\border\s+by\s+([^<]+)", body, re.I):
                    for part in m.group(1).split(","):
                        mm = re.match(
                            r"\s*([a-zA-Z_][a-zA-Z0-9_]*)(?:\.([a-zA-Z_][a-zA-Z0-9_]*))?",
                            part)
                        if mm:
                            add(mm.group(1), mm.group(2))
                for tb, c in cols:
                    usage.setdefault(tb, set()).add(c)
    return usage


def table_row_count(t):
    r = sql(f"SELECT COUNT(*) n FROM {t}")
    if isinstance(r, dict) or not r:
        return None
    try:
        return int(r[0]["n"])
    except (TypeError, ValueError, KeyError):
        return None


def leading_index_columns(t):
    """返回建了索引且位于索引首列的列集合"""
    rows = sql(f"SHOW INDEX FROM {t}")
    if isinstance(rows, dict):
        return set()
    out = set()
    for r in rows:
        if str(r.get("Seq_in_index")) == "1":
            out.add((r.get("Column_name") or "").lower())
    return out


def audit_indexes():
    section("A. 索引审计（mapper 实际过滤列 vs 数据库真实索引）")
    usage = collect_predicate_columns()
    if not usage:
        warn("未解析到任何 mapper 过滤列")
        return
    missing = []
    checked = 0
    for tb in sorted(usage):
        cnt = table_row_count(tb)
        if cnt is None:
            continue
        idx = leading_index_columns(tb)
        if not idx:
            continue
        checked += 1
        for col in sorted(usage[tb]):
            if col in ("id",) or col in idx:
                continue
            # 该列是否出现在任何索引的非首列（说明是组合索引的后缀，仍可能优化前缀）
            if cnt >= BIG_ROWS:
                missing.append((tb, col, cnt, len(idx)))
    info(f"审计覆盖 {checked} 张被 mapper 引用的表，行数门槛 {BIG_ROWS}")
    if missing:
        for tb, col, cnt, nidx in missing:
            warn(f"{tb}.{col} 被 WHERE/ORDER BY 使用，但不是任何索引的首列（表 {cnt} 行，现有 {nidx} 个索引首列）")
    else:
        info("未发现「高行数表 + 过滤列无索引」的组合",
             "小表全表扫描优于索引查找，不列为缺陷")


# =====================================================================
# B. 端点延迟基准
# =====================================================================

def _join(prefix, path):
    """拼接类级前缀与方法级路径。

    本项目写法不统一：类级既有 '/category' 也有裸 'inport'，方法级一律是裸的
    'loadAllCategory'。直接相加会得到 '/categoryloadAllCategory'（首版就这么错了，
    49 个端点全部 404），故这里补齐缺失的斜杠。
    """
    if prefix and not prefix.startswith("/"):
        prefix = "/" + prefix
    if not prefix:
        return path if path.startswith("/") else "/" + path
    if not path:
        return prefix
    if prefix.endswith("/") or path.startswith("/"):
        return prefix + path
    return prefix + "/" + path


def collect_get_endpoints():
    """扫描类级前缀 + 方法级映射，产出可基准的 GET 路径。

    本项目 173 处方法级映射全部写成裸 @RequestMapping("x")（零 @GetMapping，
    零 @PostMapping），故不能只认 @GetMapping —— 首版采集器因此只找到 1 个端点。
    裸 @RequestMapping 默认接受任意 HTTP 方法，GET 可用；仅排除显式声明 POST 的。
    """
    eps = set()
    for dp, _dn, fn in os.walk(JAVA_SRC):
        for f in fn:
            if not f.endswith("Controller.java"):
                continue
            t = open(os.path.join(dp, f), encoding="utf-8", errors="replace").read()
            cls = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]+)"', t)
            prefix = cls.group(1) if cls else ""
            cls_end = t.find("class ", cls.end() if cls else 0)
            for m in re.finditer(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"([^)]*)\)', t):
                if m.start() < cls_end:
                    continue
                if "RequestMethod.POST" in m.group(2):
                    continue
                eps.add(_join(prefix, m.group(1)))
            for m in re.finditer(r'@GetMapping\(\s*(?:value\s*=\s*)?"?([^")\s]*)"?', t):
                eps.add(_join(prefix, m.group(1)))
    return sorted(eps)


def bench(sess):
    section("B. 端点延迟基准（真实 HTTP，每接口 %d 次，找 >%.0fms 的慢接口）" % (ROUNDS, SLOW_MS))
    # 安全红线：裸 @RequestMapping 默认接受 GET，若把写接口一并基准，等于对着生产库连点 7 次按钮。
    # 故只保留"读语义"端点（load/list/page/get/detail/tree/stats/count/current/validate/check）。
    DESTRUCTIVE = ("delete", "remove", "clear", "reset", "drop", "logout", "cancel", "revoke",
                   "withdraw", "generate", "sync", "backup", "restore", "import", "export",
                   "download", "add", "update", "save", "confirm", "audit", "reject", "claim",
                   "execute", "rollback", "transfer", "submit", "modify", "edit")
    READONLY = ("load", "list", "page", "get", "detail", "tree", "stats", "count", "current",
                "validate", "check", "select", "query", "find", "exporttemplate", "index", "home")
    cands = collect_get_endpoints()
    eps = []
    for e in cands:
        if re.search(r"\{|\}", e):
            continue
        low = e.lower()
        if any(k in low for k in DESTRUCTIVE):
            continue
        if not any(k in low for k in READONLY):
            continue
        eps.append(e)
    info(f"可基准只读 GET 接口 {len(eps)} 个",
         f"候选 {len(cands)} 个，已排除路径变量与写语义端点（安全红线）")

    slow, results = [], []
    for ep in eps:
        params = None
        if any(k in ep.lower() for k in ("loadall", "list", "page")):
            params = {"page": 1, "limit": 10}
        times, sts, last = [], [], ""
        last_status = None
        for _ in range(ROUNDS):
            ms, st, txt = sess.timed(ep, params)
            last_status = st
            if st == -1 or "__EXC__" in txt:
                times = []
                break
            if st == 405:          # 该端点实际只接受 POST，不属 GET 基准范围
                times = []
                break
            times.append(ms)
            sts.append(st)
            last = txt
        if not times:
            if last_status == 405:
                continue
            info(f"[跳过/异常] {ep}  status={last_status} resp={(last or '')[:90]!r}")
            continue
        med = statistics.median(times)
        results.append((ep, min(times), med, max(times), sts[0]))
        if med > SLOW_MS:
            slow.append((ep, med, max(times), len(last)))
    results.sort(key=lambda x: -x[2])
    print("  --- 最慢 12 个接口（按中位耗时） ---")
    for ep, mn, md, mx, st in results[:12]:
        print(f"    {md:8.1f}ms  中位  (min {mn:7.1f} / max {mx:8.1f})  HTTP={st}  {ep}")
    if slow:
        for ep, md, mx, ln in slow:
            warn(f"慢接口 {ep}", f"中位 {md:.0f}ms / 最大 {mx:.0f}ms，响应 {ln}B")
    else:
        info("无超过阈值的慢接口", f"全部 {len(results)} 个接口中位耗时均 ≤ {SLOW_MS:.0f}ms")
    return results


def bench_import(sess, n=300):
    """主数据导入吞吐基准。

    精确 N+1 扫描（scan_n1_v149.py）指出 4 处"循环体内发起 DB 调用"，其中商品/供应商
    导入是**纯插入**（无库存耦合），是否值得批量化必须用数字说话，而不是凭"看起来像 N+1"。
    """
    section(f"C. 主数据导入吞吐基准（{n} 行供应商）")
    r = sql("SELECT table_name t FROM information_schema.tables "
            "WHERE table_schema='warehouse' AND table_name IN ('bus_provider','provider')")
    tbl = r[0]["t"] if isinstance(r, list) and r else "bus_provider"
    info("供应商表名", tbl)

    tag = "V149PERF" + time.strftime("%H%M%S")
    rows = [[f"{tag}-{i}", "联系人", "13800000000", "河北省承德市", "a@b.c", "", "067000"]
            for i in range(n)]
    t0 = time.perf_counter()
    st, txt = sess.post_json("/provider/importProvider", {"rows": rows})
    ms = (time.perf_counter() - t0) * 1000.0
    info("导入接口返回", f"HTTP={st} {txt[:170]}")

    got = sql(f"SELECT COUNT(*) n FROM {tbl} WHERE providername LIKE '{tag}%'")
    cnt = int(got[0]["n"]) if isinstance(got, list) and got else 0
    ok(f"C1 {n} 行导入全部落库", cnt == n,
       f"落库 {cnt} 行，总耗时 {ms:.0f}ms，单行均 {ms / max(n, 1):.2f}ms")

    sql(f"DELETE FROM {tbl} WHERE providername LIKE '{tag}%'")
    left = sql(f"SELECT COUNT(*) n FROM {tbl} WHERE providername LIKE '{tag}%'")
    lc = int(left[0]["n"]) if isinstance(left, list) and left else -1
    ok("C2 基准数据已清理（零残留）", lc == 0, f"剩余 {lc} 行")
    return ms, cnt


def main():
    sess = Session()
    st, txt = sess.post_form("/login/login", {"loginname": "admin", "pwd": "123456"})
    if not (st == 200 and '"code":200' in txt.replace(" ", "")):
        print(f"[FATAL] 登录失败 HTTP={st} body={txt[:200]}")
        return 2
    print("[OK] 已登录 admin")

    audit_indexes()
    bench(sess)
    bench_import(sess)

    section("结果汇总")
    print(f"  通过 {len(PASS)} 项，失败 {len(FAIL)} 项，告警 {len(WARN)} 项，观察 {len(INFO)} 项")
    if FAIL:
        print("\n  失败清单：")
        for f in FAIL:
            print(f"    - {f}")
    if WARN:
        print("\n  告警清单：")
        for w in WARN:
            print(f"    - {w}")
    print(f"\nRESULT: {'OK' if not FAIL else str(len(FAIL)) + ' FAILED'}")
    return 0 if not FAIL else 1


if __name__ == "__main__":
    sys.exit(main())
