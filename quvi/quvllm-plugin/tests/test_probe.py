"""invariant: a probe is answered with the marker quvi looks for, then this package's version, whether hidden states
can be read here and whether a capture can be written here, then the end token, so the model writes nothing after the
fields that quvi could misread."""

from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from helpers import toy_vocab
from quvllm import __version__, capture
from quvllm.penalty import PROBE_MARKER, ProbePenalty, probe_reply
from quvllm.vocab import VocabIndex

VOCAB = toy_vocab()
EOS = 1


def _spell(hidden: str, eos_id, steps: int) -> list[int]:
    core = SimpleNamespace(vocab=VocabIndex(VOCAB), eos_id=eos_id, hidden_states=lambda: hidden)
    probe = ProbePenalty(core)
    out: list[int] = []
    for _ in range(steps):
        logits = torch.randn(len(VOCAB))
        probe(out, logits)
        out.append(int(torch.argmax(logits)))
    return out


@pytest.mark.parametrize("hidden,mounted,written", [("yes", True, "yes"), ("yes", False, "no"), ("runner", True, "yes")])
def test_the_reply_carries_the_version_and_the_hidden_state_report_then_ends(hidden, mounted, written, tmp_path,
                                                                             monkeypatch):
    monkeypatch.setattr(capture, "CAPTURE_DIR", tmp_path if mounted else tmp_path / "absent")
    reply = f"quvllm/1 plugin={__version__} hidden={hidden} capture={written}".encode()
    assert probe_reply(hidden) == reply and reply.startswith(PROBE_MARKER)

    out = _spell(hidden, EOS, len(reply) + 1)

    assert b"".join(VOCAB[i] for i in out[:-1]) == reply
    assert out[-1] == EOS


def test_without_an_end_token_the_output_is_left_alone_after_the_reply():
    reply = probe_reply("yes")

    out = _spell("yes", None, len(reply) + 3)

    assert b"".join(VOCAB[i] for i in out).startswith(reply)
