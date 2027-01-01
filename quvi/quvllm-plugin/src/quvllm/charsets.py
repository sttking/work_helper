"""Character sets a CHARSET_PENALTY rule blocks, and the tokens that would write one.

A token is not a character: a byte-level vocabulary splits a Han character over tokens, and one token can end inside a
character. So a token is judged from the bytes it adds to the incomplete UTF-8 sequence (`pend`) the output ends in:
it is penalized if it completes a blocked character, or if it ends inside a sequence that can only become blocked
characters. A set that is a whole script (Han, Cyrillic) is decided by the lead byte alone; sets that cut inside a
script (traditional against simplified) need the second and third byte too.

Imports nothing from vLLM and, but for the tensors the penalty builds from the ids, nothing from torch.
"""

import bisect
import hashlib
import unicodedata

from . import charset_data

# Whole scripts as code point ranges, inclusive. Han is the ideographs, not the radicals or CJK punctuation.
_RANGES: dict[str, tuple[tuple[int, int], ...]] = {
    "HAN": ((0x3400, 0x4DBF), (0x4E00, 0x9FFF), (0xF900, 0xFAFF), (0x20000, 0x2A6DF), (0x2A700, 0x2EBEF),
            (0x2F800, 0x2FA1F), (0x30000, 0x323AF)),
    "HIRAGANA": ((0x3041, 0x3096), (0x309D, 0x309F)),
    "KATAKANA": ((0x30A1, 0x30FA), (0x30FD, 0x30FF), (0x31F0, 0x31FF), (0x32D0, 0x32FE), (0x3300, 0x3357),
                 (0xFF66, 0xFF9F), (0x1B000, 0x1B000), (0x1B164, 0x1B167)),
    "CYRILLIC": ((0x0400, 0x052F), (0x1C80, 0x1C88), (0x1D2B, 0x1D2B), (0x1D78, 0x1D78), (0x2DE0, 0x2DFF),
                 (0xA640, 0xA69F), (0xFE2E, 0xFE2F)),
}

# Sets that cut inside the Han script: explicit characters, generated from Unihan (tools/gen_charsets.py).
_CHARS: dict[str, frozenset[str]] = {
    "TRADITIONAL": frozenset(charset_data.TRADITIONAL),
    "SIMPLIFIED": frozenset(charset_data.SIMPLIFIED),
    "SHINJITAI": frozenset(charset_data.SHINJITAI),
}

NAMES = ("HAN", "TRADITIONAL", "SIMPLIFIED", "SHINJITAI", "HIRAGANA", "KATAKANA", "CYRILLIC")

MAX_ALLOW = 200_000

_UNASSIGNED = ("Cn", "Cs", "Co")


class Blocked:
    """The union of the named sets. `key` identifies it in caches."""

    def __init__(self, names) -> None:
        self.names = tuple(sorted(set(names)))
        self.key = ",".join(self.names)
        merged: list[list[int]] = []
        for lo, hi in sorted(r for n in self.names for r in _RANGES.get(n, ())):
            if merged and lo <= merged[-1][1] + 1:
                merged[-1][1] = max(merged[-1][1], hi)
            else:
                merged.append([lo, hi])
        self._starts = [lo for lo, _ in merged]
        self._ends = [hi for _, hi in merged]
        self._chars = frozenset().union(*(_CHARS[n] for n in self.names if n in _CHARS))

    def __contains__(self, ch: str) -> bool:
        if ch in self._chars:
            return True
        cp = ord(ch)
        i = bisect.bisect_right(self._starts, cp) - 1
        return i >= 0 and cp <= self._ends[i]


class Allow:
    """Blocked characters the call's own context already holds: the model may repeat them."""

    def __init__(self, chars: str = "") -> None:
        self.chars = frozenset(chars)
        h = hashlib.blake2b(digest_size=12)
        h.update("".join(sorted(self.chars)).encode())
        self.key = h.hexdigest()

    def __contains__(self, ch: str) -> bool:
        return ch in self.chars


def seq_len(lead: int) -> int:
    """Length of the UTF-8 sequence a lead byte starts; 0 for a byte that leads none (continuation, C0, C1, F5+)."""
    if 0xC2 <= lead <= 0xDF:
        return 2
    if 0xE0 <= lead <= 0xEF:
        return 3
    if 0xF0 <= lead <= 0xF4:
        return 4
    return 0


def advance(pend: bytes, data: bytes) -> tuple[list[str], bytes]:
    """Feeds `data` after the incomplete sequence `pend`: the characters it completes, and the incomplete tail."""
    chars: list[str] = []
    cur = bytearray(pend)
    need = seq_len(cur[0]) if cur else 0
    for b in data:
        if cur and not 0x80 <= b <= 0xBF:
            cur.clear()  # a sequence cut short: the byte starts something new
        if not cur:
            need = seq_len(b)
            if need:
                cur.append(b)
            continue
        cur.append(b)
        if len(cur) == need:
            try:
                chars.append(cur.decode("utf-8"))
            except UnicodeDecodeError:
                pass
            cur.clear()
    return chars, bytes(cur)


def _prefix_range(prefix: bytes) -> tuple[int, int]:
    """The code points a valid UTF-8 sequence starting with `prefix` can encode."""
    n = seq_len(prefix[0])
    cp = prefix[0] & {2: 0x1F, 3: 0x0F, 4: 0x07}[n]
    for b in prefix[1:]:
        cp = (cp << 6) | (b & 0x3F)
    rest = 6 * (n - len(prefix))
    lo, hi = cp << rest, (cp << rest) | ((1 << rest) - 1)
    floor = {2: 0x80, 3: 0x800, 4: 0x10000}[n]  # a shorter encoding of a smaller code point is not valid UTF-8
    return max(lo, floor), min(hi, 0x10FFFF)


def can_stay(prefix: bytes, blocked: Blocked, allow: Allow) -> bool:
    """Whether `prefix` can still become an assigned character that is not blocked (or is allowed)."""
    lo, hi = _prefix_range(prefix)
    for cp in range(lo, hi + 1):
        if 0xD800 <= cp <= 0xDFFF:
            continue
        ch = chr(cp)
        if unicodedata.category(ch) in _UNASSIGNED:
            continue
        if ch not in blocked or ch in allow:
            return True
    return False


class CharsetIndex:
    """Which tokens write a blocked character, from a given point inside a UTF-8 sequence."""

    def __init__(self, token_bytes: list[bytes], controls: frozenset[int]) -> None:
        # A token of ASCII only never writes a blocked character, and is never judged.
        self._wide = [i for i, t in enumerate(token_bytes) if t and i not in controls and max(t) >= 0x80]
        self._continuing = [i for i in self._wide if token_bytes[i][0] & 0xC0 == 0x80]
        self._tokens = token_bytes
        self._base: dict = {}
        self._stay: dict = {}
        self._ids: dict = {}

    def _bounded(self, cache: dict, key, make, limit: int):
        if key in cache:
            return cache[key]
        value = make()
        cache[key] = value
        if len(cache) > limit:
            cache.pop(next(iter(cache)))
        return value

    def _base_for(self, blocked: Blocked, pend: bytes):
        """(token id, blocked characters it completes, incomplete tail) for every token that writes or ends in one."""
        def make():
            ids = self._continuing if pend else self._wide
            out = []
            for tid in ids:
                chars, tail = advance(pend, self._tokens[tid])
                hit = tuple(c for c in chars if c in blocked)
                if hit or tail:
                    out.append((tid, hit, tail))
            return out
        return self._bounded(self._base, (blocked.key, pend), make, 32)

    def penalized(self, blocked: Blocked, allow: Allow, pend: bytes) -> list[int]:
        """Ids of the tokens a rule penalizes when the output is inside the sequence `pend`."""
        def make():
            def stays(tail: bytes) -> bool:
                return self._bounded(self._stay, (blocked.key, allow.key, tail),
                                     lambda: can_stay(tail, blocked, allow), 4096)
            return [tid for tid, hit, tail in self._base_for(blocked, pend)
                    if any(c not in allow for c in hit) or (tail and not stays(tail))]
        return self._bounded(self._ids, (blocked.key, allow.key, pend), make, 64)
