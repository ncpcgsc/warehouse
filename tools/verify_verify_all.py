"""一键校验入口的静态门禁：verify-all.bat 不得再硬编码历史版本脚本。

背景：v1.8.75 引入的 tools/verify-all.bat 在 --with-package 分支写死了
package_v1874.py / verify_zip_v1874.py，到 v1.8.83 已落后 9 版 ——
「一键校验全绿」实际校验的是 9 个版本前的产物，属于验证链路失真。

断言（纯函数 evaluate，可喂坏样本）：
  R1 必须调用 tools/current_version.py 从 pom 解析当前版本
  R2 必须使用 %FLATVER% 动态拼接脚本路径（或参数化 tools/package.py 优先）
  R3 不得出现 package_v18xx.py / verify_zip_v18xx.py 字面锚点
  R4 步骤编号 [x/y] 的分母必须统一
  R5 打包失败与校验失败都必须非零退出
"""
from __future__ import annotations

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BAT = os.path.join(ROOT, "tools", "verify-all.bat")

_LITERAL_ANCHOR = re.compile(r"(?:package|verify_zip)_v1\d{3}\.py")
_STEP = re.compile(r"\[(\d+(?:\.\d+)?)/(\d+)\]")


def evaluate(text: str) -> list[str]:
    problems: list[str] = []
    if "current_version.py" not in text:
        problems.append("R1 未从 tools/current_version.py 解析当前版本（唯一真源缺失）")
    if "%FLATVER%" not in text:
        problems.append("R2 未使用 %FLATVER% 动态拼接打包/校验脚本路径")
    hits = sorted(set(_LITERAL_ANCHOR.findall(text)))
    if hits:
        problems.append("R3 仍硬编码历史版本脚本：" + ", ".join(hits))
    steps = _STEP.findall(text)
    if not steps:
        problems.append("R4 找不到 [x/y] 步骤编号")
    else:
        if len({y for _, y in steps}) != 1:
            problems.append("R4 步骤编号分母不统一：" + ", ".join(sorted({y for _, y in steps})))
        odd = [f"[{x}/{y}]" for x, y in steps if "." in x or not x.isdigit()]
        if odd:
            problems.append("R4 步骤编号出现非整数分子：" + ", ".join(odd))
    if "exit /b 1" not in text:
        problems.append("R5 缺少失败时非零退出")
    return problems


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == "--self-test":
        return self_test()
    try:
        with open(BAT, "rb") as f:
            text = f.read().decode("utf-8")
    except OSError as exc:
        print(f"[verify-verify-all] 读取失败：{exc}", file=sys.stderr)
        return 1
    problems = evaluate(text)
    if problems:
        for p in problems:
            print(f"[verify-verify-all] FAIL {p}", file=sys.stderr)
        return 1
    print("[verify-verify-all] PASS：一键校验入口绑定当前版本，无历史锚点")
    return 0


def self_test() -> int:
    """真注入坏样本：把修复后的 bat 文本改回旧形态，断言必须 FAIL。"""
    try:
        with open(BAT, "rb") as f:
            good = f.read().decode("utf-8")
    except OSError as exc:
        print(f"[self-test] 无法读取基准：{exc}", file=sys.stderr)
        return 1
    if evaluate(good):
        print("[self-test] 当前 bat 自身未通过门禁，无法作为正样本", file=sys.stderr)
        return 1
    bad_cases = {
        "写死 v1874 锚点": good.replace('set "PKG=%ROOT%\\tools\\package.py"',
                                    'set "PKG=%ROOT%\\package_v1874.py"')
                             .replace('set "PKG=%ROOT%\\package_v%FLATVER%.py"',
                                      'set "PKG=%ROOT%\\package_v1874.py"'),
        "删掉版本解析": good.replace("current_version.py", "removed_probe.py"),
        "删掉动态拼接": good.replace("%FLATVER%", ""),
        "步骤编号回退混用": good.replace("[2/3]", "[1.5/3]", 1),
    }
    for label, bad in bad_cases.items():
        problems = evaluate(bad)
        if not problems:
            print(f"[self-test] 坏样本未被拦下：{label}", file=sys.stderr)
            return 1
        print(f"  [self-test] 命中 {label} -> {problems[0][:80]}")
    print(f"[verify-verify-all] self-test PASS：{len(bad_cases)} 个真坏样本全部 FAIL")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
