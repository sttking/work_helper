#!/usr/bin/env python3
"""rule card 의 생성 link block(Code·Tests)을 쓰고, 그 link 가 실재하는지 대조한다.

공통 규약(`docs/DOC_CONVENTION.md` 「Links — the generated block」)의 block 을
사람 대신 쓰는 유일한 손이다. 대상은 머리에 `> ID prefix: XX` 를 단 spec 의 card 뿐이다.

    python3 script/spec_links.py check                 # 대조 (불일치 있으면 exit 1) — PR check
    python3 script/spec_links.py sync                  # Tests 줄을 test tag 에서 다시 쓴다
    python3 script/spec_links.py code CL-I4 'ColumnLabelService#upsert' ...
                                                       # 그 card 의 Code 줄을 이 symbol 들로 바꾼다
    python3 script/spec_links.py uncovered [--list]    # 어느 card 의 Code 줄도 부르지 않는 production class 비율

두 출처:
- <b>Tests</b> — test class javadoc 의 `Rule: CL-I4, CL-I5` 줄. `sync` 가 tag 에서 그대로 다시 쓴다.
- <b>Code</b> — 그 rule 을 지키는 symbol. 그 rule 을 따라 code 를 읽은 쪽(intent review 실행,
  또는 spec 을 옮긴 사람)이 `code` 로 넣는다. 넣을 때 실재를 먼저 대조한다.

symbol 표기: `Class` · `Class#member` (quvi-data 의 `src/main` 에서 `Class.java` 를 찾는다) ·
repo 기준 상대 경로(`quvi-data/src/main/resources/seed/...`, `/` 가 들어 있으면 경로다).

`uncovered` 는 card → code 의 반대 방향(code → card)을 잰다. 보고만 하고 실패시키지 않는다 —
`src/main` 의 `.java` 를 모두 세므로(DTO·entity·config 포함) 0 이 목표가 아니라 추세를 보는 수다.

`check` 가 실패시키는 것: block 이 없거나 둘인 card · 없는 symbol · tag 와 다른 Tests 줄 ·
없는 ID 를 단 test tag. rename 으로 깨졌으면 block 을 손으로 고치지 말고 `code` 로 다시 넣는다.

⚠️ <b>member 대조는 선언 꼴만 본다.</b> `이름(` 앞에 type 이 있는 줄, 또는 `이름 =`·`이름;` 인
field 다. overload·상속 member 는 가르지 않는다 — 있는가만 묻고 어느 것인가는 묻지 않는다.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> Code 줄의 symbol 하나를 없는 이름으로 바꿔 짚히는지
보고 되돌려라. 순회 범위(`MAIN_DIRS`·`TEST_DIRS`)를 줄이면 0 은 조용히 무의미해진다.
"""
from __future__ import annotations

import re
import sys
from functools import lru_cache
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SPEC_DIR = ROOT / "docs/spec"
MAIN_DIRS = [ROOT / "quvi-data/src/main"]
# quring 은 화면과 대화의 동등성을 보는 test 만 읽는다 — 나머지 quring test 의 tag 는 아직 대조하지 않았다.
TEST_DIRS = [ROOT / "quvi-data/src/test",
             ROOT / "quvi-agent/src/test/java/com/daquv/quviagent/parity"]

PREFIX_LINE = re.compile(r"^> ID prefix: ([A-Z]{1,5})\s*$", re.M)
CARD = re.compile(r"^#### ([A-Z]{1,5}-[A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?) · ")
HEADING = re.compile(r"^#{1,4} ")
OPEN = "<!-- generated: spec-links — do not edit -->"
CLOSE = "<!-- /generated -->"
LINE = re.compile(r"^- \*\*(Code|Tests)\*\*: (.*)$")
TAG = re.compile(r"^\s*\*\s*Rule:\s*(.+?)\s*$", re.M)
ID = re.compile(r"[A-Z]{1,5}-[A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?\b")


def converted_specs() -> list[Path]:
    return [p for p in sorted(SPEC_DIR.glob("*.md"))
            if PREFIX_LINE.search(p.read_text(encoding="utf-8"))]


@lru_cache(maxsize=None)
def main_java() -> dict[str, tuple[Path, ...]]:
    """class 이름 → 그 이름의 file 들. symbol 마다 트리를 다시 훑지 않게 한 번에 읽는다."""
    out: dict[str, tuple[Path, ...]] = {}
    for d in MAIN_DIRS:
        if d.exists():
            for f in d.rglob("*.java"):
                out[f.stem] = out.get(f.stem, ()) + (f,)
    return out


def java_files(name: str) -> tuple[Path, ...]:
    return main_java().get(name, ())


def symbol_exists(sym: str) -> bool:
    # 루트 file(`docker-compose.yml`)은 `/` 가 없어 Java symbol 로 읽히면 안 된다
    if "/" in sym or (ROOT / sym).is_file():
        return (ROOT / sym).exists()
    cls, _, member = sym.partition("#")
    files = java_files(cls)
    if not files or not member:
        return bool(files)
    decl = re.compile(rf"[\w>\]]\s+{re.escape(member)}\s*\(|\b{re.escape(member)}\s*(=|;)")
    return any(decl.search(f.read_text(encoding="utf-8")) for f in files)


def test_tags() -> dict[str, set[str]]:
    """rule ID → 그 rule 을 tag 로 단 test class 이름들."""
    out: dict[str, set[str]] = {}
    for d in TEST_DIRS:
        if not d.exists():
            continue
        for f in d.rglob("*.java"):
            for m in TAG.finditer(f.read_text(encoding="utf-8")):
                for rid in ID.findall(m.group(1)):
                    out.setdefault(rid, set()).add(f.stem)
    return out


def fmt(items) -> str:
    items = sorted(set(items))
    return " · ".join(f"`{i}`" for i in items) if items else "none"


def parse(items: str) -> list[str]:
    return [] if items.strip() == "none" else re.findall(r"`([^`]+)`", items)


class Spec:
    """spec 한 file 의 card 와 그 block 의 자리."""

    def __init__(self, path: Path):
        self.path = path
        self.lines = path.read_text(encoding="utf-8").split("\n")

    def cards(self):
        """(id, 머리 줄 index, 끝 index — 다음 머리 전)."""
        out = []
        for i, l in enumerate(self.lines):
            m = CARD.match(l)
            if m:
                j = i + 1
                while j < len(self.lines) and not HEADING.match(self.lines[j]):
                    j += 1
                out.append((m.group(1), i, j))
        return out

    def block(self, start: int, end: int):
        """(열림 index, 닫힘 index) 목록."""
        opens = [k for k in range(start, end) if self.lines[k] == OPEN]
        return [(o, next((k for k in range(o, end) if self.lines[k] == CLOSE), None)) for o in opens]

    def read(self, o: int, c: int) -> dict[str, list[str]]:
        got = {}
        for l in self.lines[o + 1:c]:
            m = LINE.match(l)
            if m:
                got[m.group(1)] = parse(m.group(2))
        return got

    def write(self, rid: str, code: list[str] | None, tests: list[str]):
        for cid, s, e in self.cards():
            if cid != rid:
                continue
            blocks = self.block(s, e)
            old = self.read(*blocks[0]) if blocks and blocks[0][1] else {}
            body = [OPEN,
                    f"- **Code**: {fmt(code if code is not None else old.get('Code', []))}",
                    f"- **Tests**: {fmt(tests)}",
                    CLOSE]
            if blocks and blocks[0][1] is not None:
                o, c = blocks[0]
                self.lines[o:c + 1] = body
            else:
                at = e
                while at > s + 1 and self.lines[at - 1] == "":
                    at -= 1
                self.lines[at:at] = [""] + body
            return
        raise SystemExit(f"✗ {rid}: 그런 card 가 없다")

    def save(self):
        self.path.write_text("\n".join(self.lines), encoding="utf-8")


def all_ids() -> dict[str, Spec]:
    out = {}
    for p in converted_specs():
        spec = Spec(p)
        for rid, _, _ in spec.cards():
            out[rid] = spec
    return out


def check() -> int:
    errs = []
    tags = test_tags()
    ids = all_ids()
    known_prefixes = {rid.split("-")[0] for rid in ids}
    for rid, classes in sorted(tags.items()):
        if rid.split("-")[0] in known_prefixes and rid not in ids:
            errs.append(f"test {', '.join(sorted(classes))}: tag `{rid}` 인 rule 이 없다")
    n = 0
    for p in converted_specs():
        spec = Spec(p)
        for rid, s, e in spec.cards():
            n += 1
            blocks = spec.block(s, e)
            if len(blocks) != 1 or blocks[0][1] is None:
                errs.append(f"{p.name} {rid}: 생성 block 이 정확히 하나가 아니다 — `sync` 를 돌린다")
                continue
            got = spec.read(*blocks[0])
            for sym in got.get("Code", []):
                if not symbol_exists(sym):
                    errs.append(f"{p.name} {rid}: Code `{sym}` 가 없다 — `code {rid} ...` 로 다시 넣는다")
            if got.get("Tests", None) != sorted(tags.get(rid, set())):
                errs.append(f"{p.name} {rid}: Tests 줄이 test tag 와 다르다 — `sync` 를 돌린다")
            if "Code" not in got:
                errs.append(f"{p.name} {rid}: Code 줄이 없다")
    for e in errs:
        print(f"✗ {e}")
    if not errs:
        print(f"✓ rule card {n}개 — link 불일치 0")
    return 1 if errs else 0


def sync() -> int:
    tags = test_tags()
    for p in converted_specs():
        spec = Spec(p)
        for rid, _, _ in spec.cards():
            spec.write(rid, None, sorted(tags.get(rid, set())))
        spec.save()
    return check()


def code(rid: str, syms: list[str]) -> int:
    missing = [s for s in syms if not symbol_exists(s)]
    if missing:
        print("✗ 없는 symbol: " + ", ".join(missing))
        return 1
    spec = all_ids().get(rid)
    if spec is None:
        print(f"✗ {rid}: 그런 card 가 없다")
        return 1
    spec.write(rid, syms, sorted(test_tags().get(rid, set())))
    spec.save()
    print(f"✓ {rid}: Code {len(syms)}개")
    return 0


def uncovered(listing: bool) -> int:
    named = set()
    for p in converted_specs():
        spec = Spec(p)
        for _, s, e in spec.cards():
            for o, c in spec.block(s, e):
                if c is not None:
                    named.update(sym.partition("#")[0] for sym in spec.read(o, c).get("Code", []) if "/" not in sym)
    for d in MAIN_DIRS:
        if not d.exists():
            continue
        classes = {f.stem: f for f in d.rglob("*.java") if f.stem != "package-info"}
        left = sorted(set(classes) - named)
        share = len(left) / len(classes) if classes else 0
        print(f"{d.relative_to(ROOT)}: card 가 부르지 않는 class {len(left)}/{len(classes)} ({share:.0%})")
        if listing:
            for name in sorted(left, key=lambda n: (str(classes[n].parent.relative_to(d)), n)):
                print(f"  {classes[name].parent.relative_to(d)}/{name}")
    return 0


def main(argv: list[str]) -> int:
    cmd = argv[1] if len(argv) > 1 else "check"
    if cmd == "check":
        return check()
    if cmd == "sync":
        return sync()
    if cmd == "uncovered":
        return uncovered("--list" in argv[2:])
    if cmd == "code" and len(argv) >= 3:
        return code(argv[2], argv[3:])
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
