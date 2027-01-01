#!/usr/bin/env python3
"""
bom_to_xlsx.py — CycloneDX SBOM(JSON)을 오픈소스 목록 xlsx로 변환

컬럼: 오픈소스명 | 버전 | 라이선스 타입 | 공식 배포 URL

Usage:
  # 단일 시트 (모든 입력 병합)
  ./bom_to_xlsx.py <bom.json> [<bom.json> ...] -o output.xlsx [--sheet NAME]

  # 입력 파일당 시트 분리 (bom.quvi-gw.json → "quvi-gw" 시트)
  ./bom_to_xlsx.py --split <bom.json> [<bom.json> ...] -o output.xlsx

  # 시트명 직접 지정 (파일:이름 형식)
  #   bom.quvi-gw.json = quvi 이미지(Java), bom.other.json = 다른 이미지의 BOM
  ./bom_to_xlsx.py --split bom.quvi-gw.json:Backend bom.other.json:Other -o out.xlsx

  # 여러 파일을 한 시트에 병합 ('+' 로 연결)
  ./bom_to_xlsx.py --split \
    bom.quvi-gw.json+bom.other.json:Backend -o out.xlsx
"""
import argparse
import json
import re
from pathlib import Path
from urllib.parse import quote

from openpyxl import Workbook
from openpyxl.styles import Font, PatternFill, Alignment

HEADERS = ["오픈소스명", "버전", "라이선스 타입", "공식 배포 URL"]


def clean_license_value(val: str) -> str:
    # "MIT License";link=... 같은 값에서 앞 부분만 취함
    m = re.match(r'^\s*"?([^";]+?)"?\s*(?:;|$)', val)
    if m:
        val = m.group(1).strip()
    # 쓰레기 값 필터: sha256, http(s) URL 등
    if val.startswith(("sha256:", "sha1:", "md5:")):
        return ""
    if re.match(r"^https?://", val):
        return ""
    return val


def extract_license(comp: dict) -> str:
    lic_list = comp.get("licenses") or []
    names = []
    for item in lic_list:
        lic = item.get("license") or {}
        val = lic.get("id") or lic.get("name") or ""
        val = clean_license_value(val)
        if val and val not in names:
            names.append(val)
        expr = item.get("expression")
        if expr and expr not in names:
            names.append(expr)
    return " / ".join(names)


def purl_to_url(purl: str, comp: dict) -> str:
    # externalReferences에 website/vcs가 있으면 우선
    for ref in comp.get("externalReferences") or []:
        if ref.get("type") in ("website", "vcs", "distribution") and ref.get("url"):
            return ref["url"]

    if not purl:
        return ""
    # pkg:maven/group/name@version
    m = re.match(r"pkg:maven/([^/]+)/([^@]+)@", purl)
    if m:
        group, name = m.group(1), m.group(2)
        return f"https://central.sonatype.com/artifact/{quote(group)}/{quote(name)}"
    # pkg:pypi/name@version
    m = re.match(r"pkg:pypi/([^@]+)@", purl)
    if m:
        return f"https://pypi.org/project/{quote(m.group(1))}/"
    # pkg:npm/name@version  (scoped: pkg:npm/%40scope/name@..)
    m = re.match(r"pkg:npm/([^@]+)@", purl)
    if m:
        return f"https://www.npmjs.com/package/{m.group(1)}"
    # pkg:golang/module@version
    m = re.match(r"pkg:golang/([^@]+)@", purl)
    if m:
        return f"https://pkg.go.dev/{m.group(1)}"
    # pkg:deb/debian/name@version
    m = re.match(r"pkg:deb/[^/]+/([^@]+)@", purl)
    if m:
        return f"https://packages.debian.org/{m.group(1)}"
    return ""


def file_to_rows(path: str):
    seen = {}
    with open(path) as f:
        bom = json.load(f)
    for c in bom.get("components", []):
        if c.get("type") == "file":
            continue
        purl = c.get("purl") or f"{c.get('group','')}:{c.get('name','')}@{c.get('version','')}"
        if purl in seen:
            continue
        seen[purl] = c

    rows = []
    for c in seen.values():
        name = c.get("name", "")
        version = c.get("version", "")
        license_str = extract_license(c)
        url = purl_to_url(c.get("purl", ""), c)
        rows.append((name, version, license_str, url))
    rows.sort(key=lambda r: r[0].lower())
    return rows


def merge_rows(files):
    # 1차: purl 레벨 dedup (파일 간)
    seen = {}
    for path in files:
        for row in file_to_rows(path):
            key = f"{row[0]}@{row[1]}"
            if key not in seen:
                seen[key] = row

    # 2차: 이름(소문자) 기준 그룹핑 — 버전/라이선스/URL 병합
    groups: dict[str, list[tuple]] = {}
    for row in seen.values():
        groups.setdefault(row[0].lower(), []).append(row)

    out = []
    for _, rows in groups.items():
        name = rows[0][0]

        # UNKNOWN 버전은 실제 버전이 있으면 제외
        real = [r for r in rows if (r[1] or "").upper() != "UNKNOWN" and r[1]]
        rows = real if real else rows

        versions = []
        licenses = []
        urls = []
        for r in rows:
            v = r[1]
            # 해결 안 된 UNKNOWN은 Spring Boot parent 관리 의존성으로 표기
            if (v or "").upper() == "UNKNOWN":
                v = "(Spring 관리)"
            if v and v not in versions:
                versions.append(v)
            if r[2] and r[2] not in licenses:
                licenses.append(r[2])
            if r[3] and r[3] not in urls:
                urls.append(r[3])

        # 버전 자연 정렬 비슷하게
        versions.sort()
        out.append((
            name,
            ", ".join(versions),
            " / ".join(licenses),
            urls[0] if urls else "",
        ))
    return sorted(out, key=lambda r: r[0].lower())


def default_sheet_name(path: str) -> str:
    stem = Path(path).stem  # bom.quvi-gw
    return stem[4:] if stem.startswith("bom.") else stem


HEADER_FONT = Font(bold=True, color="FFFFFF")
HEADER_FILL = PatternFill("solid", fgColor="4472C4")


def write_sheet(ws, rows):
    for col, h in enumerate(HEADERS, 1):
        cell = ws.cell(row=1, column=col, value=h)
        cell.font = HEADER_FONT
        cell.fill = HEADER_FILL
        cell.alignment = Alignment(horizontal="center", vertical="center")
    for r_idx, row in enumerate(rows, 2):
        for c_idx, val in enumerate(row, 1):
            ws.cell(row=r_idx, column=c_idx, value=val)
    widths = [40, 24, 36, 60]
    for i, w in enumerate(widths, 1):
        ws.column_dimensions[chr(64 + i)].width = w
    ws.freeze_panes = "A2"


def parse_input_spec(spec: str):
    # 형식: "path[+path...]" 또는 "path[+path...]:sheet_name"
    # 경로에 콜론이 있을 수 있어 오른쪽부터 스캔하여 분리 지점 찾음.
    paths_part, sheet_name = spec, None
    for i in range(len(spec) - 1, 0, -1):
        if spec[i] == ":":
            left, right = spec[:i], spec[i + 1 :]
            # left가 모두 존재하는 파일들이어야 함
            candidates = left.split("+")
            if all(Path(p).is_file() for p in candidates):
                paths_part, sheet_name = left, right
                break

    paths = paths_part.split("+")
    for p in paths:
        if not Path(p).is_file():
            raise FileNotFoundError(f"input not found: {p}")
    if sheet_name is None:
        sheet_name = default_sheet_name(paths[0])
    return paths, sheet_name


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("inputs", nargs="+", help="Input CycloneDX JSON file(s). --split 시 'path:sheet_name' 형식 지원")
    ap.add_argument("-o", "--output", required=True, help="Output xlsx")
    ap.add_argument("--sheet", default="오픈소스 목록", help="Sheet name (단일 시트 모드)")
    ap.add_argument("--split", action="store_true", help="파일당 시트 하나로 분리")
    args = ap.parse_args()

    out = Path(args.output)
    out.parent.mkdir(parents=True, exist_ok=True)

    wb = Workbook()
    wb.remove(wb.active)

    total = 0
    if args.split:
        for spec in args.inputs:
            paths, sheet_name = parse_input_spec(spec)
            rows = merge_rows(paths)
            ws = wb.create_sheet(title=sheet_name[:31])
            write_sheet(ws, rows)
            total += len(rows)
            src = "+".join(paths)
            print(f"  [{sheet_name}] {len(rows)} components from {src}")
    else:
        rows = merge_rows(args.inputs)
        ws = wb.create_sheet(title=args.sheet[:31])
        write_sheet(ws, rows)
        total = len(rows)

    wb.save(out)
    print(f"wrote {out} — {total} components total")


if __name__ == "__main__":
    main()
