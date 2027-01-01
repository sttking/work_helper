"""Incremental SQL scanner that spots value positions while the SQL is still being written.

This is a stand-in for `sqlast` (quvi's SQL parser), which needs a prefix mode before it can do this.
The interface — feed characters, get "a value for column X starts here" — is what the `sqlast` version
will keep. Anything it cannot read confidently returns no column (fail open).

Value positions it knows: `col = …`, `col <> …`, `col != …`, `col [NOT] IN (…, …)`. The column is
the last part of a possibly qualified name; a function call or expression on the left gives none.
Range comparisons (<, <=, >, >=, BETWEEN) and LIKE are not value positions here.
"""

import re

_PART = r'(?:"[^"]+"|\[[^\]]+\]|`[^`]+`|[^\W\d][\w$#]*)'
_COLUMN_AT_END = re.compile(rf"({_PART})\s*$")
_QUALIFIED_AT_END = re.compile(rf"{_PART}(?:\s*\.\s*{_PART})*\s*$")
_IN_AT_END = re.compile(rf"({_PART})\s+(?:NOT\s+)?IN\s*\($", re.IGNORECASE)
_KEYWORDS = frozenset({"AND", "OR", "NOT", "WHEN", "THEN", "ELSE", "CASE", "WHERE", "ON", "HAVING",
                       "SELECT", "SET", "IS", "NULL", "IN", "LIKE"})

_TAIL_MAX = 256


def _bare(part: str) -> str:
    if part[0] in '"[`':
        return part[1:-1]
    return part


class SqlScanner:
    def __init__(self) -> None:
        self._state = "code"  # code | squote | dquote | bracket | backtick | line | block
        self._tail = ""  # recent code, with string contents dropped
        self._depth = 0
        self._in_lists: list[tuple[int, str]] = []  # (paren depth, column) of open IN lists
        self._prev = ""

    @property
    def in_string(self) -> bool:
        return self._state == "squote"

    @property
    def tail(self) -> str:
        return self._tail

    def feed(self, c: str) -> str | None:
        """Consume one character; return a column name if a value for it starts right after `c`."""
        prev, self._prev = self._prev, c
        st = self._state
        if st == "squote":
            if c == "'":
                self._state = "code"  # a doubled '' reopens on the next char
                self._push(c)
            return None
        if st == "line":
            if c == "\n":
                self._state = "code"
            return None
        if st == "block":
            if prev == "*" and c == "/":
                self._state = "code"
                self._prev = ""
            return None
        if st in ("dquote", "bracket", "backtick"):
            self._push(c)
            if (st == "dquote" and c == '"') or (st == "bracket" and c == "]") or (st == "backtick" and c == "`"):
                self._state = "code"
            return None

        # code
        if c == "-" and prev == "-":
            self._state = "line"
            self._tail = self._tail[:-1]
            return None
        if c == "*" and prev == "/":
            self._state = "block"
            self._tail = self._tail[:-1]
            self._prev = ""
            return None
        if c == "'":
            self._state = "squote"
            self._push(c)
            return None
        if c == '"':
            self._state = "dquote"
        elif c == "[":
            self._state = "bracket"
        elif c == "`":
            self._state = "backtick"

        before = self._tail
        self._push(c)

        if c == "=" and prev not in "<>!=":
            return self._column_before(before)
        if c == "=" and prev == "!":
            return self._column_before(before[:-1])
        if c == ">" and prev == "<":
            return self._column_before(before[:-1])
        if c == "(":
            self._depth += 1
            m = _IN_AT_END.search(self._tail)
            if m and m.group(1).upper() not in _KEYWORDS:
                self._in_lists.append((self._depth, _bare(m.group(1))))
                return _bare(m.group(1))
            return None
        if c == ")":
            if self._in_lists and self._in_lists[-1][0] == self._depth:
                self._in_lists.pop()
            self._depth = max(0, self._depth - 1)
            return None
        if c == "," and self._in_lists and self._in_lists[-1][0] == self._depth:
            return self._in_lists[-1][1]
        return None

    def _column_before(self, text: str) -> str | None:
        m = _QUALIFIED_AT_END.search(text)
        if not m:
            return None
        last = _COLUMN_AT_END.search(text)
        name = last.group(1)
        if name.upper() in _KEYWORDS:
            return None
        return _bare(name)

    def _push(self, c: str) -> None:
        self._tail = (self._tail + c)[-_TAIL_MAX:]
