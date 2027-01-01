#!/usr/bin/env python3
"""quvi Java 소스의 문자열 리터럴에 MS949 로 인코딩되지 않는 문자가 있는지 대조한다.

코드에 박힌 문구 중 일부는 예외 message·평가 detail 등으로 DB 에 그대로 저장된다. MS949 로 만든
DB(Oracle 등)에 그 문구가 들어가면 표에 없는 문자(`—` 등)가 `?` 로 깨진다. 컴파일러도 테스트도
이것을 보지 않으므로 여기서 센다.

    python3 script/check_ms949.py        # 대조 (위반 있으면 exit 1)
    python3 script/check_ms949.py -q     # 위반 줄은 빼고 집계만

⚠️ <b>문자열·문자 리터럴만 본다.</b> 주석·javadoc 은 class file 에 안 남으므로 세지 않는다.
LLM 이 만든 문구도 여기서 못 본다 — 생성 단계에서 막지 않기로 했다(성능 영향).

⚠️ <b>판정은 Python `cp949` codec 이다.</b> MS949 와 같은 표로 취급한다. `\\uXXXX` escape 는
풀어서 본다 — 소스에 escape 로 적어도 runtime 문자열은 같다.

⚠️ <b>log 호출의 리터럴도 위반으로 센다.</b> 로그는 DB 에 안 가지만 따로 집계해 보여 준다.
log 판정은 리터럴이 아직 닫히지 않은 `log.<level>(` 안에 있는지로 본다 — 그 밖의 logger 이름은 못 본다.

⚠️ <b>quvi 한 모듈의 property 라 unit test 자리도 되지만, 지금은 보고용 스크립트다.</b> 이미 남은
위반이 있어 test 로 두면 첫날부터 빌드가 깨진다. 0 이 되거나 기준선을 두기 전에는 CI 에 붙이지 않는다.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "quvi-data/src/main/java"

LOG_CALL_RE = re.compile(r"\blog\.(?:trace|debug|info|warn|error)\s*\(")
STRING_OR_COMMENT_RE = re.compile(r'"(?:[^"\\\n]|\\.)*"|//[^\n]*|/\*.*?\*/', re.S)
# Java 처럼 `\u` 앞의 `\` 가 짝수 개일 때만 escape 다 — 소스의 `"\\u200B"` 는 runtime 에 글자 6개다.
UNICODE_ESCAPE_RE = re.compile(r"(?<!\\)((?:\\\\)*)\\u+([0-9a-fA-F]{4})")


def literals(src: str):
    """(시작 offset, 리터럴 본문, 문장 시작 offset) 를 차례로 낸다. 주석은 건너뛴다."""
    i, n, stmt_start = 0, len(src), 0
    while i < n:
        c = src[i]
        if src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
        elif src.startswith('"""', i):
            j = i + 3
            while j < n and not src.startswith('"""', j):
                j += 2 if src[j] == "\\" else 1
            yield i, src[i + 3:j], stmt_start
            i = j + 3
        elif c in "\"'":
            j = i + 1
            while j < n and src[j] != c and src[j] != "\n":
                j += 2 if src[j] == "\\" else 1
            yield i, src[i + 1:j], stmt_start
            i = j + 1
        else:
            if c in ";{}":
                stmt_start = i + 1
            i += 1


def in_log_call(prefix: str) -> bool:
    """리터럴 앞의 같은 문장 조각에 아직 닫히지 않은 `log.<level>(` 이 있는가.

    문장 머리만 보지 않는 것은 `forEach(x -> log.warn(...))` 같은 lambda 안의 log 때문이다.
    """
    prefix = STRING_OR_COMMENT_RE.sub("", prefix)
    calls = list(LOG_CALL_RE.finditer(prefix))
    if not calls:
        return False
    rest = prefix[calls[-1].end():]
    return rest.count("(") >= rest.count(")")


def bad_chars(text: str) -> list[str]:
    text = UNICODE_ESCAPE_RE.sub(lambda m: m.group(1) + chr(int(m.group(2), 16)), text)
    # `\uD83D\uDE00` 처럼 둘로 적힌 surrogate pair 를 한 글자로 합친다. 짝 없는 반쪽은 남겨 위반으로 센다.
    text = text.encode("utf-16", "surrogatepass").decode("utf-16", "surrogatepass")
    out = []
    for ch in text:
        try:
            ch.encode("cp949")
        except UnicodeEncodeError:
            out.append(ch)
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("-q", "--quiet", action="store_true", help="위반 줄은 빼고 집계만")
    args = ap.parse_args()
    # 짝 없는 surrogate 를 출력하다 죽지 않게 한다.
    sys.stdout.reconfigure(errors="backslashreplace")

    # (file, line) → (log 여부, 문제 문자들). 한 줄에 리터럴이 여럿이어도 한 줄로 센다.
    hits: dict[tuple[str, int], tuple[bool, set[str]]] = {}
    char_count: dict[str, int] = {}
    for path in sorted(SRC.rglob("*.java")):
        src = path.read_text("utf-8")
        rel = str(path.relative_to(ROOT))
        lines = src.splitlines()
        for start, body, stmt_start in literals(src):
            bad = bad_chars(body)
            if not bad:
                continue
            is_log = in_log_call(src[stmt_start:start])
            line = src.count("\n", 0, start) + 1
            prev_log, prev_chars = hits.get((rel, line), (False, set()))
            hits[(rel, line)] = (prev_log or is_log, prev_chars | set(bad))
            for ch in bad:
                char_count[ch] = char_count.get(ch, 0) + 1

    if not hits:
        print("✅ quvi Java 문자열 리터럴에 MS949 에 없는 문자 없음")
        return 0

    if not args.quiet:
        for (rel, line), (is_log, chars) in sorted(hits.items()):
            codes = " ".join(f"U+{ord(c):04X}({c})" for c in sorted(chars))
            tag = " [log]" if is_log else ""
            print(f"  {rel}:{line}{tag}  {codes}")
        print()

    log_lines = sum(1 for is_log, _ in hits.values() if is_log)
    files = len({rel for rel, _ in hits})
    print(f"❌ MS949 에 없는 문자가 든 문자열 리터럴 — {len(hits)}줄 ({files}개 file)")
    print(f"   그중 log 호출 {log_lines}줄 · 그 밖 {len(hits) - log_lines}줄")
    print("   문자별: " + ", ".join(
        f"U+{ord(c):04X}({c}) {k}개" for c, k in sorted(char_count.items(), key=lambda x: -x[1])))
    return 1


if __name__ == "__main__":
    sys.exit(main())
