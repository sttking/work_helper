"""Claude Code's provider for the two-instance test: the proxy its container reaches the provider through, which answers as the
provider itself. The real Claude Code runs; only the model is a script - the same `PLAN` as fake_llm.py's.

`tls/` holds a certificate made for one run; the container's image trusts its authority. Nothing leaves this process.
"""
import json
import ssl
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from fake_codex import respond
from fake_llm import plans, step_for, text_of

TLS = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
RELAY = "mcp__relay__"


def as_chat(messages):
    """The provider's messages in the shape the script's reader knows."""
    out = []
    for m in messages:
        blocks = m["content"] if isinstance(m["content"], list) else [{"type": "text", "text": m["content"]}]
        texts = []
        for b in blocks:
            if b["type"] == "text":
                texts.append(b["text"])
            elif b["type"] == "tool_result":
                out.append({"role": "tool", "content": text_of({"content": b.get("content")})})
        if m["role"] == "user":
            out += [{"role": "user", "content": t} for t in texts]
        else:
            calls = [{"function": {"name": b["name"].removeprefix(RELAY)}} for b in blocks if b["type"] == "tool_use"]
            # A tool looked up is no step of the script.
            out.append({"role": "assistant", "content": "\n".join(texts),
                        "tool_calls": [c for c in calls if c["function"]["name"] != "ToolSearch"]})
    return out


def as_own(step, offered):
    """The step's tool as Claude Code has it."""
    name, args = step["tool"], dict(step.get("args", {}))
    if name == "Bash" and name in offered:
        seconds = args.pop("timeoutSeconds", None)
        return name, {**args, **({"timeout": seconds * 1000} if seconds else {})}
    if name == "AskUserQuestion" and name in offered:
        return name, {"questions": [{"multiSelect": False, **q, "options": [{"description": o["label"], **o} for o in q.get("options") or [
            {"label": "yes"}, {"label": "no"}]]} for q in args["questions"]]}
    if name not in offered and RELAY + name in offered:
        name = RELAY + name
    if name not in offered and "ToolSearch" in offered:
        return "ToolSearch", {"query": f"select:{RELAY}{name}", "max_results": 1}
    return name, args


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def do_CONNECT(self):
        self.send_response(200, "Connection established")
        self.end_headers()
        self.wfile.flush()
        self.connection = TLS.wrap_socket(self.connection, server_side=True)
        self.rfile, self.wfile = self.connection.makefile("rb"), self.connection.makefile("wb")
        self.close_connection = False

    def _json(self, body, status=200):
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)
        self.wfile.flush()

    def do_GET(self):
        self._json({"type": "error", "error": {"type": "not_found_error", "message": "not here"}}, 404)

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}"
        path = self.path.split("?")[0]
        body = json.loads(raw) if raw[:1] == b"{" else {}
        if path.endswith("/v1/responses"):
            respond(self, body)
            return
        if path.endswith("/count_tokens"):
            self._json({"input_tokens": 100})
            return
        if not path.endswith("/v1/messages"):
            self._json({})
            return
        offered = {t.get("name") for t in body.get("tools") or []}
        messages = as_chat(body["messages"])
        # A call without the shell is not the turn's own (a title, a summary).
        step = step_for(messages, offered) if "Bash" in offered else {"text": "ok", "secs": 0}
        print(json.dumps({"claude": time.strftime("%H:%M:%S"),
                          "account": self.headers.get("Authorization", "")[-9:], "plans": plans(messages), "stream": bool(body.get("stream")), "tools": len(offered), "step": step,
                          "last": text_of(messages[-1])[-160:] if messages else ""}, ensure_ascii=False)[:600], flush=True)
        call = as_own(step, offered) if "tool" in step else None
        usage = {"input_tokens": 100, "output_tokens": 10, "cache_creation_input_tokens": 0, "cache_read_input_tokens": 0}
        base = {"id": f"msg_{time.time_ns()}", "type": "message", "role": "assistant", "model": body.get("model"), "content": [],
                "stop_reason": None, "stop_sequence": None, "usage": usage}
        used = {"type": "tool_use", "id": f"toolu_{time.time_ns()}", "name": call[0], "input": {}} if call else None
        end = "tool_use" if call else "end_turn"
        if not body.get("stream"):
            content = [{**used, "input": call[1]}] if call else [{"type": "text", "text": step.get("text", "")}]
            self._json({**base, "content": content, "stop_reason": end})
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True

        def send(kind, **data):
            self.wfile.write(f"event: {kind}\ndata: {json.dumps({'type': kind, **data}, ensure_ascii=False)}\n\n".encode())
            self.wfile.flush()

        def text(words):
            send("content_block_delta", index=0, delta={"type": "text_delta", "text": words})

        try:
            send("message_start", message=base)
            secs, index = float(step.get("secs", 0)), 0
            if secs or not call:
                send("content_block_start", index=0, content_block={"type": "text", "text": ""})
                for i in range(int(secs * 2)):
                    text(f"t{i} ")
                    time.sleep(0.5)
                if not call:
                    text(step["text"])
                send("content_block_stop", index=0)
                index = 1
            if call:
                send("content_block_start", index=index, content_block=used)
                send("content_block_delta", index=index, delta={"type": "input_json_delta", "partial_json": json.dumps(call[1], ensure_ascii=False)})
                send("content_block_stop", index=index)
            send("message_delta", delta={"stop_reason": end, "stop_sequence": None}, usage=usage)
            send("message_stop")
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass


if __name__ == "__main__":
    tls = Path(__file__).resolve().parent / "tls"
    TLS.load_cert_chain(tls / "leaf.pem", tls / "leaf.key")
    print("the providers are played here", flush=True)
    ThreadingHTTPServer(("0.0.0.0", int(sys.argv[1]) if len(sys.argv) > 1 else 8001), Handler).serve_forever()
