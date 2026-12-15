# -*- coding: utf-8 -*-
"""CVE 观察名单门禁（P1 / B3，离线可判定的已知漏洞拦截网）。

背景：`dependency_audit.py` 只做版本红线，自述"非 CVE 扫描结论"；`npm audit`
需联网，当前环境不可用。本工具读取 `tools/cve_watchlist.md`（已确认来源的
CVE + 受影响精确版本），离线判定当前依赖是否落入受影响版本区间。

边界（诚实声明）：
  - 本门禁只覆盖**已登记**的 CVE，不等于"无漏洞证明"；
  - 在线全量扫描（npm audit / OWASP dependency-check）仍需在联网环境单独执行；
  - 名单只登记有据可查的条目，禁止编造，防止假阳性污染。

纯函数 evaluate(pom_deps, front_versions, watch_text)，零第三方依赖，可喂坏样本自测。
用法：
    python tools/verify_cve_watchlist.py
    python tools/verify_cve_watchlist.py --self-test
"""
from __future__ import annotations

import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
POM = os.path.join(ROOT, "warehouse-back", "pom.xml")
LOCK = os.path.join(ROOT, "warehouse-front", "package-lock.json")
WATCH = os.path.join(ROOT, "tools", "cve_watchlist.md")


def parse_watchlist(text: str) -> list[dict]:
    """解析规则表，返回 [{component, affected:set, cve, fixed, basis}]。"""
    rules: list[dict] = []
    for line in text.splitlines():
        if not line.strip().startswith('|'):
            continue
        cells = [c.strip() for c in line.strip().strip('|').split('|')]
        if len(cells) < 5 or cells[0] in ('组件', '---'):
            continue
        if not re.match(r'^CVE-\d{4}-\d+$', cells[2]):
            continue
        affected = {v.strip() for v in cells[1].split(',') if v.strip()}
        rules.append({'component': cells[0], 'affected': affected,
                      'cve': cells[2], 'fixed': cells[3], 'basis': cells[4]})
    return rules


def front_versions(lock_obj: dict) -> dict[str, str]:
    packages = lock_obj.get("packages", {})
    declared = packages.get("", {}).get("dependencies", {})
    return {n: packages.get("node_modules/" + n, {}).get("version", "MISSING")
            for n in declared}


def evaluate(pom_deps: dict[str, str], front: dict[str, str], watch_text: str) -> tuple[list[str], list[dict]]:
    """纯函数：返回 (问题列表, 解析出的规则列表)。空 problems = PASS。"""
    rules = parse_watchlist(watch_text)
    problems: list[str] = []
    if not rules:
        problems.append("R0 CVE 名单无有效规则（门禁失效，禁止恒真）")
    versions = dict(pom_deps)
    versions.update(front)
    for r in rules:
        comp = r['component']
        got = versions.get(comp)
        if got is None:
            continue  # 名单组件不在当前依赖树，跳过（不算命中也不算异常）
        if got in r['affected']:
            problems.append(f"CVE 命中：{comp}@{got} 受 {r['cve']} 影响"
                            f"（修复版本 {r['fixed']}；{r['basis']}）")
    return problems, rules


def load_pom_deps(pom_text: str) -> dict[str, str]:
    """复用 dependency_audit 的解析口径（同目录导入，纯函数）。"""
    import dependency_audit as da
    _, deps = da.parse_pom(pom_text)
    return {aid: v for aid, (v, _) in deps.items()}


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[cve-watch] 用法: verify_cve_watchlist.py | --self-test', file=sys.stderr)
        return 2
    with open(POM, encoding='utf-8') as f:
        pom_deps = load_pom_deps(f.read())
    with open(LOCK, encoding='utf-8') as f:
        front = front_versions(json.load(f))
    with open(WATCH, encoding='utf-8') as f:
        watch = f.read()
    problems, rules = evaluate(pom_deps, front, watch)
    if problems:
        for p in problems:
            print('  - ' + p)
        print(f'[cve-watch] FAIL：{len(problems)} 项', file=sys.stderr)
        return 1
    print(f'[cve-watch] PASS：{len(rules)} 条已登记 CVE 规则，当前依赖均未命中受影响版本')
    print('[cve-watch] 声明：离线已知漏洞拦截网，非全量扫描；在线 CVE 匹配需联网环境单独执行')
    return 0


def self_test() -> int:
    with open(POM, encoding='utf-8') as f:
        deps = load_pom_deps(f.read())
    with open(LOCK, encoding='utf-8') as f:
        front = front_versions(json.load(f))
    with open(WATCH, encoding='utf-8') as f:
        watch = f.read()
    base_probs, rules = evaluate(deps, front, watch)
    if base_probs:
        print('[self-test] 正样本不 PASS，实验无效：' + base_probs[0], file=sys.stderr)
        return 1
    assert rules, '名单为空时正样本不该 PASS'
    # 坏样本：让 poi 命中受影响版本 / 名单清空 / 名单无效（正则不合法）
    bad_poi = dict(deps, **{'poi-ooxml': '5.2.5'})
    vue_rule = ('| 组件 | 受影响版本 | CVE | 修复版本 | 依据 |\n'
                '|---|---|---|---|---|\n'
                '| vue | 3.0.0 | CVE-2025-31672 | 3.5.0 | 模拟前端命中 |\n')
    cases = [
        ('POI 命中 CVE-2025-31672', (bad_poi, front, watch)),
        ('名单清空恒真', (deps, front, '# empty\n')),
        ('名单仅表头无规则', (deps, front, '| 组件 | 受影响版本 | CVE | 修复版本 | 依据 |\n')),
        ('前端依赖命中（模拟）', (deps, {'vue': '3.0.0'}, vue_rule)),
    ]
    for label, (d, f, w) in cases:
        probs, _ = evaluate(d, f, w)
        if not probs:
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    # 反向断言：修复版本不命中
    ok, _ = evaluate(dict(deps, **{'poi-ooxml': '5.4.1'}), front, watch)
    if ok:
        print('[self-test] 反向断言失败：修复版本被误拦')
        return 1
    print(f'[cve-watch] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
