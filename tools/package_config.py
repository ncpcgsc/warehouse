"""发布链路的唯一版本真源：从 warehouse-back/pom.xml 解析版本与产物路径。

v1.8.83-fix / R1-1：历史每升一版就复制一份 package_v18xx.py（10 份 / 9,239 行，
相邻相似度最高 0.975），且 ROOT 硬编码到某个 checkout 的绝对路径。本模块把这些
常量收敛为运行时推导，使「升版 = 只改 pom」，打包与校验脚本不再派生。

只读、无第三方依赖；解析失败一律抛错（fail-closed），不做静默回落。
"""
from __future__ import annotations

import os
import re
import sys

_VERSION_RE = re.compile(
    r"<artifactId>\s*warehouse\s*</artifactId>\s*<version>\s*([^<\s]+)\s*</version>",
    re.S,
)
_SEMVER_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")
_SENTINEL = {"0.0.0", "1.0.0"}


def parse_version(pom_text: str) -> str:
    if not isinstance(pom_text, str) or not pom_text.strip():
        raise ValueError("pom 内容为空")
    m = _VERSION_RE.search(pom_text)
    if not m:
        raise ValueError("pom 中找不到 <artifactId>warehouse</artifactId> 对应的 <version>")
    v = m.group(1)
    if v in _SENTINEL or not _SEMVER_RE.match(v):
        raise ValueError(f"版本异常或为哨兵值：{v}")
    return v


def root_of(this_file: str) -> str:
    """tools/ 所在目录的父目录即仓库根（换 checkout 无需改任何路径）。"""
    return os.path.dirname(os.path.dirname(os.path.abspath(this_file)))


def evaluate(pom_text: str, root: str) -> dict:
    version = parse_version(pom_text)
    flat = version.replace(".", "")
    return {
        "root": root,
        "version": version,
        "flat": flat,
        "pom": os.path.join(root, "warehouse-back", "pom.xml"),
        "jar": os.path.join(root, "warehouse-back", "target", f"warehouse-{version}.jar"),
        "zip": os.path.join(root, f"warehouse-v{version}-install.zip"),
    }


def resolve(root: str | None = None) -> dict:
    root = root or root_of(__file__)
    with open(os.path.join(root, "warehouse-back", "pom.xml"), encoding="utf-8") as f:
        return evaluate(f.read(), root)


def main(argv: list[str]) -> int:
    if len(argv) == 2 and argv[1] == "--self-test":
        return self_test()
    cfg = resolve()
    for k in ("version", "flat", "jar", "zip"):
        print(f"{k}={cfg[k]}")
    return 0


def self_test() -> int:
    good = "<artifactId>warehouse</artifactId><version>1.8.83</version>"
    cases = [
        ("缺 version", "<artifactId>warehouse</artifactId>"),
        ("哨兵", "<artifactId>warehouse</artifactId><version>0.0.0</version>"),
        ("格式异常", "<artifactId>warehouse</artifactId><version>1.8</version>"),
        ("parent 冒充", "<parent><version>3.5.5</version></parent>"),
    ]
    try:
        c = evaluate(good, "R:")
        assert c["version"] == "1.8.83" and c["flat"] == "1883"
        assert c["jar"].endswith("warehouse-1.8.83.jar")
        assert c["zip"].endswith("warehouse-v1.8.83-install.zip")
    except (AssertionError, ValueError) as exc:
        print(f"[self-test] 正样本失败：{exc}", file=sys.stderr)
        return 1
    for label, bad in cases:
        try:
            evaluate(bad, "R:")
        except ValueError:
            continue
        print(f"[self-test] 坏样本未被拦下：{label}", file=sys.stderr)
        return 1
    real = resolve()
    if real["flat"] != "1884":
        print(f"[self-test] 当前仓库版本不是 1.8.84（{real['version']}），请核对基线", file=sys.stderr)
        return 1
    print(f"[package_config] self-test PASS：{len(cases)} 坏样本 + 当前仓库 {real['version']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
