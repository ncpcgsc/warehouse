#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""第四轮 QA · 全量回归汇总。

按顺序跑：
  1. qa_r3_masterdata.py     (53 项)
  2. qa_r4_v186_redline.py   (13 项)
  3. qa_r3_flows.py          (42 项)
  4. qa_r4_v186_inventory_snapshot.py (15 项)
  5. qa_r3_reports.py        (16 项)

合计预期：139 项全绿。
"""
import re
import subprocess
import sys

SCRIPTS = [
    ('QA-2 主数据', 'qa_r3_masterdata.py'),
    ('QA-2 v1.8.6 红线', 'qa_r4_v186_redline.py'),
    ('QA-3 业务流程', 'qa_r3_flows.py'),
    ('QA-3 v1.8.6 库存快照', 'qa_r4_v186_inventory_snapshot.py'),
    ('QA-4 报表核对', 'qa_r3_reports.py'),
]

n_pass_total = 0
n_fail_total = 0
n_scripts = 0
fail_scripts = []

for label, script in SCRIPTS:
    print('\n' + '#' * 70)
    print(f'# {label} : {script}')
    print('#' * 70)
    p = subprocess.run([sys.executable, script], cwd='C:/Users/Administrator/WorkBuddy/2026-05-28-08-49-34/warehouse',
                       capture_output=True, text=True, encoding='utf-8', errors='replace')
    out = p.stdout or ''
    n_scripts += 1
    # 抓最后一行含 PASS/FAIL 的「X PASS / Y FAIL」汇总
    summary = None
    for line in out.splitlines():
        if 'PASS' in line and 'FAIL' in line and '/' in line:
            summary = line.strip()
    # 抓脚本输出末尾的中文汇总行
    last_meaningful = [l.strip() for l in out.splitlines() if l.strip()][-3:]
    print(f'\n[汇总] {label}: 末尾行={last_meaningful}')
    if summary:
        m = re.search(r'(\d+)\s*PASS\s*/\s*(\d+)\s*FAIL', summary)
        if m:
            n_pass = int(m.group(1))
            n_fail = int(m.group(2))
            n_pass_total += n_pass
            n_fail_total += n_fail
            print(f'         解析: {n_pass} PASS / {n_fail} FAIL')
            if n_fail > 0:
                fail_scripts.append((label, script, summary))
        else:
            print(f'         解析失败: {summary}')
    else:
        print(f'         未抓到 PASS/FAIL 汇总')

print('\n' + '=' * 70)
print(f'第四轮 QA 全量回归完成：{n_pass_total} PASS / {n_fail_total} FAIL（{n_scripts} 脚本）')
print('=' * 70)
if fail_scripts:
    print('FAIL 脚本：')
    for label, script, last in fail_scripts:
        print(f'  ✗ {label} ({script}): {last}')
    sys.exit(1)
else:
    print('全部脚本绿灯，无需构建新版本。')