"""invariant: a decision request scores its answer slot over its labels (label logits, plus the head over the
standardized hidden state when one is sent), spells the probabilities as `L=p,...` in label order and then ends; it
changes nothing it does not force. A malformed spec is refused; a label that is not one token, or a head with no
hidden state, answers `skipped`. The capture route serves a written hidden state once."""

import asyncio
import base64
import json
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from helpers import greedy_ids, toy_vocab
from quvllm import capture, capture_route, decision, payload
from quvllm.decision import DecisionReadout, HeadCache
from quvllm.vocab import VocabIndex

VOCAB = toy_vocab([b"A", b"B", b"C", b"=", b",", b"0.", b"<eos>"] + [str(d).encode() for d in range(10)])
EOS = VOCAB.index(b"<eos>")


def core():
    return SimpleNamespace(vocab=VocabIndex(VOCAB), sink=_Sink(), heads=HeadCache(), eos_id=EOS)


class _Sink(list):
    enabled = True

    def __call__(self, event):
        self.append(event)


def b64(t):
    return base64.b64encode(t.to(torch.float32).numpy().tobytes()).decode()


def run(readout, logits_row):
    """Greedy decode with the readout forcing tokens; returns the bytes spelled before the end token."""
    out = []
    for _ in range(200):
        row = readout(out, logits_row.clone())
        tid = int(torch.argmax(row))
        if tid == EOS:
            return b"".join(VOCAB[i] for i in out)
        out.append(tid)
    raise AssertionError("no end token")


def probs(text: bytes) -> dict:
    return {k: float(v) for k, v in (p.split("=") for p in text.decode().split(","))}


def logits_with(**label_logits):
    row = torch.zeros(len(VOCAB))
    for label, v in label_logits.items():
        row[VOCAB.index(label.encode())] = v
    return row


def test_untrained_scores_are_the_label_logits_softmaxed():
    r = DecisionReadout(core(), decision.parse({"labels": ["A", "B", "C"]}), "")
    p = probs(run(r, logits_with(A=0.0, B=1.0, C=-1.0)))
    expect = torch.softmax(torch.tensor([0.0, 1.0, -1.0]), 0).tolist()
    assert list(p) == ["A", "B", "C"]
    assert all(abs(p[k] - e) < 1e-4 for k, e in zip("ABC", expect))


def test_head_moves_the_scores_by_A_times_standardized_h_plus_b():
    dim = 4
    h = torch.tensor([1.0, 2.0, 3.0, 4.0])
    mean, scale = torch.tensor([1.0, 1.0, 1.0, 1.0]), torch.tensor([1.0, 1.0, 2.0, 2.0])
    a = torch.zeros(3, dim)
    a[2, 3] = 1.0  # C reads the last standardized dimension, (4-1)/2 = 1.5
    head = {"dim": dim, "A": b64(a), "b": [0.0, 0.5, 0.0], "mean": b64(mean), "scale": b64(scale)}
    r = DecisionReadout(core(), decision.parse({"labels": ["A", "B", "C"], "head": head}), "")
    r.take_hidden(torch.stack([torch.zeros(dim), h]), 1, 2)
    p = probs(run(r, logits_with(A=0.0, B=0.0, C=0.0)))
    expect = torch.softmax(torch.tensor([0.0, 0.5, 1.5]), 0).tolist()
    assert all(abs(p[k] - e) < 1e-4 for k, e in zip("ABC", expect))


def test_a_readout_whose_prompt_is_not_finished_leaves_the_row_alone_and_scores_once_it_is():
    r = DecisionReadout(core(), decision.parse({"labels": ["A", "B"]}), "")
    row = logits_with(A=1.0, B=0.0)

    r.waiting = True
    assert torch.equal(r([], row.clone()), row) and r.target is None

    r.waiting = False
    assert probs(run(r, row))["A"] > 0.7


def test_head_without_hidden_state_answers_skipped():
    head = {"dim": 2, "A": b64(torch.zeros(2, 2)), "b": [0, 0], "mean": b64(torch.zeros(2)), "scale": b64(torch.ones(2))}
    c = core()
    r = DecisionReadout(c, decision.parse({"labels": ["A", "B"], "head": head}), "")
    assert run(r, logits_with(A=1.0)) == b"skipped"
    assert c.sink[-1]["reason"] == "no_hidden"


def test_label_that_is_not_one_token_answers_skipped():
    r = DecisionReadout(core(), decision.parse({"labels": ["AB", "C"]}), "")
    assert run(r, logits_with(C=1.0)) == b"skipped"


@pytest.mark.parametrize("spec", [
    {"labels": ["A"]},
    {"labels": ["A", "A"]},
    {"labels": ["A=", "B"]},
    {"labels": ["A", "B"], "head": {"dim": 2, "A": b64(torch.zeros(3)), "b": [0, 0], "mean": b64(torch.zeros(2)),
                                    "scale": b64(torch.ones(2))}},
])
def test_malformed_spec_is_refused(spec):
    with pytest.raises(ValueError):
        payload.parse(json.dumps({"decision": spec}))


def test_capture_route_serves_once(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    torch.save({"id": "wf-9", "h": torch.tensor([1.5, -2.0])}, tmp_path / "wf-9.pt")
    sent = []

    async def send(msg):
        sent.append(msg)

    async def app(scope, receive, send):  # vLLM
        sent.append("app")

    route = capture_route.CaptureRoute(app)
    asyncio.run(route({"type": "http", "method": "GET", "path": "/quvllm/capture/wf-9"}, None, send))
    body = json.loads(sent[1]["body"])
    assert sent[0]["status"] == 200 and body["dim"] == 2
    assert torch.equal(torch.frombuffer(bytearray(base64.b64decode(body["h"])), dtype=torch.float32),
                       torch.tensor([1.5, -2.0]))
    assert not (tmp_path / "wf-9.pt").exists()

    sent.clear()
    asyncio.run(route({"type": "http", "method": "GET", "path": "/quvllm/capture/wf-9"}, None, send))
    assert sent[0]["status"] == 404
    sent.clear()
    asyncio.run(route({"type": "http", "method": "POST", "path": "/v1/completions"}, None, send))
    assert sent == ["app"]


def test_a_decision_capture_carries_the_raw_label_logits(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    r = DecisionReadout(core(), decision.parse({"labels": ["A", "B", "C"]}), "wf-10")
    r.take_hidden(torch.tensor([[0.5, -1.0]]), 0, 1)
    run(r, logits_with(A=2.0, B=-30.0, C=0.25))

    saved = torch.load(tmp_path / "wf-10.pt")
    assert torch.equal(saved["h"], torch.tensor([0.5, -1.0]))
    # unrounded: B is far below what 4 spelled decimals can show
    assert saved["label_logits"].tolist() == [2.0, -30.0, 0.25]

    sent = []

    async def send(msg):
        sent.append(msg)

    asyncio.run(capture_route.CaptureRoute(None)({"type": "http", "method": "GET", "path": "/quvllm/capture/wf-10"},
                                                  None, send))
    assert json.loads(sent[1]["body"])["labelLogits"] == [2.0, -30.0, 0.25]
