"""invariant: a request carrying a capture id gets the final hidden state at its own batch row written once under that
id, with its logits untouched; nothing is written when the rows of the hidden states do not match the batch or the
capture directory is absent, and a malformed id is refused. vLLM's V1 adapter base and model LogitsProcessor are
stubbed with the shape the adapter relies on."""

import json
import sys
import types
from functools import partial
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

import quvllm
from quvllm import capture, payload
from test_processor_v2 import VOCAB, _Tokenizer


def test_payload_takes_a_capture_id_and_refuses_a_path():
    assert payload.parse(json.dumps({"capture": "wf-1:0"})).capture == "wf-1:0"
    assert payload.parse(json.dumps({})).capture == ""
    with pytest.raises(ValueError):
        payload.parse(json.dumps({"capture": "../../etc/passwd"}))


def test_writes_the_row_once_and_leaves_logits_alone(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    events = []
    cap = capture.DecisionCapture("wf-1:0", events.append, enabled=True)
    hidden = torch.arange(12, dtype=torch.float32).reshape(3, 4)
    logits = torch.zeros(5)

    assert cap([], logits) is logits
    cap.capture(hidden, 1, 3)
    cap.capture(hidden * 0, 1, 3)

    saved = torch.load(tmp_path / "wf-1:0.pt")
    assert saved["id"] == "wf-1:0"
    assert torch.equal(saved["h"], hidden[1])
    assert [e["event"] for e in events] == ["capture"]


@pytest.mark.parametrize("hidden,rows,reason", [
    (torch.zeros(2, 4), 3, "rows"),
    (None, 3, "rows"),
])
def test_rows_that_do_not_match_the_batch_write_nothing(tmp_path, monkeypatch, hidden, rows, reason):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    events = []
    capture.DecisionCapture("wf-2", events.append, enabled=True).capture(hidden, 0, rows)
    assert list(tmp_path.iterdir()) == []
    assert events == [{"trace_id": "wf-2", "event": "capture_skipped", "reason": reason}]


def test_no_directory_writes_nothing(tmp_path, monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path / "absent")
    events = []
    capture.DecisionCapture("wf-3", events.append, enabled=True).capture(torch.zeros(1, 4), 0, 1)
    assert events[0]["reason"] == "no_dir"


@pytest.mark.parametrize("ready,captured", [(None, True), (frozenset({2}), True), (frozenset({0, 1}), False)])
def test_v1_adapter_reads_the_request_row_of_the_hidden_states(tmp_path, monkeypatch, ready, captured):
    class ModelLogitsProcessor:  # vllm.model_executor.layers.logits_processor.LogitsProcessor
        def forward(self, lm_head, hidden_states, embedding_bias=None):
            return hidden_states @ lm_head.T

    class AdapterLogitsProcessor:  # vllm.v1.sample.logits_processor.AdapterLogitsProcessor, as of 0.32
        def __init__(self, vllm_config, device, is_pin_memory):
            self.req_info = {}

        def apply(self, logits):
            for req_idx, req_lp in self.req_info.items():
                row = logits[req_idx]
                new = req_lp(row)
                if new is not row:
                    logits[req_idx] = new
            return logits

    mods = {
        "vllm": SimpleNamespace(SamplingParams=object),
        "vllm.tokenizers": SimpleNamespace(cached_tokenizer_from_config=lambda _cfg: _Tokenizer()),
        "vllm.v1": types.ModuleType("vllm.v1"),
        "vllm.v1.sample": types.ModuleType("vllm.v1.sample"),
        "vllm.v1.sample.logits_processor": SimpleNamespace(AdapterLogitsProcessor=AdapterLogitsProcessor),
        "vllm.model_executor": types.ModuleType("vllm.model_executor"),
        "vllm.model_executor.layers": types.ModuleType("vllm.model_executor.layers"),
        "vllm.model_executor.layers.logits_processor": SimpleNamespace(LogitsProcessor=ModelLogitsProcessor),
    }
    for name, mod in mods.items():
        monkeypatch.setitem(sys.modules, name, mod)
    monkeypatch.delitem(sys.modules, "quvllm.processor", raising=False)
    monkeypatch.delattr(quvllm, "processor", raising=False)  # else the import below finds the previous run's module
    from quvllm import processor

    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path)
    cfg = SimpleNamespace(model_config=SimpleNamespace(get_vocab_size=lambda: len(VOCAB)))
    proc = processor.ValuePenaltyLogitsProcessor(cfg, torch.device("cpu"), False)
    params = SimpleNamespace(extra_args={"quvi_value_penalty": json.dumps({"capture": "wf-4"})}, temperature=0)
    proc.req_info[2] = partial(proc.new_req_logits_processor(params), [])

    hidden = torch.randn(3, 4)
    lm_head = torch.randn(len(VOCAB), 4)
    logits = ModelLogitsProcessor().forward(lm_head, hidden)
    before = logits.clone()
    capture.set_ready_rows(ready)  # a row whose prompt is still being computed is not the answer slot
    try:
        proc.apply(logits)
    finally:
        capture.set_ready_rows(None)

    if captured:
        assert torch.equal(torch.load(tmp_path / "wf-4.pt")["h"], hidden[2])
    else:
        assert not (tmp_path / "wf-4.pt").exists()
    assert torch.equal(logits, before)
