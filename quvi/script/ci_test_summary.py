#!/usr/bin/env python3
"""surefire 리포트(`TEST-*.xml`)를 읽어 CI 로그와 job summary 에 요약을 싣고, 실패가 있으면 exit 1.

    python3 script/ci_test_summary.py <리포트 디렉터리> [--title quvi] [--top 20]

Dockerfile 의 test 스테이지는 `-Dmaven.test.failure.ignore=true` 로 돌아 테스트가 깨져도 스테이지는
성공하고 리포트가 남는다 — 이 스크립트가 그 리포트로 pass/fail 을 판정하는 자리다.
리포트가 한 건도 없으면 실패다("0건" 을 통과로 읽지 않는다).

실패가 있으면 그 내용(스택까지)을 로그에 싣고, 실패한 클래스의 리포트만 `<리포트 디렉터리>/failed/` 에 모은다 — CI 는 그것만
올린다. 리포트 전체는 한 번에 2~20 MB 라, 실패가 잦은 달에는 저장 공간 한도를 다 써서 그달 남은 날의 업로드가 모두 막혔다(2026-12).
"""
from __future__ import annotations

import argparse
import os
import shutil
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def read_suites(report_dir: Path) -> list[dict]:
    suites = []
    for path in sorted(report_dir.glob("TEST-*.xml")):
        root = ET.parse(path).getroot()
        failed = []
        for case in root.iter("testcase"):
            bad = case.find("failure")
            if bad is None:
                bad = case.find("error")
            if bad is not None:
                first = (bad.get("message") or bad.text or "").strip().splitlines()
                failed.append((case.get("name", "?"), first[0][:300] if first else "", (bad.text or bad.get("message") or "").strip()))
        suites.append({
            "name": root.get("name", path.stem),
            "path": path,
            "time": float(root.get("time", "0") or 0),
            "tests": int(root.get("tests", "0") or 0),
            "skipped": int(root.get("skipped", "0") or 0),
            "failed": failed,
        })
    return suites


def keep_failed(report_dir: Path, suites: list[dict]) -> None:
    """실패한 클래스의 파일(`TEST-<class>.xml`, `<class>.txt`, `<class>-output.txt`)만 `failed/` 에 복사한다."""
    out = report_dir / "failed"
    for s in suites:
        if not s["failed"]:
            continue
        out.mkdir(exist_ok=True)
        cls = s["path"].stem[len("TEST-"):]
        for f in (s["path"], report_dir / f"{cls}.txt", report_dir / f"{cls}-output.txt"):
            if f.is_file():
                shutil.copy2(f, out / f.name)


def details(suites: list[dict], most: int = 20, lines: int = 60) -> list[str]:
    """실패마다 접힌 묶음 하나. 줄 앞의 `| ` 는 시험이 찍은 `::` 로 시작하는 줄을 CI 가 명령으로 읽지 않게 한다."""
    out = []
    for cls, name, text in [(s["name"], n, t) for s in suites for n, _, t in s["failed"]][:most]:
        body = text.splitlines()
        out.append(f"::group::{cls}.{name}")
        out += [f"| {x[:2000]}" for x in body[:lines]]
        if len(body) > lines:
            out.append(f"| ... {len(body) - lines} more lines")
        out.append("::endgroup::")
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("report_dir", type=Path)
    ap.add_argument("--title", default="unit tests")
    ap.add_argument("--top", type=int, default=20)
    args = ap.parse_args()

    suites = read_suites(args.report_dir)
    tests = sum(s["tests"] for s in suites)
    skipped = sum(s["skipped"] for s in suites)
    failures = [(s["name"], n, m) for s in suites for n, m, _ in s["failed"]]
    # 병렬 실행이라 클래스 시간의 합은 벽시계보다 크다 — 느린 클래스를 고르는 순서로만 쓴다.
    slow = sorted(suites, key=lambda s: s["time"], reverse=True)[: args.top]

    lines = [f"### {args.title}: {len(suites)} classes, {tests} tests, {len(failures)} failed, {skipped} skipped", ""]
    if not suites:
        lines.append("surefire 리포트가 없다 — 테스트가 돌지 않았다.")
    if failures:
        lines += ["| class | test | message |", "|---|---|---|"]
        for c, n, m in failures[:50]:
            lines.append("| %s | %s | %s |" % (c, n, m.replace("|", "/")))
        lines.append("")
    lines += [f"all classes together {sum(s['time'] for s in suites):.0f} s; slowest {len(slow)} (per-class seconds; run in parallel)", "",
              "| seconds | class | tests |", "|---:|---|---:|"]
    lines += [f"| {s['time']:.1f} | {s['name']} | {s['tests']} |" for s in slow]
    text = "\n".join(lines)

    print(text)
    if failures:
        print("\n".join(details(suites)))
        keep_failed(args.report_dir, suites)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(text + "\n\n")
    for c, n, m in failures[:10]:
        print(f"::error title=unit test failed::{c}.{n} {m}")
    if not suites:
        print(f"::error::{args.title}: surefire 리포트가 없다")
    return 1 if failures or not suites else 0


if __name__ == "__main__":
    sys.exit(main())
