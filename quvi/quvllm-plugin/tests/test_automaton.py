"""invariant: a token is penalized iff its bytes take the literal outside both the value set and the
question spans; tokens that close the literal or never open one are left alone."""

import pytest

from quvllm.trie import DONE, LEAVE, ROOT, ByteTrie, ValueAutomaton, build_value_trie, question_spans

from helpers import brute_stay, index, toy_vocab

VALUES = ["B501", "B502", "서울지점", "O'Brien"]


def automaton(values=VALUES, kind="string", dialect="ansi", escape="none", question=""):
    quoted, bare = build_value_trie(kind, values, dialect, escape)
    q = None
    if question:
        from quvllm.state import _span_trie
        q = _span_trie(sorted(question_spans(question)), dialect, escape)
    return ValueAutomaton(quoted, bare, q, dialect, escape)


def walk(auto, data: bytes, state=None):
    st = auto.start() if state is None else state
    for b in data:
        st = auto.step(st, b)
        if st in (DONE, LEAVE):
            return st
    return st


def test_in_set_value_closes_cleanly():
    a = automaton()
    assert walk(a, b" 'B501') ") is DONE
    assert a.outcome(walk(a, b" 'B501'")) == "in_set"


def test_out_of_set_value_leaves_at_the_first_wrong_byte():
    a = automaton()
    assert walk(a, b" 'B503'") is LEAVE
    assert walk(a, b" 'B50") not in (DONE, LEAVE)


def test_prefix_of_a_value_closed_early_leaves():
    assert walk(automaton(), b"'B50'") is LEAVE


def test_quote_inside_value_uses_sql_escaping():
    a = automaton()
    assert walk(a, b"'O''Brien' ") is DONE
    assert walk(a, b"'O'Brien'") is LEAVE


def test_not_a_literal_is_left_alone():
    a = automaton()
    assert walk(a, b" b.mgmt_branch_cd") is DONE
    assert walk(a, b" (SELECT") is DONE
    assert walk(a, b" :p1") is DONE


def test_korean_value_is_matched_bytewise():
    a = automaton()
    data = " '서울지점'".encode()
    assert walk(a, data + b" ") is DONE
    # cut in the middle of a syllable: still inside the trie
    assert walk(a, data[:5]) not in (DONE, LEAVE)


def test_tsql_national_prefix():
    a = automaton(dialect="tsql")
    assert walk(a, " N'서울지점')".encode()) is DONE
    assert walk(a, b" NULL") is DONE  # N not followed by a quote: not a literal


def test_json_escape_layer():
    a = automaton(values=['a"b'], escape="json")
    assert walk(a, b"'a\\\"b' ") is DONE
    assert walk(a, b"\\n  'a\\\"b' ") is DONE


def test_number_column_accepts_bare_and_quoted():
    a = automaton(values=["10001", "10002"], kind="number")
    assert walk(a, b" 10001)") is DONE
    assert walk(a, b" '10002' ") is DONE
    assert walk(a, b" 10005") is LEAVE
    assert walk(a, b" 100012") is LEAVE


def test_question_span_is_exempt():
    a = automaton(question="강남지점의 지난달 잔액")
    st = walk(a, " '강남지점".encode())
    assert st not in (DONE, LEAVE)
    assert walk(a, b"' ", st) is DONE
    assert walk(a, b"X'", st) is LEAVE  # leaves the question span too


def test_question_span_outcome_is_reported():
    a = automaton(question="강남지점의 지난달 잔액")
    st = walk(a, " '강남지점'".encode())  # stops at the closing quote, still a state
    assert a.outcome(st) == "question_span"


def test_short_question_words_are_not_exempt():
    assert "1" not in question_spans("지점 1 잔액")
    assert "잔액" in question_spans("지점 1 잔액")
    assert "강남지점" in question_spans("강남지점의 잔액")


def test_quoted_value_is_exempt_whatever_its_length():
    spans = question_spans("'9'인 지점의 잔액")
    assert "9" in spans
    a = automaton(question="'9'인 지점의 잔액")
    assert walk(a, b" '9' ") is DONE


def test_spans_never_join_words_across_punctuation():
    """incident (quvi#6371, 2026-11-21): `'9'인` yielded the span `9 인`, which the question never contains, and the
    masked model wrote it."""
    assert "9 인" not in question_spans("'9'인 지점의 잔액")
    assert "서울 부산" not in question_spans("서울, 부산 잔액")
    assert "강남지점 잔액" not in question_spans("강남지점\n잔액 알려줘")


@pytest.mark.parametrize("question, named", [
    ("(주)한빛 의 매출", "(주)한빛"),
    ("(주)한빛의 매출", "(주)한빛"),
    ("한빛(주)은?", "한빛(주)"),
    ("지점(A.B)의 잔액", "지점(A.B)"),
    ("코드 A.B, 잔액", "A.B"),
    ("(A.B)의 잔액", "A.B"),
    ("(주)한빛 소프트의 매출", "(주)한빛 소프트"),
    ("'9'인 (주)한빛 매출", "(주)한빛"),
])
def test_value_named_with_punctuation_is_exempt_as_written(question, named):
    """invariant: a value the user named reaches the SQL as named, punctuation inside it included, even when the column
    holds only near ones."""
    a = automaton(values=["(주)한빛소프트", "한빛", "A", "B"], question=question)
    assert walk(a, f" '{named}' ".encode()) is DONE


def test_punctuation_does_not_make_a_short_word_long_enough():
    spans = question_spans("지점 (1) 또는 2., 잔액 ...")
    assert not spans & {"1", "(1)", "(1", "1)", "2", "2.", "2.,", "..."}


@pytest.mark.parametrize("question", [
    "(" * 2000 + "한빛" + ")" * 2000 + "의 매출",
    "." * 2000 + "(주)한빛의" + "!" * 2000,
])
def test_long_runs_of_punctuation_yield_few_spans(question):
    """invariant: the spans of a question do not multiply with its punctuation; they are built while the model writes."""
    spans = question_spans(question)
    assert "한빛" in spans
    assert len(spans) < 300


def test_value_next_to_a_long_run_of_punctuation_is_exempt_as_written():
    assert {"(주)한빛", "한빛(주)"} <= question_spans("........(주)한빛의 매출, 한빛(주)은????????")


def test_every_span_is_in_the_question():
    question = "“A-12”와 '9'인, 강남지점의 지난달  잔액?"
    assert all(s in question for s in question_spans(question))
    assert "지난달  잔액" in question_spans(question)  # spacing as written


@pytest.mark.parametrize("prefix", [b"", b" ", b" '", b" 'B", b" 'B50", "'서".encode(), "'서울지".encode()[:-1]])
def test_stay_ids_match_brute_force(prefix):
    vocab = toy_vocab()
    a = automaton(question="강남지점 잔액")
    st = walk(a, prefix)
    assert st not in (DONE, LEAVE)
    assert set(index(vocab).stay_ids(a, st)) == brute_stay(vocab, a, st)


def test_padding_token_is_never_kept():
    vocab = toy_vocab()
    a = automaton()
    assert 0 not in index(vocab).stay_ids(a, a.start())


def test_trie_terminal():
    t = ByteTrie()
    t.insert(b"ab")
    assert t.terminal(t.child(t.child(ROOT, ord("a")), ord("b")))
    assert not t.terminal(t.child(ROOT, ord("a")))
