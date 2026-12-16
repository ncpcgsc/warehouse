# -*- coding: utf-8 -*-
"""覆盖率棘轮（P0 / A2，2026-12-15 首测基线）。

数据来源：`warehouse-back/target/site/jacoco/jacoco.csv`（`mvn -Pcoverage test` 生成，构建产物不入库）。
本门禁只允许覆盖率**升**，低于基线即 FAIL。v1.8.83 阶段 1 起接入 CI：
CI 的 mariadb service 初始化 `mysql/warehouse.sql` + `mysql/init_migrations.sql` 后运行
`mvn -B -Pcoverage -f warehouse-back/pom.xml test` 产出 jacoco.csv，再跑本脚本。
基线定义见 `tools/coverage_baseline.md`。

用法：
    mvn -o -Pcoverage test   # 先产出 jacoco.csv（测试库用 TEST_DB_* 指到隔离实例）
    python tools/verify_coverage.py
    python tools/verify_coverage.py --self-test
"""
from __future__ import annotations

import csv
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CSV_PATH = os.path.join(ROOT, 'warehouse-back', 'target', 'site', 'jacoco', 'jacoco.csv')

# 2026-12-15 首测基线（行 48.77%、分支 38.99%、方法 55.96%）→ 2026-12-16 阶段 1 补测后
# 实测 行 56.59% / 分支 45.32% / 方法 63.34%（1027 用例，+114 条 Controller 直连单测），基线随之上调。
BASE_LINE = 56.5
BASE_BRANCH = 45.2
BASE_METHOD = 63.2
MIN_CLASSES = 150  # 活性：至少统计这么多类


def load(path: str = CSV_PATH) -> tuple[float, float, float, int]:
    rows = list(csv.DictReader(open(path, encoding='utf-8')))

    def s(k: str) -> int:
        return sum(int(r[k]) for r in rows)

    lm, lc = s('LINE_MISSED'), s('LINE_COVERED')
    bm, bc = s('BRANCH_MISSED'), s('BRANCH_COVERED')
    mm, mc = s('METHOD_MISSED'), s('METHOD_COVERED')
    line = lc / (lc + lm) * 100 if (lc + lm) else 0.0
    branch = bc / (bc + bm) * 100 if (bc + bm) else 0.0
    method = mc / (mc + mm) * 100 if (mc + mm) else 0.0
    return line, branch, method, len(rows)


def evaluate(line: float, branch: float, method: float, classes: int) -> list[str]:
    problems: list[str] = []
    if classes < MIN_CLASSES:
        problems.append(f'R0 只统计到 {classes} 个类（<{MIN_CLASSES}），覆盖率报告可能不完整')
    if line < BASE_LINE:
        problems.append(f'R1 行覆盖 {line:.2f}% < 基线 {BASE_LINE}%（覆盖率不得下降）')
    if branch < BASE_BRANCH:
        problems.append(f'R2 分支覆盖 {branch:.2f}% < 基线 {BASE_BRANCH}%（覆盖率不得下降）')
    if method < BASE_METHOD:
        problems.append(f'R3 方法覆盖 {method:.2f}% < 基线 {BASE_METHOD}%（覆盖率不得下降）')
    return problems


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[coverage] 用法: verify_coverage.py | --self-test', file=sys.stderr)
        return 2
    if not os.path.exists(CSV_PATH):
        print('[coverage] 未找到 jacoco.csv —— 先跑 `mvn -o -Pcoverage test` 生成报告', file=sys.stderr)
        return 2
    line, branch, method, classes = load()
    problems = evaluate(line, branch, method, classes)
    if problems:
        for p in problems:
            print('  - ' + p)
        return 1
    print(f'[coverage] PASS：行 {line:.2f}% / 分支 {branch:.2f}% / 方法 {method:.2f}% / 类 {classes} '
          f'（基线 {BASE_LINE}/{BASE_BRANCH}/{BASE_METHOD}，棘轮只升不降）')
    return 0


def self_test() -> int:
    assert not evaluate(BASE_LINE + 1, BASE_BRANCH + 1, BASE_METHOD + 1, 190), '正样本不 PASS，实验无效'
    cases = [
        ('行覆盖下降', (BASE_LINE - 1, BASE_BRANCH + 1, BASE_METHOD + 1, 190)),
        ('分支覆盖下降', (BASE_LINE + 1, BASE_BRANCH - 1, BASE_METHOD + 1, 190)),
        ('方法覆盖下降', (BASE_LINE + 1, BASE_BRANCH + 1, BASE_METHOD - 1, 190)),
        ('报告不完整（类数过少）', (BASE_LINE + 1, BASE_BRANCH + 1, BASE_METHOD + 1, 20)),
    ]
    for label, args in cases:
        if not evaluate(*args):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    if evaluate(BASE_LINE + 0.5, BASE_BRANCH + 0.5, BASE_METHOD + 0.5, 190):
        print('[self-test] 反向断言失败：覆盖率上升被误拦')
        return 1
    print(f'[coverage] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
