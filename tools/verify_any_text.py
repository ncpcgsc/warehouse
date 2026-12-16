# -*- coding: utf-8 -*-
"""前端显式 any 文本口径棘轮（P1 / B2 补充门禁）。

背景：`verify_frontend_lint.py` 已用 ESLint 口径锁 any ≤ 50（实测 50）。
但评估报告用的是**文本口径**（`: any` / `as any` / `any[]` / `<any>`，2026-12-14 实测 462，
2026-12-15 B2 两轮收敛后 407），
两种口径统计范围不同——ESLint 只覆盖被 lint 的规则命中，文本口径能捕获
模板内/内联表达式等 lint 未覆盖处。本门禁把文本口径也锁进棘轮，**只减不增**。

本轮不擅自改 462 处业务类型注解（属高工作量 + 需逐页联调），先把增长锁死；
ESLint 口径的主门禁继续负责主流 any。降基线需同步改常量并留证据（如本次收紧）。

纯函数 evaluate(count, file_count)，零第三方依赖，可喂坏样本自测。
用法：
    python tools/verify_any_text.py
    python tools/verify_any_text.py --self-test
"""
from __future__ import annotations

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FRONT_SRC = os.path.join(ROOT, 'warehouse-front', 'src')
BASE_ANY_TEXT = 365  # 阶段 3 收敛后实测（2026-12-16）：462 → 440 → 407 → 365；证据见下方注释
# 收紧依据 1（ccb1bf3）：purchase-summary / stockout-summary 各 11 处 → Pivot 系列共享类型。
# 收紧依据 2（本提交）：monthly-summary 17 处 → MonthlySummary 系列类型；
# unified-query 16 处 → UnifiedFlow 系列类型 + 局部 SelectOption 接口 + ECharts formatter 用 unknown 窄化。
# 两批均通过 vue-tsc -b、vite build（独立输出目录，不触碰现场 dist）、vitest 79/79。
# 收紧依据 3（阶段 3）：views/business/outbound/index.vue 42 处 → 0（共享类型 OutboundStockRow/OutboundFormModel/
#   OutboundImportData/OutboundBatchResult + 批次明细弹窗抽为 BatchDetailDialog.vue），并完成 vue-tsc -b + vite build + vitest 79/79。
# 降基线属棘轮允许的改善方向。
MIN_FILES = 100      # 活性：至少扫描这么多 ts/vue 文件

_ANY_RE = re.compile(r':\s*any\b|\bas\s+any\b|\bany\s*\[\s*\]|<any>')


def scan(root: str = FRONT_SRC) -> tuple[int, int, dict[str, int]]:
    total = files = 0
    per: dict[str, int] = {}
    for dp, _, fns in os.walk(root):
        for f in fns:
            if not f.endswith(('.ts', '.vue')):
                continue
            files += 1
            s = open(os.path.join(dp, f), encoding='utf-8', errors='ignore').read()
            code = re.sub(r'/\*.*?\*/', '', s, flags=re.S)
            code = re.sub(r'//[^\n]*', '', code)
            n = len(_ANY_RE.findall(code))
            total += n
            if n:
                per[os.path.relpath(os.path.join(dp, f), root).replace('\\', '/')] = n
    return total, files, per


def evaluate(total: int, file_count: int) -> list[str]:
    problems: list[str] = []
    if file_count < MIN_FILES:
        problems.append(f'R0 只扫描 {file_count} 个 ts/vue 文件（<{MIN_FILES}），扫描器可能失效')
    if total > BASE_ANY_TEXT:
        problems.append(f'R1 文本口径 any {total} > 基线 {BASE_ANY_TEXT}（类型债务不得增长）')
    return problems


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[any-text] 用法: verify_any_text.py | --self-test', file=sys.stderr)
        return 2
    total, files, per = scan()
    problems = evaluate(total, files)
    if problems:
        for p in problems:
            print('  - ' + p)
        return 1
    top = sorted(per.items(), key=lambda x: -x[1])[:3]
    print(f'[any-text] PASS：{files} 文件 / any 文本 {total}（基线 {BASE_ANY_TEXT}，棘轮只减不增）')
    print('[any-text] 热点：' + ', '.join(f'{k} {v}' for k, v in top))
    return 0


def self_test() -> int:
    total, files, per = scan()
    assert not evaluate(total, files), '正样本不 PASS，实验无效'
    cases = [
        ('any 增长', total + 1, files),
        ('扫描器失效空集', 0, 0),
        ('覆盖面失真', total, MIN_FILES - 1),
    ]
    for label, t, f in cases:
        if not evaluate(t, f):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    if evaluate(total - 5, files):
        print('[self-test] 反向断言失败：any 下降被误拦')
        return 1
    print(f'[any-text] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
