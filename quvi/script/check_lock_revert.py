#!/usr/bin/env python3
"""PR 이 새로 단 `Rule:` tag 의 test 가 그 PR 의 fix 를 되돌린 code 에서 실패하는지 본다 — PR check 의 경고 단계.

fix 와 그 rule 을 잠그는 test 가 한 PR 에 들어오면, fix 없이도 통과하는 test 는 아무것도 잠그지 않는다.
`spec_links.py check` 는 tag 의 실재만 보므로 그런 test 도 card 의 Tests 줄에 그대로 오른다.

    python3 script/check_lock_revert.py plan <module>              # 검사할 test class (쉼표로), 없으면 빈 줄
    python3 script/check_lock_revert.py revert <module>            # <module> 의 src/main 과 대상 밖 test 를 base 로 되돌린다
    python3 script/check_lock_revert.py judge <report dir> <tests> # surefire report 로 판정, 경고만 낸다

base 는 `HEAD^1` 이다 — pull_request 의 checkout 은 merge commit 이라 첫 parent 가 base 의 끝이다(fetch-depth 2).

대상: 그 module 의 `src/test` 에서 `Rule:` 줄이 더해진 test class 중, 같은 PR 이 그 module 의 `src/main` 도 바꾼 것.
`src/main` 을 안 바꾼 PR(이미 있는 rule 을 나중에 잠그는 test)은 되돌릴 fix 가 없어 보지 않는다.

판정: 실패 = 잠근다 · 통과 = 경고 · report 없음 = 판정 불가(되돌린 code 에서 test 가 컴파일되지 않았거나, `@Tag` 로
`mvn test` 에서 빠지는 test). 실패시키지 않는다 — 경고가 맞는지 지켜본 뒤 gate 로 올린다.
fix 가 새 API 를 더하고 test 가 그것을 부르면 컴파일부터 안 되어 판정 불가다 — 대상 여럿 중 하나만 그래도 모두 그렇다.

⚠️ 이미 있던 test 에 tag 만 단 PR 이 다른 곳의 `src/main` 을 바꾸면, 옛 code 도 잠그던 test 라 통과 경고가 난다.
"""
from __future__ import annotations

import os
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from spec_links import ROOT, TAG

BASE = "HEAD^1"


def git(*args: str) -> str:
    return subprocess.run(["git", *args], cwd=ROOT, check=True, capture_output=True, text=True).stdout


def tagged_tests(module: str) -> list[str]:
    out, path = set(), None
    for line in git("diff", "-U0", "--no-renames", BASE, "HEAD", "--", f"{module}/src/test").splitlines():
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else None
        elif path and path.endswith(".java") and line.startswith("+") and TAG.match(line[1:]):
            out.add(Path(path).stem)
    return sorted(out)


def plan(module: str) -> int:
    main_changed = git("diff", "--name-only", BASE, "HEAD", "--", f"{module}/src/main").strip()
    print(",".join(tagged_tests(module)) if main_changed else "")
    return 0


def revert(module: str) -> int:
    # 다른 test 도 되돌린다 — test-compile 은 test tree 전체를 옛 code 에 맞춰 컴파일하므로, 이 PR 에 맞춘 test 하나가
    # 대상 test 의 판정을 막는다. resource 는 두는데, 새 test 가 이 PR 에서 더한 fixture 를 읽을 수 있어서다.
    keep = set(tagged_tests(module))
    changed = git("diff", "--name-status", "--no-renames", BASE, "HEAD", "--",
                  f"{module}/src/main", f"{module}/src/test/java").splitlines()
    for line in changed:
        status, path = line.split("\t", 1)
        if path.startswith(f"{module}/src/test/") and Path(path).stem in keep:
            continue
        if status == "A":
            (ROOT / path).unlink()
        else:
            git("checkout", BASE, "--", path)
    print(f"{module}: src/main 과 대상 밖 test → {git('rev-parse', '--short', BASE).strip()}")
    return 0


def judge(report_dir: str, tests: str) -> int:
    reports = {}
    for f in Path(report_dir).glob("TEST-*.xml"):
        root = ET.parse(f).getroot()
        bad = int(root.get("failures", "0") or 0) + int(root.get("errors", "0") or 0)
        # @Nested class 는 `Outer$Inner` 로 따로 report 된다 — 바깥 class 로 합친다
        name = root.get("name", "").rsplit(".", 1)[-1].split("$")[0]
        ran, was = reports.get(name, (0, 0))
        reports[name] = (ran + int(root.get("tests", "0") or 0), was + bad)
    rows = []
    for name in [t for t in tests.split(",") if t]:
        ran, bad = reports.get(name, (0, 0))
        if not reports:
            verdict = "판정 불가 — 되돌린 code 에서 test 가 컴파일되지 않았다(대개 test 가 fix 의 새 API 를 부른다)"
        elif not ran:
            verdict = "판정 불가 — 돌지 않았다(`@Tag` 로 `mvn test` 밖의 test)"
        elif bad:
            verdict = f"잠근다 — fix 를 되돌리면 {bad}/{ran}건 실패"
        else:
            verdict = f"fix 를 되돌려도 {ran}건 모두 통과 — 이 test 는 rule 을 잠그지 않는다"
            print(f"::warning title=Lock check::{name}: {verdict}")
        rows.append(f"| `{name}` | {verdict} |")
    text = "### Lock check — fix 를 되돌린 code 에서 새 `Rule:` test\n\n| test | 판정 |\n|---|---|\n" + "\n".join(rows) + "\n"
    print(text)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as fh:
            fh.write(text)
    return 0


def main(argv: list[str]) -> int:
    cmd, args = (argv[1], argv[2:]) if len(argv) > 1 else ("", [])
    if cmd == "plan" and len(args) == 1:
        return plan(args[0])
    if cmd == "revert" and len(args) == 1:
        return revert(args[0])
    if cmd == "judge" and len(args) == 2:
        return judge(*args)
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
