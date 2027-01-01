"""Hidden-state capture for decision heads (quvi#6828): a request asks for the final hidden state at its first sampled
position, and the processor writes that row to a file, to train a head on later.

The logits processor sees logits, not hidden states, so `install` wraps vLLM's model-side `LogitsProcessor.forward`
and keeps a reference to the batch's hidden states; the adapter reads the request's row from it in the same step,
before the next forward reuses the buffer. Imports torch but nothing from vLLM — the adapter passes the class in.
"""

import copy
import logging
import os
import re
from pathlib import Path

import torch

logger = logging.getLogger("vllm.quvllm")

# Written only when this directory exists: a box opts in by mounting it, so there is no setting and a box that has
# not mounted it writes nothing.
CAPTURE_DIR = Path("/var/lib/quvllm/capture")

_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,200}$")

_last_hidden: torch.Tensor | None = None
_ready_rows: frozenset[int] | None = None
_step_positions: dict = {}


def install(logits_processor_cls) -> None:
    """Wraps `logits_processor_cls.forward(lm_head, hidden_states, ...)` once per process."""
    if getattr(logits_processor_cls.forward, "_quvllm_capture", False):
        return
    original = logits_processor_cls.forward

    def forward(self, lm_head, hidden_states, *args, **kwargs):
        global _last_hidden
        _last_hidden = hidden_states
        return original(self, lm_head, hidden_states, *args, **kwargs)

    forward._quvllm_capture = True
    logits_processor_cls.forward = forward


def last_hidden() -> torch.Tensor | None:
    return _last_hidden


def set_ready_rows(rows: frozenset[int] | None) -> None:
    global _ready_rows
    _ready_rows = rows


def ready_rows() -> frozenset[int] | None:
    """The batch rows of this step whose request has computed its whole prompt, so the row is the answer slot. vLLM
    runs the logits processors for a request whose prompt is still being computed in chunks as well, and that row is
    mid-prompt. None when nothing reported this step (the runner was not wrapped): every row counts, as before."""
    return _ready_rows


def set_step_positions(by_row: dict) -> None:
    global _step_positions
    _step_positions = by_row


def step_positions() -> dict:
    """This step's batch rows of the requests that listed positions → their PositionCapture (V1 runner)."""
    return _step_positions


def valid_id(capture_id) -> bool:
    return isinstance(capture_id, str) and bool(_ID.match(capture_id))


class DecisionCapture:
    """A request that asks for its hidden state. It changes no logits; `capture` writes its row once."""

    def __init__(self, capture_id: str, sink, enabled: bool) -> None:
        self.capture_id = capture_id
        self.sink = sink
        self.enabled = enabled  # only the first device writes, as only it logs
        self.done = False
        self.seen = 0

    def capture(self, hidden: torch.Tensor | None, row: int, rows: int, label_logits: list[float] | None = None) -> None:
        if self.done:
            return
        self.done = True
        if not self.enabled:
            return
        # The rows of the hidden states the logits came from are the batch's rows only when the two counts agree
        if hidden is None or hidden.dim() != 2 or hidden.shape[0] != rows or not 0 <= row < rows:
            self.sink({"trace_id": self.capture_id, "event": "capture_skipped", "reason": "rows"})
            return
        if not CAPTURE_DIR.is_dir():
            self.sink({"trace_id": self.capture_id, "event": "capture_skipped", "reason": "no_dir"})
            return
        h = hidden[row].detach().float().cpu()
        path = CAPTURE_DIR / f"{self.capture_id}.pt"
        tmp = path.with_suffix(".pt.part")
        saved = {"id": self.capture_id, "h": h}
        if label_logits is not None:
            saved["label_logits"] = torch.tensor(label_logits, dtype=torch.float64)
        torch.save(saved, tmp)
        os.replace(tmp, path)
        self.sink({"trace_id": self.capture_id, "event": "capture", "hidden": int(h.shape[0])})

    def take_hidden(self, hidden, row: int, rows: int) -> None:
        self.capture(hidden, row, rows)

    @property
    def hidden_done(self) -> bool:
        return self.done

    # The penalty interface both adapters call: a capture leaves every row alone.
    def feed(self, new_ids) -> None:
        self.seen += len(new_ids)

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        return logits

    def fork(self) -> "DecisionCapture":
        return copy.copy(self)

    def hold(self, drafts: tuple, trial: "DecisionCapture") -> None:
        pass

    def __call__(self, output_ids: list[int], logits: torch.Tensor) -> torch.Tensor:
        self.feed(output_ids[self.seen:])
        return logits
