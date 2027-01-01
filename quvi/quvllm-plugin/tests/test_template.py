"""invariant: inside the holes of MakeDataResponse's `template`, a TEMPLATE_GRAMMAR rule keeps names to the hole grammar
quvi reads — tables, the columns the context showed, the grammar's functions and keywords; after `.` only `iloc`, the
aggregations and the operations on rows quvi refuses with advice, and no `.iloc` right after a bare table; a quoted key after `[` only a known column. The literal text, the
format spec and every other argument or tool are left alone."""

import json
from types import SimpleNamespace

import pytest

torch = pytest.importorskip("torch")

from quvllm import PAYLOAD_KEY, payload as payload_mod
from quvllm.penalty import PenaltyCore
from quvllm.state import Caches, RequestState
from quvllm.template import TemplateScanner
from quvllm.trie import DONE, LEAVE
from quvllm.vocab import _bytes_to_unicode

from helpers import greedy_ids, toy_vocab

EXTRA = ["table1", "table2", "매출", "지역", "iloc", "loc", "sum", "groupby", "round", "len", "foo", "['", "'].",
         "<function=MakeDataResponse>", "<parameter=template>", "<parameter=tables>", "{", "}", "서울", "values", "idxmax"]
VOCAB = toy_vocab([s.encode() for s in EXTRA])
BYTE_ALPHABET = _bytes_to_unicode()


def tid(text: str) -> int:
    return VOCAB.index(text.encode())


class _Tokenizer:
    eos_token_id = None

    def __len__(self):
        return len(VOCAB)

    def get_added_vocab(self):
        return {}

    def convert_ids_to_tokens(self, ids):
        return ["".join(BYTE_ALPHABET[b] for b in VOCAB[i]) if VOCAB[i] else None for i in ids]


def body(columns=("매출", "지역"), epsilon=0.0, fmt="qwen3_xml"):
    rule = {"kind": "TEMPLATE_GRAMMAR", "site": "TEMPLATE", "tool": "MakeDataResponse", "argument": "template",
            "columns": None if columns is None else list(columns), "epsilon": epsilon}
    return {"format": fmt, "reasoning": False, "trace_id": "t", "rules": [rule]}


PREFIX = "<function=MakeDataResponse>\n<parameter=template>\n"


def logits_after(text: str, b=None):
    core = PenaltyCore(_Tokenizer(), len(VOCAB), torch.device("cpu"), lambda: "yes")
    req = core.request(SimpleNamespace(extra_args={PAYLOAD_KEY: json.dumps(b or body())}, temperature=1.0))
    req.feed(greedy_ids(VOCAB, text.encode()))
    return req.apply(torch.zeros(len(VOCAB)))


def blocked(logits, text):
    return bool(torch.isneginf(logits[tid(text)]))


def test_a_name_in_a_hole_is_a_table_a_known_column_or_the_grammar():
    lg = logits_after(PREFIX + "서울의 매출은 {")
    assert not blocked(lg, "table1") and not blocked(lg, "매출") and not blocked(lg, "round") and not blocked(lg, "len")
    assert blocked(lg, "foo") and blocked(lg, "groupby")


def test_after_a_dot_only_iloc_and_aggregations_and_no_iloc_right_after_a_table():
    lg = logits_after(PREFIX + "{table1['매출'].")
    assert not blocked(lg, "iloc") and not blocked(lg, "sum")
    assert blocked(lg, "values") and blocked(lg, "foo")
    lg = logits_after(PREFIX + "{table1.")
    assert blocked(lg, "iloc"), "a row is picked from a column, not from the table"
    assert not blocked(lg, "sum")


def test_a_quoted_key_after_a_bracket_is_a_known_column():
    lg = logits_after(PREFIX + "{table1[")
    assert not blocked(lg, "'") and not blocked(lg, "0")  # a key, or a position
    st = logits_after(PREFIX + "{table1['")
    assert not blocked(st, "매출") and not blocked(st, "지역") and blocked(st, "서울")


def test_literal_text_format_spec_and_other_arguments_are_left_alone():
    assert float(logits_after(PREFIX + "서울의 ").abs().sum()) == 0  # literal text around holes
    assert float(logits_after(PREFIX + "{table1['매출'].sum():").abs().sum()) == 0  # the format spec
    other = "<function=MakeDataResponse>\n<parameter=tables>\n"
    assert float(logits_after(other).abs().sum()) == 0
    assert float(logits_after("<function=ExecuteSql>\n<parameter=sql>\nSELECT ").abs().sum()) == 0


def test_without_the_contexts_columns_names_and_keys_are_left_alone():
    b = body(columns=None)
    lg = logits_after(PREFIX + "{", b)
    assert not any(blocked(lg, t) for t in ("foo", "groupby", "서울", "table1")) and blocked(lg, "}")
    assert not blocked(logits_after(PREFIX + "{table1['", b), "서울")
    assert blocked(logits_after(PREFIX + "{table1['매출'].", b), "values")


def test_a_number_and_its_decimal_point_are_not_names():
    sc = TemplateScanner()
    kinds = [sc.feed(c) for c in "{1.5 + table1.sum()}"]
    assert "attribute" not in kinds[:4]  # the dot inside 1.5
    assert "attribute_table" in kinds


def test_strength_one_only_measures():
    assert float(logits_after(PREFIX + "{", body(epsilon=1.0)).abs().sum()) == 0


@pytest.mark.parametrize("bad", [{"kind": "TEMPLATE_GRAMMAR", "columns": "x"}, {"kind": "TEMPLATE_GRAMMAR", "tool": ""},
                                 {"kind": "TEMPLATE_GRAMMAR", "columns": [1]}])
def test_a_malformed_template_rule_is_refused(bad):
    with pytest.raises(ValueError):
        payload_mod.parse(json.dumps({"rules": [bad]}))


def test_a_json_argument_is_read_through_its_escapes():
    b = body(fmt="hermes_json")
    head = '<tool_call>{"name": "MakeDataResponse", "arguments": {"template": "'
    lg = logits_after(head + "{table1[\\\"", b)  # {table1[\" — a double-quoted key in JSON
    assert not blocked(lg, "매출") and blocked(lg, "서울")
    assert blocked(logits_after(head + "{", b), "foo")
    # the closing quote of the JSON string ends the argument
    assert float(logits_after(head + 'x", "tables": [{', b).abs().sum()) == 0


def both(**over):
    return body() | {"tool": "ExecuteSql", "argument": "sql",
                     "columns": {"CD": {"type": "string", "values": ["B501"], "epsilon": 0.0}}} | over


@pytest.mark.parametrize("calls", ["sql first", "template first"])
def test_a_request_with_value_rules_keeps_each_to_its_own_argument(calls):
    sql = "<function=ExecuteSql>\n<parameter=sql>\nSELECT 1 FROM t WHERE CD = '"
    filled = PREFIX + "{table1['매출'].sum()}\n</parameter>\n</function>\n"
    ran = sql + "B501'\n</parameter>\n</function>\n"
    if calls == "sql first":
        assert blocked(logits_after(sql, both()), "서울") and not blocked(logits_after(sql, both()), "B50")
        assert blocked(logits_after(ran + PREFIX + "{", both()), "foo")
    else:
        assert blocked(logits_after(PREFIX + "{", both()), "foo")
        assert blocked(logits_after(filled + sql, both()), "서울")


def test_the_two_rules_do_not_read_one_argument():
    with pytest.raises(ValueError):
        payload_mod.parse(json.dumps(both(tool="MakeDataResponse", argument="template")))


JOINED = [".values", " table1.values", ".idxmax", ".loc[", ".loc", ".groupby", ".sum", "..", "(foo", "(table1", " + foo", " foo", "().loc", "'].loc", "'].sum", ").", "}foo",
          ",foo", ":foo", " table1.loc", " table1.sum", "()", "()[", "().", ".count", ".tolist", ".iloc", "(table1['", "]",
          "].", "][", "))", "]))", ")", "[", "(", "sorted", "max", " -", ".iloc[", "if", " if", " and", " not", "not"]
JOINED_VOCAB = toy_vocab([s.encode() for s in EXTRA + JOINED])


def joined_logits(text, monkeypatch, b=None):
    """As logits_after, over a vocabulary whose tokens join a dot or an operator with the name after it."""
    monkeypatch.setitem(globals(), "VOCAB", JOINED_VOCAB)
    return logits_after(text, b)


def test_a_name_that_starts_inside_a_token_is_kept_too(monkeypatch):
    lg = joined_logits(PREFIX + "{table1", monkeypatch)
    assert blocked(lg, ".values") and blocked(lg, " + foo")
    assert not blocked(lg, ".sum") and not blocked(lg, "}foo") and not blocked(lg, ":foo")
    lg = joined_logits(PREFIX + "{table1['매출'].sum", monkeypatch)
    assert blocked(lg, "().loc") and blocked(lg, ").") and not blocked(lg, "()")
    lg = joined_logits(PREFIX + "{round", monkeypatch)
    assert blocked(lg, "(foo") and not blocked(lg, "(table1")
    lg = joined_logits(PREFIX + "{table1.sum() +", monkeypatch)
    assert blocked(lg, " foo") and blocked(lg, " table1.values") and not blocked(lg, " table1.sum")


def test_after_a_dot_a_second_dot_is_no_way_out(monkeypatch):
    assert blocked(joined_logits(PREFIX + "{table1['매출'].", monkeypatch), ".")
    assert blocked(joined_logits(PREFIX + "{table1['매출']", monkeypatch), "..")
    assert not blocked(joined_logits(PREFIX + "{1", monkeypatch), ".")


@pytest.mark.parametrize("text, kept_out, open_", [
    ("{table1['매출'].tolist()", [".tolist", ".count", ".sum", "(", "(table1['"], [".iloc", "[", ")", "]", " -", "}"]),
    ("{table1['매출'].sum()", [".tolist", ".iloc", ".", "[", "("], [")", " -", " if", "}"]),
    ("{table1['매출'].count", ["(table1['", "[", ".", "}", ")"], ["()", "("]),
    ("{table1['매출'].count(", ["table1", "'", "0", "("], [")"]),
    ("{table1['매출'].iloc", ["(", ".", "}", "()"], ["["]),
    ("{table1['매출'].iloc[0]", [".sum", "[", "(", "()"], [" -", "}", ")"]),
    ("{table1['매출'].iloc[0", ["].", "]["], ["]"]),
    ("{table1['매출']", ["()"], [".sum", ".tolist", "[", "}"]),
    ("{max(table1['매출'])", [".sum", "[", "("], [" -", "}"]),
    ("{sorted(table1['매출'])", [".sum", "(", "()"], ["[", ".iloc", "}"]),
    ("{table1['매출'].iloc[0", [":", "}"], ["]", " -"]),
    ("{table1['매출'].iloc[", ["[", "]", "."], ["-", "(", "table1"]),
    ("{table1['매출'].sum() +", ["[", ")", "}", "."], ["(", "table1", " -"]),
    ("{table1['매출'].sum() if", ["[", "}"], ["(", " table1.sum"]),
    ("{", ["[", "}", "."], ["(", "table1", "'", "{"]),
    ("{table1['매출'].sum() if", [" if", " and"], [" table1.sum", " not"]),
    ("{table1['매출'].sum() ", ["table1", "not", "sum"], ["if", "}"]),
    ("{(table1['매출'])", [], [".sum", ".iloc", "["]),
    ("{round(max(table1['매출'].iloc[0", ["])).sum"], ["]))"]),
])
def test_what_nothing_can_be_taken_from_ends_the_chain(text, kept_out, open_, monkeypatch):
    """A model whose word was kept out does not go on with the names it was left: `.tolist().tolist()…`."""
    lg = joined_logits(PREFIX + text, monkeypatch)
    for t in kept_out:
        if t.encode() in JOINED_VOCAB:
            assert blocked(lg, t), t
    for t in open_:
        assert not blocked(lg, t), t


def test_an_operation_on_rows_passes_so_quvi_refuses_it_and_says_to_use_sql(monkeypatch):
    """Kept out, a model wrote another value in its place and quvi filled the wrong answer."""
    for text in ["{table1", "{table1['매출']", "{table1['매출'].tolist()"]:
        lg = joined_logits(PREFIX + text, monkeypatch)
        assert not any(blocked(lg, t) for t in (".loc", ".groupby", ".idxmax", ".loc[")), text
    assert blocked(joined_logits(PREFIX + "{table1['매출'].sum()", monkeypatch), ".idxmax")
    for text in ["{table1.loc[", "{table1.loc[table1['매출'] == '}', ", "{table1['매출'].idxmax()", "{table1.groupby('a')['b'].sum()."]:
        assert float(joined_logits(PREFIX + text, monkeypatch).abs().sum()) == 0, text
    after = joined_logits(PREFIX + "{table1.loc[table1['매출'] == '}', '지역']} {table1", monkeypatch)
    assert blocked(after, ".values"), "the next hole is kept again"


def test_calls_do_not_open_one_inside_another_without_end(monkeypatch):
    """A model whose way was lost wrote `int(int(int(…` to its token limit."""
    for text, deep in [("{int(int(int(int", False), ("{int(int(int(int(int", True), ("{table1['매출'].iloc[" + "int(" * 9 + "int", True),
                       ("{(((((int", False), ("{max(0, int(round(abs", False)]:
        assert blocked(joined_logits(PREFIX + text, monkeypatch), "(") == deep, text


def test_the_chain_ends_in_a_json_argument_too(monkeypatch):
    head = '<tool_call>{"name": "MakeDataResponse", "arguments": {"template": "'
    lg = joined_logits(head + "{table1['매출'].tolist()", monkeypatch, body(fmt="hermes_json"))
    assert blocked(lg, ".tolist") and not blocked(lg, "[") and not blocked(lg, '"')


def test_a_snapshot_keeps_few_situations_apart():
    """Deep nesting and long names share a snapshot, so the stay sets are found in the cache."""
    def at(text):
        sc = TemplateScanner()
        for c in text:
            sc.feed(c)
        return sc.snapshot()
    assert at("{" + "(" * 5 + "abcd") == at("{" + "(" * 9 + "xyz")


def test_joined_tokens_outside_an_expression_are_left_alone(monkeypatch):
    for text in ["서울", "{table1.sum():", "{table1.sum()}", "{'a"]:
        assert float(joined_logits(PREFIX + text, monkeypatch).abs().sum()) == 0


def test_without_columns_a_joined_attribute_is_still_kept(monkeypatch):
    lg = joined_logits(PREFIX + "{foo", monkeypatch, body(columns=None))
    assert blocked(lg, ".values") and not blocked(lg, "(foo") and not blocked(lg, ".sum")


@pytest.mark.parametrize("text", ["{table1['매출'].sum() / len(table1) * 100:.1f}% 증가",
                                  "{round(table1['매출'].iloc[-1] - 매출.mean(), 2)} {df['지역'].tolist()}",
                                  "{table1['매출'].sum() if len(table1) > 0 else '없음'}", "{max(table1['매출'].tolist()):,}",
                                  "{'큼' if not 매출.sum() < 3 and len(df) else '중간' if 1 else '작음'} {sorted(table1['매출'])[-1]} {table1['매출'].tolist()[0]} {(매출).sum ()}",
                                  "{table1['매출'].iloc[len(table1) - 1] - table1['매출'][0]!s:>8}",
                                  "{round(abs(max(((table1['매출'].iloc[(0)])), 1.5)), 2)} {df['매출'].sum()}"])
@pytest.mark.parametrize("vocab", [VOCAB, JOINED_VOCAB])
def test_a_template_of_the_grammar_is_never_kept_out(text, vocab):
    core = PenaltyCore(_TokenizerOf(vocab), len(vocab), torch.device("cpu"), lambda: "yes")
    req = core.request(SimpleNamespace(extra_args={PAYLOAD_KEY: json.dumps(body())}, temperature=1.0))
    for i in greedy_ids(vocab, (PREFIX + text).encode()):
        assert not torch.isneginf(req.apply(torch.zeros(len(vocab)))[i]), vocab[i]
        req.feed([i])


class _TokenizerOf(_Tokenizer):
    def __init__(self, vocab):
        self.vocab = vocab

    def __len__(self):
        return len(self.vocab)

    def convert_ids_to_tokens(self, ids):
        return ["".join(BYTE_ALPHABET[b] for b in self.vocab[i]) if self.vocab[i] else None for i in ids]
