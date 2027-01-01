"""invariant: a PROMPT_JUDGE rule scores the prompt once, at the answer slot, from the hidden state of the last prompt
token; a label it enforces at or over its threshold means nothing is decoded — the output spells the refusal marker and
ends — while a prompt under every threshold is decoded under the request's other rules. A prompt the head cannot score
is let through and says why; the events carry scores and label names, never text."""

import base64
import json
import struct
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from quvllm import PAYLOAD_KEY, payload as payload_mod
from quvllm.judge import refusal
from quvllm.penalty import JudgedRequestPenalty, PenaltyCore
from quvllm.vocab import _bytes_to_unicode

from helpers import greedy_ids, toy_vocab

VOCAB = toy_vocab(["漢".encode(), "한".encode(), b"[quvllm:blocked ", b"PII", b"INJECTION", b"]"])
EOS = VOCAB.index(b"\n")
DIM = 4
BYTE_ALPHABET = _bytes_to_unicode()


class _Tokenizer:
    eos_token_id = EOS

    def __len__(self):
        return len(VOCAB)

    def get_added_vocab(self):
        return {}

    def convert_ids_to_tokens(self, ids):
        return ["".join(BYTE_ALPHABET[b] for b in VOCAB[i]) if VOCAB[i] else None for i in ids]


def _b64(values) -> str:
    return base64.b64encode(struct.pack(f"<{len(values)}f", *values)).decode()


# label PII reads hidden[0], INJECTION reads hidden[1]; mean 0, scale 1
HEAD = {"dim": DIM, "A": _b64([1, 0, 0, 0, 0, 1, 0, 0]), "b": [0.0, 0.0], "mean": _b64([0] * DIM),
        "scale": _b64([1] * DIM)}


def judge_rule(enforce=True, thresholds=(0.5, 0.5), head=HEAD, labels=("PII", "INJECTION")):
    return {"kind": "PROMPT_JUDGE", "site": "PROMPT", "labels": list(labels), "thresholds": list(thresholds),
            "enforce": enforce, "head": head}


def body(*rules):
    return {"format": "qwen3_xml", "reasoning": False, "trace_id": "t", "rules": list(rules)}


def make(events=None):
    core = PenaltyCore(_Tokenizer(), len(VOCAB), torch.device("cpu"), lambda: "yes")
    if events is not None:
        core.sink = events.append
    return core


def request(core, b):
    return core.request(SimpleNamespace(extra_args={PAYLOAD_KEY: json.dumps(b)}, temperature=1.0))


def hidden(*values):
    return torch.tensor([list(values)], dtype=torch.float32)


def spell_all(req, steps=40) -> bytes:
    out = []
    for _ in range(steps):
        req.feed(out[-1:] if out else [])
        logits = req.apply(torch.zeros(len(VOCAB)))
        tid = int(torch.argmax(logits))
        out.append(tid)
        if tid == EOS:
            break
    return b"".join(VOCAB[i] for i in out)


def test_a_prompt_over_an_enforced_threshold_is_not_decoded_but_refused():
    events = []
    req = request(make(events), body(judge_rule()))
    assert isinstance(req, JudgedRequestPenalty)
    req.take_hidden(hidden(3.0, -3.0, 0, 0), 0, 1)  # PII 0.95, INJECTION 0.05
    assert spell_all(req) == refusal(["PII"]) + b"\n"
    judged = [e for e in events if e["event"] == "judge"]
    assert len(judged) == 1 and judged[0]["hit"] == ["PII"] and judged[0]["blocked"] == ["PII"]


def test_both_labels_can_hit_at_once():
    req = request(make(), body(judge_rule()))
    req.take_hidden(hidden(3.0, 3.0, 0, 0), 0, 1)
    assert spell_all(req) == refusal(["PII", "INJECTION"]) + b"\n"


def test_a_prompt_under_every_threshold_is_decoded_under_the_other_rules():
    charset = {"kind": "CHARSET_PENALTY", "site": "ANSWER_TEXT", "sets": ["HAN"], "epsilon": 0.0, "allow": ""}
    req = request(make(), body(judge_rule(), charset))
    req.take_hidden(hidden(-3.0, -3.0, 0, 0), 0, 1)
    logits = req.apply(torch.zeros(len(VOCAB)))
    assert torch.isneginf(logits[VOCAB.index("漢".encode())])  # the charset rule acts
    assert logits[VOCAB.index("한".encode())] == 0
    assert req.judge.target is None


def test_measure_only_logs_and_never_refuses():
    events = []
    req = request(make(events), body(judge_rule(enforce=False)))
    req.take_hidden(hidden(3.0, 3.0, 0, 0), 0, 1)
    assert float(req.apply(torch.zeros(len(VOCAB))).abs().sum()) == 0
    judged = [e for e in events if e["event"] == "judge"][0]
    assert judged["hit"] == ["PII", "INJECTION"] and judged["blocked"] == []


def test_a_label_measured_only_is_logged_while_an_enforced_one_refuses():
    events = []
    req = request(make(events), body({**judge_rule(), "enforce": [False, True]}))
    req.take_hidden(hidden(3.0, 3.0, 0, 0), 0, 1)
    assert spell_all(req) == refusal(["INJECTION"]) + b"\n"
    judged = [e for e in events if e["event"] == "judge"][0]
    assert judged["hit"] == ["PII", "INJECTION"] and judged["blocked"] == ["INJECTION"]


def test_a_prompt_the_head_cannot_score_is_let_through_and_says_why():
    for take, reason in ((lambda r: r.take_hidden(None, -1, 0), "no_hidden"),
                         (lambda r: r.take_hidden(torch.zeros(1, DIM + 2), 0, 1), "dim")):
        events = []
        req = request(make(events), body(judge_rule()))
        take(req)
        assert float(req.apply(torch.zeros(len(VOCAB))).abs().sum()) == 0
        assert [e.get("skipped") for e in events if e["event"] == "judge"] == [reason]


def test_a_row_before_the_answer_slot_is_neither_judged_nor_changed():
    events = []
    req = request(make(events), body(judge_rule()))
    req.waiting = True
    assert float(req.apply(torch.zeros(len(VOCAB))).abs().sum()) == 0
    assert not req.judge.decided and not [e for e in events if e["event"] == "judge"]


def test_the_verdict_is_taken_once_and_a_draft_fork_keeps_spelling():
    req = request(make(), body(judge_rule()))
    req.take_hidden(hidden(3.0, -3.0, 0, 0), 0, 1)
    req.take_hidden(hidden(-3.0, -3.0, 0, 0), 0, 1)  # a later step's hidden state does not reopen the verdict
    first = int(torch.argmax(req.apply(torch.zeros(len(VOCAB)))))
    trial = req.fork()
    trial.feed([first])
    second = int(torch.argmax(trial.apply(torch.zeros(len(VOCAB)))))
    assert (VOCAB[first] + VOCAB[second]) == refusal(["PII"])[:len(VOCAB[first] + VOCAB[second])]
    assert req.judge.out == b""  # the fork's feeding leaves the request alone


def test_events_carry_scores_and_names_never_text():
    events = []
    req = request(make(events), body(judge_rule()))
    req.take_hidden(hidden(3.0, 3.0, 0, 0), 0, 1)
    req.apply(torch.zeros(len(VOCAB)))
    judged = [e for e in events if e["event"] == "judge"][0]
    assert set(judged) == {"trace_id", "event", "labels", "enforce", "probs", "hit", "blocked"}
    assert events[0]["judge"] == ["PII", "INJECTION"]


@pytest.mark.parametrize("rule", [
    judge_rule(labels=()), judge_rule(labels=("PII", "PII")), judge_rule(labels=("P I",), thresholds=(0.5,)),
    judge_rule(thresholds=(0.5,)), judge_rule(thresholds=(0.0, 0.5)), judge_rule(head={**HEAD, "dim": 3}),
    judge_rule(head={**HEAD, "b": [0.0]}), {**judge_rule(), "enforce": "yes"}, {**judge_rule(), "enforce": [True]},
    {k: v for k, v in judge_rule().items() if k != "head"},
])
def test_a_malformed_judge_rule_is_refused(rule):
    with pytest.raises(ValueError):
        payload_mod.parse(json.dumps(body(rule)))


def test_a_request_carries_one_judge():
    with pytest.raises(ValueError):
        payload_mod.parse(json.dumps(body(judge_rule(), judge_rule())))
