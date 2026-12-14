# -*- coding: utf-8 -*-
"""响应体 wire format 清单门禁（v1.8.83-fix / R2-2，只读取证 + 前向约束）。

背景（项目全面评估报告 §安全性 / §测试覆盖）：Controller 实际存在多种响应形态，
前端 request.ts 同时理解「带 code 的信封」和「裸 JSON」。一次性统一是**破坏性契约
变更**（前端组件测试基线薄弱、动态列报表/支持类结构不能 DTO 化），按项目红线不本轮做。

本工具交付的是可复核的清单 + 前向门禁：
  R0 活性：至少解析出 100 个映射方法（防止正则失效后「空集恒真」）
  R1 磁盘 ↔ 清单双向一致：新增/删除/改返回类型的端点必须显式登记
  R2 前向约束：新登记（era=new）的端点必须是有 code 信封的形态，
     即新增接口统一 JSON 契约；legacy 端点原样登记、允许逐模块渐进迁移
  R3 清单格式：era 只允许 legacy/new，形态只允许 enveloped/plain

只读（除 --write-inventory 生成报告），零第三方依赖；判定为纯函数 evaluate()。
用法：
    python tools/verify_wire_format.py
    python tools/verify_wire_format.py --write-inventory
    python tools/verify_wire_format.py --self-test
"""
from __future__ import annotations

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'warehouse-back', 'src', 'main', 'java')
MANIFEST = os.path.join(ROOT, 'tools', 'wire_format_manifest.md')
INVENTORY = os.path.join(ROOT, 'wire_format_inventory.md')

_MAPPING = re.compile(
    r'@(?:Get|Post|Put|Delete|Request)Mapping[^\n]*\n'
    r'(?:\s*@\w+[^\n]*\n)*'
    r'\s*public\s+([\w<>?, .\[\]]+?)\s+(\w+)\s*\(',
    re.M,
)
# 响应体带 code（前端 request.ts 可统一按 code 判定成功/失败）
_ENVELOPED = {'ResultObj', 'DataGridView', 'BatchSaveResult'}


def shape(ret: str) -> str:
    base = ret.split('<')[0].strip()
    return 'enveloped' if base in _ENVELOPED else 'plain'


def scan(root: str = SRC) -> list[tuple[str, str, str]]:
    """返回 (Controller 文件名, 方法名, 返回类型) 的有序列表。"""
    rows: list[tuple[str, str, str]] = []
    for dp, _, fns in os.walk(root):
        for f in sorted(fns):
            if not f.endswith('Controller.java'):
                continue
            s = open(os.path.join(dp, f), encoding='utf-8', errors='ignore').read()
            for m in _MAPPING.finditer(s):
                rows.append((f, m.group(2), m.group(1).strip()))
    return sorted(rows)


def parse_manifest(text: str) -> dict[tuple[str, str, str], str]:
    out: dict[tuple[str, str, str], str] = {}
    for line in text.splitlines():
        line = line.strip()
        if not line or line.startswith('#') or line.startswith('|') or line.startswith('>'):
            continue
        parts = [p.strip() for p in line.split('|')]
        if len(parts) != 4:
            continue
        out[(parts[0], parts[1], parts[2])] = parts[3]
    return out


def evaluate(entries: list[tuple[str, str, str]], manifest_text: str) -> list[str]:
    problems: list[str] = []
    if len(entries) < 100:
        problems.append(f'R0 只解析出 {len(entries)} 个映射方法（<100），扫描器可能失效')
    reg = parse_manifest(manifest_text)
    if len(reg) != len(entries):
        problems.append(f'R1 清单条目数 {len(reg)} ≠ 源码映射方法数 {len(entries)}')
    disk = {(f, m, r) for f, m, r in entries}
    for key in sorted(disk - set(reg)):
        problems.append('R1 源码新增/变更端点未登记：' + '|'.join(key))
    for key in sorted(set(reg) - disk):
        problems.append('R1 清单登记了源码中不存在的端点：' + '|'.join(key))
    for key, era in sorted(reg.items()):
        if era not in ('legacy', 'new'):
            problems.append('R3 era 非法（只允许 legacy/new）：' + '|'.join(key) + '|' + era)
        if era == 'new' and shape(key[2]) == 'plain':
            problems.append('R2 新增端点未使用 code 信封（新接口须统一 JSON 契约）：' + '|'.join(key))
    return problems


def inventory_md(entries: list[tuple[str, str, str]]) -> str:
    from collections import Counter
    c = Counter(shape(r) for _, _, r in entries)
    by_ret = Counter(r for _, _, r in entries)
    lines = [
        '# 响应体 wire format 清单（自动生成，勿手工编辑）',
        '',
        '> 由 `tools/verify_wire_format.py --write-inventory` 从 Controller 源码解析生成。',
        '> 登记基线见 `tools/wire_format_manifest.md`；新增端点须登记且 era=new 时必须是 code 信封。',
        '',
        f'- 映射方法总数：**{len(entries)}**',
        f'- code 信封（ResultObj / DataGridView / BatchSaveResult）：**{c["enveloped"]}**',
        f'- 裸 JSON / DTO / void：**{c["plain"]}**',
        '',
        '## 返回类型分布',
        '',
        '| 返回类型 | 数量 | 形态 |',
        '|---|---:|---|',
    ]
    for ret, n in by_ret.most_common():
        lines.append(f'| `{ret}` | {n} | {shape(ret)} |')
    lines += ['', '## 裸 JSON / DTO 端点（渐进迁移候选，本轮不改契约）', '',
              '| Controller | 方法 | 返回类型 |', '|---|---|---|']
    for f, m, r in entries:
        if shape(r) == 'plain':
            lines.append(f'| `{f}` | `{m}` | `{r}` |')
    return '\n'.join(lines) + '\n'


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) == 2 and argv[1] == '--write-inventory':
        open(INVENTORY, 'w', encoding='utf-8', newline='').write(inventory_md(scan()))
        print(f'[wire-format] 已生成 {os.path.basename(INVENTORY)}')
        return 0
    if len(argv) != 1:
        print('[wire-format] 用法: verify_wire_format.py | --write-inventory | --self-test', file=sys.stderr)
        return 2
    entries = scan()
    try:
        text = open(MANIFEST, encoding='utf-8').read()
    except OSError as exc:
        print(f'[wire-format] 清单读取失败：{exc}', file=sys.stderr)
        return 1
    problems = evaluate(entries, text)
    if problems:
        for p in problems[:20]:
            print('  - ' + p)
        print(f'[wire-format] FAIL：{len(problems)} 项不符合契约', file=sys.stderr)
        return 1
    n_plain = sum(1 for _, _, r in entries if shape(r) == 'plain')
    print(f'[wire-format] PASS：{len(entries)} 个端点全部登记；'
          f'信封 {len(entries) - n_plain} / 裸形态 {n_plain}（legacy 允许，新增须信封）')
    return 0


def self_test() -> int:
    entries = scan()
    text = open(MANIFEST, encoding='utf-8').read()
    assert not evaluate(entries, text), '正样本本身不 PASS，实验无效'
    cases = [
        ('扫描器失效', [], text),
        ('清单删一条', entries, '\n'.join(l for l in text.splitlines()
                                      if not l.startswith('GoodsController.java|loadAllGoods|'))),
        ('新增裸端点并登记为 new', entries + [('FakeController.java', 'fake', 'Map<String, Object>')],
         text + '\nFakeController.java|fake|Map<String, Object>|new\n'),
        ('新增裸端点未登记', entries + [('FakeController.java', 'fake', 'Map<String, Object>')], text),
        ('era 非法', entries, text.replace('|legacy\n', '|mystery\n', 1)),
        ('清单为空', entries, '# empty\n'),
    ]
    for label, e, t in cases:
        if not evaluate(e, t):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    # 反向断言：新增 code 信封端点并登记为 new 应 PASS（证明 R2 不是「一律禁止新增」）
    ok = evaluate(entries + [('FakeController.java', 'fake', 'ResultObj')],
                  text + '\nFakeController.java|fake|ResultObj|new\n')
    if ok:
        print('[self-test] 反向断言失败：合法新增信封端点被误拦')
        return 1
    print(f'[wire-format] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
