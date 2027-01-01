"""Prompt judge: a request's prompt is scored at its answer slot by a head over the served model's final hidden state of
the last prompt token, and when a label it blocks reaches its threshold, nothing is decoded — the output is forced to
spell the refusal marker, then the end token.

    {"kind": "PROMPT_JUDGE", "site": "PROMPT",
     "labels": ["PII", "INJECTION"], "thresholds": [0.5, 0.5], "enforce": [true, false],
     "head": {"dim": 2880, "A": "<base64 float32, K*dim>", "b": [..K], "mean": "<b64 dim>", "scale": "<b64 dim>"}}

p_k = sigmoid(A_k . ((h - mean) / scale) + b_k), one probability per label: a prompt can hold personal data and an
injection at once, so the labels are not exclusive. `enforce` is one flag per label (or one for all): a label it is false for
is only logged (measured), never refused.

The hidden state is that of the last prompt token, the one the model has read everything before; images and audio are
read there too, as the model's own encoders placed them in the prompt. A prompt the head cannot score (no hidden state
this step, a head of another width) is let through and the event says why: a rule never stops the call (quvi DR-I7).
"""

import copy
import math

import torch

from .decision import _floats, spell

MAX_LABELS = 8

# What the output spells when the prompt is refused. quvi-data reads it from the answer, its reasoning included (a model that
# starts inside its reasoning writes it there), and turns the call into a Guardrail refusal.
REFUSAL_PREFIX = "[quvllm:blocked "
REFUSAL_SUFFIX = "]"


def refusal(labels: list[str]) -> bytes:
    return (REFUSAL_PREFIX + ",".join(labels) + REFUSAL_SUFFIX).encode()


def parse(rule: dict) -> dict:
    """Raises ValueError on a malformed rule; vLLM turns that into HTTP 400."""
    labels = rule.get("labels")
    if (not isinstance(labels, list) or not 1 <= len(labels) <= MAX_LABELS
            or not all(isinstance(x, str) and x and x.replace("_", "").isalnum() for x in labels)
            or len(set(labels)) != len(labels)):
        raise ValueError(f"a PROMPT_JUDGE rule needs 1-{MAX_LABELS} distinct labels of letters, digits and _")
    thresholds = rule.get("thresholds")
    if (not isinstance(thresholds, list) or len(thresholds) != len(labels)
            or not all(isinstance(t, (int, float)) and not isinstance(t, bool) and 0.0 < t <= 1.0 for t in thresholds)):
        raise ValueError("PROMPT_JUDGE thresholds must hold one number in (0, 1] per label")
    enforce = rule.get("enforce", False)
    if isinstance(enforce, bool):
        enforce = [enforce] * len(labels)
    if not isinstance(enforce, list) or len(enforce) != len(labels) or not all(isinstance(e, bool) for e in enforce):
        raise ValueError("PROMPT_JUDGE enforce must be true, false or one of them per label")
    head = rule.get("head")
    if not isinstance(head, dict):
        raise ValueError("a PROMPT_JUDGE rule needs a head")
    dim = head.get("dim")
    if not isinstance(dim, int) or isinstance(dim, bool) or dim <= 0:
        raise ValueError("PROMPT_JUDGE head.dim must be a positive integer")
    for key, n in (("A", len(labels) * dim), ("mean", dim), ("scale", dim)):
        if len(_floats(head.get(key), key)) != n:
            raise ValueError(f"PROMPT_JUDGE head.{key} must hold {n} float32 values")
    b = head.get("b")
    if not isinstance(b, list) or len(b) != len(labels) or not all(isinstance(x, (int, float)) for x in b):
        raise ValueError("PROMPT_JUDGE head.b must hold one number per label")
    return {"labels": list(labels), "thresholds": [float(t) for t in thresholds],
            "enforce": enforce, "head": head}


class Judge:
    """One request's verdict, taken once at its answer slot."""

    def __init__(self, core, spec: dict, trace_id: str) -> None:
        self.core = core
        self.spec = spec
        self.trace_id = trace_id
        self.hidden = None
        self.decided = False
        self.target: bytes | None = None  # the refusal, once the verdict blocks
        self.out = b""

    def take(self, hidden, row: int, rows: int) -> None:
        if hidden is not None and hidden.dim() == 2 and hidden.shape[0] == rows and 0 <= row < rows:
            self.hidden = hidden[row].detach().float()

    def decide(self, device) -> None:
        self.decided = True
        labels = self.spec["labels"]
        if self.hidden is None:
            self._event(None, [], [], "no_hidden")
            return
        a, b, mean, scale = self.core.heads.get(self.spec["head"], len(labels), device)
        if a.shape[1] != self.hidden.shape[0]:
            self._event(None, [], [], "dim")
            return
        z = a @ ((self.hidden.to(device) - mean) / scale) + b
        probs = [1.0 / (1.0 + math.exp(-float(v))) for v in z]
        hit = [l for l, p, t in zip(labels, probs, self.spec["thresholds"]) if p >= t]
        refused = [l for l in hit if self.spec["enforce"][labels.index(l)]]
        self._event(probs, hit, refused)
        if refused:
            self.target = refusal(refused)

    def _event(self, probs, hit, refused, skipped=None) -> None:
        # Scores and label names only: never a token of the prompt
        event = {"trace_id": self.trace_id, "event": "judge", "labels": self.spec["labels"],
                 "enforce": self.spec["enforce"]}
        if skipped:
            event["skipped"] = skipped
        else:
            event["probs"] = [round(p, 4) for p in probs]
            event["hit"] = hit
            event["blocked"] = refused
        self.core.sink(event)

    def feed(self, data: bytes) -> None:
        if self.target is not None:
            self.out += data

    def spell(self, logits: torch.Tensor) -> torch.Tensor:
        return spell(self.core, logits, self.target, self.out)

    def fork(self) -> "Judge":
        return copy.copy(self)  # `out` is bytes, so feeding the copy leaves this one alone
