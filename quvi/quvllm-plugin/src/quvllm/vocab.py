"""Token bytes, and the set of tokens that keep the automaton alive from a given state."""

import re
from bisect import bisect_left

from .trie import DONE, LEAVE


def _bytes_to_unicode() -> dict[int, str]:
    # GPT-2 byte-level BPE alphabet: printable bytes map to themselves, the rest to U+0100 onwards.
    bs = list(range(ord("!"), ord("~") + 1)) + list(range(ord("¡"), ord("¬") + 1)) + list(range(ord("®"), ord("ÿ") + 1))
    cs = bs[:]
    n = 0
    for b in range(256):
        if b not in bs:
            bs.append(b)
            cs.append(256 + n)
            n += 1
    return dict(zip(bs, map(chr, cs)))


_BYTE_DECODER = {c: b for b, c in _bytes_to_unicode().items()}
_BYTE_PIECE = re.compile(r"<0x[0-9A-Fa-f]{2}>")


def added_ids(tokenizer) -> frozenset[int]:
    """Ids of the tokenizer's added tokens (<think>, <tool_call>, <|im_end|>). For a format whose markers are control
    tokens (Qwen4) these are the control tokens: its tokenizer never forms them from text."""
    added = getattr(tokenizer, "get_added_vocab", None)
    return frozenset((added() or {}).values()) if callable(added) else frozenset()


def token_bytes_from_tokenizer(tokenizer, vocab_size: int | None = None) -> list[bytes]:
    """Bytes each token id stands for. Unknown or unused ids get b""."""
    n = vocab_size or len(tokenizer)
    inner = getattr(tokenizer, "tokenizer", None)
    if callable(getattr(inner, "id_to_byte_piece", None)):
        return _tekken_bytes(inner, n)
    added = added_ids(tokenizer)
    pieces = tokenizer.convert_ids_to_tokens(list(range(min(n, len(tokenizer)))))
    # Byte-level BPE ("Ġ" for a space) or SentencePiece ("▁", and <0xNN> for a byte), decided once for the vocabulary:
    # a SentencePiece piece such as "ón" is spelled in the byte-level alphabet too, and would be read as other bytes.
    ordinary = [p for i, p in enumerate(pieces) if p and i not in added]
    sentencepiece = sum(p.startswith("▁") for p in ordinary) > sum(p.startswith("Ġ") for p in ordinary)
    out: list[bytes] = []
    for i, piece in enumerate(pieces):
        if piece is None:
            out.append(b"")
        elif i in added:
            # Added tokens (<think>, <tool_call>, <|im_end|>) are stored as plain text.
            out.append(piece.encode())
        elif sentencepiece and _BYTE_PIECE.fullmatch(piece):
            out.append(bytes([int(piece[3:5], 16)]))
        elif not sentencepiece and all(c in _BYTE_DECODER for c in piece):
            out.append(bytes(_BYTE_DECODER[c] for c in piece))
        else:
            out.append(piece.replace("▁", " ").encode())
    out.extend(b"" for _ in range(n - len(out)))
    return out


def _tekken_bytes(tekken, n: int) -> list[bytes]:
    # vLLM's Mistral tokenizer mode: tekken pieces are text, not the byte-level alphabet, and a piece that is part of a
    # character comes back as bytes. Special tokens ([TOOL_CALLS], [THINK]) are taken as their text.
    from mistral_common.tokens.tokenizers.base import SpecialTokenPolicy

    out: list[bytes] = []
    for i in range(min(n, tekken.n_words)):
        try:
            out.append(tekken.id_to_byte_piece(i, SpecialTokenPolicy.KEEP))
        except Exception:
            out.append(b"")
    out.extend(b"" for _ in range(n - len(out)))
    return out


class VocabIndex:
    """Token byte strings sorted, so every byte prefix is one contiguous range."""

    def __init__(self, token_bytes: list[bytes], controls: frozenset[int] = frozenset()) -> None:
        self.token_bytes = token_bytes
        self.controls = controls
        pairs = sorted((t, i) for i, t in enumerate(token_bytes) if t)
        self._keys = [t for t, _ in pairs]
        self._ids = [i for _, i in pairs]

    def __len__(self) -> int:
        return len(self.token_bytes)

    def single_token_id(self, data: bytes) -> int | None:
        """The id of the token whose bytes are exactly `data`, or None."""
        i = bisect_left(self._keys, data)
        return self._ids[i] if i < len(self._keys) and self._keys[i] == data else None

    def prefix_ids(self, data: bytes) -> list[int]:
        """Ids of tokens whose bytes are a non-empty prefix of `data`."""
        out: list[int] = []
        keys, ids = self._keys, self._ids
        for k in range(1, len(data) + 1):
            i = bisect_left(keys, data[:k])
            while i < len(keys) and keys[i] == data[:k]:
                out.append(ids[i])
                i += 1
        return out

    def stay_ids(self, automaton, state) -> list[int]:
        """Ids of tokens that do not LEAVE when fed byte by byte from `state`.

        Walks the automaton and the sorted vocabulary together, so the cost follows the part of the
        trie that some token can reach, not the vocabulary size. A token without bytes (padding,
        unused ids) is never in the result.
        """
        out: list[int] = []
        keys, ids = self._keys, self._ids

        def walk(prefix: bytes, st, lo: int, hi: int) -> None:
            depth = len(prefix)
            i = lo
            if i < hi and len(keys[i]) == depth:  # the token that is exactly `prefix`
                out.append(ids[i])
                i += 1
            while i < hi:
                b = keys[i][depth]
                nxt_prefix = prefix + bytes([b])
                j = hi if b == 255 else bisect_left(keys, prefix + bytes([b + 1]), i, hi)
                res = automaton.step(st, b)
                if res is DONE:
                    out.extend(ids[i:j])
                elif res is not LEAVE:
                    walk(nxt_prefix, res, i, j)
                i = j

        walk(b"", state, 0, len(keys))
        return out
