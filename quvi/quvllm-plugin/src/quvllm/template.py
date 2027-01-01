"""TEMPLATE_GRAMMAR: the names a model may write inside the holes of quvi's answer template (the `template` argument of
`MakeDataResponse`), kept to the hole grammar quvi reads (its `FormulaParser`).

    {"kind": "TEMPLATE_GRAMMAR", "site": "TEMPLATE", "tool": "MakeDataResponse", "argument": "template",
     "columns": ["매출", "지역"], "epsilon": 0.0}

A hole is `{expression!conversion:format}`. Inside the expression:

- a name is a table (`df`, `table1` …), a column the call's context showed (`columns`), a function the grammar calls,
  a keyword or `True`/`False`/`None`;
- after `.` comes `iloc` or an aggregation (`sum`, `mean`, `count`, `tolist`, `to_list`), or an operation on rows quvi
  knows by name (`.loc`, `.groupby`, `.idxmax`). quvi refuses the last kind and tells the model to do it in SQL; kept
  out, a model wrote another value in its place (`.iloc[0]` for the largest) and quvi filled the wrong answer. So the
  name passes and the rest of its hole is left alone;
- `.iloc` does not follow a bare table: a row of a table is picked from a column (`table1['매출'].iloc[0]`), the order
  the grammar evaluates;
- an aggregation is written `()` with nothing inside, and `.iloc` is followed by `[`;
- where a value is due no `if`, `else`, `and` or `or` comes, and after a value and a space no other word does;
- a slice, a list or a dict is no part of the grammar: no `:`, `{` or `}` inside brackets, and no `[` where a value is due;
- nothing is taken from one value: after an aggregation, a function's call, a picked row, a number or a string comes no
  `.`, `[` or `(`. A list (`.tolist()`, `sorted(…)`) gives a row by `[…]` or `.iloc[…]` and nothing else. Without this a
  model whose word was kept out went on with the names it was left (`.tolist().tolist()…`) to its token limit;
- a quoted key right after `[` is a column the context showed;
- calls open one inside another at most four deep: a model that lost its way wrote `int(int(int(…` to its token limit.

A name position whose first byte is not a name (a digit, an operator, a quote, a space) is no name: it is left alone.
After a `.` only a name can follow, so there such a byte is kept out too (`..idxmax`).
A tokenizer joins a dot or an operator with the name after it (`.loc`), so a token is read to its end by
`ExpressionAutomaton`, not only from a position the previous token opened.
Without `columns` (quvi saw no result columns) names and keys are left alone and only attributes are kept.
The literal text around the holes, the conversion and the format spec are never touched.
"""

import re

from .trie import DONE, LEAVE, ROOT, ByteTrie, escape_outer

TABLES = ("df",) + tuple(f"table{i}" for i in range(1, 11))
BUILTINS = ("len", "round", "abs", "int", "float", "str", "min", "max", "sum", "sorted")
KEYWORDS = ("if", "else", "and", "or", "not", "True", "False", "None")
JOINERS = ("if", "else", "and", "or")  # the keywords that come after a value; the others come where a value is due
AGGREGATIONS = ("sum", "mean", "count", "tolist", "to_list")
ATTRIBUTES = ("iloc",) + AGGREGATIONS
# What quvi knows as an operation on rows (`FormulaParser.FRAME_METHODS`): it refuses the hole and says to do it in SQL.
ROW_OPERATIONS = ("query", "loc", "where", "filter", "isin", "groupby", "sort_values", "sort_index", "head", "tail",
                  "nlargest", "nsmallest", "drop", "drop_duplicates", "unique", "nunique", "merge", "pivot", "agg",
                  "aggregate", "apply", "map", "idxmax", "idxmin")

_TABLE = re.compile(r"^(df|table\d+)$")
_TABLE_START = re.compile(r"d|df|t|ta|tab|tabl|table\d{0,3}")
_TAIL_MAX = 256


def _ident_byte(b: int) -> bool:
    return b == 0x5F or 0x30 <= b <= 0x39 or 0x41 <= b <= 0x5A or 0x61 <= b <= 0x7A or b >= 0x80


def _ident_start_byte(b: int) -> bool:
    return _ident_byte(b) and not 0x30 <= b <= 0x39


def _ident_char(c: str) -> bool:
    return c == "_" or c.isalnum()


class NameAutomaton:
    """One name from `names`, ended by the first byte that cannot continue a name. A first byte that cannot start a name
    is no name at all (DONE), or a departure where a name is `required`."""

    question = None

    def __init__(self, names: ByteTrie, required: bool = False) -> None:
        self.names = names
        self.required = required

    def outcome(self, state):
        return None  # a name that stayed is not an event: a template holds many; a departure is ("leave")

    def start(self):
        return ("pre",)

    def step(self, state, b: int):
        if state[0] == "pre":
            if not _ident_start_byte(b):
                return LEAVE if self.required else DONE
            node = self.names.child(ROOT, b)
            return ("in", node) if node is not None else LEAVE
        node = state[1]
        if _ident_byte(b):
            nxt = self.names.child(node, b)
            return ("in", nxt) if nxt is not None else LEAVE
        return DONE if self.names.terminal(node) else LEAVE


class SubscriptAutomaton:
    """What follows `[`: a quoted column key from `keys` (closing quote included), or a name, or anything else (DONE)."""

    question = None

    def __init__(self, keys: ByteTrie, names: ByteTrie, escape: str) -> None:
        self.keys = keys
        self.name = NameAutomaton(names)
        self.escape = escape

    def outcome(self, state):
        return None

    def start(self):
        return ("pre",)

    def step(self, state, b: int):
        tag = state[0]
        if tag == "pre":
            if b == 0x27 or b == 0x22 or (b == 0x5C and self.escape == "json"):
                node = self.keys.child(ROOT, b)
                return ("key", node) if node is not None else LEAVE
            nxt = self.name.step(self.name.start(), b)
            return ("name", nxt) if isinstance(nxt, tuple) else nxt
        if tag == "key":
            if self.keys.terminal(state[1]):
                return DONE  # the key closed on the previous byte; this one is already the expression's
            nxt = self.keys.child(state[1], b)
            return ("key", nxt) if nxt is not None else LEAVE
        nxt = self.name.step(state[1], b)
        return ("name", nxt) if isinstance(nxt, tuple) else nxt


def joiner_trie(escape: str) -> ByteTrie:
    t = ByteTrie()
    for w in JOINERS:
        t.insert(escape_outer(w, escape))
    return t


def name_trie(columns, escape: str) -> ByteTrie:
    t = ByteTrie()
    names = set(TABLES) | set(BUILTINS) | set(KEYWORDS) - set(JOINERS)
    names |= {c for c in columns if c.isidentifier()}
    for n in names:
        t.insert(escape_outer(n, escape))
    return t


def attribute_trie(kind: str, escape: str) -> ByteTrie:
    t = ByteTrie()
    for a in {"attribute_table": AGGREGATIONS, "attribute_list": ("iloc",)}.get(kind, ATTRIBUTES) + ROW_OPERATIONS:
        t.insert(escape_outer(a, escape))
    return t


def key_trie(columns, escape: str) -> ByteTrie:
    t = ByteTrie()
    for c in columns:
        for q in ("'", '"'):
            if q in c:
                continue
            t.insert(escape_outer(q + c + q, escape))
    return t


# What the expression written so far stands for, as far as it decides what may follow it. _ABSENT: a value must come first
# (the start, after an operator, a bracket or a keyword). None: a value whose kind is not known (a parenthesized
# expression, a bare name), which nothing is kept from.
_ABSENT = "absent"
_TABLE_VALUE, _COLUMN, _FUNCTION, _SORTED, _SCALAR, _LIST = "table", "column", "function", "sorted", "scalar", "list"
_WORDS = TABLES + BUILTINS + KEYWORDS + ATTRIBUTES + ROW_OPERATIONS
# Open brackets, one letter each: a group, a function's call, `sorted`'s call, `[` before its first character, `[` with a
# quoted key, `[` with a position. "?" stands for the brackets below the ones a snapshot keeps.
_CALLS = {_FUNCTION: "c", _SORTED: "o"}
_CLOSED = {"g": None, "c": _SCALAR, "o": _LIST, "[": None, "k": _COLUMN, "p": _SCALAR, "?": None}
_KEPT_BRACKETS = 4
_CALLS_DEEP = "c" * _KEPT_BRACKETS  # calls open one inside another, as deep as a hole needs them


class TemplateScanner:
    """Reads the template argument character by character (JSON-unescaped) and says, after each character, what kind of
    name may start next: `name`, `joiner` (a value stands before it), `subscript`, `attribute` / `attribute_table` / `attribute_list` (by what stands before
    the dot), or None. `refuses` says whether a character cannot come next, whatever follows it."""

    def __init__(self) -> None:
        self._hole = False
        self._part = "expr"  # expr | spec (after ! or : at the hole's top level) | rows (after an operation on rows)
        self._tail = ""
        self._open_expression()

    def _open_expression(self) -> None:
        self._quote = ""
        self._brackets = ""
        self._token = ""  # the name or number being written
        self._number = False
        self._dotted = False  # the token is an attribute: a dot stands before it
        self._value = _ABSENT
        self._need = ""  # the one character that can follow: `[` of `.iloc`, `(` and `)` of an aggregation
        self._result = None  # what the aggregation being written gives

    @property
    def in_expression(self) -> bool:
        return self._hole and self._part == "expr"

    def snapshot(self) -> tuple:
        """What decides the kinds of the characters to come, for a scanner inside an expression. A name is kept only as
        far as it can still be one that matters, and brackets only as deep as a token closes, so equal situations share
        one snapshot."""
        token = self._token
        if token:
            known = _TABLE_START.fullmatch(token) or any(w.startswith(token) for w in _WORDS)
            token = "0" if self._number else token if known else "x"
        brackets = self._brackets
        if len(brackets) > _KEPT_BRACKETS:
            brackets = "?" + brackets[-_KEPT_BRACKETS:]
        return self._quote, brackets, token, self._number, self._dotted, self._value, self._need, self._result

    @classmethod
    def at(cls, snapshot: tuple) -> "TemplateScanner":
        sc = cls()
        sc._hole = True
        (sc._quote, sc._brackets, sc._token, sc._number, sc._dotted, sc._value, sc._need, sc._result) = snapshot
        return sc

    @property
    def in_string(self) -> bool:
        return bool(self._quote)

    @property
    def tail(self) -> str:
        return self._tail

    def refuses(self, c: str) -> bool:
        """Whether `c` right here makes an expression the grammar never reads or quvi never evaluates."""
        if not self.in_expression or self._quote or c == "\\" or c.isspace():
            return False
        value, need = self._value, self._need
        if self._token:
            if _ident_char(c) or (c == "." and self._number):
                return False
            value, need, _ = self._meaning()
        if need:
            return c != need
        if self._brackets and c in ":{}":
            return True  # a slice, a lambda or a dict; or the hole's end with a bracket open
        if value == _ABSENT:
            return c in ".[])},:"  # no list literal, and no operator without what it works on
        if value == _FUNCTION and c == "(" and self._brackets.endswith(_CALLS_DEEP):
            return True
        return (value == _SCALAR and c in ".[(") or (value in (_LIST, _COLUMN) and c == "(")

    def feed(self, c: str):
        self._tail = (self._tail + c)[-_TAIL_MAX:]
        if not self._hole:
            if c == "{":
                self._hole, self._part = True, "expr"
                self._open_expression()
                return "name"
            return None
        if self._quote:
            if c == "\\":
                return None
            if c == self._quote:
                self._quote = ""
                self._value = _SCALAR
            return None
        if c == "}" and (not self._brackets or self._part == "rows"):
            self._hole = False
            return None
        if self._part != "expr":
            if self._part == "rows" and c in "'\"":
                self._quote = c
            return None
        if c == "{" and not self._token and not self._brackets:
            return "name"  # a doubled brace opens the same hole
        if _ident_char(c):
            if not self._token:
                self._number = c.isdigit()
                self._subscript("p")
            self._token += c
            return None
        if c == "." and self._number:
            self._token += c
            return None
        if self._dotted and self._token in ROW_OPERATIONS:
            self._part = "rows"
            return self.feed(c)
        self._end_token()
        if c in "'\"":
            self._subscript("k")
            self._quote = c
            return None
        if c in "!:" and not self._brackets:
            self._part = "spec"
            return None
        if c.isspace():
            return "name" if self._value == _ABSENT else "joiner" if not self._need else None
        value, need = self._value, self._need
        self._value, self._need = _ABSENT, ""
        if c == "[":
            self._brackets += "p" if need == "[" else "["
            return "subscript"
        if c == "]":
            self._value = self._close()
            return None
        if c == ".":
            self._subscript("p")
            self._dotted = True
            return {_TABLE_VALUE: "attribute_table", _LIST: "attribute_list"}.get(value, "attribute")
        if c == "(":
            if need == "(":
                self._need = ")"
                return None
            self._subscript("p")
            self._brackets += _CALLS.get(value, "g")
            return "name"
        if c == ")":
            self._value = self._result if need == ")" else self._close()
            return None
        self._subscript("p")
        return "name"

    def _subscript(self, kind: str) -> None:
        """The first character after `[` says whether a column key or a position is written."""
        if self._brackets.endswith("["):
            self._brackets = self._brackets[:-1] + kind

    def _close(self):
        if not self._brackets:
            return None
        if self._brackets != "?":
            closed, self._brackets = self._brackets[-1], self._brackets[:-1]
            return _CLOSED[closed]
        return None

    def _meaning(self) -> tuple:
        """(value, need, result) once the token being written ends here."""
        token = self._token
        if self._number:
            return _SCALAR, "", None
        if self._dotted:
            if token == "iloc":
                return None, "[", None
            if token in AGGREGATIONS:
                return None, "(", _LIST if token in ("tolist", "to_list") else _SCALAR
            return None, "", None
        if _TABLE.match(token):
            return _TABLE_VALUE, "", None
        if token in BUILTINS:
            return _SORTED if token == "sorted" else _FUNCTION, "", None
        return _ABSENT if token in KEYWORDS and token not in ("True", "False", "None") else None, "", None

    def _end_token(self) -> None:
        if self._token:
            self._value, self._need, self._result = self._meaning()
        self._token, self._number, self._dotted = "", False, False


class ExpressionAutomaton:
    """A hole's expression, byte by byte: opens the position each byte starts and leaves when a name in it does.

    A state is (the scanner's snapshot, the open position as (kind, its automaton's state) or None). Once a byte needs
    no check — a string, the format spec, the end of the hole, a name nothing constrains — the rest of the token is left
    alone (DONE), which also keeps the walk over the vocabulary to the part the grammar reaches."""

    question = None

    def __init__(self, position) -> None:
        self.position = position  # kind -> the automaton of that position, None when it is not kept

    def step(self, state, b: int):
        snapshot, opened = state
        if opened is not None:
            kind, inner = opened
            nxt = self.position(kind).step(inner, b)
            if nxt is LEAVE:
                return LEAVE
            if nxt is DONE and inner[0] == "key":
                return DONE
            opened = None if nxt is DONE else (kind, nxt)
        scanner = TemplateScanner.at(snapshot)
        c = chr(b) if b < 0x80 else "x"
        if scanner.refuses(c):
            return LEAVE
        if opened is None and (_ident_byte(b) or b == 0x5C):
            return DONE
        kind = scanner.feed(c)
        if opened is None:
            if not scanner.in_expression or scanner.in_string:
                return DONE
            auto = self.position(kind) if kind is not None else None
            if auto is not None:
                opened = (kind, auto.start())
        return scanner.snapshot(), opened
