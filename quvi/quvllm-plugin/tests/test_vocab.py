"""boundary: the bytes of each token id, as the tokenizer vLLM hands the processor gives them — including vLLM's Mistral
tokenizer mode, whose tekken pieces are text and, for part of a character, bytes."""

import sys
import types
from enum import Enum
from types import SimpleNamespace

from quvllm.vocab import token_bytes_from_tokenizer


class _Policy(Enum):
    IGNORE = "ignore"
    KEEP = "keep"


class _Tekken:
    """mistral_common's Tekkenizer, as far as the processor reads it: special tokens first, then byte pieces."""

    pieces = [b"<unk>", b"[TOOL_CALLS]", b"[ARGS]", b"Execute", b"\xec\x84", b"\x9c", b" \xc3\xa9"]
    n_words = len(pieces)

    def id_to_byte_piece(self, i, special_token_policy=_Policy.IGNORE):
        if i < 3 and special_token_policy is not _Policy.KEEP:
            return b""
        return self.pieces[i]


def test_mistral_tokenizer_mode_takes_tekken_byte_pieces(monkeypatch):
    base = types.ModuleType("mistral_common.tokens.tokenizers.base")
    base.SpecialTokenPolicy = _Policy
    for name in ("mistral_common", "mistral_common.tokens", "mistral_common.tokens.tokenizers"):
        monkeypatch.setitem(sys.modules, name, types.ModuleType(name))
    monkeypatch.setitem(sys.modules, base.__name__, base)
    vllm_mistral = SimpleNamespace(tokenizer=_Tekken())  # vLLM's MistralTokenizer keeps the tekken as `.tokenizer`
    assert token_bytes_from_tokenizer(vllm_mistral, 9) == _Tekken.pieces + [b"", b""]


class _HfTokenizer:
    def __init__(self, pieces, added=()):
        self.pieces = pieces
        self.added = added

    def __len__(self):
        return len(self.pieces)

    def get_added_vocab(self):
        return {self.pieces[i]: i for i in self.added}

    def convert_ids_to_tokens(self, ids):
        return [self.pieces[i] for i in ids]


def test_a_sentencepiece_vocabulary_is_not_read_as_byte_level():
    """incident: 2026-12-04, Gemma 4 and VAETKI read <0xEB> as its text and "ón" as Latin-1, so a value in the set
    written with those tokens left it."""
    sp = _HfTokenizer(["▁the", "▁of", "ón", "<0xEB>", "얌", "<tool_call>"], added=(5,))
    assert token_bytes_from_tokenizer(sp) == [b" the", b" of", "ón".encode(), b"\xeb", "얌".encode(), b"<tool_call>"]
    byte_level = _HfTokenizer(["Ġthe", "Ġof", "Ã³n", "ìĹ"])
    assert token_bytes_from_tokenizer(byte_level) == [b" the", b" of", "ón".encode(), b"\xec\x97"]


def test_a_tokenizer_without_added_vocabulary_has_no_control_tokens():
    from quvllm.vocab import added_ids

    assert added_ids(SimpleNamespace()) == frozenset()
