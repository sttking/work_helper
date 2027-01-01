"""invariant: a request that lists byte offsets and a capture id gets the final hidden state at the token that ends
each offset written once under that id, whatever steps its prompt is computed in; nothing is written when the prefix
cache served a wanted token or an offset lies past the prompt, and a failure in the capture never reaches the step.
vLLM's model runner is stubbed with the shape `positions` relies on."""

import json
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from quvllm import PAYLOAD_KEY, capture, payload, positions

# one byte per token, so a byte offset is a token count
TOKEN_BYTES = [bytes([65 + i]) for i in range(26)]


def _core(events):
    return SimpleNamespace(vocab=SimpleNamespace(token_bytes=TOKEN_BYTES), sink=_Sink(events))


class _Sink:
    enabled = True

    def __init__(self, events):
        self.events = events

    def __call__(self, e):
        self.events.append(e)


def _request(offsets, prompt, computed=0, capture_id="wf-1:0"):
    body = {"capture": capture_id, "positions": offsets}
    return SimpleNamespace(
        sampling_params=SimpleNamespace(extra_args={PAYLOAD_KEY: json.dumps(body)}),
        prompt_token_ids=prompt, num_computed_tokens=computed)


def _runner(reqs, scheduled, hidden, finished=()):
    return SimpleNamespace(
        requests=reqs, input_batch=SimpleNamespace(req_ids=list(scheduled)),
        execute_model_state=SimpleNamespace(
            hidden_states=hidden,
            scheduler_output=SimpleNamespace(num_scheduled_tokens=scheduled, finished_req_ids=set(finished))))


def test_payload_takes_positions_only_with_a_capture_id_or_linking():
    assert payload.parse(json.dumps({"capture": "a", "positions": [3, 9]})).positions == (3, 9)
    assert payload.parse(json.dumps({"capture": "a"})).positions == ()
    assert payload.parse(json.dumps({"positions": [1] * payload.MAX_POSITIONS, "capture": "a"})).positions
    for bad in ({"positions": [3]}, {"capture": "a", "positions": []}, {"capture": "a", "positions": [0]},
                {"capture": "a", "positions": [True]}, {"capture": "a", "positions": "3"},
                {"capture": "a", "positions": [1] * (payload.MAX_POSITIONS + 1)}):
        with pytest.raises(ValueError):
            payload.parse(json.dumps(bad))


def test_an_offset_is_the_token_that_holds_its_last_byte_before_it():
    ends = positions.token_ends([0, 1, 2, 3], [b"A", b"BC", b"D", b"EF"])
    assert ends == [1, 3, 4, 6]
    assert positions.locate([1, 2, 3, 4, 6], ends) == [0, 1, 1, 2, 3]  # 2 straddles BC: read whole
    assert positions.locate([7], ends) is None


def test_the_rows_of_each_offset_are_written_once_in_the_order_asked(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    events = []
    watcher = positions.PositionWatcher(_core(events))
    hidden = torch.arange(24, dtype=torch.float32).reshape(6, 4)  # request a takes rows 0-3, request b rows 4-5
    prompt = list(range(4))
    runner = _runner({"a": _request([4, 2], prompt), "b": SimpleNamespace(
        sampling_params=SimpleNamespace(extra_args={}), prompt_token_ids=[0, 1], num_computed_tokens=0)},
        {"a": 4, "b": 2}, hidden)

    watcher.step(runner)
    watcher.step(runner)

    saved = torch.load(tmp_path / "wf-1:0.pos.pt")
    assert torch.equal(saved["h"], torch.stack([hidden[3], hidden[1]]))
    assert saved["tokens"].tolist() == [3, 1] and saved["ends"].tolist() == [4, 2]
    assert [e["event"] for e in events] == ["capture_positions"]


def test_a_prompt_computed_in_chunks_is_collected_over_the_steps(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    watcher = positions.PositionWatcher(_core([]))
    req = _request([2, 6], list(range(8)))
    first = torch.arange(12, dtype=torch.float32).reshape(3, 4)  # tokens 0-2 of a 5-token step with a leading request
    second = torch.arange(100, 120, dtype=torch.float32).reshape(5, 4)  # tokens 3-7
    lead = SimpleNamespace(sampling_params=SimpleNamespace(extra_args={}), prompt_token_ids=[0], num_computed_tokens=0)

    watcher.step(_runner({"lead": lead, "r": req}, {"lead": 0, "r": 3}, first))
    assert not (tmp_path / "wf-1:0.pos.pt").exists()
    req.num_computed_tokens = 3
    watcher.step(_runner({"lead": lead, "r": req}, {"lead": 0, "r": 5}, second))

    saved = torch.load(tmp_path / "wf-1:0.pos.pt")
    assert torch.equal(saved["h"], torch.stack([first[1], second[2]]))


@pytest.mark.parametrize("offsets,computed,reason", [([5], 0, "past_prompt"), ([2, 4], 3, "prefix_cached")])
def test_a_wanted_token_that_is_not_computed_writes_nothing(tmp_path, monkeypatch, offsets, computed, reason):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    events = []
    watcher = positions.PositionWatcher(_core(events))
    req = _request(offsets, [0, 1, 2, 3], computed=computed)

    watcher.step(_runner({"a": req}, {"a": 4 - computed}, torch.zeros(4, 4)))

    assert list(tmp_path.iterdir()) == []
    assert events == [{"trace_id": "wf-1:0", "event": "capture_skipped", "reason": reason}]


def test_install_wraps_sample_tokens_once_and_a_failure_does_not_reach_the_step(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)

    class Runner:
        execute_model_state = None

        def sample_tokens(self, grammar):
            return ("sampled", grammar)

    positions.install(Runner, _core([]))
    positions.install(Runner, _core([]))
    assert Runner().sample_tokens("g") == ("sampled", "g")  # no state: left alone

    Runner.execute_model_state = SimpleNamespace(hidden_states=torch.zeros(1, 1), scheduler_output=None)
    assert Runner().sample_tokens("g") == ("sampled", "g")  # the watcher raises; the step goes on


def test_without_the_capture_directory_positions_are_read_but_no_capture_is_written(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path / "absent")
    events = []
    watcher = positions.PositionWatcher(_core(events))

    watcher.step(_runner({"a": _request([2], [0, 1, 2, 3])}, {"a": 4}, torch.zeros(4, 4)))

    assert events == [{"trace_id": "wf-1:0", "event": "capture_skipped", "reason": "no_dir"}]
    assert capture.ready_rows() == frozenset({0}) and capture.step_positions()[0].done


def test_a_row_is_an_answer_slot_only_on_the_step_that_computes_the_last_prompt_token(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path / "absent")
    watcher = positions.PositionWatcher(_core([]))
    long = _request([2], list(range(8)), computed=0)
    long.num_prompt_tokens = 8
    short = _request([1], [0, 1], computed=0, capture_id="wf-2")
    short.num_prompt_tokens = 2
    decoding = _request([1], [0, 1], computed=2, capture_id="wf-3")
    decoding.num_prompt_tokens = 2
    reqs = {"long": long, "short": short, "decoding": decoding}

    watcher.step(_runner(reqs, {"long": 3, "short": 2, "decoding": 1}, torch.zeros(6, 4)))
    assert capture.ready_rows() == frozenset({1, 2})  # long still has 5 prompt tokens to go

    long.num_computed_tokens = 3
    watcher.step(_runner(reqs, {"long": 5}, torch.zeros(5, 4)))
    assert capture.ready_rows() == frozenset({0})


def test_a_step_with_nothing_to_read_leaves_every_row_counted():
    capture.set_ready_rows(frozenset({1}))
    positions.PositionWatcher(_core([])).step(SimpleNamespace(execute_model_state=None))
    assert capture.ready_rows() is None


def test_install_wraps_always_and_a_failing_watcher_leaves_every_row_counted(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path / "absent")

    class Runner:
        execute_model_state = SimpleNamespace(hidden_states=torch.zeros(1, 1), scheduler_output=SimpleNamespace(
            num_scheduled_tokens={"a": 1}, finished_req_ids=set()))
        input_batch = SimpleNamespace(req_ids=["a"])
        requests = {}

        def sample_tokens(self):
            return capture.ready_rows()

    original = Runner.sample_tokens
    positions.install(Runner, _core([]))
    assert Runner.sample_tokens is not original
    assert Runner().sample_tokens() == frozenset({0})  # no request state: counted

    Runner.input_batch = None  # the watcher raises
    assert Runner().sample_tokens() is None


def test_the_route_answers_positions_with_the_capture_and_removes_both_files(tmp_path, monkeypatch):
    import asyncio
    import base64

    from quvllm import capture_route

    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    h = torch.arange(8, dtype=torch.float32).reshape(2, 4)
    torch.save({"id": "x", "h": h, "tokens": torch.tensor([3, 1]), "ends": torch.tensor([4, 2])}, tmp_path / "x.pos.pt")
    sent = []

    async def send(m):
        sent.append(m)

    async def receive():
        return {}

    asyncio.run(capture_route.CaptureRoute(None)({"type": "http", "method": "GET", "path": "/quvllm/capture/x"},
                                                 receive, send))

    body = json.loads(sent[1]["body"])
    assert sent[0]["status"] == 200 and "h" not in body
    pos = body["positions"]
    assert (pos["dim"], pos["tokens"], pos["ends"]) == (4, [3, 1], [4, 2])
    assert torch.frombuffer(bytearray(base64.b64decode(pos["h"])), dtype=torch.float32).reshape(2, 4).equal(h)
    assert list(tmp_path.iterdir()) == []
