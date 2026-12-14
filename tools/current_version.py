"""从后端 pom.xml 解析当前版本号，输出打包脚本使用的扁平版本串。

唯一真源 = warehouse-back/pom.xml 的 <artifactId>warehouse</artifactId> 对应 <version>。
例：1.8.83 -> 1883（对应 package_v1883.py / verify_zip_v1883.py）。

设计约束：
- 只读、无第三方依赖、无网络；解析失败一律非零退出（fail-closed），
  绝不回落到猜出来的版本号或上一版锚点。
- 解析与扁平化为纯函数 evaluate(pom_text)，可喂坏样本自测。
"""
from __future__ import annotations

import re
import sys

_VERSION_RE = re.compile(
    r"<artifactId>\s*warehouse\s*</artifactId>\s*<version>\s*([^<\s]+)\s*</version>",
    re.S,
)
_SEMVER_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")
_SENTINEL = {"0.0.0", "1.0.0"}


def evaluate(pom_text: str) -> str:
    """返回扁平版本串；任何异常形态均抛 ValueError。"""
    if not isinstance(pom_text, str) or not pom_text.strip():
        raise ValueError("pom 内容为空")
    m = _VERSION_RE.search(pom_text)
    if not m:
        raise ValueError("pom 中找不到 <artifactId>warehouse</artifactId> 对应的 <version>")
    version = m.group(1)
    if version in _SENTINEL:
        raise ValueError(f"版本为哨兵值 {version}，拒绝产出（防 fail-open 漂移）")
    sm = _SEMVER_RE.match(version)
    if not sm:
        raise ValueError(f"版本格式异常：{version}（应为 x.y.z）")
    flat = "".join(sm.groups())
    if len(flat) < 3:
        raise ValueError(f"扁平版本串异常：{flat}")
    return flat


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == "--self-test":
        return self_test()
    if len(argv) != 2:
        print("[current_version] 用法: current_version.py <pom.xml 路径> | --self-test", file=sys.stderr)
        return 2
    try:
        with open(argv[1], encoding="utf-8") as f:
            flat = evaluate(f.read())
    except (OSError, ValueError) as exc:
        print(f"[current_version] 解析失败：{exc}", file=sys.stderr)
        return 1
    print(flat)
    return 0


def self_test() -> int:
    good = "<project><artifactId>warehouse</artifactId><version>1.8.83</version></project>"
    cases = [
        ("缺 version", "<project><artifactId>warehouse</artifactId></project>"),
        ("空内容", ""),
        ("哨兵 0.0.0", "<artifactId>warehouse</artifactId><version>0.0.0</version>"),
        ("哨兵 1.0.0", "<artifactId>warehouse</artifactId><version>1.0.0</version>"),
        ("格式异常", "<artifactId>warehouse</artifactId><version>1.8</version>"),
        ("parent 版本冒充", "<parent><version>3.5.5</version></parent>"),
    ]
    try:
        assert evaluate(good) == "1883", "正样本未得 1883"
    except (AssertionError, ValueError) as exc:
        print(f"[self-test] 正样本失败：{exc}", file=sys.stderr)
        return 1
    for label, bad in cases:
        try:
            evaluate(bad)
        except ValueError:
            continue
        print(f"[self-test] 坏样本未被拦下：{label}", file=sys.stderr)
        return 1
    print(f"[current_version] self-test PASS：1 正样本 + {len(cases)} 坏样本全部按预期")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
