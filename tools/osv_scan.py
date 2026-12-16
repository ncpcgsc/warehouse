# -*- coding: utf-8 -*-
"""后端依赖在线漏洞扫描（阶段 2 / I-3）：Maven 坐标 → OSV 漏洞库（api.osv.dev）。

背景：`tools/verify_cve_watchlist.py` 是离线"已知漏洞拦截网"（人工登记、零网络）；
本脚本补上"自动发现"这一半：把 `mvn dependency:list` 解析出的运行时依赖坐标逐个提交
OSV（Google 维护的开源漏洞聚合库，覆盖 Maven ecosystem），输出命中清单。

用法（需联网）：
    mvn -o -B -f warehouse-back/pom.xml dependency:list \
        -DoutputFile=deps.txt -DincludeScope=runtime
    python tools/osv_scan.py deps.txt
    python tools/osv_scan.py --self-test

口径说明：
- 只做**报告**（report-only），不改 pom、不阻断构建；发现命中后由人评估是升级还是登记豁免。
- 命中结果需人工复核：OSV 的 Maven ecosystem 条目偶尔把"仅在特定配置/传输层触发"的漏洞也列入。
- 与 watchlist 的关系：watchlist 离线兜底（CI 必跑、无网络可用）；本脚本是发现渠道。
"""
from __future__ import annotations

import json
import re
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor

OSV_URL = "https://api.osv.dev/v1/query"
_COORD_RE = re.compile(r"^\s*([\w.\-]+):([\w.\-]+):([\w.\-]+)\s*$")
_DEPLIST_RE = re.compile(r"^\s+([\w.\-]+):([\w.\-]+):jar:([^:]+):")


def parse_coords(text: str) -> list[tuple[str, str, str]]:
    """兼容两种输入：mvn dependency:list 原始输出，或每行 group:artifact:version。"""
    coords: set[tuple[str, str, str]] = set()
    for line in text.splitlines():
        m = _COORD_RE.match(line)
        if m:
            coords.add((m.group(1), m.group(2), m.group(3)))
            continue
        m = _DEPLIST_RE.match(line)
        if m:
            coords.add((m.group(1), m.group(2), m.group(3)))
    return sorted(coords)


def severity_of(vuln: dict) -> str:
    """从 OSV 条目里取最高严重度；无 severity 字段时看 database_specific.severity。"""
    best = "UNKNOWN"
    order = ["UNKNOWN", "LOW", "MODERATE", "HIGH", "CRITICAL"]
    sev = (vuln.get("database_specific") or {}).get("severity")
    if isinstance(sev, str) and sev.upper() in order:
        best = sev.upper()
    for s in vuln.get("severity") or []:
        t = str(s.get("type", "")).upper()
        if "CVSS" in t:
            # CVSS 分数字符串由 OSV 提供，按向量粗略推断：有 CVSS 即记为 HIGH（保守），
            # 精确等级以 database_specific.severity 为准
            if best == "UNKNOWN":
                best = "HIGH"
    return best


def summarize(results: list[dict]) -> dict:
    """results: [{coord, vulns:[{id, summary, severity, fixed}]}] → 统计。纯函数便于自测。"""
    hits = [r for r in results if r.get("vulns")]
    by_sev: dict[str, int] = {}
    for r in hits:
        for v in r["vulns"]:
            by_sev[v["severity"]] = by_sev.get(v["severity"], 0) + 1
    return {
        "scanned": len(results),
        "hit_packages": len(hits),
        "hit_total": sum(len(r["vulns"]) for r in hits),
        "by_severity": by_sev,
        "hits": hits,
    }


def query_one(coord: tuple[str, str, str]) -> dict:
    group, artifact, version = coord
    payload = {"package": {"ecosystem": "Maven", "name": f"{group}:{artifact}"}, "version": version}
    req = urllib.request.Request(
        OSV_URL, data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=25) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    vulns = []
    for v in data.get("vulns", []):
        fixed = []
        for a in v.get("affected", []):
            for r in a.get("ranges", []):
                for ev in r.get("events", []):
                    if "fixed" in ev:
                        fixed.append(ev["fixed"])
        vulns.append({
            "id": v.get("id", ""),
            "aliases": v.get("aliases", []),
            "summary": (v.get("summary") or v.get("details") or "")[:160],
            "severity": severity_of(v),
            "fixed": sorted(set(fixed)),
        })
    return {"coord": ":".join(coord), "vulns": vulns}


def self_test() -> int:
    text = ("   org.apache.poi:poi-ooxml:jar:5.4.1:compile -- module x\n"
            "org.example:demo:1.0.0\n")
    assert parse_coords(text) == [
        ("org.apache.poi", "poi-ooxml", "5.4.1"), ("org.example", "demo", "1.0.0")], "坐标解析口径错误"
    sample = [
        {"coord": "a:b:1", "vulns": [{"id": "CVE-1", "severity": "HIGH", "summary": "x", "fixed": ["2"]}]},
        {"coord": "c:d:1", "vulns": []},
        {"coord": "e:f:1", "vulns": [{"id": "CVE-2", "severity": "MODERATE", "summary": "y", "fixed": []}]},
    ]
    s = summarize(sample)
    assert s["scanned"] == 3 and s["hit_packages"] == 2 and s["hit_total"] == 2
    assert s["by_severity"] == {"HIGH": 1, "MODERATE": 1}
    assert summarize([])["hit_total"] == 0
    print("[osv-scan] self-test PASS：坐标解析 + 汇总统计断言通过")
    return 0


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == "--self-test":
        return self_test()
    if len(argv) != 2:
        print("[osv-scan] 用法: osv_scan.py <coords|deplist.txt> | --self-test", file=sys.stderr)
        return 2
    coords = parse_coords(open(argv[1], encoding="utf-8", errors="ignore").read())
    if not coords:
        print("[osv-scan] 未解析到任何 Maven 坐标", file=sys.stderr)
        return 2
    with ThreadPoolExecutor(max_workers=8) as pool:
        results = list(pool.map(query_one, coords))
    s = summarize(results)
    print(f"[osv-scan] 扫描 {s['scanned']} 个依赖坐标 → 命中 {s['hit_packages']} 个包 / "
          f"{s['hit_total']} 条漏洞 {s['by_severity']}")
    for h in s["hits"]:
        print(f"  {h['coord']}")
        for v in h["vulns"]:
            fixed = ",".join(v["fixed"][:3]) or "无修复版本"
            print(f"    - [{v['severity']}] {v['id']} 修复:{fixed} | {v['summary']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
