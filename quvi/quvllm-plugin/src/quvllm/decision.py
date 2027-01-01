"""Decision readout (quvi#6828): the request's answer slot is scored with a decision head over the served model's final
hidden state, and the output is forced to spell the choice probabilities.

    {"decision": {"labels": ["A", "B", "C"],
                  "head": {"dim": 2880, "A": "<base64 float32, K*dim>", "b": [..K], "mean": "<b64 dim>",
                           "scale": "<b64 dim>"}},
     "capture": "<optional id>"}

z_k = logit(label_k) + A_k . ((h - mean) / scale) + b_k, softmax over the K labels. Without `head` the scores are the
label logits alone (the untrained head). The output is `A=0.1234,B=0.8213,C=0.0553` in label order, then the end
token: probabilities travel as text, so no server-wide logprobs mode is needed and any gateway passes them.
"""

import base64
import copy
import hashlib
import json

import torch

from .capture import DecisionCapture

# Probabilities as text with this many decimals; quvi parses them back.
_DECIMALS = 4


def parse(spec) -> dict:
    """Raises ValueError on a malformed spec; vLLM turns that into HTTP 400."""
    if not isinstance(spec, dict):
        raise ValueError("decision must be an object")
    labels = spec.get("labels")
    if not isinstance(labels, list) or not 2 <= len(labels) <= 32 or not all(isinstance(x, str) and x for x in labels):
        raise ValueError("decision.labels must be 2-32 non-empty strings")
    if len(set(labels)) != len(labels) or any(c in x for x in labels for c in "=,"):
        raise ValueError("decision.labels must be distinct and contain no '=' or ','")
    head = spec.get("head")
    if head is not None:
        if not isinstance(head, dict):
            raise ValueError("decision.head must be an object")
        dim = head.get("dim")
        if not isinstance(dim, int) or dim <= 0:
            raise ValueError("decision.head.dim must be a positive integer")
        for key, n in (("A", len(labels) * dim), ("mean", dim), ("scale", dim)):
            if len(_floats(head.get(key), key)) != n:
                raise ValueError(f"decision.head.{key} must hold {n} float32 values")
        b = head.get("b")
        if not isinstance(b, list) or len(b) != len(labels):
            raise ValueError("decision.head.b must hold one number per label")
    return spec


def _floats(raw, key) -> bytes:
    if not isinstance(raw, str):
        raise ValueError(f"decision.head.{key} must be base64 float32")
    try:
        data = base64.b64decode(raw, validate=True)
    except Exception as e:
        raise ValueError(f"decision.head.{key} must be base64 float32") from e
    if len(data) % 4:
        raise ValueError(f"decision.head.{key} must be base64 float32")
    return data[::4]  # one entry per float32; the caller checks the count


def _tensor(raw: str, device) -> torch.Tensor:
    return torch.frombuffer(bytearray(base64.b64decode(raw)), dtype=torch.float32).to(device)


def spell(core, logits: torch.Tensor, target: bytes, out: bytes) -> torch.Tensor:
    """Forces the row toward the next bytes of `target` after `out` has been written, then the end token."""
    if target.startswith(out) and out != target:
        allowed = core.vocab.prefix_ids(target[len(out):])
    elif out.startswith(target):
        allowed = [core.eos_id] if core.eos_id is not None else []
    else:
        allowed = []
    if allowed:
        keep = torch.tensor(allowed, dtype=torch.long, device=logits.device)
        kept = logits[keep].clone()
        logits.fill_(float("-inf"))
        logits[keep] = kept
    return logits


class HeadCache:
    """Decoded heads by content hash: one decode per head per process, whatever the request count."""

    def __init__(self, limit: int = 32) -> None:
        self._heads: dict[str, tuple] = {}
        self._limit = limit

    def get(self, head: dict, k: int, device):
        key = hashlib.sha256(json.dumps(head, sort_keys=True).encode()).hexdigest()
        hit = self._heads.get(key)
        if hit is None:
            dim = head["dim"]
            hit = (_tensor(head["A"], device).reshape(k, dim), torch.tensor(head["b"], dtype=torch.float32,
                   device=device), _tensor(head["mean"], device), _tensor(head["scale"], device).clamp_min(1e-6))
            if len(self._heads) >= self._limit:
                self._heads.pop(next(iter(self._heads)))
            self._heads[key] = hit
        return hit


class DecisionReadout:
    """One decision request: scores its answer slot once, then spells the probabilities and ends."""

    def __init__(self, core, spec: dict, capture_id: str) -> None:
        self.core = core
        self.labels = spec["labels"]
        self.head = spec.get("head")
        # A label that is not one token cannot be scored. Raising here would fail the engine step, so the request
        # answers "skipped" instead and quvi-data falls back to generation.
        self.label_ids = [core.vocab.single_token_id(x.encode()) for x in self.labels]
        self.capture = DecisionCapture(capture_id, core.sink, core.sink.enabled) if capture_id else None
        self.waiting = False  # the adapter sets it: the prompt is still being computed, this row is not the answer slot
        self.hidden = None
        self.hidden_done = False
        self._hidden_all = None
        self._row = self._rows = None
        self.target: bytes | None = None
        self.out = b""
        self.seen = 0

    def take_hidden(self, hidden, row: int, rows: int) -> None:
        if self.hidden_done:
            return
        self.hidden_done = True
        if hidden is not None and hidden.dim() == 2 and hidden.shape[0] == rows and 0 <= row < rows:
            self.hidden = hidden[row].detach().float()
        # the capture is written when the answer slot is scored, so it can carry the label logits seen there
        self._hidden_all, self._row, self._rows = hidden, row, rows

    def _write_capture(self, label_logits: list[float] | None) -> None:
        if self.capture is not None and not self.capture.done:
            self.capture.capture(self._hidden_all, self._row if self._row is not None else -1, self._rows or 0,
                                 label_logits)

    def _score(self, logits: torch.Tensor) -> list[float]:
        if any(i is None for i in self.label_ids):
            self.core.sink({"event": "decision_skipped", "reason": "label_not_one_token"})
            self._write_capture(None)
            return []
        ids = torch.tensor(self.label_ids, dtype=torch.long, device=logits.device)
        z = logits[ids].float()
        # the raw label logits are the fixed W0.h term a head is trained against: the spelled probabilities are rounded
        self._write_capture(z.double().tolist())
        if self.head is not None:
            if self.hidden is None:
                # Without the hidden state the head cannot apply; say so rather than answer with the untrained scores
                self.core.sink({"event": "decision_skipped", "reason": "no_hidden"})
                return []
            a, b, mean, scale = self.core.heads.get(self.head, len(self.labels), logits.device)
            if a.shape[1] != self.hidden.shape[0]:
                self.core.sink({"event": "decision_skipped", "reason": "dim"})
                return []
            z = z + a @ ((self.hidden.to(logits.device) - mean) / scale) + b
        return torch.softmax(z, dim=0).tolist()

    def feed(self, new_ids) -> None:
        token_bytes = self.core.vocab.token_bytes
        for tid in new_ids:
            if 0 <= tid < len(token_bytes):
                self.out += token_bytes[tid]
        self.seen += len(new_ids)

    def fork(self) -> "DecisionReadout":
        # Forked after the answer slot has set `target`, so the copy only spells; `out` is bytes, so the copy's feed
        # leaves this one alone
        return copy.copy(self)

    def hold(self, drafts: tuple, trial: "DecisionReadout") -> None:
        pass  # nothing measured on a draft row

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        if self.waiting:
            return logits
        if self.target is None:
            probs = self._score(logits)
            text = ",".join(f"{l}={p:.{_DECIMALS}f}" for l, p in zip(self.labels, probs)) if probs else "skipped"
            self.target = text.encode()
        return spell(self.core, logits, self.target, self.out)

    def __call__(self, output_ids: list[int], logits: torch.Tensor) -> torch.Tensor:
        self.feed(output_ids[self.seen:])
        return self.apply(logits)
