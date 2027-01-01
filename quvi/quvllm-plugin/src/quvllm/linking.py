"""Linking readout (quvi#7169, #18): a request that lists positions in its prompt — one answer slot per candidate — and
carries a head is scored here, at every position, and its output is forced to spell the positions the head picks.

    {"positions": [offset, ...],
     "linking": {"threshold": 0.4,
                 "head": {"dim": 2880, "A": "<base64 float32, 2*dim>", "b": [b_needed, b_not],
                          "mean": "<b64 dim>", "scale": "<b64 dim>"}}}

p_i = softmax(A . ((h_i - mean) / scale) + b)[0], the probability that candidate i is needed: a slot has no label logits,
so the head alone scores it. The picked positions are those with p_i >= threshold, or the likeliest one when none reaches
it. The output is `quvllm/1 3=0.91,17=0.55` — each picked position's index in the order asked, then its probability, in
that order — then the end token; `skipped` when the positions could not be scored.

The reply grows with the picks, not with the candidates, and it is the whole answer: nothing stays on the box, so a
gateway in front and any number of servers behind it serve it alike. The marker tells the reply from text a server
without this processor wrote.
"""

import base64
import copy

import torch

from . import PROTOCOL_MARKER
from .decision import spell

# Two decimals: the picks are decided here at full precision, and the probabilities only go into quvi-data's records.
_DECIMALS = 2


def parse(spec) -> dict:
    """Raises ValueError on a malformed spec; vLLM turns that into HTTP 400."""
    if not isinstance(spec, dict):
        raise ValueError("linking must be an object")
    threshold = spec.get("threshold")
    if isinstance(threshold, bool) or not isinstance(threshold, (int, float)) or not 0.0 <= threshold <= 1.0:
        raise ValueError("linking.threshold must be a number in [0, 1]")
    head = spec.get("head")
    if not isinstance(head, dict):
        raise ValueError("linking.head must be an object")
    dim = head.get("dim")
    if isinstance(dim, bool) or not isinstance(dim, int) or dim <= 0:
        raise ValueError("linking.head.dim must be a positive integer")
    for key, n in (("A", 2 * dim), ("mean", dim), ("scale", dim)):
        if _count(head.get(key), key) != n:
            raise ValueError(f"linking.head.{key} must hold {n} float32 values")
    b = head.get("b")
    if not isinstance(b, list) or len(b) != 2 or not all(isinstance(x, (int, float)) and not isinstance(x, bool)
                                                         for x in b):
        raise ValueError("linking.head.b must hold two numbers")
    return spec


def _count(raw, key) -> int:
    if not isinstance(raw, str):
        raise ValueError(f"linking.head.{key} must be base64 float32")
    try:
        data = base64.b64decode(raw, validate=True)
    except Exception as e:
        raise ValueError(f"linking.head.{key} must be base64 float32") from e
    if len(data) % 4:
        raise ValueError(f"linking.head.{key} must be base64 float32")
    return len(data) // 4


def score(core, head: dict, rows: torch.Tensor) -> torch.Tensor | None:
    """p(needed) for each row of `rows` [n, dim]; None when the head is for another hidden size."""
    a, b, mean, scale = core.heads.get(head, 2, rows.device)
    if a.shape[1] != rows.shape[1]:
        return None
    z = ((rows.float() - mean) / scale) @ a.T + b
    return torch.softmax(z, dim=1)[:, 0]


def reply(probabilities: list[float], threshold: float) -> bytes:
    picked = [i for i, p in enumerate(probabilities) if p >= threshold]
    if not picked and probabilities:
        picked = [max(range(len(probabilities)), key=probabilities.__getitem__)]
    return PROTOCOL_MARKER + b" " + ",".join(f"{i}={probabilities[i]:.{_DECIMALS}f}" for i in picked).encode()


class LinkingReadout:
    """One linking request: reads its positions' scores at the answer slot, then spells the picks and ends."""

    def __init__(self, core, spec: dict, trace_id: str) -> None:
        self.core = core
        self.threshold = float(spec["threshold"])
        self.trace_id = trace_id
        self.waiting = False  # the adapter sets it: the prompt is still being computed, this row is not the answer slot
        self.hidden_done = False
        self.positions = None  # the request's PositionCapture, handed over by the adapter at the answer slot
        self.target: bytes | None = None
        self.out = b""
        self.seen = 0

    def take_hidden(self, hidden, row: int, rows: int) -> None:
        self.hidden_done = True  # the answer slot's own row is not scored; the positions are

    def take_positions(self, cap) -> None:
        if self.positions is None:
            self.positions = cap

    def _reply(self) -> bytes:
        cap = self.positions
        if cap is None:
            reason = "no_positions"  # the runner was not read this step
        elif cap.skipped:
            reason = cap.skipped
        else:
            probabilities = cap.probabilities()
            reason = None if probabilities is not None else "rows"
        if reason is not None:
            self.core.sink({"trace_id": self.trace_id, "event": "linking_skipped", "reason": reason})
            return b"skipped"
        text = reply(probabilities, self.threshold)
        self.core.sink({"trace_id": self.trace_id, "event": "linking", "positions": len(probabilities),
                        "picked": text.count(b"=")})
        return text

    def feed(self, new_ids) -> None:
        token_bytes = self.core.vocab.token_bytes
        for tid in new_ids:
            if 0 <= tid < len(token_bytes):
                self.out += token_bytes[tid]
        self.seen += len(new_ids)

    def fork(self) -> "LinkingReadout":
        # Forked after the answer slot has set `target`, so the copy only spells; `out` is bytes, so the copy's feed
        # leaves this one alone
        return copy.copy(self)

    def hold(self, drafts: tuple, trial: "LinkingReadout") -> None:
        pass  # nothing measured on a draft row

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        if self.waiting:
            return logits
        if self.target is None:
            self.target = self._reply()
        return spell(self.core, logits, self.target, self.out)

    def __call__(self, output_ids: list[int], logits: torch.Tensor) -> torch.Tensor:
        self.feed(output_ids[self.seen:])
        return self.apply(logits)
