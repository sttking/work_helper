"""invariant: a CHARSET_PENALTY rule lowers only the tokens that would write a character of its blocked sets, only while
the answer text is written (after the reasoning, before the first tool call of any tool), never leaves the model in half
a character, and spares the characters the call's own context holds."""

import json
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from quvllm import PAYLOAD_KEY, payload as payload_mod
from quvllm.charsets import Allow, Blocked, CharsetIndex, advance, can_stay
from quvllm.penalty import PenaltyCore
from quvllm.state import Caches, RequestState
from quvllm.vocab import _bytes_to_unicode

from helpers import greedy_ids, toy_vocab

HAN = "漢字".encode()
EXTRA = ["漢", "漢字", "한", "學", "学", "國", "国", "竜", "龍", "人", "株式", "ж", "あ", "ア", "서울의", "매출"]
VOCAB = toy_vocab([s.encode() for s in EXTRA] + [b"\xe6", b"\xe6\xbc", b"\xbc\xa2", b"\xed"])
BYTE_ALPHABET = _bytes_to_unicode()


def tid(text: str | bytes) -> int:
    data = text.encode() if isinstance(text, str) else text
    return VOCAB.index(data)


class _Tokenizer:
    """Byte-level BPE pieces, so a token's bytes come back exactly (vocab.token_bytes_from_tokenizer)."""

    eos_token_id = None

    def __len__(self):
        return len(VOCAB)

    def get_added_vocab(self):
        return {}

    def convert_ids_to_tokens(self, ids):
        return ["".join(BYTE_ALPHABET[b] for b in VOCAB[i]) if VOCAB[i] else None for i in ids]


def make_core(events=None):
    core = PenaltyCore(_Tokenizer(), len(VOCAB), torch.device("cpu"), lambda: "yes")
    if events is not None:
        core.sink = events.append
    return core


def rule(sets, epsilon=0.0, allow="", **extra):
    return {"kind": "CHARSET_PENALTY", "site": "ANSWER_TEXT", "sets": sets, "epsilon": epsilon, "allow": allow, **extra}


def payload(sets=("HAN",), epsilon=0.0, allow="", fmt="qwen3_xml", reasoning=False):
    return {"format": fmt, "reasoning": reasoning, "trace_id": "t", "rules": [rule(list(sets), epsilon, allow)]}


def state_for(body, events=None):
    return RequestState(payload_mod.parse(json.dumps(body)), Caches(), events.append if events is not None else None)


def feed(state, text: str):
    for t in greedy_ids(VOCAB, text.encode()):
        state.feed_bytes(VOCAB[t])


# ---------------------------------------------------------------- the sets


def test_whole_script_sets_and_sets_cut_inside_han():
    han, trad, simp, shin = (Blocked([n]) for n in ("HAN", "TRADITIONAL", "SIMPLIFIED", "SHINJITAI"))
    assert "漢" in han and "學" in han and "한" not in han and "a" not in han and "あ" not in han
    assert "學" in trad and "学" not in trad
    assert "学" in simp and "學" not in simp
    assert "竜" in shin and "経" in shin and "山" not in shin
    # a character that reads the same in traditional and simplified writing is in neither
    assert "人" in han and "人" not in trad and "人" not in simp
    assert "ж" in Blocked(["CYRILLIC"]) and "あ" in Blocked(["HIRAGANA"]) and "ア" in Blocked(["KATAKANA"])


def test_sets_overlap_and_a_rule_blocks_the_union():
    both = Blocked(["SIMPLIFIED", "SHINJITAI"])
    assert "国" in Blocked(["SIMPLIFIED"]) and "国" in Blocked(["SHINJITAI"])
    assert "国" in both and "竜" in both and "龍" not in both


def test_a_sequence_cut_by_a_token_boundary_is_carried_over():
    chars, tail = advance(b"", HAN[:4])
    assert chars == ["漢"] and tail == HAN[3:4]
    chars, tail = advance(tail, HAN[4:])
    assert chars == ["字"] and tail == b""


def test_a_prefix_stays_alive_only_while_an_allowed_character_can_still_follow():
    han = Blocked(["HAN"])
    assert not can_stay("漢".encode()[:1], han, Allow())  # E6: every character up to here is Han
    assert not can_stay("漢".encode()[:2], han, Allow())
    assert can_stay("한".encode()[:1], han, Allow())  # ED: Hangul syllables
    assert can_stay("漢".encode()[:2], han, Allow("漢"))  # the context holds 漢


# ---------------------------------------------------------------- which tokens


def penalized(sets, allow="", pend=b""):
    index = CharsetIndex(VOCAB, frozenset())
    return set(index.penalized(Blocked(sets), Allow(allow), pend))


def test_tokens_that_write_or_can_only_become_a_blocked_character_are_penalized():
    ids = penalized(["HAN"])
    assert {tid("漢"), tid("漢字"), tid("學"), tid(b"\xe6"), tid(b"\xe6\xbc")} <= ids
    assert not ids & {tid("한"), tid("서울의"), tid(b"\xed"), tid("あ"), tid("a"), tid(b"\x41")}


def test_a_token_is_judged_from_the_sequence_the_output_ends_in():
    ids = penalized(["HAN"], pend=b"\xe6")
    assert tid(b"\xbc") in ids  # E6 BC: 漢 and its neighbours, nothing allowed left
    assert tid(b"\xbc\xa2") in ids  # completes 漢
    assert tid(b"\x41") not in ids  # an ASCII byte cuts the sequence short and writes nothing blocked


def test_a_character_the_context_holds_is_not_penalized():
    ids = penalized(["HAN"], allow="漢")
    assert tid("漢") not in ids and tid("漢字") in ids and tid("學") in ids
    assert tid(b"\xe6\xbc") not in ids  # 漢 can still follow


def test_a_set_cut_inside_a_script_spares_the_rest_of_the_script():
    ids = penalized(["TRADITIONAL"])
    assert tid("學") in ids and tid("國") in ids and tid("漢") in ids  # 漢 is the traditional form of 汉
    assert not ids & {tid("学"), tid("国"), tid("人"), tid("한")}  # 人 reads the same in both writings


def test_another_script_is_decided_by_its_lead_byte():
    assert tid("ж") in penalized(["CYRILLIC"])
    assert tid("あ") in penalized(["HIRAGANA"]) and tid("ア") not in penalized(["HIRAGANA"])
    assert tid("ア") in penalized(["KATAKANA"])


# ---------------------------------------------------------------- where in the output


def test_answer_text_is_after_the_reasoning_and_before_the_first_call():
    st = state_for(payload(fmt="qwen3_xml", reasoning=True))
    feed(st, "<think>\n漢字를 쓸까")
    assert st.text_target() is None  # still reasoning
    feed(st, "</think>\n서울의 매출은 ")
    assert st.text_target() is not None
    feed(st, "<function=Anything>\n<parameter=x>\n")
    assert st.text_target() is None  # a call of any tool, not only the target one


def test_without_reasoning_the_answer_text_starts_with_the_output():
    st = state_for(payload(reasoning=False))
    assert st.text_target() is not None


def test_text_that_only_looks_like_a_call_opens_none():
    st = state_for(payload(fmt="hermes_json", reasoning=False))
    feed(st, "서울의 매출은 함수(x) 와 목록[1] 입니다. ")
    assert st.text_target() is not None
    feed(st, '<tool_call>{"name": "MakeDataResponse"')
    assert st.text_target() is None


def test_a_control_token_opens_the_call_of_a_format_with_control_tokens():
    st = state_for(payload(fmt="qwen4", reasoning=True))
    st.feed_bytes(b"</think>", control=True)
    assert st.text_target() is not None
    st.feed_bytes(b"<tool_call>", control=True)
    assert st.text_target() is None


def test_the_incomplete_sequence_follows_the_bytes_and_a_fork_leaves_the_original():
    st = state_for(payload())
    st.feed_bytes(HAN[:1])
    assert st.text_target()[1] == HAN[:1]
    trial = st.fork()
    trial.feed_bytes(HAN[1:3])
    assert trial.text_target()[1] == b"" and st.text_target()[1] == HAN[:1]


# ---------------------------------------------------------------- the step


def request(core, body):
    params = SimpleNamespace(extra_args={PAYLOAD_KEY: json.dumps(body)}, temperature=1.0)
    return core.request(params)


def step(req, text: str):
    req.feed(greedy_ids(VOCAB, text.encode()))
    logits = torch.zeros(len(VOCAB))
    return req.apply(logits)


def test_mask_makes_a_blocked_character_impossible_in_the_answer_text():
    req = request(make_core(), payload(epsilon=0.0))
    logits = step(req, "서울의 매출은 ")
    assert logits[tid("漢")] == float("-inf") and logits[tid(b"\xe6")] == float("-inf")
    assert logits[tid("한")] == 0 and logits[tid("서울의")] == 0


def test_a_penalty_below_mask_shifts_probability_and_measure_changes_nothing():
    penalty = request(make_core(), payload(epsilon=0.1))
    logits = step(penalty, "")
    assert float(logits[tid("漢")]) == pytest.approx(-2.302585, abs=1e-4) and logits[tid("한")] == 0
    measure = request(make_core(), payload(epsilon=1.0))
    assert float(step(measure, "")[tid("漢")]) == 0


def test_a_character_of_the_context_is_written_as_the_data_holds_it():
    logits = step(request(make_core(), payload(epsilon=0.0, allow="株")), "")
    assert logits[tid("漢")] == float("-inf")
    only_allowed = request(make_core(), payload(sets=["HAN"], epsilon=0.0, allow="漢字"))
    logits = step(only_allowed, "")
    assert logits[tid("漢")] == 0 and logits[tid("漢字")] == 0 and logits[tid("學")] == float("-inf")


def test_a_call_argument_may_hold_the_character_that_the_answer_text_may_not():
    req = request(make_core(), payload(epsilon=0.0))
    logits = step(req, "서울 <function=ExecuteSql>\n<parameter=sql>\nSELECT '")
    assert logits[tid("漢")] == 0 and logits[tid(b"\xe6")] == 0


def test_a_request_without_a_rule_is_left_alone():
    body = {"format": "qwen3_xml", "reasoning": False, "trace_id": "t",
            "columns": {"C": {"type": "string", "values": ["a"], "epsilon": 0.1}}}
    logits = step(request(make_core(), body), "서울 ")
    assert float(logits.abs().sum()) == 0


def test_the_events_name_a_mass_and_never_a_character():
    events = []
    req = request(make_core(events), payload(epsilon=1.0, allow="株"))
    assert events[0]["charset"] == ["HAN"] and events[0]["allowed"] == 1
    logits = torch.zeros(len(VOCAB))
    req.state.feed_bytes(b"")  # the state emits through the core's sink
    req.apply(logits)
    hit = [e for e in events if e["event"] == "charset"]
    assert hit and 0 < hit[0]["mass"] <= 1 and set(hit[0]) == {"trace_id", "event", "mass", "epsilon", "n"}
    assert "株" not in json.dumps(events, ensure_ascii=False) and "漢" not in json.dumps(events, ensure_ascii=False)


# ---------------------------------------------------------------- the payload


def test_a_rule_of_a_kind_or_set_this_version_does_not_read_is_left_out_not_refused():
    body = payload(sets=("HAN", "NOT_A_SET"))
    body["rules"].append({"kind": "SOMETHING_NEW", "site": "SOMEWHERE", "sets": ["HAN"]})
    p = payload_mod.parse(json.dumps(body))
    assert p.charset is not None and p.charset.blocked.names == ("HAN",)
    assert set(p.skipped) == {"set:NOT_A_SET", "SOMETHING_NEW:SOMEWHERE"}
    none_known = payload_mod.parse(json.dumps({"rules": [rule(["NOT_A_SET"])]}))
    assert none_known.charset is None


@pytest.mark.parametrize("bad", [{"rules": "x"}, {"rules": [1]}, {"rules": [rule("HAN")]},
                                 {"rules": [rule(["HAN"], allow=1)]}, {"rules": [rule(["HAN"]), rule(["KATAKANA"])]},
                                 {"rules": [rule(["HAN"], epsilon=2)]}])
def test_a_malformed_rule_is_refused(bad):
    with pytest.raises(ValueError):
        payload_mod.parse(json.dumps(bad))
