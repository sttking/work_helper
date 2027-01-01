"""Byte trie over the emitted form of SQL literals, and the value-position automaton that walks it."""

import json
import re

ROOT = 0

# Automaton outcomes besides a next state.
LEAVE = "LEAVE"  # the token takes the literal outside every allowed string: penalize
DONE = "DONE"  # the value position is over (literal closed, or no literal at all): the rest is SQL


class ByteTrie:
    def __init__(self) -> None:
        self._children: list[dict[int, int]] = [{}]
        self._terminal: list[bool] = [False]

    def insert(self, data: bytes) -> None:
        node = ROOT
        for b in data:
            nxt = self._children[node].get(b)
            if nxt is None:
                nxt = len(self._children)
                self._children[node][b] = nxt
                self._children.append({})
                self._terminal.append(False)
            node = nxt
        self._terminal[node] = True

    def child(self, node: int | None, b: int) -> int | None:
        if node is None:
            return None
        return self._children[node].get(b)

    def terminal(self, node: int | None) -> bool:
        return node is not None and self._terminal[node]

    def __len__(self) -> int:
        return len(self._children)


def escape_outer(text: str, escape: str) -> bytes:
    """The bytes the model emits for `text` inside the tool-call argument."""
    if escape == "json":
        return json.dumps(text, ensure_ascii=False)[1:-1].encode()
    return text.encode()


def string_body(value: str, dialect: str) -> str:
    """SQL form of a string value after the opening quote, closing quote included."""
    body = value.replace("'", "''")
    if dialect == "mysql":
        body = body.replace("\\", "\\\\")
    return body + "'"


_NUMBER = re.compile(r"-?\d+(\.\d+)?")


def build_value_trie(kind: str, values, dialect: str, escape: str) -> tuple[ByteTrie, ByteTrie]:
    """Returns (quoted, bare). `bare` holds numbers as written without quotes; empty for strings."""
    quoted, bare = ByteTrie(), ByteTrie()
    for v in values:
        quoted.insert(escape_outer(string_body(v, dialect), escape))
        # A number column also accepts its values quoted ('10001'): most DBMSs cast implicitly.
        if kind == "number" and _NUMBER.fullmatch(v):
            bare.insert(v.encode())
    return quoted, bare


# Korean particles that commonly follow a value in a question ("서울지점의", "B501에서").
_JOSA = ("에서는", "에서", "으로", "에게", "까지", "부터", "은", "는", "이", "가", "을", "를",
         "의", "에", "로", "와", "과", "도", "만")
_PUNCT = ",.;:!?()[]{}\"'“”‘’"
_BREAK = re.compile(rf"[\n{re.escape(_PUNCT)}]+")
# How many punctuation marks next to the words are tried as part of the value, at each end. Every combination of both
# ends is a span, so without a limit a question with long runs of punctuation holds up the model server.
_MAX_OUTER = 4
_QUOTED = re.compile(r"'([^'\n]+)'|\"([^\"\n]+)\"|“([^”\n]+)”|‘([^’\n]+)’")


def question_spans(question: str, max_words: int = 4) -> set[str]:
    """Spans of the question that are exempt from the penalty: what is inside quotes, as written and whatever its
    length, and runs of whole words, both cut at punctuation and with the punctuation as written (`(주)한빛`, `A.B`).

    Every span is a string the question contains: punctuation is kept or ends the run, never dropped from inside it
    (`'9'인` must not yield `9 인`). Arbitrary substrings would exempt short wrong values ("1", a common syllable), so
    a run of words must be long enough, its outer punctuation not counted.
    """
    spans: set[str] = set()
    for run in _BREAK.split(question):
        for span in _word_runs(run, max_words):
            spans.update((span, _without_josa(span)))
    # A quoted value is exempt as a whole below; left in, its quotes would become part of a span.
    for line in _QUOTED.sub("\n", question).split("\n"):
        for span in _word_runs(line, max_words):
            spans.update(_without_outer_punctuation(span))
    spans = {s for s in spans if _long_enough(s.strip(_PUNCT))}
    for m in _QUOTED.finditer(question):
        quoted = next(g for g in m.groups() if g is not None)
        if quoted.strip():
            spans.add(quoted)
    return spans


def _word_runs(text: str, max_words: int):
    words = list(re.finditer(r"\S+", text))
    for i in range(len(words)):
        for j in range(i + 1, min(i + max_words, len(words)) + 1):
            yield text[words[i].start():words[j - 1].end()]


def _without_josa(span: str) -> str:
    for josa in _JOSA:
        if span.endswith(josa) and len(span) > len(josa):
            return span[: -len(josa)]
    return span


def _without_outer_punctuation(span: str) -> set[str]:
    """The span as written, and with its outer punctuation and particle taken off: which of them belong to the value
    (`(주)한빛`, `한빛(주)`) and which to the sentence (`(한빛)`) cannot be told, so up to `_MAX_OUTER` marks next to the
    words are kept, one more at a time."""
    ends = set()
    for end in _peel_end(span):
        ends.add(end)
        ends.update(_peel_end(_without_josa(end)))
    leading = len(span) - len(span.lstrip(_PUNCT))
    starts = {0, *range(max(0, leading - _MAX_OUTER), leading + 1)}
    return {end[k:].strip() for end in ends for k in starts}


def _peel_end(s: str) -> list[str]:
    core = len(s.rstrip(_PUNCT))
    return [s, *(s[:k] for k in range(core, min(core + _MAX_OUTER + 1, len(s))))]


def _long_enough(s: str) -> bool:
    if s.isascii():
        return len(s) >= 3
    return len(s) >= 2


_IDENT_TAIL = frozenset(b"0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_.")
_WS = frozenset(b" \t\r\n")


class ValueAutomaton:
    """What may come after `col =` for one column.

    States:
      ("pre", sub)        before the literal; sub is "" | "N" (T-SQL national prefix) | "\\" (JSON escape)
      ("lit", v, q)       inside a quoted literal; v walks the value trie, q the question trie
      ("num", v)          inside a bare number
    A transition returns a state, LEAVE or DONE.
    """

    def __init__(self, quoted: ByteTrie, bare: ByteTrie, question: ByteTrie | None,
                 dialect: str, escape: str) -> None:
        self.quoted = quoted
        self.bare = bare
        self.question = question
        self.dialect = dialect
        self.escape = escape

    def start(self):
        return ("pre", "")

    def step(self, state, b: int):
        tag = state[0]
        if tag == "pre":
            return self._pre(state[1], b)
        if tag == "lit":
            _, v, q = state
            nv, nq = self.quoted.child(v, b), self.question.child(q, b) if self.question else None
            if nv is not None or nq is not None:
                return ("lit", nv, nq)
            # A closing quote at a terminal node ends the literal; this byte is already SQL.
            if self.quoted.terminal(v) or (self.question is not None and self.question.terminal(q)):
                return DONE
            return LEAVE
        if tag == "num":
            nv = self.bare.child(state[1], b)
            if nv is not None:
                return ("num", nv)
            if self.bare.terminal(state[1]) and b not in _IDENT_TAIL:
                return DONE
            return LEAVE
        raise AssertionError(state)

    def _pre(self, sub: str, b: int):
        if sub == "\\":
            # JSON-escaped whitespace (\n, \t, \r) before the literal.
            return ("pre", "") if b in b"ntr" else DONE
        if sub == "N":
            return self._open() if b == 0x27 else DONE
        if b in _WS:
            return ("pre", "")
        if b == 0x27:  # '
            return self._open()
        if b in b"Nn" and self.dialect == "tsql":
            return ("pre", "N")
        if b == 0x5C and self.escape == "json":  # backslash
            return ("pre", "\\")
        if (0x30 <= b <= 0x39 or b == 0x2D) and len(self.bare) > 1:
            nv = self.bare.child(ROOT, b)
            return ("num", nv) if nv is not None else LEAVE
        # Anything else is not a literal (a column, a subquery, a function, a bind parameter).
        return DONE

    def _open(self):
        return ("lit", ROOT, ROOT if self.question is not None else None)

    def set_only(self) -> "ValueAutomaton":
        """The same automaton without the question exemption: measures leaving the value set alone."""
        if self.question is None:
            return self
        if not hasattr(self, "_set_only"):
            self._set_only = ValueAutomaton(self.quoted, self.bare, None, self.dialect, self.escape)
        return self._set_only

    @staticmethod
    def set_state(state):
        """`state` for `set_only()`, or None once the literal has already left the value set (only the question
        trie still follows it)."""
        if state[0] == "lit":
            return None if state[1] is None else ("lit", state[1], None)
        return state

    def outcome(self, state) -> str | None:
        """How a value position that just ended at `state` went: in_set, question_span, or None (no literal)."""
        if state[0] == "lit":
            return "in_set" if self.quoted.terminal(state[1]) else "question_span"
        if state[0] == "num":
            return "in_set"
        return None
