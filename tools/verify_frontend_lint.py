# -*- coding: utf-8 -*-
"""前端 lint 棘轮门禁（v1.8.83-fix / R2-1）。

设计：首轮规则全部 warn（不硬阻断发布），但**不允许债务增长**——这是累计型断言：
  R0 零 error；R1 总 warning <= 53（v1.8.83-fix 基线）；
  R2 no-explicit-any <= 50（重点观测项）；R3 lint 实跑活性：至少 30 个文件被检查。

为什么用棘轮而不是 --max-warnings 0：项目已有 50 处 any / 3 处未使用变量，
一次性清零需要改业务代码；先锁住增量，再逐模块下降（降基线需同步改本文件常量并留证）。

判定为纯函数 evaluate(records)，可喂合成坏样本自测；只读，不修改任何源码。
用法：
    python tools/verify_frontend_lint.py
    python tools/verify_frontend_lint.py --self-test
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FRONT = os.path.join(ROOT, 'warehouse-front')
BASE_WARNINGS = 53
BASE_ANY = 50
MIN_FILES = 30


def evaluate(records: list[dict]) -> list[str]:
    problems: list[str] = []
    if not isinstance(records, list) or not records:
        return ['R3 lint 结果为空（脚本/配置可能失效）']
    errors = sum(int(r.get('errorCount', 0)) for r in records)
    warnings = sum(int(r.get('warningCount', 0)) for r in records)
    any_hits = 0
    for r in records:
        for m in r.get('messages', []):
            if m.get('ruleId') == '@typescript-eslint/no-explicit-any':
                any_hits += 1
    if errors:
        problems.append(f'R0 lint 出现 {errors} 个 error（首轮规则应全为 warn）')
    if warnings > BASE_WARNINGS:
        problems.append(f'R1 warning {warnings} > 基线 {BASE_WARNINGS}（类型债务不得增长）')
    if any_hits > BASE_ANY:
        problems.append(f'R2 no-explicit-any {any_hits} > 基线 {BASE_ANY}')
    if len(records) < MIN_FILES:
        problems.append(f'R3 只检查了 {len(records)} 个文件（<{MIN_FILES}），lint 覆盖面可能失真')
    return problems


def run_lint() -> list[dict]:
    npm = shutil.which('npm.cmd') or shutil.which('npm') or 'npm'
    proc = subprocess.run([npm, 'run', 'lint', '--', '-f', 'json'],
                          cwd=FRONT, capture_output=True, text=True, timeout=300)
    out = proc.stdout
    # ESLint -f json 输出为单个 JSON 数组；npm 可能在前部打印脚本头，截取首个 '['
    i = out.find('[')
    if i < 0:
        raise RuntimeError('ESLint 未输出 JSON：' + (proc.stderr or out)[-400:])
    return json.loads(out[i:])


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[frontend-lint] 用法: verify_frontend_lint.py | --self-test', file=sys.stderr)
        return 2
    try:
        records = run_lint()
    except Exception as exc:
        print(f'[frontend-lint] lint 实跑失败：{exc}', file=sys.stderr)
        return 1
    problems = evaluate(records)
    if problems:
        for p in problems:
            print('  - ' + p)
        return 1
    w = sum(int(r.get('warningCount', 0)) for r in records)
    a = sum(1 for r in records for m in r.get('messages', [])
            if m.get('ruleId') == '@typescript-eslint/no-explicit-any')
    print(f'[frontend-lint] PASS：{len(records)} 文件 / 0 error / {w} warning（基线 {BASE_WARNINGS}）'
          f' / any {a}（基线 {BASE_ANY}）')
    return 0


def self_test() -> int:
    good = [{'filePath': f'src/f{i}.ts', 'errorCount': 0, 'warningCount': 1,
             'messages': [{'ruleId': '@typescript-eslint/no-explicit-any', 'severity': 1}]}
            for i in range(MIN_FILES)]
    assert not evaluate(good), '正样本本身不 PASS，实验无效'
    cases = [
        ('出现 error', [dict(good[0], errorCount=1)] + good[1:]),
        ('债务增长', [dict(g, warningCount=3) for g in good]),
        ('any 增长', [dict(g, messages=[{'ruleId': '@typescript-eslint/no-explicit-any'}] * 2) for g in good]),
        ('lint 覆盖面失真', good[:5]),
        ('空结果', []),
    ]
    for label, rec in cases:
        if not evaluate(rec):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    # 反向断言：债务下降应 PASS（证明棘轮允许改善）
    better = [dict(g, warningCount=0, messages=[]) for g in good]
    if evaluate(better):
        print('[self-test] 反向断言失败：债务下降被误拦')
        return 1
    print(f'[frontend-lint] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
