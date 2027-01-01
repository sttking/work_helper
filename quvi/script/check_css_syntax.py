#!/usr/bin/env python3
"""손으로 쓴 CSS 의 중괄호·괄호·문자열·주석이 짝이 맞는지, 규칙 밖에 선언이 남지 않았는지 본다.

    python3 script/check_css_syntax.py        # 대조 (걸린 곳 있으면 exit 1)

브라우저는 틀린 CSS 에서 멈추지 않는다 — 짝 없는 `}` 는 바로 다음 규칙을 버리고, 닫지 않은 `{` 는 그 뒤의 규칙을 전부 제 안으로
삼킨다. 화면 번들의 빌드(vite)는 이것을 경고로만 찍고 성공하며, `apps/` 의 CSS 는 빌드 없이 그대로 나간다.

⚠️ 속성 이름과 값은 보지 않는다. 닫지 않은 `{` 뒤에 남는 `}` 가 있어 수가 맞으면 중첩 규칙과 구분되지 않아 놓친다.
⚠️ "0건" 을 작동 증거로 믿지 말 것 — 규칙을 손댔으면 아무 CSS 의 `}` 를 하나 지워 짚히는지 보고 원복한다.
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

# 남이 만든 파일 — 받은 그대로 둔다. src/vendor 의 나머지(flatpickr-theme.css)는 우리가 고친 것이라 본다.
SKIPPED = re.compile(r"\.min\.css$|/shared-js/vendor/|(?:^|/)node_modules/")

# 앞에서부터 먼저 맞는 것을 읽는다. 따옴표 없는 url(...) 은 그 안의 `;`·`/*`·`//` 가 글자라 통째로 넘긴다.
TOKEN = re.compile(
    r"""(?P<comment>/\*.*?\*/)
      | (?P<open_comment>/\*)
      | (?P<string>"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*')
      | (?P<open_string>["'])
      | (?P<url>(?<![\w-])url\(\s*(?:[^\s"'()\\]|\\.)*\s*\))
      | (?P<escape>\\.)
      | (?P<mark>[{}()\[\];])
      | (?P<text>[^\s])""",
    re.DOTALL | re.VERBOSE | re.IGNORECASE,
)
CLOSES = {"}": "{", ")": "(", "]": "["}


def problems(css: str) -> list[tuple[int, str]]:
    """(줄 번호, 무엇이 틀렸나)"""
    found: list[tuple[int, str]] = []
    opened: list[tuple[str, int]] = []   # 아직 닫히지 않은 괄호와 그 자리
    head: int | None = None              # 규칙 밖에서 지금 읽는 문장의 첫 글자

    def say(at: int, what: str) -> None:
        found.append((css.count("\n", 0, at) + 1, what))

    for m in TOKEN.finditer(css):
        kind, text, at = m.lastgroup, m.group(), m.start()
        if kind == "comment":
            continue
        if kind == "open_comment":
            say(at, "닫지 않은 주석 `/*`")
            break
        if kind == "open_string":
            say(at, f"그 줄에서 닫지 않은 문자열 {text}")
        if head is None and not opened and text not in ("}", ";"):
            head = at
        if kind != "mark":
            continue
        if text in "{([":
            opened.append((text, at))
        elif text == ";":
            if not opened:
                if head is None or css[head] != "@":
                    say(at if head is None else head, "규칙 밖에 남은 선언이나 `;` — 바로 다음 규칙이 버려진다")
                head = None
        else:
            # `}` 는 그 안에서 열린 ( [ 를 넘어 제 `{` 를 닫는다.
            while text == "}" and opened and opened[-1][0] != "{":
                mark, where = opened.pop()
                say(where, f"닫지 않은 `{mark}`")
            if opened and opened[-1][0] == CLOSES[text]:
                opened.pop()
            else:
                say(at, f"짝 없는 `{text}`" + (" — 바로 다음 규칙이 버려진다" if text == "}" else ""))
            if text == "}" and not opened:
                head = None
    for mark, where in opened:
        say(where, f"닫지 않은 `{mark}`" + (" — 그 뒤의 규칙이 이 안으로 들어간다" if mark == "{" else ""))
    return sorted(found)


def tracked() -> list[str]:
    out = subprocess.run(["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "*.css"],
                         cwd=ROOT, capture_output=True, check=True).stdout
    return [p for p in out.decode("utf-8").split("\0") if p and not SKIPPED.search(p) and (ROOT / p).is_file()]


def main() -> int:
    files = tracked()
    if not files:
        print("[ERROR] 볼 CSS 가 없다 — repo 체크아웃에서 돌려야 한다")
        return 2
    hits = [f"{path}:{no}: {what}" for path in files
            for no, what in problems((ROOT / path).read_text(encoding="utf-8"))]
    if hits:
        print("CSS 문법이 깨진 곳 — 브라우저가 이 뒤의 규칙을 조용히 버린다:")
        for hit in hits:
            print(f"  {hit}")
        return 1
    print(f"✓ CSS {len(files)}개 모두 괄호·문자열·주석의 짝이 맞음")
    return 0


if __name__ == "__main__":
    sys.exit(main())
