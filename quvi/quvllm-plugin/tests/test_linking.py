"""invariant: a linking request is scored on the box that serves it — the head over each listed position's hidden state,
collected over the steps its prompt is computed in — and its output spells the picked positions (p >= threshold, or the
likeliest when none reaches it) as `quvllm/1 i=p,...` in the order asked, then ends. Nothing is written, with or
without the capture directory; positions it cannot read answer `skipped`. vLLM's model runners are stubbed."""

import base64
import json
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from helpers import toy_vocab
from quvllm import PAYLOAD_KEY, capture, linking, payload, positions
from quvllm.decision import HeadCache
from quvllm.linking import LinkingReadout
from quvllm.vocab import VocabIndex

VOCAB = toy_vocab([b"<eos>"])
EOS = VOCAB.index(b"<eos>")


class _Sink(list):
    enabled = True

    def __call__(self, event):
        self.append(event)


def _core():
    return SimpleNamespace(vocab=VocabIndex(VOCAB), sink=_Sink(), heads=HeadCache(), eos_id=EOS)


def _b64(t):
    return base64.b64encode(t.to(torch.float32).numpy().tobytes()).decode()


# needed when h[0] is high: z_needed = 10 * h[0], z_not = 0
HEAD = {"dim": 2, "A": _b64(torch.tensor([[10.0, 0.0], [0.0, 0.0]])), "b": [0.0, 0.0],
        "mean": _b64(torch.zeros(2)), "scale": _b64(torch.ones(2))}


def _body(offsets, threshold=0.5, head=HEAD):
    return {"positions": offsets, "linking": {"threshold": threshold, "head": head}}


def _spell(readout) -> bytes:
    out = []
    for _ in range(200):
        row = readout(out, torch.zeros(len(VOCAB)))
        tid = int(torch.argmax(row))
        if tid == EOS:
            return b"".join(VOCAB[i] for i in out)
        out.append(tid)
    raise AssertionError("no end token")


def test_a_malformed_linking_spec_is_refused():
    assert payload.parse(json.dumps(_body([2]))).linking["threshold"] == 0.5
    for bad in ({"linking": {"threshold": 0.5, "head": HEAD}},  # no positions
                _body([2], threshold=1.5), _body([2], threshold=True), _body([2], head=None),
                _body([2], head={**HEAD, "b": [0.0]}), _body([2], head={**HEAD, "A": _b64(torch.zeros(3))}),
                _body([2], head={**HEAD, "dim": 0})):
        with pytest.raises(ValueError):
            payload.parse(json.dumps(bad))


def test_the_reply_spells_the_picks_in_the_order_asked_or_the_likeliest_one():
    assert linking.reply([0.2, 0.91, 0.5, 0.49], 0.5) == b"quvllm/1 1=0.91,2=0.50"
    assert linking.reply([0.2, 0.31, 0.05], 0.5) == b"quvllm/1 1=0.31"


def _request(body, prompt_len, computed=0):
    # one byte per prompt token, so a byte offset is a token count
    prompt = [VOCAB.index(bytes([65 + i])) for i in range(prompt_len)]
    return SimpleNamespace(sampling_params=SimpleNamespace(extra_args={PAYLOAD_KEY: json.dumps(body)}),
                           prompt_token_ids=prompt, num_computed_tokens=computed, num_prompt_tokens=prompt_len)


def _runner(reqs, scheduled, hidden):
    return SimpleNamespace(
        requests=reqs, input_batch=SimpleNamespace(req_ids=list(scheduled)),
        execute_model_state=SimpleNamespace(
            hidden_states=hidden,
            scheduler_output=SimpleNamespace(num_scheduled_tokens=scheduled, finished_req_ids=set())))


@pytest.fixture
def no_dir(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path / "absent")
    return tmp_path


def test_positions_are_scored_over_the_chunks_of_a_prompt_and_the_reply_spells_the_picks(no_dir):
    core = _core()
    watcher = positions.PositionWatcher(core)
    body = _body([2, 4, 6], threshold=0.6)  # tokens 1, 3, 5
    req = _request(body, 6)
    readout = LinkingReadout(core, payload.parse(json.dumps(body)).linking, "t")

    watcher.step(_runner({"r": req}, {"r": 3}, torch.tensor([[0.0, 0], [1.0, 0], [0.0, 0]])))  # tokens 0-2
    assert capture.ready_rows() == frozenset()  # not the answer slot yet
    req.num_computed_tokens = 3
    watcher.step(_runner({"r": req}, {"r": 3}, torch.tensor([[0.0, 0], [0.0, 0], [-1.0, 0]])))  # tokens 3-5
    assert capture.ready_rows() == frozenset({0})
    readout.take_positions(capture.step_positions()[0])

    assert _spell(readout) == b"quvllm/1 0=1.00"  # token 1 (h=1) passes; token 3 (h=0) is 0.5, token 5 about 0
    assert list(no_dir.iterdir()) == []
    assert core.sink[-1] == {"trace_id": "t", "event": "linking", "positions": 3, "picked": 1}


def test_a_threshold_at_the_middle_picks_every_position_at_or_above_it(no_dir):
    core = _core()
    watcher = positions.PositionWatcher(core)
    body = _body([2, 4, 6], threshold=0.5)
    watcher.step(_runner({"r": _request(body, 6)}, {"r": 6},
                         torch.tensor([[0.0, 0], [1.0, 0], [0.0, 0], [0.0, 0], [0.0, 0], [-1.0, 0]])))
    readout = LinkingReadout(core, payload.parse(json.dumps(body)).linking, "t")
    readout.take_positions(capture.step_positions()[0])

    assert _spell(readout) == b"quvllm/1 0=1.00,1=0.50"


@pytest.mark.parametrize("computed,head,reason", [(3, HEAD, "prefix_cached"),
                                                  (0, {**HEAD, "dim": 3, "A": _b64(torch.zeros(6)),
                                                       "mean": _b64(torch.zeros(3)), "scale": _b64(torch.ones(3))},
                                                   "dim")])
def test_positions_that_cannot_be_read_answer_skipped(no_dir, computed, head, reason):
    core = _core()
    watcher = positions.PositionWatcher(core)
    body = _body([2, 4], head=head)
    watcher.step(_runner({"r": _request(body, 4, computed=computed)}, {"r": 4 - computed}, torch.zeros(4 - computed, 2)))
    readout = LinkingReadout(core, payload.parse(json.dumps(body)).linking, "t")
    readout.take_positions(capture.step_positions()[0])

    assert _spell(readout) == b"skipped"
    assert core.sink[-1] == {"trace_id": "t", "event": "linking_skipped", "reason": reason}


def test_without_a_step_read_the_reply_is_skipped():
    core = _core()
    readout = LinkingReadout(core, payload.parse(json.dumps(_body([2]))).linking, "t")
    readout.take_positions(None)
    assert _spell(readout) == b"skipped"
