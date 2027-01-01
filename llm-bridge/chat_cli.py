"""
quring 대화를 API 로 돌려 보는 자가 테스트 도구 (Claude Code 가 쓴다).

  python chat_cli.py new "첫 말"                 새 대화를 만들고 첫 말을 보낸다 → 세션 id 출력
  python chat_cli.py say <session> "말"           열린 대화에 말한다
  python chat_cli.py show <session> [--raw]       대화 내용(entries)을 읽는다
  python chat_cli.py wait <session> [--timeout N] 턴이 끝날 때까지 기다렸다가 마지막 에이전트 답을 찍는다
  python chat_cli.py files <session>              작업 공간 파일 목록
  python chat_cli.py cards <session>              기다리는 확인 카드
  python chat_cli.py answer <session> <cardId> approve|reject   카드에 답한다
  python chat_cli.py get <path>                   GET /api/... 원문
  python chat_cli.py post <path> '<json>'         POST /api/... 원문
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import uuid

import setup_quring as q

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")


def client() -> q.Client:
    c = q.Client(q.AGENT)
    q.login(c, q.read_env())
    return c


def dump(obj, limit=6000):
    s = json.dumps(obj, ensure_ascii=False, indent=1)
    print(s if len(s) <= limit else s[:limit] + f"\n…({len(s)} chars)")


def cmd_new(a):
    c = client()
    st, res = c.call("POST", "/api/sessions", {"clientRequestId": str(uuid.uuid4()), "firstMessage": a.text})
    print(st, json.dumps(res, ensure_ascii=False))


def cmd_say(a):
    c = client()
    st, res = c.call("POST", f"/api/sessions/{a.session}/messages",
                     {"text": a.text, "clientRequestId": str(uuid.uuid4()), "screen": {}})
    print(st, json.dumps(res, ensure_ascii=False))


def _entries(c, session):
    st, res = c.call("GET", f"/api/sessions/{session}")
    if st != 200:
        sys.exit(f"GET session failed: {st} {res}")
    return res


def cmd_show(a):
    c = client()
    res = _entries(c, a.session)
    if a.raw:
        dump(res, 20000)
        return
    meta = {k: v for k, v in res.items() if not isinstance(v, (list, dict))}
    print("#", json.dumps(meta, ensure_ascii=False))
    for key in ("entries", "messages", "items"):
        if isinstance(res.get(key), list):
            for e in res[key]:
                kind = e.get("type") or e.get("kind") or e.get("role")
                text = e.get("text") or e.get("content") or ""
                if isinstance(text, (dict, list)):
                    text = json.dumps(text, ensure_ascii=False)
                extra = {k: v for k, v in e.items() if k not in ("text", "content", "type", "kind", "role") and not isinstance(v, (list, dict))}
                print(f"\n[{kind}] {json.dumps(extra, ensure_ascii=False)}\n{str(text)[:3000]}")
            break
    else:
        dump(res)


def cmd_wait(a):
    c = client()
    deadline = time.time() + a.timeout
    last = None
    while time.time() < deadline:
        res = _entries(c, a.session)
        busy = res.get("running") or res.get("turnRunning") or res.get("activeWorkflowId") or res.get("status") in ("running", "RUNNING")
        last = res
        if not busy and a.settle_seconds:
            time.sleep(a.settle_seconds)
            res2 = _entries(c, a.session)
            if json.dumps(res2, sort_keys=True) == json.dumps(res, sort_keys=True):
                break
            last = res2
            continue
        if not busy:
            break
        time.sleep(1.5)
    a.raw = False
    cmd_show(argparse.Namespace(session=a.session, raw=a.raw))


def cmd_files(a):
    c = client()
    st, res = c.call("GET", f"/api/sessions/{a.session}/files")
    print(st); dump(res)


def cmd_cards(a):
    c = client()
    st, res = c.call("GET", f"/api/sessions/{a.session}/waiting-cards")
    print(st); dump(res, 20000)


def cmd_answer(a):
    """확인 카드에 답한다 — 화면의 승인/거절 단추와 같은 길(POST /decisions)."""
    c = client()
    body = json.loads(a.body) if a.body else {"confirmationId": a.card, "decision": a.decision or "approve"}
    st, res = c.call("POST", f"/api/sessions/{a.session}/decisions", body)
    print(st, json.dumps(res, ensure_ascii=False)[:3000])


def cmd_reply_question(a):
    """질문 카드(AskUserQuestion)에 글로 답한다."""
    c = client()
    st, res = c.call("POST", f"/api/sessions/{a.session}/answers", {"questionId": a.question, "answer": a.text})
    print(st, json.dumps(res, ensure_ascii=False)[:3000])


def cmd_get(a):
    c = client()
    st, res = c.call("GET", a.path)
    print(st); dump(res, 30000)


def cmd_post(a):
    c = client()
    st, res = c.call("POST", a.path, json.loads(a.body) if a.body else {})
    print(st); dump(res, 30000)


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("new"); s.add_argument("text"); s.set_defaults(fn=cmd_new)
    s = sub.add_parser("say"); s.add_argument("session"); s.add_argument("text"); s.set_defaults(fn=cmd_say)
    s = sub.add_parser("show"); s.add_argument("session"); s.add_argument("--raw", action="store_true"); s.set_defaults(fn=cmd_show)
    s = sub.add_parser("wait"); s.add_argument("session"); s.add_argument("--timeout", type=int, default=120)
    s.add_argument("--settle-seconds", type=float, default=2.0); s.set_defaults(fn=cmd_wait)
    s = sub.add_parser("files"); s.add_argument("session"); s.set_defaults(fn=cmd_files)
    s = sub.add_parser("cards"); s.add_argument("session"); s.set_defaults(fn=cmd_cards)
    s = sub.add_parser("answer"); s.add_argument("session"); s.add_argument("card"); s.add_argument("decision", nargs="?")
    s.add_argument("--body"); s.set_defaults(fn=cmd_answer)
    s = sub.add_parser("reply-question"); s.add_argument("session"); s.add_argument("question"); s.add_argument("text")
    s.set_defaults(fn=cmd_reply_question)
    s = sub.add_parser("get"); s.add_argument("path"); s.set_defaults(fn=cmd_get)
    s = sub.add_parser("post"); s.add_argument("path"); s.add_argument("body", nargs="?"); s.set_defaults(fn=cmd_post)
    a = ap.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
