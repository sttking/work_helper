"""An OpenAI-compatible chat server that plays a script instead of a model, for the native loop of the two-instance test.

The person's message carries the script: `PLAN [step, ...]` (JSON). One model call plays one step; the step is the number
of steps already played since that message, which the call's own history tells, so the server keeps no state and any
instance may ask it. Steps:
  {"tool": NAME, "args": {...}, "secs": N}   call a tool, after thinking aloud for N seconds when it is there
  {"text": "...", "secs": N}      stream the text over N seconds and end the turn
After the last step the turn ends with a line that repeats what people said while it ran: `heard: a | b`.
A turn the server continues after a cut has no PLAN of its own; it ends at once with `continued`.
"""
import json
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

LOAD = "LoadTools"
CONTINUED = re.compile(r"\[자동\]|\[Automatic\]")


def text_of(message):
    content = message.get("content")
    if isinstance(content, list):
        return "\n".join(p.get("text", "") for p in content if isinstance(p, dict))
    return content or ""


def plan_in(text):
    # A session that another one opened may read that one's words as well: its own plan is the one marked SUBPLAN, which
    # is escaped, so no JSON, where it stands inside the other's.
    # The words may carry other plans, of cards that wait or of triggers: the person's own holds the most text.
    for mark in ("SUBPLAN [", "PLAN ["):
        plans = []
        for found in re.finditer(re.escape(mark), text):
            try:
                plan, length = json.JSONDecoder().raw_decode(text[found.end() - 1:])
                plans.append((length, plan))
            except ValueError:
                continue
        if plans:
            return max(plans, key=lambda p: p[0])[1]
    return None


def saw(messages):
    """What the last command answered: the screen's entries do not carry a command's output."""
    out = [text_of(m) for m in messages if m.get("role") == "tool"]
    return " | saw: " + " ".join(out[-1].split())[-300:] if out else ""


def step_for(messages, offered):
    start, plan = -1, None
    for i, m in enumerate(messages):
        if m.get("role") != "user":
            continue
        text = text_of(m)
        found = plan_in(text)
        # Cut before its process had a record, a conversation starts anew with all that was said before in front of the words that continue it:
        # the plan in there is the past.
        again = [m.start() for m in CONTINUED.finditer(text)]
        if found is not None and (not again or again[-1] < text.rindex("PLAN [")):
            start, plan = i, found
        elif again:
            start, plan = i, [{"text": "continued", "secs": 1}]
    if plan is None:
        return {"text": "ok", "secs": 0}
    after = messages[start + 1:]
    calls = [c["function"]["name"] for m in after if m.get("role") == "assistant" for c in m.get("tool_calls") or []]
    played = sum(1 for name in calls if name != LOAD)
    if played < len(plan):
        step = plan[played]
        if "text" in step:
            return {**step, "text": step["text"] + saw(after)}
        # Most tools stand in the prompt by name only, until the model asks for them.
        if "tool" in step and step["tool"] not in offered and LOAD in offered and (not calls or calls[-1] != LOAD):
            return {"tool": LOAD, "args": {"names": [step["tool"]]}}
        return step
    heard = [" ".join(text_of(m).split())[-1500:] for m in after if m.get("role") == "user"]
    return {"text": "finished; heard: " + " | ".join(heard) + saw(after), "secs": 0}


def plans(messages):
    """How many scripts of the person's the call carries: a session taken up again still has the ones before."""
    return sum(1 for m in messages if m.get("role") == "user" and plan_in(text_of(m)) is not None)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def _json(self, body):
        raw = json.dumps(body).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        self._json({"object": "list", "data": [{"id": "script", "object": "model", "max_model_len": 200000}]})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        if not self.path.endswith("/chat/completions"):
            self._json({"count": 100, "max_model_len": 200000, "tokens": []})
            return
        messages = body.get("messages", [])
        # A call without tools is not the turn's own (a title, follow-up questions).
        offered = {t.get("function", {}).get("name") for t in body.get("tools") or []}
        step = step_for(messages, offered) if offered else {"text": "ok", "secs": 0}
        print(json.dumps({"stream": bool(body.get("stream")), "tools": len(body.get("tools") or []),
                          "messages": len(messages), "step": step,
                          "last": text_of(messages[-1])[-160:] if messages else ""}, ensure_ascii=False)[:600], flush=True)
        call = None
        if "tool" in step:
            call = {"id": f"call_{time.time_ns()}", "type": "function",
                    "function": {"name": step["tool"], "arguments": json.dumps(step.get("args", {}), ensure_ascii=False)}}
        usage = {"prompt_tokens": 100, "completion_tokens": 10, "total_tokens": 110}
        base = {"id": "x", "created": int(time.time()), "model": body.get("model", "script")}
        if not body.get("stream"):
            message = {"role": "assistant", "content": step.get("text")}
            if call:
                message["tool_calls"] = [call]
            self._json({**base, "object": "chat.completion", "usage": usage, "choices": [
                {"index": 0, "message": message, "finish_reason": "tool_calls" if call else "stop"}]})
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True

        def send(delta, finish=None, **more):
            frame = {**base, "object": "chat.completion.chunk", **more,
                     "choices": [{"index": 0, "delta": delta, "finish_reason": finish}]}
            self.wfile.write(b"data: " + json.dumps(frame, ensure_ascii=False).encode() + b"\n\n")
            self.wfile.flush()

        try:
            secs = float(step.get("secs", 0))
            for i in range(int(secs * 2)):
                send({"content": f"t{i} "})
                time.sleep(0.5)
            if call:
                send({"role": "assistant", "tool_calls": [{"index": 0, **call}]})
                send({}, "tool_calls", usage=usage)
            else:
                send({"content": step["text"]})
                send({}, "stop", usage=usage)
            self.wfile.write(b"data: [DONE]\n\n")
        except (BrokenPipeError, ConnectionResetError):
            pass


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", int(sys.argv[1]) if len(sys.argv) > 1 else 8000), Handler).serve_forever()
