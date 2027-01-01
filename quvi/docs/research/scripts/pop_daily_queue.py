#!/usr/bin/env python3
"""daily_check 승인 큐 — 스테이징된 초안을 하나씩 꺼내 판정한다.

야간 실행(NIGHTLY_RUN.md)이 CORE/KEEP 후보마다 원문을 받아 초안 문서를
`daily_check/_staged/<DATE>/` 에 써두기만 한다. catalog 에는 넣지 않는다.
사용자가 `/daily-news` 로 큐를 돌며 통과시킨 것만 카테고리 디렉터리로 옮겨지고
catalog·그래프에 배선된다. 거부된 것은 파일이 폐기되고 removed.json 에 묘비만 남는다.

왜 편입 뒤가 아니라 스테이징인가 — 그래프 엣지는 양방향이라 문서 하나를 넣으면
이웃 문서들의 `## Progression` 블록이 다시 써진다. 편입 후 거부는 사용자가 열어본
적도 없는 남의 문서들을 되감는 일이 된다. 스테이징은 그 되감기를 아예 없앤다.

정렬은 "중간에 그만둬도 꼬리만 남게" — CORE→KEEP, 그다음 날짜순.
큐가 밀리는 것은 정상이고, 미소진분은 다음 세션으로 이월된다(자동 통과 없음).

  python3 docs/research/scripts/pop_daily_queue.py                      # 다음 항목 pop → read
  python3 docs/research/scripts/pop_daily_queue.py --peek               # 표시만, 상태 안 바꿈
  python3 docs/research/scripts/pop_daily_queue.py --find "제목의 낱말"   # 제목 → key, 상태 안 바꿈
  python3 docs/research/scripts/pop_daily_queue.py --key <key>          # 순서와 상관없이 그 항목을 pop
  python3 docs/research/scripts/pop_daily_queue.py --status
  python3 docs/research/scripts/pop_daily_queue.py --reset              # 전부 pending 으로
  python3 docs/research/scripts/pop_daily_queue.py --approve <key>
  python3 docs/research/scripts/pop_daily_queue.py --reject  <key> -r "이유"
  python3 docs/research/scripts/pop_daily_queue.py --prune              # 큐가 비었을 때 daily_check/ 정리 (로컬만)
  python3 docs/research/scripts/pop_daily_queue.py --pull               # take the queue from origin
  python3 docs/research/scripts/pop_daily_queue.py --push               # publish this checkout's queue

The night's state is shared on a state branch, not on `main`. `daily_check/` (under docs/research/)
is a git worktree of the branch `research-daily-queue` (QUEUE_BRANCH): the nightly reports
`<DATE>.md`, the discovery output `_raw/`, the candidates and verdicts `_candidates/`, the drafts
`_staged/<DATE>/`, the judged records `_judged.json` and the tombstone sightings `_reappeared.json`.
So the checkout that drafts at night and the one a person judges in need not be the same machine,
and the night writes nothing to `main`, which ignores the directory; see `attach()`. The branch is
created on origin by the first `--push`, never by a pull or a status read.

**A judgment reaches `main` only when its PR merges** (`research_pr.py`). `--approve`/`--reject`
apply it on the session's `research/daily-news-…` branch and record it in `_judged.json` on the
state branch, so the night's gate (`build_catalog.py classify-batch`) and `dedupe()` treat it as
handled while its PR is open. `--prune` keeps a record until `origin/main` holds its document or
tombstone, and drops it early only when gh says its PR was closed unmerged — the judgment was
abandoned with it, and the item may be found again.
"""
import argparse
import datetime
import json
import os
import shutil
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_catalog as bc  # noqa: E402  — url/title normalisation + ledgers

from unit_paths import ROOT, repo_rel  # noqa: E402  — the unit (docs/research/)
import research_pr  # noqa: E402  — the PR a judgment rides in

REPO = str(ROOT)  # git commands run here; inside the product repository's checkout
DAILY = os.path.join(REPO, "daily_check")       # the state branch's worktree
STAGED = os.path.join(DAILY, "_staged")
QUEUE = os.path.join(STAGED, "_queue.json")
JUDGED = os.path.join(DAILY, "_judged.json")
VERDICT_RANK = {"CORE": 0, "KEEP": 1}
QUEUE_BRANCH = "research-daily-queue"
QUEUE_REF = f"refs/heads/{QUEUE_BRANCH}"
# The commit of origin's queue this checkout last synced with. Its own ref, not
# refs/remotes/origin/…: an ordinary `git fetch` moves that one, and a pull has to know the
# commit this checkout's queue was built on, not the newest one fetched.
TRACKING_REF = f"refs/{QUEUE_BRANCH}-sync/origin"
# Per-checkout state that is not the queue: which items this session has shown, and the
# `research-add` skill's own drafts.
QUEUE_IGNORE = "_staged/_queue.json\n_staged/manual/\n"
WORK_PREFIX = f"{research_pr.PREFIX}daily-news-"


def load_state():
    if not os.path.exists(QUEUE):
        return {}
    with open(QUEUE, encoding="utf-8") as f:
        return json.load(f).get("items", {})


def save_state(items):
    os.makedirs(STAGED, exist_ok=True)
    with open(QUEUE, "w", encoding="utf-8") as f:
        json.dump({"items": items}, f, ensure_ascii=False, indent=1)


def load_judged():
    if not os.path.exists(JUDGED):
        return {}
    with open(JUDGED, encoding="utf-8") as f:
        return json.load(f).get("judged", {})


def save_judged(rows):
    os.makedirs(DAILY, exist_ok=True)
    with open(JUDGED, "w", encoding="utf-8") as f:
        json.dump({"judged": rows}, f, ensure_ascii=False, indent=1, sort_keys=True)
        f.write("\n")


def record_judged(m, outcome, **extra):
    rows = load_judged()
    rows[m["key"]] = {"title": m.get("title", ""), "url": m.get("url", ""), "outcome": outcome,
                      "branch": _work_branch(), "judged": datetime.date.today().isoformat(), **extra}
    save_judged(rows)


def _work_branch():
    return _git("branch", "--show-current", check=False).stdout.strip()


def require_work_branch():
    """A judgment changes the corpus, and the corpus reaches main only by PR."""
    b = _work_branch()
    if not b.startswith(WORK_PREFIX):
        sys.exit(f"on '{b or 'detached HEAD'}' — judgments are applied on a {WORK_PREFIX}… branch. "
                 "Run `python3 docs/research/scripts/research_pr.py start daily-news` first.")


def scan():
    """디스크가 진실이다. 큐 파일은 상태만 들고 있고, 항목 목록은 매번 재수집한다.

    스테이징 파일이 손으로 지워져도 큐가 유령 항목을 계속 내밀지 않게 하려는 것이다.
    """
    out = []
    if not os.path.isdir(STAGED):
        return out
    for date in sorted(d for d in os.listdir(STAGED) if d.isdigit()):
        ddir = os.path.join(STAGED, date)
        if not os.path.isdir(ddir):
            continue
        for fn in sorted(os.listdir(ddir)):
            if not fn.endswith(".meta.json"):
                continue
            stem = fn[: -len(".meta.json")]
            md = os.path.join(ddir, stem + ".md")
            if not os.path.exists(md):
                continue
            with open(os.path.join(ddir, fn), encoding="utf-8") as f:
                meta = json.load(f)
            meta["key"] = f"{date}/{stem}"
            meta["md"] = md
            meta["meta_path"] = os.path.join(ddir, fn)
            src = os.path.join(ddir, stem + ".source.txt")
            meta["source_cache"] = src if os.path.exists(src) else None
            meta["date"] = date
            out.append(meta)
    return out


def sort_key(m):
    """CORE before KEEP, then oldest date first. The verdict is the only curate output
    the queue ranks on."""
    return (VERDICT_RANK.get(m.get("verdict"), 9), m["date"], m.get("seq", 0))


def find(items, key):
    for m in items:
        if m["key"] == key:
            return m
    sys.exit(f"큐에 없는 키: {key}")


def search_title(items, text):
    """Queued items whose title holds every word of `text`, in queue order. Case and punctuation do not count."""
    def words(s):
        return "".join(c if c.isalnum() else " " for c in s.lower()).split()
    want = words(text)
    if not want:
        sys.exit("--find 에 제목의 낱말이 필요하다")
    return [m for m in sorted(items, key=sort_key)
            if all(any(w.startswith(x) for w in words(m.get("title", ""))) for x in want)]


def drop(key):
    st = load_state()
    st.pop(key, None)
    save_state(st)


def discard_files(m):
    for p in (m["md"], m["meta_path"], m.get("source_cache")):
        if p and os.path.exists(p):
            os.remove(p)
    d = os.path.dirname(m["md"])
    if os.path.isdir(d) and not os.listdir(d):
        os.rmdir(d)


def _keys(url, title):
    return [k for k in (bc._norm_url(url), bc._norm_title(title)) if k]


def dedupe(items):
    """같은 문서가 큐에 두 번 서지 않게 한다 — 큐 안에서도, catalog·removed.json 과도.

    야간 gate 는 스테이징 시점의 catalog·묘비만 보므로, 아직 판정 안 된 초안은 다음 밤에
    다시 발견되면 또 스테이징된다. 여기서 매 호출마다 걸러낸다: catalog 에 이미 있거나,
    묘비가 있거나, 더 먼저 스테이징된 같은 문서가 큐에 있으면 그 초안은 버린다. 묘비는
    새로 쓰지 않는다 — 판정이 아니라 중복 제거다.
    """
    cat_keys, tomb_keys = {}, {}
    for e in bc.load_catalog().get("entries", []):
        for k in _keys(e.get("url"), e.get("title")):
            cat_keys.setdefault(k, e["id"])
    for r in bc.load_removed().get("removed", []):
        for k in _keys(r.get("url"), r.get("title")):
            tomb_keys.setdefault(k, r.get("id") or r.get("title"))
    judged_keys = {}
    for jk, j in load_judged().items():
        for k in _keys(j.get("url"), j.get("title")):
            judged_keys.setdefault(k, f"{jk}, {j.get('outcome')} on {j.get('branch')}")
    seen, kept, dropped = {}, [], []
    for m in sorted(items, key=lambda m: (m["date"], m.get("seq", 0))):
        keys = _keys(m.get("url"), m.get("title"))
        why = None
        for k in keys:
            if k in cat_keys:
                why = f"already in catalog as {cat_keys[k]}"
            elif k in tomb_keys:
                why = f"already tombstoned ({tomb_keys[k]})"
            elif k in judged_keys:
                why = f"already judged ({judged_keys[k]}), waiting on its PR"
            elif k in seen:
                why = f"duplicate of queued {seen[k]}"
            if why:
                break
        if why:
            discard_files(m)
            drop(m["key"])
            dropped.append({"key": m["key"], "title": m.get("title"), "why": why})
            continue
        for k in keys:
            seen.setdefault(k, m["key"])
        kept.append(m)
    return kept, dropped


def canonical_header(text, m):
    """The draft with the header line `build_catalog.py add` and `check_doc_budget.py` read.

    `add` takes url and authors only from `**Source** venue · date · [original](url) · authors`.
    A draft whose header says it another way would be registered without either, so its header is
    rebuilt from the meta. A draft that already has the link is returned as it is.
    """
    head, sep, body = text.partition("\n## ")
    if "[original](" in head:
        return text
    if not sep or not m.get("url"):
        sys.exit(f"{m['key']}: 헤더에 `[original](url)` 이 없고 다시 쓸 수도 없다 (본문 절이나 meta 의 url 이 없다)")
    d = os.path.basename(m["target_path"])[:6]
    venue = m.get("source") or ("arXiv preprint" if "arxiv.org/" in m["url"] else "")
    parts = [venue, f"20{d[:2]}-{d[2:4]}-{d[4:6]}", f"[original]({m['url']})", m.get("authors")]
    return (f"{head.splitlines()[0]}\n\n**Source** {' · '.join(p for p in parts if p)}\n"
            f"**Difficulty** {m.get('difficulty')} · **Verdict** {m.get('verdict')}\n{sep}{body}")


def _git(*args, cwd=REPO, check=True, stdin=None):
    r = subprocess.run(["git", *args], cwd=cwd, input=stdin, capture_output=True, text=True)
    if check and r.returncode != 0:
        sys.exit(f"git {' '.join(args)} failed:\n{r.stdout}{r.stderr}")
    return r


def _rev(ref, cwd=REPO):
    r = _git("rev-parse", "--verify", "--quiet", ref, cwd=cwd, check=False)
    return r.stdout.strip() or None


def _remote_tip():
    """The queue branch's commit on origin, or None when origin has no such branch."""
    out = _git("ls-remote", "--heads", "origin", QUEUE_BRANCH).stdout.split()
    return out[0] if out else None


def _root_commit():
    """A parentless commit holding only the queue's .gitignore — the empty queue."""
    blob = _git("hash-object", "-w", "--stdin", stdin=QUEUE_IGNORE).stdout.strip()
    tree = _git("mktree", stdin=f"100644 blob {blob}\t.gitignore\n").stdout.strip()
    return _git("commit-tree", tree, "-m", "daily_check queue").stdout.strip()


def _fetch():
    _git("fetch", "--quiet", "origin", f"+{QUEUE_REF}:{TRACKING_REF}")


def attach():
    """Make daily_check/ a worktree of the state branch, once per checkout.

    A plain directory already there — drafts written before the queue was shared, or by a
    run that could not reach origin — is adopted: its files move into the worktree, and a
    draft origin already holds under the same name wins over the local copy.
    """
    if os.path.exists(os.path.join(DAILY, ".git")):
        return
    _git("worktree", "prune")
    if _remote_tip():
        _fetch()
        start = TRACKING_REF
    else:
        start = _root_commit()
    aside = DAILY + ".local"
    if os.path.exists(aside):
        sys.exit(f"{aside} is left over from an interrupted attach — move its drafts back by hand")
    if os.path.isdir(DAILY):
        os.rename(DAILY, aside)
    os.makedirs(os.path.dirname(DAILY), exist_ok=True)
    r = _git("worktree", "add", "--quiet", "-B", QUEUE_BRANCH, DAILY, start, check=False)
    if r.returncode != 0:
        if os.path.isdir(aside):
            os.rename(aside, DAILY)
        sys.exit(f"could not attach the queue worktree:\n{r.stdout}{r.stderr}")
    if os.path.isdir(aside):
        for root, _dirs, files in os.walk(aside):
            dest_dir = os.path.join(DAILY, os.path.relpath(root, aside))
            os.makedirs(dest_dir, exist_ok=True)
            for fn in files:
                if not os.path.exists(os.path.join(dest_dir, fn)):
                    shutil.move(os.path.join(root, fn), os.path.join(dest_dir, fn))
        shutil.rmtree(aside)


def _commit_local():
    _git("add", "-A", cwd=DAILY)
    if _git("diff", "--cached", "--quiet", cwd=DAILY, check=False).returncode != 0:
        _git("commit", "--quiet", "-m", "daily_check queue", cwd=DAILY)


def sync_pull():
    """Bring this checkout's queue up to origin's, keeping what only this checkout has.

    Only the commits made here since the last sync are replayed onto origin's branch. The
    branch is rewritten on origin whenever a drained queue is published (`sync_push`), so
    replaying this checkout's whole history would publish the judged drafts again.
    """
    attach()
    _commit_local()
    if not _remote_tip():
        return
    seen = _rev(TRACKING_REF)
    _fetch()
    args = ["rebase", "--quiet"] + (["--onto", TRACKING_REF, seen] if seen else [TRACKING_REF])
    if _git(*args, cwd=DAILY, check=False).returncode != 0:
        _git("rebase", "--abort", cwd=DAILY, check=False)
        sys.exit("queue pull refused — a draft changed both here and on origin. "
                 f"Resolve it in {STAGED} (branch {QUEUE_BRANCH}) and pull again")


def _replay_judged():
    """Take origin's queue after a prune it outran, keeping the judgments made here.

    The prune left nothing here but judged records, and they may exist nowhere else: origin
    still holds the drafts they judged, which would otherwise be offered again.
    """
    mine = load_judged()
    _fetch()
    _git("reset", "--quiet", "--hard", TRACKING_REF, cwd=DAILY)
    if not mine:
        return
    save_judged({**load_judged(), **mine})
    for m in scan():
        j = mine.get(m["key"])
        # The key alone is not enough: a same-day rerun can give it to another document.
        if j and (j.get("title"), j.get("url")) == (m.get("title", ""), m.get("url", "")):
            discard_files(m)
            drop(m["key"])
    _commit_local()


def sync_push():
    """Publish this checkout's queue. A push origin rejects pulls and retries once.

    After a `--prune` the local queue has been reset to the empty commit and is no longer a
    descendant of what origin holds. That is published here, not in `--prune`, so a session
    can open its PR first and only then release the queue.
    """
    attach()
    _commit_local()
    seen = _rev(TRACKING_REF)
    if seen and _git("merge-base", "--is-ancestor", seen, "HEAD", cwd=DAILY, check=False).returncode != 0:
        r = _git("push", "--quiet", f"--force-with-lease={QUEUE_REF}:{seen}", "origin",
                 f"HEAD:{QUEUE_REF}", cwd=DAILY, check=False)
        if r.returncode == 0:
            _git("update-ref", TRACKING_REF, "HEAD", cwd=DAILY)
            return
        _replay_judged()
        print("the queue moved on origin after the prune — took origin's and put this checkout's judgments back on it")
    for attempt in (1, 2):
        r = _git("push", "--quiet", "origin", f"HEAD:{QUEUE_REF}", cwd=DAILY, check=False)
        if r.returncode == 0:
            _git("update-ref", TRACKING_REF, "HEAD", cwd=DAILY)
            return
        if attempt == 2:
            sys.exit(f"queue push failed:\n{r.stdout}{r.stderr}")
        sync_pull()


def _reset_history():
    """Drop the drained queue's history in this checkout; `--push` publishes the drop.

    Every draft ever staged is in the branch's history, the rejected ones and their cached
    sources included. Once all of them are judged nothing reads that history again, so the
    branch restarts from a parentless commit of what is left — the reports, the judged records
    still waiting on a PR, the sightings. The tracking ref keeps the commit this checkout
    pulled, which is the lease `sync_push` pushes with: a run that staged new drafts in between
    keeps them.
    """
    seen = _rev(TRACKING_REF)
    if _git("rev-list", "--count", "HEAD", cwd=DAILY).stdout.strip() == "1" and seen == _rev("HEAD", cwd=DAILY):
        return
    root = _git("commit-tree", "HEAD^{tree}", "-m", "daily_check state", cwd=DAILY).stdout.strip()
    _git("reset", "--quiet", "--hard", root, cwd=DAILY)


def _main_ledgers():
    """(catalog ids, tombstone keys) as origin/main holds them, or None when it cannot be read."""
    _git("fetch", "--quiet", "origin", research_pr.BASE, check=False)
    ref = f"origin/{research_pr.BASE}"
    cat = _git("show", f"{ref}:{repo_rel(ROOT / 'catalog.json')}", check=False)
    rem = _git("show", f"{ref}:{repo_rel(ROOT / 'removed.json')}", check=False)
    if cat.returncode != 0 or rem.returncode != 0:
        return None
    ids = {e.get("id") for e in json.loads(cat.stdout).get("entries", [])}
    tombs = set()
    for r in json.loads(rem.stdout).get("removed", []):
        tombs.update(_keys(r.get("url"), r.get("title")))
    return ids, tombs


def settle_judged():
    """Keep a judged record until main holds what it decided; report what was dropped and kept."""
    rows = load_judged()
    if not rows:
        return [], []
    main = _main_ledgers()
    dropped, kept, states = [], [], {}
    for key, j in sorted(rows.items()):
        in_main = False
        if main is not None:
            ids, tombs = main
            if j.get("outcome") == "approved":
                in_main = j.get("id") in ids
            else:
                in_main = any(k in tombs for k in _keys(j.get("url"), j.get("title")))
        why = "in main" if in_main else None
        if not why and j.get("branch"):
            b = j["branch"]
            states.setdefault(b, research_pr.pr_state(b))
            if states[b] == "closed":
                why = "its PR was closed unmerged"
        if why:
            rows.pop(key)
            dropped.append(f"{key} ({why})")
        else:
            kept.append(f"{key} ({j.get('branch')}: PR {states.get(j.get('branch'), 'not checked')})")
    save_judged(rows) if rows else (os.path.exists(JUDGED) and os.remove(JUDGED))
    return dropped, kept


def cmd_status(items, state):
    total = len(items)
    read = sum(1 for m in items if state.get(m["key"], "pending") == "read")
    print(f"대기 {total - read} · 확인함 {read} · 총 {total}")
    judged = load_judged()
    if judged:
        branches = sorted({j.get("branch") or "?" for j in judged.values()})
        print(f"  판정됨·main 대기 {len(judged)} ({', '.join(branches)}) — gate 가 다시 내밀지 않는다")
    by_date = {}
    for m in items:
        by_date.setdefault(m["date"], []).append(m)
    for date in sorted(by_date):
        rows = by_date[date]
        p = sum(1 for m in rows if state.get(m["key"], "pending") == "pending")
        print(f"  {date}: {p}/{len(rows)} 대기")


def cmd_prune(items):
    """큐가 비었을 때 daily_check/ 의 부산물을 지운다.

    판정이 끝나면 초안·_raw·_candidates 는 다시 읽힐 일이 없다 — 남는 것은 PR 에 실린
    문서와 묘비다. 리포트 `<DATE>.md` 는 밤마다의 기록이라 state branch 에 남긴다.
    판정 기록(_judged.json)은 그 PR 이 main 에 들어간 것이 확인될 때까지 남긴다 —
    지우면 다음 밤의 gate 가 아직 main 에 없는 항목을 다시 내민다.
    대기 초안이 하나라도 있거나 야간 실행이 도는 중이면 아무것도 건드리지 않는다.
    """
    if items:
        sys.exit(f"prune 거부 — 대기 초안 {len(items)}건이 남아 있다")
    if subprocess.run(["pgrep", "-f", "scripts/daily_check.sh"], capture_output=True).returncode == 0:
        sys.exit("prune 거부 — daily_check.sh 가 실행 중이다")
    removed = []
    for sub in ("_raw", "_candidates", "_staged"):
        d = os.path.join(DAILY, sub)
        if os.path.isdir(d):
            n = len(os.listdir(d))
            shutil.rmtree(d)
            removed.append(f"{sub}/ ({n})")
    dropped, kept = settle_judged()
    _commit_local()
    _reset_history()
    print(json.dumps({"pruned": removed, "judged_settled": dropped, "judged_kept": kept}, ensure_ascii=False))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--status", action="store_true")
    ap.add_argument("--reset", action="store_true")
    ap.add_argument("--peek", action="store_true", help="다음 항목을 상태 변경 없이 표시")
    ap.add_argument("--find", metavar="TITLE", help="제목에 이 낱말이 모두 든 항목의 key 를 찾는다. 상태는 안 바꾼다")
    ap.add_argument("--key", metavar="KEY", help="정해진 순서 대신 이 항목을 꺼낸다 (--peek 와 함께 쓸 수 있다)")
    ap.add_argument("--approve", metavar="KEY")
    ap.add_argument("--reject", metavar="KEY")
    ap.add_argument("--reason", "-r", default="")
    ap.add_argument("--prune", action="store_true", help="큐가 비었으면 daily_check/ 부산물 삭제, main 에 들어간 판정 기록 정리 (origin 은 --push 가 갱신)")
    ap.add_argument("--pull", action="store_true", help="take the queue from origin")
    ap.add_argument("--push", action="store_true", help="publish this checkout's queue to origin")
    a = ap.parse_args()

    # A prune pulls first: it may only clear a queue that is empty everywhere.
    if a.pull or a.prune:
        sync_pull()

    items, deduped = dedupe(scan())
    state = load_state()
    # 디스크에서 사라진 항목의 상태는 버린다.
    live = {m["key"] for m in items}
    if set(state) - live:
        state = {k: v for k, v in state.items() if k in live}
        save_state(state)

    if a.prune:
        cmd_prune(items)
        return

    if a.reset:
        save_state({})
        print(f"리셋 — {len(items)}건 전부 대기")
        return

    if a.push:
        sync_push()
        # A rejected push pulled; show the queue as it now stands.
        items, more = dedupe(scan())
        deduped += more

    if a.status or a.pull or a.push:
        cmd_status(items, state)
        for d in deduped:
            print(f"  중복 제거: {d['key']} — {d['why']}")
        return

    if a.approve:
        require_work_branch()
        m = find(items, a.approve)
        target = m["target_path"]
        os.makedirs(os.path.join(REPO, os.path.dirname(target)), exist_ok=True)
        dest = os.path.join(REPO, target)
        if os.path.exists(dest):
            sys.exit(f"이미 존재한다: {target} — 중복이다. --reject 로 처리해라")
        with open(m["md"], encoding="utf-8") as f:
            draft = f.read()
        fixed = canonical_header(draft, m)
        if fixed != draft:
            with open(m["md"], "w", encoding="utf-8") as f:
                f.write(fixed)
        shutil.move(m["md"], dest)
        cmd = ["python3", "scripts/build_catalog.py", "add", target]
        if m.get("source"):
            cmd += ["--source", m["source"]]
        if m.get("keywords"):
            cmd += ["--keywords", m["keywords"]]
        r = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
        if r.returncode != 0:
            # 이동을 되돌린다 — catalog 에 없는 문서가 카테고리에 남는 게 최악이다.
            shutil.move(dest, m["md"])
            sys.exit(f"catalog add 실패, 이동 취소했다:\n{r.stdout}{r.stderr}")
        # add 는 Tier 3 를 null 로 쓴다 — 밤에 내린 curate 판정을 여기서 바로 싣지 않으면
        # 리포트에만 남고 항목은 미큐레이트로 읽힌다 (add SKILL Step 7 의 좌초 경고가 이 지점이다).
        five = {k: m.get(k) for k in ("difficulty", "theme_fit", "rigor_or_depth", "novelty", "verdict")}
        curated = None
        if all(five.values()):
            ccmd = ["python3", "scripts/build_catalog.py", "curate", target[:-3],
                    "--difficulty", five["difficulty"], "--theme-fit", five["theme_fit"],
                    "--rigor", five["rigor_or_depth"], "--novelty", five["novelty"],
                    "--verdict", five["verdict"]]
            cr = subprocess.run(ccmd, cwd=REPO, capture_output=True, text=True)
            if cr.returncode == 0:
                curated = (cr.stdout + cr.stderr).strip() or f"curated {five['verdict']} ({five['difficulty']})"
            else:
                curated = f"CURATE FAILED: {cr.stdout}{cr.stderr}".strip()
        else:
            missing = [k for k, v in five.items() if not v]
            curated = f"CURATE SKIPPED — meta lacks {', '.join(missing)}; run build_catalog.py curate by hand"
        for p in (m["meta_path"], m.get("source_cache")):
            if p and os.path.exists(p):
                os.remove(p)
        d = os.path.dirname(m["md"])
        if os.path.isdir(d) and not os.listdir(d):
            os.rmdir(d)
        drop(m["key"])
        record_judged(m, "approved", id=target[:-3])
        print(json.dumps({
            "approved": m["key"], "path": target,
            "id": target[:-3], "progression_hint": m.get("progression", ""),
            "catalog": r.stdout.strip(), "curate": curated,
        }, ensure_ascii=False))
        return

    if a.reject:
        require_work_branch()
        m = find(items, a.reject)
        if not a.reason:
            sys.exit("--reason 이 필요하다. 묘비의 이유가 curate 를 고칠 재료다")
        cmd = ["python3", "scripts/build_catalog.py", "tombstone",
               "--title", m.get("title", ""), "--reason", a.reason]
        if m.get("url"):
            cmd += ["--url", m["url"]]
        r = subprocess.run(cmd, cwd=REPO, capture_output=True, text=True)
        if r.returncode != 0:
            sys.exit(f"tombstone 실패, 파일은 그대로 뒀다:\n{r.stdout}{r.stderr}")
        discard_files(m)
        drop(m["key"])
        record_judged(m, "rejected", reason=a.reason)
        print(json.dumps({"rejected": m["key"], "title": m.get("title"),
                          "reason": a.reason}, ensure_ascii=False))
        return

    if a.find is not None:
        print(json.dumps({"matches": [{k: m.get(k) for k in ("key", "title", "category", "verdict", "date")}
                                      for m in search_title(items, a.find)]}, ensure_ascii=False, indent=1))
        return

    pending = [m for m in items if state.get(m["key"], "pending") == "pending"]
    if a.key:
        # A picked item is shown even when this session has shown it before.
        m = find(items, a.key)
        pending = [p for p in pending if p["key"] != a.key] + [m]
    elif not pending:
        print(json.dumps({"done": True, "remaining": 0}, ensure_ascii=False))
        return
    else:
        m = sorted(pending, key=sort_key)[0]
    if not a.peek:
        state[m["key"]] = "read"
        save_state(state)
    with open(m["md"], encoding="utf-8") as f:
        m["draft"] = f.read()
    m["remaining"] = len(pending) - (0 if a.peek else 1)
    if deduped:
        m["deduped"] = deduped
    m.pop("meta_path", None)
    print(json.dumps(m, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
