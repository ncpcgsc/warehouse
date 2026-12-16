# -*- coding: utf-8 -*-
"""CI 配置静态门禁（v1.8.83-fix / R1-4）。

背景：项目已有本地一键入口 verify-all.bat，但没有任何 CI 配置；加一份 CI 容易、
让 CI 长期保持「真的在跑当前门禁」很难。本工具把 CI 步骤清单当成契约：
缺任何一项、或把测试库指到生产库、或让 CI 产出/发布安装包，一律 FAIL。

只读、零第三方依赖；核心判定为纯函数 evaluate(ci_text, pom_text)，可喂坏样本自测。
用法：
    python tools/verify_ci.py                # 实跑
    python tools/verify_ci.py --self-test    # 真坏样本，证明断言非恒真
"""
from __future__ import annotations

import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CI = os.path.join(ROOT, '.github', 'workflows', 'ci.yml')
POM = os.path.join(ROOT, 'warehouse-back', 'pom.xml')

# (规则名, 必须出现的字面量, 说明)
REQUIRED = [
    ('R1 后端测试', 'mvn -B -Pcoverage -f warehouse-back/pom.xml test', '后端全量用例（带 JaCoCo）必须进 CI'),
    ('R22 覆盖率棘轮', 'python tools/verify_coverage.py', '行/分支/方法覆盖率只升不降（阶段 1 起入 CI）'),
    ('R23 覆盖率自测', 'python tools/verify_coverage.py --self-test', '负向断言需配活性断言'),
    ('R2 前端构建', 'npm run build', 'vue-tsc + vite 必须进 CI'),
    ('R3 前端单测', 'npx vitest run', '前端用例必须进 CI'),
    ('R4 迁移清单门禁', 'python tools/verify_migrations.py', '47 个 SQL 登记校验'),
    ('R5 一键入口门禁', 'python tools/verify_verify_all.py', '版本绑定入口校验'),
    ('R6 依赖基线审计', 'python tools/dependency_audit.py', '依赖红线审计'),
    ('R7 CI 自身门禁', 'python tools/verify_ci.py', '防止 CI 步骤被删'),
    ('R8 门禁活性自测', 'python tools/verify_ci.py --self-test', '负向断言需配活性断言'),
    ('R9 结构一致性', 'python tools/schema_diff.py', '新装路径 vs 现场 schema'),
    ('R10 wire format 清单', 'python tools/verify_wire_format.py', '新接口统一 JSON 前向门禁'),
    ('R11 wire format 自测', 'python tools/verify_wire_format.py --self-test', '负向断言需配活性断言'),
    ('R12 前端 lint 棘轮', 'python tools/verify_frontend_lint.py', '类型债务不得增长'),
    ('R13 前端产物同步', 'python tools/verify_static.py', '防 static 被清空后静默打出无前端 jar'),
    ('R14 前端体积棘轮', 'python tools/verify_bundle_size.py', '首屏体积债务不得增长/告警不得静音'),
    ('R15 长事务分析自测', 'python tools/analyze_long_tx.py --self-test', '现场日志解析口径活性（不依赖现场数据）'),
    ('R16 CVE 名单门禁', 'python tools/verify_cve_watchlist.py', '离线已知漏洞拦截网'),
    ('R17 CVE 名单自测', 'python tools/verify_cve_watchlist.py --self-test', '负向断言需配活性断言'),
    ('R18 源码断言棘轮', 'python tools/verify_source_assertions.py', '读源码测试类只减不增'),
    ('R19 源码断言自测', 'python tools/verify_source_assertions.py --self-test', '负向断言需配活性断言'),
    ('R20 any 文本棘轮', 'python tools/verify_any_text.py', '前端类型债务只减不增'),
    ('R21 any 文本自测', 'python tools/verify_any_text.py --self-test', '负向断言需配活性断言'),
]
FORBIDDEN = [
    ('F1 禁 CI 产出交付包', 'python tools/package.py', '发布闭环不在 CI'),
    ('F2 禁 CI 连生产库', 'TEST_DB_NAME: warehouse\n', '测试库须与生产库物理隔离'),
]
MARKERS = [
    ('M1 测试库夹具', 'mysql/warehouse.sql', 'CI 须初始化测试库基线'),
    ('M2 幂等增量', 'mysql/init_migrations.sql', 'CI 须跑增量脚本'),
    ('M3 JaCoCo 可选 profile', '<id>coverage</id>', '覆盖率须为 opt-in，不污染默认离线构建'),
]


def evaluate(ci_text: str, pom_text: str) -> list[str]:
    """返回问题列表；空列表 = PASS。纯函数，便于喂坏样本。"""
    problems: list[str] = []
    if not isinstance(ci_text, str) or not ci_text.strip():
        return ['CI 配置为空']
    for name, needle, why in REQUIRED:
        if needle not in ci_text:
            problems.append(f'{name} 缺失（{why}）：{needle}')
    for name, needle, why in FORBIDDEN:
        if needle in ci_text:
            problems.append(f'{name} 命中禁项（{why}）：{needle.strip()}')
    for name, needle, why in MARKERS:
        if name.startswith('M3'):
            if needle not in pom_text:
                problems.append(f'{name} 缺失（{why}）：{needle}')
        elif needle not in ci_text:
            problems.append(f'{name} 缺失（{why}）：{needle}')
    if 'TEST_DB_NAME: warehouse_test' not in ci_text:
        problems.append('测试库未显式指向 warehouse_test（隔离红线）')
    return problems


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == '--self-test':
        return self_test()
    if len(argv) != 1:
        print('[verify-ci] 用法: verify_ci.py | --self-test', file=sys.stderr)
        return 2
    try:
        ci = open(CI, encoding='utf-8').read()
        pom = open(POM, encoding='utf-8').read()
    except OSError as exc:
        print(f'[verify-ci] 读取失败：{exc}', file=sys.stderr)
        return 1
    problems = evaluate(ci, pom)
    if problems:
        for p in problems:
            print('  - ' + p)
        print(f'[verify-ci] FAIL：{len(problems)} 项不符合 CI 契约', file=sys.stderr)
        return 1
    print(f'[verify-ci] PASS：{len(REQUIRED)} 项必跑检查 / {len(FORBIDDEN)} 项禁项 / {len(MARKERS)} 项标记全部符合')
    return 0


def self_test() -> int:
    ci = open(CI, encoding='utf-8').read()
    pom = open(POM, encoding='utf-8').read()
    assert not evaluate(ci, pom), '正样本本身不 PASS，实验无效'
    cases = [
        ('删掉后端测试', ci.replace('mvn -B -Pcoverage -f warehouse-back/pom.xml test', 'echo skip'), pom),
        ('删掉覆盖率棘轮', ci.replace('run: python tools/verify_coverage.py', 'run: echo skip'), pom),
        ('删掉前端单测', ci.replace('npx vitest run', 'echo skip'), pom),
        ('删掉迁移门禁', ci.replace('python tools/verify_migrations.py', 'echo skip'), pom),
        ('删掉 wire format 门禁', ci.replace('python tools/verify_wire_format.py', 'echo skip'), pom),
        ('删掉 static 同步门禁', ci.replace('python tools/verify_static.py', 'echo skip'), pom),
        ('删掉 lint 棘轮', ci.replace('python tools/verify_frontend_lint.py', 'echo skip'), pom),
        ('删掉体积棘轮', ci.replace('python tools/verify_bundle_size.py', 'echo skip'), pom),
        ('删掉长事务分析自测', ci.replace('python tools/analyze_long_tx.py --self-test', 'echo skip'), pom),
        ('删掉 CVE 名单门禁', ci.replace('python tools/verify_cve_watchlist.py', 'echo skip'), pom),
        ('删掉源码断言棘轮', ci.replace('python tools/verify_source_assertions.py', 'echo skip'), pom),
        ('删掉 any 文本棘轮', ci.replace('python tools/verify_any_text.py', 'echo skip'), pom),
        ('CI 里打包', ci.replace('      - uses: actions/checkout@v4',
                                 '      - uses: actions/checkout@v4\n      - name: bad\n        run: python tools/package.py'), pom),
        ('测试库指生产', ci.replace('TEST_DB_NAME: warehouse_test', 'TEST_DB_NAME: warehouse\n'), pom),
        ('pom 删掉 coverage profile', ci, pom.replace('<id>coverage</id>', '')),
        ('空配置', '', pom),
    ]
    for label, bad_ci, bad_pom in cases:
        if not evaluate(bad_ci, bad_pom):
            print(f'[self-test] 坏样本未被拦下：{label}', file=sys.stderr)
            return 1
        print(f'  [self-test] 命中 {label}')
    print(f'[verify-ci] self-test PASS：{len(cases)} 个真坏样本全部 FAIL')
    return 0


if __name__ == '__main__':
    raise SystemExit(main(sys.argv))
