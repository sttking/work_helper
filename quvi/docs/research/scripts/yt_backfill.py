#!/usr/bin/env python3
"""sources/youtube backfill — which catalog videos have no cached transcript yet.

It only reports. A transcript is fetched by the `youtube_transcript` tool, one video per
call, into `sources/youtube/` — the tool holds the budget (20 in any 24 hours, shared by every
conversation) and says when it is spent. So a backfill is a conversation that picked
"YouTube 자막": run this for the list, call the tool for each address it prints, commit the files.

  python3 docs/research/scripts/yt_backfill.py            # how many are cached, how many are left
  python3 docs/research/scripts/yt_backfill.py --list 20  # the next 20 addresses to hand the tool
"""
import argparse, json, re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "sources" / "youtube"

VID = re.compile(r'(?:v=|youtu\.be/|/embed/|/live/|/shorts/)([A-Za-z0-9_-]{11})')


def wanted():
    """catalog 의 YouTube 엔트리에서 고유 video_id. 문서 경로가 아니라 id 로 키를 잡는다."""
    E = json.load(open(ROOT / "catalog.json", encoding="utf-8"))["entries"]
    ids = {}
    for e in E:
        u = (e.get("url") or "").strip()
        if "youtu" not in u:
            continue
        m = VID.search(u.split()[0])
        if m:                      # arXiv URL 뒤에 youtu.be 코드 링크가 붙은 건은 여기서 걸러진다
            ids.setdefault(m.group(1), []).append(e.get("file"))
    return ids


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--list", type=int, default=0, metavar="N", help="print the next N addresses with no cached transcript")
    a = ap.parse_args()

    ids = wanted()
    have = {p.stem for p in OUT.glob("*.txt")}
    miss = sorted(set(ids) - have)
    print(f"videos {len(ids)} · cached {len(set(ids) & have)} · left {len(miss)}")
    for v in miss[: a.list]:
        print(f"https://www.youtube.com/watch?v={v}")


if __name__ == "__main__":
    main()
