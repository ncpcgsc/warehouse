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
# R4 对账用：所有 @*Mapping 文本（含注释里的伪注解）与类级注解
_MAP_TEXT = re.compile(r'@(?:Get|Post|Put|Delete|Request)Mapping\b')


def blank_comments(s: str) -> str:
    """把注释内容替换为等长空格（保留换行与偏移），便于位置级对账。"""
    def blank(m: re.Match) -> str:
        return re.sub(r'[^\n]', ' ', m.group(0))
    s = re.sub(r'/\*.*?\*/', blank, s, flags=re.S)
    s = re.sub(r'//[^\n]*', blank, s)
    return s


def annotation_census(root: str = SRC) -> dict:
    """全量对账：源码里每个 @*Mapping 文本必须归入三类之一。

    v1.8.83 复评 C2：报告初判「29 个跨行注解未被覆盖」经逐形态核对为误报——
    实际是 27 个类级 @RequestMapping + 2 个 Javadoc 伪注解。本函数把该对账
    关系固化成门禁：raw = comment + class_level + method_level + residual，
    residual 必须为 0（例如跨行参数注解若真漏扫，会落入 residual 被拦下）。
    """
    total = in_comment = class_level = 0
    method_positions: set[tuple[str, int]] = set()
    method_count = 0
    residual: list[str] = []
    for dp, _, fns in os.walk(root):
        for f in sorted(fns):
            if not f.endswith('Controller.java'):
                continue
            p = os.path.join(dp, f)
            s = open(p, encoding='utf-8', errors='ignore').read()
            clean = blank_comments(s)
            total += len(_MAP_TEXT.findall(s))
            in_comment += len(_MAP_TEXT.findall(s)) - len(_MAP_TEXT.findall(clean))
            # 方法级端点：复用现有扫描正则的位置
            for m in _MAPPING.finditer(clean):
                method_positions.add((f, m.start()))
                method_count += 1
            # 每个代码区 @*Mapping：方法级 / 类级 / 残差 三选一
            for m in _MAP_TEXT.finditer(clean):
                if (f, m.start()) in method_positions:
                    continue
                tail = clean[m.end():m.end() + 500]
                # 跳过注解参数（含跨行）与后续单行注解，看是否落到 class 声明
                probe = re.sub(r'^\s*\([^)]*\)', '', tail, flags=re.S)
                probe = re.sub(r'^\s*@\w+[^\n]*\n', '', probe)
                if re.match(r'\s*public\s+(?:class|interface|abstract\s+class)\b', probe):
                    class_level += 1
                else:
                    line = clean[:m.start()].count('\n') + 1
                    residual.append(f'{f}:L{line}')
    return {
        'total': total, 'in_comment': in_comment, 'class_level': class_level,
        'method_count': method_count, 'residual': residual,
    }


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


def evaluate(entries: list[tuple[str, str, str]], manifest_text: str,
             census: dict | None = None) -> list[str]:
    problems: list[str] = []
    if len(entries) < 100:
        problems.append(f'R0 只解析出 {len(entries)} 个映射方法（<100），扫描器可能失效')
    if census is not None:
        # R4 全量对账：raw = 注释 + 类级 + 方法端点；三条扫描路径不得分歧
        if census['residual']:
            problems.append('R4 无法归类的 @*Mapping（疑似跨行注解漏扫）：'
                            + ', '.join(census['residual'][:10]))
        if census['method_count'] != len(entries):
            problems.append(f'R4 两条扫描路径分歧：census 方法级 {census["method_count"]} '
                            f'≠ scan 解析 {len(entries)}')
        accounted = census['in_comment'] + census['class_level'] + census['method_count']
        if accounted != census['total']:
            problems.append(f'R4 对账不平：注释 {census["in_comment"]} + 类级 '
                            f'{census["class_level"]} + 端点 {census["method_count"]} '
                            f'≠ 原始 {census["total"]}')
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
    census = annotation_census()
    problems = evaluate(entries, text, census)
    if problems:
        for p in problems[:20]:
            print('  - ' + p)
        print(f'[wire-format] FAIL：{len(problems)} 项不符合契约', file=sys.stderr)
        return 1
    n_plain = sum(1 for _, _, r in entries if shape(r) == 'plain')
    print(f'[wire-format] PASS：{len(entries)} 个端点全部登记；'
          f'信封 {len(entries) - n_plain} / 裸形态 {n_plain}（legacy 允许，新增须信封）')
    print(f'[wire-format] R4 对账闭合：原始注解 {census["total"]} = '
          f'注释 {census["in_comment"]} + 类级 {census["class_level"]} + '
          f'方法端点 {census["method_count"]}，无法归类 0')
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
    # R4 坏样本：残差注解、两条扫描路径分歧、对账不平——证明 R4 非恒真
    good = annotation_census()
    r4_cases = [
        ('R4 无法归类注解', dict(good, residual=['FakeController.java:L9'])),
        ('R4 两路径分歧', dict(good, method_count=good['method_count'] - 1)),
        ('R4 对账不平', dict(good, total=good['total'] + 1)),
    ]
    for label, c in r4_cases:
        if not evaluate(entries, text, c):
            print(f'[self-test] R4 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    # 反向断言：新增 code 信封端点并登记为 new 应 PASS（证明 R2 不是「一律禁止新增」）
    ok = evaluate(entries + [('FakeController.java', 'fake', 'ResultObj')],
                  text + '\nFakeController.java|fake|ResultObj|new\n')
    if ok:
        print('[self-test] 反向断言失败：合法新增信封端点被误拦')
        return 1
    if evaluate(entries, text, good):
        print('[self-test] R4 反向断言失败：真实源码对账被误拦')
        return 1
    total_cases = len(cases) + len(r4_cases)
    print(f'[wire-format] self-test PASS：{total_cases} 个真坏样本全部 FAIL + 2 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
