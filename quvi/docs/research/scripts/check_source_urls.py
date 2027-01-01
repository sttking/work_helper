#!/usr/bin/env python3
"""원문 URL 생존 확인 — LLM 없이 도는 검사.

2026-09-01 리팩터가 문서에서 원문 재생산 41M자를 걷어냈다. 그래서 `[original]` 링크가
**덜** 중요해진 게 아니라 **더** 중요해졌다 — 예전엔 URL 이 죽어도 문서에 12,570자가
남았지만 지금은 946자다. arXiv 2,747건은 영구 보관소가 받쳐주고 YouTube 395건은
`sources/youtube/` 가 받치지만, **웹 블로그 863건은 URL 이 유일한 사본**이다.

죽은 것을 찾으면 Wayback 스냅샷을 문서 헤더 프리앰블에 `Source access` 한 줄로 적어라.

  python3 docs/research/scripts/check_source_urls.py --kind web        # 웹만(기본)
  python3 docs/research/scripts/check_source_urls.py --kind all -j 16
"""
import argparse
import json
import re
import sys
from concurrent.futures import ThreadPoolExecutor

import requests
import os as _os
# Paths below are relative to the unit (docs/research/), wherever the script is started from.
_os.chdir(_os.path.dirname(_os.path.dirname(_os.path.abspath(__file__))))

UA = {"User-Agent": "Mozilla/5.0 (research link check)"}


def kind(u):
    if not u:
        return "none"
    u = u.strip().split()[0]
    if "arxiv.org" in u:
        return "arxiv"
    if "youtu" in u:
        return "youtube"
    return "web"


def probe(e):
    u = e["url"].strip().split()[0]
    try:
        # HEAD 를 막는 서버가 흔해서 405/403 이면 GET 으로 한 번 더 본다.
        r = requests.head(u, allow_redirects=True, timeout=15, headers=UA)
        if r.status_code in (403, 405, 501):
            r = requests.get(u, allow_redirects=True, timeout=20, headers=UA, stream=True)
            r.close()
        return e["id"], r.status_code, u
    except Exception as ex:
        return e["id"], type(ex).__name__, u


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--kind", default="web", choices=["web", "arxiv", "youtube", "all"])
    ap.add_argument("-j", type=int, default=8, help="동시 요청 수")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--show-blocked", action="store_true",
                    help="403/406 등 봇 차단 목록도 출력한다(사망 판정은 아니다)")
    a = ap.parse_args()

    E = [e for e in json.load(open("catalog.json", encoding="utf-8"))["entries"]
         if e.get("url") and (a.kind == "all" or kind(e["url"]) == a.kind)]
    if a.limit:
        E = E[:a.limit]
    print(f"{len(E)}건 확인 (동시 {a.j})", file=sys.stderr)

    # 403/406/429 는 **봇 차단**이지 사망이 아니다. 이걸 죽음으로 세면 medium·uber 같은
    # 살아있는 대형 블로그가 통째로 경보에 걸려 목록이 무의미해진다. 따로 센다.
    BLOCKED = {401, 403, 405, 406, 429, 503}
    dead, blocked = [], []
    with ThreadPoolExecutor(max_workers=a.j) as ex:
        for i, (eid, st, u) in enumerate(ex.map(probe, E), 1):
            if st == 200:
                pass
            elif st in BLOCKED:
                blocked.append((eid, st, u))
            else:
                dead.append((eid, st, u))
                print(f"{st}  {eid}\n     {u}")
            if i % 100 == 0:
                print(f"  … {i}/{len(E)}", file=sys.stderr)
    print(f"\n확인 {len(E)} · **죽음 후보 {len(dead)}** · 차단(판정 불가) {len(blocked)}")
    if blocked and a.show_blocked:
        print("\n-- 차단된 것 (사람이 브라우저로 열어봐야 안다) --")
        for eid, st, u in blocked:
            print(f"{st}  {eid}\n     {u}")
    sys.exit(1 if dead else 0)


if __name__ == "__main__":
    main()
