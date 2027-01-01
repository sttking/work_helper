#!/usr/bin/env python3
"""저장소의 글·파일 이름에 고객사명이 없는지 `script/customer_terms.txt` 와 대조한다.

빌드 하나가 모든 고객사에 나가므로 한 고객사의 이름은 다른 고객사에게 보이고, 주석·테스트·문서에
남은 이름은 다음 글의 본보기가 된다(#3448). 그래서 jar 에 실리는 곳만이 아니라 추적되는 파일 전부를 본다.

    python3 script/check_customer_terms.py        # 대조 (걸린 줄 있으면 exit 1)
    python3 script/check_customer_terms.py -v     # 읽어낸 금지어와 본 파일 수도 출력

⚠️ <b>목록 파일이 저장소에 있어도 되는 조건은 "jar·이미지 tar 에 안 실린다" 하나다.</b> 두 Dockerfile 은
`script/` 를 통째로 COPY 하지 않는다. 그 COPY 를 넓히면 이 목록이 고객사 목록째로 배포물에 실린다.

⚠️ <b>어휘로 잡히는 것만 잡는다.</b> 고객 스키마(테이블·컬럼명)나 고객사를 드러내는 사례는 목록에 없으므로
못 본다 — 그건 야간 리뷰의 몫이다.

⚠️ <b>"0건" 을 작동 증거로 믿지 말 것.</b> 순회·대조를 손댔으면 아무 파일에 금지어 하나를 심어 짚히는지 보고 되돌린다.
"""
from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TERMS = ROOT / "script/customer_terms.txt"

ALLOW_PREFIX = "allow:"


def load_list() -> tuple[list[str], set[str]]:
    """목록 파일의 금지어와 예외 경로. 예외 경로를 검사기 안에 두면 그 경로에 든 고객사명에 검사기 자신이 걸린다."""
    terms, allowed = [], {TERMS.relative_to(ROOT).as_posix()}
    for line in TERMS.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith(ALLOW_PREFIX):
            allowed.add(line[len(ALLOW_PREFIX):].strip())
        else:
            terms.append(line.casefold())
    return terms, allowed


def tracked_files() -> list[str]:
    out = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, capture_output=True, check=True).stdout
    return [p for p in out.decode("utf-8").split("\0") if p]


def scan(terms: list[str], allowed: set[str], files: list[str]) -> list[str]:
    hits = []
    for rel in files:
        if rel in allowed:
            continue
        for term in terms:
            if term in rel.casefold():
                hits.append(f"{rel}: 파일 이름에 '{term}'")
        path = ROOT / rel
        if not path.is_file():
            continue
        data = path.read_bytes()
        if b"\0" in data[:8192]:
            continue
        text = data.decode("utf-8", errors="replace")
        for no, line in enumerate(text.splitlines(), 1):
            folded = line.casefold()
            for term in terms:
                if term in folded:
                    hits.append(f"{rel}:{no}: '{term}'")
    return hits


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("-v", "--verbose", action="store_true")
    args = parser.parse_args()

    terms, allowed = load_list()
    files = tracked_files()
    if args.verbose:
        print(f"금지어 {len(terms)}개: {', '.join(terms)}")
        print(f"추적 파일 {len(files)}개 (예외 {len(allowed)}개)")
    hits = scan(terms, allowed, files)
    if hits:
        print("고객사명이 저장소에 적혀 있다 — 중립적인 값으로 바꾸고, 사례는 이슈 번호로 가리킨다:")
        for hit in hits:
            print(f"  {hit}")
        return 1
    print(f"OK — 추적 파일 {len(files)}개에서 고객사명 0건")
    return 0


if __name__ == "__main__":
    sys.exit(main())
