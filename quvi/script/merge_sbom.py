#!/usr/bin/env python3
"""
merge_sbom.py — 여러 CycloneDX 1.6 JSON SBOM을 하나로 병합

Usage:
    python3 merge_sbom.py -o output.json --name "Project Name" input1.json input2.json ...
    python3 merge_sbom.py -o output.json --name "Project Name" --vendor quvi-web/frontend/src/vendor/vendor-libraries.json input.json

- purl 기준 중복 제거
- --vendor: static/ 에 파일로 실은 브라우저 라이브러리·글꼴 목록을 component 로 더한다.
  manifest 가 없는 minify 파일이라 syft 가 이미지에서 찾지 못한다.
- metadata.component를 --name으로 설정
- serialNumber에 새 UUID 생성, timestamp 갱신
"""
import argparse
import json
import uuid
from datetime import datetime, timezone, timedelta


def vendor_components(path: str) -> list[dict]:
    with open(path) as f:
        entries = json.load(f)
    return [
        {
            "bom-ref": e["purl"],
            "type": "library",
            "name": e["name"],
            "version": e["version"],
            "licenses": [{"license": {"id": e["license"]}}],
            "purl": e["purl"],
            "externalReferences": [{"type": "website", "url": e["url"]}],
        }
        for e in entries
    ]


def merge(files: list[str], project_name: str, vendor_files: list[str] = ()) -> dict:
    components_by_purl: dict[str, dict] = {}
    tool_components: list[dict] = []

    for path in files:
        with open(path) as f:
            bom = json.load(f)

        # collect tool info from first file that has it
        if not tool_components:
            tools = bom.get("metadata", {}).get("tools", {})
            tool_components = tools.get("components", [])

        for comp in bom.get("components", []):
            # skip raw file entries (e.g. /app/app.jar, /opt/java/...)
            if comp.get("type") == "file":
                continue
            # skip our own packages (not third-party dependencies)
            if comp.get("group") == "com.daquv":
                continue
            purl = comp.get("purl")
            if purl:
                if purl not in components_by_purl:
                    components_by_purl[purl] = comp

    for path in vendor_files:
        for comp in vendor_components(path):
            components_by_purl.setdefault(comp["purl"], comp)

    kst = timezone(timedelta(hours=9))
    now = datetime.now(kst).strftime("%Y-%m-%dT%H:%M:%S+09:00")

    merged = {
        "$schema": "http://cyclonedx.org/schema/bom-1.6.schema.json",
        "bomFormat": "CycloneDX",
        "specVersion": "1.6",
        "serialNumber": f"urn:uuid:{uuid.uuid4()}",
        "version": 1,
        "metadata": {
            "timestamp": now,
            "tools": {
                "components": tool_components
            },
            "component": {
                "type": "application",
                "name": project_name,
            },
        },
        "components": sorted(
            list(components_by_purl.values()),
            key=lambda c: c.get("name", ""),
        ),
    }

    return merged


def main():
    parser = argparse.ArgumentParser(description="Merge CycloneDX 1.6 SBOMs")
    parser.add_argument("inputs", nargs="+", help="Input SBOM JSON files")
    parser.add_argument("-o", "--output", required=True, help="Output merged SBOM path")
    parser.add_argument("--name", default="QUVI", help="Project name for metadata")
    parser.add_argument("--vendor", action="append", default=[],
                        help="Vendored front-end library manifest (quvi-web/frontend/src/vendor/vendor-libraries.json)")
    args = parser.parse_args()

    merged = merge(args.inputs, args.name, args.vendor)

    with open(args.output, "w") as f:
        json.dump(merged, f, indent=4, ensure_ascii=False)

    print(f"Merged {len(args.inputs)} SBOMs → {args.output}")
    print(f"  Components: {len(merged['components'])}")


if __name__ == "__main__":
    main()
