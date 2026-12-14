# -*- coding: utf-8 -*-
"""现场长事务 / 连接池超时实测（v1.8.83-fix / 第 3 批 R2-5）。

结论固化：**不调 remove-abandoned-timeout（180s 保持）**。
2026-12-14 现场四份日志实测：9 条 [慢接口] 最长 2877ms（登录），导入/盘点/导出
最长 1621ms；4 条 "Abandoned" 全部是 Druid 启动配置告警
（"removeAbandoned is true, not use in production"），**无一条真实连接强制回收事件**。
180s ≈ 最慢真实请求的 62 倍，按「先测量后调参」无调大依据；改「只告警不回收」
会削弱连接泄漏兜底，同样无证据支撑。

★ 本工具是只读分析器：依赖现场日志，CI 环境无此数据，故**不接入阻断门禁**；
  结论以本报告 + memory 固化。--self-test 用合成日志验证解析口径，
  尤其验证「启动配置告警 ≠ 真实回收」不被误判（负向断言配活性断言）。
用法：
    python tools/analyze_long_tx.py            # 扫描默认现场日志目录并输出结论
    python tools/analyze_long_tx.py --self-test # 合成样本自检
"""
from __future__ import annotations

import glob
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SITE_LOGS = os.environ.get('WAREHOUSE_LOGS', 'D:/Dwarehouse/logs')
TIMEOUT_CONF = os.path.join(ROOT, 'warehouse-back', 'src', 'main', 'resources', 'application.yml')

_SLOW = re.compile(r'\[慢接口\].*?耗时\s*(\d+)\s*ms', re.S)
# Druid 启动告警：只提示配置，不代表发生回收
_CONFIG_WARN = re.compile(r'removeAbandoned is true|not use in production', re.I)
# 真实强制回收：Druid 打印 abandoned connection / 回收栈
# Druid 实际日志措辞是 "abandon connection"（非 "abandoned"），两种都要覆盖，
# 否则负向断言会恒真（真实回收被漏判为 none）；--self-test 用该真实措辞喂样本。
_REAL_ABANDON = re.compile(r'abandon(?:ed)?\s+connection|remove\s+abandoned|连接泄漏.{0,12}回收', re.I)
_TIMEOUT = re.compile(r'remove-abandoned-timeout:\s*(\d+)')


def read_timeout(text: str) -> int | None:
    m = _TIMEOUT.search(text)
    return int(m.group(1)) if m else None


def classify(line: str) -> tuple[str, int | None]:
    """返回 (类别, 耗时ms)。类别：slow / config_warn / real_abandon / none。"""
    if _REAL_ABANDON.search(line) and not _CONFIG_WARN.search(line):
        return 'real_abandon', None
    s = _SLOW.search(line)
    if s:
        return 'slow', int(s.group(1))
    if _CONFIG_WARN.search(line):
        return 'config_warn', None
    return 'none', None


def evaluate(slow_ms: list[int], real_abandons: int, timeout_s: int | None) -> tuple[list[str], dict]:
    """纯函数：判定是否需要调参。返回 (问题列表, 实测指标)。"""
    problems: list[str] = []
    if timeout_s is None or timeout_s <= 0:
        problems.append('R0 找不到有效 remove-abandoned-timeout，无法判断')
        return problems, {}
    timeout_ms = timeout_s * 1000
    slowest = max(slow_ms) if slow_ms else 0
    # R1 真实连接强制回收必须为 0；出现即证明存在超过 180s 的未闭合事务
    if real_abandons > 0:
        problems.append(f'R1 检测到 {real_abandons} 条真实连接强制回收 —— 需复核是否调大 timeout / 修泄漏')
    # R2 最慢请求须低于超时阈值的 10%（安全余量）；越过则需重新测量
    if slowest >= timeout_ms * 0.1:
        problems.append(
            f'R2 最慢请求 {slowest}ms >= 阈值 10%（{timeout_ms // 10}ms），调参前须重新实测')
    metrics = {
        'timeout_s': timeout_s,
        'slow_count': len(slow_ms),
        'slowest_ms': slowest,
        'config_warn_count': 0,  # 由调用方填
        'real_abandons': real_abandons,
        'safety_ratio': round(timeout_ms / slowest, 1) if slowest else None,
        'decision': 'KEEP_180s' if not problems else 'REVIEW',
    }
    return problems, metrics


def self_test() -> int:
    cases = [
        ('启动配置告警不得算真实回收', 'WARN DruidDataSource : removeAbandoned is true, not use in production.',
         ('config_warn', None)),
        ('真实回收须被识别', 'ERROR DruidDataSource : abandon connection, recycle',
         ('real_abandon', None)),
        ('慢接口耗时解析', 'WARN [慢接口] ReportController.export(..) 耗时 1621ms（阈值 500ms）',
         ('slow', 1621)),
        ('普通行不误判', 'INFO Started WarehouseApplication in 12.426 seconds', ('none', None)),
    ]
    ok = True
    for name, line, want in cases:
        got = classify(line)
        flag = got == want
        print(('  OK   ' if flag else '  FAIL '), name, '->', got)
        ok &= flag
    # 真实样本判定：4 条配置告警 + 最慢 2877ms + timeout 180 -> 不调参
    problems, m = evaluate([696, 1079, 862, 1109, 757, 618, 1334, 1621, 2877], 0, 180)
    flag = not problems and m['decision'] == 'KEEP_180s'
    print(('  OK   ' if flag else '  FAIL '), '现场样本判定 ->', m)
    ok &= flag
    # 反向断言：喂真实回收必须 REVIEW（证明 R1 非恒真）
    p2, m2 = evaluate([1000], 1, 180)
    flag2 = any('R1' in x for x in p2) and m2['decision'] == 'REVIEW'
    print(('  OK   ' if flag2 else '  FAIL '), '负向：真实回收 ->', m2['decision'])
    ok &= flag2
    # 反向断言：喂接近阈值慢请求必须 REVIEW（证明 R2 非恒真）
    p3, _ = evaluate([19000], 0, 180)
    flag3 = any('R2' in x for x in p3)
    print(('  OK   ' if flag3 else '  FAIL '), '负向：19s 慢请求命中 R2')
    ok &= flag3
    return 0 if ok else 1


def main() -> int:
    if '--self-test' in sys.argv:
        return self_test()
    timeout = None
    if os.path.isfile(TIMEOUT_CONF):
        timeout = read_timeout(open(TIMEOUT_CONF, encoding='utf-8', errors='ignore').read())
    slow: list[int] = []
    config_warn = 0
    real = 0
    log_files = sorted(glob.glob(os.path.join(SITE_LOGS, '*.log')))
    for p in log_files:
        for line in open(p, encoding='utf-8', errors='ignore'):
            kind, ms = classify(line)
            if kind == 'slow' and ms is not None:
                slow.append(ms)
            elif kind == 'config_warn':
                config_warn += 1
            elif kind == 'real_abandon':
                real += 1
    problems, m = evaluate(slow, real, timeout)
    m['config_warn_count'] = config_warn
    m['log_files'] = [os.path.basename(p) for p in log_files]
    print('=== R2-5 现场长事务/连接池实测 ===')
    for k, v in m.items():
        print(f'  {k:18s} = {v}')
    if problems:
        print('结论：REVIEW —— ' + ' | '.join(problems))
        return 1
    print('结论：保持 remove-abandoned-timeout =', timeout, 's（无真实回收、最慢请求远低于阈值；先测量后调参）')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
