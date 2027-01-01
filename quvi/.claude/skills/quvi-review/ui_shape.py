#!/usr/bin/env python3
"""화면의 모양 — 밤마다 같은 화면의 구조가 바뀌었는지 본다. 사람이 "어, 이거 왜 바뀌었지" 하고 알아채는 일이다.

늘 보는 과제 묶음(S)은 사이드바의 모든 화면을 연다. 그 실행이 남긴 기록(`~/ui-browser/<run>/obs`)에서 화면마다 처음 열어
가라앉은 DOM 을 읽어, 글자를 뺀 class 어휘(`tag.class…` 의 집합)로 줄인다. 데이터가 바뀌어도 어휘는 거의 그대로이고,
레이아웃·부품이 바뀌면 어휘가 바뀐다. 지난 UI 리뷰의 어휘와 다른 화면은 관찰자에게 그 사이의 merge 와 함께 넘어가고,
merge 로 설명되지 않는 변화가 지적이 된다. 어휘는 장부에만 남는다 — 화면 데이터가 아니라 class 이름뿐이다.
"""
import json
import os
import re
from datetime import datetime
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlparse

UI_BROWSER_HOME = Path(os.environ.get("UI_BROWSER_HOME", Path.home() / "ui-browser"))
SKIP = {"script", "style", "noscript", "template", "svg", "head", "meta", "link"}
VOID = {"area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr"}
ID_SEG = re.compile(r"^(\d+|[0-9a-f]{8,}|[0-9a-f-]{32,36})$", re.I)
MIN_CHANGE = 3            # 더하고 뺀 어휘가 이만큼은 되어야 바뀐 것으로 본다 (잠정)
MAX_ROUTES = 15
MAX_TOKENS = 12


def _ts(s):
    try:
        return datetime.fromisoformat(str(s).replace("Z", "+00:00"))
    except ValueError:
        return None


def route_of(url):
    path = urlparse(url or "").path or "/"
    return "/".join("{id}" if ID_SEG.match(seg) else seg for seg in path.split("/"))


class _Vocab(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.tokens, self.skip = set(), 0

    def handle_starttag(self, tag, attrs):
        if self.skip or tag in SKIP:
            if tag not in VOID:
                self.skip += 1
            return
        cls = sorted(c for c in (dict(attrs).get("class") or "").split() if not re.search(r"\d{3,}", c))
        if cls:
            self.tokens.add(f"{tag}.{'.'.join(cls)}")

    def handle_endtag(self, tag):
        if self.skip and tag not in VOID:
            self.skip -= 1


def vocab(html):
    p = _Vocab()
    try:
        p.feed(html)
    except Exception:                                    # 깨진 DOM 은 읽은 데까지
        pass
    return p.tokens


def runs_in(start, end, home=UI_BROWSER_HOME):
    """그 시간대에 호출이 있는 실행 디렉토리들."""
    a, b = _ts(start), _ts(end)
    if not a or not b or not home.exists():
        return []
    out = []
    for d in sorted(home.iterdir()):
        f = d / "obs" / "actions.jsonl"
        if not f.exists():
            continue
        for line in f.read_text(encoding="utf-8", errors="replace").splitlines():
            try:
                at = _ts(json.loads(line).get("at"))
            except ValueError:
                continue
            if at and a <= at <= b:
                out.append(d)
                break
    return out


def shapes(run_dir):
    """{route: 어휘} — 화면마다 처음 들른 동안의 마지막 DOM. 모달·편집 뒤의 모양이 섞이지 않게 첫 방문만 쓴다."""
    rows = []
    for line in (run_dir / "obs" / "actions.jsonl").read_text(encoding="utf-8", errors="replace").splitlines():
        try:
            x = json.loads(line)
        except ValueError:
            continue
        if x.get("url") and isinstance(x.get("n"), int):
            rows.append((x["n"], route_of(x["url"])))
    first, done, cur = {}, set(), None
    for n, r in rows:
        if r != cur and cur is not None:
            done.add(cur)
        cur = r
        if r not in done:
            first[r] = n
    out = {}
    for r, n in first.items():
        dom = run_dir / "obs" / f"{n:04d}" / "dom.html"
        if dom.exists():
            v = vocab(dom.read_text(encoding="utf-8", errors="replace"))
            if v:
                out[r] = sorted(v)
    return out


def collect(runs_json, home=UI_BROWSER_HOME):
    """한 묶음의 실행 기록에서 화면 어휘 — 실행을 하나로 가를 수 없으면 {} (관찰자처럼, 고르지 않는다)."""
    try:
        r = json.loads(Path(runs_json).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    found = runs_in(r.get("start"), r.get("end"), home)
    return shapes(found[0]) if len(found) == 1 else {}


def drift(prev, now):
    """[{route, added, removed}] — 지난 어휘가 있는 화면 중 MIN_CHANGE 이상 바뀐 것, 많이 바뀐 순."""
    out = []
    for route, toks in now.items():
        old = (prev.get(route) or {}).get("tokens")
        if old is None:
            continue
        add, rem = sorted(set(toks) - set(old)), sorted(set(old) - set(toks))
        if len(add) + len(rem) >= MIN_CHANGE:
            out.append({"route": route, "added": add, "removed": rem})
    out.sort(key=lambda x: -(len(x["added"]) + len(x["removed"])))
    return out[:MAX_ROUTES]


def drift_text(items, changes_text):
    if not items:
        return "_(none — no screen's structure changed since the last UI review, or there was no earlier record to compare)_"
    lines = []
    for x in items:
        lines.append(f"- `{x['route']}` — added: {', '.join(f'`{t}`' for t in x['added'][:MAX_TOKENS]) or '–'}; "
                     f"removed: {', '.join(f'`{t}`' for t in x['removed'][:MAX_TOKENS]) or '–'}")
    return "\n".join(lines) + "\n\nMerges that touched screens in that time:\n" + changes_text


def merge(prev, now, at, server):
    out = dict(prev or {})
    for route, toks in now.items():
        out[route] = {"tokens": toks, "at": at, "server": server}
    return out
