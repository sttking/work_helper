#!/usr/bin/env python3
"""`docs/spec/` 의 정의 이름이 두 번째 이름을 달고 있는지 대조한다.

`docs/spec/AGENTS.md` Hard rule 2 가 금지하는 모양 하나를 기계로 본다 —
`- **행위자(actor)**:` 처럼 이름 옆 괄호에 다른 이름을 다는 것. 그 규칙의 판정은
<b>괄호 안의 말을 본문에서 쓸 것인가</b> 이고, 여기서는 그 뒷부분만 센다:
그 file 어디에서도 안 쓰이면 이름이 아니라 뜻풀이이므로 본문으로 내려야 한다.

    python3 script/check_spec_alias.py      # 대조 (위반 있으면 exit 1)

⚠️ <b>쓰이는 괄호는 여기서 안 짚힌다.</b> 본문이 괄호 쪽 이름으로도 도는 경우(이름이 둘인
진짜 위반)는 사람이 판정한다 — 둘 중 무엇이 이기는지는 세어서 나오지 않는다.

⚠️ <b>괄호가 전부 이름인 것은 아니다.</b> `(invariant)` · `(I23)` · `(gold test 0건)` 은
한정이지 이름이 아니다. 그래서 <b>영문자와 공백·하이픈·점으로만 된 괄호</b>만 본다.
넓히면 곧바로 오탐이 난다.

⚠️ <b>이 검사는 모듈 안에 못 산다.</b> 대상이 `docs/spec/` 의 글이라 어느 모듈도 보지
못한다 — `check_glossary.py` 와 같은 이유로 repo 층의 property 다.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SPEC_DIR = ROOT / "docs/spec"

# `- **이름(별명)**:` / `- **이름 (별명)**:` — 정의 bullet 의 이름 부분만.
DEF = re.compile(r"^\s*-\s*\*\*([^*]+?)\s*\(([^*()]+?)\)\*\*\s*[:—]", re.M)
# 괄호 안이 이름 꼴인가 — 영문 낱말들. 숫자·한글이 섞이면 한정이다.
NAME_LIKE = re.compile(r"^[A-Za-z][A-Za-z .\-]*$")
# invariant·Open question 의 제목은 이름이 아니다 — `- **I4(filler gate)**:` 는 그 invariant 를
# 뭐라 부를지이지 `filler gate` 라는 어휘를 등록하는 것이 아니다.
TITLE = re.compile(r"^(I\d|Q-\d)")

# 괄호 안이 이름이 아닌 자리 — 뗄 것이 아니라 그대로 두는 것들. 늘리는 것이 아니라 줄이는 것이다.
KEEP = {
    "LUW",     # IBM 이 붙인 Db2 판 이름이지 우리가 지은 별명이 아니다
    "capped",  # 그 enum 값에 걸린 한정(상한이 있다)이지 두 번째 이름이 아니다
}


def main() -> int:
    hits: list[str] = []
    for path in sorted(SPEC_DIR.glob("*.md")):
        text = path.read_text()
        for m in DEF.finditer(text):
            name, alias = m.group(1).strip(), m.group(2).strip()
            if alias in KEEP or TITLE.match(name) or not NAME_LIKE.match(alias):
                continue
            # 정의 줄 자신을 뺀 나머지에서 그 말을 찾는다.
            rest = text.replace(m.group(0), "")
            if re.search(r"(?<![A-Za-z])" + re.escape(alias) + r"(?![A-Za-z])", rest):
                continue  # 본문이 쓴다 — 이름이 둘인지는 사람이 판정한다
            line = text[: m.start()].count("\n") + 1
            hits.append(f"  {path.relative_to(ROOT)}:{line}  **{name}({alias})** — {alias!r} 이 이 file 에 없다")

    if hits:
        print("❌ 정의 이름에 달린 두 번째 이름 — 괄호 안이 본문에 안 쓰인다 (AGENTS.md Hard rule 2)")
        print("\n".join(hits))
        print("\n괄호를 떼고, 뜻이 필요하면 정의 본문에 쓴다.")
        return 1
    print("✅ 정의 이름에 쓰이지 않는 두 번째 이름 없음")
    return 0


if __name__ == "__main__":
    sys.exit(main())
