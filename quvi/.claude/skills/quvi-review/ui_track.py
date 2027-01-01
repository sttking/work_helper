#!/usr/bin/env python3
"""UI/UX 트랙 — 공유 테스트 서버(web_quvi)의 화면을 실제 창 크기로 찍고 재서, 화면 묶음마다 리뷰 agent 가 사람이 겪는 불편을 판정한다.

규칙을 세는 측정(axe 등)으로는 사람이 느끼는 불편 — 눌린 목록, 긴 내용에 부푼 행, 폰에서 무너지는 화면, 상태를 오해하게 하는 빈 화면 —
이 잡히지 않았다. 그래서 측정은 근거로만 쓰고 판정은 스크린샷을 보는 agent 가 한다. 데이터가 빈 목록은 agent 가 브라우저 안에서만
행을 채워 잰다. 모든 브라우저는 읽기 전용이다(GET 이 아닌 요청은 네트워크에서 끊는다) — 사람도 쓰는 서버이기 때문이다.

로그인은 이미 되어 있다. 대화의 `quvi_ui_session` 도구가 앱 서버에서 받아 온 쿠키를 파일(mode 0600, 저장소 밖)로 받아 모든 브라우저
컨텍스트에 심는다. 이 샌드박스는 로그인 문도 그 열쇠도 갖지 않는다. 이동이 /login 에 닿으면 세션이 거절됐거나 끝난 것이라
화면을 찍지 않고 멈춘다.

    ui_track.py routes                                                      페이지 라우트 목록 (컨트롤러에서)
    ui_track.py capture --ui-url URL --ui-cookies FILE [--ui-user ID] [--out DIR]    찍고 재기만 (쓰기 없음)
    ui_track.py node <script.cjs> --ui-url URL --ui-cookies FILE [--ui-user ID]       agent 의 점검 스크립트를 쿠키·도구 경로를 붙여 돌린다
    ui_track.py setup                                                       이미지에 도구가 없을 때 <NIGHTLY_ROOT>/ui 에 깐다 (root 없이, 한 번)
    과제 방식(--ui-link): 대화 안에서만 돈다. 그날 바뀐 화면과 늘 보는 과제를 agent 가 ui-browser 로 사람처럼 수행하고(실행자), 따로 둔
    관찰자가 그 실행의 콘솔·네트워크·DOM 기록과 대조한다. 계정은 agent 가 quvi_ui_accounts 의 용도를 보고 고른다. 쓰기도 한다 —
    쿠키·스크린샷 파일은 이 저장소에 오지 않는다. 결과는 같은 findings 형식이라 뒤 단계(finding 블록·수정 PR)는 그대로다.
    quring(--ui-screens): 같은 과제 방식을 quring 의 screens 서버로, 읽기 전용 계정 하나로 돈다. 그 서버는 기록을 남기지 않아 관찰자가 없다.
    야간 실행(nightly.py)은 --ui-url·--ui-user·--ui-cookies 가 있을 때 prepare → (agent) → collect 를 validate 와 dedup 사이에서 돈다.
    --ui-user 는 보고서와 계정별 기록에 쓰는 이름표일 뿐이다 — 계정은 쿠키가 정한다.

지적은 둘로 갈린다 — 고친 결과가 하나로 정해지는 버그는 실행 이슈의 finding 블록이 되어 야간 수정 PR 로 가고, 답이 여럿인 의도는
agent 가 그린 mock 두 장(current.html·proposed.html)만 담은 PR 이 되어 UI 제안 판정자의 판정으로 간다. 화면마다 판정을 기다리는
mock 은 하나뿐이다. 스크린샷이 든 HTML 은 실행 폴더에만 두고(GitHub 에 올리지 않는다), GitHub 에는 화면 데이터를 뺀 글과 가짜
데이터로 그린 mock 만 간다.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

import moved

SKILL_DIR = Path(__file__).resolve().parent
ORIGIN = SKILL_DIR.parents[2]
NIGHTLY_ROOT = Path(os.environ.get("NIGHTLY_ROOT", ORIGIN.parent / "nightly"))
UI_HOME = NIGHTLY_ROOT / "ui"
IMAGE_PROBE = Path("/opt/ui-probe")              # 샌드박스 이미지가 구워 둔 playwright 와 고정된 Chromium — 있으면 setup 없이 그것을 쓴다
IMAGE_BROWSERS = Path("/opt/ms-playwright")
# 브라우저 바를 뺀 창 안쪽 크기 — 1366×768·1440×900 노트북, 1920×1080 모니터, 폰. 화면 크기를 그대로 쓰면 세로가 150px 남는다
VIEWPORTS = [{"name": "laptop1366", "w": 1366, "h": 643}, {"name": "laptop1440", "w": 1440, "h": 795},
             {"name": "wide1920", "w": 1920, "h": 960}, {"name": "phone", "w": 390, "h": 664, "mobile": True}]
VP_LABEL = {v["name"]: f"{v['w']}×{v['h']}" for v in VIEWPORTS}
SKIP_ROUTE = re.compile(r"fragments|export|upload|classify|all-eval-case-ids|case-index|connection-check|/logout|oauth")
SKIP_EXACT = {"/ui-probe-entry", "/setup", "/link-entry", "/notification-response", "/signup", "/login"}  # 진입·설치·로그아웃 전용 화면
SESSION_REFUSED = "session refused or expired (a page landed on /login)"
GROUPS = 5
SEV = {"high": "높음", "medium": "중간", "low": "낮음"}
UX_DIR = "docs/code_review/ux"                   # worktree 안 (gitignored) — agent 가 읽고 쓰는 자리
MOCK_MAX_BYTES = 1_000_000
# mock 은 파일 하나만 꺼내 그려야 한다 — 밖의 것을 부르는 자리(src·<link href>·url()·@import)의 값은 data: 와 #앵커만 된다.
# <a href> 는 그리는 데 쓰이지 않으니 보지 않는다
EXTERNAL_REF = re.compile(r"""\bsrc\s*=\s*["']?([^"'\s>]*)|<link\b[^>]*?\bhref\s*=\s*["']?([^"'\s>]*)"""
                          r"""|url\(\s*["']?([^"')\s]*)|@import\s+(?:url\(\s*)?["']?([^"');\s]*)""", re.I)
FILE_PATH = re.compile(r"[\w./-]+\.(?:html|css|js|java)(?::\d+(?:-\d+)?)?")


def routes(repo):
    """@Controller(뷰를 돌려주는)의 인자 없는 GET 페이지 경로. @RestController·JSON 엔드포인트는 뺀다."""
    out = set()
    if not (repo / "web_quvi/src/main/java").is_dir():
        raise SystemExit("화면 라우트를 읽을 web_quvi 가 이 저장소에 없다 — 화면은 과제 방식(--ui-screens·--ui-link)으로 본다")
    for f in (repo / "web_quvi/src/main/java").rglob("*.java"):
        t = f.read_text(encoding="utf-8", errors="ignore")
        if not re.search(r"^@Controller\b", t, re.M):
            continue
        base = re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"', t)
        prefix = base.group(1) if base else ""
        for m in re.finditer(r'@GetMapping(?:\(\s*(?:value\s*=\s*)?"([^"]*)"[^)]*\))?\s*(?:@\w+(?:\([^)]*\))?\s*)*public\s+(\w+)', t):
            path, ret = m.group(1) or "", m.group(2)
            if ret not in ("String", "ModelAndView") or "{" in prefix + path:
                continue
            full = (prefix + path) or "/"
            if not SKIP_ROUTE.search(full) and full not in SKIP_EXACT:
                out.add(full)
    return sorted(out)


def cookies_file(path, base):
    """쿠키 파일 점검 — 읽히고, 쿠키가 있고, 하나라도 이 주소의 것이어야 한다. 값은 보지도 내보이지도 않는다. 쓸 수 없으면 SystemExit."""
    from urllib.parse import urlparse
    host = urlparse(base).hostname or ""
    try:
        rows = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise SystemExit(f"쿠키 파일을 읽지 못했다 ({path}): {type(e).__name__}")
    if isinstance(rows, dict):
        rows = rows.get("cookies")
    if not isinstance(rows, list) or not rows or not all(isinstance(c, dict) and c.get("name") and c.get("value") for c in rows):
        raise SystemExit(f"쿠키 파일에 쿠키(name·value)가 없다 ({path}) — quvi_ui_session 의 cookies 를 그대로 쓴다")
    doms = {str(c["domain"]).lstrip(".").lower() for c in rows if c.get("domain")}
    if doms and not any(host == d or host.endswith("." + d) for d in doms):
        raise SystemExit(f"쿠키는 {', '.join(sorted(doms))} 것인데 --ui-url 은 {host} 이다")
    return str(Path(path).resolve())


def node_env(base=None, user=None, cookies=None):
    image = (IMAGE_PROBE / "node_modules").is_dir()
    env = dict(os.environ, NODE_PATH=str((IMAGE_PROBE if image else UI_HOME) / "node_modules"))
    if image and IMAGE_BROWSERS.is_dir():
        env.setdefault("PLAYWRIGHT_BROWSERS_PATH", str(IMAGE_BROWSERS))   # 이미지는 이 경로를 내보내지 않는다 — 쓰는 쪽이 정한다
    libs = os.environ.get("UI_LIBS", str(UI_HOME / "libenv/lib"))       # root 없이 쓰는 브라우저 의존 라이브러리 (micromamba)
    if Path(libs).is_dir():
        env.setdefault("FONTCONFIG_FILE", str(Path(libs).parent / "etc/fonts/fonts.conf"))
        env.setdefault("DBUS_SESSION_BUS_ADDRESS", "disabled:")
        env["LD_LIBRARY_PATH"] = libs + (":" + env["LD_LIBRARY_PATH"] if env.get("LD_LIBRARY_PATH") else "")
    if base:
        env["UI_BASE"] = base.rstrip("/")
    if user:
        env["UI_USER"] = user
    if cookies:
        env["UI_COOKIES"] = cookies             # 쿠키 값은 config 에 옮기지 않는다 — 파일 경로만 환경변수로
    return env


def _ready(base):
    """web_quvi 의 /health/ready (로그인 없이 열리는 문) 는 quvi 의 준비를 묻는다 — 200 이 아니면 화면이 모두 오류 화면이 된다."""
    import urllib.request
    try:
        with urllib.request.urlopen(base.rstrip("/") + "/health/ready", timeout=10) as r:
            return r.status == 200
    except Exception:
        return False


def capture(base, cookies, out_dir, route_list, log=print):
    """(화면, 뷰포트, 탭)마다 스크린샷과 측정값 — out_dir/shots, out_dir/capture.json. 세션이 거절됐거나 끝났으면 SystemExit."""
    cookies = cookies_file(cookies, base)
    out_dir.mkdir(parents=True, exist_ok=True)
    if not _ready(base):
        raise SystemExit("테스트 서버의 quvi 가 준비되지 않았다 (/health/ready ≠ 200) — 재지 않는다")
    cfg = {"base": base.rstrip("/"), "routes": route_list, "out": str(out_dir), "tabs": True, "details": True,
           "viewports": VIEWPORTS}
    cf = out_dir / "config.json"
    cf.write_text(json.dumps(cfg))
    log(f"UI capture {len(route_list)} routes × {len(VIEWPORTS)} viewports (tabs, one detail page each)")
    r = subprocess.run(["node", str(SKILL_DIR / "ui_capture.cjs"), str(cf)], capture_output=True, text=True,
                       env=node_env(base, None, cookies), timeout=2400)
    if (out_dir / "session-refused.json").exists():
        raise SystemExit(SESSION_REFUSED)
    cap = out_dir / "capture.json"
    if r.returncode != 0 or not cap.exists():
        raise SystemExit(f"ui capture failed (도구가 없으면 ui_track.py setup): {(r.stderr or r.stdout)[-400:]}")
    lost = out_dir / "ready-lost.json"
    if lost.exists():
        raise SystemExit(f"테스트 서버의 quvi 가 측정 중에 응답을 멈췄다 ({json.loads(lost.read_text())['before']} 앞) — 그 뒤 화면은 "
                         "오류 화면이라 이번 측정은 쓰지 않는다")
    return json.loads(cap.read_text(encoding="utf-8"))


def groups(route_list, n=GROUPS):
    """사용자 화면(admin 밖) 한 묶음 + admin 화면을 경로 순서대로 n-1 묶음. 같은 접두어는 이웃에 놓인다."""
    user = [r for r in route_list if not r.startswith("/admin")]
    admin = [r for r in route_list if r.startswith("/admin")]
    k = max(1, n - (1 if user else 0))
    size = -(-len(admin) // k) if admin else 0
    out = [user] if user else []
    out += [admin[i:i + size] for i in range(0, len(admin), size)] if size else []
    return {chr(ord("A") + i): g for i, g in enumerate(out) if g}


def _in_group(route, rs):
    return route in rs or any((route or "").startswith(r.rstrip("/") + "/") for r in rs if r != "/")


def _known_for(known, rs):
    rows = [f for f in known if _in_group(f.get("route"), rs)]
    if not rows:
        return rows, "_(없음 — 이 화면들에 지난밤 열린 지적이 없다)_"
    return rows, "\n".join(f"- `{f['id']}` [{f.get('severity')}] `{f.get('route')}` {f.get('viewport')} · {f.get('state', '')}\n"
                           f"  - title: {f.get('title')}\n  - felt: {f.get('felt', '')}" for f in rows)


def _mock_lines(pending, rejected, rs):
    p = [f"- `{r}` — #{n}" for r, n in sorted(pending.items()) if _in_group(r, rs)]
    j = [f"- `{x['route']}` — {x['title']}" for x in rejected if _in_group(x.get("route"), rs)]
    return "\n".join(p) or "_(없음)_", "\n".join(j[-100:]) or "_(없음)_"


def prepare(wt, base, user, cookies, known, log=print, pending=None, rejected=()):
    """찍고 재고, 묶음마다 리뷰 프롬프트를 쓴다. (jobs, meta) — meta 는 collect 가 쓴다.
    user 는 이름표(보고서·meta)일 뿐 계정은 cookies 가 정한다. pending: 판정을 기다리는 mock 이 있는 화면 {route: PR 번호} — 그 화면에는 의도를 내지 않는다. rejected: 기각된 의도 [{route, title}]."""
    pending = pending or {}
    if not base or not user or not cookies:
        raise SystemExit("테스트 서버 주소(--ui-url)·계정(--ui-user)·쿠키 파일(--ui-cookies)이 필요하다 — 로그인 없이 재면 모든 화면이 로그인 화면이다")
    ux = wt / UX_DIR
    if ux.exists():
        subprocess.run(["rm", "-rf", str(ux)], check=True)
    (ux / "findings").mkdir(parents=True)
    (ux / "shots" / "extra").mkdir(parents=True)
    (ux / "mocks").mkdir()
    rl = routes(wt)
    capture(base, cookies, ux, rl, log)
    tmpl = (SKILL_DIR / "prompts" / "ui_review.md").read_text(encoding="utf-8")
    pdir = wt / "docs/code_review/prompts"
    pdir.mkdir(parents=True, exist_ok=True)
    jobs, meta = [], {"groups": {}, "routes": len(rl), "known": known, "pending": pending, "base": base.rstrip("/"), "user": user}
    for g, rs in groups(rl).items():
        rows, ktext = _known_for(known, rs)
        ptext, jtext = _mock_lines(pending, rejected, rs)
        out = f"{UX_DIR}/findings/{g}.json"
        text = (tmpl.replace("{{group}}", g).replace("{{routes}}", ", ".join(f"`{r}`" for r in rs))
                .replace("{{dir}}", str(ux)).replace("{{skill}}", str(SKILL_DIR)).replace("{{base}}", base.rstrip("/"))
                .replace("{{cookies}}", cookies)
                .replace("{{user}}", user).replace("{{known}}", ktext).replace("{{out}}", str(wt / out))
                .replace("{{pending}}", ptext).replace("{{rejected}}", jtext).replace("{{mocks}}", str(ux / "mocks" / g)))
        p = pdir / f"ux.{g}.md"
        p.write_text(text, encoding="utf-8")
        jobs.append({"kind": "ux", "id": f"ux.{g}", "prompt": str(p.relative_to(wt)), "out": out})
        meta["groups"][g] = {"routes": rs, "known": [f["id"] for f in rows]}
    log(f"UI {len(rl)} routes in {len(jobs)} groups; previous open findings {len(known)}, screens with a mock waiting {len(pending)}")
    return jobs, meta


# 공유 테스트 서버는 quvi-web 의 셸과 그 안의 앱(apps/)을 낸다. 시험 파일은 화면이 아니다. 데스크톱·모바일 화면은 그 서버의
# 브라우저로 열 수 없어 과제에 싣지 않고, 몇 건이 그런지만 요약에 적는다 — 코드는 영역 리뷰(quvi_desktop·quvi_mobile)와 missed.py 가 본다
UI_PATHS = ("quvi-web/frontend/src/", moved.was("quvi-web/frontend/src/"), "apps/")
CANNOT_OPEN = ("quvi-desktop/src/renderer/", "quvi-desktop/static/", "quvi-mobile/src/")
NOT_SCREEN = re.compile(r"\.test\.[a-z]+$|^apps/_(?:test|probe)/")
CHANGES_PER_GROUP = 12                           # 묶음 하나가 맡는 바뀐 화면 수 — 넘치면 묶음을 늘린다. 버리는 수가 아니다
BASELINE_TASKS = """\
1. **Chat.** Send one question that asks for a short answer with a table, a bulleted list and one bold phrase. Wait until it
   finishes (a person would wait; use `wait`, up to a minute). The answer must be drawn — not blank, not stuck — with the
   table, list and bold as such. Then leave the conversation and open it again from the list: it shows the same.
2. **Every sidebar entry.** Open each entry of the sidebar once and wait until it stops loading. A screen that stays empty,
   stays on its loading state, or does not match its title is a finding. Note what the account's role hides, but do not report
   it as a defect.
3. **One edit, to the end.** Pick one thing this account may edit (an Eval Case, a Starter Question, a Semantic Layer entry —
   what the screen offers), create one named `ui-review`, change it, and see that the change shows. Then try one input the
   screen should refuse (empty, too long) and see whether the refusal is said where a person looks. Delete only what you made.
4. **One setting, to its effect.** Pick one setting this account may change that should change what happens elsewhere — a rule
   or option that the chat answer, a test or a run is meant to follow. Change it on a Branch or on something named `ui-review`,
   then do the thing it should affect (ask the question it applies to, run the test it is part of) and open where the result is
   kept (the Trace of that turn, the run's detail) to see whether it was applied. A screen that shows the setting as in force
   while the result shows it was not — or the reverse — is a finding, even when every screen on the way looks right. Put the
   setting back when you are done.
5. **Widths.** On the chat screen and on one list screen, make the window narrower in steps — 1366, 1024, 800, 600 wide
   (`resize`) — and where a panel has a divider, drag it across its range in a few steps too. At each step look, and read the
   response's `unstable` field: something that keeps changing with no input is a finding, as is anything that leaves its box,
   overlaps, or cannot be reached any more. Put the window back to 1280×800 when you are done."""
# 읽기 전용 계정의 과제 — 저장·전송·삭제는 서버가 거절하므로 과제에 두지 않는다
READ_ONLY_TASKS = """\
1. **Every entry of the rail.** Open each entry of the side menu once, every tab inside it too, and wait until it stops loading. A
   screen that stays empty, stays on its loading state, or does not match its title is a finding. Note what the account's role
   hides, but do not report it as a defect.
2. **The admin app.** Open it from the app list (the 제품 group) and go through its menu the same way. For at least three of its
   screens open one row to its detail and come back: is the list where it was left?
3. **Finding one thing in a long list.** On two lists with more rows than fit, look for one row as a person would: search, filter,
   sort, next page. Can the rows be told apart by what the list shows? Does the search or the filter survive going into a row and back?
4. **A form, up to its button.** Open two windows that take input (new folder, edit, filter), look at what they ask and how they say
   what is wrong with a value, and close them with Escape or [취소]. Never press the button that saves.
5. **Widths.** On the first screen and on one list, make the window narrower in steps — 1366, 1024, 800, 600 wide — and look at each,
   and at the response's `unstable` field: something that keeps changing with no input is a finding, as is anything that leaves its
   box, overlaps, or cannot be reached any more. Put the window back to 1280×800 when you are done."""
READ_ONLY_CHANGES = """\
This account has little of its own — few files, rooms or cards — so most changes cannot be seen from it. Read all of them first, then take every
one whose screen it can open, those that people meet most often first. For each, work out from its description what a person can now see there, look at exactly that,
then at the neighbouring case — the empty list, the long name, the narrow window. What only a save or a sent message would show is
out of reach here. Say what became of every change in `changes` of the run record (below): the ones you do not name are given to
the next night. Where the description says nothing you can act on, open the screen and use it as its title suggests."""
# 제안만 하는 묶음. 결함을 찾는 과제에 제안을 곁들이던 때는 지난 지적 수십 건을 다시 보느라 제안이 거의 없었다(12-29: 결함 38건, 제안 1건)
SUGGEST_AREAS = {
    "P1": "the console outside the admin app: the first screen of a new conversation, the conversation list, messages, the app list and an app "
          "beside a conversation, files, notifications, and the person's own settings",
    "P2": "the admin app (from the app list, the 제품 group): the first half of its menu, top to bottom",
    "P3": "the admin app (from the app list, the 제품 group): the second half of its menu, from the middle to the bottom",
}
SUGGEST_TASKS = """\
This group only proposes improvements; the other groups look for defects. Your screens: {area}.
Go through them one after another. On each, take one thing a person comes there to do and do it as far as this account can, at 1366 wide
and once at 600. Then ask what cost the most: reading, looking for the next step, scrolling, comparing rows, not knowing what a
word or a number means, going back and forth between two screens. When something better comes to mind, draw it at once and
go on to the next screen. A screen that serves people well needs no suggestion. Write a defect you run into as a bug, briefly, and do not chase it."""
CHANGE_TASKS = """\
For each change below, work out from its description what a person can now do or see on those screens, and do exactly that. Then
do the neighbouring thing — the opposite action, the empty case, the case that should be refused — because that is where the
screens people use break. When a change is to a setting or a rule, do not stop at seeing it saved: do the work it should change
and look where the result is kept (the Trace of the turn, the run's detail) for whether it took effect. Where the description
says nothing you can act on, open the screen and use it as its title suggests."""


def server_build(base, timeout=10):
    """공유 서버가 돌리는 web_quvi 빌드의 커밋 — `/version` 이 말한다. 못 읽으면 None."""
    if not base:
        return None
    try:
        with urllib.request.urlopen(base.rstrip("/") + "/version", timeout=timeout) as r:
            return (json.loads(r.read().decode("utf-8")) or {}).get("commit") or None
    except Exception:
        return None


def deployed_upto(wt, head, base, log=print):
    """(화면에 올라가 있는 main 의 끝, 서버 커밋). 서버 빌드가 head 의 조상이면 그 커밋이 끝이다 — 그 뒤의 merge 는 아직
    화면에 없다. 서버를 못 읽었거나 main 밖의 빌드면 head 로 본다(예전처럼)."""
    sc = server_build(base)
    if not sc:
        return head, None
    if subprocess.run(["git", "-C", str(wt), "merge-base", "--is-ancestor", sc, head], capture_output=True).returncode == 0:
        if sc != head:
            n = subprocess.run(["git", "-C", str(wt), "rev-list", "--count", "--first-parent", f"{sc}..{head}"],
                               capture_output=True, text=True).stdout.strip()
            log(f"  UI: the server runs main at {sc[:8]} — {n} merges after it are not on its screens yet")
        return sc, sc
    log(f"  UI: the server's build {sc[:8]} is not on main's line — judged against main")
    return head, sc


def lag_files(wt, upto, head):
    if upto == head:
        return set()
    try:
        return set(moved.changed(wt, upto, head))
    except subprocess.CalledProcessError:
        return set()


def changed_ui(wt, since, head, log=print):
    """since..head 에서 화면을 건드린 merge — [{n, title, files, body}]. 본문은 설명 전문이다(과제를 뽑는 근거).
    수를 자르지 않는다 — 24건에서 말없이 자르던 때는 하룻밤 화면 merge 108~120건 중 24건만 과제에 실렸다."""
    r = subprocess.run(["git", "-C", str(wt), "log", "--first-parent", "--format=%H%x09%s", f"{since}..{head}"], capture_output=True, text=True)
    if r.returncode != 0:
        log(f"  UI changes: git log failed — {r.stderr.strip()[:120]}")
        return []
    out, lines = [], r.stdout.splitlines()
    for line in lines:
        sha, _, subject = line.partition("\t")
        files = moved.changed(wt, f"{sha}^1", sha)
        ui = [f for f in files if f.startswith(UI_PATHS) and not NOT_SCREEN.search(f)]
        if not ui:
            continue
        m = re.search(r"#(\d+)", subject)
        body = ""
        if m:
            g = subprocess.run(["gh", "pr", "view", m.group(1), "--json", "title,body"], capture_output=True, text=True)
            if g.returncode == 0:
                try:
                    j = json.loads(g.stdout)
                    subject, body = j.get("title") or subject, (j.get("body") or "").strip()
                except ValueError:
                    pass
        out.append({"n": m.group(1) if m else "", "title": subject.strip(), "files": ui, "body": body, "sha": sha})
    return out


def not_openable(wt, since, head):
    """since..head 에서 과제로 열 수 없는 화면(데스크톱·모바일)을 건드린 merge 의 수. git 이 답하지 않으면 None."""
    r = subprocess.run(["git", "-C", str(wt), "log", "--first-parent", "-m", "--name-only", "--format=%x00", f"{since}..{head}"],
                       capture_output=True, text=True)
    if r.returncode != 0:
        return None
    return sum(any(f.startswith(CANNOT_OPEN) and not NOT_SCREEN.search(f) for f in m.split("\n")) for m in r.stdout.split("\0"))


def _change_text(changes, folder=None):
    """folder 를 주면 설명 전문을 거기에 파일로 두고 앞부분과 경로만 싣는다."""
    if not changes:
        return "_(none — nothing on a screen changed since the last review)_"
    out = []
    for c in changes:
        body, name = c.get("body") or "", change_name(c)
        line = f"- {name} {c['title']}\n  - screens/files: " + ", ".join(f"`{f.split('resources/')[-1]}`" for f in c["files"][:8]) \
            + (f" (+{len(c['files']) - 8} more)" if len(c["files"]) > 8 else "")
        short = re.sub(r"\s+", " ", body)[:400]
        if body and folder:
            folder.mkdir(parents=True, exist_ok=True)
            p = folder / f"{name.lstrip('#')}.md"
            p.write_text(f"# {name} {c['title']}\n\n" + "\n".join(f"- `{f}`" for f in c["files"]) + f"\n\n{body}\n", encoding="utf-8")
            line += f"\n  - described as: {short}{'…' if len(short) == 400 else ''} (all of it and every file: `{p}`)"
        elif body:
            line += f"\n  - described as: {body}"
        out.append(line)
    return "\n".join(out)


def change_name(c):
    return f"#{c['n']}" if c.get("n") else (c.get("sha") or "")[:10]


def unseen_changes(wt, meta):
    """이번 과제에서 어떻게 됐는지 적히지 않은 바뀐 화면 — 다음 밤이 먼저 본다."""
    left = []
    for g, info in meta["groups"].items():
        if not info.get("changes"):
            continue
        said = _run_field(wt, g, "changes") if (wt / UX_DIR / "findings" / f"{g}.json").exists() else {}
        said = {str(k).lstrip("#") for k in said} if isinstance(said, dict) else set()
        left += [c for c in info["changes"] if change_name(c).lstrip("#") not in said]
    return left


LINK_WAY = {
    "where": "linked as `{link}`",
    "tools": """\
- `ToolSearch` first, to load the `ui-browser` tools (`ui_open`, `look`, `click`, `type`, `key`, `scroll`, `elements`,
  `inspect`, `read`, `wait`, `open_url`, `back`, `ui_close`) and `mcp__quvi-session__quvi_ui_accounts`. If they do not load,
  write an empty array, say so in your reply line, and stop.
- Choose the account yourself: call `quvi_ui_accounts` for `{link}` and pick by `purpose`, `mode`, Universe and roles —
  never by the name alone. An account with no `purpose` is not chosen for a task that depends on what it holds. Say in one
  line why you chose it. Then `ui_open`.""",
    "record": "\n- Never read `~/ui-browser/` — a separate observer reads the record of this run. Do not look for it.",
    "rules": """\
People use it too. A `FULL` session writes for real. Make only what a task needs, name it with `ui-review` in it, and never
change or delete what was already there.""",
}
SCREENS_WAY = {
    "where": "which the `screens` server opens as `{target}`",
    "tools": """\
- `ToolSearch` first, with the query `+screen`, to load the tools of the `screens` server (their names end in `screens`,
  `screen_open`, `screen_look`, `screen_click`, `screen_type`, `screen_key`, `screen_scroll`, `screen_resize`, `screen_elements`,
  `screen_inspect`, `screen_read`, `screen_zoom`, `screen_wait`, `screen_open_url`, `screen_back`, `screen_close`). If they do not
  load, write an empty array, say so in your reply line, and stop.
- Call `screens`. Open target `{target}` as account `{user}` and as no other, and only when it is listed there with mode
  `READ_ONLY`. If it is not, write an empty array, say what was listed in your reply line, and stop. Never ask for the mode or the
  roles of an account to be changed.
- `screen_open` answers a `screen` value that every other call needs. Call `screen_close` when you are done, and also when you stop
  early: a person has two screens at a time. One left alone for ten minutes closes by itself; open it again and go on.""",
    "record": "\n- Do not call `screen_save`: no picture of a screen is kept.",
    "rules": """\
People use it too, and this account only looks: the server refuses every write and every message. Press nothing that saves, sends,
deletes, copies or switches something on, and do not report such a refusal as a finding. Typing into a search box or a filter is fine.""",
}


def prepare_tasks(wt, link, since, head, known, log=print, base_sha=None, pending=None, rejected=(), lessons="", base_url=None, screens=None, owed=(), stopped=(), redraw=()):
    """과제 방식의 준비 — 늘 보는 과제 묶음 S 와 그날 바뀐 화면 묶음 C1.. 에 프롬프트를 쓴다. (jobs, meta) — meta 는 collect 가 쓴다.
    계정·세션·쿠키는 agent 가 도구로 받는다. 여기서는 브라우저도 계정도 건드리지 않는다."""
    # screens 가 있으면 quring 의 screens 서버로 읽기 전용 계정 하나를 연다: {"target", "user"}. 그 서버는 실행 기록을 남기지 않아 관찰자가 없다
    if screens:
        link = f"{screens['target']} ({screens['user']}, 읽기 전용)"
    if not link:
        raise SystemExit("quvi 연결 이름(--ui-link)이 필요하다")
    way = {k: v.format(link=link, **(screens or {})) for k, v in (SCREENS_WAY if screens else LINK_WAY).items()}
    standing, changing = (READ_ONLY_TASKS, READ_ONLY_CHANGES) if screens else (BASELINE_TASKS, CHANGE_TASKS)
    ux = wt / UX_DIR
    if ux.exists():
        subprocess.run(["rm", "-rf", str(ux)], check=True)
    pending = pending or {}
    for d in ("findings", "observed", "runs", "mocks"):
        (ux / d).mkdir(parents=True)
    upto, server = deployed_upto(wt, head, base_url, log)
    new = changed_ui(wt, since, upto, log)
    have = {change_name(c) for c in new}
    changes = [c for c in owed if change_name(c) not in have] + new
    if stopped:
        standing += "\n**Left unfinished last time — do these first:**\n" + "\n".join(f"- {x}" for x in stopped)
    tmpl = (SKILL_DIR / "prompts" / "ui_task.md").read_text(encoding="utf-8")
    pdir = wt / "docs/code_review/prompts"
    pdir.mkdir(parents=True, exist_ok=True)
    plan = [("S", standing, [])]
    n = -(-len(changes) // CHANGES_PER_GROUP)
    for i in range(n):
        plan.append((f"C{i + 1}", changing, changes[i::n]))
    again = "\n\nThese suggestions were drawn before but could not be opened. Draw each again, right this time:\n" + "\n".join(
        f"- `{x['route']}` {x['title']} — {x['why']}" for x in redraw) if redraw else ""
    plan += [(g, SUGGEST_TASKS.format(area=area) + (again if g == "P1" else ""), []) for g, area in SUGGEST_AREAS.items()]
    jobs, meta = [], {"mode": "tasks", "groups": {}, "routes": 0, "known": known, "pending": pending, "link": link, "base": link, "user": (screens or {}).get("user", ""),
                      "record": not screens,
                      "changes": len(changes), "not_openable": not_openable(wt, since, head), "upto": upto, "head": head, "server": server, "base_url": base_url or "",
                      "change_text": _change_text(changes)}
    for g, tasks, ch in plan:
        out = f"{UX_DIR}/findings/{g}.json"
        text = (tmpl.replace("{{group}}", g).replace("{{where}}", way["where"]).replace("{{tools}}", way["tools"])
                .replace("{{record}}", way["record"]).replace("{{rules}}", way["rules"]).replace("{{tasks}}", tasks)
                .replace("{{changes}}", _change_text(ch, ux / "changes") if g.startswith("C") else "_(not this group's)_")
                .replace("{{known}}", "\n".join(f"- `{f['id']}` [{f.get('severity')}] `{f.get('route')}` — {f.get('title')}\n  - felt: {f.get('felt', '')}"
                                                  for f in (known if g == "S" or not screens else [])) or "_(none)_")
                .replace("{{runs}}", str(wt / UX_DIR / "runs" / f"{g}.json")).replace("{{out}}", str(wt / out))
                .replace("{{mocks}}", str(wt / UX_DIR / "mocks" / g))
                .replace("{{lessons}}", lessons or "_(none yet)_")
                .replace("{{server}}", f"main at `{server[:10]}`" + (f" — {head[:10]} is newer; merges after the server's build are not on its screens" if upto != head else "")
                         if server else "unknown (its `/version` was not read) — assume what you see may be older than main")
                .replace("{{pending}}", "\n".join(f"- `{r}` — #{n}" for r, n in sorted(pending.items())) or "_(없음)_")
                .replace("{{rejected}}", "\n".join(f"- `{x['route']}` — {x['title']}" for x in rejected) or "_(없음)_"))
        p = pdir / f"ux.{g}.md"
        p.write_text(text, encoding="utf-8")
        jobs.append({"kind": "ux", "id": f"ux.{g}", "prompt": str(p.relative_to(wt)), "out": out})
        meta["groups"][g] = {"routes": [], "known": [f["id"] for f in known] if g == "S" else [], "changes": ch}
    log(f"UI tasks on {link}: {len(jobs)} groups ({len(changes)} changes on screens since {since[:8]}); previous open findings {len(known)}")
    return jobs, meta


def observer_jobs(wt, meta, prev_shapes=None):
    """실행자가 결과를 쓴 묶음마다 관찰자 일 하나 — 실행자가 남긴 시간대로 브라우저 기록을 찾는다. 결과를 안 쓴 묶음은 건너뛴다.
    늘 보는 묶음(S)의 관찰자는 지난 UI 리뷰 뒤로 구조가 바뀐 화면도 받는다(ui_shape) — 그 묶음이 모든 화면을 연다."""
    if not meta.get("record", True):
        return []
    import ui_shape
    tmpl = (SKILL_DIR / "prompts" / "ui_observe.md").read_text(encoding="utf-8")
    runs_s = wt / UX_DIR / "runs" / "S.json"
    meta["shapes"] = ui_shape.collect(runs_s) if runs_s.exists() else {}
    drift = ui_shape.drift(prev_shapes or {}, meta["shapes"])
    meta["drift"] = len(drift)
    pdir = wt / "docs/code_review/prompts"
    jobs = []
    for g in meta["groups"]:
        actor = wt / UX_DIR / "findings" / f"{g}.json"
        runs = wt / UX_DIR / "runs" / f"{g}.json"
        if not actor.exists() or not runs.exists():
            continue
        out = f"{UX_DIR}/observed/{g}.json"
        text = (tmpl.replace("{{group}}", g).replace("{{actor_out}}", str(actor)).replace("{{runs}}", str(runs))
                .replace("{{out}}", str(wt / out))
                .replace("{{drift}}", ui_shape.drift_text(drift, meta.get("change_text") or "_(none)_") if g == "S"
                         else "_(not this group's — the standing group S covers it)_"))
        p = pdir / f"uiobs.{g}.md"
        p.write_text(text, encoding="utf-8")
        jobs.append({"kind": "uiobs", "id": f"uiobs.{g}", "prompt": str(p.relative_to(wt)), "out": out})
    return jobs


def summary_line_tasks(meta, findings, gone, failed, observed, mocks=None):
    bugs = [x for x in findings if x["kind"] == "bug"]
    c = Counter(x.get("severity") for x in bugs)
    still = sum(1 for x in bugs if x["status"] == "still")
    from_obs = sum(1 for x in bugs if x.get("source") == "observer")
    line = (f"연결 `{meta.get('link', '')}` 과제 방식 — 묶음 {len(meta['groups'])}개(화면을 바꾼 변경 {meta.get('changes', 0)}건), "
            f"{f'관찰자 {observed}개' if meta.get('record', True) else '관찰자 없음(기록을 남기지 않는 서버)'} — 버그 {len(bugs)}건 (높음 {c.get('high', 0)} · 중간 {c.get('medium', 0)} · 낮음 {c.get('low', 0)}; "
            f"새로 {len(bugs) - still} · 지난밤에도 있음 {still} · 다시 안 보임 {len(gone)}; 관찰자가 기록으로 찾은 것 {from_obs})")
    line += f", 의도 {len(findings) - len(bugs)}건"
    if mocks is not None:
        line += f" → mock PR {len(mocks['opened'])}개 · 미룸 {len(mocks['held'])}개"
    if meta.get("not_openable"):
        line += f" · 데스크톱·모바일 화면을 바꾼 변경 {meta['not_openable']}건은 이 서버에서 열 수 없어 과제로 보지 않음"
    if meta.get("server"):
        line += f" · 서버 빌드 `{meta['server'][:8]}`" + (f" (main 보다 옛 것 — 그 뒤 바뀐 파일을 짚은 새 지적 {meta.get('held', 0)}건은 올리지 않고 이월)"
                                                     if meta.get("upto") != meta.get("head") else "")
    if meta.get("drift"):
        line += f" · 구조가 바뀐 화면 {meta['drift']}곳을 관찰자가 봄"
    if failed:
        line += f" · ⚠ 결과를 안 쓴 묶음 {', '.join(failed)} (그 묶음의 지난 지적은 판정 없이 남김)"
    return line + " · 스크린샷·기록은 샌드박스에만 있다"


def collect(wt, meta, day_tag):
    """묶음 결과를 모아 id 를 붙인다 — 지난밤 것을 다시 쓴 것은 그 id 를 잇고(still), 나머지는 새 id(new).
    (findings, gone, failed_groups). 실패한 묶음의 지난 지적은 판정 없이 그대로 남긴다(still 도 gone 도 아니다)."""
    known = {f["id"]: f for f in meta.get("known", [])}
    findings, failed, seen_prev, n = [], [], set(), 0
    for g, info in meta["groups"].items():
        f = wt / UX_DIR / "findings" / f"{g}.json"
        try:
            rows = json.loads(f.read_text(encoding="utf-8"))
            assert isinstance(rows, list)
        except (OSError, ValueError, AssertionError):
            failed.append(g)
            continue
        o = wt / UX_DIR / "observed" / f"{g}.json"
        if o.exists():                                      # 관찰자가 기록으로 찾은 것 — 실행자의 것과 같은 형식, 같은 뒷길을 탄다
            try:
                extra = json.loads(o.read_text(encoding="utf-8"))
                extra = [{**x, "kind": "bug", "source": "observer"} for x in extra if isinstance(x, dict)] if isinstance(extra, list) else []
            except (OSError, ValueError):
                extra = []
                failed.append(f"{g}-observer")              # 못 읽은 것은 0건이 아니다
            # 기록이 실행자의 지적을 틀렸다고 한 것(`against` 가 그 제목)은 관찰자의 것으로 바꾼다 — 둘 다 올리면 틀린 쪽이 수정 PR 이 된다
            wrong = {(x.get("against") or "").strip() for x in extra} - {""}
            rows = [x for x in rows if not (isinstance(x, dict) and (x.get("title") or "").strip() in wrong)] + extra
        for x in rows:
            if not isinstance(x, dict):
                continue
            x["kind"] = "intent" if x.get("kind") == "intent" and x.get("source") != "observer" else "bug"
            if meta.get("mode") == "tasks":
                x.setdefault("viewport", "1280x800")
            prev = x.get("prev") if x["kind"] == "bug" else None
            if prev in known and prev not in seen_prev:
                x["id"], x["status"] = prev, "still"
                seen_prev.add(prev)
            else:
                n += 1
                while f"UX-{day_tag[:4]}-{n:02d}" in known:     # 같은 날 다시 돈 실행의 지적과 id 가 겹치지 않게
                    n += 1
                x["id"], x["status"] = f"UX-{day_tag[:4]}-{n:02d}", "new"
            x["group"] = g
            findings.append(x)
    if meta.get("mode") == "tasks":
        # 과제는 모든 화면을 지나지 않는다 — 다시 안 보인 것이 고쳐진 것은 아니다. 판정 없이 이월한다
        looked_gone = set()                                 # 실행자가 보고 "없다"고 적은 것만 사라짐으로 친다
        for g in meta["groups"]:
            try:
                r = json.loads((wt / UX_DIR / "runs" / f"{g}.json").read_text(encoding="utf-8"))
                looked_gone.update(i for i in (r.get("gone") or []) if isinstance(i, str))
            except (OSError, ValueError, AttributeError):
                pass
        gone = [known[i] for i in known if i in looked_gone and i not in seen_prev]
        kept_unjudged = [{**known[i], "carried": (known[i].get("carried") or 0) + 1} for i in known
                         if i not in seen_prev and i not in looked_gone]
    else:
        covered = {i for g, info in meta["groups"].items() if g not in failed for i in info["known"]}
        gone = [known[i] for i in covered if i not in seen_prev]
        kept_unjudged = [known[i] for g in failed for i in meta["groups"][g]["known"]]
    if meta.get("mode") == "tasks":
        # 서버가 main 보다 옛 빌드면, 그 뒤에 바뀐 파일을 원인으로 짚은 새 지적은 이미 고쳐졌을 수 있다 — 올리지 않고 판정 없이 이월한다
        lag = lag_files(wt, meta["upto"], meta["head"]) if meta.get("upto") and meta.get("head") else set()
        held = [x for x in findings if x["kind"] == "bug" and x["status"] == "new" and (x.get("cause") or "").split(":")[0] in lag]
        if held:
            findings = [x for x in findings if x not in held]
            kept_unjudged += [{**{k: x.get(k) for k in ("id", "route", "viewport", "state", "severity", "category", "title", "felt",
                                                         "fix", "cause")}, "carried": 0, "held": "server-build"} for x in held]
        meta["held"] = len(held)
        url = next((u for u in (_run_field(wt, g, "server") for g in meta["groups"]) if u), "")
        if url:
            meta["base_url"] = url
    order = {"high": 0, "medium": 1, "low": 2}
    findings.sort(key=lambda x: (order.get(x.get("severity"), 3), x.get("route", ""), x["id"]))
    (wt / UX_DIR / "findings.json").write_text(json.dumps(findings, ensure_ascii=False, indent=1), encoding="utf-8")
    return findings, gone, failed, kept_unjudged


def _run_field(wt, g, key):
    try:
        return (json.loads((wt / UX_DIR / "runs" / f"{g}.json").read_text(encoding="utf-8")) or {}).get(key) or ""
    except (OSError, ValueError, AttributeError):
        return ""


def ledger_rows(findings, kept_unjudged):
    keep = ("id", "route", "viewport", "state", "severity", "category", "title", "felt", "fix", "cause", "carried")
    return [{k: x.get(k) for k in keep} for x in findings if x["kind"] == "bug"] + kept_unjudged


# ---------------------------------------------------------------- 버그 → finding 블록

BUG_SEV = {"high": "Warning", "medium": "Warning", "low": "Info"}


def finding_text(bugs):
    """버그를 실행 이슈의 finding 블록으로 — 일반 finding 처럼 이월·재확인·수정 PR 을 탄다. 화면 데이터가 든 evidence·스크린샷은
    빼고 GitHub 에 가도 되는 칸(제목·불편·제안·원인)만 쓴다. 지난밤 지적은 같은 제목으로 다시 쓰여 같은 지문이 된다."""
    out = ["## UI", ""]
    for i, x in enumerate(bugs, 1):
        cause = (x.get("cause") or "").strip().replace("`", "'")
        m = FILE_PATH.search(cause)
        rest = cause.replace(m.group(0), "", 1).strip(" ,;—-") if m else ""
        where = f"`{m.group(0)}`" + (f" ({rest})" if rest else "") if m else ""
        out += [f"<!-- FINDING:{i:03d} -->",
                f"### [UI] {BUG_SEV.get(x.get('severity'), 'Info')}: {x.get('title', '').strip()}",
                f"- **ID**: `{x['id']}`",
                *([f"- **File**: {where}"] if where else []),
                f"- **Screen**: `{x.get('route', '')}` · {VP_LABEL.get(x.get('viewport'), x.get('viewport'))} · {x.get('state', '')}",
                f"- **Issue**: {x.get('felt', '').strip()}",
                f"- **Suggestion**: {x.get('fix', '').strip()}",
                *([f"- **Cause**: {cause}"] if cause and not m else []),
                "- **Verdict**: `confirmed`", "---", ""]
    c = Counter(BUG_SEV.get(x.get("severity"), "Info") for x in bugs)
    out += ["## Summary", "| Category | Critical | Warning | Info |", "|----------|----------|---------|------|",
            f"| UI | 0 | {c.get('Warning', 0)} | {c.get('Info', 0)} |", ""]
    return "\n".join(out)


# ---------------------------------------------------------------- 의도 → mock PR

def screen_slug(route):
    return re.sub(r"[^a-z0-9]+", "-", (route or "").lower()).strip("-") or "home"


def mock_name(x):
    slug = re.sub(r"[^a-z0-9]+", "-", str(x.get("slug") or "").lower()).strip("-")[:40].strip("-") or "intent"
    return f"{screen_slug(x.get('route'))}--{slug}"


def mock_dir(wt, x):
    return wt / UX_DIR / "mocks" / x.get("group", "") / str(x.get("slug") or "")


def check_mock(d):
    """mock 디렉토리가 q-play 가 그릴 수 있는 모양인가 — 문제가 없으면 None, 있으면 까닭."""
    for name in ("current.html", "proposed.html"):
        f = d / name
        if not f.is_file():
            return f"{name} 없음"
        size = f.stat().st_size
        if not 200 <= size <= MOCK_MAX_BYTES:
            return f"{name} 크기 {size}B"
        text = f.read_text(encoding="utf-8", errors="replace")
        if "<html" not in text.lower() and "<!doctype" not in text.lower():
            return f"{name} 이 HTML 문서가 아님"
        refs = [v for m in EXTERNAL_REF.finditer(text) for v in m.groups() if v]
        bad = next((v for v in refs if not v.lower().startswith(("data:", "#"))), None)
        if bad:
            return f"{name} 이 파일 밖의 것을 부른다 ({bad[:60]})"
    return None


def pick_intents(wt, intents):
    """모양이 맞는 제안을 모두, 심각도 순으로. 같은 화면의 제안이 여럿이어도, 판정을 기다리는 것이 있어도 연다. 수의 상한은 없다.
    (고른 것, 못 고른 것 [(x, 까닭)])."""
    order = {"high": 0, "medium": 1, "low": 2}
    picked, held, seen = [], [], set()
    for x in sorted(intents, key=lambda x: (order.get(x.get("severity"), 3), x["id"])):
        route = x.get("route", "")
        same = (route, " ".join(str(x.get("title") or "").split()))
        if same in seen:
            held.append((x, "같은 화면의 같은 제안을 이번에 열었다"))
            continue
        why = "제목(의도) 없음" if not str(x.get("title") or "").strip() else \
            check_mock(mock_dir(wt, x)) if x.get("slug") else "slug 없음"
        if why:
            held.append((x, f"mock 모양이 맞지 않음 — {why}"))
            continue
        picked.append(x)
        seen.add(same)
    return picked, held


def summary_line(meta, findings, gone, failed, html_path, mocks=None):
    bugs = [x for x in findings if x["kind"] == "bug"]
    c = Counter(x.get("severity") for x in bugs)
    still = sum(1 for x in bugs if x["status"] == "still")
    line = (f"{meta.get('base', '')} 계정 `{meta.get('user', '')}` — 화면 {meta['routes']}개 × 뷰포트 {len(VIEWPORTS)}개, 리뷰 agent {len(meta['groups'])}개 — 버그 {len(bugs)}건 "
            f"(높음 {c.get('high', 0)} · 중간 {c.get('medium', 0)} · 낮음 {c.get('low', 0)}; 새로 {len(bugs) - still} · "
            f"지난밤에도 있음 {still} · 다시 안 보임 {len(gone)}), 의도 {len(findings) - len(bugs)}건")
    if mocks is not None:
        line += f" → mock PR {len(mocks['opened'])}개 · 미룸 {len(mocks['held'])}개"
    if failed:
        line += f" · ⚠ 결과를 안 쓴 묶음 {', '.join(failed)} (그 화면의 지난 지적은 판정 없이 남김)"
    return line + f" · 스크린샷이 든 HTML 은 실행 폴더에만 (`{html_path.name}`)"


def comment_body(head_line, mocks):
    """실행 이슈 코멘트 — 요약 줄과 의도의 행방. 버그는 finding 블록으로 따로 올라간다."""
    lines = ["<!-- code-review-ux -->", "## UI/UX 리뷰", head_line, ""]
    if mocks["opened"]:
        lines += ["**mock PR** — UI 제안 판정자가 [지금이 낫다]/[제안이 낫다]로 판정한다", ""]
        lines += [f"- {m['url']} `{m['route']}` {m['title']}" for m in mocks["opened"]] + [""]
    if mocks["held"]:
        lines += ["<details><summary>이번에 PR 로 올리지 않은 의도</summary>", ""]
        lines += [f"- `{m['route']}` {m['title']} — {m['why']}" for m in mocks["held"]] + ["", "</details>", ""]
    return "\n".join(lines)


LIB_PKGS = ["glib", "atk-1.0", "at-spi2-atk", "at-spi2-core", "dbus", "xorg-libx11", "xorg-libxcomposite", "xorg-libxdamage",
            "xorg-libxext", "xorg-libxfixes", "xorg-libxrandr", "libxcb", "libxkbcommon", "alsa-lib", "libgbm", "nss", "nspr",
            "fontconfig", "fonts-conda-ecosystem", "cairo", "pango", "libdrm", "expat"]


def setup():
    """playwright(npm) → Chromium → 브라우저가 링크하는 시스템 라이브러리(micromamba, conda-forge). 셋 다 UI_HOME 아래에만 깐다 —
    /tmp 는 재부팅에 지워지고, apt 는 root 가 있어야 한다."""
    UI_HOME.mkdir(parents=True, exist_ok=True)
    run = lambda *c, **kw: subprocess.run(list(c), cwd=UI_HOME, check=True, **kw)
    if not (UI_HOME / "package.json").exists():
        run("npm", "init", "-y", stdout=subprocess.DEVNULL)
    run("npm", "install", "-s", "playwright")
    run("npx", "playwright", "install", "chromium")
    mm = UI_HOME / "bin/micromamba"
    if not mm.exists():
        run("bash", "-c", "curl -sL https://micro.mamba.pm/api/micromamba/linux-64/latest | tar -xj bin/micromamba")
    if not (UI_HOME / "libenv/lib").is_dir():
        run(str(mm), "create", "-y", "-q", "-p", str(UI_HOME / "libenv"), "-c", "conda-forge", *LIB_PKGS,
            env=dict(os.environ, MAMBA_ROOT_PREFIX=str(UI_HOME / "mamba")))
    print(f"ui tools ready under {UI_HOME}")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("routes")
    sub.add_parser("setup")
    def target(p):
        p.add_argument("--ui-url", required=True, help="공유 테스트 서버의 주소 (예: https://test.daquv.com) — 기본값 없음")
        p.add_argument("--ui-cookies", required=True, help="quvi_ui_session 이 돌려준 cookies 를 담은 파일 (mode 0600, 저장소 밖)")
        p.add_argument("--ui-user", default="", help="그 세션의 quvi 계정 — 이름표일 뿐")
    p = sub.add_parser("capture"); target(p)
    p.add_argument("--out", default=str(UI_HOME / "runs" / datetime.now(timezone.utc).strftime("%Y%m%d%H%M")))
    p = sub.add_parser("node"); p.add_argument("script"); target(p)
    a = ap.parse_args()
    if a.cmd == "routes":
        print("\n".join(routes(ORIGIN)))
    elif a.cmd == "setup":
        setup()
    elif a.cmd == "capture":
        rows = capture(a.ui_url, a.ui_cookies, Path(a.out), routes(ORIGIN))
        print(json.dumps({"out": a.out, "entries": len(rows)}))
    else:
        sys.exit(subprocess.run(["node", a.script], env=node_env(a.ui_url, a.ui_user, cookies_file(a.ui_cookies, a.ui_url))).returncode)


if __name__ == "__main__":
    main()
