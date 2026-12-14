"""依赖版本基线审计（v1.8.83-fix / R1-2）：先建可复核基线，再谈自动发现。

背景：项目一直靠人工发现 CVE（POI CVE-2025-31672 即人工发现后补 5.4.1 红线），
仓库内无 OWASP dependency-check / Dependabot / npm audit 配置。本工具提供：
  1. 从 pom.xml 与 package-lock.json 导出**唯一可复核的版本清单**（不联网、不猜测上游最新版）；
  2. 硬校验已确立的**版本红线**（破坏即非零退出）；
  3. 生成 dependency_audit_baseline.md 作为后续升版/扫描的比对基线。

★ 边界：本工具不做 CVE 数据库匹配。在线漏洞扫描需 OWASP dependency-check 或
  `npm audit --json` 等外部工具与网络，本会话未提供；报告里明确标注「未执行」，
  不伪造扫描结论。接入 CI 后可在同一基线上追加扫描结果。
"""
from __future__ import annotations

import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
POM = os.path.join(ROOT, "warehouse-back", "pom.xml")
LOCK = os.path.join(ROOT, "warehouse-front", "package-lock.json")
REPORT = os.path.join(ROOT, "dependency_audit_baseline.md")

# (artifactId, 期望版本, 依据) —— 只登记已确认为红线的项，新增需走评审
RED_LINES = [
    ("poi-ooxml", "5.4.1", "CVE-2025-31672（OOXML 重复 zip 条目掉包）"),
    ("hutool-all", "5.8.42", "v1.8.82 / P2-5 依赖升版"),
    ("druid-spring-boot-3-starter", "1.2.27", "v1.8.82 / P2-5 依赖升版"),
    ("mysql-connector-j", "9.5.0", "v1.8.82 / P2-5 显式钉版（防 BOM 漂移）"),
]
# 已修复、不得重新出现的旧版本
STALE = [("poi-ooxml", "5.2.5"), ("hutool-all", "5.8.25"),
         ("druid-spring-boot-3-starter", "1.2.20"), ("mysql-connector-j", "9.4.0")]

_DEP_RE = re.compile(r"<dependency>(.*?)</dependency>", re.S)
_TAG_RE = re.compile(r"<([a-zA-Z0-9.-]+)>\s*([^<]*?)\s*</\1>")
# Spring Boot BOM 用同名属性管版本；本项目在 <properties> 覆盖它即等于显式钉版
# （v1.8.82 / P2-5 的 mysql.version=9.5.0 覆盖 BOM 的 9.4.0）。
BOM_PROPERTY_OVERRIDES = {"mysql-connector-j": "mysql.version"}


def parse_pom(pom_text: str) -> tuple[dict, dict]:
    """返回 (properties, {artifactId: (version, source)})。"""
    props = {}
    pm = re.search(r"<properties>(.*?)</properties>", pom_text, re.S)
    if pm:
        for k, v in _TAG_RE.findall(pm.group(1)):
            props[k] = v
    deps = {}
    for body in _DEP_RE.findall(pom_text):
        tags = dict(_TAG_RE.findall(body))
        aid = tags.get("artifactId")
        if not aid:
            continue
        ver = tags.get("version", "")
        if ver.startswith("${") and ver.endswith("}"):
            key = ver[2:-1]
            if key in props:
                deps[aid] = (props[key], f"property {key}")
            else:
                deps[aid] = (ver, "UNRESOLVED property")
        elif ver:
            deps[aid] = (ver, "explicit")
        elif aid in BOM_PROPERTY_OVERRIDES and BOM_PROPERTY_OVERRIDES[aid] in props:
            key = BOM_PROPERTY_OVERRIDES[aid]
            deps[aid] = (props[key], f"BOM property override {key}")
        else:
            deps[aid] = ("(BOM)", "Spring Boot BOM")
    return props, deps


def parse_lock(lock_obj: dict) -> list[tuple[str, str, str]]:
    """返回 [(包名, 声明范围, 锁定版本)]。"""
    packages = lock_obj.get("packages", {})
    declared = packages.get("", {}).get("dependencies", {})
    rows = []
    for name, rng in sorted(declared.items()):
        node = packages.get("node_modules/" + name, {})
        rows.append((name, str(rng), node.get("version", "MISSING")))
    return rows


def evaluate(pom_text: str, lock_obj: dict) -> tuple[list[str], dict, list]:
    """纯函数：返回 (问题列表, 后端依赖表, 前端依赖行)。"""
    _, deps = parse_pom(pom_text)
    rows = parse_lock(lock_obj)
    problems = []
    for aid, want, why in RED_LINES:
        got = deps.get(aid, (None, None))[0]
        if got != want:
            problems.append(f"红线破坏：{aid} 期望 {want}，实际 {got}（{why}）")
    for aid, old in STALE:
        if deps.get(aid, (None,))[0] == old:
            problems.append(f"旧版回潮：{aid} 又回到 {old}")
    for name, _, locked in rows:
        if locked == "MISSING":
            problems.append(f"前端锁文件缺少 {name} 的锁定版本")
    if not deps:
        problems.append("pom.xml 未解析出任何依赖")
    if not rows:
        problems.append("package-lock.json 未解析出任何声明依赖")
    return problems, deps, rows


def render(deps: dict, rows: list, problems: list[str]) -> str:
    out = ["# 依赖版本基线（v1.8.83-fix / R1-2）", "",
           "> 唯一真源：`warehouse-back/pom.xml` 与 `warehouse-front/package-lock.json`。",
           "> 本文件由 `tools/dependency_audit.py` 生成；不含时间戳，可重复生成逐字一致。", "",
           "## 一、后端依赖（pom.xml）", "",
           "| artifactId | 版本 | 来源 |", "| --- | --- | --- |"]
    for aid in sorted(deps):
        v, src = deps[aid]
        out.append(f"| `{aid}` | {v} | {src} |")
    out += ["", "## 二、前端依赖（package-lock.json）", "",
            "| 包 | 声明范围 | 锁定版本 |", "| --- | --- | --- |"]
    for name, rng, locked in rows:
        out.append(f"| `{name}` | {rng} | {locked} |")
    out += ["", "## 三、版本红线核对", "",
            "| artifactId | 期望 | 实际 | 依据 | 结果 |", "| --- | --- | --- | --- | --- |"]
    for aid, want, why in RED_LINES:
        got = deps.get(aid, ("缺失", None))[0]
        out.append(f"| `{aid}` | {want} | {got} | {why} | {'✅' if got == want else '❌'} |")
    out += ["", "## 四、漏洞扫描工具状态", "",
            "- OWASP dependency-check：未配置、未执行（需外部工具与 CVE 数据库下载）。",
            "- `npm audit --json`：未默认执行（需网络）；可在联网环境单独运行并追加结果。",
            "- Dependabot / CI 扫描：未配置。",
            "", "> ⚠ 本报告**不代表**「无已知漏洞」，只是可复核的版本基线；",
            "> 在线 CVE 匹配能力是后续改进项，结论不得当作扫描通过。", ""]
    if problems:
        out += ["## 五、当前问题", ""] + [f"- {p}" for p in problems] + [""]
    return "\n".join(out)


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == "--self-test":
        return self_test()
    with open(POM, encoding="utf-8") as f:
        pom = f.read()
    with open(LOCK, encoding="utf-8") as f:
        lock = json.load(f)
    problems, deps, rows = evaluate(pom, lock)
    with open(REPORT, "w", encoding="utf-8", newline="\n") as f:
        f.write(render(deps, rows, problems))
    print(f"[dependency_audit] 基线已生成：{os.path.basename(REPORT)}"
          f"（后端 {len(deps)} 项 / 前端 {len(rows)} 项 / 红线 {len(RED_LINES)} 条）")
    if problems:
        for p in problems:
            print("[dependency_audit] FAIL " + p, file=sys.stderr)
        return 1
    print("[dependency_audit] PASS：版本红线全部保持（非 CVE 扫描结论）")
    return 0


def self_test() -> int:
    with open(POM, encoding="utf-8") as f:
        pom = f.read()
    with open(LOCK, encoding="utf-8") as f:
        lock = json.load(f)
    if evaluate(pom, lock)[0]:
        print("[self-test] 当前仓库基线自身不通过，无法作正样本", file=sys.stderr)
        return 1
    import copy
    cases = {
        "POI 退回 5.2.5": (pom.replace("<version>5.4.1</version>", "<version>5.2.5</version>"), lock),
        "hutool 属性回退": (pom.replace("<hutool.version>5.8.42</hutool.version>",
                                    "<hutool.version>5.8.25</hutool.version>"), lock),
        "删掉 connector 钉版": (pom.replace("<mysql.version>9.5.0</mysql.version>", ""), lock),
        "pom 无依赖": ("<project></project>", lock),
        "lock 缺锁定版本": (pom, copy.deepcopy(lock)),
    }
    lk_bad = cases["lock 缺锁定版本"][1]
    first = next(iter(lk_bad["packages"][""]["dependencies"]))
    lk_bad["packages"].pop("node_modules/" + first, None)
    for label, (p, l) in cases.items():
        probs = evaluate(p, l)[0]
        if not probs:
            print(f"[self-test] 坏样本未被拦下：{label}", file=sys.stderr)
            return 1
        print(f"  [self-test] 命中 {label} -> {probs[0][:80]}")
    print(f"[dependency_audit] self-test PASS：{len(cases)} 个真坏样本全部 FAIL")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
