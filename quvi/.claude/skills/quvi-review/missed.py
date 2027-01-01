#!/usr/bin/env python3
"""놓친 것 — 지난 실행 뒤로 사람이 고쳐 머지한 화면 PR 을 이 리뷰가 먼저 찾았는지 판정 agent 에게 묻는다.

리뷰가 찾은 것의 건수는 리뷰가 제 일을 하는지 말해 주지 않는다. 사람이 화면에서 부딪혀 고친 것을 먼저 찾았는지가 말해 준다.
그래서 밤마다 사람의 화면 PR(templates·static 을 건드렸고, 이 리뷰의 수정 PR 이 아닌 것)을 모아 하나씩 판정한다 — 결함인가,
taste 인가, 채택된 제안인가, 기능 변경인가; 열린 지적 중 같은 것이 있었나; 없었다면 화면 과제와 코드 리뷰 중 누가 찾았어야 했나.

판정이 남기는 것은 둘이다. 놓친 결함의 교훈 한 줄은 장부에 쌓여 다음 밤의 화면 과제·영역 리뷰 프롬프트에 실린다. 사람이 화면을
다시 고친 까닭(taste)은 `frontend-component` 스킬의 사례집(taste.md)이 되어, 화면을 만들고 고치는 agent 가 모두 읽는다.
사례집은 PR 하나(브랜치 `taste-casebook`)로 간다 — 열려 있으면 그 위에 이어 쓴다.
"""
import json
import re
import subprocess
from pathlib import Path

import moved

SKILL_DIR = Path(__file__).resolve().parent
UI_PATHS = ("quvi-web/frontend/src/", moved.was("quvi-web/frontend/src/"), "apps/", "quvi-desktop/src/renderer/", "quvi-desktop/static/", "quvi-mobile/src/")
NOT_SCREEN = re.compile(r"\.test\.[a-z]+$|^apps/_(?:test|probe)/")
MISSED_DIR = "docs/code_review/missed"
TASTE = ".claude/skills/frontend-component/taste.md"
TASTE_BRANCH = "taste-casebook"
LABEL_TASTE = "taste-casebook"
KINDS = ("defect", "taste", "adopted", "change")
BY = ("ui-task", "code-review", "neither")
PR_LIMIT = 120             # 판정 agent 하나가 한 번에 보는 PR 수 — 넘으면 오래된 것부터 보고 나머지는 다음 실행이 이어서 본다


def _git(wt, *args):
    return subprocess.run(["git", "-C", str(wt), *args], capture_output=True, text=True)


def human_ui_prs(wt, since, head, skip_labels, log=print, owed=()):
    """since..head 의 first-parent merge 중 화면을 건드린 사람의 PR — ([{n, sha, title, author, labels, body, files, diff}], 여기까지 봤다는
    commit, 못 본 화면 merge 수). 오래된 것부터 PR_LIMIT 개를 보고 거기서 멈춘다 — 새것부터 자르고 head 까지 본 것으로 적으면 넘친 PR 은
    어느 밤에도 판정되지 않는다(2026-12-28·29 밤이 그랬다: 화면 merge 121·111건 중 60건씩).
    skip_labels 가 붙은 PR(이 리뷰의 수정 PR, 사례집 PR)은 뺀다. 채택된 mock PR(ui-mock)은 남긴다 — 사람이 고른 제안이다."""
    r = _git(wt, "log", "--first-parent", "--reverse", "--format=%H%x09%s", f"{since}..{head}")
    if r.returncode != 0:
        log(f"  missed: git log failed — {r.stderr.strip()[:120]}")
        return [], since, 0
    out, upto, left = [], since, 0
    lines = r.stdout.splitlines()
    for sha in owed:                                       # 지난번 판정자가 답을 빠뜨린 PR — 다시 묻는다
        subject = _git(wt, "log", "-1", "--format=%s", sha).stdout.strip()
        if subject and not any(x.startswith(sha) for x in lines):
            lines.insert(0, f"{sha}\t{subject}")
    first_new = {x.partition("\t")[0] for x in r.stdout.splitlines()}
    for line in lines:
        sha, _, subject = line.partition("\t")
        files = moved.changed(wt, f"{sha}^1", sha)
        ui = [f for f in files if f.startswith(UI_PATHS) and not NOT_SCREEN.search(f)]
        if len(out) >= PR_LIMIT:
            left += bool(ui)
            continue
        upto = sha if sha in first_new else upto
        m = re.search(r"\(#(\d+)\)\s*$", subject) or re.search(r"#(\d+)", subject)
        if not ui or not m:
            continue
        g = subprocess.run(["gh", "pr", "view", m.group(1), "--json", "title,body,author,labels"], capture_output=True, text=True)
        try:
            j = json.loads(g.stdout) if g.returncode == 0 else {}
        except ValueError:
            j = {}
        labels = [x.get("name", "") for x in j.get("labels") or []]
        if set(labels) & set(skip_labels):
            continue
        diff = _git(wt, "diff", f"{sha}^1", sha, "--", *ui).stdout.splitlines()
        out.append({"n": int(m.group(1)), "sha": sha, "title": (j.get("title") or subject).strip(),
                    "author": (j.get("author") or {}).get("login", ""), "labels": labels,
                    "body": (j.get("body") or "").strip(), "files": files,
                    "diff": "\n".join(diff)})
    return out, (upto if left else head), left


def _prs_text(prs, folder):
    """diff 는 PR 마다 파일로 — 한 글에 다 실으면 길어서 자르게 되고, 잘린 곳은 아무도 보지 않는다."""
    parts = []
    folder.mkdir(parents=True, exist_ok=True)
    for p in prs:
        (folder / f"{p['n']}.diff").write_text(p["diff"] + "\n", encoding="utf-8")
    for p in prs:
        parts.append("\n".join([
            f"## #{p['n']} {p['title']}",
            f"- author: `{p['author']}` · labels: {', '.join(p['labels']) or '(none)'} · merge `{p['sha'][:10]}`",
            "- files: " + ", ".join(f"`{f}`" for f in p["files"]),
            "", "### Description", p["body"] or "_(empty)_", "", f"### Diff of the screen files\n`{folder / (str(p['n']) + '.diff')}` ({p['diff'].count(chr(10)) + 1} lines)", ""]))
    return "\n".join(parts)


def lessons_text(ledger, by):
    rows = [x for x in (ledger.get("missed") or {}).get("lessons", []) if x.get("by") == by]
    return "\n".join(f"- {x['lesson']} (#{x['pr']})" for x in rows)


def prepare(wt, since, head, known, taste_in, skip_labels, log=print, owed=()):
    """(job 또는 None, meta). known: 열린 지적 줄 목록. taste_in: 지금의 사례집 글(열린 사례집 PR 이 있으면 그 브랜치의 것)."""
    d = wt / MISSED_DIR
    subprocess.run(["rm", "-rf", str(d)], check=True)
    d.mkdir(parents=True)
    prs, upto, left = human_ui_prs(wt, since, head, skip_labels, log, owed)
    meta = {"since": since, "head": upto, "prs": [p["n"] for p in prs], "shas": {str(p["n"]): p["sha"] for p in prs}, "left": left}
    log(f"  missed: {len(prs)} people's screen PRs since {since[:8]}" + (f", {left} more screen merges left for the next run" if left else ""))
    if not prs:
        return None, meta
    (d / "prs.md").write_text(_prs_text(prs, d / "diffs"), encoding="utf-8")
    (d / "known.md").write_text("\n".join(known) + "\n" if known else "_(none open)_\n", encoding="utf-8")
    (d / "taste.in.md").write_text(taste_in, encoding="utf-8")
    text = ((SKILL_DIR / "prompts" / "missed.md").read_text(encoding="utf-8")
            .replace("{{prs}}", str(d / "prs.md")).replace("{{known}}", str(d / "known.md"))
            .replace("{{taste_in}}", str(d / "taste.in.md")).replace("{{taste_out}}", str(d / "taste.md"))
            .replace("{{out}}", str(d / "result.json")))
    p = wt / "docs/code_review/prompts" / "missed.md"
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    return {"kind": "missed", "id": "missed", "prompt": str(p.relative_to(wt)), "out": f"{MISSED_DIR}/result.json"}, meta


def collect(wt, meta):
    """(rows, taste_text 또는 None). rows 는 판정한 PR 마다 하나 — 판정이 없으면 None."""
    d = wt / MISSED_DIR
    try:
        rows = json.loads((d / "result.json").read_text(encoding="utf-8"))
        assert isinstance(rows, list)
    except (OSError, ValueError, AssertionError):
        return None, None
    asked = set(meta.get("prs") or [])
    rows = [x for x in rows if isinstance(x, dict) and x.get("pr") in asked and x.get("kind") in KINDS]
    t_out, t_in = d / "taste.md", d / "taste.in.md"
    taste = t_out.read_text(encoding="utf-8") if t_out.exists() else None
    if taste is not None and t_in.exists() and taste.strip() == t_in.read_text(encoding="utf-8").strip():
        taste = None
    return rows, taste


def is_miss(x):
    return x.get("kind") in ("defect", "taste") and not x.get("caught")


def record(ledger, rows, at, head):
    """장부에 교훈과 그날의 수를 남긴다. 교훈은 놓친 결함·taste 중 화면 과제나 코드 리뷰가 찾았어야 했던 것만."""
    m = ledger.setdefault("missed", {})
    lessons = m.setdefault("lessons", [])
    for x in rows:
        if is_miss(x) and x.get("by") in ("ui-task", "code-review") and (x.get("lesson") or "").strip():
            lessons.append({"pr": x["pr"], "by": x["by"], "kind": x["kind"], "lesson": x["lesson"].strip(), "at": at})
    hist = m.setdefault("history", [])
    hist.append({"at": at, "prs": len(rows), **counts(rows)})
    m["head"] = head


def counts(rows):
    c = {k: sum(1 for x in rows if x.get("kind") == k) for k in KINDS}
    c["caught"] = sum(1 for x in rows if x.get("kind") in ("defect", "taste") and x.get("caught"))
    for b in BY:
        c[b] = sum(1 for x in rows if is_miss(x) and x.get("by") == b)
    return c


def summary_line(meta, rows, taste_pr=None):
    if rows is None:
        return f"⚠ 판정이 결과를 쓰지 않음 — 사람의 화면 PR {len(meta.get('prs') or [])}건은 다음 실행이 다시 본다"
    if not rows:
        return "지난 실행 뒤 사람이 머지한 화면 PR 없음"
    c = counts(rows)
    ours = c["defect"] + c["taste"]
    line = (f"사람이 머지한 화면 PR {len(rows)}건 — 결함 {c['defect']} · taste {c['taste']} · 채택된 제안 {c['adopted']} · 기능 변경 {c['change']}; "
            f"결함·taste {ours}건 중 이 리뷰가 먼저 찾은 것 **{c['caught']}건**, 놓친 것: 화면 과제 {c['ui-task']} · 코드 리뷰 {c['code-review']} · "
            f"둘 다 못 찾음 {c['neither']}" + (f" · 상한 {PR_LIMIT}건이라 다음 실행으로 넘긴 화면 merge {meta['left']}건" if meta.get("left") else ""))
    if taste_pr:
        line += f" · 사례집 {taste_pr}"
    return line


def comment_body(line, rows):
    out = ["### 놓친 것 — 사람이 고친 화면", "", line]
    misses = [x for x in rows or [] if is_miss(x)]
    if misses:
        out += ["", "| PR | 종류 | 찾았어야 할 쪽 | 놓친 까닭 | 교훈 |", "|---|---|---|---|---|"]
        out += [f"| #{x['pr']} | {x['kind']} | {x.get('by', '')} | {_cell(x.get('why_missed'))} | {_cell(x.get('lesson'))} |" for x in misses]
    return "\n".join(out)


def _cell(s):
    return re.sub(r"\s+", " ", (s or "").replace("|", "\\|")).strip()[:300]


def pr_body(rows, issue, footer):
    taught = [x for x in rows or [] if x.get("case")]
    lines = [f"Refs #{issue}", "",
             "사람이 화면을 다시 고친 PR 에서 배운 것을 `frontend-component` 스킬의 사례집에 더한다. 화면을 만들고 고치는 agent "
             "(야간 수정·UI 제안·기능 작업)가 이 사례집을 읽는다. 야간 리뷰의 놓친 것 판정이 썼다.", "",
             "## 이번에 읽은 PR"]
    lines += [f"- #{x['pr']} ({x['kind']})" for x in taught] or ["- (사례로 남긴 PR 없음 — 정리만)"]
    lines += ["", "이 PR 이 열려 있는 동안 다음 밤의 판정은 이 브랜치 위에 이어 쓴다.", "", footer]
    return "\n".join(lines)
