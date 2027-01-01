#!/usr/bin/env python3
"""Deterministic side of the /quvi-review skill — units, prompts, and the GitHub run issue.

The skill (the conversation) fans review units out to sub-agents and talks to the person; everything that must be
exact — which units exist, the prompt each sub-agent gets, and every read/write of the run issue — goes through here.

    review.py units [all|intent|hygiene|hygiene:<project>[:<axes>]|<spec>|intent:<spec> ...] [--json]
    review.py preflight                                  docs/DOC_CONVENTION.md 확인 (intent 단위의 전제)
    review.py open <units...>                            실행 이슈 생성 → 번호
    review.py prepare <issue> <units...>                 단위별 review·validate prompt 파일 생성 → 목록(JSON)
    review.py unit-comment <issue> <key> <unit> <state> <seconds|-> <rc> [final.md]
    review.py unit-comment <issue> <key> <unit> accepted - 0   failed 단위를 결과 없음으로 받아들인다
    review.py run-done <issue> --ok N --failed M
    review.py list <issue> [--json]                      finding 과 상태
    review.py status <issue>
    review.py show <issue> <id>                          finding 블록 원문
    review.py next <issue> [--count N] [--any]           기준 commit 뒤로 그대로인 open finding N개를 잡고(claim) JSON 출력 — 각 finding 의 `claim` 이 그 잡기의 열쇠
    review.py release <issue> <id> [--claim C]           잡은 것을 되돌린다 (보류). --claim 없이는 남의 claim 도 푼다 — 끝난 대화의 것을 사람이 풀 때만
    review.py done <issue> <id> <PR url or note> --claim C
    review.py skip <issue> <id> <reason> --claim C       오탐·안 함
    review.py spinoff <issue> <id> --claim C [--title T] 별도 이슈로 빼고 back-link
    review.py runs                                       열린 실행 이슈마다 남은 일 (unfinished 면 새로 돌리지 않고 잇는다)
    review.py close-check <issue>                        미처리 finding·failed·missing 단위 목록, 있으면 exit 1
    review.py recheck <issue>|--spinoffs [--prepare]     open finding 이 기준 commit 뒤로 낡았나 (git 만) → 다시 볼 것 목록·prompt
    review.py recheck-record <issue> <id> <valid|resolved|changed> --at <sha> --note T [--block F]

상태는 코멘트에서 유도된다(append-only 라 여럿이 동시에 써도 안전하다). 본문은 고치지 않는다.
  unit 코멘트   <!-- code-review-unit: <key> state=<state> run=<n> part=<i>/<k> -->   finding 블록 포함
                한 단위의 가장 최근 run 이 그 단위의 finding 을 통째로 대신한다 (다시 돌리면 갈아 끼운다).
                길면 finding 경계에서 여러 코멘트(part)로 나뉜다.
  이벤트        <!-- code-review-<claim|release|done|skip|spinoff|duplicate>: <id> fp=<fp> [nonce=<n>|#<n>] -->
                duplicate 는 야간 실행의 중복 정리가 단다 — 같은 이슈의 다른 finding 이나 사람이 다룬 finding 과 같은 문제다
  재확인        <!-- code-review-recheck: <id> fp=<fp> verdict=<valid|resolved|changed> sha=<sha> -->  (changed 는 새 블록 포함)
finding 은 단위 코멘트의 sha(리뷰한 commit)에서 참이었다는 주장이다. 그 뒤로 가리키는 파일·spec 이 바뀌었으면
사람에게 내기 전에 다시 본다 — `next` 는 기준 commit 뒤로 가리킨 곳이 그대로인 finding 만 내고, 바뀐 것은 `recheck` 가
재확인 agent 몫으로 모은다. sha 가 없는 옛 코멘트는 코멘트 시각의 main commit 을 기준으로 삼는다.
claim 은 같은 finding 의 첫 claim 만 유효하다(진 쪽은 yield 를 남기고 다음 후보로). done·skip·spinoff 는 그 claim 의
nonce(`next` 의 `claim`)를 들고 온 대화만 쓴다 — 같은 계정의 다른 대화도 남의 것으로 본다.
claim 은 단 지 CLAIM_TTL(1시간)이 지나면 만료된다 — 다시 open 으로 보이고, 그 뒤의 claim 이 그것을 넘겨받는다. 만료된 claim 의
주인은 아무도 다시 잡지 않은 동안은 그대로 판정을 쓸 수 있다. 시각은 GitHub 이 코멘트에 찍은 createdAt 이다. 판정 이벤트는 id 가 아니라
fp 로 finding 에 붙는다 — 다시 돌려 번호가 바뀌어도 같은 finding 이면 판정이 따라가고, 같은 번호가 다른 finding 에
붙어도 옛 판정이 옮겨 붙지 않는다.
finding 의 정체는 ID(위치 번호)가 아니라 지문(fp, 경로+spec 좌표 또는 경로+제목)이다 — 다음 실행에서 같은
문제가 나오면 이미 뺀 이슈(label code-review-finding)와 지문으로 맞춰 `Tracked in` 으로 표시한다.
"""

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from datetime import datetime, timezone, timedelta
from pathlib import Path

SKILL_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SKILL_DIR))
import moved  # noqa: E402

REPO = Path(os.environ["CODE_REVIEW_REPO"]).resolve() if os.environ.get("CODE_REVIEW_REPO") \
    else SKILL_DIR.parents[2]  # <repo>/.claude/skills/quvi-review — 야간 실행은 worktree 를 가리킨다
PROMPTS = SKILL_DIR / "prompts"
WORK = REPO / "docs" / "code_review"

LABEL_RUN = "code-review"
LABEL_FINDING = "code-review-finding"
LABEL_RESOLVED = "looks-resolved"
LABEL_FIX = "code-review-fix"
COMMENT_LIMIT = 60000
KST = timezone(timedelta(hours=9))

FINDING_START = re.compile(r"^<!-- FINDING:(\d+) -->\s*$")
HEADING = re.compile(r"^### \[(?P<cat>[^\]]+)\] (?P<sev>Critical|Warning|Info): (?P<title>.*)$")
FIELD = re.compile(r"^- \*\*(?P<name>[^*]+)\*\*: (?P<val>.*)$")
# 끊긴 대화가 잡아 둔 finding 이 영영 묶이지 않게 — 한 턴(질문 한 번과 그 처리)은 보통 몇 분에서 수십 분이다
CLAIM_TTL = timedelta(hours=1)
SEV_ORDER = {"critical": 0, "warning": 1, "info": 2}


# ---------------------------------------------------------------- gh

WRITE_CMDS = {("issue", "comment"), ("issue", "create"), ("issue", "edit"), ("issue", "close"), ("label", "create"),
              ("pr", "create"), ("pr", "comment"), ("pr", "close")}
TRANSIENT = re.compile(r"timeout|timed out|connection|temporar|rate limit|HTTP 5\d\d|502|503|504|EOF|reset by peer", re.I)
AUTH = re.compile(r"HTTP 401|bad credentials|authentication|gh auth login|not logged in", re.I)


def _gh_env():
    """CODE_REVIEW_TOKEN_FILE 이 있으면 호출마다 거기서 토큰을 읽는다 — 단기 토큰을 바깥에서 갈아 끼우는 환경(세션 토큰)에서
    몇 시간 도는 실행이 만료로 멈추지 않게 한다. 서비스 신원이 있는 배포에서는 쓸 일이 없다."""
    f = os.environ.get("CODE_REVIEW_TOKEN_FILE")
    if f and Path(f).exists():
        tok = Path(f).read_text(encoding="utf-8").strip()
        if tok:
            return {**os.environ, os.environ.get("CODE_REVIEW_TOKEN_VAR", "GH_ENTERPRISE_TOKEN"): tok}
    return None


def use_current_repo():
    """저장소의 지금 이름을 GitHub 에 물어 GH_REPO 로 정한다. clone 의 remote 가 옛 이름이면 view·create 는 새 이름으로 넘어가지만,
    `--label` 로 거르는 목록은 검색이라 넘어가지 않고 오류 없이 0건을 준다 — 이월할 finding 이 없는 것처럼 새로 시작한다(2026-12-30, q-platform → quvi)."""
    if os.environ.get("GH_REPO"):
        return
    r = subprocess.run([os.environ.get("CODE_REVIEW_GH", "gh"), "api", "repos/{owner}/{repo}", "-q", ".full_name"],
                       cwd=REPO, capture_output=True, text=True, env=_gh_env())
    if r.returncode == 0 and r.stdout.strip():
        os.environ["GH_REPO"] = r.stdout.strip()


def gh(*args, input_text=None, check=True, retries=4):
    """일시 오류(네트워크·5xx·rate limit)는 백오프로 다시 시도한다. 인증 실패는 되풀이하지 않고 바로 알린다 —
    단, 토큰 파일을 쓰는 환경에서는 새 토큰이 올 때까지(최대 25분) 기다린다."""
    use_current_repo()
    cmd = [os.environ.get("CODE_REVIEW_GH", "gh"), *args]
    if tuple(args[:2]) in WRITE_CMDS:
        retries = 0            # 보냈는지 모르는 채 다시 보내면 코멘트·이슈가 중복된다 — 실패는 outbox 가 맡는다
    waited, attempt = 0, 0
    while True:
        r = subprocess.run(cmd, input=input_text, capture_output=True, text=True, env=_gh_env())
        if r.returncode == 0:
            return r.stdout
        if AUTH.search(r.stderr) and os.environ.get("CODE_REVIEW_TOKEN_FILE") and waited < 1500:
            time.sleep(15)
            waited += 15
            continue
        if AUTH.search(r.stderr) or attempt >= retries or not TRANSIENT.search(r.stderr):
            break
        time.sleep(min(2 ** attempt * 2, 30))
        attempt += 1
    if check:
        sys.stderr.write(r.stderr)
        raise SystemExit(f"gh failed: {' '.join(args[:3])} (exit {r.returncode})"
                         + (" [auth]" if AUTH.search(r.stderr) else ""))
    return r.stdout


def gh_json(*args):
    out = gh(*args)
    return json.loads(out) if out.strip() else None


def post_comment(issue, body):
    """코멘트를 올린다. 올리지 못하면 outbox 에 남기고 `flush-outbox` 가 나중에 올린다 — 인증이 끊겨도 결과를 잃지 않는다."""
    if len(body) > COMMENT_LIMIT:
        # unit 코멘트는 cmd_unit_comment 가 finding 경계에서 미리 나눈다. 여기까지 오는 것은 finding 하나가
        # 한도를 넘는 경우뿐이라 자르고 알린다 (자른 블록은 이슈에서 끝이 보이지 않는다).
        print(f"WARN: comment over {COMMENT_LIMIT} chars — truncated", file=sys.stderr)
        body = body[:COMMENT_LIMIT]
        if sum(1 for l in body.splitlines() if l.strip().startswith("```")) % 2:
            body += "\n```"
        if body.count("<details>") > body.count("</details>"):
            body += "\n</details>"
        body += "\n\n_(truncated — full text in docs/code_review/ on the machine that ran it)_\n"
    with tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as f:
        f.write(body)
        path = f.name
    try:
        try:
            gh("issue", "comment", str(issue), "--body-file", path)
        except SystemExit as e:
            box = outbox_dir()
            box.mkdir(parents=True, exist_ok=True)
            name = box / f"{int(time.time() * 1000)}-{issue}.md"
            name.write_text(body, encoding="utf-8")
            print(f"WARN: comment for #{issue} not posted ({e}) — queued at {name}", file=sys.stderr)
    finally:
        os.unlink(path)


def outbox_dir():
    """못 올린 코멘트의 자리 — 야간 실행은 worktree 가 날마다 바뀌므로 CODE_REVIEW_OUTBOX 로 고정한다."""
    return Path(os.environ["CODE_REVIEW_OUTBOX"]) if os.environ.get("CODE_REVIEW_OUTBOX") else WORK / "outbox"


def cmd_flush_outbox(args):
    box = outbox_dir()
    sent = failed = 0
    for f in sorted(box.glob("*.md")) if box.exists() else []:
        issue = f.name.split("-", 1)[1][:-3]
        try:
            gh("issue", "comment", issue, "--body-file", str(f))
            f.unlink()
            sent += 1
        except SystemExit:
            failed += 1
            break           # 인증·네트워크 문제는 다음 것도 같다
    print(json.dumps({"sent": sent, "left": len(list(box.glob('*.md'))) if box.exists() else 0, "failed": failed}))


def ensure_labels():
    # 이미 있으면 create 가 실패한다 — 그대로 둔다 (사람이 바꾼 색·설명을 덮지 않는다)
    gh("label", "create", LABEL_RUN, "--color", "5319E7",
       "--description", "/quvi-review 실행 기록 (단위별 코멘트)", check=False)
    gh("label", "create", LABEL_FINDING, "--color", "D93F0B",
       "--description", "code review finding 중 당장 못 고쳐 뺀 것", check=False)
    gh("label", "create", LABEL_RESOLVED, "--color", "0E8A16",
       "--description", "재확인 agent 가 지금 main 에서는 더 참이 아니라고 본 finding — 닫기는 사람이", check=False)
    gh("label", "create", LABEL_FIX, "--color", "1D76DB",
       "--description", "code review finding 하나를 고친 PR — 야간 실행이 열린 수를 세고 낡으면 다시 고치거나 닫는다", check=False)


def issue_number_from_url(url):
    m = re.search(r"/issues/(\d+)", url.strip())
    if not m:
        raise SystemExit(f"cannot parse issue number from: {url.strip()}")
    return int(m.group(1))


# ---------------------------------------------------------------- findings

def parse_findings(text):
    """finding 블록 → dict 목록. text 는 final.md 또는 unit 코멘트 본문.
    블록은 `<!-- FINDING:NNN -->` 에서 시작해 code fence 밖의 `---` 에서 끝난다 (fence 안의 yaml `---` 는 본문이다)."""
    findings = []
    cur = None
    in_fence = False
    text = moved.here(REPO, text)              # 폴더 이름이 바뀌기 전에 적힌 finding 도 지금 이름으로 읽는다
    for line in text.splitlines():
        if not in_fence:
            m = FINDING_START.match(line)
            if m:
                cur = {"num": m.group(1), "lines": [line], "fields": {}, "raw": {}, "sev": "", "title": "", "cat": ""}
                findings.append(cur)
                continue
        if cur is None:
            if line.strip().startswith("```"):
                in_fence = not in_fence
            continue
        cur["lines"].append(line)
        if line.strip().startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        h = HEADING.match(line)
        if h:
            cur["sev"], cur["title"], cur["cat"] = h.group("sev").lower(), h.group("title").strip(), h.group("cat")
            continue
        f = FIELD.match(line)
        if f:
            name = f.group("name").strip()
            cur["fields"][name] = f.group("val").replace("`", "").strip()
            cur["raw"][name] = f.group("val").strip()
        if line.strip() == "---":
            cur = None
    out = []
    for f in findings:
        fid = f["fields"].get("ID", "")
        if not fid and not f["title"]:
            continue
        f["path"] = first_path(f["raw"].get("File") or f["raw"].get("Found at") or "")
        f["spec"] = spec_coordinate(f["raw"].get("Spec", ""))
        f["fp"] = f["fields"].get("Fingerprint", "").replace("fp:", "") or \
            fingerprint(f["cat"], f["path"], f["spec"], f["title"])
        if not fid:                                         # ID 줄을 빠뜨린 것도 결과다 — 지문으로 이름을 붙인다
            fid = f"noid_{f['fp']}"
            f["fields"]["ID"] = fid
            f["lines"] = set_fields("\n".join(f["lines"]), {"ID": f"`{fid}`"}).splitlines()
        f["id"] = fid
        tracked = f["fields"].get("Tracked in", "")
        f["tracked"] = int(tracked.lstrip("#")) if tracked.lstrip("#").isdigit() else None
        f["block"] = "\n".join(f["lines"])
        out.append(f)
    return out


def set_fields(block, fields):
    """블록의 `- **이름**: 값` 줄을 갈거나 끝(닫는 `---` 앞)에 더한다. fields 는 {이름: 값}, 값이 None 이면 그 줄을 지운다."""
    lines = block.rstrip().splitlines()
    tail = []
    if lines and lines[-1].strip() == "---":
        tail = [lines.pop()]
    out = [l for l in lines if not ((m := FIELD.match(l)) and m.group("name").strip() in fields)]
    out += [f"- **{k}**: {v}" for k, v in fields.items() if v is not None]
    return "\n".join(out + tail)


def first_path(raw):
    """`a/B.java:120-135` (default off at `c.yml:3`) → a/B.java — 첫 backtick 토큰, 줄 번호·범위 제거."""
    m = re.search(r"`([^`]+)`", raw)
    path = m.group(1) if m else (raw.split()[0] if raw.split() else "")
    path = re.sub(r"#L\d.*$", "", path.strip())
    return re.sub(r":\d[\d,\-–~ ]*$", "", path).strip()


def spec_coordinate(raw):
    """`docs/spec/x.md` I3 (설명…) → docs/spec/x.md I3 — 파일과 바로 뒤 좌표 하나만."""
    m = re.match(r"\s*`([^`]+)`[\s—–:\-]*([^\s(]+)?", raw)
    if not m:
        return raw.strip()
    coord = (m.group(2) or "").strip(".,;:")
    return f"{m.group(1)} {coord}".strip()


def fingerprint(cat, path, spec, title):
    """finding 하나의 이름표 — 제목까지 넣는다. 파일과 규칙만으로 만들던 때는 같은 자리의 다른 결함이 한 지문을 나눠 써서, 이월이
    하나만 옮기고 나머지를 버렸고 claim 은 남의 것으로 읽혔다(2026-12-30). 밤마다 바뀌는 제목을 견디는 일은 same_finding 과 dedup 이 한다."""
    path = moved.was(path)
    words = re.sub(r'[^a-z0-9가-힣]+', ' ', moved.was(title).lower()).strip()
    key = f"intent|{path}|{spec}|{words}" if cat == "Intent" and spec else f"{cat.lower()}|{path}|{words}"
    return hashlib.sha1(key.encode("utf-8")).hexdigest()[:10]


def fp2(f):
    """지문 v2 — 이월 finding 과 새 finding 을 맞추는 키. intent 는 spec 파일·규칙 ID·코드 경로(위치·제목에 안 흔들린다),
    그 밖은 코드 경로와 제목. 저장된 지문(`Fingerprint`)은 그대로 두고, 맞출 때만 쓴다."""
    path = moved.was(f.get("path", ""))
    if f.get("cat") == "Intent" and f.get("spec"):
        parts = f["spec"].split()
        spec = os.path.basename(parts[0]).removesuffix(".md")
        rule = (parts[1] if len(parts) > 1 else "").lstrip("§").strip(".,;:")
        return f"intent|{spec}|{rule}|{path}"
    return f"{f.get('cat', '').lower()}|{path}|{re.sub(r'[^a-z0-9가-힣]+', ' ', f.get('title', '').lower()).strip()}"


def title_tokens(title):
    return {t for t in re.findall(r"[a-z0-9가-힣]{3,}", title.lower())}


INTENT_SAME_TITLE = 0.5    # 규칙·파일이 같은 intent 둘이 같은 문제로 보이는 제목 겹침 — 다시 찾은 것은 대개 넘고, 같은 자리의 다른 결함은 못 넘는다


def same_finding(a, b, strict=False):
    """같은 문제인가 — fp2 가 같거나, 같은 파일(전체 경로)의 같은 범주에서 제목 단어가 7할 넘게 겹친다 (hygiene 은 제목이 매번 달라진다).
    intent 는 규칙 ID 가 다르면 다른 문제다. 파일 이름만 같은 다른 디렉터리의 파일은 같은 것으로 치지 않는다.
    strict: intent 는 fp2 가 같아도 제목이 겹쳐야 같다 — 같은 규칙·같은 파일에 결함이 여럿일 수 있다. 이월 finding 을
    다시 찾은 것과 맞출 때(제목이 밤마다 바뀐다)는 끄고, 이미 다룬 것·이번 실행의 다른 블록과 맞춰 버릴 때 켠다
    (그때 놓친 진짜 중복은 dedup agent 가 제목·본문으로 다시 묶는다)."""
    if fp2(a) == fp2(b):
        if not (strict and a.get("cat") == "Intent"):
            return True
        ta, tb = title_tokens(a.get("title", "")), title_tokens(b.get("title", ""))
        return bool(ta and tb) and len(ta & tb) / len(ta | tb) >= INTENT_SAME_TITLE
    if a.get("cat") != b.get("cat") or not a.get("path") or moved.was(a["path"]) != moved.was(b.get("path") or "") or a.get("cat") == "Intent":
        return False
    ta, tb = title_tokens(a.get("title", "")), title_tokens(b.get("title", ""))
    return bool(ta and tb) and len(ta & tb) / len(ta | tb) >= 0.7


def summary_table(text):
    m = re.search(r"^## Summary\s*$", text, re.MULTILINE)
    if not m:
        return []
    rows = []
    for line in text[m.end():].splitlines():
        if line.startswith("|"):
            rows.append(line)
        elif rows:
            break
    return rows


def tracked_findings():
    """열린 spin-off 이슈의 지문 → 번호."""
    items = gh_json("issue", "list", "--label", LABEL_FINDING, "--state", "open",
                    "--limit", "5000", "--json", "number,body") or []
    fp_map = {}
    for it in items:
        for fp in re.findall(r"fp:([0-9a-f]{10})", it.get("body", "") or ""):
            fp_map.setdefault(fp, it["number"])
    return fp_map


# ---------------------------------------------------------------- drift (git)
# 여기는 finding 을 "다시 볼 필요가 있나" 만 정한다 — 기준 commit 뒤로 가리킨 줄 근처·인용한 코드·spec 문장이
# 그대로면 current(사람에게 바로 낸다), 아니면 재확인 agent 몫이다. 참·거짓 판단은 agent 가 한다.

def git(*args, check=True):
    r = subprocess.run(["git", "-C", str(REPO), *args], capture_output=True, text=True, env=_gh_env())
    if check and r.returncode != 0:
        sys.stderr.write(r.stderr)
        raise SystemExit(f"git failed: {' '.join(args[:3])} (exit {r.returncode})")
    return r


def head_sha():
    return git("rev-parse", "HEAD").stdout.strip()


def target_rev(at=None):
    """재확인의 기준 — 주지 않으면 원격 main 의 지금 끝 (로컬 checkout 이 아니라)."""
    if at:
        if re.fullmatch(r"[0-9a-f]{40}", at):
            fetch_commit(at)
        return git("rev-parse", f"{at}^{{commit}}").stdout.strip()
    git("fetch", "-q", "origin", "main")
    return git("rev-parse", "origin/main").stdout.strip()


def have_commit(sha):
    return bool(sha) and git("cat-file", "-e", f"{sha}^{{commit}}", check=False).returncode == 0


def fetch_commit(sha):
    """commit 하나만 받는다 — 역사를 깊게 받지 않으니 shallow clone·sandbox 에서도 같게 돈다 (diff 는 두 tree 만 있으면 된다)."""
    if sha and not have_commit(sha):
        git("fetch", "-q", "--depth=1", "origin", sha, check=False)
    return sha if have_commit(sha) else None


_ANCHOR_AT = {}


def main_commit_at(stamp):
    """그 시각에 main 의 끝이던 commit (GitHub 에 묻는다)."""
    if stamp not in _ANCHOR_AT:
        out = gh("api", f"repos/{{owner}}/{{repo}}/commits?sha=main&until={stamp}&per_page=1",
                 "--jq", ".[0].sha", check=False).strip()
        _ANCHOR_AT[stamp] = out or None
    return _ANCHOR_AT[stamp]


def resolve_anchor(f, head=None):
    """finding 의 기준 commit. 코멘트에 sha 가 없으면(옛 형식) 코멘트 시각의 main commit."""
    if f.get("anchor") and fetch_commit(f["anchor"]):
        return f["anchor"]
    return fetch_commit(main_commit_at(f["posted_at"])) if f.get("posted_at") else None


def strip_line(tok):
    tok = re.sub(r"#L\d.*$", "", tok.strip())
    return re.sub(r":\d[\d,\-–~ ]*$", "", tok).strip()


def finding_paths(f):
    """(코드 경로들, spec 경로) — 코드 좌표 필드의 backtick 경로 전부와 intent 의 spec 파일."""
    code = []
    for name in ("File", "Found at", "Location"):
        for tok in re.findall(r"`([^`]+)`", f["raw"].get(name, "")):
            p = strip_line(tok)
            if "/" in p and " " not in p and not p.startswith("http") and p not in code:
                code.append(p)
    spec = f["spec"].split()[0] if f.get("spec", "").startswith("docs/") else None
    return code, spec


QUOTE_FIELDS = {"Evidence": "code", "Code evidence": "code", "Spec quote": "spec"}
BLOCK_FIELD = re.compile(r"^- \*\*(?P<name>[^*]+)\*\*")
NEAR = 20          # 좌표 줄에서 이만큼 안쪽이 바뀌었으면 finding 이 걸린 곳이 바뀐 것으로 본다


def squash(text):
    """글자·숫자만 남긴다 — 줄바꿈·들여쓰기·markdown 강조·구두점 차이로 같은 문장을 놓치지 않게."""
    return re.sub(r"[^0-9A-Za-z가-힣]+", "", text)


def finding_quotes(block):
    """{'code': [..], 'spec': [..]} — Evidence 의 code fence 안 줄, Spec quote 의 `>` 줄 (squash 한 값).
    리뷰 agent 는 인용한 줄 끝에 제 주석(`// 여기서 …`)을 붙이고 주석만인 줄을 끼워 넣는다 — 그것은 파일에 없으니
    코드 부분만 본다. 짧은 줄과 생략 표시가 든 줄은 뺀다."""
    out = {"code": [], "spec": []}
    kind, in_fence = None, False
    for line in block.splitlines():
        m = BLOCK_FIELD.match(line)
        if m and not in_fence:
            kind = QUOTE_FIELDS.get(re.sub(r"\s*\(.*$", "", m.group("name")).strip())
            continue
        if kind is None:
            continue
        if line.strip().startswith("```"):
            in_fence = not in_fence
            continue
        text = line.strip()
        if kind == "spec":
            if not text.startswith(">"):
                continue
            text = text.lstrip("> ")
        else:
            if not in_fence or text.startswith(("//", "#", "/*", "*")):
                continue
            text = re.sub(r"\s//.*$", "", text)
        if "..." in text or "…" in text:
            continue
        t = squash(moved.same(text))
        if len(t) >= 10:
            out[kind].append(t)
    return out


_BLOB = {}


def blob(rev, path):
    """rev 의 path 를 squash 한 본문, 없으면 None."""
    if (rev, path) not in _BLOB:
        p = path_at(rev, path)
        _BLOB[(rev, path)] = squash(moved.same(git("show", f"{rev}:{p}").stdout)) if p else None
    return _BLOB[(rev, path)]


def path_at(rev, path):
    """rev 에서 그 파일의 경로 — 폴더 이름이 바뀌기 전 commit 이면 옛 이름. 없으면 None."""
    return next((p for p in dict.fromkeys((path, moved.now(path), moved.was(path)))
                 if git("cat-file", "-e", f"{rev}:{p}", check=False).returncode == 0), None)


_HUNKS = {}


def hunks(anchor, head, path):
    """anchor 쪽 줄 번호로 본 바뀐 구간 목록 [(start, end)] — 바뀐 곳이 없으면 []."""
    if (anchor, path, head) not in _HUNKS:
        was, now = path_at(anchor, path), path_at(head, path)
        r = git("diff", "-U0", *([f"{anchor}:{was}", f"{head}:{now}"] if was and now else [anchor, head, "--", was or now or path]), check=False)
        spans = []
        for m in re.finditer(r"^@@ -(\d+)(?:,(\d+))? .*\n((?:[-+\\].*\n?)*)", r.stdout, re.M):
            side = lambda sign: [moved.same(l[1:]) for l in m.group(3).splitlines() if l[0] == sign]
            if side("-") == side("+"):                     # 폴더·패키지 이름만 바뀐 줄
                continue
            a, n = int(m.group(1)), int(m.group(2) or 1)
            spans.append((a, a + max(n, 1) - 1))
        _HUNKS[(anchor, path, head)] = spans
    return _HUNKS[(anchor, path, head)]


def finding_lines(f):
    """{경로: (첫 줄, 끝 줄)} — 코드 좌표에 줄 번호가 있는 것만."""
    out = {}
    for name in ("File", "Found at", "Location"):
        for tok in re.findall(r"`([^`]+)`", f["raw"].get(name, "")):
            m = re.match(r"(.+?)(?::|#L)(\d+)(?:\s*[-–~]\s*L?(\d+))?", tok.strip())
            if m:
                out.setdefault(m.group(1), (int(m.group(2)), int(m.group(3) or m.group(2))))
    return out


def drift(f, head):
    """{'class': current|touched|quote-missing|gone|unknown, ...}. current 만 다시 볼 필요가 없다.
    current 는 "가리킨 곳 근처와 인용이 그대로다" 이지 "참이다" 가 아니다 — 그건 리뷰가 이미 판정했다."""
    anchor = resolve_anchor(f, head)
    code, spec = finding_paths(f)
    base = {"anchor": anchor, "head": head, "paths": code + ([spec] if spec else [])}
    if not anchor:
        return base | {"class": "unknown", "why": "기준 commit 을 찾지 못했다"}
    if not code:
        return base | {"class": "unknown", "why": "코드 좌표가 없다"}
    if all(blob(anchor, p) is None for p in code):
        return base | {"class": "unknown", "why": "가리킨 파일이 기준 commit 에 없다 (좌표가 틀렸을 수 있다)"}
    moved = [p for p in base["paths"] if hunks(anchor, head, p)]
    if not moved:
        return base | {"class": "current", "changed": []}
    gone = [p for p in moved if blob(head, p) is None]
    if gone:
        return base | {"class": "gone", "changed": moved, "gone": gone}
    q = finding_quotes(f["block"])
    now_code = "".join(blob(head, p) or "" for p in code)
    missing = [l for l in q["code"] if l not in now_code]
    if spec:
        missing += [l for l in q["spec"] if l not in (blob(head, spec) or "")]
    if missing:
        return base | {"class": "quote-missing", "changed": moved, "missing": len(missing)}
    lines = finding_lines(f)
    near = []
    for p in moved:
        if p == spec:
            if not q["spec"]:          # 인용이 없으면 spec 이 바뀐 것만으로 다시 본다
                near.append(p)
        elif p not in lines:           # 줄 번호가 없으면 어디가 바뀌었든 다시 본다
            near.append(p)
        else:
            lo, hi = lines[p]
            if any(a <= hi + NEAR and b >= lo - NEAR for a, b in hunks(anchor, head, p)):
                near.append(p)
    if near:
        return base | {"class": "touched", "changed": near}
    return base | {"class": "current", "changed": [], "moved_elsewhere": moved}


_COMMITS = {}


def _path_commits(head, path, since):
    # 재확인 프롬프트는 finding 마다 이걸 부르고, 같은 파일·같은 기준 commit 의 finding 이 수십 개씩이다 — 한 번만 묻는다
    k = (head, path, since)
    if k not in _COMMITS:
        out = gh("api", f"repos/{{owner}}/{{repo}}/commits?sha={head}&path={path}&since={since}&per_page=10",
                 "--jq", '.[] | "\\(.sha[:8]) \\(.commit.committer.date[:10]) \\(.commit.message | split("\\n")[0])"',
                 check=False)
        _COMMITS[k] = out.splitlines()
    return _COMMITS[k]


def commits_between(anchor, head, paths):
    """anchor 뒤로 그 경로들을 건드린 main 의 commit. anchor 가 head 의 조상으로 로컬에 이어져 있으면 로컬 역사로, 아니면
    (얕은 clone) GitHub 에 묻는다 — 재확인 프롬프트는 finding 마다 이걸 불러, API 로만 하면 수천 번을 차례로 부른다."""
    paths = list(dict.fromkeys(x for p in paths for x in (p, moved.was(p))))
    if have_commit(anchor) and git("merge-base", "--is-ancestor", anchor, head, check=False).returncode == 0:
        out = git("log", "--format=%H %cs %s", "-n", "15", f"{anchor}..{head}", "--", *paths, check=False).stdout
        return [f"{l[:8]} {l[41:]}" for l in out.splitlines() if l]
    epoch = git("show", "-s", "--format=%ct", anchor, check=False).stdout.strip()
    since = datetime.fromtimestamp(int(epoch or 0), timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    seen = {}
    for p in paths:
        for line in _path_commits(head, p, since):
            if not line.startswith(anchor[:8]):
                seen.setdefault(line.split(" ", 1)[0], line)
    return list(seen.values())[:15]


# ---------------------------------------------------------------- commands

HYGIENE_PROJECTS = {
    "quvi": "quvi-data/src/main/java/com/daquv/quvi/",
    "quring-agent": moved.here(REPO, "quvi-agent/src/main/java/com/daquv/quviagent/"),
    "quring-web": moved.here(REPO, "quvi-web/"),
}
AXES = {"sec": "Security", "perf": "Performance", "rel": "Reliability", "maint": "Maintainability",
        "test": "Testability", "obs": "Observability", "state": "State Coherence", "ui": "UI", "code": "Code Hygiene"}
CODE_AXES = ("sec", "perf", "rel", "maint", "test", "obs")     # `code` 축 하나가 한 번 읽고 보는 축들 (야간이 바뀐 파일에 쓴다)
# 야간 UI/UX 단계(ui_track.py)의 버그가 서는 단위. 이름은 이미 올라간 실행 이슈의 표식에 적혀 있어 web_quvi 가 저장소에서 빠진 뒤에도
# 그대로 둔다. 사람이 고르는 단위가 아니다 — 화면은 야간 단계만 본다.
UX_UNIT = "hygiene:web_quvi:ui"

_Q = "quvi-data/src/main/java/com/daquv/quvi/"
# 영역 단위 — 제품 영역 하나를 큰 목표 하나로 본다(prompts/area.md). 경로는 출발점일 뿐 agent 는 어디로든 따라간다.
# 바뀐 파일은 앞에서부터 처음 맞는 영역에 든다(그래서 agent/tool 이 agent/ 보다 앞). 모듈마다 자기 영역이 있고, rest 는 정말 남는 것만
# 받는다 — 새 모듈이 생겨 rest 로 새면 area_gaps 가 실행 로그에 알린다.
# `specs` 는 spec 이름의 접두어, 앞에 `=` 가 있으면 그 이름 하나다.
def _agent(*names):
    """quvi-agent 의 패키지 — 본문과 그 테스트."""
    return [f"quvi-agent/src/{t}/java/com/daquv/quviagent/{n}/" for n in names for t in ("main", "test")]


AREAS = {
    "agent_runtime": {"title": "quvi-agent: the turn itself — the runtime loop and its tools, the LLM adapters and sidecars, sessions, "
                               "the MCP client", "paths": _agent(
        "runtime", "llm", "llmsetting", "allowance", "limit", "usage", "adapter", "session", "coordination", "stream", "mcp",
        "mcpregistry", "mcpserver", "askorder", "toolscreen", "screentext", "commandrule", "permission") + ["quvi-agent/sidecar/"],
        "specs": ("=agent", "agent_boundary", "orchestrator_adapter", "conversation", "session_wait", "sub_session", "ask_order",
                  "tool_screen", "mcp_client", "mcp_fuse", "messages", "web_search", "llm_provider")},
    "agent_workspace": {"title": "quvi-agent: what a conversation works on — files, sandbox, remote servers, the person's PC, apps, "
                                 "triggers, notifications", "paths": _agent(
        "workspace", "sandbox", "remotedir", "pccall", "nativeapp", "apps", "market", "trigger", "push", "voice", "dictation",
        "customcontext", "starterquestion") + ["quvi-agent/sandbox/"],
        "specs": ("sandbox", "remote_dirs", "pc_files", "pc_use", "quvi_app", "app_prompt", "market", "quring_trigger", "notification",
                  "starter_question", "agent_custom_context")},
    "agent_platform": {"title": "quvi-agent: people and the platform — accounts, sign-in, Groups, roles, settings, secrets, stores, "
                                "changesets, relays, and everything of quvi-agent no other area holds", "paths": ["quvi-agent/"],
        "specs": ("=quring", "quring_identity", "auth_and_roles", "agent_ops", "audit_log", "announcement", "secret_at_rest", "quvi_link",
                  "egress_transport", "proxy", "web_auth", "service_seam")},
    "quring_web": {"title": "quvi-web: the screens people use (TypeScript under frontend/src) and the server in front of them",
                   "paths": ["quvi-web/"],
                   "specs": ("app_shell", "chat_workspace", "ui_ux", "ui_glossary", "web_integration", "web_auth", "conversation_list",
                             "list_folder", "approval")},
    "quvi_desktop": {"title": "quvi-desktop: the Electron app — main process, preload bridges, windows, the PC's files and the update",
                     "paths": ["quvi-desktop/"], "specs": ("pc_files", "pc_use", "app_shell", "quvi_link", "ui_ux")},
    "quvi_mobile": {"title": "quvi-mobile: the phone app — shell, sign-in, push, files, update", "paths": ["quvi-mobile/"],
                    "specs": ("mobile_app", "notification")},
    "apps": {"title": "apps/: the admin app, the kit apps are built on, and their tests", "paths": ["apps/"],
             "specs": ("quvi_app", "agent_ops", "ui_ux", "eval_infrastructure", "query_guard", "trace")},
    "operator_tools_mcp": {"title": "quvi-data: the operator tools and MCP", "paths": [
        _Q + p for p in ("agent/tool/", "service/branchcontext/", "service/mcp/", "service/mcpevent/", "service/toolpolicy/",
                         "service/guardrail/", "service/tool/", "service/tooltuning/")],
        "specs": ("mcp_", "tui", "console_chat")},
    "question_path": {"title": "quvi-data: the question path — NL2SQL, SQL execution, results and reports", "paths": [
        _Q + p for p in ("agent/", "service/agent/", "service/nl2sql/", "service/workflow/", "service/federation/",
                         "service/pipeline/", "service/schemalinking/", "service/expressionlinking/", "service/decision/",
                         "service/sql/", "sqlast/", "service/prompt/", "service/responseformat/", "service/answertemplate/",
                         "service/canvas/", "service/report/", "service/download/", "fileextract/", "service/document/", "chat/")],
        "specs": ("nl2sql_runtime", "pipeline", "federation", "sql_", "document", "report", "response_format", "follow_up",
                  "query_breakdown", "analysis_functions", "display_masking", "access_shaping", "decision", "decoding_rule",
                  "inquiry_purpose")},
    "semantic_layer": {"title": "quvi-data: the Semantic Layer and the shared resource layers (entity, repository, dto, changesets, seed)",
                       "paths": [_Q + p for p in ("service/sl/", "service/checkpoint/", "service/agentcustomcontext/",
                                                  "service/context/", "service/decoding/", "service/columnprofile/",
                                                  "service/introspection/", "service/savedsql/", "service/suggestion/",
                                                  "service/signal/", "service/anomaly/", "service/prospector/",
                                                  "service/issue/", "entity/", "repository/", "dto/", "migration/")]
                       + ["quvi-data/src/main/resources/db/", "quvi-data/src/main/resources/seed/"],
                       "specs": ("semantic_layer", "sl_", "code_mapping", "column_", "agent_custom_context", "context", "decoding_rule",
                                 "data_layer", "suggestion", "issue", "anomaly", "resources_version", "universe", "voc")},
    "operations": {"title": "quvi-data: operations and the platform — Query Guard, audit, auth, eval, trace, notifications, config, "
                            "the classes directly in service/, quvi-data's tests and everything in quvi-data/ outside src/main/java",
                   "paths": ["quvi-data/"],
                   "specs": ("query_guard", "audit_log", "auth_and_roles", "eval_infrastructure", "trace", "observability",
                             "notification", "config_binding", "deployment", "secret_at_rest", "db_connection", "survey",
                             "multidialect")},
    "rest": {"title": "the scripts, the contracts, quvllm-plugin, CI and the docs outside docs/spec — everything no module holds",
             "paths": ["script/", "contracts/", "quvllm-plugin/", ".github/", "docs/", ""], "specs": ("service_seam", "deployment")},
}
for _a in AREAS.values():                      # 새 이름으로 적고, 아직 옮기지 않은 저장소에서는 옛 이름으로 읽는다
    _a["paths"] = [moved.here(REPO, p) for p in _a["paths"]]
CODE_EXT = (".java", ".kt", ".swift", ".js", ".mjs", ".cjs", ".jsx", ".ts", ".tsx", ".html", ".css", ".py", ".sh")


def dead_paths(files):
    """파일이 하나도 없는 영역 경로 — 폴더 이름이 바뀌었는데 AREAS 가 따라가지 않았다는 뜻이다. 그 영역은 실패하지 않고 조용히 빈다."""
    return [p for a in AREAS.values() for p in a["paths"] if p and "/src/test/" not in p and not any(f.startswith(p) for f in files)]


def area_gaps(files):
    """rest 가 받은 코드 파일이 많은 최상위 폴더 [(폴더, 파일 수)] — 새 모듈이 생겼는데 영역이 없다는 뜻이다. quring 쪽 네 모듈이
    저장소에 들어온 뒤 한 달 동안 그 코드 5천여 파일이 rest 하나에 들어가 있었다."""
    own, n = tuple(p for p in AREAS["rest"]["paths"] if p), {}
    for f in files:
        if f.endswith(CODE_EXT) and "/" in f and area_of(f) == "rest" and not f.startswith(own):
            top = f.split("/", 1)[0]
            n[top] = n.get(top, 0) + 1
    return sorted(((t, c) for t, c in n.items() if c >= 20), key=lambda x: -x[1])


# 영역을 가로지르는 구조 — 패키지 트리 전체를 한 번에 본다(같은 종류가 두 자리에, 은퇴한 이름의 패키지). 
STRUCTURE = "structure"
AREA_GOAL = """Find what would hurt a user, trip up a new maintainer, or let a defect survive unnoticed: code that does not do what
the product promises (the specs in `docs/spec/`), defects in behaviour, security, data or concurrency, and problems in the
codebase's structure and names — packages, classes and files whose names no longer match what they hold or what the
product calls things, the same kind of thing kept in two places, piles that grew without shape, leftovers nobody reads
any more, and defects that live on after code was moved around. How you look and how deep you go is up to you."""
# 구조 단위에 넓은 목표를 주면 동작 결함을 찾으러 흩어져 트리를 쓰지 않았다 — 이 단위의 목표는 배치와 이름뿐이다
STRUCTURE_GOAL = """Judge how the repository is organised and named; other agents review behaviour, but write down
a defect you come across. Would a new
maintainer find each thing where its name says, and only there? Look for the same kind of thing kept in two or more places
(two folders for one concept, one domain split across packages), packages, classes and files named after a concept the
product retired or forbids or that no longer matches what they hold, piles that grew without shape, mixed naming styles,
and files nothing reads. Start from the whole tree, compare folders with each other, and open files only to confirm what
the tree suggests. How you go about it is up to you."""


def area_of(path):
    """바뀐 파일 → 영역 이름. docs/spec 은 영역이 아니다(intent 가 본다)."""
    if path.startswith("docs/spec/"):
        return None
    for name, a in AREAS.items():
        if any(path.startswith(p) for p in a["paths"]):
            return name
    return None


def area_specs(name):
    pre = AREAS[name]["specs"]
    return [s for s in spec_slugs() if any(s == p[1:] if p.startswith("=") else s.startswith(p) for p in pre)]


def write_structure_tree(out):
    """패키지·폴더마다 파일 수와 파일 이름 — 구조 점검 agent 가 트리 전체를 한 눈에 보게."""
    folders = {}
    for f in git("ls-files").stdout.splitlines():
        folders.setdefault(os.path.dirname(f), []).append(Path(f).stem)
    skip = {"vendor", "libs", "node_modules", "fonts", "images", "img", ".claude", "changelog"}
    lines = ["# Package and folder tree", "", "Each line: folder — number of files — file names (without extension).", ""]
    for d, files in sorted(folders.items()):
        parts = set(d.split("/"))
        if parts & skip or d.startswith("docs/") or (d.startswith("apps/_test/") and d.count("/") > 2):
            continue
        shown = ", ".join(sorted(files))
        lines.append(f"{d or '(repo root)'}/ — {len(files)} — {shown}")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return out


CARD_HEAD = re.compile(r"^#### ([A-Z]{1,5}-[A-Z]*\d+(?:\.\d+|-[A-Z]|[A-Za-z])?) · ", re.M)


def spec_cards(slug, root=None):
    """spec 의 규칙 카드 ID 를 파일 순서대로. 카드 없는 spec(ui_glossary 등)은 []."""
    f = (root or REPO) / "docs" / "spec" / f"{slug}.md"
    return CARD_HEAD.findall(f.read_text(encoding="utf-8")) if f.exists() else []


def scope_file(key):
    return WORK / "scopes" / f"{key}.scope"


def spec_slugs():
    d = REPO / "docs" / "spec"
    return sorted(p.stem for p in d.glob("*.md")
                  if p.name not in ("AGENTS.md", "README.md") and not p.name.startswith("_"))


def split_tag(unit):
    """`hygiene:quvi:sec@20261029` → (`hygiene:quvi:sec`, `20261029`). 태그는 같은 단위의 부분 실행을 따로 쌓는 이름이다 —
    범위를 줄인 실행이 같은 단위의 전체 실행 finding 을 갈아 끼우지 않게 한다."""
    base, _, tag = unit.partition("@")
    return base, tag


def unit_key(unit):
    unit, tag = split_tag(unit)
    sfx = f"_{tag}" if tag else ""
    if unit.startswith("intent:"):
        return "intent_" + unit.split(":", 1)[1] + sfx
    if unit.startswith("area:"):
        return "area_" + unit.split(":", 1)[1] + sfx
    _, proj, axis = unit.split(":")
    return f"{proj}_{axis}{sfx}"


def expand_units(args):
    out = []

    def hyg(projs, axes):
        for pj in projs:
            if pj not in HYGIENE_PROJECTS:
                raise SystemExit(f"unknown project '{pj}' (valid: {', '.join(HYGIENE_PROJECTS)})")
            for ax in axes:
                if ax not in AXES:
                    raise SystemExit(f"unknown axis '{ax}' (valid: {', '.join(AXES)})")
                if ax == "ui":
                    raise SystemExit("axis 'ui' is not a unit to pick - screens are reviewed by the nightly UI/UX stage (NIGHTLY_RUN.md)")
                out.append(f"hygiene:{pj}:{ax}")

    for a in args or ["all"]:
        if a in ("all",):
            out += [f"intent:{s}" for s in spec_slugs()]
            hyg(list(HYGIENE_PROJECTS), AXES_ALL)
        elif a in ("intent", "intent:all"):
            out += [f"intent:{s}" for s in spec_slugs()]
        elif a in ("hygiene", "hygiene:all"):
            hyg(list(HYGIENE_PROJECTS), AXES_ALL)
        elif a in ("area", "area:all"):
            out += [f"area:{n}" for n in AREAS] + [f"area:{STRUCTURE}"]
        elif a.startswith("area:"):
            base, tag = split_tag(a)
            name = base.split(":", 1)[1]
            if name not in AREAS and name != STRUCTURE:
                raise SystemExit(f"unknown area '{name}' (valid: {', '.join(list(AREAS) + [STRUCTURE])})")
            if tag and not re.fullmatch(r"[0-9A-Za-z-]+", tag):
                raise SystemExit(f"bad tag in '{a}'")
            out.append(a)
        elif a.startswith("hygiene:") and "@" in a:
            base, tag = split_tag(a)
            if not re.fullmatch(r"[0-9A-Za-z-]+", tag) or base.count(":") != 2:
                raise SystemExit(f"bad tagged unit '{a}' (hygiene:<project>:<axis>@<tag>)")
            if base == UX_UNIT:
                out.append(a)
                continue
            before = len(out)
            hyg([base.split(":")[1]], [base.split(":")[2]])
            out[before:] = [f"{u}@{tag}" for u in out[before:]]
        elif a.startswith("hygiene:"):
            parts = a.split(":")
            projs = list(HYGIENE_PROJECTS) if parts[1] in ("", "all") else parts[1].split(",")
            axes = AXES_ALL if len(parts) < 3 or parts[2] in ("", "all") else parts[2].split(",")
            hyg(projs, axes)
        else:
            base, tag = split_tag(a)
            if tag and not re.fullmatch(r"[0-9A-Za-z-]+", tag):
                raise SystemExit(f"bad tag in '{a}'")
            slug = base.split(":", 1)[1] if base.startswith("intent:") else base
            slug = slug[:-3] if slug.endswith(".md") else slug
            if slug not in spec_slugs():
                raise SystemExit(f"unknown unit or spec '{a}' (specs: docs/spec/*.md, or intent:/hygiene:)")
            out.append(f"intent:{slug}" + (f"@{tag}" if tag else ""))
    seen, uniq = set(), []
    for u in out:
        if u not in seen:
            seen.add(u)
            uniq.append(u)
    return uniq


AXES_ALL = [ax for ax in AXES if ax not in ("code", "ui")]     # 사람이 고르는 "전부"는 축별로 돈다 — `code` 는 그 여섯 축을 합친 것


def doc_convention():
    f = REPO / "docs" / "DOC_CONVENTION.md"
    return f if f.exists() else None


def target_paths():
    """intent agent 가 규칙의 구현을 찾을 소스 뿌리 — Java 모듈과, 화면·앱·사이드카의 TypeScript·JS."""
    java = sorted(str(p.relative_to(REPO)) + "/" for p in REPO.glob("*/src/main/java/com/daquv/*") if p.is_dir())
    other = tuple(moved.here(REPO, p) for p in ("quvi-web/frontend/src/", "quvi-agent/sidecar/", "quvi-agent/sandbox/")) + ("quvi-desktop/src/", "quvi-mobile/src/", "apps/")
    return java + [p for p in other if (REPO / p).is_dir()]


def cmd_units(args):
    units = expand_units(args.units)
    if args.json:
        print(json.dumps([{"unit": u, "key": unit_key(u)} for u in units], ensure_ascii=False, indent=2))
    else:
        print("\n".join(units))
        print(f"# {len(units)} units ({sum(u.startswith('intent:') for u in units)} intent, "
              f"{sum(u.startswith('hygiene:') for u in units)} hygiene)", file=sys.stderr)


def cmd_preflight(args):
    f = doc_convention()
    if not f:
        print(f"docs/DOC_CONVENTION.md not found in {REPO} — fetch main", file=sys.stderr)
        raise SystemExit(1)
    print(json.dumps({"doc_convention": str(f), "target_paths": target_paths()}, ensure_ascii=False))


def fill(template, values):
    # 한 번에 치환한다 — 채워 넣은 값(spec·코드 본문)에 든 {{...}} 를 다시 자리표시자로 읽지 않는다
    left = sorted(set(re.findall(r"\{\{(\w+)\}\}", template)) - set(values))
    if left:
        raise SystemExit(f"unfilled placeholders: {left}")
    return re.sub(r"\{\{(\w+)\}\}", lambda m: values[m.group(1)], template)


HYGIENE_EXTRA = {
    ("*", "state"): """## Methodology (CRITICAL — this axis uses a different approach)
Do NOT walk files module-by-module. Instead:
1. Start by identifying state/DTO classes in dto/, state/ packages — classes with 3+ mutable fields
2. For each significant state class, use Grep to trace EVERY field's setter and getter usage across the entire project
3. Analyze: (a) fields never set (dead), (b) fields always set/cleared together (should be one object), (c) fields derivable from other fields (redundant), (d) fields set on some paths but not others (inconsistent)
4. Examine multi-layer state management: in-memory caches vs DB state vs registry — look for desync risks
5. Check implicit resolution patterns: values from multiple sources without explicit priority""",
}


def render_review(unit, key, scope_files):
    if unit.startswith("area:"):
        name = split_tag(unit)[0].split(":", 1)[1]
        if name == STRUCTURE:
            tree = write_structure_tree(WORK / "structure_tree.md")
            start = (f"**the structure of the whole repository** — not one area. The package and folder tree, with file "
                     f"counts and file names, is in `{os.path.relpath(tree, REPO)}`; read it first, then open whatever "
                     "you need. Look across areas: the same kind of thing kept in two places, packages and classes whose "
                     "names no longer match what they hold or what the product calls things (`docs/spec/ui_glossary.md` "
                     "lists retired and forbidden words), piles that grew without shape, files nothing reads.")
            specs = "docs/spec/ui_glossary.md"
        else:
            a = AREAS[name]
            start = (f"**{a['title']}** — start from: " + ", ".join(f"`{p or '(repository root files)'}`" for p in a["paths"])
                     + ". Other agents cover the other areas, so go deep here — but follow anything that leads outside it.")
            specs = ", ".join(f"`docs/spec/{s}.md`" for s in area_specs(name)) or "(none in particular)"
        kf = WORK / "scopes" / f"{key}.known"
        known = kf.read_text(encoding="utf-8").strip() if kf.exists() else ""
        if known.count("\n") > 200:                          # 긴 목록은 프롬프트에 싣지 않고 자리를 알려 준다
            known = f"{known.count(chr(10)) + 1} findings, one a line, in `{os.path.relpath(kf, REPO)}` — search it for the file before you report"
        known = (f"These are already reported and still open — do not report them again; spend your time on what is not "
                 f"on this list:\n{known}") if known else "Nothing is reported for this area yet."
        uf = WORK / "scopes" / f"{key}.unread"
        unread = uf.read_text(encoding="utf-8").strip() if uf.exists() else ""
        unread = ("## Changed and not read yet\nThese files changed and no review has opened them since. Open them first, as many as you "
                  f"can read well; what you leave is given to the next review:\n{unread}\n") if unread else ""
        mf = WORK / "scopes" / f"{key}.missed"
        missed = mf.read_text(encoding="utf-8").strip() if mf.exists() else ""
        missed = ("## Missed lately\nPeople found and fixed these kinds after this review had passed them. Look for their like "
                  f"in your area:\n{missed}\n") if missed else ""
        return fill((PROMPTS / "area.md").read_text(encoding="utf-8"),
                    {"key": key, "start": start, "specs": specs, "known": known, "missed": missed, "unread": unread,
                     "goal": STRUCTURE_GOAL if name == STRUCTURE else AREA_GOAL})
    if unit.startswith("intent:"):
        slug = unit.split(":", 1)[1]
        dc = doc_convention()
        if not dc:
            raise SystemExit("DOC_CONVENTION.md not found — run `review.py preflight`")
        slug = split_tag(slug)[0]
        sf = scope_file(key)
        note = ""
        if sf.exists():
            ids = sf.read_text(encoding="utf-8").split()
            note = ("\n## Scope — only these rule cards\nReview ONLY the following rule cards of the spec (find each by its `#### <ID> ·` "
                    "heading; read the whole card, its Code line names where to look): " + ", ".join(ids) + ".\n"
                    "Ignore every other card. In the coverage file write one line per card: `<ID>: checked` (you traced it "
                    "through the code), `<ID>: partial — <what is left to look at>`, or `<ID>: not checked — <why>`.\n")
            lf = WORK / "scopes" / f"{key}.left"
            left = lf.read_text(encoding="utf-8").strip() if lf.exists() else ""
            note += f"\nThe last review left this of them unchecked — start there:\n{left}\n" if left else ""
        return fill((PROMPTS / "intent.md").read_text(encoding="utf-8"), {
            "slug": slug, "idslug": key[len("intent_"):], "scope_note": note, "key": key,
            "doc_convention": os.path.relpath(dc, REPO),
            "target_paths": "\n".join(f"   - `{p}`" for p in target_paths())})
    _, proj, axis = split_tag(unit)[0].split(":")
    if axis == "code":
        if not scope_files:
            raise SystemExit("axis 'code' needs a file scope (--scope-files) — it reviews changed files only")
        return fill((PROMPTS / "hygiene_code.md").read_text(encoding="utf-8"), {
            "project": proj, "key": key, "axes": ", ".join(f"{AXES[a]} (`{a}`)" for a in CODE_AXES),
            "files": "\n".join(f"   - `{f}`" for f in scope_files)})
    extra = HYGIENE_EXTRA.get((proj, axis)) or HYGIENE_EXTRA.get(("*", axis)) or ""
    if scope_files and (proj, axis) in HYGIENE_EXTRA:
        extra = ""            # "frontend 전체도 보라" 는 범위 한정과 충돌한다
    if scope_files and axis == "state":
        extra += "\n\nScoped run: you may trace usages anywhere to understand a field, but report only problems " \
                 "whose evidence is in the changed files listed above."
    if scope_files:
        read_steps = ("4. **Scope is limited to these changed files** — read neighbours only to understand them, and report "
                      "only issues located in these files:\n" + "\n".join(f"   - `{f}`" for f in scope_files) +
                      "\n5. Read each of them in full")
    elif axis == "state":
        read_steps = "4. Follow the State Coherence methodology below (trace state classes, not module by module)\n" \
                     f"5. Search under `{HYGIENE_PROJECTS[proj]}`"
    else:
        read_steps = f"4. Enumerate all packages under: `{HYGIENE_PROJECTS[proj]}`\n5. Read ALL source files module by module"
    return fill((PROMPTS / "hygiene.md").read_text(encoding="utf-8"), {
        "project": proj, "axis": axis, "axis_name": AXES[axis], "key": key, "extra": extra, "read_steps": read_steps})


def project_of(path):
    return next((pj for pj, src in HYGIENE_PROJECTS.items() if path.startswith(src.split("/", 1)[0] + "/")), None)


def cmd_prepare(args):
    units = expand_units(args.units)
    scope = None
    if args.scope_files:
        scope = [l.strip() for l in open(args.scope_files, encoding="utf-8") if l.strip()]
    pdir = WORK / "prompts"
    pdir.mkdir(parents=True, exist_ok=True)
    (WORK / "raw").mkdir(exist_ok=True)
    (WORK / "validations").mkdir(exist_ok=True)
    out = []
    skipped = []
    for u in units:
        key = unit_key(u)
        unit_scope = []
        if scope is not None and u.startswith("hygiene:"):
            pj = split_tag(u)[0].split(":")[1]
            unit_scope = [f for f in scope if project_of(f) == pj]
            if not unit_scope:
                skipped.append({"unit": u, "key": key, "skipped": "no changed files in this project"})
                continue
        for stale in (WORK / "raw" / f"{key}.md", WORK / f"{key}.md", WORK / "validations" / f"{key}.md",
                      WORK / "raw" / f"{key}.coverage.md", WORK / f"{key}.posted.md"):
            stale.unlink(missing_ok=True)
        (pdir / f"{key}.sha").write_text(head_sha() + "\n", encoding="utf-8")   # 리뷰가 읽는 commit — unit-comment 가 싣는다
        rp = pdir / f"{key}.review.md"
        vp = pdir / f"{key}.validate.md"
        rp.write_text(render_review(u, key, unit_scope), encoding="utf-8")
        vp.write_text(fill((PROMPTS / ("validate_file.md" if args.no_publish else "validate.md")).read_text(encoding="utf-8"),
                           {"unit": u, "key": key, "issue": str(args.issue)}), encoding="utf-8")
        out.append({"unit": u, "key": key,
                    "review_prompt": str(rp.relative_to(REPO)), "validate_prompt": str(vp.relative_to(REPO))})
    print(json.dumps(out + skipped, ensure_ascii=False, indent=1))


def cmd_open(args):
    if not args.units:
        raise SystemExit("open needs units (e.g. `all`, a spec name, `hygiene:quvi:sec`) — see `review.py units`")
    units = expand_units(args.units)
    if not units:
        raise SystemExit(f"no units from: {' '.join(args.units)}")
    ensure_labels()
    now = datetime.now(KST).strftime("%Y-%m-%d %H:%M KST")
    intents = [u for u in units if u.startswith("intent:")]
    hyg = [u for u in units if u.startswith("hygiene:")]
    body = [f"# Code review run — {now}", "",
            f"- **Units**: {len(units)} (intent {len(intents)}, hygiene {len(hyg)})",
            f"- **Started by**: `/quvi-review` (sub-agents per unit, as the issue author)", "",
            "단위가 끝날 때마다 아래에 코멘트가 하나씩 달린다 (검증을 통과한 finding 만). "
            "이어서 다루려면 대화에서 `/quvi-review` — 열린 실행 이슈를 찾아 잇고, finding 마다 묻지 않고 수정 PR 을 연다 (사람이 먼저 정해야 하는 것만 별도 이슈로). "
            "닫기 전에 `review.py close-check` 로 남은 것이 없는지 본다.", "",
            "<details><summary>Units</summary>", "", *[f"- `{u}`" for u in units], "", "</details>", ""]
    with tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as f:
        f.write("\n".join(body))
        path = f.name
    try:
        url = gh("issue", "create", "--title", f"Code review {now}: {len(units)} units",
                 "--label", LABEL_RUN, "--body-file", path)
    finally:
        os.unlink(path)
    print(issue_number_from_url(url))


def cmd_unit_comment(args):
    units = expand_units([args.unit])
    if len(units) != 1 or units[0] != args.unit:
        raise SystemExit(f"'{args.unit}' is not a single unit (e.g. intent:note, hygiene:quvi:sec)")
    if unit_key(args.unit) != args.key:
        raise SystemExit(f"key '{args.key}' does not match unit '{args.unit}' (expected '{unit_key(args.unit)}')")
    run = hashlib.sha1(os.urandom(16)).hexdigest()[:8]
    took = "" if args.seconds in ("-", "") else f", {args.seconds}s"
    pinned = WORK / "prompts" / f"{args.key}.sha"
    sha = pinned.read_text(encoding="utf-8").strip() if pinned.exists() else head_sha()

    def head(part, total):
        return f"<!-- code-review-unit: {args.key} state={args.state} run={run} part={part}/{total} sha={sha} -->"

    if args.state == "accepted":
        post_comment(args.issue, f"{head(1, 1)}\n## `{args.unit}` — **accepted without results**\n\n"
                                 f"_The person accepted that this unit has no results in this run._\n")
        print(f"comment posted: {args.unit} accepted")
        return
    if args.state != "done":
        post_comment(args.issue, f"{head(1, 1)}\n## `{args.unit}` — **{args.state}** (exit {args.rc}{took})\n\n"
                                 f"_No results — the review or its validation did not finish._\n")
        print(f"comment posted: {args.unit} {args.state}")
        return
    if not args.final or not os.path.exists(args.final):
        raise SystemExit(f"state=done needs the final file (missing: {args.final}) — post state=failed instead")

    text = open(args.final, encoding="utf-8").read()
    findings = parse_findings(text)
    tracked = tracked_findings() if findings else {}
    rows = summary_table(text)
    title = f"## `{args.unit}` — **done**" + (f" ({args.seconds}s)" if took else "")
    first = [title, ""] + (rows if rows else ["_No summary table_"]) + [""]
    if not findings:
        first.append("No confirmed findings.")
    else:
        already = sum(1 for f in findings if f["fp"] in tracked)
        first.append(f"{len(findings)} confirmed findings" + (f" ({already} already tracked)" if already else ""))

    blocks = []
    for f in findings:
        block = f["block"].rstrip()
        extra = f"- **Fingerprint**: `fp:{f['fp']}`"
        if f["fp"] in tracked:
            extra += f"\n- **Tracked in**: #{tracked[f['fp']]}"
        if block.endswith("---"):
            block = block[:-3].rstrip() + "\n" + extra + "\n---"
        else:
            block = block + "\n" + extra
        blocks.append(block)

    questions = ""
    q = re.search(r"^## Questions\s*$", text, re.MULTILINE)
    if q:
        qtext = text[q.end():].strip()
        nq = len(re.findall(r"^<!-- QUESTION:\d+ -->", qtext, re.MULTILINE))
        if nq:
            questions = f"<details><summary>{nq} open questions — spec 의도 확인 필요</summary>\n\n{qtext}\n\n</details>"

    # finding 경계에서 여러 코멘트로 나눈다 — 잘라서 잃지 않는다
    budget = COMMENT_LIMIT - 400
    parts, cur, size = [], [], len("\n".join(first))
    for b in blocks:
        if cur and size + len(b) + 2 > budget:
            parts.append(cur)
            cur, size = [], 0
        cur.append(b)
        size += len(b) + 2
    if cur or not parts:
        parts.append(cur)
    bodies = []
    for i, part in enumerate(parts):
        lines = list(first) if i == 0 else [f"## `{args.unit}` — findings (continued)", ""]
        if part:
            lines += ["<details><summary>findings</summary>", "", *[b + "\n" for b in part], "</details>"]
        bodies.append(lines)
    if questions:
        if len("\n".join(bodies[-1])) + len(questions) > budget:
            bodies.append([f"## `{args.unit}` — open questions", ""])
        bodies[-1] += ["", questions]
    for i, lines in enumerate(bodies):
        post_comment(args.issue, head(i + 1, len(bodies)) + "\n" + "\n".join(lines) + "\n")
    print(f"comment posted: {args.unit} done, {len(findings)} findings, {len(bodies)} comment(s)")


def cmd_run_done(args):
    body = f"<!-- code-review-run-done -->\n**Run complete**: {args.ok} units succeeded, {args.failed} failed.\n"
    post_comment(args.issue, body)
    print("run-done comment posted")


def planned_units(body):
    """실행 이슈 본문의 Units 목록 → {key: unit}. 코멘트가 아직 없는 단위를 찾는 기준이다."""
    m = re.search(r"<summary>Units</summary>(.*?)</details>", body or "", re.S)
    units = re.findall(r"^- `([^`]+)`", m.group(1), re.M) if m else []
    return {unit_key(u): u for u in units}


def unit_gaps(data, units):
    """(failed unit keys, 코멘트가 없는 unit 이름들)."""
    failed = sorted(k for k, st in units.items() if st not in ("done", "accepted"))
    missing = sorted(u for k, u in planned_units(data.get("body")).items() if k not in units)
    return failed, missing


def load_state(issue):
    """실행 이슈 코멘트 → (issue data, findings, unit states). 코멘트 순서가 곧 시간 순서다."""
    data = gh_json("issue", "view", str(issue), "--json", "number,title,state,body,comments")
    runs = {}      # unit key -> (run id, state, [findings])  — 가장 최근 run 만 남는다
    events = []    # (id, kind, payload, author, body, fp, createdAt)
    for i, c in enumerate(data.get("comments", [])):
        body = c.get("body", "") or ""
        author = (c.get("author") or {}).get("login", "")
        if re.search(r"<!-- code-review-unit: ", body):
            # 야간 이월 코멘트는 단위 표식 조각 여럿을 한 코멘트에 묶는다 — 표식마다 그 아래 조각이 그 단위의 본문이다
            for seg in re.split(r"(?m)^(?=<!-- code-review-unit: )", body):
                m = re.match(r"<!-- code-review-unit: (\S+) state=(\S+)((?: \S+)*) -->", seg)
                if not m:
                    continue
                key, state = m.group(1), m.group(2)
                attrs = dict(a.split("=", 1) for a in m.group(3).split() if "=" in a)
                run = attrs.get("run", f"legacy-{i}")
                if key not in runs or runs[key][0] != run:
                    runs[key] = (run, state, [])
                for f in parse_findings(seg):
                    f["unit_key"] = key
                    # 이월된 블록은 마지막으로 확인한 commit 을 블록에 지닌다 — 코멘트의 sha 는 옮긴 날의 main 이다
                    at = f["fields"].get("Reviewed at", "")
                    f["anchor"] = at if re.fullmatch(r"[0-9a-f]{7,40}", at) else (None if at else attrs.get("sha"))
                    f["posted_at"] = c.get("createdAt")
                    runs[key][2].append(f)
            continue
        for kind in ("claim", "release", "done", "skip", "spinoff", "yield", "recheck", "duplicate"):
            # 재확인은 일괄 코멘트 하나에 표식이 여럿일 수 있다 — 표식마다 그 아래 조각이 그 판정의 본문이다
            segs = re.split(r"(?m)^(?=<!-- code-review-recheck: )", body) if kind == "recheck" else [body]
            for seg in segs:
                m = re.search(rf"<!-- code-review-{kind}: (\S+)((?: \S+)*) -->", seg)
                if m:
                    attrs = m.group(2).split()
                    fp = next((a[3:] for a in attrs if a.startswith("fp=")), "")
                    payload = next((a for a in attrs if a.startswith("#") or a.startswith("nonce=")), "")
                    if kind == "recheck":
                        payload = dict(a.split("=", 1) for a in attrs if "=" in a)
                    events.append((m.group(1), kind, payload, author, seg, fp, c.get("createdAt")))

    findings, by_fp, by_id = [], {}, {}
    for key, (run, state, fs) in runs.items():
        for f in fs:
            if f["fp"] in by_fp:       # 옛 지문은 같은 자리의 다른 결함과 겹친다 — 제목까지 넣은 지문으로 갈아 준다. 이월될 때 블록에도 남는다
                own = fingerprint(f["cat"], f["path"], f["spec"], f["title"])
                if own not in by_fp:
                    f["fp"] = f["fields"]["Fingerprint"] = own
                else:                  # 제목까지 같은 사본
                    f["fp"] = f"{f['fp']}-{f['id']}"
            f["state"] = "tracked" if f["tracked"] else "open"
            f["by"], f["claim_nonce"], f["claimed_at"] = "", "", None
            f["legacy"] = run.startswith("legacy-")
            f["note"] = f"#{f['tracked']}" if f["tracked"] else ""
            by_fp[f["fp"]] = f
            by_id[f["id"]] = f
            findings.append(f)

    yielded = {payload for _, kind, payload, *_ in events if kind == "yield"}
    for fid, kind, payload, author, body, fp, at in events:
        # fp 없는 옛 이벤트는 옛 형식 run 의 finding 에만 id 로 붙는다 — 새 run 의 같은 번호는 다른 finding 일 수 있다
        f = by_fp.get(fp) if fp else by_id.get(fid)
        if not f or (not fp and not f.get("legacy")):
            continue
        if kind == "claim" and payload in yielded:
            continue          # 쓴 쪽이 경쟁에서 졌다고 물러난 claim
        text = body.split("\n", 1)[1].strip() if "\n" in body else ""
        if kind == "yield":
            continue
        if kind == "recheck":
            apply_recheck(f, payload, body, author)
        elif kind == "release":
            if f["state"] in ("claimed", "resolved"):
                f["state"], f["by"], f["claim_nonce"], f["claimed_at"] = "open", "", "", None
        elif kind == "claim":
            # 만료된 claim 은 그 뒤의 claim 이 넘겨받는다 — 앞의 것이 단 시각과 이 claim 이 단 시각으로 가른다
            if f["state"] == "open" or (f["state"] == "claimed" and claim_expired(f["claimed_at"], at)):
                f["state"], f["by"], f["claim_nonce"] = "claimed", author, payload.replace("nonce=", "")
                f["claimed_at"] = at
        elif kind == "done" and f["state"] != "tracked":
            f["state"], f["by"], f["note"] = "done", author, text
        elif kind == "skip" and f["state"] != "tracked":
            f["state"], f["by"], f["note"] = "skipped", author, text
        elif kind == "spinoff" and f["state"] != "tracked":
            f["state"], f["by"], f["note"] = "spun-off", author, payload
        elif kind == "duplicate" and f["state"] in ("open", "claimed"):
            f["state"], f["by"], f["note"] = "duplicate", author, text
    now = datetime.now(timezone.utc).isoformat()
    for f in findings:
        if f["state"] == "claimed" and claim_expired(f["claimed_at"], now):
            # open 으로 보이되 열쇠는 남긴다 — 아무도 다시 잡지 않은 동안은 원래 주인이 판정을 쓸 수 있다
            f["state"], f["by"], f["claim_lapsed"] = "open", "", True
    units = {k: v[1] for k, v in runs.items()}
    return data, findings, units


def claim_expired(claimed_at, at):
    """claimed_at 에 단 claim 이 at 시점에 CLAIM_TTL 을 넘겼는가. 시각을 모르면 만료로 보지 않는다."""
    if not claimed_at or not at:
        return False
    parse = lambda t: datetime.fromisoformat(t.replace("Z", "+00:00"))
    return parse(at) - parse(claimed_at) >= CLAIM_TTL


def apply_recheck(f, attrs, body, author):
    """재확인 이벤트 하나를 finding 에 얹는다 — 기준 commit 을 옮기고, changed 면 블록을 갈고, resolved 면 닫는다."""
    if attrs.get("sha"):
        f["anchor"] = attrs["sha"]
    verdict = attrs.get("verdict")
    if verdict == "changed":
        new = next(iter(parse_findings(body)), None)
        if new:
            for k in ("block", "sev", "title", "cat", "path", "spec", "raw", "fields", "lines"):
                f[k] = new[k]
    elif verdict == "resolved" and f["state"] in ("open", "claimed"):
        first = body.split("\n", 1)[1].strip().splitlines() if "\n" in body else []
        f["state"], f["by"], f["note"] = "resolved", author, first[0] if first else ""
    f["rechecked"] = verdict


def public(f):
    return {k: f.get(k, "") for k in ("id", "severity", "title", "path", "unit_key", "state", "by", "note", "fp")} | \
           {"severity": f["sev"]}


def cmd_list(args):
    _, findings, _units = load_state(args.issue)
    if args.json:
        print(json.dumps([public(f) for f in findings], ensure_ascii=False, indent=2))
        return
    for f in sorted(findings, key=lambda x: SEV_ORDER.get(x["sev"], 9)):
        who = f" ({f['by']})" if f["by"] else ""
        note = f" {f['note']}" if f["note"] and f["state"] in ("spun-off", "tracked") else ""
        print(f"{f['sev']:<8} {f['state']:<9}{who:<16} {f['id']:<36} {f['title'][:70]}{note}")


def cmd_status(args):
    data, findings, units = load_state(args.issue)
    counts = {}
    for f in findings:
        counts[f["state"]] = counts.get(f["state"], 0) + 1
    failed, missing = unit_gaps(data, units)
    print(json.dumps({"issue": data["number"], "title": data["title"], "issue_state": data["state"],
                      "units_reported": len(units), "units_failed": failed, "units_missing": missing,
                      "total": len(findings), **counts}, ensure_ascii=False))


def cmd_show(args):
    _, findings, _units = load_state(args.issue)
    for f in findings:
        if f["id"] == args.id:
            print(f["block"])
            return
    raise SystemExit(f"finding not found in issue #{args.issue}: {args.id}")


def event(issue, kind, f, text, extra=""):
    post_comment(issue, f"<!-- code-review-{kind}: {f['id']} fp={f['fp']}{(' ' + extra) if extra else ''} -->\n{text}\n")


def cmd_next(args):
    head = None if args.any else target_rev(args.at)
    stale = set()
    got = []
    for _ in range(max(1, args.count)):
        f = claim_one(args.issue, head, stale, args.unit)
        if not f:
            break
        got.append(f)
    if not got:
        _, findings, _units = load_state(args.issue)
        held = [f"{f['id']} ({f['by']})" for f in findings if f["state"] == "claimed"]
        msg = "no open findings left" + (f" under {', '.join(args.unit)}" if args.unit else "")
        if stale:
            msg = (f"{len(stale)} open findings point at code or spec that changed since they were reviewed — "
                   f"`recheck {args.issue} --prepare` and run the recheck agents first")
        if held:
            msg += (f"; {len(held)} claimed by others (a claim expires {int(CLAIM_TTL.total_seconds() // 3600)}h after it was "
                    f"made, or `release` returns one now): ") + ", ".join(held)
        print(json.dumps({"done": True, "stale": len(stale), "message": msg}, ensure_ascii=False))
        return
    print(json.dumps(got if args.count > 1 else got[0], ensure_ascii=False, indent=2))


def claim_one(issue, head=None, stale=None, units=None):
    # claim 은 "코멘트 달기 → 다시 읽어 내 claim 이 그 id 의 첫 claim 인지 확인" 으로 원자성을 만든다.
    # 둘이 동시에 잡으면 한쪽만 첫 claim 이고, 진 쪽은 yield 를 남기고 다음 후보로 간다.
    # head 가 있으면 그때까지 가리키는 곳이 그대로인 finding 만 낸다 — 낡았을 수 있는 것은 사람 앞에 두지 않는다.
    tried = set()
    stale = set() if stale is None else stale
    for _ in range(10):
        _, findings, _units = load_state(issue)
        # units 는 unit key 접두어다 — 태그·이월 접미사(_<tag>, .c<issue>)가 붙은 key 도 같은 단위로 잡힌다
        candidates = sorted((f for f in findings if f["state"] == "open" and f["id"] not in tried
                             and f["fp"] not in stale
                             and (not units or f["unit_key"].startswith(tuple(units)))),
                            key=lambda x: SEV_ORDER.get(x["sev"], 9))
        if head:
            fresh = None
            for c in candidates:
                if drift(c, head)["class"] == "current":
                    fresh = c
                    break
                stale.add(c["fp"])
            candidates = [fresh] if fresh else []
        if not candidates:
            return None
        f = candidates[0]
        tried.add(f["id"])
        nonce = hashlib.sha1(os.urandom(16)).hexdigest()[:8]
        event(issue, "claim", f, f"**Claimed** `{f['id']}` — {f['title']}", f"nonce={nonce}")
        mine = None
        for wait in (0, 1, 2, 4):     # 방금 쓴 코멘트가 읽기에 늦게 보일 수 있다
            if wait:
                time.sleep(wait)
            _, findings, _units = load_state(issue)
            mine = next((x for x in findings if x["fp"] == f["fp"]), None)
            if mine and mine["state"] != "open":
                break
        if mine and mine.get("claim_nonce") == nonce:
            out = public(mine)
            out["claim"] = nonce
            out["block"] = mine["block"]
            return out
        post_comment(issue, f"<!-- code-review-yield: {f['id']} nonce={nonce} -->\n"
                            f"_(claim race on `{f['id']}` — yielded to the earlier claim)_\n")
    raise SystemExit("could not claim a finding after 10 attempts")


def require_finding(issue, fid):
    _, findings, _units = load_state(issue)
    f = next((x for x in findings if x["id"] == fid), None)
    if not f:
        raise SystemExit(f"finding not found in issue #{issue}: {fid}")
    return f


def cmd_release(args):
    f = require_finding(args.issue, args.id)
    if f["state"] not in ("claimed", "resolved"):
        raise SystemExit(f"{args.id} is {f['state']}, not claimed or resolved — nothing to release")
    if args.claim and f["state"] == "claimed" and f.get("claim_nonce") != args.claim:
        raise SystemExit(f"{args.id} is held by another claim ({f['by']}) — nothing changed")
    event(args.issue, "release", f, f"**Released** `{args.id}` ("
          + ("보류 — 다시 open" if f["state"] == "claimed" else "재확인의 resolved 를 되돌림 — 다시 open") + ")")
    print(f"released: {args.id}")


def require_actionable(issue, fid, claim):
    f = require_finding(issue, fid)
    require_own_claim(f, claim)
    return f


def require_own_claim(f, claim):
    """판정은 잡은 대화만 쓴다 — 여럿이 같은 실행 이슈를 다뤄도 한 finding 에 두 판정이 붙지 않게."""
    if f["state"] not in ("open", "claimed"):
        raise SystemExit(f"{f['id']} is already {f['state']} {f['note']}".rstrip() + " — nothing changed")
    if f["state"] == "open" and not f.get("claim_lapsed"):
        raise SystemExit(f"{f['id']} is not claimed — take it with `next` first; nothing changed")
    if f.get("claim_nonce") != claim:
        raise SystemExit(f"{f['id']} is held by another claim ({f['by']}) — nothing changed")


def cmd_done(args):
    f = require_actionable(args.issue, args.id, args.claim)
    event(args.issue, "done", f, f"**Fixed** `{args.id}`: {args.note}")
    print(f"done: {args.id}")


def cmd_skip(args):
    f = require_actionable(args.issue, args.id, args.claim)
    event(args.issue, "skip", f, f"**Skipped** `{args.id}` (오탐·안 함): {args.reason}")
    print(f"skipped: {args.id}")


def cmd_spinoff(args):
    data, findings, _units = load_state(args.issue)
    f = next((x for x in findings if x["id"] == args.id), None)
    if not f:
        raise SystemExit(f"finding not found in issue #{args.issue}: {args.id}")
    require_own_claim(f, args.claim)
    ensure_labels()
    if not f.get("anchor"):       # 옛 코멘트 — spin-off 시각이 아니라 리뷰 시각을 기준으로 남긴다
        f["anchor"] = resolve_anchor(f)
    title = args.title or f"[{f['sev'].capitalize()}] {f['title']}"[:200]
    body = [f"From code review run #{args.issue} (`{f['unit_key']}`), finding `{f['id']}`.", "",
            f["block"], "", f"<!-- fp:{f['fp']} -->",
            *([f"<!-- sha:{f['anchor']} -->"] if f.get("anchor") else []), f"Fingerprint `fp:{f['fp']}` — 다음 실행에서 같은 finding 은 이 이슈로 연결된다."]
    with tempfile.NamedTemporaryFile("w", suffix=".md", delete=False, encoding="utf-8") as fh:
        fh.write("\n".join(body) + "\n")
        path = fh.name
    try:
        url = gh("issue", "create", "--title", title, "--label", LABEL_FINDING, "--body-file", path)
    finally:
        os.unlink(path)
    n = issue_number_from_url(url)
    event(args.issue, "spinoff", f, f"**Spun off** `{f['id']}` → #{n}", f"#{n}")
    print(url.strip())


def cmd_close_check(args):
    data, findings, units = load_state(args.issue)
    left = [f for f in findings if f["state"] in ("open", "claimed")]
    failed, missing = unit_gaps(data, units)
    for f in left:
        print(f"{f['state']:<8} {f['sev']:<8} {f['id']:<36} {f['title'][:70]}")
    for k in failed:
        print(f"unit     failed   {k:<36} (re-run it, or `unit-comment <issue> {k} <unit> accepted - 0`)")
    for u in missing:
        print(f"unit     missing  {u:<36} (never reported — re-run it with prepare and a review agent)")
    if left or failed or missing:
        print(f"{len(left)} unresolved findings, {len(failed)} failed units, {len(missing)} missing units", file=sys.stderr)
        raise SystemExit(1)
    print("nothing unresolved")


def cmd_runs(args):
    """열린 실행 이슈마다 남은 일. unfinished 가 하나라도 있으면 새로 돌리지 않고 그것을 잇는다."""
    out = []
    for it in gh_json("issue", "list", "--label", LABEL_RUN, "--state", "open", "--json", "number", "--limit", "5000") or []:
        data, findings, units = load_state(it["number"])
        failed, missing = unit_gaps(data, units)
        counts = {}
        for f in findings:
            counts[f["state"]] = counts.get(f["state"], 0) + 1
        open_n, claimed_n = counts.get("open", 0), counts.get("claimed", 0)
        out.append({"issue": data["number"], "title": data["title"],
                    "unfinished": bool(open_n or claimed_n or failed or missing),
                    "open": open_n, "claimed": claimed_n,
                    "claimed_by": sorted({f["by"] for f in findings if f["state"] == "claimed"}),
                    "units_failed": failed, "units_missing": missing})
    print(json.dumps(out, ensure_ascii=False, indent=2))


# ---------------------------------------------------------------- recheck

def spinoff_subject(it):
    """열린 spin-off 이슈 하나 → 재확인할 finding (본문 블록 + 그 이슈 코멘트의 재확인 이벤트). 블록이 없으면 None."""
    f = next(iter(parse_findings(it.get("body") or "")), None)
    if not f:
        return None
    m = re.search(r"<!-- sha:([0-9a-f]{7,40}) -->", it.get("body") or "")
    u = re.search(r"From code review run #\d+ \(`([^`]+)`\)", it.get("body") or "")
    f.update({"issue": it["number"], "anchor": m.group(1) if m else None, "posted_at": it.get("createdAt"),
              "unit_key": u.group(1) if u else "spinoff", "state": "open", "by": "", "note": ""})
    if any(l.get("name") == LABEL_RESOLVED for l in it.get("labels") or []):
        f["state"] = "resolved"
    for c in it.get("comments") or []:
        body = c.get("body", "") or ""
        m = re.search(r"<!-- code-review-recheck: (\S+)((?: \S+)*) -->", body)
        if m and m.group(1) == f["id"]:
            attrs = dict(a.split("=", 1) for a in m.group(2).split() if "=" in a)
            apply_recheck(f, attrs, body, (c.get("author") or {}).get("login", ""))
    return f


def load_spinoffs():
    items = gh_json("issue", "list", "--label", LABEL_FINDING, "--state", "open", "--limit", "5000",
                    "--json", "number,body,createdAt,labels,comments") or []
    return [f for f in (spinoff_subject(it) for it in items) if f]


RECHECK_BATCH = 8


def cmd_recheck(args):
    head = target_rev(args.at)
    if args.spinoffs:
        live = [f for f in load_spinoffs() if f["state"] == "open"]
    else:
        if not args.issue:
            raise SystemExit("recheck needs a run issue number, or --spinoffs")
        _, findings, _units = load_state(args.issue)
        live = [f for f in findings if f["state"] in ("open", "claimed")]
        for f in live:
            f["issue"] = int(args.issue)
    rows = []
    for f in live:
        d = drift(f, head)
        f["drift"] = d
        rows.append({"issue": f["issue"], "id": f["id"], "unit_key": f["unit_key"], "severity": f["sev"],
                     "state": f["state"], **{k: v for k, v in d.items() if k != "head"}})
    counts = {}
    for r in rows:
        counts[r["class"]] = counts.get(r["class"], 0) + 1
    out = {"head": head, "checked": len(rows), "counts": counts,
           "recheck": [r for r in rows if r["class"] != "current"]}
    if args.prepare:
        out["prompts"] = write_recheck_prompts([f for f in live if f["drift"]["class"] != "current"], head)
    if args.json or args.prepare:
        print(json.dumps(out, ensure_ascii=False, indent=1))
        return
    print(f"head {head[:10]} — {len(rows)} findings: " + ", ".join(f"{k} {v}" for k, v in sorted(counts.items())))
    for r in out["recheck"]:
        print(f"{r['class']:<14} #{r['issue']:<5} {r['id']:<36} {', '.join(r.get('changed') or []) or r.get('why', '')}")


def write_recheck_prompts(stale, head, file_mode=False, by_unit=True):
    """by_unit=False: 단위를 가리지 않고 이슈별로 RECHECK_BATCH 씩 묶는다 — 야간은 수천 건이라 단위별로 묶으면 프롬프트가 잘게 쪼개진다."""
    pdir = WORK / "prompts"
    pdir.mkdir(parents=True, exist_ok=True)
    groups = {}
    for f in stale:
        groups.setdefault((f["issue"], f["unit_key"] if by_unit else "nightly"), []).append(f)
    tmpl = (PROMPTS / ("recheck_file.md" if file_mode else "recheck.md")).read_text(encoding="utf-8")
    out = []
    for (issue, key), fs in sorted(groups.items()):
        for n in range(0, len(fs), RECHECK_BATCH):
            batch = fs[n:n + RECHECK_BATCH]
            sections = []
            for f in batch:
                d = f["drift"]
                log = commits_between(d["anchor"], head, d["paths"]) if d.get("anchor") and d["paths"] else []
                sections.append("\n".join([
                    f"### `{f['id']}` (issue #{issue})", "",
                    f"- Reviewed at: `{d.get('anchor') or 'unknown'}`",
                    f"- Drift: `{d['class']}`" + (f" — {d['why']}" if d.get("why") else ""),
                    f"- Changed since: {', '.join(f'`{p}`' for p in d.get('changed') or []) or '-'}",
                    f"- Quote lines no longer found: {d.get('missing', 0)}",
                    "- Commits on those paths since:", *([f"  - {l}" for l in log] or ["  - (none listed)"]),
                    f"- Diff: `git diff {d.get('anchor') or '<unknown>'} {head} -- {' '.join(d['paths'])}`",
                    *([] if file_mode else [f"- Record: `python3 .claude/skills/quvi-review/review.py recheck-record {issue} {f['id']} "
                                            f"<valid|resolved|changed> --at {head} --note \"<one line>\"` (changed: add `--block <file>`)"]),
                    "", "<finding>", f["block"].rstrip(), "</finding>"]))
            name = f"{key}.recheck.{issue}.{n // RECHECK_BATCH + 1}.md"
            (pdir / name).write_text(fill(tmpl, {"head": head, "findings": "\n\n".join(sections), "name": name[:-3]}),
                                     encoding="utf-8")
            out.append({"issue": issue, "unit_key": key, "ids": [f["id"] for f in batch],
                        "prompt": str((pdir / name).relative_to(REPO))})
    return out


def cmd_recheck_record(args):
    it = gh_json("issue", "view", str(args.issue), "--json", "number,body,createdAt,labels,comments,state")
    spin = any(l.get("name") == LABEL_FINDING for l in it.get("labels") or [])
    if spin:
        f = spinoff_subject(it)
        if not f or f["id"] != args.id:
            raise SystemExit(f"#{args.issue} is a spin-off issue but its finding is not {args.id}")
        if it.get("state") != "OPEN":
            raise SystemExit(f"#{args.issue} is closed — nothing to recheck")
    else:
        f = require_finding(args.issue, args.id)
        if f["state"] not in ("open", "claimed"):
            raise SystemExit(f"{args.id} is {f['state']} — only open or claimed findings are rechecked")
    head = target_rev(args.at)
    note = args.note.strip().splitlines()[0] if args.note.strip() else ""
    if args.verdict == "resolved" and not note:
        raise SystemExit("resolved needs --note naming what made it untrue (commit, or what the code does now)")
    block = ""
    if args.verdict == "changed":
        if not args.block or not os.path.exists(args.block):
            raise SystemExit("changed needs --block <file> holding the rewritten finding block")
        block = open(args.block, encoding="utf-8").read().strip()
        new = parse_findings(block)
        if len(new) != 1 or new[0]["id"] != args.id:
            raise SystemExit(f"--block must hold exactly one finding block whose ID is {args.id}")
    body = (f"<!-- code-review-recheck: {args.id} fp={f['fp']} verdict={args.verdict} sha={head} -->\n"
            f"**Rechecked** `{args.id}` at `{head[:10]}` — **{args.verdict}**" + (f": {note}" if note else "") + "\n")
    if block:
        body += "\n<details><summary>finding as it stands now</summary>\n\n" + block + "\n\n</details>\n"
    post_comment(args.issue, body)
    if spin:
        ensure_labels()
        flag = "--add-label" if args.verdict == "resolved" else "--remove-label"
        gh("issue", "edit", str(args.issue), flag, LABEL_RESOLVED, check=args.verdict == "resolved")
    print(f"rechecked: {args.id} {args.verdict} at {head[:10]}")


def cmd_recheck_record_batch(args):
    """판정 여러 건을 코멘트 하나로 남긴다. 파일은 [{"id","verdict","note","block"?}] JSON — 재확인 agent 가 아니라 오케스트레이터가 부른다."""
    rows = json.load(open(args.file, encoding="utf-8"))
    head = target_rev(args.at)
    _, findings, _units = load_state(args.issue)
    by_id = {f["id"]: f for f in findings}
    parts, skipped = [], []
    for r in rows:
        f = by_id.get(r["id"])
        note = (r.get("note") or "").strip().splitlines()[0] if (r.get("note") or "").strip() else ""
        if not f or f["state"] not in ("open", "claimed"):
            skipped.append(f"{r['id']}: not open")
            continue
        if r["verdict"] == "resolved" and not note:
            skipped.append(f"{r['id']}: resolved needs a note")
            continue
        part = (f"<!-- code-review-recheck: {r['id']} fp={f['fp']} verdict={r['verdict']} sha={head} -->\n"
                f"**Rechecked** `{r['id']}` at `{head[:10]}` — **{r['verdict']}**" + (f": {note}" if note else "") + "\n")
        if r["verdict"] == "changed":
            new = parse_findings(r.get("block", ""))
            if len(new) != 1 or new[0]["id"] != r["id"]:
                skipped.append(f"{r['id']}: changed needs one block with the same ID")
                continue
            part += "\n<details><summary>finding as it stands now</summary>\n\n" + r["block"].strip() + "\n\n</details>\n"
        parts.append(part)
    if not parts:
        print(json.dumps({"recorded": 0, "skipped": skipped}, ensure_ascii=False))
        return
    budget, chunk, size = COMMENT_LIMIT - 500, [], 0
    for part in parts + [None]:
        if part is None or (chunk and size + len(part) > budget):
            post_comment(args.issue, f"## Recheck — {len(chunk)} verdicts at `{head[:10]}`\n\n" + "\n".join(chunk))
            chunk, size = [], 0
        if part:
            chunk.append(part)
            size += len(part)
    print(json.dumps({"recorded": len(parts), "skipped": skipped}, ensure_ascii=False))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("units"); p.add_argument("units", nargs="*"); p.add_argument("--json", action="store_true"); p.set_defaults(fn=cmd_units)
    p = sub.add_parser("preflight"); p.set_defaults(fn=cmd_preflight)
    p = sub.add_parser("open"); p.add_argument("units", nargs="*"); p.set_defaults(fn=cmd_open)
    p = sub.add_parser("prepare"); p.add_argument("issue"); p.add_argument("units", nargs="*")
    p.add_argument("--scope-files", help="file with one changed path per line — hygiene units review only these")
    p.add_argument("--no-publish", action="store_true", help="validate prompt stops at the final file (nightly: the orchestrator posts)"); p.set_defaults(fn=cmd_prepare)
    p = sub.add_parser("unit-comment")
    for a in ("issue", "key", "unit"):
        p.add_argument(a)
    p.add_argument("state", choices=["done", "failed", "accepted"])
    for a in ("seconds", "rc"):
        p.add_argument(a)
    p.add_argument("final", nargs="?"); p.set_defaults(fn=cmd_unit_comment)
    p = sub.add_parser("run-done"); p.add_argument("issue"); p.add_argument("--ok", default="?"); p.add_argument("--failed", default="?"); p.set_defaults(fn=cmd_run_done)
    p = sub.add_parser("list"); p.add_argument("issue"); p.add_argument("--json", action="store_true"); p.set_defaults(fn=cmd_list)
    p = sub.add_parser("status"); p.add_argument("issue"); p.set_defaults(fn=cmd_status)
    p = sub.add_parser("show"); p.add_argument("issue"); p.add_argument("id"); p.set_defaults(fn=cmd_show)
    p = sub.add_parser("next"); p.add_argument("issue"); p.add_argument("--count", type=int, default=1)
    p.add_argument("--at", help="judge drift against this commit instead of origin/main")
    p.add_argument("--any", action="store_true", help="also serve findings whose code changed since review")
    p.add_argument("--unit", action="append", help="serve only findings whose unit key starts with this (repeatable), e.g. web_quvi_ui")
    p.set_defaults(fn=cmd_next)
    claim_help = "the `claim` that `next` printed for this finding"
    p = sub.add_parser("release"); p.add_argument("issue"); p.add_argument("id"); p.add_argument("--claim", help=claim_help); p.set_defaults(fn=cmd_release)
    p = sub.add_parser("done"); p.add_argument("issue"); p.add_argument("id"); p.add_argument("note"); p.add_argument("--claim", required=True, help=claim_help); p.set_defaults(fn=cmd_done)
    p = sub.add_parser("skip"); p.add_argument("issue"); p.add_argument("id"); p.add_argument("reason"); p.add_argument("--claim", required=True, help=claim_help); p.set_defaults(fn=cmd_skip)
    p = sub.add_parser("spinoff"); p.add_argument("issue"); p.add_argument("id"); p.add_argument("--claim", required=True, help=claim_help); p.add_argument("--title"); p.set_defaults(fn=cmd_spinoff)
    p = sub.add_parser("runs"); p.set_defaults(fn=cmd_runs)
    p = sub.add_parser("close-check"); p.add_argument("issue"); p.set_defaults(fn=cmd_close_check)
    p = sub.add_parser("recheck"); p.add_argument("issue", nargs="?"); p.add_argument("--spinoffs", action="store_true")
    p.add_argument("--at"); p.add_argument("--prepare", action="store_true"); p.add_argument("--json", action="store_true"); p.set_defaults(fn=cmd_recheck)
    p = sub.add_parser("recheck-record-batch"); p.add_argument("issue"); p.add_argument("file"); p.add_argument("--at"); p.set_defaults(fn=cmd_recheck_record_batch)
    p = sub.add_parser("flush-outbox"); p.set_defaults(fn=cmd_flush_outbox)
    p = sub.add_parser("recheck-record"); p.add_argument("issue"); p.add_argument("id")
    p.add_argument("verdict", choices=["valid", "resolved", "changed"]); p.add_argument("--at", required=True)
    p.add_argument("--note", default=""); p.add_argument("--block"); p.set_defaults(fn=cmd_recheck_record)
    args = ap.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
