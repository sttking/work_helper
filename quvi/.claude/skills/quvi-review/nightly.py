#!/usr/bin/env python3
"""야간 비대화형 코드 리뷰 — 사람 없이 돌고, 찾은 것을 이슈에 쓰고, finding 하나마다 수정 PR 을 연다 (병합은 사람이).

    nightly.py start [--dry-run]           새 실행 — 이슈를 열고 첫 단계의 일(jobs)을 낸다
    nightly.py jobs                        지금 단계에서 아직 결과가 없는 일
    nightly.py next                        맡긴 일의 결과를 거두고 다음 단계로 — `done` 이 나올 때까지
    nightly.py run  [--concurrency 4]      cron·CI: 같은 단계를 claude -p 로 끝까지
    nightly.py plan [--since SHA]          무엇을 볼지만 계산해 보여 준다 (쓰기 없음)
    nightly.py ledger                      장부 요약 — 규칙 카드·파일이 검증된 현황

하룻밤 일의 양은 그날의 변경에 비례한다. intent 는 바뀐 코드·spec 에 걸린 규칙 카드(와 아직 검증되지 않은 카드)를 12장씩,
area 는 그날 파일이 바뀐 제품 영역마다 agent 하나가 큰 목표 하나로 그 영역을 본다(review.AREAS, prompts/area.md) — 축별
체크리스트로 바뀐 파일만 보던 hygiene 는 구조·이름·옮겨 간 결함을 놓쳤다(#2933). 바뀐 영역이 없는 밤에도 가장 오래 안 본 영역
하나를 돌려 꼬리까지 닿게 하고, 패키지 트리 전체를 보는 structure 는 주 1회 돈다.
intent 단위가 끝나면 agent 가 쓴 coverage 에서 "실제로 검증한 카드"만 장부에 올린다 — 읽지 못했다고 밝힌 것은 검증된 것으로
치지 않는다.

단계 (산출물은 <NIGHTLY_ROOT>/<날짜>-<sha8>/ 아래, 진행은 run.json):
  P0 start    origin/main 의 분리된 worktree, 인증·도구 점검, 이번 실행 이슈
  P1 recheck  열린 실행 이슈의 finding 중 가리킨 파일이 바뀐 것(또는 git 으로 가를 수 없는 것)을 재확인 agent 가 판정.
              같은 finding 의 사본은 한 번만 묻고, 같은 head 에서 이미 난 판정은 장부에서 다시 쓴다
  P2          변경 → 영향 카드(규칙 카드 Code 줄 역색인)와 바뀐 파일이 든 영역
  P3 review   단위마다 리뷰 agent → validate 단계에서 검증 agent. agent 는 파일만 쓰고 GitHub 에 쓰지 않는다
  P4          검증된 단위를 이번 실행 이슈에: 새 finding 과 다시 확인된 finding (finding 이 없는 단위는 코멘트 없음)
  P5 dedup    같은 파일·같은 규칙을 가리키는 finding 을 판정 agent 가 보고, 같은 문제면 하나만 남긴다
  P6          이전 실행 이슈에서 아직 열린 finding 을 이번 이슈로 옮기고(해결 판정은 뺀다), 이전 이슈는 "대체됨"으로 닫는다.
              이번 이슈 본문을 요약·색인으로 갈아 쓴다
  P7 fix      낡은 수정 PR(label code-review-fix, main 과 충돌·CI 실패)을 먼저 손보고 — 그 PR 의 의도가 오늘 main 에서도 뜻이
              있으면 다시 고치고, 없어졌으면 닫는다 — 그다음 finding 을 심각도 순으로(같으면 새로 나온 것 먼저) 하나씩 고쳐
              PR 을 연다. 함께 도는 수(--fix-wave, 기본은 CPU·메모리 한도로)를 채워 두고, 하나가 끝나면 그 결과를 기록하고 바로 다음 후보를 claim 해 그 자리에
              넣는다. agent 는 finding 마다 새 worktree 에서 파일만 고친다. 후보가 바닥날 때까지 돌고(건수 상한은 없다), 열린 PR 이나 도는 수정이
              고치는 파일은 고르지 않는다. CI 검사를 기다리는 수정 PR 이 많으면(--fix-checks) 줄어들 때까지 새로 내지 않는다. 더 새 실행이 이 이슈를 닫고 이어받았으면 새로 고르지 않고 마감한다
  ux          (--ui-screens·--ui-link 는 agent 가 화면을 써 보는 과제 방식 — NIGHTLY_RUN.md. 아래는 --ui-url·--ui-user·--ui-cookies 방식) validate 뒤에 공유 테스트 서버의 화면을 그 쿠키 세션으로 실제 창 크기로
              찍고 재서(ui_track.py, 10분 남짓),
              화면 묶음마다 리뷰 agent 가 사람이 겪는 불편을 판정한다. 고친 결과가 하나로 정해지는 버그는 finding 블록으로 이번
              이슈에 올라 다른 finding 처럼 이월·재확인·수정 PR 을 타고(지난밤 지적은 같은 id 로 잇는다), 답이 여럿인 의도는
              agent 가 그린 mock 두 장만 담은 PR(label ui-mock)이 되어 UI 제안 판정자의 판정으로 간다 — 제안마다
              하나이고 수의 상한은 없다. 판정을 기다리는 제안은 제목을 agent 에게 주어 같은 것을 다시 그리지 않게 한다. 스크린샷이 든 HTML 은 실행 폴더
              (ux-review.html)에만 둔다. 주소·쿠키가 없거나 세션이 거절되면 요약이 돌지 않았다고 적는다.

실행마다 새 이슈 하나가 그 시점의 전부다 — 열린 실행 이슈는 늘 마지막 것 하나다. 이월된 finding 은 마지막으로 확인한
commit(`Reviewed at`)을 지니고, 그 뒤로 가리킨 파일이 그대로면 재확인 없이 옮긴다.
"새 리뷰에 안 나왔다"는 해결의 근거가 아니다 — resolved 는 재확인 agent 가 코드를 읽고 근거를 단 것만 빼고, 나머지는 옮긴다.
사람이 다룬 finding(skip·done·spin-off·tracked)은 장부에 지문으로 남아 이전 이슈가 닫혀도 다시 올라오지 않는다.
"""

import argparse
import contextlib
import fcntl
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import threading
import time
from concurrent.futures import ALL_COMPLETED, FIRST_COMPLETED, ThreadPoolExecutor, as_completed, wait
from datetime import datetime, timedelta, timezone
from pathlib import Path

import build
import moved

SKILL_DIR = Path(__file__).resolve().parent
ORIGIN = SKILL_DIR.parents[2]
NIGHTLY_ROOT = Path(os.environ.get("NIGHTLY_ROOT", ORIGIN.parent / "nightly"))
LEDGER = NIGHTLY_ROOT / "ledger.json"
KST = timezone(timedelta(hours=9))

ALLOWED = ["Read", "Grep", "Glob", "Write(docs/code_review/**)"] + \
          [f"Bash(git {c} *)" for c in ("show", "diff", "log", "grep", "ls-files", "blame", "rev-parse", "cat-file", "rev-list", "status")] + \
          ["Bash(grep *)", "Bash(rg *)", "Bash(ls *)", "Bash(cat *)", "Bash(head *)", "Bash(tail *)", "Bash(wc *)", "Bash(find *)",
           "Bash(mkdir -p docs/code_review/*)", "Bash(python3 script/spec_links.py check)"]
# 허용 목록을 우회하는 쓰기 경로를 명시적으로 막는다 (deny 가 allow 보다 앞선다)
DENIED = ["Agent", "Task", "Edit", "NotebookEdit", "WebFetch", "WebSearch", "Bash(gh *)", "Bash(git push*)", "Bash(git commit*)",
          "Bash(git checkout*)", "Bash(git reset*)", "Bash(git config*)", "Bash(sed -i*)", "Bash(find * -delete*)", "Bash(find * -exec*)",
          "Bash(curl *)", "Bash(wget *)", "Bash(env*)", "Bash(printenv*)", "Bash(cat /proc/*)"]
# 수정·PR 손보기 agent — 자기 worktree 의 파일을 고치고 테스트를 돌린다. commit·push·gh 는 여전히 막는다 (스크립트가 한다)
FIX_ALLOWED = ["Read", "Grep", "Glob", "Edit", "Write"] + \
              [f"Bash(git {c} *)" for c in ("show", "diff", "log", "grep", "ls-files", "blame", "rev-parse", "cat-file", "rev-list",
                                            "status", "apply")] + \
              ["Bash(grep *)", "Bash(rg *)", "Bash(ls *)", "Bash(cat *)", "Bash(head *)", "Bash(tail *)", "Bash(wc *)",
               "Bash(find *)", "Bash(mkdir -p *)", "Bash(cd *)", "Bash(node --check *)",
               f"Bash(python3 {SKILL_DIR}/build.py *)",
               "Bash(python3 script/spec_links.py *)"]
FIX_DENIED = [d for d in DENIED if d != "Edit"]
SECRET_ENV = ("GH_TOKEN", "GH_ENTERPRISE_TOKEN", "GITHUB_TOKEN")
ELSEWHERE_EVERY_DAYS = 7   # 가리킨 곳은 그대로인데 같은 파일의 다른 곳이 바뀐 finding 을 다시 묻는 주기
CARD = re.compile(r"^#### ([A-Z]{1,5}-[A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?) · ")
PREFIX = re.compile(r"^> ID prefix: ([A-Z]{1,5})\s*$", re.M)
CODE_LINE = re.compile(r"^- \*\*Code\*\*: (.*)$")


def _env():
    f = os.environ.get("CODE_REVIEW_TOKEN_FILE")
    if f and Path(f).exists() and Path(f).read_text().strip():
        return {**os.environ, os.environ.get("CODE_REVIEW_TOKEN_VAR", "GH_ENTERPRISE_TOKEN"): Path(f).read_text().strip()}
    return None


def sh(*args, cwd=None, check=True):
    r = subprocess.run(args, cwd=cwd, capture_output=True, text=True, env=_env())
    if check and r.returncode != 0:
        raise SystemExit(f"{' '.join(args[:4])} failed: {r.stderr.strip()[:300]}")
    return r.stdout.strip()


def log(msg):
    print(f"[{datetime.now(KST):%H:%M:%S}] {msg}", flush=True)


def now_iso():
    return datetime.now(KST).isoformat(timespec="seconds")


# ---------------------------------------------------------------- 장부

# 대화 환경은 턴이 끝나면 작업 폴더가 사라진다 — 장부의 정본은 원격 상태 브랜치(commit 하나, 덮어쓴다)이고 로컬은 사본이다
STATE_BRANCH = os.environ.get("NIGHTLY_STATE_BRANCH", "nightly-review-state")
STATE_FILES = {"ledger.json": LEDGER}
_state = {"pushed_at": 0.0}


def _saved_at(text):
    try:
        return json.loads(text).get("saved_at", "")
    except ValueError:
        return ""


def pull_state():
    """원격 장부가 로컬보다 새것이면(로컬이 없으면) 받아 온다. 같은 작업 폴더에서 이어 도는 실행은 로컬이 새것일 수 있다."""
    ref = f"refs/remotes/origin/{STATE_BRANCH}"
    if subprocess.run(["git", "-C", str(ORIGIN), "fetch", "-q", "origin", f"+refs/heads/{STATE_BRANCH}:{ref}"],
                      capture_output=True, env=_env()).returncode != 0:
        return                                            # 첫 실행 — 상태 브랜치가 아직 없다
    show = lambda name: subprocess.run(["git", "-C", str(ORIGIN), "show", f"{ref}:{name}"], capture_output=True, text=True)
    remote = show("ledger.json")
    if remote.returncode != 0:
        return
    local = LEDGER.read_text(encoding="utf-8") if LEDGER.exists() else ""
    if local and _saved_at(local) >= _saved_at(remote.stdout):
        return
    for name, dst in STATE_FILES.items():
        r = remote if name == "ledger.json" else show(name)
        if r.returncode == 0:
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_text(r.stdout, encoding="utf-8")


def push_state(force=False):
    """상태 파일을 부모 없는 commit 하나로 상태 브랜치에 덮어쓴다 — 작업 트리·HEAD 는 건드리지 않는다. 실패해도 실행은 계속한다."""
    if not force and time.time() - _state["pushed_at"] < 600:     # 단위마다 밀지 않는다 — 10분에 한 번과 끝에
        return
    git = lambda *a, **kw: subprocess.run(["git", "-C", str(ORIGIN), *a], capture_output=True, text=True, **kw)
    rows = []
    for name, src in STATE_FILES.items():
        if src.exists():
            rows.append(f"100644 blob {git('hash-object', '-w', str(src)).stdout.strip()}\t{name}")
    tree = git("mktree", input="\n".join(rows) + "\n").stdout.strip()
    env = dict(os.environ)
    if not git("config", "user.email").stdout.strip():
        env.update(GIT_AUTHOR_NAME="quvi-review nightly", GIT_AUTHOR_EMAIL="nightly@noreply.invalid",
                   GIT_COMMITTER_NAME="quvi-review nightly", GIT_COMMITTER_EMAIL="nightly@noreply.invalid")
    commit = git("commit-tree", tree, "-m", f"quvi-review nightly state {now_iso()}", env=env).stdout.strip()
    r = git("push", "-q", "-f", "origin", f"{commit}:refs/heads/{STATE_BRANCH}", env=_env())
    if r.returncode != 0:
        log(f"  state push failed — {r.stderr.strip()[:200]}")
        return
    _state["pushed_at"] = time.time()


def load_ledger():
    pull_state()
    if LEDGER.exists():
        return json.loads(LEDGER.read_text(encoding="utf-8"))
    return {"cards": {}, "files": {}, "state": {}, "handled": {}, "dedup": {}}


def save_ledger(lg, final=False):
    NIGHTLY_ROOT.mkdir(parents=True, exist_ok=True)
    lg["saved_at"] = now_iso()
    tmp = LEDGER.with_suffix(".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(json.dumps(lg, ensure_ascii=False, indent=0))
        f.flush()
        os.fsync(f.fileno())
    tmp.replace(LEDGER)
    push_state(force=final)


def live_cards(ledger, repo):
    """장부의 카드 중 지금 spec 에 있는 것만 — 사라진 카드를 세면 "3437/2998장 검증됨" 처럼 전체보다 많아진다."""
    have = {f"{s}:{c}" for s, cs in spec_index(repo)[3].items() for c in cs}
    return {k: v for k, v in ledger["cards"].items() if k in have}


def rank(entry):
    """검증이 덜 된 것이 앞: 없음 0 < 일부 1 < 확인됨 2, 같으면 오래된 것이 앞."""
    if not entry or entry.get("status") == "stale":     # stale: 검증된 뒤 코드·spec 이 바뀌어 다시 봐야 한다
        return (0, (entry or {}).get("at", ""))
    return (1 if entry.get("status") == "partial" else 2, entry.get("at", ""))


# ---------------------------------------------------------------- 선택

def spec_index(repo):
    """{symbol class: [(spec, card)]}, {경로: [(spec, card)]}, {ID prefix: spec}, {spec: [card ID 순서대로]}."""
    by_class, by_path, prefix_spec, cards_in = {}, {}, {}, {}
    for p in sorted((repo / "docs" / "spec").glob("*.md")):
        text = p.read_text(encoding="utf-8")
        pm = PREFIX.search(text)
        if not pm:
            continue
        slug = p.stem
        prefix_spec[pm.group(1)] = slug
        card = None
        for line in text.splitlines():
            m = CARD.match(line)
            if m:
                card = m.group(1)
                cards_in.setdefault(slug, []).append(card)
                continue
            m = CODE_LINE.match(line)
            if m and card:
                for sym in re.findall(r"`([^`]+)`", m.group(1)):
                    if "/" in sym:
                        by_path.setdefault(sym, []).append((slug, card))
                    else:
                        by_class.setdefault(sym.split("#")[0], []).append((slug, card))
    return by_class, by_path, prefix_spec, cards_in


def last_reviewed_sha(comments_by_issue):
    best = (None, "")
    for comments in comments_by_issue:
        for c in comments:
            m = re.search(r"<!-- code-review-unit: \S+ state=done .*?sha=([0-9a-f]{40}) -->", c.get("body") or "")
            if m and (c.get("createdAt") or "") > best[1]:
                best = (m.group(1), c.get("createdAt") or "")
    return best[0]


def card_blocks(text):
    """spec 본문 → {카드 ID: 공백을 접은 카드 본문}. 카드는 다음 카드나 다음 `## ` 절 앞에서 끝난다."""
    out, card, buf = {}, None, []
    for line in (text or "").splitlines() + ["## end"]:
        m = CARD.match(line)
        if m or line.startswith("## "):
            if card:
                out[card] = " ".join(" ".join(buf).split())
            card, buf = (m.group(1), [line]) if m else (None, [])
        elif card:
            buf.append(line)
    return out


def impacted(repo, since, head):
    """바뀐 파일 → (영향 카드 {(spec, card)}, spec 이 바뀐 spec 집합, 바뀐 소스 파일, {spec: [card]})."""
    changed = moved.changed(repo, since, head)
    by_class, by_path, prefix_spec, cards_in = spec_index(repo)
    cards, specs = set(), set()
    spec_file = {}                                         # spec 이름 → 저장소 경로 (system/ 같은 하위 폴더에 있는 spec 이 있다)
    for f in changed:
        stem = Path(f).stem
        if f.startswith("docs/spec/") and f.endswith(".md") and (repo / f).exists():
            specs.add(stem)
            spec_file[stem] = f
        if f.endswith(".java"):
            cards.update(by_class.get(stem, []))
            if "/src/test/" in f and (repo / f).exists():
                for tag in re.findall(r"^\s*\*\s*Rule:\s*(.+?)\s*$", (repo / f).read_text(encoding="utf-8"), re.M):
                    for rid in re.findall(r"[A-Z]{1,5}-[A-Z]*\d+[A-Za-z]?", tag):
                        slug = prefix_spec.get(rid.split("-")[0])
                        if slug:
                            cards.add((slug, rid))
        for sym, items in by_path.items():
            if f == sym or f.startswith(sym.rstrip("/") + "/"):
                cards.update(items)
    for s in specs:                                        # spec 이 고쳐졌으면 내용이 바뀐(또는 새로 생긴) 카드만 — 한 줄 고침에 spec 전체를 다시 보지 않는다
        before = card_blocks(sh("git", "-C", str(repo), "show", f"{since}:{spec_file[s]}", check=False))
        now_ = card_blocks((repo / spec_file[s]).read_text(encoding="utf-8"))
        cards.update((s, c) for c, block in now_.items() if moved.same(before.get(c, "")) != moved.same(block))
    import review as _r
    src = [f for f in changed if f.endswith(_r.CODE_EXT) and not re.search(r"(^|/)(tests?|e2e|_test)/", f)]
    return cards, specs, src, cards_in, changed


def digest(items):
    return hashlib.sha1("\n".join(items).encode()).hexdigest()[:5]


def unchanged_since(repo, sha, head, path):
    if not sha:
        return False
    return sha == head or subprocess.run(["git", "-C", str(repo), "diff", "--quiet", sha, head, "--", path],
                                         capture_output=True).returncode == 0


def select_work(repo, ledger, since, head, a, day_tag):
    """이번 밤에 볼 일. intent 는 바뀐 코드·spec 에 걸린 카드와 아직 다 검증되지 않은 카드, area 는 모든 영역과 structure —
    지난밤에 실패한 영역, 바뀐 파일이 든 영역, 오래 안 본 영역 순. 수를 정해 두지 않는다: 덜 볼 까닭은 사람이 정한다."""
    cards_hit, specs_hit, src_changed, cards_in, changed = impacted(repo, since, head)
    hit = set(cards_hit)
    for s_, c_ in hit:
        e = ledger["cards"].get(f"{s_}:{c_}")
        if e and e.get("sha") != head:
            e["status"] = "stale"
    unverified = lambda e: (e or {}).get("status") != "checked"

    # intent — 영향 카드와 아직 검증되지 않은 카드 전부, 영향 카드가 앞
    allc = [(s, c) for s, cs in cards_in.items() for c in cs]
    allc.sort(key=lambda sc: (sc not in hit, rank(ledger["cards"].get(f"{sc[0]}:{sc[1]}")), sc))
    picked = [sc for sc in allc if sc in hit or unverified(ledger["cards"].get(f"{sc[0]}:{sc[1]}"))]
    by_spec = {}
    for s, c in picked:
        by_spec.setdefault(s, []).append(c)
    bundles = []
    for s, cs in by_spec.items():
        for i in range(0, len(cs), a.bundle_cards):
            part = cs[i:i + a.bundle_cards]
            tag = f"{day_tag}b{digest([s] + part)}"
            bundles.append((f"intent:{s}@{tag}", tag, s, part))
    # 카드가 없는 spec 은 어느 코드에 걸리는지 모른다 — main 이 그 검증 뒤로 움직였으면 다시 본다
    plain = sorted(p.stem for p in (repo / "docs" / "spec").glob("*.md")
                   if p.stem not in cards_in and p.name not in ("AGENTS.md", "README.md") and not p.name.startswith("_"))
    plain = [s for s in plain if unverified(ledger["cards"].get(f"{s}:ALL")) or ledger["cards"][f"{s}:ALL"].get("sha") != head]
    plain_units = [(f"intent:{s}@{day_tag}p", f"{day_tag}p", s, ["ALL"]) for s in plain]

    # area — 그 head 에서 이미 본 영역(죽은 실행이 본 것)만 뺀다. 실패한 영역은 장부의 areas_owed 에 남아 맨 앞에 온다
    import review as _r
    areas_seen, owed = ledger.setdefault("areas", {}), ledger.get("areas_owed") or []
    hit_areas = sorted({x for x in (_r.area_of(f) for f in changed) if x})
    todo = sorted((n for n in [*_r.AREAS, _r.STRUCTURE] if (areas_seen.get(n) or {}).get("sha") != head),
                  key=lambda n: (n not in owed, n not in hit_areas, (areas_seen.get(n) or {}).get("at", "")))
    area_units = [(f"area:{n}@{day_tag}a", n) for n in todo]
    return {"bundles": bundles + plain_units, "areas": area_units, "src": src_changed, "hit_areas": hit_areas,
            "hit_cards": len(hit), "hit_specs": sorted(specs_hit), "src_changed": len(src_changed),
            "totals": {"cards": len(allc)}}


# ---------------------------------------------------------------- worker (claude -p)

class Pool:
    def __init__(self, wt, rundir):
        self.wt, self.rundir = wt, rundir
        self.stop = threading.Event()        # 사용량 한도에 닿으면 새 agent 를 띄우지 않는다
        self.usage = {"calls": 0, "cost_usd": 0.0, "input": 0, "output": 0, "cache_read": 0}
        self.lock = threading.Lock()

    def run(self, prompt_rel, label, timeout=3000, root=None):
        """root 가 있으면 수정 일 — 그 worktree 에서 파일을 고칠 수 있게 띄운다."""
        if self.stop.is_set():
            return {"ok": False, "reason": "stopped (usage limit)", "stopped": True}
        allowed, denied = (FIX_ALLOWED, FIX_DENIED) if root else (ALLOWED, DENIED)
        text = f"Repository root: {root or self.wt}. Read {prompt_rel} and do exactly what it says."
        cmd = ["claude", "-p", text, "--output-format", "json", "--permission-mode", "acceptEdits",
               "--allowedTools", ",".join(allowed), "--disallowedTools", ",".join(denied), "--no-session-persistence"]
        t0 = time.time()
        try:
            env = {k: v for k, v in os.environ.items() if k not in SECRET_ENV}     # agent 는 GitHub·계정 비밀을 받지 않는다
            r = subprocess.run(cmd, cwd=root or self.wt, capture_output=True, text=True, timeout=timeout, env=env)
        except subprocess.TimeoutExpired:
            return {"ok": False, "reason": f"timeout {timeout}s"}
        (self.rundir / "logs").mkdir(exist_ok=True)
        (self.rundir / "logs" / f"{re.sub(r'[^A-Za-z0-9_.-]', '_', label)}.json").write_text(r.stdout or r.stderr)
        try:
            j = json.loads(r.stdout)
        except ValueError:
            return {"ok": False, "reason": (r.stderr or r.stdout)[:200]}
        u = j.get("usage") or {}
        with self.lock:
            self.usage["calls"] += 1
            self.usage["cost_usd"] += float(j.get("total_cost_usd") or 0)
            self.usage["input"] += u.get("input_tokens", 0) + u.get("cache_creation_input_tokens", 0)
            self.usage["output"] += u.get("output_tokens", 0)
            self.usage["cache_read"] += u.get("cache_read_input_tokens", 0)
        res = str(j.get("result") or "")
        # 계정 한도는 429 와 "You've hit your session limit · resets …" 로 온다 — 문구가 바뀌어도 상태 코드로 잡는다
        if j.get("is_error") and (j.get("api_error_status") == 429
                                  or re.search(r"usage limit|session limit|rate limit|limit reached|quota", res, re.I)):
            self.stop.set()
        out = {"ok": not j.get("is_error"), "reply": res.strip(), "seconds": round(time.time() - t0)}
        if j.get("is_error"):
            out["reason"] = res.strip()[:200]
        return out


# ---------------------------------------------------------------- 보조

def setup(day_key, head):
    rundir = NIGHTLY_ROOT / f"{day_key}-{head[:8]}"
    rundir.mkdir(parents=True, exist_ok=True)
    wt = rundir / "wt"
    if not wt.exists():
        sh("git", "-C", str(ORIGIN), "worktree", "add", "--detach", str(wt), head)
    shutil.copytree(SKILL_DIR, wt / ".claude" / "skills" / "quvi-review", dirs_exist_ok=True,
                    ignore=shutil.ignore_patterns("__pycache__"))
    return rundir, wt


def write_body(R, *args):
    """`gh issue <args> --body-file` — 본문을 임시 파일로 넘긴다."""
    *cmd, body = args
    with R.tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as f:
        f.write(body)
        path = f.name
    try:
        return R.gh(*cmd, "--body-file", path)
    finally:
        os.unlink(path)


def open_run_issue(R, dry, head, now):
    """실행마다 새 이슈 — 이전 실행 이슈는 이 실행이 끝날 때 열린 finding 을 넘겨받고 닫힌다."""
    title = f"Code review {now:%Y-%m-%d %H:%M} KST — main {head[:8]}"
    if dry:
        return 0
    R.ensure_labels()
    body = (f"# {title}\n\n야간 자동 리뷰가 **진행 중**이다. 끝나면 이 본문이 요약·색인으로 바뀌고, 이전 실행 이슈의 열린 finding 이 "
            f"이 이슈로 옮겨진 뒤 이전 이슈는 닫힌다.\n")
    return R.issue_number_from_url(write_body(R, "issue", "create", "--title", title, "--label", R.LABEL_RUN, body))


def rebuild_final(R, text, keep, notes=None):
    head = text.splitlines()[0] if text.strip() else "## Review"
    found = [f for f in R.parse_findings(text) if f["id"] in keep]
    counts = {"critical": 0, "warning": 0, "info": 0}
    for f in found:
        counts[f["sev"]] = counts.get(f["sev"], 0) + 1
    cat = found[0]["cat"] if found else (re.search(r"### \[([^\]]+)\]", text) or [None, "Intent"])[1]
    out = [head, ""]
    out += [(R.set_fields(f["block"], notes[f["id"]]) if f["id"] in (notes or {}) else f["block"]).rstrip() for f in found] if found else ["No confirmed issues found."]
    out += ["", "## Summary", "| Category | Critical | Warning | Info |", "|----------|----------|---------|------|",
            f"| {cat} | {counts['critical']} | {counts['warning']} | {counts['info']} |"]
    q = re.search(r"^## Questions\s*$", text, re.M)
    if q:
        out += ["", text[q.start():].rstrip()]
    return "\n".join(out) + "\n"


QUESTION = re.compile(r"^<!-- QUESTION:\d+ -->\n(.*?)(?=^<!-- QUESTION:|^</details>|^## |\Z)", re.M | re.S)


def question_blocks(text):
    """의도 리뷰의 질문 → {열쇠: 블록}. 열쇠는 제목 — 번호는 단위마다 다시 매겨진다."""
    out = {}
    for m in QUESTION.finditer(text):
        t = re.search(r"^### Q\d+: (.+)$", m.group(1), re.M)
        if t:
            out[hashlib.sha1(" ".join(t.group(1).lower().split()).encode()).hexdigest()[:10]] = m.group(1).rstrip().removesuffix("---").rstrip()
    return out


def keep_questions(ledger, spec, cards, text, issue):
    """그 카드들을 다시 본 결과로 갈아 둔다 — 다시 나오지 않은 질문은 코드나 spec 이 답한 것이다. 나머지는 답이 날 때까지 이월한다."""
    qs = ledger.setdefault("questions", {})
    for k in [k for k, q in qs.items() if q["spec"] == spec and set(q["cards"]) <= set(cards)]:
        del qs[k]
    for k, block in question_blocks(text).items():
        named = [c for c in cards if re.search(rf"(?<![\w-]){re.escape(c)}(?![\w-])", block)]
        qs[k] = {"spec": spec, "cards": named or list(cards), "block": block, "issue": issue}


def drop_answered(ledger, comments):
    """이전 이슈의 코멘트에서 `User answer` 를 채운 질문은 더 묻지 않는다."""
    qs = ledger.get("questions") or {}
    for c in comments:
        for k, block in question_blocks(c.get("body") or "").items():
            m = re.search(r"^- \*\*User answer\*\*:[ \t]*(.*)$", block, re.M)
            if k in qs and m and m.group(1).strip() and "(blank)" not in m.group(1):
                del qs[k]


def carry_questions(ledger, target, budget):
    """이번 이슈에 아직 없는 열린 질문 → 코멘트 본문 목록."""
    bodies, cur, size = [], [], 0
    old = [q for _k, q in sorted((ledger.get("questions") or {}).items(), key=lambda x: (x[1]["spec"], x[0])) if q["issue"] != target]
    for i, q in enumerate(old, 1):
        b = f"<!-- QUESTION:{i:03d} -->\n{q['block']}\n- **First asked**: #{q.get('first') or q['issue']} · `{q['spec']}`\n" \
            if "**First asked**" not in q["block"] else f"<!-- QUESTION:{i:03d} -->\n{q['block']}\n"
        if cur and size + len(b) > budget - 400:
            bodies.append(cur)
            cur, size = [], 0
        cur.append(b)
        size += len(b) + 1
    if cur:
        bodies.append(cur)
    return [f"## 이월 질문 {i}/{len(bodies)} — 아직 답이 없는 질문\n\n답은 질문의 `User answer` 에 적는다.\n\n<details><summary>questions</summary>\n\n"
            + "\n".join(b) + "\n</details>\n" for i, b in enumerate(bodies, 1)], old


def parse_coverage(kind, cov, scope):
    """coverage 자기 보고 → 검증된 항목 {id: 'checked'|'partial'}. 선언하지 않은 것은 검증된 것으로 치지 않는다."""
    got = {}
    if kind == "intent":
        for m in re.finditer(r"^\W*([A-Z]{1,5}-[A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?)\W*:\s*(checked|partial|not checked)", cov, re.M):
            if m.group(2) != "not checked" and m.group(1) in scope:
                got[m.group(1)] = m.group(2)
        return got
    nr = re.search(r"not read:\s*(.*)", cov, re.I | re.S)
    unread = nr.group(1).strip() if nr else "unknown"
    if re.fullmatch(r'["`\']?none["`\']?\.?', unread.splitlines()[0].strip() if unread else "", re.I) and len(unread.splitlines()) == 1:
        rd = re.search(r"read:\s*(\d+)", cov, re.I)
        # "다 읽었다"는 말이 읽은 파일 수와 어긋나면(40개 범위에 3개) 믿지 않는다
        if rd and int(rd.group(1)) < max(1, int(len(scope) * 0.5)):
            return {f: "partial" for f in scope}
        return {f: "checked" for f in scope}
    names = set(re.findall(r"[\w.\-]+\.(?:java|kt|swift|mjs|cjs|jsx?|tsx?|html|css|py|sh)\b", unread))
    if not names:                       # 못 읽었다고만 하고 어디인지 모른다 — 전부 일부로 친다
        return {f: "partial" for f in scope}
    return {f: "checked" for f in scope if Path(f).name not in names}


def render_summary(s):
    u, rc, lg = s["usage"], s["recheck"], s["ledger"]
    prior = ", ".join(f"#{n}" for n in s["prior"]) or "없음"
    lines = [f"## 야간 리뷰 {s['date']} — main `{s['head'][:10]}`" + (" (dry-run, 쓰지 않음)" if s["dry_run"] else ""), "",
             f"이 이슈 하나가 이 시점의 리뷰 결과 전부다. 이전 실행 이슈({prior})의 열린 finding 은 이 이슈로 옮겨졌다.", "",
             f"- **새 finding** {s['new_findings']} · **다시 확인됨** {s['reconfirmed']} (이번 리뷰에 같은 문제가 다시 나와 새 블록으로 올림)",
             f"- **이전 finding** 옮김 {s['carried']}건 · 해결로 판정되어 뺌 {s['resolved_dropped']}건 — "
             f"재확인 {rc['decided_total']}건 (valid {rc['valid']} · resolved {rc['resolved']} · changed {rc['changed']}), "
             f"가리킨 파일이 그대로라 재확인 없이 옮긴 것 {rc['unchanged']}건 (`Reviewed at` 이 마지막 확인)"
             + (f", 판정이 안 나 그대로 옮긴 것 {rc['not_decided']}건" if rc.get("not_decided") else ""),
             f"- **중복 정리** 같은 문제 {s['dedup']['sets']}묶음 — 이월에서 뺌 {s['dedup']['carried']}건 · 이번에 올린 것 중 "
             f"중복 {s['dedup']['fresh']}건 · 사람이 다룬 것과 같아 뺌 {s['dedup']['handled']}건 (판정 agent {s['dedup']['agents']}회)",
             f"- **이전 이슈** " + (f"닫음 {', '.join(f'#{n}' for n in s['closed'])}" if s["closed"] else "닫은 것 없음")
             + (f" — ⚠ {s['close_blocked']}" if s["close_blocked"] else ""),
             f"- **이번 범위** 규칙 카드 묶음 {s['bundles']}개 · 영역 {', '.join(s['areas']) or '없음'} "
             f"(성공 {s['units_done']}, 실패 {len(s['units_failed'])}); 변경이 걸린 카드 {s['hit_cards']}장 · 바뀐 소스 파일 {s['src_changed']}개",
             f"- **장부** 규칙 카드 {lg['cards_checked']}/{lg['cards_total']}장 검증됨(일부만 {lg['cards_partial']}), "
             f"영역별 마지막으로 본 때 {', '.join(f'{k} {v[:10]}' for k, v in sorted(lg['areas'].items())) or '없음'}",
             *([f"- **올리지 않은 것** 오탐 {s['not_posted']['false_positive']}건 · 이번 실행의 다른 단위와 같음 {s['not_posted']['twin']}건 · "
                f"사람이 다뤘거나 수정 PR 이 열려 있음 {s['not_posted']['handled']}건"] if s.get("not_posted") else []),
             *([f"- **열린 질문** {s['questions']}건 — 의도 리뷰가 답을 기다린다"] if s.get("questions") else []),
             *([f"- **놓친 것**: {s['missed']}"] if s.get("missed") else []),
             f"- **UI/UX**: {s.get('ui') or '⚠ **돌지 않음 (UI/UX stage did not run)** — 테스트 서버 주소·계정·세션 쿠키(`--ui-url --ui-user --ui-cookies`)를 넘기지 않았다'}",
             (f"- **사용량** agent {u['calls']}회, 입력 {u['input']:,} · 캐시 읽기 {u['cache_read']:,} · 출력 {u['output']:,} 토큰, "
              f"보고된 비용 ${u['cost_usd']:.2f}" if u["calls"] else f"- **agent 일** {s['agent_jobs']}건 (서브에이전트)")
             + (" — **사용량 한도에 닿아 중단함**" if s["usage_limit_hit"] else "") + f" · 걸린 시간 {s['minutes']}분"]
    if s.get("area_gaps"):
        lines += [f"- ⚠ **영역이 없는 폴더** {', '.join(s['area_gaps'])} — `review.py` 의 `AREAS` 에 더한다"]
    if s["units_failed"]:
        lines += ["", "**실패한 단위** (규칙 카드와 영역 모두 다음 밤에 다시 잡힌다)"] + \
                 [f"- `{x['unit']}` — {x['why']}" for x in s["units_failed"]]
    return "\n".join(lines) + "\n"


def render_index(R, findings, resolved, head, stale_days=7):
    """이 이슈에 있는 finding 의 색인 — 범주×심각도 수, Critical 목록, 오래 확인 못 한 수, 이번에 뺀 해결 판정."""
    sev = ("critical", "warning", "info")
    by_cat = {}
    for f in findings:
        by_cat.setdefault(f.get("cat") or "?", {k: 0 for k in sev})[f["sev"] if f["sev"] in sev else "info"] += 1
    lines = ["## 색인", "", "| 범주 | Critical | Warning | Info |", "|---|---|---|---|"]
    lines += [f"| {c} | {n['critical']} | {n['warning']} | {n['info']} |" for c, n in sorted(by_cat.items())]
    lines += [f"| **합계** | {sum(n['critical'] for n in by_cat.values())} | {sum(n['warning'] for n in by_cat.values())} | "
              f"{sum(n['info'] for n in by_cat.values())} |"]
    old, when = 0, {}
    cutoff = datetime.now(KST) - timedelta(days=stale_days)
    for f in findings:
        at = f.get("anchor") or ""
        if at and at != head:
            if at not in when:
                when[at] = sh("git", "-C", str(ORIGIN), "show", "-s", "--format=%cI", at, check=False)
            if when[at] and datetime.fromisoformat(when[at]) < cutoff:
                old += 1
    if old:
        lines += ["", f"마지막 확인이 {stale_days}일을 넘은 finding {old}건 — 그 뒤로 가리킨 파일이 바뀌지 않아 다시 보지 않았다."]
    crit = [f for f in findings if f["sev"] == "critical"]
    if crit:
        lines += ["", f"<details><summary>Critical {len(crit)}건</summary>", ""]
        lines += [f"- `{f['id']}` {f['title'][:100]} — `{f.get('path') or f.get('spec') or '-'}`" for f in crit]
        lines += ["", "</details>"]
    if resolved:
        lines += ["", f"<details><summary>재확인에서 해결로 판정되어 뺀 것 {len(resolved)}건</summary>", ""]
        lines += [f"- `{f['id']}` (#{f['issue']}) {f['title'][:80]} — {f.get('note', '')[:160]}" for f in resolved]
        lines += ["", "</details>"]
    return "\n".join(lines) + "\n"


# ---------------------------------------------------------------- 실행

def apply_verdicts(R, rundir, head, by_issue, index, label):
    """판정을 이전 finding 에 얹는다 — 이전 이슈에는 쓰지 않는다(이번에 닫히고 finding 은 옮겨진다). index: {(issue, id): finding}.
    판정 원문은 rundir 에 남는다."""
    t = {"valid": 0, "resolved": 0, "changed": 0}
    for issue, rows in by_issue.items():
        (rundir / f"{label}_{issue}.json").write_text(json.dumps(rows, ensure_ascii=False))
        for r in rows:
            f = index.get((issue, r["id"]))
            if not f or f["state"] not in ("open", "claimed"):
                continue
            note = (r.get("note") or "").strip().splitlines()
            if r["verdict"] == "resolved" and not note:
                continue                                  # 근거 없는 resolved 는 받지 않는다 — 옮겨서 다음에 다시 본다
            t[r["verdict"]] += 1
            f["anchor"], f["rechecked"] = head, r["verdict"]
            if r["verdict"] == "changed":
                new = next(iter(R.parse_findings(r.get("block", ""))), None)
                if new:
                    for k in ("block", "sev", "title", "cat", "path", "spec", "raw", "fields", "lines"):
                        f[k] = new[k]
            elif r["verdict"] == "resolved":
                f["state"], f["note"] = "resolved", note[0]
    return t


DEDUP_BATCH = 60      # 판정 agent 하나가 함께 보는 finding 수 — 후보 묶음(같은 파일·같은 규칙) 하나는 쪼개지 않는다
SEV_RANK = {"critical": 0, "warning": 1, "info": 2}


def dedup_keys(f):
    """같은 문제일 수 있는 후보를 모으는 열쇠 — 가리킨 코드 파일마다 하나, intent 는 spec 규칙 하나.
    문구·범주·언어는 열쇠가 아니다: 같은 결함을 다른 agent 가 다른 범주·다른 말로 쓰는 일이 흔하다."""
    code = [p for p in re.findall(r"`([^`]+)`", " ".join(f.get("raw", {}).get(n, "") for n in ("File", "Found at", "Location")))]
    code = {re.sub(r"[:#]L?\d.*$", "", p).strip() for p in code if "/" in p and " " not in p and not p.startswith("http")}
    if f.get("path"):
        code.add(f["path"])
    keys = {f"path:{moved.was(p)}" for p in code if p}     # 장부의 옛 열쇠와 맞게
    if f.get("cat") == "Intent" and len(f.get("spec", "").split()) > 1:
        keys.add("rule:" + " ".join(f["spec"].split()[:2]))
    return keys


def dedup_prepare(R, wt, head, members, cache):
    """같은 문제일 수 있는 finding 묶음을 판정 agent 프롬프트로 쓴다. members: [(kind, finding, ident)] — kind 는 fresh(이번에 올림)·
    carried(이월 후보)·handled(사람이 다룸, 제목뿐). cache: {열쇠: [이미 함께 판정한 ident]} — 새 얼굴이 없는 묶음은 다시 묻지 않는다.
    → (jobs, meta). meta 는 프롬프트의 F 번호를 ident 로 적어 두어, 다음 단계가 members 를 다시 만들어도 맞춰 읽는다."""
    buckets = {}
    for i, (_k, f, _ident) in enumerate(members):
        for key in dedup_keys(f):
            buckets.setdefault(key, []).append(i)
    todo = []
    for key, ix in sorted(buckets.items()):
        idents = {members[i][2] for i in ix}
        if len(ix) < 2 or all(members[i][0] == "handled" for i in ix) or idents <= set(cache.get(key, [])):
            continue
        todo.append((key, ix))
    batches, cur, n = [], [], 0
    for key, ix in todo:
        if cur and n + len(ix) > DEDUP_BATCH:
            batches.append(cur)
            cur, n = [], 0
        cur.append((key, ix))
        n += len(ix)
    if cur:
        batches.append(cur)
    ddir = wt / "docs/code_review/dedup"
    pdir = wt / "docs/code_review/prompts"
    ddir.mkdir(parents=True, exist_ok=True)
    pdir.mkdir(parents=True, exist_ok=True)
    tmpl = (SKILL_DIR / "prompts" / "dedup.md").read_text(encoding="utf-8")
    jobs, meta = [], {}
    for b, batch in enumerate(batches):
        name = f"dedup.{b + 1}"
        bdir = ddir / name
        bdir.mkdir(exist_ok=True)
        keyof, groups = {}, []
        for key, ix in batch:
            rows = []
            for i in ix:
                kind, f, _ident = members[i]
                k = keyof.setdefault(i, f"F{len(keyof) + 1}")
                if kind == "handled":
                    rows.append(f"- **{k}** · **handled** ({f.get('state', '')} in #{f.get('issue', '?')}) · [{f.get('cat', '')}] "
                                f"{f.get('title', '')} — `{f.get('path') or f.get('spec') or '-'}`")
                    continue
                (bdir / f"{k}.md").write_text(f["block"], encoding="utf-8")
                gist = re.sub(r"\s+", " ", f["raw"].get("Issue", "") or f["raw"].get("Problem", ""))[:280]
                rows.append(f"- **{k}** · [{f.get('cat', '')}] {f['sev']} · {f['title']} — `{f.get('path') or '-'}`"
                            + (f" · spec `{f['spec']}`" if f.get("spec") else "")
                            + (f"\n  {gist}" if gist else "") + f"\n  block: `docs/code_review/dedup/{name}/{k}.md`")
            groups.append(f"### `{key.split(':', 1)[1]}`\n\n" + "\n".join(rows))
        (pdir / f"{name}.md").write_text(R.fill(tmpl, {"head": head, "name": name, "groups": "\n\n".join(groups)}), encoding="utf-8")
        (ddir / f"{name}.json").unlink(missing_ok=True)
        meta[name] = {"keys": {k: members[i][2] for i, k in keyof.items()},
                      "batch": [[key, [members[i][2] for i in ix]] for key, ix in batch]}
        jobs.append({"kind": "dedup", "id": name, "prompt": f"docs/code_review/prompts/{name}.md",
                     "out": f"docs/code_review/dedup/{name}.json"})
    return jobs, meta


def dedup_collect(wt, members, meta, cache):
    """판정 파일을 읽어 → ([[member index]], {판정 agent 가 keeper 로 고른 member index})."""
    at = {ident: i for i, (_k, _f, ident) in enumerate(members)}
    parent = list(range(len(members)))

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    voted = set()
    for name, m in meta.items():
        out = wt / "docs/code_review/dedup" / f"{name}.json"
        try:
            sets = json.loads(out.read_text(encoding="utf-8")) if out.exists() else None
        except ValueError:
            sets = None
        if not isinstance(sets, list):                     # 판정이 안 난 묶음은 캐시에 올리지 않는다 — 다음 밤에 다시 묻는다
            log(f"  {name}: undecided")
            continue
        back = {k: at[ident] for k, ident in m["keys"].items() if ident in at}
        used, n_sets = set(), 0
        for st in sets:
            if not isinstance(st, dict):
                continue
            ks = [st.get("keep")] + list(st.get("same") or [])
            ix = [back[k] for k in ks if k in back and k not in used]
            if len(ix) < 2 or st.get("keep") not in back:
                continue
            used.update(ks)
            voted.add(back[st["keep"]])
            for i in ix[1:]:
                parent[find(i)] = find(ix[0])
            n_sets += 1
        for key, idents in m["batch"]:
            cache[key] = sorted(idents)
        log(f"  {name}: {n_sets} sets")
    comp = {}
    for i in range(len(members)):
        comp.setdefault(find(i), []).append(i)
    return [g for g in comp.values() if len(g) > 1], voted


def pick_keeper(members, group, voted):
    """사람이 다룬 것이 있으면 그것, 아니면 가장 높은 심각도 중 판정 agent 가 고른 것 → 이번에 올린 것 → 그룹 첫 번째."""
    handled = [i for i in group if members[i][0] == "handled"]
    if handled:
        return handled[0]
    top = min(SEV_RANK.get(members[i][1]["sev"], 9) for i in group)
    cand = [i for i in group if SEV_RANK.get(members[i][1]["sev"], 9) == top]
    for pref in (lambda i: i in voted, lambda i: members[i][0] == "fresh"):
        hit = [i for i in cand if pref(i)]
        if hit:
            return hit[0]
    return cand[0]


FP = re.compile(r"[0-9a-f]{10}")
CARRY_KEY = re.compile(r"\.c\d+$")


def fp_of(f):
    """저장된 지문 — 한 이슈 안에서 겹쳐 붙은 `-<id>` 꼬리는 뗀다."""
    m = FP.match(f["fields"].get("Fingerprint", "").replace("fp:", "") or f["fp"])
    return m.group(0) if m else f["fp"]


def carry_comments(R, carried, head, budget):
    """이월 finding → 코멘트 본문 목록. 단위 표식 조각을 코멘트 한도까지 묶는다 (load_state 가 조각마다 읽는다)."""
    sources = {}
    for f in carried:
        sources.setdefault(CARRY_KEY.sub("", f["unit_key"]), set()).add(f["issue"])
    by_key = {}
    for f in carried:
        base = CARRY_KEY.sub("", f["unit_key"])
        # 사람이 돌린 실행은 단위 key 가 이슈마다 같다(intent_note) — 두 이슈에서 오면 ID 가 겹치니 출처를 key 에 붙인다
        key = base if len(sources[base]) == 1 else f"{base}.c{f['issue']}"
        first = f["fields"].get("First reported") or f"#{f['issue']} ({(f.get('posted_at') or '')[:10]})"
        # 기준 commit 이 없던 옛 형식은 게시 시각의 main 으로 정해 둔다 — 옮긴 뒤에는 게시 시각이 옮긴 날이 된다
        anchor = R.resolve_anchor(f, head) or "unknown"
        block = R.set_fields(f["block"], {"Fingerprint": f"`fp:{fp_of(f)}`", "Reviewed at": f"`{anchor}`",
                                          "First reported": first, "Tracked in": None})
        by_key.setdefault(key, []).append(block)
    run = hashlib.sha1(os.urandom(16)).hexdigest()[:8]
    segs = []
    for key, blocks in sorted(by_key.items()):
        cur, size = [], 0
        for b in blocks + [None]:
            if b is None or (cur and size + len(b) > budget - 600):
                segs.append("\n".join([f"<!-- code-review-unit: {key} state=done run={run} sha={head} -->",
                                       f"#### `{key}` — {len(cur)}", "", "<details><summary>findings</summary>", "",
                                       *[x.rstrip() + "\n" for x in cur], "</details>", ""]))
                cur, size = [], 0
            if b is not None:
                cur.append(b)
                size += len(b) + 2
    bodies, cur, size = [], [], 0
    for sg in segs + [None]:
        if sg is None or (cur and size + len(sg) > budget):
            if cur:
                bodies.append(cur)
            cur, size = [], 0
        if sg is not None:
            cur.append(sg)
            size += len(sg) + 1
    return [f"## 이월 {i + 1}/{len(bodies)} — 이전 실행 이슈에서 아직 열린 finding\n\n" + "\n".join(b)
            for i, b in enumerate(bodies)]


def cmd_ledger(a):
    lg = load_ledger()
    c = lg["cards"]
    print(json.dumps({"cards": len(c), "checked": sum(1 for v in c.values() if v["status"] == "checked"),
                      "partial": sum(1 for v in c.values() if v["status"] == "partial"),
                      "areas": lg.get("areas", {})}, ensure_ascii=False, indent=1))


def cmd_plan(a):
    sh("git", "-C", str(ORIGIN), "fetch", "-q", "origin", "main")
    head = sh("git", "-C", str(ORIGIN), "rev-parse", "origin/main")
    since = a.since or sh("git", "-C", str(ORIGIN), "rev-parse", "origin/main~20")
    w = select_work(ORIGIN, load_ledger(), since, head, a, datetime.now(KST).strftime("%m%d%H%M"))
    print(json.dumps({"bundles": len(w["bundles"]), "areas": [u for u, _ in w["areas"]], "hit_areas": w["hit_areas"],
                      "hit_cards": w["hit_cards"], "hit_specs": w["hit_specs"], "totals": w["totals"],
                      "first_bundles": [(b[0], len(b[3])) for b in w["bundles"][:5]]}, ensure_ascii=False, indent=1))


# ---------------------------------------------------------------- 단계 실행
# 몇 시간짜리 프로세스 하나로 돌지 않는다 — 단계 명령은 짧게 끝나고, agent 에게 맡길 일(jobs)을 run.json 에 남긴다.
# 대화에서는 대화 agent 가 그 일을 서브에이전트로 돌리고 `next` 를 부른다(NIGHTLY_RUN.md). cron·CI 는 `run` 이 claude -p 로 돌린다.
# GitHub 쓰기는 단계 명령만 하고, 매번 새로 뜬 프로세스라 그때의 인증을 쓴다.
#   start → recheck → review → validate → dedup → done

CURRENT = NIGHTLY_ROOT / "current.json"
VERDICTS = ("valid", "resolved", "changed")


@contextlib.contextmanager
def run_lock(wait=False):
    NIGHTLY_ROOT.mkdir(parents=True, exist_ok=True)
    with open(NIGHTLY_ROOT / ".lock", "w") as lockf:
        try:
            fcntl.flock(lockf, fcntl.LOCK_EX | (0 if wait else fcntl.LOCK_NB))
        except BlockingIOError:
            raise SystemExit("another nightly step holds the lock — not starting")
        yield


def save_run(run):
    p = Path(run["rundir"]) / "run.json"
    tmp = p.with_suffix(".tmp")
    tmp.write_text(json.dumps(run, ensure_ascii=False, indent=0), encoding="utf-8")
    tmp.replace(p)
    CURRENT.write_text(json.dumps({"rundir": run["rundir"]}), encoding="utf-8")


def load_run():
    if not CURRENT.exists():
        raise SystemExit("no run in progress — start one with `nightly.py start`")
    return json.loads((Path(json.loads(CURRENT.read_text(encoding="utf-8"))["rundir"]) / "run.json").read_text(encoding="utf-8"))


def review_module(wt):
    # review 는 import 때 CODE_REVIEW_REPO 를 굳힌다 — 프로세스마다 worktree 하나라 처음 부를 때 정한다
    os.environ["CODE_REVIEW_REPO"] = str(wt)
    os.environ.setdefault("CODE_REVIEW_OUTBOX", str(NIGHTLY_ROOT / "outbox"))
    sys.path.insert(0, str(SKILL_DIR))
    import review
    return review


def pending(run):
    wt = Path(run["wt"])
    return [j for j in run["jobs"] if not (wt / j["out"]).exists()]


def print_jobs(run, every=False):
    if run["stage"] == "done":
        if run.get("ui_only"):
            print(f"done (UI/UX only) — {run['rundir']}/ui-summary.json\n{run.get('ux_line', '')}")
        else:
            print(f"done — {run['rundir']}/summary.json")
        return
    todo = pending(run)
    if run["stage"] == "fix" and not every:                # 수정은 이어 돈다 — 이미 맡긴 것을 다시 맡기지 않게 새것만 적는다
        given = [j for j in run["jobs"] if j.get("given")]
        todo = [j for j in todo if not j.get("given")]
        print(f"stage fix: {len(todo)} new jobs, {len(given)} given before and not recorded yet"
              + (f" ({' '.join(j['id'] for j in given)})" if given else "") + f" — repository root {run['wt']}")
        if run["fix"].get("waits"):
            print(f"held: {run['fix']['waits']} — nothing new is given out; run `nightly.py next` again "
                  + ("when a running job ends" if given else f"in {HELD_MINUTES} minutes"))
    else:
        print(f"stage {run['stage']}: {len(todo)} jobs pending — repository root {run['wt']}")
    for j in todo:
        print(f"{j['kind']}\t{j['id']}\t{j['prompt']}" + (f"\t{j['root']}" if j.get("root") else ""))


def live_findings(states):
    live = []
    for n, (_d, findings, _u) in states.items():
        for f in findings:
            if f["state"] in ("open", "claimed"):
                f["issue"] = n
                live.append(f)
    return live


def recheck_rows(ledger, head):
    rc = ledger.get("rechecks") or {}
    if rc.get("head") != head:                             # 판정은 그 head 의 코드에 대한 것이다
        rc = ledger["rechecks"] = {"head": head, "rows": {}}
    return rc["rows"]


def build_context(R, run, ledger):
    """이전 실행 이슈를 다시 읽고 재확인 판정을 얹는다 — 단계마다 새 프로세스라 매번 같은 결과로 다시 만든다."""
    head = run["head"]
    states = {n: R.load_state(n) for n in run["prior"]}
    live = live_findings(states)
    index = {(f["issue"], f["id"]): f for f in live}
    rows, by = recheck_rows(ledger, head), {}
    for f in live:                                         # 같은 지문의 사본 모두에 얹는다
        r = rows.get(fp_of(f))
        if r:
            by.setdefault(f["issue"], []).append({**r, "id": f["id"]})
    apply_verdicts(R, Path(run["rundir"]), head, by, index, "recheck")
    # skip·done·spun-off·tracked 로 사람이 이미 다룬 finding — 다시 올리지 않는다. 이전 이슈가 닫혀도 남도록 장부에 지문으로 둔다
    hl = ledger.setdefault("handled", {})
    for n_, (_d, fs_, _u) in states.items():
        for f in fs_:
            if f["state"] in ("skipped", "done", "spun-off", "tracked", "resolved"):
                hl[fp_of(f)] = {k: f.get(k, "") for k in ("cat", "path", "spec", "title", "state", "id")} | {"issue": n_}
    return live, hl


def blocking(hl, ledger):
    """다시 찾아도 올리지 않을 것 — 사람이 다룬 것(skipped·spun-off·tracked)과 수정 PR 이 아직 열린 것. 고쳤다고 한 것(done·resolved)이
    오늘 코드에서 다시 나왔으면 되살아났거나 수정이 머지되지 않은 것이라 막지 않는다(2026-12-30: 머지 없이 닫힌 수정 PR 92건의
    finding 이 모두 done 으로 남아 다시 올라오지 못했다)."""
    open_fix = {r.get("fp") for r in (ledger.get("prs") or {}).values() if r.get("state") == "open"} | set(ledger.get("open_fix_fps") or [])
    return {k: h for k, h in hl.items() if h.get("state") in ("skipped", "spun-off", "tracked") or k in open_fix}


def restore_published(R, run):
    """이미 올린 단위의 finding — posted 파일에서 다시 읽는다."""
    wt, found, reconfirmed = Path(run["wt"]), [], set()
    for key, rec in run["published"].items():
        text = (wt / "docs/code_review" / f"{key}.posted.md").read_text(encoding="utf-8")
        for nf in R.parse_findings(text):
            if nf["id"] in rec["keep"]:
                nf["issue"], nf["state"], nf["new"] = run["target"], "open", nf["id"] in rec["fresh"]
                found.append(nf)
        reconfirmed.update(tuple(x) for x in rec["re"])
    return found, reconfirmed


def build_members(R, live, found_now, reconfirmed, hl):
    carry_pool, seen = [], set()
    for f in sorted(live, key=lambda f: (R.SEV_ORDER.get(f["sev"], 9), f["issue"])):
        if f["state"] not in ("open", "claimed") or (f["issue"], f["id"]) in reconfirmed or fp_of(f) in seen:
            continue                                       # 같은 지문이 여러 이전 이슈에 있으면 하나만 옮긴다
        seen.add(fp_of(f))
        carry_pool.append(f)
    taken = {nf["id"] for nf in found_now}
    for f in carry_pool:                                   # 다른 이전 이슈에서 온 같은 ID 는 한 이슈 안에서 겹치지 않게 꼬리를 단다
        if f["id"] in taken:
            f["id"] = f"{f['id']}-{fp_of(f)[:4]}"
            f["block"] = re.sub(r"(?m)^(- \*\*ID\*\*: ).*$", lambda m: f"{m.group(1)}`{f['id']}`", f["block"], count=1)
        taken.add(f["id"])
    members = [("fresh", nf, f"fp:{fp_of(nf)}") for nf in found_now] + \
              [("carried", f, f"fp:{fp_of(f)}") for f in carry_pool] + \
              [("handled", h, f"h:{k}") for k, h in hl.items()]
    return members, carry_pool


def seen_before(R, nf, hl, ledger):
    """전에 done·resolved 로 닫힌 같은 finding — (블록에 적을 말, 머지 없이 닫힌 수정 PR 이 있는가). 없으면 None."""
    k = next((k for k, h in hl.items() if h.get("state") in ("done", "resolved") and R.same_finding(h, nf, strict=True)), None)
    if k is None:
        return None
    n = next((n for n, r in sorted((ledger.get("prs") or {}).items(), key=lambda x: -int(x[0])) if r.get("fp") == k), None)
    state = ledger["prs"][n].get("state") if n else ""
    return (f"`{hl[k].get('id', '')}` (#{hl[k].get('issue', '')})" + (f", 수정 PR #{n} {state}" if n else ""), state == "closed")


def publish(R, run, key, unit, existing, handled, found_now, hl=None, ledger=None):
    """검증을 거친 final 을 이번 이슈에 올린다 — 이전 finding 과 같은 문제는 "다시 확인됨"(이번 블록으로 갈아 이월하지 않는다),
    사람이 다룬 것은 뺀다. finding 이 없으면 코멘트를 달지 않는다 (장부에는 오른다)."""
    wt = Path(run["wt"])
    text = (wt / "docs/code_review" / f"{key}.md").read_text(encoding="utf-8")
    keep, fresh, re_ids, notes = set(), set(), set(), {}
    drop = lambda nf, why, o: run.setdefault("dropped", []).append({"unit": unit, "title": nf["title"], "why": why, "same_as": o.get("id", "")})
    for nf in R.parse_findings(text):
        twin = next((x for x in found_now if R.same_finding(x, nf, strict=True)), None)
        if twin:                                           # 이번 실행의 다른 단위가 이미 올린 같은 문제
            drop(nf, "이번 실행의 다른 단위와 같음", twin)
            continue
        # strict — 같은 파일·같은 규칙의 다른 결함을 "다시 찾은 것"으로 보고 갈아치우면 옛것이 사라진다. 제목이 바뀐 같은 문제는 dedup 이 묶는다
        old = next((o for o in existing if R.same_finding(o, nf, strict=True)), None)
        done = None if old else next((h for h in handled if R.same_finding(h, nf, strict=True)), None)
        if done:
            drop(nf, f"사람이 다뤘거나 수정 PR 이 열려 있음 ({done.get('state', '')})", done)
            continue
        again = None if old else seen_before(R, nf, hl or {}, ledger or {})
        if again:
            notes[nf["id"]] = {"Seen before": again[0], **({"Fix PR closed": "yes"} if again[1] else {})}
        keep.add(nf["id"])
        nf["issue"], nf["state"], nf["new"] = run["target"], "open", not old
        found_now.append(nf)
        if old:
            re_ids.add((old["issue"], old["id"]))
        else:
            fresh.add(nf["id"])
    out = wt / "docs/code_review" / f"{key}.posted.md"
    out.write_text(rebuild_final(R, text, keep, notes), encoding="utf-8")
    if (keep or question_blocks(text)) and not run["dry_run"]:
        R.cmd_unit_comment(argparse.Namespace(issue=str(run["target"]), key=key, unit=unit, state="done", seconds="-",
                                              rc="0", final=str(out)))
    return keep, fresh, re_ids


def known_for_area(R, live, name):
    """그 영역의 열린 지적 제목 — agent 가 같은 것을 다시 찾느라 쓰지 않고 목록 밖을 보게 한다. 밤마다 다른 것이 쌓인다."""
    rows = [f for f in live if f["state"] in ("open", "claimed")]
    if name == R.STRUCTURE:
        rows = [f for f in rows if f.get("cat") in ("Structure", "Naming", "Leftover", "Maintainability")]
    else:
        rows = [f for f in rows if R.area_of(f.get("path") or "") == name]
    rows.sort(key=lambda f: -f.get("issue", 0))
    return [f"- {f.get('title', '')} — `{f.get('path', '')}`" for f in rows]


def prepare_reviews(R, run, work, live=(), ledger=None):
    wt, rundir = Path(run["wt"]), Path(run["rundir"])
    (wt / "docs/code_review/scopes").mkdir(parents=True, exist_ok=True)
    jobs = []

    def prepare(unit, kind, scope, scope_ids=None, scope_path=None):
        key = R.unit_key(unit)
        if scope_ids:
            (wt / "docs/code_review/scopes" / f"{key}.scope").write_text("\n".join(scope_ids))
        ns = argparse.Namespace(issue=str(run["target"]), units=[unit], ui=False, no_publish=True, scope_files=scope_path)
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            R.cmd_prepare(ns)
        for it in json.loads(buf.getvalue()):
            if "review_prompt" in it:
                jobs.append({"kind": "review", "id": it["key"], "prompt": it["review_prompt"],
                             "out": f"docs/code_review/raw/{it['key']}.md", "validate": it["validate_prompt"],
                             "unit": unit, "ukind": kind, "scope": scope})

    def scope_file(unit, files):
        sf = rundir / f"scope_{R.unit_key(unit)}.txt"
        sf.write_text("\n".join(files) + "\n")
        return str(sf)

    for unit, _tag, _spec, cards in work["bundles"]:
        left = {c: ((ledger or {}).get("cards", {}).get(f"{_spec}:{c}") or {}).get("left") for c in cards}
        (wt / "docs/code_review/scopes" / f"{R.unit_key(unit)}.left").write_text(
            "".join(f"- {c}: {x}\n" for c, x in left.items() if x), encoding="utf-8")
        prepare(unit, "intent", cards, None if cards == ["ALL"] else cards)
    import missed
    lessons = missed.lessons_text(ledger or {}, "code-review")
    for unit, name in work["areas"]:
        known = known_for_area(R, live, name)
        kf = wt / "docs/code_review/scopes" / f"{R.unit_key(unit)}.known"
        kf.write_text("\n".join(known) + "\n" if known else "", encoding="utf-8")
        (wt / "docs/code_review/scopes" / f"{R.unit_key(unit)}.missed").write_text(lessons, encoding="utf-8")
        (wt / "docs/code_review/scopes" / f"{R.unit_key(unit)}.unread").write_text(
            "".join(f"- `{f}`\n" for f in ((ledger or {}).get("areas_unread") or {}).get(name, [])), encoding="utf-8")
        prepare(unit, "area", [name])
    return jobs


def deepen_history(findings):
    """얕은 clone 이면 가장 오래된 기준 commit 까지 main 역사를 한 번 받아 둔다 — 재확인 프롬프트의 "그 뒤 commit" 을 로컬에서 센다."""
    if sh("git", "-C", str(ORIGIN), "rev-parse", "--is-shallow-repository") != "true":
        return
    stamps = [sh("git", "-C", str(ORIGIN), "show", "-s", "--format=%ct", a_, check=False)
              for a_ in {f["drift"]["anchor"] for f in findings if f["drift"].get("anchor")}]
    stamps = [int(x) for x in stamps if x.isdigit()]
    if stamps:
        since = datetime.fromtimestamp(min(stamps) - 86400, timezone.utc).strftime("%Y-%m-%d")
        sh("git", "-C", str(ORIGIN), "fetch", "-q", f"--shallow-since={since}", "origin", "main", check=False)


def needs_recheck(d, now):
    """가리킨 곳 근처나 인용이 바뀐 것은 늘 다시 묻는다. 그대로이고 같은 파일의 다른 곳만 바뀐 것은 ELSEWHERE_EVERY_DAYS 마다 —
    2026-12-29 밤에 그런 387건을 물어 해결 8건·바뀜 22건이었고, 재확인의 절반이 여기에 들었다."""
    if d["class"] != "current":
        return True
    if not d.get("moved_elsewhere"):
        return False
    at = sh("git", "-C", str(ORIGIN), "show", "-s", "--format=%cI", d["anchor"], check=False)
    return not at or datetime.fromisoformat(at) < now - timedelta(days=ELSEWHERE_EVERY_DAYS)


def cmd_start(a):
    with run_lock():
        start(a)


def start(a):
    now, t0 = datetime.now(KST), time.time()
    if a.ui_link and (a.ui_url or a.ui_user or a.ui_cookies):
        raise SystemExit("P0: --ui-link(과제 방식)는 --ui-url·--ui-user·--ui-cookies 와 함께 주지 않는다 — 계정과 세션은 agent 가 도구로 받는다")
    if not a.ui_link and len({bool(a.ui_url), bool(a.ui_user), bool(a.ui_cookies)}) != 1:
        raise SystemExit("P0: --ui-url·--ui-user·--ui-cookies 는 함께 준다 — 세션 없이 재면 모든 화면이 로그인 화면으로 측정된다")
    if a.ui_screens and (a.ui_link or a.ui_url):
        raise SystemExit("P0: --ui-screens 는 --ui-link·--ui-url 과 함께 주지 않는다 — 한 실행은 한 가지 방식으로 화면을 연다")
    if a.ui_screens and not re.fullmatch(r"[^:\s]+:[^:\s]+", a.ui_screens):
        raise SystemExit("P0: --ui-screens 는 <screens 서버의 target>:<읽기 전용 계정> 이다 (예: test:qv_demo)")
    if a.ui_only and not (a.ui_link or a.ui_url or a.ui_screens):
        raise SystemExit("P0: --ui-only 는 UI 플래그(--ui-screens, --ui-link 또는 --ui-url·--ui-user·--ui-cookies)가 있어야 한다")
    if (a.ui_link or a.ui_screens) and getattr(a, "fn", None) is cmd_run:
        raise SystemExit("P0: --ui-link·--ui-screens 는 화면을 여는 도구가 있는 대화에서만 돈다 — cron·CI 의 claude -p 에는 그 도구가 없다")
    for tool in ("gh", "git"):
        if not shutil.which(tool):
            raise SystemExit(f"P0: {tool} not found")
    if subprocess.run(["gh", "auth", "status"], capture_output=True).returncode != 0:
        raise SystemExit("P0: gh auth failed — nothing was run")
    sh("git", "-C", str(ORIGIN), "fetch", "-q", "origin", "main")
    head = sh("git", "-C", str(ORIGIN), "rev-parse", "origin/main")
    rundir, wt = setup(now.strftime("%Y%m%d"), head)
    R = review_module(wt)
    if not R.doc_convention():
        raise SystemExit("P0: docs/DOC_CONVENTION.md not found in the checkout of origin/main")
    dead = R.dead_paths(sh("git", "-C", str(wt), "ls-files").splitlines())
    if dead:                                              # 빈 영역으로 돌면 그 코드는 말없이 리뷰되지 않는다
        raise SystemExit(f"P0: review.AREAS names folders that hold no file: {', '.join(dead)} — follow the rename, then start again")
    if not a.dry_run:
        R.cmd_flush_outbox(argparse.Namespace())          # 지난 실행이 못 올린 코멘트
    log(f"P0 head {head[:10]}, worktree {wt}")
    ledger = load_ledger()
    ledger["prs"] = ledger.get("prs") or {}
    open_fix = R.gh_json("pr", "list", "--label", R.LABEL_FIX, "--state", "open", "--limit", "5000", "--json", "number,body") or []
    sync_pr_ledger(R, ledger, {p["number"] for p in open_fix})
    ledger["open_fix_fps"] = sorted({x for p in open_fix for x in re.findall(r"\bfp[=:]([0-9a-f]{10})\b", p.get("body") or "")})
    prior = sorted(it["number"] for it in R.gh_json("issue", "list", "--label", R.LABEL_RUN, "--state", "open",
                                                     "--json", "number", "--limit", "5000") or [])
    states = {n: R.load_state(n) for n in prior}
    drop_answered(ledger, [c for st in states.values() for c in st[0].get("comments", [])])
    target = open_run_issue(R, a.dry_run, head, now)
    log(f"P0 run issue #{target}, prior open run issues {prior}, repository {os.environ.get('GH_REPO', '?')}")

    # P1 — 가리킨 파일이 기준 commit 뒤로 바뀌었거나 git 으로 가를 수 없는(unknown) finding 만 다시 본다
    live = [] if a.ui_only else live_findings(states)         # 화면만 도는 실행은 재확인하지 않는다
    for f in live:
        f["drift"] = R.drift(f, head)
    drifted = [f for f in live if needs_recheck(f["drift"], now)]
    log(f"P1 same place, file changed elsewhere — asked again only after {ELSEWHERE_EVERY_DAYS} days: "
        f"{sum(1 for f in live if f['drift'].get('moved_elsewhere') and not needs_recheck(f['drift'], now))}")
    deepen_history(drifted)
    rows = recheck_rows(ledger, head)
    # 같은 finding 이 여러 이전 이슈에 사본으로 있으면 한 번만 묻는다(가장 최근 이슈의 것) — 판정은 지문으로 사본 모두에 얹는다.
    # 같은 head 에서 이미 난 판정(죽은 실행이 받은 것)도 다시 묻지 않는다
    reps = {}
    for f in sorted(drifted, key=lambda f: -f["issue"]):
        if fp_of(f) not in rows and fp_of(f) not in reps:
            reps[fp_of(f)] = f
    vdir = wt / "docs/code_review/verdicts"
    vdir.mkdir(parents=True, exist_ok=True)
    jobs = []
    for pr in R.write_recheck_prompts(list(reps.values()), head, file_mode=True, by_unit=False):
        stem = Path(pr["prompt"]).stem
        (vdir / f"{stem}.json").unlink(missing_ok=True)
        fps = {fid: fp_of(f) for fid in pr["ids"] for f in reps.values() if f["issue"] == pr["issue"] and f["id"] == fid}
        jobs.append({"kind": "recheck", "id": stem, "prompt": pr["prompt"], "out": f"docs/code_review/verdicts/{stem}.json",
                     "fps": fps})
    drifted_fps = sorted({fp_of(f) for f in drifted})
    log(f"P1 live {len(live)}, drifted {len(drifted)} ({len(drifted_fps)} distinct), verdicts reused "
        f"{sum(1 for x in drifted_fps if x in rows)}, to recheck {len(reps)} in {len(jobs)} prompts")

    reviewed = ledger.get("last_head") or last_reviewed_sha([st[0].get("comments", []) for st in states.values()])
    if reviewed and subprocess.run(["git", "-C", str(ORIGIN), "cat-file", "-e", f"{reviewed}^{{commit}}"], capture_output=True).returncode != 0:
        reviewed = None                       # 수동 실행이 남긴 다른 브랜치 commit 등 — 이 저장소에 없으면 기준으로 못 쓴다
    run = {"stage": "recheck", "date": now.strftime("%Y-%m-%d %H:%M KST"), "day_tag": now.strftime("%m%d%H%M"),
           "head": head, "since": reviewed or sh("git", "-C", str(ORIGIN), "rev-parse", "origin/main~20"),
           "target": target, "prior": prior, "rundir": str(rundir), "wt": str(wt), "dry_run": a.dry_run,
           "opts": {"bundle_cards": a.bundle_cards},
           "fix_opts": {"off": a.no_fix, "until": a.fix_until, "wave": a.fix_wave, "checks": a.fix_checks,
                        "author": commit_author(R, a.author)},
           "ui": ({"mode": "tasks", "screens": dict(zip(("target", "user"), a.ui_screens.split(":")))} if a.ui_screens else
                  {"mode": "tasks", "link": a.ui_link} if a.ui_link else
                  {"url": a.ui_url.rstrip("/"), "user": a.ui_user, "cookies": str(Path(a.ui_cookies).resolve())} if a.ui_url else None),
           "drifted": drifted_fps, "jobs": jobs, "failed": [], "published": {}, "dedup": {}, "work": {},
           "agent_jobs": 0, "usage": {"calls": 0, "cost_usd": 0.0, "input": 0, "output": 0, "cache_read": 0},
           "usage_limit_hit": False, "started": t0}
    if a.ui_only:                                           # 재확인·리뷰·검증은 건너뛰고 바로 화면 일을 낸다
        run.update({"ui_only": True, "jobs": [], "drifted": [], "dedup_jobs": [], "stage": "ux"})
        run["jobs"] = ui_prepare(R, run, ledger)
    if not a.dry_run:
        save_ledger(ledger)
    save_run(run)
    advance(R, run, ledger, collect_now=False)


def stage_recheck(R, run, ledger):
    wt, head = Path(run["wt"]), run["head"]
    rows, got = recheck_rows(ledger, head), 0
    for j in run["jobs"]:
        vf = wt / j["out"]
        try:
            found = [r for r in json.loads(vf.read_text(encoding="utf-8")) if isinstance(r, dict)] if vf.exists() else []
        except ValueError:
            found = []
        for r in found:
            fp = j["fps"].get(r.get("id"))
            if not fp or r.get("verdict") not in VERDICTS:
                continue
            if r["verdict"] == "changed":
                bf = wt / r.get("block_file", "x")
                if not r.get("block_file") or not bf.exists():
                    continue
                r["block"] = bf.read_text(encoding="utf-8")
            rows[fp] = r
            got += 1
    missing = sum(1 for j in run["jobs"] if not (wt / j["out"]).exists())
    log(f"P1 recheck verdicts {got}" + (f" — {missing} prompts wrote none, carried as they are" if missing else ""))
    if not run["dry_run"]:
        save_ledger(ledger)

    # P2 — 무엇을 리뷰할지
    work = select_work(wt, ledger, run["since"], head, argparse.Namespace(**run["opts"]), run["day_tag"])
    log(f"P2 {run['since'][:10]}..{head[:10]}: hit cards {work['hit_cards']}, changed source files {work['src_changed']}; "
        f"intent {len(work['bundles'])}, areas {[n for _, n in work['areas']]}")
    run["work"] = {k: (len(v) if isinstance(v, list) else v) for k, v in work.items() if k not in ("hit_specs", "areas", "hit_areas", "src")}
    run["work"]["areas"] = [n for _, n in work["areas"]]
    unread = ledger.setdefault("areas_unread", {})         # 바뀌었는데 아직 아무도 열지 않은 파일 — 영역 agent 가 여기서부터 본다
    for f in work["src"]:
        n = R.area_of(f)
        if n and f not in unread.setdefault(n, []):
            unread[n].append(f)
    ledger["areas_owed"] = run["work"]["areas"]            # 다 본 것부터 지운다 — 실패하거나 실행이 죽은 영역이 다음 밤으로 넘어간다
    if not run["dry_run"]:
        save_ledger(ledger)
    for top, n in R.area_gaps(sh("git", "-C", str(wt), "ls-files").splitlines()):
        run["work"].setdefault("area_gaps", []).append(f"{top}/ ({n})")
        log(f"P2 ⚠ {top}/ has {n} code files and no area of its own — add one to review.AREAS")
    live, hl = build_context(R, run, ledger)
    return "review", prepare_reviews(R, run, work, live, ledger) + missed_prepare(R, run, ledger, live, hl)


def stage_review(R, run, ledger):
    wt, jobs = Path(run["wt"]), []
    missed_collect(R, run, ledger)                         # 화면 과제가 오늘 밤의 교훈을 받도록 ux 준비 전에 거둔다
    for j in run["jobs"]:
        if j["kind"] == "missed":
            continue
        if (wt / j["out"]).exists():
            jobs.append({**j, "kind": "validate", "prompt": j["validate"], "out": f"docs/code_review/{j['id']}.md"})
        else:
            run["failed"].append({"unit": j["unit"], "why": "review wrote no result"})
    log(f"P3 reviews {len(jobs)}/{sum(1 for j in run['jobs'] if j['kind'] == 'review')} wrote a result")
    return "validate", jobs


def stage_validate(R, run, ledger):
    wt, head = Path(run["wt"]), run["head"]
    live, hl = build_context(R, run, ledger)
    existing = [f for f in live if f["state"] in ("open", "claimed")]
    handled = list(blocking(hl, ledger).values())
    found_now, reconfirmed = restore_published(R, run)
    for j in run["jobs"]:
        key, unit, kind, scope = j["id"], j["unit"], j["ukind"], j["scope"]
        if key in run["published"]:
            continue
        if not (wt / "docs/code_review" / f"{key}.md").exists():
            run["failed"].append({"unit": unit, "why": "validation wrote no result"})
            continue
        try:
            keep, fresh, re_ids = publish(R, run, key, unit, existing, handled, found_now, hl, ledger)
        except (Exception, SystemExit) as e:               # 한 단위의 기록 실패가 나머지를 막지 않는다 — 장부에 안 올리니 다음 밤에 다시 잡힌다
            run["failed"].append({"unit": unit, "why": f"publish: {e}"})
            log(f"  unit {unit}: publish failed — {e}")
            continue
        reconfirmed.update(re_ids)
        cov = wt / "docs/code_review/raw" / f"{key}.coverage.md"
        cov = cov.read_text(encoding="utf-8") if cov.exists() else ""
        if kind == "intent":
            spec = unit.split(":", 1)[1].split("@")[0]
            verified = parse_coverage("intent", cov, set(scope)) if scope != ["ALL"] else \
                {"ALL": "checked" if set(parse_coverage("hygiene", cov, {"x.java"}).values()) == {"checked"} else "partial"}
            # agent 가 닿지 못한 카드(구현이 이 저장소에 없는 spec 등)도 일부로 적는다 — 적지 않으면 밤마다 같은 카드를 처음부터 다시 본다
            for c in scope if scope != ["ALL"] else []:
                if re.search(rf"^\W*{re.escape(c)}\W*:\s*not checked", cov, re.M) and (ledger["cards"].get(f"{spec}:{c}") or {}).get("status") != "checked":
                    verified.setdefault(c, "partial")
            for c, st in verified.items():
                ledger["cards"][f"{spec}:{c}"] = {"at": now_iso(), "sha": head, "status": st}
                rest = re.search(rf"^\W*{re.escape(c)}\W*:\s*(?:partial|not checked)\W*(\S.*)$", cov, re.M)
                if st != "checked" and rest:                # 다음 밤의 agent 가 여기서부터 본다
                    ledger["cards"][f"{spec}:{c}"]["left"] = rest.group(1).strip()[:400]
            keep_questions(ledger, spec, scope, (wt / "docs/code_review" / f"{key}.md").read_text(encoding="utf-8"), run["target"])
            got = f"{sum(v == 'checked' for v in verified.values())}/{len(scope)} cards"
        else:                                              # area — 영역 전체를 본 것으로 친다(넓게 보라고 맡겼다)
            read = re.search(r"read:\s*(\d+)", cov)
            ledger.setdefault("areas", {})[scope[0]] = {"at": now_iso(), "sha": head, "read": int(read.group(1)) if read else None}
            opened = re.search(r"^opened:\s*(.+)$", cov, re.M)
            opened = {x.strip(" `") for x in opened.group(1).split(",")} if opened else set()
            left = [f for f in (ledger.get("areas_unread") or {}).get(scope[0], []) if f not in opened and (wt / f).is_file()]
            ledger.setdefault("areas_unread", {})[scope[0]] = left
            ledger["areas_owed"] = [n for n in ledger.get("areas_owed") or [] if n != scope[0]]
            got = f"area {scope[0]}, read {read.group(1) if read else '?'} files, changed and not opened yet {len(left)}"
        run["published"][key] = {"keep": sorted(keep), "fresh": sorted(fresh), "re": sorted(list(x) for x in re_ids)}
        save_run(run)
        if not run["dry_run"]:
            save_ledger(ledger)
        log(f"  unit {unit}: new {len(fresh)}, reconfirmed {len(keep) - len(fresh)}, verified {got}")
    log(f"P4 published {len(run['published'])} units, failed {len(run['failed'])}")

    # P5 준비 — 같은 문제를 다른 agent 가 다른 범주·규칙·말로 쓴 것을 판정 agent 에게 묻는다
    members, _pool = build_members(R, live, found_now, reconfirmed, blocking(hl, ledger))
    jobs, run["dedup"] = dedup_prepare(R, wt, head, members, ledger.setdefault("dedup", {}))
    if not run.get("ui"):
        return "dedup", jobs
    run["dedup_jobs"] = jobs                               # UI/UX 를 먼저 돌리고 dedup 으로 간다 — 판정 일은 그대로 둔다
    return "ux", ui_prepare(R, run, ledger)


def ui_prepare(R, run, ledger):
    """UI/UX 단계의 일(jobs)을 만든다. 준비가 죽어도 실행은 이어진다 — 그때는 일이 없고 run["ux"] 에 이유가 남는다."""
    wt = Path(run["wt"])
    try:
        sys.path.insert(0, str(SKILL_DIR))
        import ui_track
        if run["ui"].get("mode") == "tasks":
            pending, rejected = sync_mocks(R, ledger)
            import missed
            ux_jobs, run["ux"] = ui_track.prepare_tasks(wt, run["ui"].get("link"), (ledger.get("ux") or {}).get("head") or run["since"],
                                                        run["head"], (ledger.get("ux") or {}).get("open", []), log,
                                                        pending=pending, rejected=rejected,
                                                        lessons=missed.lessons_text(ledger, "ui-task"),
                                                        base_url=(ledger.get("ux") or {}).get("base_url"),
                                                        screens=run["ui"].get("screens"),
                                                        owed=(ledger.get("ux") or {}).get("unseen_changes") or [],
                                                        stopped=(ledger.get("ux") or {}).get("stopped") or [],
                                                        redraw=(ledger.get("ux") or {}).get("redraw") or [])
        else:
            pending, rejected = sync_mocks(R, ledger)
            ux_jobs, run["ux"] = ui_track.prepare(wt, run["ui"]["url"], run["ui"]["user"], run["ui"]["cookies"],
                                                  (ledger.get("ux") or {}).get("open", []), log, pending, rejected)
    except (SystemExit, Exception) as e:                   # 화면 측정이 죽어도 리뷰는 이어진다
        run["ux"], ux_jobs = {"error": str(e)[:300]}, []
        log(f"  UI/UX not run — {e}")
    return ux_jobs


def stage_ux(R, run, ledger):
    meta, rundir = run.get("ux") or {}, Path(run["rundir"])
    if meta.get("error") or not meta.get("groups"):
        run["ux_line"] = f"⚠ **돌지 않음 (UI/UX stage did not run)** — {meta.get('error', '화면 묶음이 없다')}"
        return ("done", []) if run.get("ui_only") else ("dedup", run.pop("dedup_jobs", []))
    import ui_track
    import ui_report
    wt, dry = Path(run["wt"]), run["dry_run"]
    tasks = meta.get("mode") == "tasks"
    if tasks and not meta.get("observers_started"):        # 실행자가 끝났다 — 같은 stage 에서 관찰자 일을 맡기고, 그 결과가 오면 아래로 이어진다
        obs = ui_track.observer_jobs(wt, meta, (ledger.get("ux") or {}).get("shapes"))
        meta["observers_started"] = len(obs)
        run["ux"] = meta
        if obs:
            log(f"P5' UI actors done — {len(obs)} observer jobs")
            return "ux", obs
    findings, gone, failed, unjudged = ui_track.collect(wt, meta, run["day_tag"])
    html_path = rundir / "ux-review.html"
    try:
        if tasks:
            raise RuntimeError("과제 방식에는 스크린샷 HTML 이 없다 — 화면은 샌드박스에만 남는다")
        ui_report.build(wt / ui_track.UX_DIR, html_path, f"quvi UI/UX 리뷰 {run['date']} — main {run['head'][:8]}",
                        f"공유 테스트 서버 {run['ui']['url']} (리뷰한 main {run['head'][:8]} — 서버가 돌리는 빌드는 다를 수 있다), "
                        f"계정 {run['ui']['user']}. "
                        f"실제 창 안쪽 크기({' · '.join(ui_track.VP_LABEL.values())})에서 화면과 탭을 읽기 전용으로 돌아보고, "
                        "빈 목록은 브라우저 안에서만 행을 채워 잰 결과.")
    except Exception as e:                                 # HTML 이 안 나와도 이슈 코멘트와 장부는 남긴다
        if not tasks:
            log(f"  UI/UX html failed — {e}")

    # 버그 — 이번 이슈의 finding 블록. 다른 단위처럼 publish 가 이전 finding(다시 확인됨)·사람이 다룬 것(뺌)과 맞춘다
    bugs = [x for x in findings if x["kind"] == "bug"]
    if bugs:
        unit = f"{R.UX_UNIT}@ux{run['day_tag']}"
        key = R.unit_key(unit)
        (wt / "docs/code_review" / f"{key}.md").write_text(ui_track.finding_text(bugs), encoding="utf-8")
        live, hl = build_context(R, run, ledger)
        found_now, _ = restore_published(R, run)
        try:
            keep, fresh, re_ids = publish(R, run, key, unit, [f for f in live if f["state"] in ("open", "claimed")],
                                          list(blocking(hl, ledger).values()), found_now, hl, ledger)
            run["published"][key] = {"keep": sorted(keep), "fresh": sorted(fresh), "re": sorted(list(x) for x in re_ids)}
        except (Exception, SystemExit) as e:
            run["failed"].append({"unit": unit, "why": f"publish: {e}"})
            log(f"  UI/UX bugs: publish failed — {e}")

    # 의도 — 화면마다 mock PR 하나. 판정을 기다리는 mock 이 있는 화면은 다음 회차로
    picked, held = ui_track.pick_intents(wt, [x for x in findings if x["kind"] == "intent"])
    mocks = {"opened": [], "held": [{"route": x.get("route", ""), "title": x.get("title", ""), "why": why} for x, why in held]}
    for x in picked:
        if dry:
            mocks["held"].append({"route": x.get("route", ""), "title": x.get("title", ""), "why": "dry-run"})
            continue
        try:
            mocks["opened"].append(open_mock_pr(R, run, ledger, x))
        except (Exception, SystemExit) as e:               # 하나가 실패해도 나머지 의도는 연다
            mocks["held"].append({"route": x.get("route", ""), "title": x.get("title", ""), "why": f"PR 을 열지 못함 — {e}"[:200]})
            log(f"  mock {x['id']} failed — {e}")
    run["ux_mocks"] = mocks
    run["ux_line"] = (ui_track.summary_line_tasks(meta, findings, gone, failed, meta.get("observers_started", 0), mocks) if tasks
                      else ui_track.summary_line(meta, findings, gone, failed, html_path, mocks))
    log(f"P5' UI/UX bugs {len(bugs)} ({sum(1 for x in bugs if x['status'] == 'new')} new), intents "
        f"{len(findings) - len(bugs)} → mock PRs {len(mocks['opened'])}, held {len(mocks['held'])}; gone {len(gone)}, "
        f"failed groups {failed}")
    if not dry:
        R.post_comment(run["target"], ui_track.comment_body(run["ux_line"], mocks))
        # 다음 밤의 "바뀐 화면" 은 서버에 올라간 곳부터 센다 — 서버가 옛 빌드면 그 뒤의 merge 는 아직 화면에서 보지 못했다
        # 묶음이 결과를 못 냈거나 어떻게 됐는지 적지 않은 바뀐 화면은 unseen_changes 로 넘긴다
        seen = meta.get("upto") or run["head"]
        if tasks:
            ledger.setdefault("ux", {}).update(
                unseen_changes=ui_track.unseen_changes(wt, meta),
                stopped=[f"{x} ({g})" for g in meta["groups"] for x in (ui_track._run_field(wt, g, "stopped") or [])],
                redraw=[{"route": x.get("route", ""), "title": x.get("title", ""), "why": why} for x, why in held if why.startswith("mock 모양")])
        ledger["ux"] = {**(ledger.get("ux") or {}), "at": now_iso(), "head": seen,
                        "base": meta.get("base"), "user": meta.get("user"), "open": ui_track.ledger_rows(findings, unjudged)}
        if meta.get("base_url"):
            ledger["ux"]["base_url"] = meta["base_url"]
        if meta.get("shapes"):
            import ui_shape
            ledger["ux"]["shapes"] = ui_shape.merge(ledger["ux"].get("shapes"), meta["shapes"], now_iso(), meta.get("server"))
        save_ledger(ledger)
    if run.get("ui_only"):
        (rundir / "ui-summary.json").write_text(json.dumps({"date": run["date"], "head": run["head"], "dry_run": dry, "issue": run["target"],
                                                            "line": run["ux_line"], "findings": len(findings), "failed_groups": failed,
                                                            "published": run["published"], "failed": run["failed"]},
                                                           ensure_ascii=False, indent=1), encoding="utf-8")
        return "done", []
    return "dedup", run.pop("dedup_jobs", [])


# ---------------------------------------------------------------- 놓친 것 — 사람이 고친 화면

def missed_prepare(R, run, ledger, live, hl):
    """사람이 머지한 화면 PR 을 판정하는 일 하나 — 리뷰 일과 함께 돈다. 준비가 죽어도 리뷰는 이어진다."""
    import missed
    wt = Path(run["wt"])
    try:
        since = (ledger.get("missed") or {}).get("head") or run["since"]
        if subprocess.run(["git", "-C", str(ORIGIN), "cat-file", "-e", f"{since}^{{commit}}"], capture_output=True).returncode != 0:
            since = run["since"]
        known = [f"- `{f['id']}` {f.get('title', '')} — `{f.get('path', '')}`" for f in live if f["state"] in ("open", "claimed")]
        known += [f"- `{f.get('id', '')}` ({f.get('state', '')}) {f.get('title', '')} — `{f.get('path', '')}`" for f in hl.values()]
        known += [f"- `{x['id']}` {x.get('title', '')} — `{x.get('route', '')}`" for x in (ledger.get("ux") or {}).get("open", [])]
        prs = R.gh_json("pr", "list", "--label", missed.LABEL_TASTE, "--state", "open", "--limit", "5",
                        "--json", "number,url,headRefName") or []
        open_pr = next((p for p in prs if p["headRefName"] == missed.TASTE_BRANCH), None)
        if open_pr:                                        # 열린 사례집 PR 위에 이어 쓴다 — 머지 전의 사례를 잃지 않게
            sh("git", "-C", str(ORIGIN), "fetch", "-q", "origin", missed.TASTE_BRANCH)
            taste_in = sh("git", "-C", str(ORIGIN), "show", f"FETCH_HEAD:{missed.TASTE}", check=False)
        else:
            f = wt / missed.TASTE
            taste_in = f.read_text(encoding="utf-8") if f.exists() else ""
        job, run["missed"] = missed.prepare(wt, since, run["head"], known, taste_in, (R.LABEL_FIX, missed.LABEL_TASTE), log,
                                             (ledger.get("missed") or {}).get("owed") or [])
        run["missed"]["taste_pr"] = open_pr
        return [job] if job else []
    except (SystemExit, Exception) as e:
        run["missed"] = {"error": str(e)[:300]}
        log(f"  missed: not run — {e}")
        return []


def missed_collect(R, run, ledger):
    import missed
    meta = run.get("missed")
    if not meta:
        return
    if meta.get("error"):
        run["missed_line"] = f"⚠ 돌지 않음 — {meta['error']}"
        return
    wt, dry = Path(run["wt"]), run["dry_run"]
    rows, taste = missed.collect(wt, meta) if meta.get("prs") else ([], None)
    url = None
    if rows is not None and not dry:
        if taste:
            try:
                url = open_taste_pr(R, run, meta, taste, rows)
            except (Exception, SystemExit) as e:           # 사례집 PR 이 실패해도 판정과 교훈은 남긴다
                log(f"  missed: casebook PR failed — {e}")
        missed.record(ledger, rows, now_iso(), meta.get("head") or run["head"])
        said = {str(x["pr"]) for x in rows}
        ledger["missed"]["owed"] = [sha for n, sha in (meta.get("shas") or {}).items() if n not in said]
        save_ledger(ledger)
    run["missed_line"] = missed.summary_line(meta, rows, url)
    if rows and not dry:
        R.post_comment(run["target"], missed.comment_body(run["missed_line"], rows))
    log(f"P3' missed — {run['missed_line']}")


def open_taste_pr(R, run, meta, text, rows):
    import missed
    root = fix_tree(run, f"taste-{run['day_tag']}", run["head"])
    try:
        f = root / missed.TASTE
        f.parent.mkdir(parents=True, exist_ok=True)
        f.write_text(text if text.endswith("\n") else text + "\n", encoding="utf-8")
        if not changed_files(root):
            return None
        commit_tree(run, root, "docs(frontend-component): 사람이 고친 화면에서 배운 것을 사례집에 더한다", f"Refs #{run['target']}")
        remote = sh("git", "-C", str(root), "ls-remote", "origin", f"refs/heads/{missed.TASTE_BRANCH}", check=False).split()
        push_branch(root, missed.TASTE_BRANCH, lease=remote[0] if remote else None)
    finally:
        drop_tree(root)
    body = missed.pr_body(rows, run["target"], PR_FOOTER)
    if meta.get("taste_pr"):
        gh_body(R, "pr", "edit", str(meta["taste_pr"]["number"]), body=body)
        return meta["taste_pr"]["url"]
    R.gh("label", "create", missed.LABEL_TASTE, "--color", "D4C5F9",
         "--description", "사람이 고친 화면에서 배운 taste 사례집 — 야간 리뷰가 이어 쓴다", check=False)
    return gh_body(R, "pr", "create", "--base", "main", "--head", missed.TASTE_BRANCH, "--label", missed.LABEL_TASTE,
                   "--title", "docs(frontend-component): 사람이 고친 화면에서 배운 것 — taste 사례집", body=body).strip().splitlines()[-1]


# ---------------------------------------------------------------- UI 의도 mock PR

# q-play 는 바뀐 파일이 모두 한 디렉토리의 `docs/ui-mocks/<이름>/current.html`·`proposed.html` 인 PR 만 mock PR 로 알아본다 —
# 다른 파일이 하나라도 섞이면 일반 코드 PR 이다. PR 제목이 곧 의도로 카드와 비교 화면에 나간다.
LABEL_MOCK = "ui-mock"
MOCK_DIR = "docs/ui-mocks"
MOCK_MARK = re.compile(r"<!-- ui-mock: route=(\S+) name=(\S+)")


def sync_mocks(R, ledger):
    """(판정을 기다리는 제안 {route: "PR 번호 제목; #PR 번호 제목 …"}, 기각된 의도 [{route, title}]). 열린 PR 이 정본이고, 장부는 닫힌 것을
    기억한다. 기다리는 제안은 agent 가 같은 것을 다시 그리지 않게 보여 줄 뿐, 그 화면의 다른 제안을 막지 않는다."""
    rec = ledger.setdefault("ux", {}).setdefault("mocks", {})
    prs = R.gh_json("pr", "list", "--label", LABEL_MOCK, "--state", "open", "--limit", "5000", "--json", "number,title,body") or []
    waiting = {}
    for p in prs:
        m = MOCK_MARK.search(p.get("body") or "")
        if m:
            waiting.setdefault(m.group(1), {})[p["number"]] = p["title"]
    open_now = {p["number"] for p in prs}
    for n, r in rec.items():
        if r.get("state") != "open":
            continue
        if int(n) in open_now:
            waiting.setdefault(r["route"], {}).setdefault(int(n), r["title"])     # 본문을 고쳐 표지가 사라진 PR
            continue
        try:
            st = ((R.gh_json("pr", "view", n, "--json", "state") or {}).get("state") or "").lower()
        except SystemExit:
            st = ""                                        # 못 읽었으면 그대로 둔다 — 열린 것을 기각으로 잘못 적지 않는다
        if st:
            r["state"] = st
    rejected = [{"route": r["route"], "title": r["title"]} for r in rec.values() if r.get("state") == "closed"]
    return {route: "; #".join(f"{n} {title}" for n, title in sorted(ps.items())) for route, ps in waiting.items()}, rejected


def open_mock_pr(R, run, ledger, x):
    import ui_track
    name = ui_track.mock_name(x)
    src = ui_track.mock_dir(Path(run["wt"]), x)
    title = x["title"].strip().splitlines()[0][:100]
    branch = f"ui-mock/{run['day_tag']}-{name}"
    root = fix_tree(run, f"mock-{run['day_tag']}-{name}", run["head"])
    try:
        dest = root / MOCK_DIR / name
        dest.mkdir(parents=True)
        for f in ("current.html", "proposed.html"):
            shutil.copyfile(src / f, dest / f)
        commit_tree(run, root, f"docs(ui-mock): {title}", f"{x.get('why', '').strip()}\n\nRefs #{run['target']}")
        push_branch(root, branch)
    finally:
        drop_tree(root)
    body = "\n".join([f"Refs #{run['target']}", "",
                      f"UI 제안 mock — `{MOCK_DIR}/{name}/` 의 `current.html` 은 지금 화면, `proposed.html` 은 제안하는 화면을 "
                      "같은 가짜 데이터로 다시 그린 것이다. 야간 UI/UX 리뷰가 그렸다.", "",
                      "## 지금 화면", f"`{x.get('route', '')}` — {x.get('felt', '').strip()}", "",
                      "## 근거", x.get("why", "").strip() or "_(없음)_", "",
                      "## 판정 뒤",
                      "- 지금이 낫다 → 이 PR 을 닫는다.",
                      f"- 제안이 낫다 → 이 브랜치에서 화면을 구현하고, 마지막 커밋에서 `{MOCK_DIR}/{name}/` 을 지운다. "
                      "mock 이 남아 있으면 머지되지 않는다.", "",
                      f"<!-- ui-mock: route={x.get('route', '')} name={name} issue={run['target']} -->", PR_FOOTER])
    R.gh("label", "create", LABEL_MOCK, "--color", "C5DEF5",
         "--description", "UI 제안 mock 두 장만 담은 PR — UI 제안 판정자가 판정한다", check=False)
    url = gh_body(R, "pr", "create", "--base", "main", "--head", branch, "--title", title, "--label", LABEL_MOCK,
                  body=body).strip().splitlines()[-1]
    n = url.rstrip("/").rsplit("/", 1)[-1]
    ledger.setdefault("ux", {}).setdefault("mocks", {})[n] = {
        "route": x.get("route", ""), "name": name, "title": title, "issue": run["target"], "branch": branch,
        "opened": now_iso(), "state": "open"}
    return {"url": url, "route": x.get("route", ""), "title": title}


def send_queued(R, target, tries=4, wait=15):
    """outbox 에 남은 코멘트를 올리고 그래도 남은 것을 준다 — 이전 이슈를 닫을지 정하기 전에 부른다. 정한 뒤에 올리던 때는 잠깐의
    503 하나로 이전 이슈가 열린 채 남았다(2026-12-28)."""
    left = lambda: sorted(R.outbox_dir().glob(f"*-{target}.md")) if R.outbox_dir().exists() else []
    for i in range(tries):
        if not left():
            break
        if i:
            time.sleep(wait)
        R.cmd_flush_outbox(argparse.Namespace())
    return left()


def stage_dedup(R, run, ledger):
    wt, head, target, prior, dry = Path(run["wt"]), run["head"], run["target"], run["prior"], run["dry_run"]
    live, hl = build_context(R, run, ledger)
    run["was_open"] = sorted({fp_of(f) for f in live if f["state"] in ("open", "claimed")})
    found_now, reconfirmed = restore_published(R, run)
    members, carry_pool = build_members(R, live, found_now, reconfirmed, blocking(hl, ledger))
    groups, voted = dedup_collect(wt, members, run["dedup"], ledger.setdefault("dedup", {}))
    new_total = sum(len(rec["fresh"]) for rec in run["published"].values())
    n_re = len(reconfirmed)
    merged = []
    dropped, dd = set(), {"sets": len(groups), "carried": 0, "fresh": 0, "handled": 0, "agents": len(run["dedup"])}
    for g in groups:
        k = pick_keeper(members, g, voted)
        kind_k, keeper, _ = members[k]
        others = [i for i in g if i != k]
        fresh_new = [i for i in g if members[i][0] == "fresh" and members[i][1]["new"]]
        if any(members[i][0] != "fresh" for i in g):
            new_total -= len(fresh_new)                     # 이미 있던 문제를 다시 찾은 것 — 새 finding 이 아니다
            if any(members[i][0] == "fresh" for i in g) and any(members[i][0] == "carried" for i in g):
                n_re += 1
        else:
            new_total -= len(fresh_new) - (1 if k in fresh_new else 0)
        if kind_k == "carried" and any(members[i][0] == "fresh" for i in g):
            keeper["anchor"] = head                         # 이번 리뷰가 같은 문제를 head 에서 다시 찾았다
        where = f"`{keeper.get('id', '')}`" + (f" (#{keeper['issue']}, {keeper.get('state')})" if kind_k == "handled" else "")
        also = []
        for i in others:
            kind, f, ident = members[i]
            if kind == "handled":
                continue
            dropped.add(ident)
            also.append(f"`{f['id']}` (#{f['issue']})")
            dd["handled" if kind_k == "handled" else kind] += 1
            if kind == "fresh":
                f["state"] = "duplicate"
                if not dry:
                    R.event(target, "duplicate", f, f"같은 문제: {where} — 이 finding 은 따로 다루지 않는다.")
                    time.sleep(1)
        if kind_k == "carried" and also:
            keeper["block"] = R.set_fields(keeper["block"], {"Also reported as": ", ".join(also)})
        elif any(members[i][0] == "carried" for i in others):   # 이미 올린 블록은 고치지 않는다 — 합친 것은 아래에서 한 번에 적는다
            merged.append(f"- {where} ← {', '.join(also)}")
    if merged and not dry:
        R.post_comment(target, "이전 이슈의 finding 가운데 이번에 올린 것과 같은 문제라 합친 것 — 화살표 왼쪽 하나로 다룬다.\n\n" + "\n".join(merged) + "\n")
    log(f"P5 dedup {dd['sets']} sets by {dd['agents']} agents — dropped carried {dd['carried']}, fresh {dd['fresh']}, "
        f"same as handled {dd['handled']}")
    if not dry:
        save_ledger(ledger)

    # P6 이월 — 이전 실행 이슈의 열린 finding 을 이번 이슈로 옮기고 이전 이슈를 닫는다
    resolved_list = [f for f in live if f["state"] == "resolved"]
    found_now = [nf for nf in found_now if nf["state"] != "duplicate"]
    carried = [f for f in carry_pool if f["state"] in ("open", "claimed") and f"fp:{fp_of(f)}" not in dropped]
    bodies = carry_comments(R, carried, head, R.COMMENT_LIMIT - 500)
    log(f"P6 carry {len(carried)} findings in {len(bodies)} comments; resolved {len(resolved_list)}; close {prior}")
    closed, close_blocked = [], ""
    if not dry:
        q_bodies, q_old = carry_questions(ledger, target, R.COMMENT_LIMIT - 500)
        for b in bodies + q_bodies:
            R.post_comment(target, b)
            time.sleep(1)                                  # 코멘트를 몰아 쓰면 GitHub 의 secondary rate limit 에 걸린다
        queued = send_queued(R, target)
        for q in q_old:                                    # 못 보낸 것은 outbox 가 이어 보낸다
            q["first"], q["issue"] = q.get("first") or q["issue"], target
        if queued:                                         # 이월이 다 올라가지 않았으면 이전 이슈를 닫지 않는다 — 다음 실행이 다시 옮긴다
            close_blocked = f"이번 이슈에 못 올린 코멘트 {len(queued)}개가 outbox 에 남아 이전 이슈를 닫지 않았다"
        else:
            for n in prior:
                mine = [f for f in carried if f["issue"] == n]
                gone = [f for f in resolved_list if f["issue"] == n]
                claims = sorted({f["by"] for f in mine if f["state"] == "claimed" and f["by"]})
                note = (f"<!-- code-review-superseded: #{target} -->\n**#{target} 로 대체됨** — 열린 finding {len(mine)}건을 옮겼고"
                        f" (같은 문제가 이번 리뷰에 다시 나온 것은 새 블록으로), 재확인에서 해결로 판정된 {len(gone)}건은 뺐다."
                        + (f" claim 중이던 사람: {', '.join('@' + c for c in claims)} — #{target} 에서 이어서 claim 한다." if claims else "")
                        + "\n")
                try:
                    R.gh("issue", "close", str(n), "--reason", "not planned", "--comment", note)
                    closed.append(n)
                except SystemExit as e:
                    log(f"  close #{n} failed — {e}")
    ledger["last_head"] = head
    if not dry:
        save_ledger(ledger, final=True)

    # 요약 — 이번 이슈 본문
    rows, drifted = recheck_rows(ledger, head), set(run["drifted"])
    verdicts = [rows[x]["verdict"] for x in drifted if x in rows]
    c = live_cards(ledger, wt)
    summary = {
        "date": run["date"], "head": head, "dry_run": dry, "issue": target, "prior": prior,
        "bundles": run["work"].get("bundles", 0), "areas": run["work"].get("areas", []),
        "area_gaps": run["work"].get("area_gaps", []),
        "hit_cards": run["work"].get("hit_cards", 0), "src_changed": run["work"].get("src_changed", 0),
        "units_done": len(run["published"]), "units_failed": run["failed"],
        "new_findings": new_total, "reconfirmed": n_re, "usage": run["usage"], "agent_jobs": run["agent_jobs"],
        "usage_limit_hit": run["usage_limit_hit"], "minutes": round((time.time() - run["started"]) / 60),
        "recheck": {**{v: verdicts.count(v) for v in VERDICTS}, "decided_total": len(verdicts),
                    "not_decided": len(drifted) - len(verdicts),
                    "unchanged": sum(1 for f in carried if fp_of(f) not in drifted and f.get("anchor") != head)},
        "not_posted": {"false_positive": sum(len(re.findall(r":\W*false-positive", p.read_text(encoding="utf-8")))
                                             for p in (wt / "docs/code_review/validations").glob("*.md")),
                       "twin": sum(x["why"].startswith("이번 실행") for x in run.get("dropped", [])),
                       "handled": sum(x["why"].startswith("사람이") for x in run.get("dropped", []))},
        "questions": len(ledger.get("questions") or {}),
        "dedup": dd, **({"ui": run.get("ux_line")} if run.get("ui") else {}),
        **({"missed": run["missed_line"]} if run.get("missed_line") else {}),
        "carried": len(carried), "resolved_dropped": len(resolved_list), "closed": closed, "close_blocked": close_blocked,
        "ledger": {"cards_checked": sum(1 for v in c.values() if v["status"] == "checked"),
                   "cards_total": run["work"].get("totals", {}).get("cards", 0),
                   "cards_partial": sum(1 for v in c.values() if v["status"] == "partial"),
                   "areas": {k: v.get("at", "") for k, v in ledger.get("areas", {}).items()}}}
    rundir = Path(run["rundir"])
    (rundir / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=1))
    index = render_index(R, found_now + carried, resolved_list, head)
    (rundir / "index.md").write_text(index, encoding="utf-8")
    body = render_summary(summary) + "- **수정 PR** 진행 중\n\n" + index
    if len(body) > 60000:                                  # 이슈 본문 한도(65536) — 색인 끝을 자른다, 전문은 rundir/summary.md
        body = body[:60000].rsplit("\n", 1)[0] + "\n\n_(색인이 길어 잘림)_\n</details>\n"
    (rundir / "summary.md").write_text(body, encoding="utf-8")
    if not dry:
        R.cmd_flush_outbox(argparse.Namespace())
        write_body(R, "issue", "edit", str(target), f"<!-- code-review-nightly: {run['date'][:10]} sha={head} -->\n{body}")
    fix_setup(R, run, ledger)                              # P7 — 수정 PR. 맡길 일은 stage_fix 가 낸다
    if not dry:
        save_ledger(ledger)                                # fix_setup 이 맞춘 수정 PR 의 상태(merged·closed) — 다음 단계는 새 프로세스라 여기서 남긴다
    return "fix", []


# ---------------------------------------------------------------- P7 수정 PR

# finding 하나 = 브랜치 하나 = PR 하나. agent 는 자기 worktree 의 파일만 고치고, commit·push·PR 은 이 스크립트가 한다.
# 낡은 수정 PR(main 과 충돌·CI 실패)은 기계적으로 rebase 하지 않는다 — 그 PR 이 하려던 일이 오늘 main 에서도 뜻이 있는지
# agent 가 보고, 없어졌으면 닫고 있으면 오늘 main 위에서 다시 고친다.
FAIL_CHECK = {"FAILURE", "TIMED_OUT", "STARTUP_FAILURE", "ACTION_REQUIRED", "ERROR"}
FIX_TIMEOUT = 5400
COAUTHOR = "Co-Authored-By: Claude <noreply@anthropic.com>"
PR_FOOTER = "🤖 Generated with [Claude Code](https://claude.com/claude-code)"


def git_at(root, *args, check=True):
    return sh("git", "-C", str(root), *args, check=check)


def commit_author(R, given):
    """`이름 <메일>` — 주지 않으면 git 설정, 그것도 없으면 gh 계정(noreply 메일)."""
    m = re.fullmatch(r"\s*(.+?)\s*<([^>]+)>\s*", given or "")
    if m:
        return m.group(1), m.group(2)
    name, email = git_at(ORIGIN, "config", "user.name", check=False), git_at(ORIGIN, "config", "user.email", check=False)
    if name and email:
        return name, email
    u = R.gh_json("api", "user") or {}
    return u.get("name") or u["login"], f"{u['id']}+{u['login']}@users.noreply.github.com"


def failed_checks(pr):
    out = []
    for c in pr.get("statusCheckRollup") or []:
        if (c.get("conclusion") or c.get("state") or "").upper() in FAIL_CHECK:
            out.append({"name": c.get("name") or c.get("context") or "?", "url": c.get("detailsUrl") or c.get("targetUrl") or ""})
    return out


def open_fix_prs(R):
    q = ("pr", "list", "--label", R.LABEL_FIX, "--state", "open", "--limit", "5000", "--json",
         "number,title,url,headRefName,headRefOid,mergeable,statusCheckRollup,files,body,isCrossRepository")
    prs = R.gh_json(*q) or []
    if any(p.get("mergeable") == "UNKNOWN" for p in prs):
        time.sleep(15)                                     # GitHub 은 충돌 여부를 물어본 뒤에야 계산한다
        prs = R.gh_json(*q) or []
    return prs


def ci_log(R, checks, limit=400):
    """실패한 check 의 로그 끝 — Actions job 이면 `gh run view --log-failed`."""
    parts = []
    for c in checks[:3]:
        m = re.search(r"/actions/runs/(\d+)/job/(\d+)", c["url"])
        text = R.gh("run", "view", m.group(1), "--job", m.group(2), "--log-failed", check=False) if m else ""
        lines = text.splitlines()[-limit:]
        parts.append(f"=== {c['name']} {c['url']}\n" + ("\n".join(lines) if lines else "(로그를 받지 못했다)"))
    return "\n\n".join(parts)


def sync_pr_ledger(R, ledger, open_numbers):
    for n, rec in (ledger.get("prs") or {}).items():
        if rec.get("state") == "open" and int(n) not in open_numbers:
            v = R.gh_json("pr", "view", n, "--json", "state") or {}
            rec["state"] = (v.get("state") or "closed").lower()


def fix_order(fresh, tries=None):
    """전에 고치지 못한 것은 맨 뒤(덜 실패한 것부터)로 — 빼지는 않는다. 그 안에서 심각도가 먼저, 같은 심각도 안에서 이번에 새로 나온 것이 먼저 — 새것을 통째로 앞에 두면 상한이 있는 밤에 이월된 Critical 은
    차례가 오지 않고 쌓이기만 한다(2026-12-25~29 의 수정 PR 50건이 모두 그날 새로 나온 것이었다)."""
    return lambda f: ((tries or {}).get(fp_of(f), 0), SEV_RANK.get(f["sev"], 9), f["id"] not in fresh)


def fix_setup(R, run, ledger):
    """수정 단계의 대기열 — 낡은 수정 PR 손보기가 먼저, 그다음 finding 을 심각도 순으로(fix_order)."""
    o = run["fix_opts"]
    fx = run["fix"] = {"queue": [], "refresh": [], "opened": [], "spun_off": [], "resolved": [], "failed": [], "errors": [],
                       "refreshed": {"redone": [], "closed": [], "rebased": [], "left": []}, "attempted": 0,
                       "pr_files": {}, "stopped": ""}
    if run["dry_run"] or o.get("off"):
        fx["stopped"] = "dry-run" if run["dry_run"] else "--no-fix"
        return
    R.ensure_labels()
    me = (R.gh_json("api", "user") or {}).get("login", "")
    prs = open_fix_prs(R)
    fx["pr_files"] = {str(p["number"]): [f["path"] for f in p.get("files") or []] for p in prs}
    fx["pr_top"] = max((p["number"] for p in prs), default=0)
    sync_pr_ledger(R, ledger, {p["number"] for p in prs})
    for p in prs:
        conflict, failing = p.get("mergeable") == "CONFLICTING", failed_checks(p)
        if not (conflict or failing) or p.get("isCrossRepository"):
            continue
        commits = (R.gh_json("pr", "view", str(p["number"]), "--json", "commits") or {}).get("commits") or []
        logins = {a.get("login") for c in commits for a in c.get("authors") or []}
        if logins - {me}:                                  # 다른 사람이 커밋한 브랜치를 덮어쓰지 않는다
            fx["refreshed"]["left"].append({"pr": p["number"], "why": "다른 사람의 커밋이 있어 건드리지 않음"})
            continue
        fx["refresh"].append({"type": "refresh", "pr": p["number"], "title": p["title"], "url": p["url"],
                              "branch": p["headRefName"], "oid": p["headRefOid"], "conflict": conflict,
                              "checks": failing})
    _, findings, _ = R.load_state(run["target"])
    fresh = {i for rec in run["published"].values() for i in rec["fresh"]}
    tries = ledger.setdefault("fix_attempts", {})
    cands = [f for f in findings if f["state"] == "open"]
    cands.sort(key=fix_order(fresh, tries))
    fx["tried_before"] = [f"{f['id']} ({tries[fp_of(f)]}번)" for f in cands if tries.get(fp_of(f), 0) > 1]
    fx["queue"] = [{"type": "fix", "id": f["id"], "fp": fp_of(f), "event_fp": f["fp"], "path": f.get("path") or "", "sev": f["sev"],
                    "fresh": f["id"] in fresh} for f in cands]
    log(f"P7 fix PRs open {len(prs)} (stale to look after {len(fx['refresh'])}), candidates {len(cands)} "
        f"({sum(1 for q in fx['queue'] if q['fresh'])} new tonight), failed before {len(fx['tried_before'])}")


def clock_ahead(hhmm, now=None):
    """다음에 올 그 시각(KST)의 ISO 문자열 — 23:30 에 시작한 실행의 08:00 은 내일이다."""
    now = now or datetime.now(KST)
    h, m = map(int, hhmm.split(":"))
    at = now.replace(hour=h, minute=m, second=0, microsecond=0)
    return (at if at > now else at + timedelta(days=1)).isoformat()


AGENTS_PER_SLOT = 4


def default_agents():
    """함께 도는 수정 agent 의 수 — 빌드 자리 하나에 넷. 2026-12-30 의 수정 114건은 하나에 빌드가 3.8분, 읽고 쓰는 것이 4.6분이었다: 둘 남짓이면
    자리 하나가 쉬지 않고, 나머지는 빌드가 몰리거나 결과를 기록하는 동안의 여유다. 더 늘리면 빌드 줄만 길어진다."""
    return AGENTS_PER_SLOT * build.slots()


CHECKS_WAITING, HELD_MINUTES = 20, 10


def checks_waiting(R):
    """CI 검사가 끝나지 않은 열린 수정 PR 의 수. 읽지 못하면 0 — 세지 못했다고 수정을 멈추지 않는다."""
    try:
        prs = R.gh_json("pr", "list", "--label", "code-review-fix", "--state", "open", "--limit", "300", "--json", "number,statusCheckRollup") or []
    except (Exception, SystemExit) as e:                   # gh 가 실패하면 review.gh 는 SystemExit 을 낸다
        log(f"  CI 를 기다리는 수정 PR 을 세지 못함 — {e}")
        return 0
    return sum(1 for p in prs if any((c.get("status") or c.get("state")) not in ("COMPLETED", "SUCCESS", "FAILURE", "ERROR")
                                     for c in p.get("statusCheckRollup") or []))


def held_by_checks(R, run):
    """CI 줄이 길면 새 수정을 내지 않는다 — 2026-12-31 아침 한 시간에 수정 PR 59건을 열어 검사는 15~20건만 끝났고, 다른 PR 의 검사가 47분까지 기다렸다."""
    limit = run["fix_opts"].get("checks")
    limit = CHECKS_WAITING if limit is None else limit     # 이 옵션이 없던 때 시작한 실행도 기본값을 따른다
    n = checks_waiting(R) if limit else 0
    run["fix"]["waits"] = f"수정 PR {n}건이 CI 검사를 기다림 (기준 {limit}건)" if limit and n >= limit else ""
    return run["fix"]["waits"]


def fix_tree(run, name, base):
    root = Path(run["rundir"]) / "fix" / name
    if root.exists():
        git_at(ORIGIN, "worktree", "remove", "--force", str(root), check=False)
        shutil.rmtree(root, ignore_errors=True)
    git_at(ORIGIN, "worktree", "prune")
    git_at(ORIGIN, "worktree", "add", "-q", "-f", "-B", f"nightly/{name}", str(root), base)
    (root / "docs/code_review/fix").mkdir(parents=True, exist_ok=True)
    return root


def drop_tree(root):
    git_at(ORIGIN, "worktree", "remove", "--force", str(root), check=False)
    shutil.rmtree(root, ignore_errors=True)
    git_at(ORIGIN, "branch", "-q", "-D", f"nightly/{root.name}", check=False)     # 밀어 올린 것은 원격 브랜치에 있다


def release_settled_files(R, fx):
    """실행 중에 merge·닫힌 수정 PR 의 파일을 pr_files 에서 뺀다 — 빼지 않으면 그 파일을 가리키는 후보가 밤새 막힌다(#7747)."""
    if not fx["pr_files"]:
        return
    out = R.gh("pr", "list", "--label", R.LABEL_FIX, "--state", "open", "--limit", "5000", "--json", "number",
               check=False)
    try:
        open_now = {str(p["number"]) for p in json.loads(out)}
    except (ValueError, TypeError, KeyError):
        return                                             # 못 읽으면 막아 둔 그대로 — 충돌을 무릅쓰지 않는다
    # 목록은 검색 색인이라 방금 연 PR 이 빠져 있을 수 있다 — 하나씩 열려 있지 않음을 확인한 것만 푼다
    for n in [n for n in fx["pr_files"] if n not in open_now]:
        try:
            state = json.loads(R.gh("pr", "view", n, "--json", "state", check=False)).get("state")
        except (ValueError, AttributeError):
            continue
        if state in ("MERGED", "CLOSED"):
            fx["pr_files"].pop(n)


def superseded(R, run):
    """더 새 실행이 이 이슈를 닫고 finding 을 옮겨 갔는가 — 그 뒤로도 고르면 두 실행이 같은 것을 심각한 것부터 함께 고친다."""
    return (R.gh_json("issue", "view", str(run["target"]), "--json", "state") or {}).get("state") == "CLOSED"


def earlier_runs(R, run):
    """이월해 온 이전 이슈에서 아직 도는 실행이 하고 있는 일 → ({claim 이 살아 있는 지문}, {고친 지문: 적은 말}). 앞의 실행은 이슈가 닫힌 뒤에도
    맡긴 수정을 끝까지 기록한다. 이슈가 그대로면 다시 읽지 않는다."""
    seen, claimed, done = run["fix"].setdefault("earlier", {}), set(), {}
    for n in map(str, run.get("prior") or []):
        at = (R.gh_json("issue", "view", n, "--json", "updatedAt") or {}).get("updatedAt")
        if n not in seen or seen[n]["at"] != at or seen[n]["claimed"]:      # claim 은 이슈가 그대로여도 시간이 지나면 풀린다
            _, findings, _ = R.load_state(int(n))
            seen[n] = {"at": at, "claimed": [fp_of(f) for f in findings if f["state"] == "claimed"],
                       "done": {fp_of(f): f["note"] for f in findings if f["state"] == "done"}}
        claimed.update(seen[n]["claimed"])
        done.update(seen[n]["done"])
    return claimed, done


def drop_done_earlier(R, run, done):
    """이전 이슈에서 그사이 고쳐진 후보를 뺀다. 그 PR 이 열려 있으면 그것이 고치는 파일도 막는다 — fix_setup 뒤에 열린 것은 pr_files 에 없다."""
    fx, seen = run["fix"], run["fix"].setdefault("earlier_prs", [])
    was_open = set(run.get("was_open") or [])              # 이월할 때 이미 done 이던 것이 다시 나왔으면 되살아난 것이라 고친다(blocking)
    for q in [q for q in fx["queue"] if q["fp"] in done and q["fp"] in was_open]:
        R.event(run["target"], "done", {"id": q["id"], "fp": q.get("event_fp") or q["fp"]}, done[q["fp"]])
        fx["queue"].remove(q)
    for n in {n for note in done.values() for n in re.findall(r"/pull/(\d+)", note)} - set(seen):
        seen.append(n)
        if int(n) > fx.get("pr_top", float("inf")):
            pr = R.gh_json("pr", "view", n, "--json", "state,files") or {}
            if pr.get("state") == "OPEN":
                fx["pr_files"][n] = [f["path"] for f in pr.get("files") or []]


def since_review(R, f, base):
    """finding 이 가리킨 곳이 확인한 뒤로 바뀌었으면 그 사이의 commit 을 적은 글 — 이미 고쳐진 것을 agent 가 먼저 알아보게. 바뀌지 않았으면 빈 글.
    2026-12-31 의 수정 72건에서 이미 해결돼 있던 둘은 모두 바뀐 11건에 있었다."""
    d = R.drift(f, base)
    if d["class"] in ("current", "unknown"):
        return ""
    commits = git_at(ORIGIN, "log", "--format=- `%h` %s", "-20", f"{d['anchor']}..{base}", "--", *d["changed"], check=False)
    return ("\n**The place this finding names changed after it was confirmed.** Before anything else read what these commits did to it "
            f"(`git show <sha> -- <file>`):\n\n{commits}\n\nWhen one of them already made the claim untrue, write `resolved` with that commit "
            "as the grounds and stop: no edit, no build.\n") if commits else ""


def fix_fill(R, run):
    """빈 자리를 다음 후보로 채운다 → 새로 맡길 일. 도는 수정은 run["jobs"] 에 있다. claim 은 자리에 넣을 때 잡아 한 시간 만료 안에 판정을 쓴다."""
    fx, o, running = run["fix"], run["fix_opts"], run["jobs"]
    fx["waits"] = ""                                       # fx["held"] 는 사람이 정할 초안의 목록이다
    if fx["stopped"]:
        return []
    if o.get("until") and datetime.now(KST) >= datetime.fromisoformat(o["until"]):
        fx["stopped"] = f"{o['until'][11:16]} 까지만 수정 — 남은 후보 {len(fx['queue'])}건은 다음 실행이 심각한 것부터 이어서"
        return []
    if run.get("usage_limit_hit"):
        fx["stopped"] = f"사용 한도에 닿음 — 남은 후보 {len(fx['queue'])}건은 다음 실행이 이어서"
        return []
    room = (o["wave"] or default_agents()) - len(running)
    if room <= 0:
        return []
    if superseded(R, run):
        fx["stopped"] = f"더 새 실행이 이 이슈를 닫고 이어받음 — 남은 후보 {len(fx['queue'])}건은 그 실행이 고친다"
        return []
    if (fx["refresh"] or fx["queue"]) and held_by_checks(R, run):
        log(f"P7 held: {fx['waits']} — {len(running)} running, {len(fx['queue'])} waiting")
        return []
    release_settled_files(R, fx)
    claimed, done = earlier_runs(R, run)
    drop_done_earlier(R, run, done)
    picks = []
    while fx["refresh"] and len(picks) < room:
        picks.append(fx["refresh"].pop(0))
    busy = {moved.was(x) for files in fx["pr_files"].values() for x in files}
    busy |= {moved.was(j["item"]["path"]) for j in running if j["kind"] == "fix"}
    rest = []
    for q in fx["queue"]:
        if len(picks) < room and q["fp"] not in claimed and moved.was(q["path"]) not in busy:   # 열린 PR·도는 수정이 고치는 파일은 그것이 끝난 뒤에
            picks.append(q)
            busy.add(moved.was(q["path"]))
        else:
            rest.append(q)
    fx["queue"] = rest
    if not picks:
        if not running:                                    # 도는 것이 있으면 그것이 끝나며 파일이 풀릴 수 있다
            fx["stopped"] = "남은 후보 없음" if not rest else f"남은 후보 {len(rest)}건이 모두 열린 PR 이 고치는 파일을 가리킴"
        return []
    git_at(ORIGIN, "fetch", "-q", "origin", "main")
    base = git_at(ORIGIN, "rev-parse", "origin/main")
    fixes = [q for q in picks if q["type"] == "fix"]
    if fixes:
        nonces = {}
        for q in fixes:
            nonces[q["id"]] = hashlib.sha1(os.urandom(16)).hexdigest()[:8]
            R.event(run["target"], "claim", {"id": q["id"], "fp": q.get("event_fp") or q["fp"]}, f"**Claimed** `{q['id']}` — 야간 수정",
                    f"nonce={nonces[q['id']]}")
        time.sleep(3)
        _, findings, _ = R.load_state(run["target"])
        by = {f["id"]: f for f in findings}
        for q in fixes:
            f = by.get(q["id"])
            if not f or f.get("claim_nonce") != nonces[q["id"]]:   # 사람이 먼저 잡았다
                picks.remove(q)
                fx["errors"].append(f"claim {q['id']}: " + (f"@{f['by']} 이 먼저 잡았다" if f and f.get("by") else "claim 이 읽히지 않는다"))
                log(f"  {fx['errors'][-1]}")
                continue
            q.update(claim=nonces[q["id"]], fp_full=f["fp"], title=f["title"], block=f["block"], since=since_review(R, f, base))
        fx["attempted"] += sum(1 for q in picks if q["type"] == "fix")
    jobs = []
    for q in picks:
        name = q["claim"] if q["type"] == "fix" else f"pr{q['pr']}"
        root = fix_tree(run, name, base)
        if q["type"] == "fix":
            branch = f"code-review/{run['target']}-{q['claim']}"
            text = R.fill((SKILL_DIR / "prompts/fix.md").read_text(encoding="utf-8"),
                          {"base": base, "issue": str(run["target"]), "id": q["id"], "block": q["block"].rstrip(), "since": q["since"],
                           "guide": (SKILL_DIR / "fixing.md").read_text(encoding="utf-8").split("\n", 1)[1].strip()})
        else:
            branch = q["branch"]
            ref = f"refs/nightly/pr/{q['pr']}"
            git_at(ORIGIN, "fetch", "-q", "origin", f"+refs/pull/{q['pr']}/head:{ref}")
            mb = git_at(ORIGIN, "merge-base", "origin/main", ref, check=False) or f"{ref}~1"
            (root / "docs/code_review/fix/pr.diff").write_text(git_at(ORIGIN, "diff", mb, ref) + "\n", encoding="utf-8")
            if q["checks"]:
                (root / "docs/code_review/fix/ci.log").write_text(ci_log(R, q["checks"]) + "\n", encoding="utf-8")
            body = (R.gh_json("pr", "view", str(q["pr"]), "--json", "body") or {}).get("body", "")
            why = " · ".join(x for x in ("main 과 충돌" if q["conflict"] else "",
                                         f"CI 실패 ({', '.join(c['name'] for c in q['checks'])})" if q["checks"] else "") if x)
            text = R.fill((SKILL_DIR / "prompts/refresh.md").read_text(encoding="utf-8"),
                          {"base": base, "pr": str(q["pr"]), "title": q["title"], "body": body.strip(), "why": why,
                           "ci": "`docs/code_review/fix/ci.log` holds the failing checks' log tails." if q["checks"]
                                 else "CI did not fail; only the merge conflicts."})
        text = text.replace("python3 .claude/skills/quvi-review/build.py", f"python3 {SKILL_DIR}/build.py")   # worktree 의 main 이 아니라 이 실행의 판
        prompt = root / "docs/code_review/fix/prompt.md"
        prompt.write_text(text, encoding="utf-8")
        jobs.append({"kind": q["type"], "id": name, "prompt": str(prompt), "root": str(root), "branch": branch,
                     "base": base, "out": str(root / "docs/code_review/fix/result.json"), "item": q})
    log(f"P7 {len(running)} running, {len(fx['queue'])} waiting, new: " + ", ".join(f"{j['kind']} {j['item'].get('id') or '#' + str(j['item']['pr'])}" for j in jobs))
    return jobs


def changed_files(root):
    # git_at 은 출력의 앞 공백을 지운다 — 첫 줄 " M docs/…" 이 "M docs/…" 가 되어 첫 파일의 첫 글자가 잘렸다. 여기서는 그대로 읽는다
    out = subprocess.run(["git", "-C", str(root), "-c", "core.quotePath=false", "status", "--porcelain", "-uall"], capture_output=True, text=True)
    if out.returncode != 0:
        raise SystemExit(f"git status failed in {root}: {out.stderr.strip()[:200]}")
    paths = [l[3:].split(" -> ")[-1].strip('"') for l in out.stdout.splitlines() if l.strip()]
    return [p for p in paths if p.rsplit("/", 1)[-1] != "node_modules"]


def commit_tree(run, root, subject, body):
    name, email = run["fix_opts"]["author"]
    # build.py 가 건 node_modules 링크는 빌드가 강제로 끊기면 남는다. .gitignore 의 `node_modules/` 는 폴더만 거르고 링크는 거르지 않는다
    git_at(root, "add", "-A", "--", ".", ":(exclude,glob)**/node_modules")
    sh("git", "-C", str(root), "-c", f"user.name={name}", "-c", f"user.email={email}", "commit", "-q",
       "-m", f"{subject}\n\n{body.strip()}\n\n{COAUTHOR}\n")
    return git_at(root, "rev-parse", "HEAD")


def push_branch(root, branch, lease=None):
    args = ["push", "-q"] + ([f"--force-with-lease=refs/heads/{branch}:{lease}"] if lease else []) + \
           ["origin", f"HEAD:refs/heads/{branch}"]
    r = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True, env=_env())
    if r.returncode != 0:
        raise SystemExit(f"push {branch} failed: {r.stderr.strip()[:300]}")


def checked_lines(res):
    ran = [f"- {x}" for x in res.get("tests_run") or []] or ["- (돌린 테스트 없음)"]
    nrun = [f"- {x}" for x in res.get("not_run") or []]
    return "\n".join(ran + (["", "확인하지 못한 것:"] + nrun if nrun else []))


def gh_body(R, *args, body):
    with R.tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as f:
        f.write(body)
        path = f.name
    try:
        return R.gh(*args, "--body-file", path)
    finally:
        os.unlink(path)


def open_fix_pr(R, branch, title, body, draft, wait=15):
    """수정 PR 을 연다. gh 는 PR 을 만든 뒤 따로 라벨을 붙인다 — 그 사이의 503 은 라벨도 기록도 없는 PR 을 남겼다(2026-12-30 #13255).
    실패하면 그 브랜치의 PR 이 섰는지 보고, 섰으면 라벨을 마저 붙이고, 없으면 한 번 더 연다."""
    for last in (False, True):
        try:
            return gh_body(R, "pr", "create", "--base", "main", "--head", branch, "--title", title,
                           "--label", R.LABEL_FIX, *(["--draft"] if draft else []), body=body).strip().splitlines()[-1]
        except SystemExit:
            time.sleep(wait)
            made = R.gh_json("pr", "list", "--head", branch, "--state", "open", "--json", "url")
            if made:
                R.gh("api", f"repos/{{owner}}/{{repo}}/issues/{made[0]['url'].rsplit('/', 1)[-1]}/labels", "-f", f"labels[]={R.LABEL_FIX}")
                return made[0]["url"]
            if last:
                raise


def register_left(R, run, j, text, url, state):
    """수정하다 확인했지만 이 PR 에 담지 않은 spec 위반(left.md)을 이슈에 finding 으로 올린다 — PR 본문에만 적으면 머지와 함께 잊힌다.
    이미 이슈에 있는 것과 같은 문제는 올리지 않는다. 없는 파일을 가리키면 그렇다고 적어 올린다. 올린 id 를 준다."""
    new = []
    for f in R.parse_findings(text):
        if not f["title"]:
            continue
        lost = not f["path"] or not (Path(j["root"]) / moved.here(j["root"], f["path"])).is_file()
        if any(R.same_finding(o, f, strict=True) for o in [*state.values(), *new]):
            continue
        fid = f"left_{j['id']}_{len(new) + 1:03d}"
        f["block"] = R.set_fields(f["block"], {"ID": f"`{fid}`", "Reviewed at": f"`{j['base']}`",
                                                **({"Path": "이 파일을 찾지 못했다 — 자리를 확인한다"} if lost else {})})
        f["fields"].update({"First reported": url, "Reviewed at": f"`{j['base']}`"})
        f.update(id=fid, fp=R.fingerprint(f["cat"], f["path"], f["spec"], f["title"]), issue=run["target"], unit_key=f"left_{j['id']}",
                 anchor=j["base"])
        new.append(f)
    for b in carry_comments(R, new, j["base"], R.COMMENT_LIMIT - 500) if new else []:
        R.post_comment(run["target"], re.sub(r"^## 이월 .*", f"## 수정하다 더 찾은 finding — {url}", b, count=1))
    state.update({f["id"]: {**f, "state": "open"} for f in new})
    return [f["id"] for f in new]


def held_by_finding(block):
    """finding 이 스스로 사람을 부르는 까닭 — 수정 PR 은 봇이 머지하므로 초안으로 연다. 없으면 빈 글."""
    worth = re.search(r"^- \*\*Worth\*\*:\W*(wide-info|screen-on-sentence)", block, re.M)
    return " ".join(filter(None, [
        {"wide-info": "고치는 곳이 넓고 얻는 것은 작다(worth.md §1). 할 만한지 사람이 본 뒤에 연다.",
         "screen-on-sentence": "근거가 문장뿐인데 사람이 쓰는 화면을 바꾼다(worth.md §2). 화면을 보고 정한 뒤에 연다."}[worth.group(1)] if worth else "",
        "같은 finding 의 앞선 수정 PR 이 머지 없이 닫혔다. 닫은 까닭을 본 뒤에 연다." if re.search(r"^- \*\*Fix PR closed\*\*:", block, re.M) else ""]))


def record_fix(R, run, ledger, j, res, state):
    fx, q, root, target = run["fix"], j["item"], Path(j["root"]), run["target"]
    f = state.get(q["id"])
    if not f or f.get("claim_nonce") != q["claim"] or f["state"] not in ("open", "claimed"):
        fx["errors"].append(f"{q['id']}: claim 을 잃어 결과를 버림")       # 한 시간 넘게 걸려 다른 대화가 잡았다
        return
    status, files = res.get("status"), changed_files(root)
    ns = lambda **kw: argparse.Namespace(issue=str(target), id=q["id"], **kw)
    if status == "fixed" and files:
        title = (res.get("title") or f"fix: {q['title']}").strip().splitlines()[0][:100]
        sha = commit_tree(run, root, title, f"{res.get('summary', '').strip()}\n\nFinding: {q['id']}\nRefs #{target}")
        push_branch(root, j["branch"])
        remainder = (res.get("remainder") or "").strip()
        # 누가 까닭을 적고 일부러 바꾼 것을 되돌리는 수정은 초안으로 연다 — 수정 PR 은 봇이 머지하는데, 이것은 사람이 고를 일이다
        undoes, hold = (str(res.get(k) or "").strip() for k in ("undoes", "hold"))
        if not hold and any("/db/changelog/" in x for x in files):
            hold = "DB 변경(changeset)이 들어 있다. 배포되면 되돌리기 어려우니 실제 DBMS 에서 돌려 보고 버전 번호를 본 뒤에 연다."
        hold = " ".join(filter(None, [hold, held_by_finding(q["block"])]))
        draft = " ".join(filter(None, [
            f"일부러 한 변경({undoes})을 되돌린다. 코드를 되돌릴지 spec 을 고칠지 사람이 정한 뒤에 연다." if undoes else "", hold]))
        body = "\n".join([f"Refs #{target}", "",
                          *([f"> **초안** — {' '.join(draft.split())}", ""] if draft else []),
                          "## Finding",
                          f"`{q['id']}` ({q['sev'].capitalize()}) — 야간 리뷰가 찾고 야간 수정이 고쳤다.", "",
                          "<details><summary>finding 원문</summary>", "", q["block"].rstrip(), "", "</details>", "",
                          "## 변경", res.get("summary", "").strip(), "",
                          *(["## 남긴 것", remainder, ""] if remainder else []),
                          "## 확인", checked_lines(res), "",
                          f"<!-- code-review-fix: {q['id']} fp={q['fp']} issue={target} -->", PR_FOOTER])
        url = open_fix_pr(R, j["branch"], title, body, bool(draft))
        if draft:
            fx.setdefault("held", []).append(f"{url} — {' '.join(hold.split()) or undoes + ' 을 되돌림'}")
        R.event(target, "done", f, f"**Fixed** `{q['id']}`: {url} {sha[:10]} — {title} (야간 수정)")
        n = url.rstrip("/").rsplit("/", 1)[-1]
        ledger.setdefault("prs", {})[n] = {"id": q["id"], "fp": q["fp"], "issue": target, "branch": j["branch"],
                                           "opened": now_iso(), "state": "open", "files": files}
        fx["opened"].append(url)
        fx["pr_files"][n] = files
    elif status == "resolved" and res.get("note"):
        with contextlib.redirect_stdout(io.StringIO()):
            R.cmd_recheck_record(ns(verdict="resolved", at=None, note=res["note"], block=None))
        fx["resolved"].append(q["id"])
        url = f"`{q['id']}` 는 이미 해결됨"
    else:
        # 야간 수정은 finding 을 이슈로 빼지 않는다 — spinoff 를 써 온 결과는 실패로 세고 claim 을 돌려준다
        why = ("spinoff 는 받지 않음 (PR 로 고쳐야 함): " + (res.get("note") or "")) if status == "spinoff" else (
            res.get("note") or ("결과 파일 없음" if not res else "고친 파일 없음" if status == "fixed" else status))
        with contextlib.redirect_stdout(io.StringIO()):
            R.cmd_release(ns(claim=q["claim"]))
        tries = ledger.setdefault("fix_attempts", {})
        tries[q["fp"]] = tries.get(q["fp"], 0) + 1
        fx["failed"].append(f"{q['id']}: {why}"[:300])
        url = f"`{q['id']}` 는 고치지 못함"
    left = root / "docs/code_review/fix/left.md"             # 고쳤든 이미 해결됐든, 읽다가 확인한 것은 남긴다
    if left.is_file():
        ids = register_left(R, run, j, left.read_text(encoding="utf-8"), url, state)
        fx.setdefault("left", []).extend(ids)
        fx["queue"][:0] = [{"type": "fix", "id": i, "fp": state[i]["fp"], "event_fp": state[i]["fp"], "path": state[i]["path"],
                            "sev": "critical", "fresh": True} for i in ids if state[i]["sev"] == "critical"]   # 나머지는 다음 실행이 줄 세운다


def record_refresh(R, run, ledger, j, res):
    fx, q, root = run["fix"], j["item"], Path(j["root"])
    n, status, reason = str(q["pr"]), res.get("status"), (res.get("reason") or "").strip()
    rec = (ledger.get("prs") or {}).get(n)
    if status == "close" and reason:
        gh_body(R, "pr", "close", n, "--delete-branch", "--comment",
                body=f"**야간 수정이 닫음** — 이 PR 이 하려던 일이 오늘 main(`{j['base'][:10]}`)에서는 뜻이 없다.\n\n{reason}\n")
        fx["pr_files"].pop(n, None)
        fx["refreshed"]["closed"].append(q["pr"])
        if rec:
            rec["state"] = "closed-obsolete"
    elif status == "redone" and changed_files(root):
        sha = commit_tree(run, root, q["title"], f"{res.get('summary', '').strip()}\n\n#{n} 를 main {j['base'][:10]} 위에서 다시 고쳤다.")
        push_branch(root, j["branch"], lease=q["oid"])
        gh_body(R, "pr", "comment", n, body=f"**야간 수정이 다시 고침** — main `{j['base'][:10]}` 위에서 같은 의도로 새로 고쳤다"
                f" (`{sha[:10]}`, 이전 커밋은 덮어씀).\n\n{reason}\n\n{res.get('summary', '').strip()}\n\n## 확인\n{checked_lines(res)}\n")
        fx["refreshed"]["redone"].append(q["pr"])
    elif status == "unrelated" and not q["conflict"]:
        git_at(root, "reset", "-q", "--hard", f"refs/nightly/pr/{q['pr']}")
        name, email = run["fix_opts"]["author"]
        if subprocess.run(["git", "-C", str(root), "-c", f"user.name={name}", "-c", f"user.email={email}", "rebase", "-q",
                           j["base"]], capture_output=True).returncode != 0:
            git_at(root, "rebase", "--abort", check=False)
            fx["refreshed"]["left"].append({"pr": q["pr"], "why": "CI 실패가 PR 탓이 아니라고 봤으나 rebase 가 안 됨"})
            return
        if git_at(root, "rev-parse", "HEAD") == q["oid"]:
            fx["refreshed"]["left"].append({"pr": q["pr"], "why": f"CI 실패가 PR 탓이 아님 — main 이 고쳐지면 다시 돌린다: {reason}"[:300]})
            return
        push_branch(root, j["branch"], lease=q["oid"])
        gh_body(R, "pr", "comment", n, body=f"**야간 수정이 rebase 함** — CI 실패가 이 PR 탓이 아니라고 봐서 커밋을 그대로 main "
                f"`{j['base'][:10]}` 위로 옮겨 CI 를 다시 돌린다.\n\n{reason}\n")
        fx["refreshed"]["rebased"].append(q["pr"])
    else:
        fx["refreshed"]["left"].append({"pr": q["pr"], "why": (reason or res.get("note") or "결과 없음")[:300]})


def ended_jobs(run):
    """이번에 거둘 일 — `next` 에 적어 준 것. 적지 않았으면 결과 파일을 쓴 것만: 아직 도는 agent 의 worktree 를 걷지 않는다."""
    named = run.pop("ended", None)
    if named is not None:
        return [j for j in run["jobs"] if j["id"] in named]
    return [j for j in run["jobs"] if Path(j["out"]).exists()]


def stage_fix(R, run, ledger):
    fx, ended = run["fix"], ended_jobs(run)
    if ended:
        state = {}
        if any(j["kind"] == "fix" for j in ended):
            _, findings, _ = R.load_state(run["target"])
            state = {f["id"]: f for f in findings}
        for j in ended:
            wrote = Path(j["out"]).exists()
            try:
                res = json.loads(Path(j["out"]).read_text(encoding="utf-8")) if wrote else {}
            except ValueError:
                res = {}
            try:
                if j["kind"] == "fix":
                    record_fix(R, run, ledger, j, res if isinstance(res, dict) else {}, state)
                else:
                    record_refresh(R, run, ledger, j, res if isinstance(res, dict) else {})
            except (Exception, SystemExit) as e:           # 하나가 실패해도 나머지는 기록한다
                fx["errors"].append(f"{j['kind']} {j['id']}: {e}"[:300])
                log(f"  {j['kind']} {j['id']} failed — {e}")
            finally:
                run["agent_jobs"] += wrote
                run["jobs"].remove(j)
                save_run(run)                              # 여기서 끊겨도 기록한 것을 다시 기록하지 않는다
                drop_tree(Path(j["root"]))
        save_ledger(ledger)
        log(f"P7 so far: PR {len(fx['opened'])}, spun off {len(fx['spun_off'])}, resolved {len(fx['resolved'])}, "
            f"failed {len(fx['failed'])}; stale PRs redone {len(fx['refreshed']['redone'])}, closed "
            f"{len(fx['refreshed']['closed'])}, rebased {len(fx['refreshed']['rebased'])}")
    jobs = run["jobs"] + fix_fill(R, run)
    if jobs or run["fix"].get("waits"):                   # 기다리는 것은 끝난 것이 아니다 — 도는 일이 없어도 단계는 이어진다
        return "fix", jobs
    finish(R, run, ledger)
    return "done", []


def render_fix(fx):
    if fx.get("stopped") in ("dry-run", "--no-fix"):
        return f"- **수정 PR** 돌지 않음 ({fx['stopped']})\n"
    rf = fx["refreshed"]
    lines = [f"- **수정 PR** 새로 연 것 {len(fx['opened'])}건 · 별도 이슈 {len(fx['spun_off'])}건 · 이미 해결 {len(fx['resolved'])}건 · "
             f"실패 {len(fx['failed'])}건 — 멈춘 까닭: {fx['stopped'] or '?'}",
             f"- **낡은 수정 PR** 다시 고침 {len(rf['redone'])} · 닫음 {len(rf['closed'])} · rebase {len(rf['rebased'])} · "
             f"그대로 둠 {len(rf['left'])}"]
    if fx["opened"]:
        lines += ["", "<details><summary>이번에 연 수정 PR</summary>", "", *[f"- {u}" for u in fx["opened"]], "", "</details>"]
    if fx.get("left"):
        lines += ["", f"수정하다 더 찾아 이슈에 올린 finding {len(fx['left'])}건"]
    if fx.get("held"):
        lines += ["", "**사람이 정할 초안**", "", *[f"- {x}" for x in fx["held"]]]
    if fx["failed"] or fx["errors"] or rf["left"]:
        lines += ["", "<details><summary>못 한 것</summary>", "", *[f"- {x}" for x in fx["failed"] + fx["errors"]],
                  *[f"- #{x['pr']} — {x['why']}" for x in rf["left"]], "", "</details>"]
    return "\n".join(lines) + "\n"


def finish(R, run, ledger):
    """요약을 다시 쓴다 — dedup 단계가 쓴 요약에 수정 단계의 결과를 더해 이슈 본문을 갈아 쓴다."""
    rundir, fx = Path(run["rundir"]), run["fix"]
    summary = json.loads((rundir / "summary.json").read_text(encoding="utf-8"))
    summary["minutes"] = round((time.time() - run["started"]) / 60)
    summary["agent_jobs"] = run["agent_jobs"]
    summary["held"] = fx.get("held", [])
    summary["fix"] = {k: fx[k] for k in ("opened", "spun_off", "resolved", "failed", "errors", "refreshed", "attempted",
                                         "stopped")}
    (rundir / "summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=1))
    index = (rundir / "index.md").read_text(encoding="utf-8")
    body = render_summary(summary) + render_fix(fx) + "\n" + index
    if len(body) > 60000:
        body = body[:60000].rsplit("\n", 1)[0] + "\n\n_(색인이 길어 잘림)_\n</details>\n"
    (rundir / "summary.md").write_text(body, encoding="utf-8")
    if not run["dry_run"]:
        save_ledger(ledger, final=True)
        R.cmd_flush_outbox(argparse.Namespace())
        write_body(R, "issue", "edit", str(run["target"]), f"<!-- code-review-nightly: {run['date'][:10]} sha={run['head']} -->\n{body}")
    log(f"P7 done — PR {len(fx['opened'])} opened, stopped: {fx['stopped']}")


STAGES = {"recheck": stage_recheck, "review": stage_review, "validate": stage_validate, "ux": stage_ux, "dedup": stage_dedup,
          "fix": stage_fix}


def advance(R, run, ledger, collect_now):
    """collect_now: 부른 쪽이 맡긴 일을 다 돌렸다 — 지금 단계의 결과를 거둔다(결과를 안 쓴 일은 실패로 친다).
    그 뒤로는 맡길 일이 생기는 단계에서 멈추고, 맡길 일이 없는 단계는 바로 넘긴다."""
    while run["stage"] != "done":
        # 맡길 일이 없어도 CI 를 기다리는 중이면 멈춘다 — 멈추지 않으면 줄이 줄 때까지 몇 초마다 GitHub 에 다시 묻는다
        waits = run["stage"] == "fix" and run["fix"].get("waits")
        if (run["jobs"] or waits) and not collect_now:
            break
        if run["stage"] != "fix":                          # 수정은 거둔 것만 stage_fix 가 센다
            run["agent_jobs"] += len(run["jobs"]) - len(pending(run))
        run["stage"], run["jobs"] = STAGES[run["stage"]](R, run, ledger)
        save_run(run)
        collect_now = False
    print_jobs(run)
    for j in run["jobs"]:
        j["given"] = True
    save_run(run)


def cmd_next(a):
    with run_lock(wait=True):                              # 수정이 잇달아 끝나면 앞의 next 가 아직 돈다
        run = load_run()
        if a.ended and run["stage"] == "fix":
            unknown = set(a.ended) - {j["id"] for j in run["jobs"]}
            if unknown:
                log(f"not running (recorded before, or a wrong id): {' '.join(sorted(unknown))}")
            run["ended"] = sorted(set(a.ended) - unknown)
        if a.fix_wave:
            run["fix_opts"]["wave"] = a.fix_wave
        if a.fix_checks is not None:
            run["fix_opts"]["checks"] = a.fix_checks
        advance(review_module(run["wt"]), run, load_ledger(), collect_now=True)


def cmd_jobs(a):
    print_jobs(load_run(), every=True)


def cmd_run(a):
    """cron·CI — 서브에이전트가 없는 곳에서는 같은 단계를 claude -p 로 돌린다."""
    if not shutil.which("claude"):
        raise SystemExit("P0: claude not found")
    a.fix_wave = a.fix_wave or a.concurrency                # 맡길 수 있는 것보다 많이 claim 해 두지 않는다
    cmd_start(a)
    with ThreadPoolExecutor(a.concurrency) as ex:
        going, pool, spent = {}, None, {}
        while True:
            run = load_run()
            if run["stage"] == "done":
                break
            pool = pool or Pool(Path(run["wt"]), Path(run["rundir"]))
            for j in pending(run):
                if j["id"] not in {x["id"] for x in going.values()} and not pool.stop.is_set() and not run["usage_limit_hit"]:
                    kw = {"timeout": FIX_TIMEOUT, "root": j["root"]} if j.get("root") else {}
                    going[ex.submit(pool.run, j["prompt"], f"{j['kind']}_{j['id']}", **kw)] = j
            # 수정은 하나가 끝나는 대로, 다른 단계는 모두 끝난 뒤에 넘긴다
            ended = wait(going, return_when=FIRST_COMPLETED if run["stage"] == "fix" else ALL_COMPLETED).done if going else set()
            names = [going.pop(x)["id"] for x in ended]
            for x in ended:
                x.result()
            run = load_run()
            for k in run["usage"]:
                run["usage"][k] += pool.usage[k] - spent.get(k, 0)
                spent[k] = pool.usage[k]
            if pool.stop.is_set() and not run["usage_limit_hit"]:
                run["usage_limit_hit"] = True
                log("usage limit reached — stopped launching agents")
            save_run(run)
            left = [] if going else [j["id"] for j in pending(run)]    # 한도에 닿아 돌리지 못한 것
            if not going and not left and run["stage"] == "fix" and run["fix"].get("waits"):
                time.sleep(HELD_MINUTES * 60)
            cmd_next(argparse.Namespace(ended=names + left, fix_wave=None, fix_checks=None))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    def common(p):
        p.add_argument("--bundle-cards", type=int, default=12, help="intent 단위 하나가 맡는 규칙 카드 수")
    p = sub.add_parser("plan"); common(p); p.add_argument("--since"); p.set_defaults(fn=cmd_plan)
    p = sub.add_parser("ledger"); p.set_defaults(fn=cmd_ledger)
    for name, fn in (("start", cmd_start), ("run", cmd_run)):
        p = sub.add_parser(name); common(p)
        p.add_argument("--dry-run", action="store_true", help="agent 는 돌리되 GitHub 에는 아무것도 쓰지 않는다")
        p.add_argument("--ui-url", help="공유 테스트 서버(web_quvi)의 주소, 예: https://test.daquv.com — --ui-user·--ui-cookies 와 함께 주면 UI/UX 단계도 돈다")
        p.add_argument("--ui-user", help="그 세션의 quvi 계정 id — 보고서와 계정별 기록의 이름표일 뿐, 계정은 쿠키가 정한다")
        p.add_argument("--ui-only", action="store_true", help="리뷰·재확인·수정 단계를 건너뛰고 UI/UX 단계만 돈다 (UI 플래그 필요). 끝나면 실행 이슈를 닫거나 이전 이슈를 넘겨받지 않는다 — 다음 전체 실행이 이 실행의 이슈를 다른 이전 이슈처럼 넘겨받는다")
        p.add_argument("--ui-link", help="quvi 연결 이름(예: 다큐브_개발망_테스트서버) — 과제 방식 UI/UX 단계를 돈다: agent 가 quvi_ui_accounts 의 용도를 보고 계정을 고르고 ui-browser 로 과제를 사람처럼 수행하며, 따로 둔 관찰자가 기록을 대조한다. ui-browser 도구가 있는 대화에서만 된다")
        p.add_argument("--ui-screens", metavar="TARGET:USER", help="quring 의 screens 서버로 화면을 연다, 예: test:qv_demo — 과제 방식 UI/UX 단계를 읽기 전용 계정 하나로 돈다. 그 서버의 도구가 있는 대화에서만 된다")
        p.add_argument("--ui-cookies", help="quvi_ui_session 이 돌려준 cookies 를 담은 파일 (mode 0600, 저장소 밖 — 쿠키 값은 GitHub·이슈에 올리지 않는다)")
        p.add_argument("--no-fix", action="store_true", help="수정 단계를 돌리지 않는다")
        p.add_argument("--fix-until", type=clock_ahead, metavar="HH:MM", help="이 시각(KST)이 지나면 새 수정을 내지 않고, 도는 것이 끝나면 마감한다 (기본: 후보가 없을 때까지)")
        p.add_argument("--fix-wave", type=int, default=None, help="함께 도는 수정 agent 수 (기본: build.py 의 빌드 자리 하나에 넷. 자리는 CPU 둘과 메모리 3 GiB 에 하나)")
        p.add_argument("--fix-checks", type=int, default=None, metavar="N", help=f"CI 검사를 기다리는 수정 PR 이 N건 이상이면 줄어들 때까지 새 수정을 내지 않는다 (기본 {CHECKS_WAITING}, 0 은 보지 않는다)")
        p.add_argument("--author", help="수정 commit 의 작성자 `이름 <메일>` — 주지 않으면 git 설정, 없으면 gh 계정")
        if name == "run":
            p.add_argument("--concurrency", type=int, default=4)
        p.set_defaults(fn=fn)
    p = sub.add_parser("next")
    p.add_argument("ended", nargs="*", metavar="id", help="수정 단계: 서브에이전트가 끝난 일의 id. 적지 않으면 결과 파일을 쓴 것만 거둔다")
    p.add_argument("--fix-wave", type=int, default=None, help="지금부터 함께 도는 수정 agent 수")
    p.add_argument("--fix-checks", type=int, default=None, metavar="N", help="지금부터 새 수정을 멈출, CI 검사를 기다리는 수정 PR 수 (0 은 보지 않는다)")
    p.set_defaults(fn=cmd_next)
    p = sub.add_parser("jobs"); p.set_defaults(fn=cmd_jobs)
    a = ap.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
