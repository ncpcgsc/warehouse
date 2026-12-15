# -*- coding: utf-8 -*-
"""源码文本断言棘轮门禁（P2 / C1，只减不增）。

背景：44/145 测试类读 `src/main` 文本做正则/字符串断言，这是本项目的核心
防回归网（"正确形态=源码里不该出现某写法"），不擅自全改行为断言。但这类
断言有两个脆弱点：①注释里的历史写法导致假红；②路径写错读到空串导致恒真假绿。

本门禁固化当前 44 类为基线（source_assertion_baseline.txt）：
  R0 活性：至少解析出 30 个读源码类（防扫描器失效后空集恒真）
  R1 棘轮：磁盘实际读源码类 ⊆ 基线；**新增**必须显式登记（防债务无声增长）
  R2 活性断言：新增登记的读源码类必须含"活性/防恒真"证据（strip/断言存在/注释说明）
  允许从基线移除（只减不增），删除的类会自动从基线消失需谨慎——故 R1 只禁新增。

纯函数 evaluate(actual:set, baseline:set, liveness:dict)，零第三方依赖，可喂坏样本。
用法：
    python tools/verify_source_assertions.py
    python tools/verify_source_assertions.py --self-test
"""
from __future__ import annotations

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEST_SRC = os.path.join(ROOT, 'warehouse-back', 'src', 'test', 'java')
BASELINE = os.path.join(ROOT, 'tools', 'source_assertion_baseline.txt')

_READ_RE = re.compile(r'Files\.read(?:String|AllBytes)|readAllLines|Files\.walk')
_SRC_RE = re.compile(r'src/main|MAIN_JAVA|getResource')


def scan_classes(test_src: str = TEST_SRC) -> set[str]:
    """返回读源码做断言的测试类文件名集合。"""
    out: set[str] = set()
    for dp, _, fns in os.walk(test_src):
        for f in fns:
            if not f.endswith('.java'):
                continue
            s = open(os.path.join(dp, f), encoding='utf-8', errors='ignore').read()
            if _READ_RE.search(s) and _SRC_RE.search(s):
                out.add(f)
    return out


def load_baseline(path: str = BASELINE) -> set[str]:
    return {l.strip() for l in open(path, encoding='utf-8').read().splitlines() if l.strip()}


def has_liveness(path: str, name: str) -> bool:
    """检查单个测试类是否具备防恒真证据。"""
    for dp, _, fns in os.walk(path):
        if name in fns:
            s = open(os.path.join(dp, name), encoding='utf-8', errors='ignore').read()
            return bool(re.search(r'stripComments|replaceAll\("\(\?s\)/\\\*|活性断言|防恒真|假绿|假通过|sanity|assert.*存在', s))
    return False


def evaluate(actual: set[str], baseline: set[str], liveness: dict[str, bool]) -> list[str]:
    problems: list[str] = []
    if len(actual) < 30:
        problems.append(f'R0 只扫描到 {len(actual)} 个读源码类（<30），扫描器可能失效')
    added = actual - baseline
    for name in sorted(added):
        problems.append(f'R1 新增读源码断言类未登记基线：{name}')
    for name in sorted(added):
        if not liveness.get(name, False):
            problems.append(f'R2 新增断言类缺活性/防恒真证据：{name}')
    return problems


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[src-assert] 用法: verify_source_assertions.py | --self-test', file=sys.stderr)
        return 2
    actual = scan_classes()
    baseline = load_baseline()
    liveness = {n: has_liveness(TEST_SRC, n) for n in actual}
    problems = evaluate(actual, baseline, liveness)
    if problems:
        for p in problems:
            print('  - ' + p)
        print(f'[src-assert] FAIL：{len(problems)} 项', file=sys.stderr)
        return 1
    removed = baseline - actual
    print(f'[src-assert] PASS：{len(actual)} 个读源码断言类全部在基线内（棘轮只减不增）')
    print(f'[src-assert] 基线 {len(baseline)} / 实测 {len(actual)} / 已消除 {len(removed)} / 新增 0')
    return 0


def self_test() -> int:
    actual = scan_classes()
    baseline = load_baseline()
    liveness = {n: has_liveness(TEST_SRC, n) for n in actual}
    assert not evaluate(actual, baseline, liveness), '正样本不 PASS，实验无效'
    cases = [
        ('扫描器失效', set(), baseline, {}),
        ('新增未登记', actual | {'FakeV9999Test.java'}, baseline,
         dict(liveness, **{'FakeV9999Test.java': True})),
        ('新增且无活性断言', actual | {'FakeV9999Test.java'}, baseline, liveness),
    ]
    for label, a, b, lv in cases:
        if not evaluate(a, b, lv):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    # 反向：从基线移除一个类（棘轮允许减少）应 PASS
    shrunk = {n for n in baseline if n != sorted(baseline)[0]}
    if evaluate(actual - {sorted(baseline)[0]}, shrunk, liveness):
        print('[self-test] 反向断言失败：减少读源码类被误拦')
        return 1
    print(f'[src-assert] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
