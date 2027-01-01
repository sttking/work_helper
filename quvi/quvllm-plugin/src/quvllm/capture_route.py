"""`GET /quvllm/capture/{id}` on vLLM's API server: the hidden state a capture request wrote, for quvi to train a
decision head on (quvi#6828). Loaded with `vllm serve ... --middleware quvllm.capture_route.CaptureRoute`.

The engine process writes the file and the API server process reads it; both see the same directory in one
container. The answer is JSON `{"id", "dim", "h", "labelLogits"?, "positions"?}` with `h` as base64 little-endian float32
and, for a decision request, the raw label logits at the answer slot in label order. For a request that listed positions
(`positions`) it carries `{"dim", "tokens", "ends", "h"}`, `h` being one row per offset in the order asked. A read
removes the files, so captures do not pile up on the box. Every other path goes on to vLLM untouched.
"""

import base64
import json

import torch

from . import capture

_PREFIX = "/quvllm/capture/"


class CaptureRoute:
    def __init__(self, app) -> None:
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope.get("type") != "http" or not scope.get("path", "").startswith(_PREFIX):
            return await self.app(scope, receive, send)
        if scope.get("method") != "GET":
            return await _reply(send, 405, {"error": "GET only"})
        capture_id = scope["path"][len(_PREFIX):]
        if not capture.valid_id(capture_id):
            return await _reply(send, 400, {"error": "bad capture id"})
        path = capture.CAPTURE_DIR / f"{capture_id}.pt"
        pos_path = capture.CAPTURE_DIR / f"{capture_id}.pos.pt"
        if not path.is_file() and not pos_path.is_file():
            return await _reply(send, 404, {"error": "no such capture"})
        body = {"id": capture_id}
        if path.is_file():
            saved = torch.load(path, weights_only=True)
            h = saved["h"].to(torch.float32).contiguous()
            body.update(dim=int(h.shape[0]), h=_b64(h))
            if "label_logits" in saved:
                body["labelLogits"] = [float(v) for v in saved["label_logits"].tolist()]
            path.unlink(missing_ok=True)
        if pos_path.is_file():
            saved = torch.load(pos_path, weights_only=True)
            h = saved["h"].to(torch.float32).contiguous()
            body["positions"] = {"dim": int(h.shape[1]), "tokens": saved["tokens"].tolist(),
                                 "ends": saved["ends"].tolist(), "h": _b64(h)}
            pos_path.unlink(missing_ok=True)
        return await _reply(send, 200, body)


def _b64(h: torch.Tensor) -> str:
    return base64.b64encode(h.numpy().astype("<f4").tobytes()).decode()


async def _reply(send, status: int, obj: dict) -> None:
    data = json.dumps(obj).encode()
    await send({"type": "http.response.start", "status": status,
                "headers": [(b"content-type", b"application/json"), (b"content-length", str(len(data)).encode())]})
    await send({"type": "http.response.body", "body": data})
