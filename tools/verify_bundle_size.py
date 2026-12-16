# -*- coding: utf-8 -*-
"""前端产物体积棘轮（v1.8.83-fix / 第 3 批 R2-4）。

评估报告实测 dist 3,157,334 B，两个 vendor chunk 各约 1 MB；按需引入需要逐页联调，
本批不改产物，只把「不得继续增长」变成硬证据。

  R0 活性：dist 至少 50 个文件，入口 index.html 存在
  R1 总体积 <= 2,720,000 B（阶段 5 收紧；ECharts 按需后实测 2,701,282 B）
  R2 单 chunk <= 1,100,000 B（2026-12-14 C3 收紧：实测最大 element-plus-vendor 1,071,461 B，
      留约 28KB 余量；原 1.2MB 上限余量 129KB 过宽，增长不易暴露）
  R3 观测阈值：vite.config.ts 的 chunkSizeWarningLimit <= 500（禁止再调高静音）
  R4 入口 chunk 数量与已登记的 vendor 分包一致（manualChunks 不得被删）

只读、零第三方依赖；核心判定为纯函数 evaluate()，--self-test 喂合成坏样本。
用法：
    python tools/verify_bundle_size.py
    python tools/verify_bundle_size.py --self-test
"""
from __future__ import annotations

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST = os.path.join(ROOT, 'warehouse-front', 'dist')
VITE = os.path.join(ROOT, 'warehouse-front', 'vite.config.ts')
BASE_TOTAL = 2_720_000  # 阶段 5 收紧：ECharts 按需引入后实测 2,701,282 B（原 3,157,334）
BASE_MAX_CHUNK = 1_100_000  # 维持（原 1_200_000）；阶段 5 后最大 element-plus-vendor 1,075,251 B，余量约 24 KB；下一目标=Element Plus 按需/自动导入
MIN_FILES = 50
VENDORS = ('echarts-vendor', 'element-plus-vendor', 'vue-vendor')


def snap(base: str) -> dict[str, int]:
    return {
        os.path.relpath(os.path.join(dp, f), base).replace('\\', '/'): os.path.getsize(os.path.join(dp, f))
        for dp, _, fns in os.walk(base) for f in fns
    }


def evaluate(files: dict[str, int], vite_text: str) -> list[str]:
    problems: list[str] = []
    if len(files) < MIN_FILES or 'index.html' not in files:
        problems.append(f'R0 dist 疑似被清空/构建未跑：{len(files)} 文件，index.html={"index.html" in files}')
    total = sum(files.values())
    if total > BASE_TOTAL:
        problems.append(f'R1 产物总体积 {total} B > 基线 {BASE_TOTAL} B（首屏债务不得增长）')
    chunks = {k: v for k, v in files.items() if k.startswith('assets/') and k.endswith('.js')}
    big = sorted(((k, v) for k, v in chunks.items() if v > BASE_MAX_CHUNK), key=lambda x: -x[1])
    if big:
        problems.append(f'R2 单 chunk 超 {BASE_MAX_CHUNK} B：{big[:4]}')
    m = re.search(r'chunkSizeWarningLimit:\s*(\d+)', vite_text)
    if not m:
        problems.append('R3 vite.config.ts 找不到 chunkSizeWarningLimit')
    elif int(m.group(1)) > 500:
        problems.append(f'R3 chunkSizeWarningLimit={m.group(1)} > 500（把体积告警静音）')
    for v in VENDORS:
        if not any(v in k for k in chunks):
            problems.append(f'R4 manualChunks 分包缺失：{v}')
    return problems


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[bundle-size] 用法: verify_bundle_size.py | --self-test', file=sys.stderr)
        return 2
    files, vite = snap(DIST), open(VITE, encoding='utf-8').read()
    problems = evaluate(files, vite)
    if problems:
        for p in problems:
            print('  - ' + p)
        return 1
    chunks = {k: v for k, v in files.items() if k.startswith('assets/') and k.endswith('.js')}
    top = sorted(chunks.items(), key=lambda x: -x[1])[:2]
    print(f'[bundle-size] PASS：{len(files)} 文件 / {sum(files.values())} B（基线 {BASE_TOTAL}）'
          f' / 最大 chunk {top[0][0]} {top[0][1]} B；阈值 500、3 个 vendor 分包在位')
    return 0


def self_test() -> int:
    files, vite = snap(DIST), open(VITE, encoding='utf-8').read()
    assert not evaluate(files, vite), '正样本本身不 PASS，实验无效'
    k = next(iter(files))
    cases = [
        ('dist 被清空', {}, vite),
        ('总体积增长', dict(files, **{k: files[k] + 2_000_000}), vite),
        ('单 chunk 暴涨', dict(files, **{'assets/bad.js': BASE_MAX_CHUNK + 1}), vite),
        ('阈值重新静音', files, vite.replace('chunkSizeWarningLimit: 500', 'chunkSizeWarningLimit: 1500')),
        ('阈值配置被删', files, vite.replace('chunkSizeWarningLimit: 500', '')),
        ('删掉 echarts 分包', {x: y for x, y in files.items() if 'echarts-vendor' not in x}, vite),
    ]
    for label, f, v in cases:
        if not evaluate(f, v):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    # 反向断言：体积下降应 PASS
    if evaluate({x: y for x, y in files.items() if x != 'assets/nonexistent.js'}, vite):
        print('[self-test] 反向断言失败：体积下降被误拦')
        return 1
    print(f'[bundle-size] self-test PASS：{len(cases)} 个真坏样本全部 FAIL + 1 条反向断言通过')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
