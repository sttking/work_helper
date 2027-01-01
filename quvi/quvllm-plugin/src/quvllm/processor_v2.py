"""vLLM adapter on Model Runner V2's logits processor interface — vLLM 0.31.0 and later.

The default runner from 0.31 takes custom processors only through this interface, and 0.34 removed the V1 one.

    vllm serve <model> ... --logits_processors quvllm.processor_v2:ValuePenaltyLogitsProcessorV2

A request without the payload key is declined in `add_request` and never touched. `apply` sees the whole batch;
only the rows of requests that carry the payload are read, so a batch with none costs a host-side check. Capture,
positions and decisions read hidden states through `runner_v2`, which wraps the runner's `sample_tokens`.

Unlike the V1 runner, this one takes custom processors with speculative decoding on (MTP included): each draft row is
penalized as if its draft tokens had been written, on a copy of the request's state.
"""

from __future__ import annotations

try:
    from vllm.tokenizers import cached_tokenizer_from_config
    from vllm.v1.worker.gpu.sample.logits_processor.interface import LogitsContext, LogitsProcessor, LogitsProcRequestState
except ImportError as e:  # an older vLLM: say what is needed instead of a bare missing name
    raise ImportError(
        "quvllm.processor_v2 needs vLLM 0.31.0 or later (Model Runner V2 LogitsProcessor); "
        f"on 0.12-0.30 use quvllm.processor: {e}"
    ) from e

from . import PAYLOAD_KEY, payload as payload_mod, runner_v2
from .penalty import PenaltyCore, RequestPenalty


class ValuePenaltyLogitsProcessorV2(LogitsProcessor):
    def __init__(self, vllm_config, req_states: LogitsProcRequestState) -> None:
        tokenizer = cached_tokenizer_from_config(vllm_config.model_config)
        self.core = PenaltyCore(tokenizer, vllm_config.model_config.get_vocab_size(), req_states.device,
                                self._hidden_states)
        self.req_states = req_states
        self.slots: dict[int, RequestPenalty] = {}  # request slot -> its penalty (slots are recycled)
        self.reader = runner_v2.StepReader(self.core, req_states)
        try:
            from vllm.v1.worker.gpu.model_runner import GPUModelRunner
        except ImportError:  # a vLLM whose V2 runner moved: hidden states are not offered, the probe says so
            self.reader = None
        else:
            runner_v2.install(GPUModelRunner, self.reader)

    def _hidden_states(self) -> str:
        if self.reader is None:
            return "runner"
        return self.reader.unsupported or "yes"

    @classmethod
    def validate_params(cls, sampling_params) -> None:
        PenaltyCore.validate(sampling_params)

    def add_request(self, req_idx: int, sampling_params) -> bool:
        penalty = self.core.request(sampling_params)
        if self.reader is not None:
            raw = (sampling_params.extra_args or {}).get(PAYLOAD_KEY)
            self.reader.admit(req_idx, payload_mod.parse(raw) if raw is not None else None)
        if penalty is None:
            self.slots.pop(req_idx, None)  # a previous occupant's state must not leak into this request
            return False
        self.slots[req_idx] = penalty
        return True

    def apply(self, logits, ctx: LogitsContext):
        if not self.slots:
            return logits
        batch_slots = ctx.idx_mapping_np.tolist()
        if not any(s in self.slots for s in batch_slots):
            return logits
        step = self.reader.current if self.reader is not None else None
        if logits.shape[0] == len(batch_slots):  # one row per request: no draft tokens this step
            for row, slot in enumerate(batch_slots):
                penalty = self.slots.get(slot)
                if penalty is not None:
                    self._take_hidden(penalty, slot, step)
                    self._catch_up(penalty, slot)
                    penalty.apply(logits[row])
            return logits

        # Speculative decoding: a request owns one row per draft token. A row's prefix is the committed tokens, then
        # the draft tokens fed at the positions after them up to its own (`input_ids` at `pos`, vLLM's LogitsContext).
        rows: dict[int, list[tuple[int, int, int]]] = {}
        for row, (slot, pos, tid) in enumerate(zip(ctx.expanded_idx_mapping.tolist(), ctx.pos.tolist(),
                                                   ctx.input_ids.tolist())):
            if slot in self.slots:
                rows.setdefault(slot, []).append((pos, row, tid))
        for slot, request_rows in rows.items():
            penalty = self.slots[slot]
            self._take_hidden(penalty, slot, step)
            committed = self._catch_up(penalty, slot)
            trial, drafts = None, []
            # The committed row comes first: a decision scores there, so a fork made after it carries the target
            for pos, row, tid in sorted(request_rows):
                if pos < committed - 1:
                    continue  # a prefix shorter than what is committed: the state cannot go back, so leave the row
                if pos == committed - 1:
                    penalty.apply(logits[row])
                    continue
                if trial is None:
                    trial = penalty.fork()
                drafts.append(tid)
                trial.feed([tid])
                trial.apply(logits[row])
                penalty.hold(tuple(drafts), trial)
        return logits

    def _take_hidden(self, penalty, slot: int, step) -> None:
        if not hasattr(penalty, "take_hidden"):
            return
        at = step.rows.get(slot) if step is not None else None
        # Not the answer slot yet while the prompt is computed in chunks; with no step read, every row counts
        penalty.waiting = at is not None and not at[1]
        if not penalty.waiting and not penalty.hidden_done:
            if at is None:
                penalty.take_hidden(None, -1, 0)
            else:
                penalty.take_hidden(step.hidden, at[0], step.hidden.shape[0])
        if not penalty.waiting and hasattr(penalty, "take_positions"):
            penalty.take_positions(self.reader.captures.get(slot) if step is not None else None)

    def _catch_up(self, penalty, slot: int) -> int:
        """Feeds the request's newly committed output; returns how many tokens are committed (prompt included)."""
        rs = self.req_states
        start = int(rs.prompt_len.np[slot]) + penalty.seen
        end = int(rs.total_len.gpu[slot].item())  # committed tokens: the prompt, then the output so far
        if end > start:
            penalty.feed(rs.all_token_ids.gpu[slot, start:end].tolist())
        return end
