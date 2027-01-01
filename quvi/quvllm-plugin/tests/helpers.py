"""A toy vocabulary and a greedy tokenizer over it, so tests can replay model output token by token."""

from quvllm.trie import DONE, LEAVE
from quvllm.vocab import VocabIndex


def toy_vocab(extra: list[bytes] = ()) -> list[bytes]:
    toks = {bytes([b]) for b in range(256)}
    toks |= {
        b" '", b"'", b"')", b"',", b"';", b"' ", b" =", b"=", b" = '", b" IN (", b"B5", b"B50", b"01", b"02",
        b"SELECT", b" FROM", b" WHERE", b" AND", b"<tool_call>", b"</tool_call>", b"<function=", b"ExecuteSql",
        b"<parameter=", b"sql", b"</parameter>", b"</function>", b"</think>", b"<think>", b"\n",
        b"<|start|>", b"<|end|>", b"<|channel|>", b"<|message|>", b"<|constrain|>", b"<|call|>", b"assistant",
        b"analysis", b"commentary", b" to", b"=functions", b".", b"json",
        "서울".encode(), "지점".encode(), "강남".encode(), "강남지점".encode(), "서울지점".encode()[:4],
        b"\xec", b"\xa7\x80\xec\xa0\x90",
    }
    toks |= set(extra)
    return [b""] + sorted(toks)  # id 0 is padding: no bytes


def greedy_ids(vocab: list[bytes], data: bytes) -> list[int]:
    index = {t: i for i, t in enumerate(vocab) if t}
    longest = max(len(t) for t in vocab)
    ids, i = [], 0
    while i < len(data):
        for n in range(min(longest, len(data) - i), 0, -1):
            tid = index.get(data[i:i + n])
            if tid is not None:
                ids.append(tid)
                i += n
                break
    return ids


def brute_stay(vocab: list[bytes], automaton, state) -> set[int]:
    out = set()
    for tid, t in enumerate(vocab):
        if not t:
            continue
        st = state
        for b in t:
            r = automaton.step(st, b)
            if r is LEAVE:
                break
            if r is DONE:
                out.add(tid)
                break
            st = r
        else:
            out.add(tid)
    return out


def index(vocab: list[bytes]) -> VocabIndex:
    return VocabIndex(vocab)
