"""Hidden states on Model Runner V2 (vLLM 0.31 and later): the answer slot of each request and the positions a request
listed, read from the step the runner is about to sample. Imports torch but nothing from vLLM — the processor passes
the runner class in.

V2's logits processor interface hands `apply()` logits, not hidden states. The runner keeps the step's hidden states,
with the batch layout, in `execute_model_state` from `execute_model` until `sample_tokens` consumes them, so `install`
wraps `sample_tokens` and reads them before the sampler runs. This is not an interface vLLM publishes: the fields read
here were checked on 0.31.0 to 0.34.0, and anything unexpected leaves the step unread rather than failing it.

Rows are kept by request slot, not by logits row: the sampler may reorder rows, and a slot is what `apply()` maps each
row to.
"""

import logging
from dataclasses import dataclass

import torch

from . import positions

logger = logging.getLogger("vllm.quvllm")


@dataclass(frozen=True)
class Step:
    """One step's hidden states and, per request slot, the row of its last token this step and whether that token is
    its last prompt token or later — the answer slot. A slot whose prompt is still being computed in chunks is not."""

    hidden: torch.Tensor
    rows: dict[int, tuple[int, bool]]


class StepReader:
    """Reads each step for the processor of this process. `unsupported` names a runner set-up whose rows it cannot
    match to requests; the probe reports it, and no step is read."""

    def __init__(self, core, req_states) -> None:
        self.core = core
        self.req_states = req_states
        self.current: Step | None = None
        self.unsupported: str | None = None
        self.wants_positions: dict[int, object] = {}  # slot -> parsed payload of a request that lists positions
        self.captures: dict[int, positions.PositionCapture | None] = {}

    def admit(self, slot: int, payload) -> None:
        """A request entered `slot` (slots are recycled): forget the previous occupant."""
        self.captures.pop(slot, None)
        if payload is not None and payload.positions:
            self.wants_positions[slot] = payload
        else:
            self.wants_positions.pop(slot, None)

    def step(self, runner) -> None:
        self.current = None
        if getattr(runner, "batch_sharder", None) is not None:
            # Batch-sharded sampling hands each TP rank only the rows it owns, and only the first rank writes captures
            self.unsupported = "sharded"
            return
        state = getattr(runner, "execute_model_state", None)
        batch = getattr(state, "input_batch", None)
        hidden = getattr(state, "hidden_states", None)
        if batch is None or not isinstance(hidden, torch.Tensor) or hidden.dim() != 2:
            return  # a pipeline stage other than the last, or a step with nothing to sample
        drafts = getattr(batch, "num_draft_tokens_per_req", None) if getattr(batch, "num_draft_tokens", 0) else None
        if drafts is not None and int(batch.num_tokens) != int(batch.num_scheduled_tokens.sum()):
            # Adaptive verification scheduled fewer draft tokens than `num_scheduled_tokens` says, so the rows of the
            # hidden states no longer follow `query_start_loc`
            return
        rows: dict[int, tuple[int, bool]] = {}
        starts = batch.query_start_loc_np
        for b in range(batch.num_reqs):
            slot = int(batch.idx_mapping_np[b])
            start, n = int(starts[b]), int(batch.num_scheduled_tokens[b])
            computed = int(batch.num_computed_tokens_np[b])
            # Speculative decoding: a request's draft tokens follow its last committed token in the step's rows. The
            # answer slot is that token's row; the prompt's last token never has drafts after it in the same step.
            d = int(drafts[b]) if drafts is not None else 0
            rows[slot] = (start + n - 1 - d, computed + n - d >= int(batch.prefill_len_np[b]))
            cap = self._capture_of(slot, computed)
            if cap is not None and n:
                cap.take(hidden, start, computed, n)
        self.current = Step(hidden, rows)

    def _capture_of(self, slot: int, computed: int) -> positions.PositionCapture | None:
        if slot in self.captures:
            return self.captures[slot]
        p = self.wants_positions.pop(slot, None)
        cap = None
        if p is not None:
            rs = self.req_states
            prompt_ids = rs.all_token_ids.gpu[slot, :int(rs.prompt_len.np[slot])].tolist()
            cap = positions.create(self.core, p, prompt_ids, computed)
        self.captures[slot] = cap
        return cap


def install(runner_cls, reader: StepReader) -> None:
    """Wraps `runner_cls.sample_tokens` once per process; a later processor's reader replaces the earlier one."""
    install.reader = reader
    if getattr(runner_cls.sample_tokens, "_quvllm_v2", False):
        return
    original = runner_cls.sample_tokens

    def sample_tokens(self, *args, **kwargs):
        current = install.reader
        try:
            current.step(self)
        except Exception:  # reading must never fail the step that serves other requests
            current.current = None
            logger.exception("quvllm V2 hidden-state read failed")
        return original(self, *args, **kwargs)

    sample_tokens._quvllm_v2 = True
    runner_cls.sample_tokens = sample_tokens
