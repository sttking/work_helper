#!/usr/bin/env python3
"""
show_sbom.py — SBOM JSON 파일들의 컴포넌트 이름을 한눈에 출력

Usage:
    python3 show_sbom.py                              # docs/spec/bom/bom.*.json 전체
    python3 show_sbom.py docs/spec/bom/bom.quvi-gw.json  # 특정 파일만
"""
import json
import sys
from pathlib import Path


def show(path: str):
    with open(path) as f:
        bom = json.load(f)

    name = bom.get("metadata", {}).get("component", {}).get("name", Path(path).name)
    components = bom.get("components", [])

    print(f"── {name} ({Path(path).name}) : {len(components)} components ──")

    for comp in components:
        group = comp.get("group", "")
        cname = comp.get("name", "")
        version = comp.get("version", "")
        display = f"{group}:{cname}" if group else cname
        print(f"  {display}@{version}")

    print()


def main():
    if len(sys.argv) > 1:
        files = sys.argv[1:]
    else:
        spec_dir = Path(__file__).resolve().parent.parent / "docs" / "spec" / "bom"
        files = sorted(spec_dir.glob("bom.*.json"))
        # exclude example
        files = [f for f in files if "example" not in f.name]

    for f in files:
        show(str(f))


if __name__ == "__main__":
    main()
