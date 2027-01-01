"""invariant: on Model Runner V2 the processor reads hidden states from the step the runner is about to sample: a
decision request is scored with its head at its answer slot and not on the prompt chunks before it, rows are matched
to requests by slot whatever their order in the batch, listed positions are written once, and the probe reports
whether hidden states can be read here (capture directory, batch-sharded sampling). vLLM is stubbed with the fields
the processor reads."""

import base64
import json
import sys
import types
from types import SimpleNamespace

import numpy as np
import pytest

torch = pytest.importorskip("torch")

from helpers import toy_vocab
from quvllm import capture

VOCAB = toy_vocab()


class _Tokenizer:
    def __len__(self):
        return len(VOCAB)

    def get_added_vocab(self):
        return {t.decode("latin-1"): i for i, t in enumerate(VOCAB) if t}

    def convert_ids_to_tokens(self, ids):
        return [VOCAB[i].decode("latin-1") if VOCAB[i] else None for i in ids]


@pytest.fixture(scope="module")
def v2():
    mp = pytest.MonkeyPatch()

    class LogitsProcessor:
        pass

    class GPUModelRunner:
        batch_sharder = None
        execute_model_state = None

        def sample_tokens(self, grammar_output):
            return "sampled"

    iface = types.ModuleType("vllm.v1.worker.gpu.sample.logits_processor.interface")
    iface.LogitsProcessor = LogitsProcessor
    iface.LogitsContext = object
    iface.LogitsProcRequestState = object
    runner_mod = types.ModuleType("vllm.v1.worker.gpu.model_runner")
    runner_mod.GPUModelRunner = GPUModelRunner
    toks = types.ModuleType("vllm.tokenizers")
    toks.cached_tokenizer_from_config = lambda _cfg: _Tokenizer()
    for name in ("vllm", "vllm.v1", "vllm.v1.worker", "vllm.v1.worker.gpu", "vllm.v1.worker.gpu.sample",
                 "vllm.v1.worker.gpu.sample.logits_processor"):
        mp.setitem(sys.modules, name, types.ModuleType(name))
    for m in (iface, runner_mod, toks):
        mp.setitem(sys.modules, m.__name__, m)
    sys.modules.pop("quvllm.processor_v2", None)
    from quvllm import processor_v2
    yield SimpleNamespace(module=processor_v2, Runner=GPUModelRunner)
    sys.modules.pop("quvllm.processor_v2", None)
    mp.undo()


def _states(slots=4, max_len=64):
    return SimpleNamespace(
        device=torch.device("cpu"),
        all_token_ids=SimpleNamespace(gpu=torch.zeros(slots, max_len, dtype=torch.long)),
        prompt_len=SimpleNamespace(np=np.zeros(slots, dtype=np.int64)),
        total_len=SimpleNamespace(gpu=torch.zeros(slots, dtype=torch.long)),
    )


def _make(v2):
    rs = _states()
    cfg = SimpleNamespace(model_config=SimpleNamespace(get_vocab_size=lambda: len(VOCAB)))
    return v2.module.ValuePenaltyLogitsProcessorV2(cfg, rs), rs


def _prompt(rs, slot, text: bytes):
    ids = [VOCAB.index(bytes([c])) for c in text]
    rs.all_token_ids.gpu[slot, :len(ids)] = torch.tensor(ids)
    rs.prompt_len.np[slot] = len(ids)
    rs.total_len.gpu[slot] = len(ids)


def _step(v2, hidden, reqs, sharder=None, drafts=None, num_tokens=None):
    """Runs the runner's sample_tokens on a batch of (slot, scheduled, computed, prefill_len), in that order.
    `drafts` gives each request's draft tokens, which `scheduled` includes."""
    starts = np.concatenate([[0], np.cumsum([n for _, n, _, _ in reqs])])
    batch = SimpleNamespace(
        num_reqs=len(reqs), num_draft_tokens=sum(drafts or []),
        num_draft_tokens_per_req=np.array(drafts) if drafts else None,
        num_tokens=num_tokens if num_tokens is not None else int(starts[-1]),
        idx_mapping_np=np.array([s for s, _, _, _ in reqs]), query_start_loc_np=starts,
        num_scheduled_tokens=np.array([n for _, n, _, _ in reqs]),
        num_computed_tokens_np=np.array([c for _, _, c, _ in reqs]),
        prefill_len_np=np.array([p for _, _, _, p in reqs]))
    runner = v2.Runner()
    runner.batch_sharder = sharder
    runner.execute_model_state = SimpleNamespace(input_batch=batch, hidden_states=hidden)
    assert runner.sample_tokens(None) == "sampled"
    return SimpleNamespace(idx_mapping_np=batch.idx_mapping_np, expanded_idx_mapping=torch.tensor(batch.idx_mapping_np))


def _b64(t):
    return base64.b64encode(t.to(torch.float32).numpy().tobytes()).decode()


def _decision(capture_id=""):
    # z_B += 10 * h[0]: a hidden state with h[0] = 1 makes B all but certain, h[0] = -1 makes A
    head = {"dim": 2, "A": _b64(torch.tensor([[0.0, 0.0], [10.0, 0.0]])), "b": [0.0, 0.0],
            "mean": _b64(torch.zeros(2)), "scale": _b64(torch.ones(2))}
    body = {"decision": {"labels": ["A", "B"], "head": head}}
    if capture_id:
        body["capture"] = capture_id
    return SimpleNamespace(extra_args={"quvi_value_penalty": json.dumps(body)}, temperature=1.0)


def _probs(target: bytes) -> dict:
    return {k: float(v) for k, v in (p.split("=") for p in target.decode().split(","))}


def test_a_decision_is_scored_with_the_hidden_state_of_its_own_slot(v2, tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    proc.add_request(0, _decision())
    proc.add_request(2, _decision())
    _prompt(rs, 0, b"xyz")
    _prompt(rs, 2, b"pq")
    # batch order 2 then 0: slot 2's tokens are rows 0-1, slot 0's rows 2-4; each slot's last row decides it
    hidden = torch.tensor([[9.0, 0], [1.0, 0], [9.0, 0], [9.0, 0], [-1.0, 0]])
    ctx = _step(v2, hidden, [(2, 2, 0, 2), (0, 3, 0, 3)])

    proc.apply(torch.zeros(2, len(VOCAB)), ctx)

    assert _probs(proc.slots[2].target)["B"] > 0.99
    assert _probs(proc.slots[0].target)["A"] > 0.99


def test_a_prompt_computed_in_chunks_is_scored_only_at_its_last_token(v2, tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    proc.add_request(1, _decision())
    _prompt(rs, 1, b"abcd")

    logits = torch.zeros(1, len(VOCAB))
    proc.apply(logits, _step(v2, torch.tensor([[-1.0, 0], [-1.0, 0]]), [(1, 2, 0, 4)]))
    assert proc.slots[1].target is None and torch.equal(logits, torch.zeros(1, len(VOCAB)))

    proc.apply(torch.zeros(1, len(VOCAB)), _step(v2, torch.tensor([[-1.0, 0], [1.0, 0]]), [(1, 2, 2, 4)]))
    assert _probs(proc.slots[1].target)["B"] > 0.99


def test_listed_positions_and_the_answer_slot_are_written_once(v2, tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    body = {"capture": "wf-1:0", "positions": [2, 4]}  # one byte per token: tokens 1 and 3
    proc.add_request(3, SimpleNamespace(extra_args={"quvi_value_penalty": json.dumps(body)}, temperature=1.0))
    _prompt(rs, 3, b"abcd")
    hidden = torch.arange(8, dtype=torch.float32).reshape(4, 2)

    proc.apply(torch.zeros(1, len(VOCAB)), _step(v2, hidden, [(3, 4, 0, 4)]))

    pos = torch.load(tmp_path / "wf-1:0.pos.pt", weights_only=True)
    assert pos["tokens"].tolist() == [1, 3]
    assert torch.equal(pos["h"], hidden[[1, 3]])
    slot = torch.load(tmp_path / "wf-1:0.pt", weights_only=True)
    assert torch.equal(slot["h"], hidden[3])


def _probe_reply(v2, proc, rs, sharder=None) -> bytes:
    proc.add_request(0, SimpleNamespace(extra_args={"quvi_value_penalty": json.dumps({"probe": True})},
                                        temperature=1.0))
    _prompt(rs, 0, b"ping")
    proc.apply(torch.zeros(1, len(VOCAB)), _step(v2, torch.zeros(4, 2), [(0, 4, 0, 4)], sharder))
    return proc.slots[0].reply


def test_the_probe_says_whether_hidden_states_can_be_read_and_captures_written_here(v2, tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    assert _probe_reply(v2, proc, rs).endswith(b" hidden=yes capture=yes")

    # serving reads hidden states without the directory; only a Training Run's capture needs it
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path / "absent")
    assert _probe_reply(v2, *_make(v2)).endswith(b" hidden=yes capture=no")

    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    assert _probe_reply(v2, *_make(v2), sharder=object()).endswith(b" hidden=sharded capture=yes")


def test_a_decision_is_scored_in_a_step_that_carries_another_requests_drafts(v2, tmp_path, monkeypatch):
    """invariant: with speculative decoding on, a decision request's answer slot is still the row of its last prompt
    token, whatever drafts other requests carry in the same step."""
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    proc.add_request(0, _decision())
    _prompt(rs, 0, b"xyz")
    # slot 3 (no payload) decodes with two drafts: rows 0-2; slot 0's prompt is rows 3-5
    hidden = torch.tensor([[9.0, 0], [9.0, 0], [9.0, 0], [9.0, 0], [9.0, 0], [1.0, 0]])
    batch = _step(v2, hidden, [(3, 3, 10, 8), (0, 3, 0, 3)], drafts=[2, 0])
    ctx = SimpleNamespace(idx_mapping_np=batch.idx_mapping_np, expanded_idx_mapping=torch.tensor([3, 3, 3, 0]),
                          pos=torch.tensor([10, 11, 12, 2]), input_ids=torch.tensor([1, 1, 1, 1]))

    proc.apply(torch.zeros(4, len(VOCAB)), ctx)

    assert _probs(proc.slots[0].target)["B"] > 0.99


def test_a_decision_spells_its_probabilities_through_draft_rows(v2, tmp_path, monkeypatch):
    """invariant: the spelled probabilities come back whole with speculative decoding on — each draft row forces the
    text's next bytes after its own drafts."""
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    proc.add_request(0, _decision())
    _prompt(rs, 0, b"xyz")
    proc.apply(torch.zeros(1, len(VOCAB)), _step(v2, torch.tensor([[0.0, 0], [0.0, 0], [1.0, 0]]), [(0, 3, 0, 3)]))
    target = proc.slots[0].target
    prompt = rs.all_token_ids.gpu[0, :3].tolist()
    out: list[int] = []
    while b"".join(VOCAB[i] for i in out) != target:
        done = b"".join(VOCAB[i] for i in out)
        draft = VOCAB.index(target[len(done):len(done) + 1])  # what MTP would guess: the text's next byte
        n = 3 + len(out)
        ctx = SimpleNamespace(idx_mapping_np=np.array([0]), expanded_idx_mapping=torch.tensor([0, 0]),
                              pos=torch.tensor([n - 1, n]), input_ids=torch.tensor([(prompt + out)[-1], draft]))
        logits = torch.randn(2, len(VOCAB))
        proc.apply(logits, ctx)
        first = int(torch.argmax(logits[0]))
        out.append(first)
        # accepted: the draft row decides the next token too (unless the text ended; the toy vocabulary has no end token)
        if first == draft and b"".join(VOCAB[i] for i in out) != target:
            out.append(int(torch.argmax(logits[1])))
        ids = prompt + out
        rs.all_token_ids.gpu[0, :len(ids)] = torch.tensor(ids)
        rs.total_len.gpu[0] = len(ids)
    assert b"".join(VOCAB[i] for i in out) == target


def test_a_step_whose_drafts_were_cut_by_adaptive_verification_is_not_read(v2, tmp_path, monkeypatch):
    """invariant: when adaptive verification schedules fewer tokens than the batch lists, the rows of the hidden
    states cannot be matched to requests, so the step is left unread rather than read at the wrong row."""
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    proc.add_request(0, _decision())
    _prompt(rs, 0, b"xyz")
    _step(v2, torch.zeros(5, 2), [(3, 3, 10, 8), (0, 3, 0, 3)], drafts=[2, 0], num_tokens=5)
    assert proc.reader.current is None


def test_a_linking_request_is_scored_at_its_positions_and_writes_nothing(v2, tmp_path, monkeypatch):
    """invariant: on Model Runner V2 a linking request's positions are scored with its head as the step is read, at
    its answer slot the reply is decided from them, and nothing is written even with the capture directory mounted."""
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    proc, rs = _make(v2)
    head = {"dim": 2, "A": _b64(torch.tensor([[10.0, 0.0], [0.0, 0.0]])), "b": [0.0, 0.0],
            "mean": _b64(torch.zeros(2)), "scale": _b64(torch.ones(2))}
    body = {"positions": [2, 4], "linking": {"threshold": 0.5, "head": head}}  # tokens 1 and 3
    proc.add_request(1, SimpleNamespace(extra_args={"quvi_value_penalty": json.dumps(body)}, temperature=1.0))
    _prompt(rs, 1, b"abcd")

    proc.apply(torch.zeros(1, len(VOCAB)), _step(v2, torch.tensor([[0.0, 0], [-1.0, 0]]), [(1, 2, 0, 4)]))
    assert proc.slots[1].target is None  # the prompt's first chunk
    proc.apply(torch.zeros(1, len(VOCAB)), _step(v2, torch.tensor([[0.0, 0], [1.0, 0]]), [(1, 2, 2, 4)]))

    assert proc.slots[1].target == b"quvllm/1 1=1.00"
    assert list(tmp_path.iterdir()) == []
