#!/usr/bin/env python3
"""rule card 로 옮긴 spec 이 공통 규약의 card 모양을 지키는지 대조한다.

공통 규약(`docs/DOC_CONVENTION.md` 「Writing a spec」)의 「Checks each repo runs」
중 Format 행을 기계로 본다. 대상은 머리에 `> ID prefix: XX` 를 단 spec 뿐이다 — 아직 옮기지
않은 spec 은 그 모양 그대로 준수 상태이고(「Converting an existing spec」), 여기서 보지 않는다.

    python3 script/check_spec_format.py                        # 대조 (위반 있으면 exit 1)
    python3 script/check_spec_format.py -v                     # 읽어낸 prefix·card 를 전부 출력

보는 것:
- prefix 는 spec 마다 하나이고 겹치지 않는다. card ID 는 그 prefix 로 시작하고 겹치지 않는다.
- card 마다 `Applies to` 또는 `When`, 그리고 `Why` 가 있다.
- card 는 모양 하나를 든다 — case table · `Then`(If / Then) · `Rule`(prose).
- case table 의 마지막 행 조건은 `otherwise` 이고, Condition 뒤의 열 머리는 Actions 표의 낱말이다.
- `Then` 이 있으면 `Otherwise` 도 있다. `Then` 은 Actions 표의 낱말을 하나 이상 든다.
- 본문의 ID 참조(`CL-I5` 처럼 아는 prefix 로 시작하는 것)는 전부 실재한다.
- `decide:` 칸을 든 card 의 ID 는 Open questions 절에 나온다.

⚠️ <b>`Then` 검사는 낱말이 들어 있는가만 본다.</b> 동사가 그 낱말인지는 문법이라 세지 못한다 —
"do not freeze" 와 "freeze" 를 가르지 않는다. 정의되지 않은 동작어가 섞였는지는 사람이 본다.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> 옮긴 spec 한 card 에서 `Why` 를 지우거나 `otherwise`
행을 바꿔 그 card 가 짚히는지 보고 되돌려라.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SPEC_DIR = ROOT / "docs/spec"

PREFIX_LINE = re.compile(r"^> ID prefix: ([A-Z]{1,5})\s*$", re.M)
CARD = re.compile(r"^#### ([A-Z]{1,5})-([A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?) · (.+)$")
HEADING = re.compile(r"^#{1,4} ")
FIELD = re.compile(r"^- \*\*([A-Za-z ]+)\*\*:")
ID_REF = re.compile(r"\b([A-Z]{1,5})-([A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?)\b")


def table_rows(lines):
    rows = []
    for l in lines:
        if l.startswith("|"):
            cells = [c.strip() for c in l.strip().strip("|").split("|")]
            if not all(re.fullmatch(r":?-+:?", c) for c in cells):
                rows.append(cells)
    return rows


def actions_of(text: str) -> set[str]:
    """`### Actions` 표 첫 열의 낱말들."""
    m = re.search(r"^### Actions\s*\n(.*?)(?=^#{1,4} )", text, re.M | re.S)
    if not m:
        return set()
    rows = table_rows(m.group(1).splitlines())
    return {r[0].lower() for r in rows[1:] if r and r[0]}


def cards_of(text: str):
    """(id, title, body lines) — card 머리부터 다음 머리 전까지."""
    lines = text.splitlines()
    out = []
    for i, l in enumerate(lines):
        m = CARD.match(l)
        if not m:
            continue
        j = i + 1
        while j < len(lines) and not HEADING.match(lines[j]):
            j += 1
        out.append((f"{m.group(1)}-{m.group(2)}", m.group(3), lines[i + 1:j], m.group(1)))
    return out


def open_questions(text: str) -> str:
    m = re.search(r"^### Open questions\s*\n(.*?)(?=^#{1,3} |\Z)", text, re.M | re.S)
    return m.group(1) if m else ""


def check_spec(path: Path, prefix: str, known: dict[str, set[str]], verbose: bool) -> list[str]:
    text = path.read_text(encoding="utf-8")
    name = path.name
    errs = []
    actions = actions_of(text)
    if not actions:
        errs.append(f"{name}: `### Actions` 표가 없다 — 동작어를 정의할 자리")
    cards = cards_of(text)
    seen = set()
    oq = open_questions(text)
    for cid, title, body, p in cards:
        where = f"{name} {cid}"
        if p != prefix:
            errs.append(f"{where}: prefix 가 이 spec 의 `{prefix}` 가 아니다")
        if cid in seen:
            errs.append(f"{where}: ID 가 겹친다")
        seen.add(cid)
        fields = {}
        for l in body:
            m = FIELD.match(l)
            if m:
                fields.setdefault(m.group(1), l)
        if "Applies to" not in fields and "When" not in fields:
            errs.append(f"{where}: `Applies to` 또는 `When` 이 없다")
        if "Why" not in fields:
            errs.append(f"{where}: `Why` 가 없다")
        rows = table_rows(body)
        has_table = bool(rows) and len(rows[0]) > 1 and rows[0][1].lower() == "condition"
        shapes = [has_table, "Then" in fields, "Rule" in fields]
        if sum(shapes) != 1:
            errs.append(f"{where}: 모양이 하나가 아니다 (case table · Then · Rule 중 정확히 하나)")
        if has_table:
            if len(rows) < 2 or rows[-1][1].lower() != "otherwise":
                errs.append(f"{where}: case table 의 마지막 행이 `otherwise` 가 아니다")
            for col in rows[0][2:]:
                if col.lower() not in actions:
                    errs.append(f"{where}: 열 머리 `{col}` 가 Actions 표에 없다")
        if "Then" in fields:
            if "Otherwise" not in fields:
                errs.append(f"{where}: `Then` 이 있는데 `Otherwise` 가 없다")
            then = fields["Then"].lower()
            if not any(re.search(rf"\b{re.escape(a)}\b", then) for a in actions):
                errs.append(f"{where}: `Then` 에 Actions 표의 낱말이 없다")
        if any("decide:" in l for l in body) and cid not in oq:
            errs.append(f"{where}: `decide:` 칸이 Open questions 에 없다")
        if verbose:
            shape = ["table", "if/then", "prose"][shapes.index(True)] if sum(shapes) == 1 else "?"
            print(f"  {cid:8} {shape:8} {title}")
    for m in ID_REF.finditer(text):
        p, rid = m.group(1), f"{m.group(1)}-{m.group(2)}"
        if p in known and rid not in known[p]:
            errs.append(f"{name}: 참조 `{rid}` 가 실재하지 않는다")
    return errs


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("-v", action="store_true", dest="verbose")
    args = ap.parse_args()
    verbose = args.verbose
    specs = {}
    errs = []
    for path in sorted(SPEC_DIR.glob("*.md")):
        prefixes = PREFIX_LINE.findall(path.read_text(encoding="utf-8"))
        if not prefixes:
            continue
        if len(prefixes) > 1:
            errs.append(f"{path.name}: `ID prefix` 줄이 둘 이상이다")
        specs[path] = prefixes[0]
    by_prefix = {}
    for path, p in specs.items():
        if p in by_prefix:
            errs.append(f"prefix `{p}` 가 {by_prefix[p].name} 와 {path.name} 에 겹친다")
        by_prefix[p] = path
    known = {p: {c[0] for c in cards_of(path.read_text(encoding="utf-8"))}
             for p, path in by_prefix.items()}
    for path, p in specs.items():
        if verbose:
            print(f"{path.name} [{p}]")
        errs += check_spec(path, p, known, verbose)
    for e in errs:
        print(f"✗ {e}")
    if not errs:
        print(f"✓ rule card spec {len(specs)}개 — 모양 위반 0")
    return 1 if errs else 0


if __name__ == "__main__":
    sys.exit(main())
