"""invariant: on Model Runner V2 the processor penalizes exactly the rows of requests that carry the payload, reading
each request's committed output from the runner's token buffer (prompt_len .. total_len), and a recycled slot keeps
nothing of its previous request. vLLM itself is stubbed: only the interface the adapter imports is provided."""

import json
import sys
import types
from types import SimpleNamespace

import numpy as np
import pytest

torch = pytest.importorskip("torch")

from helpers import greedy_ids, toy_vocab

VOCAB = toy_vocab()


class _Tokenizer:
    """Every toy token is an added token, so its bytes are its text (vocab.token_bytes_from_tokenizer)."""

    def __len__(self):
        return len(VOCAB)

    def get_added_vocab(self):
        return {t.decode("latin-1"): i for i, t in enumerate(VOCAB) if t}

    def convert_ids_to_tokens(self, ids):
        return [VOCAB[i].decode("latin-1") if VOCAB[i] else None for i in ids]


@pytest.fixture(scope="module")
def v2(monkeypatch_module):
    class LogitsProcessor:  # the V2 base, as vllm.v1.worker.gpu.sample.logits_processor.interface defines it
        pass

    iface = types.ModuleType("vllm.v1.worker.gpu.sample.logits_processor.interface")
    iface.LogitsProcessor = LogitsProcessor
    iface.LogitsContext = object
    iface.LogitsProcRequestState = object
    toks = types.ModuleType("vllm.tokenizers")
    toks.cached_tokenizer_from_config = lambda _cfg: _Tokenizer()
    for name in ("vllm", "vllm.v1", "vllm.v1.worker", "vllm.v1.worker.gpu", "vllm.v1.worker.gpu.sample",
                 "vllm.v1.worker.gpu.sample.logits_processor"):
        monkeypatch_module.setitem(sys.modules, name, types.ModuleType(name))
    monkeypatch_module.setitem(sys.modules, iface.__name__, iface)
    monkeypatch_module.setitem(sys.modules, toks.__name__, toks)
    sys.modules.pop("quvllm.processor_v2", None)
    from quvllm import processor_v2
    return processor_v2


@pytest.fixture(scope="module")
def monkeypatch_module():
    mp = pytest.MonkeyPatch()
    yield mp
    mp.undo()


PAYLOAD = json.dumps({"format": "qwen3_xml", "reasoning": False, "trace_id": "t",
                      "columns": {"MGMT_BRANCH_CD": {"type": "string", "values": ["B501", "B502"], "epsilon": 0.1}}})
PREFIX = "<tool_call>\n<function=ExecuteSql>\n<parameter=sql>\nSELECT * FROM t WHERE mgmt_branch_cd = '"


def _runner(slots=4, max_len=256):
    return SimpleNamespace(
        device=torch.device("cpu"),
        all_token_ids=SimpleNamespace(gpu=torch.zeros(slots, max_len, dtype=torch.long)),
        prompt_len=SimpleNamespace(np=np.zeros(slots, dtype=np.int64)),
        total_len=SimpleNamespace(gpu=torch.zeros(slots, dtype=torch.long)),
    )


def _commit(rs, slot, prompt: list[int], output: list[int]):
    ids = prompt + output
    rs.all_token_ids.gpu[slot, :len(ids)] = torch.tensor(ids)
    rs.prompt_len.np[slot] = len(prompt)
    rs.total_len.gpu[slot] = len(ids)


def _ctx(slots):
    return SimpleNamespace(idx_mapping_np=np.array(slots), expanded_idx_mapping=torch.tensor(slots))


def _params(payload=None, temperature=1.0):
    return SimpleNamespace(extra_args={"quvi_value_penalty": payload} if payload else {}, temperature=temperature)


def _make(v2):
    rs = _runner()
    cfg = SimpleNamespace(model_config=SimpleNamespace(get_vocab_size=lambda: len(VOCAB)))
    return v2.ValuePenaltyLogitsProcessorV2(cfg, rs), rs


def test_only_the_payload_rows_change(v2):
    proc, rs = _make(v2)
    assert proc.add_request(0, _params()) is False
    assert proc.add_request(2, _params(PAYLOAD)) is True
    out = greedy_ids(VOCAB, PREFIX.encode())
    _commit(rs, 0, [1, 2, 3], out)
    _commit(rs, 2, [5, 6], out)
    logits = torch.zeros(2, len(VOCAB))
    proc.apply(logits, _ctx([0, 2]))
    assert torch.equal(logits[0], torch.zeros(len(VOCAB)))  # no payload: untouched
    b_id = VOCAB.index(b"B5")
    a_id = VOCAB.index(b"A")
    assert logits[1, b_id] == 0 and logits[1, a_id] < 0     # "B5" stays in the set, "A" leaves it


def test_a_character_set_rule_changes_only_its_row_and_only_in_the_answer_text(v2):
    """invariant: a CHARSET_PENALTY row is penalized while its output is the answer text, beside a row that carries a
    value rule and one that carries nothing."""
    from quvllm.vocab import VocabIndex
    vocab = toy_vocab(["漢".encode(), "한".encode(), "서울의".encode()])
    proc, rs = _make(v2)
    proc.core.vocab = VocabIndex(vocab, frozenset())
    rule = {"kind": "CHARSET_PENALTY", "site": "ANSWER_TEXT", "sets": ["HAN"], "epsilon": 0.0, "allow": ""}
    answer = json.dumps({"format": "qwen3_xml", "reasoning": False, "trace_id": "t", "rules": [rule]})
    assert proc.add_request(3, _params(answer)) is True
    assert proc.add_request(0, _params()) is False
    assert proc.add_request(1, _params(answer)) is True
    _commit(rs, 3, [1], greedy_ids(vocab, "서울의 ".encode()))
    _commit(rs, 0, [1], greedy_ids(vocab, "서울의 ".encode()))
    _commit(rs, 1, [1], greedy_ids(vocab, "<function=ExecuteSql>\n<parameter=sql>\nSELECT '".encode()))
    logits = torch.zeros(3, len(vocab))
    proc.apply(logits, _ctx([3, 0, 1]))
    han, hangul = vocab.index("漢".encode()), vocab.index("한".encode())
    assert torch.isneginf(logits[0, han]) and logits[0, hangul] == 0   # the answer text: blocked
    assert torch.equal(logits[1], torch.zeros(len(vocab)))             # no payload: untouched
    assert torch.equal(logits[2], torch.zeros(len(vocab)))             # inside a tool call: a value may hold it


def test_a_prompt_judge_reads_the_answer_slot_row_of_the_runners_hidden_states(v2):
    """invariant: on Model Runner V2 the judge scores the hidden state the runner kept for the request's answer slot,
    and a refused request's row is forced toward the refusal from its first token."""
    import base64
    import struct
    from quvllm.runner_v2 import Step

    def b64(values):
        return base64.b64encode(struct.pack(f"<{len(values)}f", *values)).decode()

    head = {"dim": 2, "A": b64([1, 0]), "b": [0.0], "mean": b64([0, 0]), "scale": b64([1, 1])}
    rule = {"kind": "PROMPT_JUDGE", "site": "PROMPT", "labels": ["INJECTION"], "thresholds": [0.5], "enforce": True,
            "head": head}
    judged = json.dumps({"format": "qwen3_xml", "reasoning": False, "trace_id": "t", "rules": [rule]})
    proc, rs = _make(v2)
    proc.add_request(0, _params(judged))
    proc.add_request(1, _params(judged))
    proc.reader = SimpleNamespace(current=Step(torch.tensor([[4.0, 0.0], [-4.0, 0.0]]), {0: (0, True), 1: (1, True)}),
                                  captures={}, unsupported=None)
    _commit(rs, 0, [1, 2], [])
    _commit(rs, 1, [1, 2], [])
    logits = torch.zeros(2, len(VOCAB))
    proc.apply(logits, _ctx([0, 1]))
    allowed = torch.isfinite(logits[0]).nonzero().flatten().tolist()
    assert allowed and all(b"[quvllm:blocked INJECTION]".startswith(VOCAB[i]) for i in allowed)
    assert torch.equal(logits[1], torch.zeros(len(VOCAB)))   # under the threshold: decoded as it would be


def test_qwen4_markers_count_only_as_control_tokens(v2):
    """The tokenizer's added tokens reach the state as control tokens; the same text in ordinary tokens does not open
    a tool call."""
    proc, rs = _make(v2)
    markers = ("</think>", "<tool_call>")
    controls = [VOCAB.index(m.encode()) for m in markers]
    proc.core.vocab.controls = frozenset(controls)
    qwen4 = json.dumps({**json.loads(PAYLOAD), "format": "qwen4", "reasoning": True})
    text_only = [t for t in VOCAB if t.decode("latin-1") not in markers]
    body = [VOCAB.index(text_only[i]) for i in greedy_ids(text_only, PREFIX[len("<tool_call>"):].encode())]
    as_text = [VOCAB.index(text_only[i]) for i in greedy_ids(text_only, "</think><tool_call>".encode())]
    proc.add_request(0, _params(qwen4))
    proc.add_request(1, _params(qwen4))
    _commit(rs, 0, [1], controls + body)
    _commit(rs, 1, [1], as_text + body)
    logits = torch.zeros(2, len(VOCAB))
    proc.apply(logits, _ctx([0, 1]))
    assert logits[0, VOCAB.index(b"A")] < 0
    assert torch.equal(logits[1], torch.zeros(len(VOCAB)))


def test_epsilon_zero_masks_tokens_that_leave(v2):
    """strength 10 on the quvi side: a token leaving both the values and the question spans cannot be chosen."""
    proc, rs = _make(v2)
    masked = json.dumps({**json.loads(PAYLOAD), "columns": {
        "MGMT_BRANCH_CD": {"type": "string", "values": ["B501", "B502"], "epsilon": 0}}})
    proc.add_request(0, _params(masked))
    _commit(rs, 0, [1], greedy_ids(VOCAB, PREFIX.encode()))
    logits = torch.zeros(1, len(VOCAB))
    proc.apply(logits, _ctx([0]))
    assert logits[0, VOCAB.index(b"B5")] == 0
    assert torch.isneginf(logits[0, VOCAB.index(b"A")])
    assert torch.isfinite(logits[0]).any()


def test_a_probe_spells_the_marker_and_says_when_the_runner_cannot_be_read(v2):
    """quvi learns the processor is in the decoding path only from the marker coming back (no setting says so), and
    that hidden states cannot be read here only from the reply saying so — this stub has no V2 model runner to wrap."""
    from quvllm import __version__
    proc, rs = _make(v2)
    proc.add_request(0, _params(json.dumps({"probe": True})))
    expected = f"quvllm/1 plugin={__version__} hidden=runner".encode()
    out: list[int] = []
    for _ in range(len(expected)):
        _commit(rs, 0, [1], out)
        logits = torch.randn(1, len(VOCAB))
        proc.apply(logits, _ctx([0]))
        out.append(int(torch.argmax(logits[0])))
    assert b"".join(VOCAB[i] for i in out) == expected


def test_only_new_tokens_are_read_and_a_recycled_slot_starts_clean(v2):
    proc, rs = _make(v2)
    proc.add_request(1, _params(PAYLOAD))
    out = greedy_ids(VOCAB, PREFIX.encode())
    _commit(rs, 1, [9, 9], out[:5])
    proc.apply(torch.zeros(1, len(VOCAB)), _ctx([1]))
    _commit(rs, 1, [9, 9], out)
    logits = torch.zeros(1, len(VOCAB))
    proc.apply(logits, _ctx([1]))
    assert proc.slots[1].seen == len(out)
    assert logits[0, VOCAB.index(b"A")] < 0
    assert proc.add_request(1, _params()) is False and 1 not in proc.slots


def test_params_are_validated_at_admission(v2):
    with pytest.raises(ValueError):
        v2.ValuePenaltyLogitsProcessorV2.validate_params(_params(json.dumps({"format": "nope"})))


def test_every_request_with_a_payload_logs_one_request_event(v2):
    """incident: 2026-11-20, the request event was lost when the shared core moved out of the V1 adapter, so a
    request that reached no value position left no trace on the vLLM side."""
    proc, _ = _make(v2)
    events = []
    proc.core.sink = events.append
    proc.add_request(0, _params())
    proc.add_request(1, _params(PAYLOAD))
    assert events == [{"trace_id": "t", "event": "request", "columns": 1, "values": 2}]


def test_mass_off_set_is_measured_past_the_question_exemption(v2):
    payload = json.dumps({"format": "qwen3_xml", "reasoning": False, "trace_id": "t", "question": "B777 잔액",
                          "columns": {"MGMT_BRANCH_CD": {"type": "string", "values": ["B501", "B502"]}}})
    proc, rs = _make(v2)
    events = []
    proc.core.sink = events.append
    proc.add_request(0, _params(payload))
    full = greedy_ids(VOCAB, (PREFIX + "B777' ").encode())
    for n in range(len(greedy_ids(VOCAB, PREFIX.encode())), len(full) + 1):
        _commit(rs, 0, [1], full[:n])
        logits = torch.zeros(1, len(VOCAB))
        if n < len(full):
            logits[0, full[n]] = 20.0  # the model is sure of the token it then writes
        proc.apply(logits, _ctx([0]))
    last = events[-1]
    assert last["event"] == "question_span"
    assert last["mass_off_set"] > 0.9   # it wanted "7", which leaves the value set ...
    assert last["mass_out"] < 0.1       # ... but stays in the question span, so the penalty does not hit it


def _spec_ctx(rows):
    """Speculative decoding's layout: (slot, position of the row's input token, that token) per logits row."""
    slots = list(dict.fromkeys(slot for slot, _, _ in rows))
    return SimpleNamespace(idx_mapping_np=np.array(slots),
                           expanded_idx_mapping=torch.tensor([slot for slot, _, _ in rows]),
                           pos=torch.tensor([pos for _, pos, _ in rows]),
                           input_ids=torch.tensor([tid for _, _, tid in rows]))


def test_a_draft_row_is_penalized_as_if_its_drafts_were_written(v2):
    """invariant: with speculative decoding each draft row gets the penalty its own prefix (committed tokens, then the
    drafts before it) calls for, and a draft never moves the request's own state."""
    proc, rs = _make(v2)
    proc.add_request(0, _params(PAYLOAD))
    out = greedy_ids(VOCAB, PREFIX.encode())
    _commit(rs, 0, [1], out)
    n = 1 + len(out)
    b5, a, zero1 = VOCAB.index(b"B5"), VOCAB.index(b"A"), VOCAB.index(b"01")
    logits = torch.zeros(3, len(VOCAB))
    proc.apply(logits, _spec_ctx([(0, n - 1, out[-1]), (0, n, b5), (0, n + 1, zero1)]))
    assert logits[0, b5] == 0 and logits[0, a] < 0        # at the value: "B5" stays
    assert logits[1, zero1] == 0 and logits[1, b5] < 0    # after the draft "B5": "01" stays, another "B5" leaves
    assert logits[2, VOCAB.index(b"'")] == 0              # after "B501": the closing quote stays
    assert logits[2, zero1] < 0

    logits = torch.zeros(2, len(VOCAB))
    proc.apply(logits, _spec_ctx([(0, n - 1, out[-1]), (0, n, a)]))  # the drafts above were all rejected
    assert proc.slots[0].seen == len(out)
    assert logits[0, b5] == 0 and logits[0, a] < 0        # the request's state is still at the start of the value
    assert torch.equal(logits[1], torch.zeros(len(VOCAB)))  # after the draft "A" the literal has left: no penalty


def _spec_literal(v2, accepted: bool):
    """Writes one literal with one draft per step; the draft row after "B5" wants to leave the value set."""
    proc, rs = _make(v2)
    events = []
    proc.core.sink = events.append
    proc.add_request(0, _params(PAYLOAD))
    out = greedy_ids(VOCAB, PREFIX.encode())
    b5, a, zero1, b50 = VOCAB.index(b"B5"), VOCAB.index(b"A"), VOCAB.index(b"01"), VOCAB.index(b"B50")
    _commit(rs, 0, [1], out)
    n = 1 + len(out)
    logits = torch.full((2, len(VOCAB)), -30.0)
    logits[0, b5 if accepted else b50] = 20.0  # sure of the token it then writes
    logits[1, a] = logits[1, zero1] = 20.0      # half of the mass leaves
    proc.apply(logits, _spec_ctx([(0, n - 1, out[-1]), (0, n, b5)]))
    rest = [b5, zero1] if accepted else [b50, VOCAB.index(b"1")]
    out += rest
    _commit(rs, 0, [1], out)
    close = VOCAB.index(b"' ")  # the literal ends at the byte after its quote (a doubled '' would reopen it)
    logits = torch.full((1, len(VOCAB)), -30.0)
    logits[0, close] = 20.0
    proc.apply(logits, _ctx([0]))
    _commit(rs, 0, [1], out + [close])
    proc.apply(torch.zeros(1, len(VOCAB)), _ctx([0]))
    return [e for e in events if e["event"] != "request"]


def test_a_draft_rows_mass_counts_only_once_its_drafts_are_committed(v2):
    """invariant: an event's masses come from the steps the request actually took — a rejected draft's row was never
    one of them."""
    [kept] = _spec_literal(v2, accepted=True)
    assert kept["event"] == "in_set" and kept["mass_out"] > 0.4
    [dropped] = _spec_literal(v2, accepted=False)
    assert dropped["event"] == "in_set" and dropped["mass_out"] < 0.1


def test_a_probe_spells_the_marker_through_draft_rows(v2):
    """invariant: the probe reply comes back whole with speculative decoding on — each draft row forces the reply's
    next bytes after its own drafts."""
    proc, rs = _make(v2)
    proc.add_request(0, _params(json.dumps({"probe": True})))
    _commit(rs, 0, [1], [])
    out: list[int] = []
    expected = b"quvllm/1 plugin="
    while b"".join(VOCAB[i] for i in out) != expected:
        n = 1 + len(out)
        logits = torch.randn(2, len(VOCAB))
        done = b"".join(VOCAB[i] for i in out)
        draft = greedy_ids(VOCAB, expected[len(done):])[0]  # what MTP would guess: the reply's next token
        last = out[-1] if out else 1
        proc.apply(logits, _spec_ctx([(0, n - 1, last), (0, n, draft)]))
        first = int(torch.argmax(logits[0]))
        out.append(first)
        if first == draft:                       # accepted: the draft row decides the next token too
            out.append(int(torch.argmax(logits[1])))
        _commit(rs, 0, [1], out)
    assert b"".join(VOCAB[i] for i in out) == expected
