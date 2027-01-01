"""Codex's provider for the two-instance test, beside Claude Code's (fake_anthropic.py). The real Codex runs; only the model is a script.

Codex signs in with a key here, so it asks api.openai.com; a person's ChatGPT login asks another host and is not played.
"""
import json
import ssl
import time

from fake_llm import plans, step_for, text_of

# The model Codex asks for by default runs its tools from a script of JavaScript, not by a call each.
MARK = "// step "


def as_chat(items):
    """The provider's items in the shape the script's reader knows."""
    out = []
    for i in items:
        kind = i.get("type")
        if kind == "message" and i.get("role") in ("user", "assistant"):
            out.append({"role": i["role"], "content": text_of(i)})
        elif kind == "custom_tool_call":
            name = i["input"].partition(MARK)[2].partition("\n")[0]
            # A script that only waits for the one before it is no step.
            out.append({"role": "assistant", "content": "", "tool_calls": [{"function": {"name": name}}] if name else []})
        elif kind in ("custom_tool_call_output", "function_call_output"):
            out.append({"role": "tool", "content": text_of({"content": i.get("output")})})
    return out


def script(step):
    name, args = step["tool"], step.get("args", {})
    if name == "Bash":
        done = (f"let r = await tools.exec_command({json.dumps({'cmd': args['command'], 'yield_time_ms': 30000})}); let out = r.output;\n"
                "while (r.session_id !== undefined && r.session_id !== null) { r = await tools.write_stdin({session_id: r.session_id, "
                "chars: '', yield_time_ms: 30000}); out += r.output; }\ntext(out);")
    else:
        done = f"const r = await tools.mcp__relay__{name}({json.dumps(args)}); text(JSON.stringify(r));"
    return f'// @exec: {{"yield_time_ms": 3600000}}\n{MARK}{name}\n{done}'


def respond(handler, body):
    items = as_chat(body["input"])
    step = step_for(items, {"Bash"})
    print(json.dumps({"codex": time.strftime("%H:%M:%S"),
                      "account": handler.headers.get("Authorization", "")[-9:], "plans": plans(items), "model": body.get("model"), "step": step,
                      "last": text_of(items[-1])[-160:] if items else ""}, ensure_ascii=False)[:600], flush=True)
    made = f"{time.time_ns()}"
    usage = {"input_tokens": 100, "output_tokens": 10, "total_tokens": 110, "input_tokens_details": {"cached_tokens": 0},
             "output_tokens_details": {"reasoning_tokens": 0}}
    handler.send_response(200)
    handler.send_header("Content-Type", "text/event-stream")
    handler.send_header("Connection", "close")
    handler.end_headers()
    handler.close_connection = True

    def send(kind, **data):
        handler.wfile.write(f"event: {kind}\ndata: {json.dumps({'type': kind, **data}, ensure_ascii=False)}\n\n".encode())
        handler.wfile.flush()

    try:
        send("response.created", response={"id": f"resp_{made}"})
        secs, call = float(step.get("secs", 0)), "tool" in step
        if secs or not call:
            message = {"type": "message", "role": "assistant", "id": f"msg_{made}", "content": []}
            send("response.output_item.added", output_index=0, item=message)
            said = ""
            for i in range(int(secs * 2)):
                said += f"t{i} "
                send("response.output_text.delta", item_id=message["id"], output_index=0, content_index=0, delta=f"t{i} ")
                time.sleep(0.5)
            if not call:
                said += step["text"]
                send("response.output_text.delta", item_id=message["id"], output_index=0, content_index=0, delta=step["text"])
            send("response.output_item.done", output_index=0, item={**message, "content": [{"type": "output_text", "text": said}]})
        if call:
            send("response.output_item.done", output_index=1, item={"type": "custom_tool_call", "id": f"ctc_{made}",
                 "call_id": f"call_{made}", "name": "exec", "input": script(step)})
        send("response.completed", response={"id": f"resp_{made}", "usage": usage})
    except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
        pass
