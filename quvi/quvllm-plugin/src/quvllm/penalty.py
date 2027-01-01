"""The penalty both vLLM adapters share: the vocabulary, the caches, the event sink, and one request's step.

Imports torch but nothing from vLLM, so neither adapter's vLLM interface leaks into the other's — the V1 adapter
(`processor`) and the Model Runner V2 one (`processor_v2`) each import only their own.
"""

import copy
import json
import logging
import math

import torch

from . import PAYLOAD_KEY, PROTOCOL_MARKER, __version__, capture, payload as payload_mod
from .capture import DecisionCapture
from .charsets import CharsetIndex
from .decision import DecisionReadout, HeadCache
from .judge import Judge
from .linking import LinkingReadout
from .state import Caches, RequestState
from .vocab import VocabIndex, added_ids, token_bytes_from_tokenizer

# A child of vLLM's own logger: vLLM's logging config gives `vllm` a handler at INFO, so these lines land in the server
# log (`docker logs`) with no setting of ours. A logger outside that tree sits at the root's WARNING and is dropped.
logger = logging.getLogger("vllm.quvllm")

# Applied before temperature scaling (vLLM applies these processors to raw logits), so the bias is multiplied by T:
# dividing by T later leaves exactly log ε, i.e. strength ε at any T.
_GREEDY_EPS = 1e-5


class EventSink:
    """Events as one JSON object per line in the vLLM server log, prefixed `quvllm event`.

    With tensor parallelism every rank runs the processor on the same tokens; only the first device logs, so each
    event appears once.
    """

    def __init__(self, device: torch.device) -> None:
        self.enabled = device.index in (None, 0)

    def __call__(self, event: dict) -> None:
        if self.enabled:
            logger.info("quvllm event %s", json.dumps(event, ensure_ascii=False))


class PenaltyCore:
    """What one processor instance keeps for every request: built once from the served model's tokenizer."""

    def __init__(self, tokenizer, vocab_size: int, device: torch.device, hidden_states) -> None:
        """`hidden_states()` says, when a probe asks, whether this server can read hidden states (see probe_reply)."""
        self.vocab = VocabIndex(token_bytes_from_tokenizer(tokenizer, vocab_size), added_ids(tokenizer))
        self.hidden_states = hidden_states
        self.device = device
        self.caches = Caches()
        self.sink = EventSink(device)
        self.heads = HeadCache()
        self.eos_id = getattr(tokenizer, "eos_token_id", None)
        self._charsets: CharsetIndex | None = None  # built on first use: a deployment without the rule never pays
        logger.info("quvllm value penalty loaded: %d tokens", len(self.vocab))

    @staticmethod
    def validate(params) -> None:
        raw = (params.extra_args or {}).get(PAYLOAD_KEY)
        if raw is not None:
            payload_mod.parse(raw)

    def request(self, params) -> "RequestPenalty | ProbePenalty | DecisionReadout | LinkingReadout | DecisionCapture | None":
        """The request's penalty, or None when it carries no payload (left alone)."""
        raw = (params.extra_args or {}).get(PAYLOAD_KEY)
        if raw is None:
            return None
        payload = payload_mod.parse(raw)
        if payload.probe:
            self.sink({"trace_id": payload.trace_id, "event": "probe"})
            return ProbePenalty(self)
        if payload.linking is not None:
            return LinkingReadout(self, payload.linking, payload.trace_id)
        if payload.decision is not None:
            return DecisionReadout(self, payload.decision, payload.capture)
        if payload.capture:
            return DecisionCapture(payload.capture, self.sink, self.sink.enabled)
        # One line per request that carried a payload, so "quvi sent it, the processor got it" shows even when the SQL
        # never reaches a value position (which leaves no other event).
        event = {
            "trace_id": payload.trace_id,
            "event": "request",
            "columns": len(payload.columns),
            "values": sum(len(c.values) for c in payload.columns.values()),
        }
        if payload.charset is not None:
            event["charset"] = list(payload.charset.blocked.names)
            event["allowed"] = len(payload.charset.allow.chars)
        if payload.judge is not None:
            event["judge"] = payload.judge["labels"]
        if payload.skipped:
            event["skipped"] = list(payload.skipped)
        self.sink(event)
        state = RequestState(payload, self.caches, self.sink)
        temperature = params.temperature if params.temperature and params.temperature > _GREEDY_EPS else 1.0
        if payload.judge is not None:
            return JudgedRequestPenalty(self, state, temperature, Judge(self, payload.judge, payload.trace_id))
        return RequestPenalty(self, state, temperature)

    def charset_ids(self, rule, pend: bytes) -> torch.Tensor:
        """Ids of the tokens `rule` penalizes when the answer text ends inside the UTF-8 sequence `pend`."""
        if self._charsets is None:
            self._charsets = CharsetIndex(self.vocab.token_bytes, self.vocab.controls)

        def make():
            ids = self._charsets.penalized(rule.blocked, rule.allow, pend)
            return torch.tensor(ids, dtype=torch.long, device=self.device)
        return self.caches.charset.get((rule.blocked.key, rule.allow.key, pend), make)

    def stay_tensor(self, key, automaton, vstate) -> torch.Tensor:
        def make():
            ids = self.vocab.stay_ids(automaton, vstate)
            return torch.tensor(ids, dtype=torch.long, device=self.device)
        return self.caches.stay.get(key, make)


class RequestPenalty:
    """One request: fed its output tokens as they come, it changes the logits row while at a value position."""

    def __init__(self, core: PenaltyCore, state: RequestState, temperature: float) -> None:
        self.core = core
        self.state = state
        self.temperature = temperature
        self.seen = 0  # output tokens fed so far
        self.last_mass = None  # the last apply's (mass_out, mass_off_set); None when it was not at a value position
        self._held = []  # (output index of the first draft, draft ids, mass) from draft rows; see hold()

    def feed(self, new_ids) -> None:
        # A held mass counts only if its drafts were committed: then the state reaches that row's prefix here, and the
        # mass is noted at the same point it would have been without speculative decoding.
        held = {len(d): m for start, d, m in self._held
                if start == self.seen and len(new_ids) > len(d) and tuple(new_ids[:len(d)]) == d}
        self._held = []
        token_bytes, controls = self.core.vocab.token_bytes, self.core.vocab.controls
        for i, tid in enumerate(new_ids):
            if i in held and self.state.target() is not None:
                self.state.note_mass(*held[i])
            if 0 <= tid < len(token_bytes):
                self.state.feed_bytes(token_bytes[tid], tid in controls)
        self.seen += len(new_ids)

    def fork(self) -> "RequestPenalty":
        """A copy to feed this step's draft tokens to. Its events go nowhere; its masses reach this request only
        through hold()."""
        return RequestPenalty(self.core, self.state.fork(), self.temperature)

    def hold(self, drafts: tuple, trial: "RequestPenalty") -> None:
        """Keeps the mass `trial` measured on the row after `drafts` until the next feed says whether they were
        committed. A rejected draft's row was never a step of this request, so its mass must not reach an event."""
        if trial.last_mass is not None:
            self._held.append((self.seen, drafts, trial.last_mass))

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        """Changes one logits row in place (and returns it) for the next token."""
        target = self.state.target()
        self.last_mass = None
        if target is None:
            return self._apply_charset(logits)
        column, automaton, vstate, key = target
        stay = self.core.stay_tensor(key, automaton, vstate)

        probs = torch.softmax(logits.float(), dim=-1)
        mass_out = float(1.0 - probs[stay].sum())
        mass_off_set = mass_out
        if automaton.question is not None:
            set_auto, sstate = automaton.set_only(), automaton.set_state(vstate)
            if sstate is None:
                mass_off_set = None
            else:
                stay_set = self.core.stay_tensor(((key[0][0], None), sstate), set_auto, sstate)
                mass_off_set = float(1.0 - probs[stay_set].sum())
        self.last_mass = (mass_out, mass_off_set)
        self.state.note_mass(mass_out, mass_off_set)

        if column.epsilon >= 1.0:
            return logits  # measure only
        if column.epsilon <= 0.0 and stay.numel() == 0:
            # Masking every token leaves nothing to sample (NaN). With no way to stay, let the literal leave as it would.
            return logits
        bias = float("-inf") if column.epsilon <= 0.0 else math.log(column.epsilon) * self.temperature
        kept = logits[stay].clone()
        logits += bias
        logits[stay] = kept
        return logits

    def _apply_charset(self, logits: torch.Tensor) -> torch.Tensor:
        """Lowers the tokens that would write a blocked character while the answer text is being written."""
        text = self.state.text_target()
        if text is None:
            return logits
        rule, pend = text
        ids = self.core.charset_ids(rule, pend)
        if ids.numel() == 0:
            return logits
        self.state.note_charset(float(torch.softmax(logits.float(), dim=-1)[ids].sum()))
        if rule.epsilon >= 1.0:
            return logits  # measure only
        logits[ids] += float("-inf") if rule.epsilon <= 0.0 else math.log(rule.epsilon) * self.temperature
        return logits

    def __call__(self, output_ids: list[int], logits: torch.Tensor) -> torch.Tensor:
        """The V1 adapter's per-request callable: (all output token ids so far, logits row) -> row."""
        self.feed(output_ids[self.seen:])
        return self.apply(logits)


class JudgedRequestPenalty(RequestPenalty):
    """A request whose prompt a PROMPT_JUDGE rule scores. At its answer slot the judge reads the hidden state of the last
    prompt token; a refused prompt gets no decoding at all — every row is forced to spell the refusal, then the end
    token — and an admitted one goes on under the request's other rules.

    The adapters hand it the hidden states as they do a decision (`take_hidden`, `waiting`, `hidden_done`)."""

    def __init__(self, core: PenaltyCore, state: RequestState, temperature: float, judge: Judge) -> None:
        super().__init__(core, state, temperature)
        self.judge = judge
        self.waiting = False  # the adapter sets it: the prompt is still being computed, this row is not the answer slot
        self.hidden_done = False

    def take_hidden(self, hidden, row: int, rows: int) -> None:
        if self.hidden_done:
            return
        self.hidden_done = True
        self.judge.take(hidden, row, rows)

    def feed(self, new_ids) -> None:
        if self.judge.target is not None:
            token_bytes = self.core.vocab.token_bytes
            for tid in new_ids:
                if 0 <= tid < len(token_bytes):
                    self.judge.feed(token_bytes[tid])
            self.seen += len(new_ids)
            return
        super().feed(new_ids)

    def fork(self) -> "JudgedRequestPenalty":
        trial = JudgedRequestPenalty(self.core, self.state.fork(), self.temperature, self.judge.fork())
        trial.hidden_done = True
        return trial

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        if self.waiting:
            return logits
        if not self.judge.decided:
            self.judge.decide(logits.device)
        if self.judge.target is not None:
            self.last_mass = None
            return self.judge.spell(logits)
        return super().apply(logits)


# What a probe request writes: proof to quvi-data that this processor sits in the decoding path. quvi-data reads the prefix up to
# the protocol number, then the fields probe_reply adds.
PROBE_MARKER = PROTOCOL_MARKER


def probe_reply(hidden: str) -> bytes:
    """The marker, then space-separated fields quvi reads: this package's version; whether hidden states can be read on
    this server, which a decision and a linking request need — `yes`; `runner` (a model runner this package cannot
    read); `sharded` (batch-sharded sampling); and whether a capture can be written here for a Training Run — `yes`
    with the capture directory mounted, `no` without. A quvi that reads only the marker ignores the rest."""
    written = "yes" if capture.CAPTURE_DIR.is_dir() else "no"
    return PROBE_MARKER + f" plugin={__version__} hidden={hidden} capture={written}".encode()


class ProbePenalty:
    """A probe request: every token is forced to spell the probe reply, then the end token, so nothing follows it."""

    def __init__(self, core: PenaltyCore) -> None:
        self.core = core
        self.reply: bytes | None = None  # taken at the first step: what a runner allows is known once a step has run
        self.out = b""
        self.seen = 0

    def feed(self, new_ids) -> None:
        token_bytes = self.core.vocab.token_bytes
        for tid in new_ids:
            if 0 <= tid < len(token_bytes):
                self.out += token_bytes[tid]
        self.seen += len(new_ids)

    def fork(self) -> "ProbePenalty":
        return copy.copy(self)  # `out` is bytes, so feeding the copy leaves this one alone

    def hold(self, drafts: tuple, trial: "ProbePenalty") -> None:
        pass  # a probe measures nothing

    def apply(self, logits: torch.Tensor) -> torch.Tensor:
        if self.reply is None:
            self.reply = probe_reply(self.core.hidden_states())
        if not self.reply.startswith(self.out):
            return logits
        if self.out == self.reply:
            # Ended here so the model writes nothing after the fields; a tokenizer without an end token leaves it alone
            allowed = [self.core.eos_id] if self.core.eos_id is not None else []
        else:
            allowed = self.core.vocab.prefix_ids(self.reply[len(self.out):])
        if not allowed:
            return logits
        keep = torch.tensor(allowed, dtype=torch.long, device=logits.device)
        kept = logits[keep].clone()
        logits.fill_(float("-inf"))
        logits[keep] = kept
        return logits

    def __call__(self, output_ids: list[int], logits: torch.Tensor) -> torch.Tensor:
        self.feed(output_ids[self.seen:])
        return self.apply(logits)
