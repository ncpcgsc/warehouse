# -*- coding: utf-8 -*-
"""前端产物同步门禁（v1.8.83-fix / 第 0 批事故后的补强）。

事故背景（2026-12-14 11:12）：仓库 446 个已跟踪文件消失，`git restore -- .` 可恢复
跟踪文件，但 `warehouse-back/src/main/resources/static/` 是 .gitignore 的构建物，
**不会被 restore 恢复**。若带着空 static 执行 `mvn clean package`，Maven 不会报错，
会静默产出一个「没有前端」的 jar —— 典型 fail-open，且现场换包后才暴露。

本门禁把「dist ↔ static 同步」与「入口页 app-version」变成发布前硬校验：
  R0 活性：两棵目录都非空（static >= 50 文件）
  R1 清单：dist 与 static 文件名集合完全一致
  R2 内容：同名文件 md5 逐字节一致
  R3 版本：static/index.html 含 <meta name="app-version" content="<pom 版本>">
  R4 入口：index.html 引用的 /assets/xxx.js 真实存在于 static/assets

只读、零第三方依赖；判定为纯函数 evaluate()，可喂合成坏样本自测。
用法：
    python tools/verify_static.py
    python tools/verify_static.py --self-test
"""
from __future__ import annotations

import hashlib
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST = os.path.join(ROOT, 'warehouse-front', 'dist')
STATIC = os.path.join(ROOT, 'warehouse-back', 'src', 'main', 'resources', 'static')
POM = os.path.join(ROOT, 'warehouse-back', 'pom.xml')
MIN_FILES = 50
_ENTRY = re.compile(r'src="(/assets/[^"]+\.js)"')


def snap(base: str) -> dict[str, str]:
    out: dict[str, str] = {}
    for dp, _, fns in os.walk(base):
        for f in fns:
            p = os.path.join(dp, f)
            out[os.path.relpath(p, base).replace('\\', '/')] = hashlib.md5(open(p, 'rb').read()).hexdigest()
    return out


def evaluate(dist: dict[str, str], static: dict[str, str], version: str, html: str) -> list[str]:
    problems: list[str] = []
    if len(static) < MIN_FILES or not dist:
        problems.append(f'R0 产物目录疑似被清空：static {len(static)} 文件 / dist {len(dist)} 文件')
    missing = sorted(set(dist) - set(static))
    extra = sorted(set(static) - set(dist))
    if missing:
        problems.append(f'R1 dist 有但 static 缺 {len(missing)} 个（如 {missing[:3]}）')
    if extra:
        problems.append(f'R1 static 有但 dist 无 {len(extra)} 个（如 {extra[:3]}）')
    diff = [k for k in set(dist) & set(static) if dist[k] != static[k]]
    if diff:
        problems.append(f'R2 内容不一致 {len(diff)} 个（如 {sorted(diff)[:3]}）')
    needle = f'<meta name="app-version" content="{version}"'
    if needle not in html:
        problems.append(f'R3 入口页缺少 app-version={version}（或同步了错误版本的前端）')
    entries = _ENTRY.findall(html)
    if not entries:
        problems.append('R4 入口页未找到 /assets/*.js 引用')
    for e in entries:
        if e.lstrip('/') not in static:
            problems.append(f'R4 入口引用的静态资源不存在：{e}')
    return problems


def pom_version() -> str:
    text = open(POM, encoding='utf-8').read()
    m = re.search(r'<artifactId>\s*warehouse\s*</artifactId>\s*<version>\s*([^<\s]+)\s*</version>', text, re.S)
    if not m:
        raise ValueError('pom 版本解析失败')
    return m.group(1)


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[verify-static] 用法: verify_static.py | --self-test', file=sys.stderr)
        return 2
    try:
        v = pom_version()
        html = open(os.path.join(STATIC, 'index.html'), encoding='utf-8').read()
    except (OSError, ValueError) as exc:
        print(f'[verify-static] 读取失败：{exc}', file=sys.stderr)
        return 1
    problems = evaluate(snap(DIST), snap(STATIC), v, html)
    if problems:
        for p in problems:
            print('  - ' + p)
        print(f'[verify-static] FAIL：{len(problems)} 项不符合同步契约', file=sys.stderr)
        return 1
    print(f'[verify-static] PASS：dist ↔ static {len(snap(STATIC))} 文件逐字节一致，'
          f'入口页 app-version={v}，入口 chunk 存在')
    return 0


def self_test() -> int:
    d = snap(DIST); s = snap(STATIC); v = pom_version()
    html = open(os.path.join(STATIC, 'index.html'), encoding='utf-8').read()
    assert not evaluate(d, s, v, html), '正样本本身不 PASS，实验无效'
    k = next(iter(s))
    cases = [
        ('★事故样本：static 被清空', d, {}, v, html),
        ('少一个 assets 文件', d, {x: y for x, y in s.items() if x != k}, v, html),
        ('某文件内容漂移', d, dict(s, **{k: 'deadbeef'}), v, html),
        ('入口页版本错误', d, s, v, html.replace(f'content="{v}"', 'content="1.0.0"')),
        ('入口页无 app-version', d, s, v, '<html></html>'),
        ('入口 chunk 不存在', d, s, v, html.replace('src="/assets/', 'src="/assets/NO_SUCH_')),
    ]
    for label, dd, ss, vv, hh in cases:
        if not evaluate(dd, ss, vv, hh):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    print(f'[verify-static] self-test PASS：{len(cases)} 个真坏样本全部 FAIL')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
