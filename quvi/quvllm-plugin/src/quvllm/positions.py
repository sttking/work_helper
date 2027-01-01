"""Hidden states at chosen prompt positions (quvi#7169): a request lists byte offsets into its prompt, and the final
hidden state at the token that ends each offset is read — scored by the request's linking head (`linking`), or written
under its capture id to train that head. Imports torch but nothing from vLLM — the adapter passes the runner class in.

The logits processor sees only the rows vLLM samples, which for a prompt is its last token. The model runner keeps the
whole step's hidden states until `sample_tokens` consumes them, so `install` wraps that method and reads the rows of
the requests that asked, before the sampler runs. Nothing here changes a logit or fails a step: anything unexpected
becomes a `capture_skipped` event and the request is served as if it had not asked.

The same wrap tells the adapters which rows are an answer slot: a request whose prompt is computed in several chunks
(a long prompt, or a step whose token budget other requests used up) is also handed to the logits processors on the
steps before its last chunk, and a capture or decision taken there reads the middle of the prompt.
"""

import logging
import os
from bisect import bisect_left

import torch

from . import PAYLOAD_KEY, capture, linking, payload as payload_mod

logger = logging.getLogger("vllm.quvllm")


def token_ends(prompt_ids, token_bytes: list[bytes]) -> list[int]:
    """Byte offset at which each prompt token ends."""
    ends: list[int] = []
    total = 0
    for tid in prompt_ids:
        total += len(token_bytes[tid]) if 0 <= tid < len(token_bytes) else 0
        ends.append(total)
    return ends


def locate(offsets, ends: list[int]) -> list[int] | None:
    """The token that holds the last byte before each offset — the first one ending at or after it. A token that
    straddles an offset is read whole, and the written `ends` tell the caller. None when an offset is past the prompt."""
    out = []
    for o in offsets:
        i = bisect_left(ends, o)
        if i >= len(ends):
            return None
        out.append(i)
    return out


class PositionCapture:
    """One request's positions: collects them over the steps its prompt is computed in — as rows to write once under
    the capture id, or, with a linking head, as scores, so no row outlives its step."""

    def __init__(self, capture_id: str, tokens: list[int], ends: list[int], sink, enabled: bool, core=None,
                 head: dict | None = None, skipped: str | None = None) -> None:
        self.capture_id = capture_id
        self.tokens = tokens  # one per requested offset, in the order asked; may repeat
        self.ends = [ends[t] for t in tokens]
        self.sink = sink
        self.enabled = enabled
        self.core = core
        self.head = head
        self.rows: dict[int, torch.Tensor] = {}
        self.scores: dict[int, float] = {}
        self.skipped = skipped  # why the positions cannot be read; set, nothing is read
        self.done = skipped is not None

    def take(self, hidden: torch.Tensor, first_row: int, computed: int, scheduled: int) -> None:
        """`hidden[first_row:first_row + scheduled]` are the request's tokens `computed ..` of this step."""
        if self.done:
            return
        have = self.scores if self.head is not None else self.rows
        wanted = [t for t in set(self.tokens) - have.keys()
                  if computed <= t < computed + scheduled and 0 <= first_row + t - computed < hidden.shape[0]]
        if wanted:
            rows = hidden[torch.tensor([first_row + t - computed for t in wanted], device=hidden.device)].detach()
            if self.head is not None:
                p = linking.score(self.core, self.head, rows)
                if p is None:
                    self.skipped, self.done = "dim", True
                    return
                self.scores.update(zip(wanted, p.tolist()))
            if self.capture_id:
                self.rows.update(zip(wanted, rows.float().cpu()))
        if len(have) == len(set(self.tokens)):
            self.done = True
            if self.capture_id:
                self._write()

    def probabilities(self) -> list[float] | None:
        """p(needed) per requested offset, in the order asked; None until every position is scored."""
        if self.head is None or not self.done or self.skipped:
            return None
        return [self.scores[t] for t in self.tokens]

    def _write(self) -> None:
        if not self.enabled:
            return
        if not capture.CAPTURE_DIR.is_dir():
            self.sink({"trace_id": self.capture_id, "event": "capture_skipped", "reason": "no_dir"})
            return
        h = torch.stack([self.rows[t] for t in self.tokens])
        path = capture.CAPTURE_DIR / f"{self.capture_id}.pos.pt"
        tmp = path.with_suffix(".pt.part")
        torch.save({"id": self.capture_id, "h": h, "tokens": torch.tensor(self.tokens, dtype=torch.long),
                    "ends": torch.tensor(self.ends, dtype=torch.long)}, tmp)
        os.replace(tmp, path)
        self.sink({"trace_id": self.capture_id, "event": "capture_positions", "positions": len(self.tokens),
                   "hidden": int(h.shape[1])})


class PositionWatcher:
    def __init__(self, core) -> None:
        self.core = core
        self.requests: dict[str, PositionCapture | None] = {}  # request id -> its capture; None = did not ask

    def step(self, runner) -> None:
        capture.set_ready_rows(None)
        capture.set_step_positions({})
        state = getattr(runner, "execute_model_state", None)
        sched = getattr(state, "scheduler_output", None)
        if sched is None:
            return
        hidden = getattr(state, "hidden_states", None)
        if not isinstance(hidden, torch.Tensor) or hidden.dim() != 2:
            hidden = None
        scheduled = sched.num_scheduled_tokens
        for req_id in getattr(sched, "finished_req_ids", ()) or ():
            self.requests.pop(req_id, None)
        ready = set()
        by_row = {}
        offset = 0
        # The step's tokens are laid out request after request in the input batch's order, which is also the row order
        # of the logits the processors see.
        for row, req_id in enumerate(runner.input_batch.req_ids):
            n = scheduled.get(req_id, 0)
            req = runner.requests.get(req_id)
            if req is None or req.num_computed_tokens + n >= getattr(req, "num_prompt_tokens", 0):
                ready.add(row)
            if hidden is not None:
                cap = self._of(runner, req_id)
                if cap is not None:
                    if n:
                        cap.take(hidden, offset, req.num_computed_tokens, n)
                    by_row[row] = cap
            offset += n
        capture.set_ready_rows(frozenset(ready))
        capture.set_step_positions(by_row)

    def _of(self, runner, req_id: str) -> PositionCapture | None:
        if req_id in self.requests:
            return self.requests[req_id]
        self.requests[req_id] = cap = self._create(runner.requests.get(req_id))
        return cap

    def _create(self, req) -> PositionCapture | None:
        raw = ((getattr(getattr(req, "sampling_params", None), "extra_args", None)) or {}).get(PAYLOAD_KEY)
        if raw is None:
            return None
        try:
            p = payload_mod.parse(raw)
        except ValueError:
            return None  # the processor refuses it with the reason, before the request is scheduled
        return create(self.core, p, getattr(req, "prompt_token_ids", None), req.num_computed_tokens)


def create(core, p, prompt_ids, num_computed: int) -> PositionCapture | None:
    """The capture a parsed payload asks for, seen first when `num_computed` prompt tokens are already computed; None if
    the payload lists no positions. One that cannot be taken is returned `skipped`, with a `capture_skipped` event for
    a capture id (a linking readout reports its own)."""
    if not p.positions:
        return None
    head = p.linking["head"] if p.linking else None

    def skip(reason: str) -> PositionCapture:
        if p.capture:
            core.sink({"trace_id": p.capture, "event": "capture_skipped", "reason": reason})
        return PositionCapture(p.capture, [], [], core.sink, core.sink.enabled, core, head, skipped=reason)

    if prompt_ids is None:
        return skip("no_prompt_ids")
    ends = token_ends(prompt_ids, core.vocab.token_bytes)
    tokens = locate(p.positions, ends)
    if tokens is None:
        return skip("past_prompt")
    if min(tokens) < num_computed:
        # The prefix cache served those tokens, so their hidden states are not computed in this step.
        return skip("prefix_cached")
    return PositionCapture(p.capture, tokens, ends, core.sink, core.sink.enabled, core, head)


def install(runner_cls, core) -> None:
    """Wraps `runner_cls.sample_tokens` once per process."""
    if getattr(runner_cls.sample_tokens, "_quvllm_positions", False):
        return
    original = runner_cls.sample_tokens
    watcher = PositionWatcher(core)

    def sample_tokens(self, *args, **kwargs):
        try:
            watcher.step(self)
        except Exception:  # a capture must never fail the step that serves other requests
            capture.set_ready_rows(None)
            capture.set_step_positions({})
            logger.exception("quvllm positions capture failed")
        return original(self, *args, **kwargs)

    sample_tokens._quvllm_positions = True
    runner_cls.sample_tokens = sample_tokens
