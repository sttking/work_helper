"""
llm-bridge — quring-agent 가 부르는 Anthropic Messages API 의 자리에 서는 로컬 서버.
LLM API 키가 없는 동안, 들어온 요청을 파일 큐에 두고 Claude Code 세션(사람 또는 에이전트)이 답을 써 넣으면 그것을 돌려준다.

  python bridge.py serve [--port 8050] [--timeout 900]   서버 (http://127.0.0.1:8050/v1/messages)
  python bridge.py wait  [--timeout 3600]                 새 요청이 올 때까지 기다린다(요청 id 출력)
  python bridge.py pending                                답을 기다리는 요청 목록
  python bridge.py show <id> [--full]                     요청 내용(system·messages·tools) 보기
  python bridge.py reply <id> --text "..."                글로 답한다
  python bridge.py reply <id> --tool Name '{"a":1}' ...   도구 호출로 답한다 (여러 개 가능, --text 와 함께도 됨)
  python bridge.py reply <id> --file answer.json          content 배열(또는 {"content":[...]})을 파일로 준다
  python bridge.py drop <id> --reason "..."               요청을 오류로 끝낸다

자동 답: 연결 테스트의 토큰 표본·그림 탐침은 서버가 "OK" 로 바로 답한다 (사람이 볼 필요가 없다).
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import threading
import time
import uuid
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")   # Windows 콘솔(cp949) 대비

HERE = Path(__file__).resolve().parent
QUEUE = HERE / "queue"          # <id>.request.json 이 들어오고 <id>.response.json 이 답이다
DONE = HERE / "done"            # 처리한 쌍을 옮겨 둔다 (디버깅용, 지워도 된다)
MODEL_ID = "claude-opus-5-6"    # quring 이 현대 Claude 로 다루게 하는 이름 — 진짜 키로 바꿀 때 모델 이름을 바꿀 필요가 없다
CONTEXT_WINDOW = 200_000

AUTO_MARKERS = ("토큰 측정용 표본", "Reply with the single word OK.")


def _now() -> str:
    return datetime.now().strftime("%Y%m%d-%H%M%S")


def _write_json(path: Path, obj: Any) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, path)


def _read_json(path: Path) -> Any:
    return json.loads(path.read_text(encoding="utf-8"))


def _text_of(content: Any) -> str:
    if isinstance(content, str):
        return content
    out = []
    for block in content or []:
        if isinstance(block, dict):
            if block.get("type") == "text":
                out.append(block.get("text", ""))
            elif block.get("type") == "tool_result":
                inner = block.get("content")
                out.append(f"[tool_result {block.get('tool_use_id')}] {_text_of(inner) if not isinstance(inner, str) else inner}")
            elif block.get("type") == "image":
                out.append("[image]")
            elif block.get("type") == "tool_use":
                out.append(f"[tool_use {block.get('name')} {json.dumps(block.get('input'), ensure_ascii=False)}]")
    return "\n".join(out)


def _estimate_tokens(obj: Any) -> int:
    return max(1, len(json.dumps(obj, ensure_ascii=False)) // 3)


def _auto_answer(body: dict) -> str | None:
    """연결 테스트·능력 탐침에는 사람이 답할 필요가 없다."""
    msgs = body.get("messages") or []
    if len(msgs) != 1:
        return None
    text = _text_of(msgs[0].get("content"))
    if any(marker in text for marker in AUTO_MARKERS):
        return "OK"
    return None


# ---------- 응답 만들기 ----------

def _message(content: list[dict], model: str, input_tokens: int) -> dict:
    stop = "tool_use" if any(b.get("type") == "tool_use" for b in content) else "end_turn"
    return {
        "id": "msg_" + uuid.uuid4().hex[:24], "type": "message", "role": "assistant", "model": model,
        "content": content, "stop_reason": stop, "stop_sequence": None,
        "usage": {"input_tokens": input_tokens, "output_tokens": _estimate_tokens(content),
                  "cache_creation_input_tokens": 0, "cache_read_input_tokens": 0},
    }


def _sse(event: str, data: dict) -> bytes:
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n".encode("utf-8")


def _stream_events(msg: dict):
    head = dict(msg)
    content = head.pop("content")
    head["content"] = []
    head["stop_reason"] = None
    usage_out = head["usage"]["output_tokens"]
    head["usage"] = {**head["usage"], "output_tokens": 0}
    yield _sse("message_start", {"type": "message_start", "message": head})
    for i, block in enumerate(content):
        if block.get("type") == "text":
            yield _sse("content_block_start", {"type": "content_block_start", "index": i, "content_block": {"type": "text", "text": ""}})
            text = block.get("text", "")
            for j in range(0, len(text), 400):
                yield _sse("content_block_delta", {"type": "content_block_delta", "index": i,
                                                   "delta": {"type": "text_delta", "text": text[j:j + 400]}})
        elif block.get("type") == "tool_use":
            yield _sse("content_block_start", {"type": "content_block_start", "index": i,
                                               "content_block": {"type": "tool_use", "id": block["id"], "name": block["name"], "input": {}}})
            yield _sse("content_block_delta", {"type": "content_block_delta", "index": i,
                                               "delta": {"type": "input_json_delta", "partial_json": json.dumps(block.get("input", {}), ensure_ascii=False)}})
        yield _sse("content_block_stop", {"type": "content_block_stop", "index": i})
    yield _sse("message_delta", {"type": "message_delta", "delta": {"stop_reason": msg["stop_reason"], "stop_sequence": None},
                                 "usage": {"output_tokens": usage_out}})
    yield _sse("message_stop", {"type": "message_stop"})


def normalize_content(raw: Any) -> list[dict]:
    """reply 가 받은 것을 content 블록 배열로 — 문자열, 블록 목록, {"content": [...]} 모두 받는다."""
    if isinstance(raw, dict) and "content" in raw:
        raw = raw["content"]
    if isinstance(raw, str):
        return [{"type": "text", "text": raw}]
    blocks = []
    for b in raw:
        if isinstance(b, str):
            blocks.append({"type": "text", "text": b})
            continue
        b = dict(b)
        if b.get("type") == "tool_use":
            b.setdefault("id", "toolu_" + uuid.uuid4().hex[:24])
            b.setdefault("input", {})
        blocks.append(b)
    return blocks


# ---------- 서버 ----------

class Handler(BaseHTTPRequestHandler):
    server_version = "llm-bridge/1"
    timeout_s = 900

    def log_message(self, fmt, *args):  # noqa: N802
        sys.stderr.write("[bridge] %s %s\n" % (datetime.now().strftime("%H:%M:%S"), fmt % args))

    def _json(self, status: int, obj: Any) -> None:
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _error(self, status: int, etype: str, message: str) -> None:
        self._json(status, {"type": "error", "error": {"type": etype, "message": message}})

    def do_GET(self):  # noqa: N802
        path = self.path.split("?")[0].rstrip("/")
        if path == "/v1/models":
            self._json(200, {"data": [{"id": MODEL_ID, "type": "model", "display_name": "Claude Code bridge",
                                       "created_at": "2027-01-01T00:00:00Z", "max_input_tokens": CONTEXT_WINDOW}],
                             "has_more": False, "first_id": MODEL_ID, "last_id": MODEL_ID})
        elif path.startswith("/v1/models/"):
            name = path.rsplit("/", 1)[1]
            self._json(200, {"id": name, "type": "model", "display_name": name, "max_input_tokens": CONTEXT_WINDOW})
        elif path in ("", "/health"):
            self._json(200, {"ok": True, "pending": [p.stem.replace(".request", "") for p in QUEUE.glob("*.request.json")]})
        else:
            self._error(404, "not_found_error", "no such path")

    def do_POST(self):  # noqa: N802
        path = self.path.split("?")[0].rstrip("/")
        length = int(self.headers.get("Content-Length") or 0)
        try:
            body = json.loads(self.rfile.read(length) or b"{}")
        except Exception:
            return self._error(400, "invalid_request_error", "body is not JSON")
        if path == "/v1/messages/count_tokens":
            return self._json(200, {"input_tokens": _estimate_tokens(body)})
        if path != "/v1/messages":
            return self._error(404, "not_found_error", "no such path")

        model = body.get("model") or MODEL_ID
        stream = bool(body.get("stream"))
        input_tokens = _estimate_tokens({k: body.get(k) for k in ("system", "messages", "tools")})

        auto = _auto_answer(body)
        if auto is not None:
            self.log_message("auto-answer: %s", auto)
            return self._send(_message([{"type": "text", "text": auto}], model, input_tokens), stream)

        rid = f"{_now()}-{uuid.uuid4().hex[:6]}"
        req_path = QUEUE / f"{rid}.request.json"
        res_path = QUEUE / f"{rid}.response.json"
        _write_json(req_path, {"id": rid, "received_at": datetime.now().isoformat(timespec="seconds"), "stream": stream, "body": body})
        self.log_message("queued %s (%d msgs, %d tools) — waiting for reply", rid, len(body.get("messages") or []), len(body.get("tools") or []))

        deadline = time.time() + self.timeout_s
        while time.time() < deadline:
            if res_path.exists():
                try:
                    reply = _read_json(res_path)
                except Exception:
                    time.sleep(0.2)
                    continue
                DONE.mkdir(exist_ok=True)
                for p in (req_path, res_path):
                    try:
                        os.replace(p, DONE / p.name)
                    except OSError:
                        pass
                if reply.get("error"):
                    return self._error(529, "overloaded_error", str(reply["error"]))
                return self._send(_message(normalize_content(reply), model, input_tokens), stream)
            time.sleep(0.3)
        try:
            os.replace(req_path, DONE / req_path.name)
        except OSError:
            pass
        self.log_message("timeout %s", rid)
        return self._send(_message([{"type": "text", "text":
            "(llm-bridge) 답이 제 시간에 오지 않았습니다. Claude Code 세션이 브리지 큐를 보고 있는지 확인해 주세요."}], model, input_tokens), stream)

    def _send(self, msg: dict, stream: bool) -> None:
        if not stream:
            return self._json(200, msg)
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")
        self.end_headers()
        for chunk in _stream_events(msg):
            self.wfile.write(chunk)
            self.wfile.flush()


def serve(host: str, port: int, timeout: int) -> None:
    QUEUE.mkdir(exist_ok=True)
    DONE.mkdir(exist_ok=True)
    Handler.timeout_s = timeout
    httpd = ThreadingHTTPServer((host, port), Handler)
    httpd.daemon_threads = True
    print(f"[bridge] http://{host}:{port}/v1/messages  queue={QUEUE}  reply-timeout={timeout}s", file=sys.stderr, flush=True)
    httpd.serve_forever()


# ---------- CLI (Claude Code 가 쓰는 쪽) ----------

def _pending() -> list[Path]:
    return sorted(p for p in QUEUE.glob("*.request.json") if not (QUEUE / p.name.replace(".request", ".response")).exists())


def cmd_pending(_a) -> None:
    items = _pending()
    if not items:
        print("(none)")
        return
    for p in items:
        req = _read_json(p)
        body = req["body"]
        msgs = body.get("messages") or []
        last = msgs[-1] if msgs else {}
        preview = _text_of(last.get("content")).replace("\n", " ")[:160]
        print(f"{req['id']}  msgs={len(msgs)} tools={len(body.get('tools') or [])} stream={req.get('stream')}  last[{last.get('role')}]: {preview}")


def cmd_show(a) -> None:
    req = _read_json(QUEUE / f"{a.id}.request.json")
    body = req["body"]
    print(f"# request {req['id']}  received {req['received_at']}  model={body.get('model')} max_tokens={body.get('max_tokens')} stream={req.get('stream')}")
    if body.get("output_config"):
        print(f"# output_config: {json.dumps(body['output_config'], ensure_ascii=False)[:2000]}")
    if body.get("tool_choice"):
        print(f"# tool_choice: {json.dumps(body['tool_choice'], ensure_ascii=False)}")
    tools = body.get("tools") or []
    if tools:
        print(f"\n## tools ({len(tools)})")
        for t in tools:
            desc = (t.get("description") or "").replace("\n", " ")
            print(f"- {t['name']}: {desc if a.full else desc[:140]}")
            if a.full:
                print(f"    schema: {json.dumps(t.get('input_schema'), ensure_ascii=False)}")
    system = body.get("system")
    if system:
        text = _text_of(system) if not isinstance(system, str) else system
        print(f"\n## system ({len(text)} chars)")
        print(text if a.full else text[:a.system_chars] + ("\n…(truncated; --full 로 전부)" if len(text) > a.system_chars else ""))
    print(f"\n## messages ({len(body.get('messages') or [])})")
    for m in body.get("messages") or []:
        text = _text_of(m.get("content"))
        if not a.full and len(text) > a.message_chars:
            text = text[:a.message_chars] + f"\n…({len(text)} chars)"
        print(f"\n[{m.get('role')}]\n{text}")


def cmd_reply(a) -> None:
    req_path = QUEUE / f"{a.id}.request.json"
    if not req_path.exists():
        sys.exit(f"no pending request {a.id}")
    content: list[dict] = []
    if a.file:
        content = normalize_content(_read_json(Path(a.file)))
    if a.text:
        content.append({"type": "text", "text": a.text})
    if a.text_file:
        content.append({"type": "text", "text": Path(a.text_file).read_text(encoding="utf-8")})
    for name, raw in a.tool or []:
        try:
            args = json.loads(raw) if raw.strip() else {}
        except json.JSONDecodeError as e:
            sys.exit(f"tool {name}: input is not JSON: {e}")
        content.append({"type": "tool_use", "id": "toolu_" + uuid.uuid4().hex[:24], "name": name, "input": args})
    if not content:
        sys.exit("give --text, --text-file, --tool or --file")
    _write_json(QUEUE / f"{a.id}.response.json", {"content": content})
    print(f"replied {a.id}: {len(content)} block(s)")


def cmd_drop(a) -> None:
    _write_json(QUEUE / f"{a.id}.response.json", {"error": a.reason or "dropped"})
    print(f"dropped {a.id}")


def cmd_wait(a) -> None:
    QUEUE.mkdir(exist_ok=True)
    seen = {p.name for p in _pending()} if a.new_only else set()
    deadline = time.time() + a.timeout
    while time.time() < deadline:
        for p in _pending():
            if p.name not in seen:
                print(_read_json(p)["id"])
                return
        time.sleep(0.5)
    sys.exit(3)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("serve"); s.add_argument("--host", default="127.0.0.1"); s.add_argument("--port", type=int, default=8050)
    s.add_argument("--timeout", type=int, default=900, help="답을 기다리는 최대 초")
    s.set_defaults(fn=lambda a: serve(a.host, a.port, a.timeout))
    p = sub.add_parser("pending"); p.set_defaults(fn=cmd_pending)
    sh = sub.add_parser("show"); sh.add_argument("id"); sh.add_argument("--full", action="store_true")
    sh.add_argument("--system-chars", type=int, default=3000); sh.add_argument("--message-chars", type=int, default=4000)
    sh.set_defaults(fn=cmd_show)
    r = sub.add_parser("reply"); r.add_argument("id"); r.add_argument("--text"); r.add_argument("--text-file")
    r.add_argument("--tool", nargs=2, action="append", metavar=("NAME", "JSON")); r.add_argument("--file")
    r.set_defaults(fn=cmd_reply)
    d = sub.add_parser("drop"); d.add_argument("id"); d.add_argument("--reason"); d.set_defaults(fn=cmd_drop)
    w = sub.add_parser("wait"); w.add_argument("--timeout", type=int, default=3600); w.add_argument("--new-only", action="store_true")
    w.set_defaults(fn=cmd_wait)
    a = ap.parse_args()
    a.fn(a)


if __name__ == "__main__":
    main()
