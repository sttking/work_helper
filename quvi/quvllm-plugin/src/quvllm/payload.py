"""The per-request contract with quvi.

vLLM's `vllm_xargs` accepts only strings, numbers and flat lists, so quvi sends the whole payload as one
JSON string under `PAYLOAD_KEY`:

    {
      "v": 1,
      "format": "qwen3_xml",            # how the model writes tool calls; see formats.FORMATS
      "tool": "ExecuteSql", "argument": "sql",
      "reasoning": true,                # skip text until the reasoning ends
      "dialect": "ansi",                # ansi | mysql | tsql — default for columns without one
      "epsilon": 0.1,                   # default strength; 1 = measure only, 0 = hard mask
      "columns": {
        "MGMT_BRANCH_CD": {"type": "string", "values": ["B501", "B502"], "epsilon": 0.05}
      },
      "question": "recent user messages, joined",
      "trace_id": "workflow id, joins plugin logs to quvi results",
      "rules": [                        # optional; rules of kinds other than the value penalty
        {"kind": "CHARSET_PENALTY", "site": "ANSWER_TEXT", "sets": ["HAN"], "epsilon": 0.0, "allow": "株"},
        {"kind": "PROMPT_JUDGE", "site": "PROMPT", "labels": ["PII", "INJECTION"], ...}   # see `judge`
      ]
    }

A rule of a kind this version does not read, or a set it does not know, is left out and named in `Payload.skipped`: a
payload from a newer quvi must not stop the call (DR-I7), and an old quvi never sends the key.

A request that also lists `{"positions": [offset, ...]}` (quvi#7169) reads the final hidden state at the token that ends
each byte offset of its prompt (see `positions`). With a capture id the rows are written under that id, for a Training
Run; with `{"linking": {...}}` a head scores them here and the output spells the picked positions (see `linking`), so
serving leaves nothing on the box. It needs one of the two.

A decision request (quvi#6828) carries `{"decision": {...}}` (see `decision`): its output is forced to spell the
choice probabilities. A request that only asks for its hidden state (quvi#6828) carries `{"capture": "<id>"}`: the processor writes the
final hidden state at its first sampled position under that id and changes no logits.

Column keys are bare column names, matched case-insensitively and without a table qualifier — the same
way quvi binds a collection setting to a column.
"""

import json
from dataclasses import dataclass, field

from . import charsets

MAX_POSITIONS = 8192
DIALECTS = ("ansi", "mysql", "tsql")
KINDS = ("string", "number")


@dataclass(frozen=True)
class Column:
    kind: str
    values: tuple[str, ...]
    epsilon: float
    dialect: str


@dataclass(frozen=True)
class Charset:
    """A CHARSET_PENALTY rule: the characters it blocks, those the call's context allows, and its strength."""
    blocked: charsets.Blocked
    allow: charsets.Allow
    epsilon: float


@dataclass(frozen=True)
class Template:
    """A TEMPLATE_GRAMMAR rule: the columns the call's context showed (None: not known), its strength, and the tool
    argument it reads — its own, beside the one the value rules read."""
    columns: tuple[str, ...] | None
    epsilon: float
    tool: str = "MakeDataResponse"
    argument: str = "template"


@dataclass(frozen=True)
class Payload:
    format: str
    tool: str
    argument: str
    reasoning: bool
    columns: dict[str, Column]
    question: str
    trace_id: str
    probe: bool = False
    capture: str = ""
    decision: dict | None = None
    linking: dict | None = None
    positions: tuple[int, ...] = ()
    extras: dict = field(default_factory=dict)
    charset: Charset | None = None
    judge: dict | None = None
    template: Template | None = None
    skipped: tuple[str, ...] = ()

    def column(self, name: str) -> Column | None:
        return self.columns.get(name.upper())


def parse(raw: str | dict) -> Payload:
    """Raises ValueError on a malformed payload; vLLM turns that into HTTP 400."""
    obj = json.loads(raw) if isinstance(raw, str) else raw
    if not isinstance(obj, dict):
        raise ValueError("payload must be a JSON object")
    if obj.get("v", 1) != 1:
        raise ValueError(f"unsupported payload version {obj.get('v')!r}")

    from .formats import FORMATS

    fmt = obj.get("format", "qwen3_xml")
    if fmt not in FORMATS:
        raise ValueError(f"unknown format {fmt!r}; known: {sorted(FORMATS)}")
    default_dialect = _dialect(obj.get("dialect", "ansi"))
    default_eps = _epsilon(obj.get("epsilon", 1.0))

    columns: dict[str, Column] = {}
    for name, spec in (obj.get("columns") or {}).items():
        if not isinstance(spec, dict):
            raise ValueError(f"column {name!r}: spec must be an object")
        kind = spec.get("type", "string")
        if kind not in KINDS:
            raise ValueError(f"column {name!r}: type must be one of {KINDS}")
        values = spec.get("values") or []
        if not isinstance(values, list):
            raise ValueError(f"column {name!r}: values must be a list")
        columns[name.upper()] = Column(
            kind=kind,
            values=tuple(str(v) for v in values),
            epsilon=_epsilon(spec.get("epsilon", default_eps)),
            dialect=_dialect(spec.get("dialect", default_dialect)),
        )

    charset, judge, template, skipped = _rules(obj.get("rules"), default_eps)
    tool, argument = str(obj.get("tool", "ExecuteSql")), str(obj.get("argument", "sql"))
    if template is not None and columns and (template.tool, template.argument) == (tool, argument):
        raise ValueError("the value rules and the TEMPLATE_GRAMMAR rule must read different arguments")

    return Payload(
        format=fmt,
        tool=tool,
        argument=argument,
        reasoning=bool(obj.get("reasoning", False)),
        columns=columns,
        question=str(obj.get("question", "")),
        trace_id=str(obj.get("trace_id", "")),
        probe=obj.get("probe") is True,
        capture=_capture(obj.get("capture")),
        decision=_decision(obj.get("decision")),
        linking=_linking(obj.get("linking"), obj.get("positions")),
        positions=_positions(obj.get("positions"), obj.get("capture") or obj.get("linking")),
        charset=charset,
        judge=judge,
        template=template,
        skipped=skipped,
    )


def _rules(raw, default_eps: float):
    """(charset rule, judge spec, template rule, names of the rules left out)."""
    if raw is None:
        return None, None, None, ()
    if not isinstance(raw, list) or not all(isinstance(r, dict) for r in raw):
        raise ValueError("rules must be a list of objects")
    found: list[Charset] = []
    judges: list[dict] = []
    templates: list[Template] = []
    skipped: list[str] = []
    for rule in raw:
        kind = rule.get("kind")
        if kind == "TEMPLATE_GRAMMAR" and rule.get("site", "TEMPLATE") == "TEMPLATE":
            templates.append(_template(rule, default_eps))
            continue
        if kind == "PROMPT_JUDGE" and rule.get("site", "PROMPT") == "PROMPT":
            from .judge import parse as parse_judge
            judges.append(parse_judge(rule))
            continue
        site = rule.get("site", "ANSWER_TEXT")
        if kind != "CHARSET_PENALTY" or site != "ANSWER_TEXT":
            skipped.append(f"{kind}:{site}")
            continue
        names = rule.get("sets")
        if not isinstance(names, list) or not all(isinstance(n, str) for n in names):
            raise ValueError("a CHARSET_PENALTY rule needs sets: a list of names")
        known = [n for n in names if n in charsets.NAMES]
        skipped.extend(f"set:{n}" for n in names if n not in charsets.NAMES)
        if not known:
            skipped.append("CHARSET_PENALTY:no known set")
            continue
        allow = rule.get("allow", "")
        if not isinstance(allow, str) or len(allow) > charsets.MAX_ALLOW:
            raise ValueError(f"allow must be a string of at most {charsets.MAX_ALLOW} characters")
        found.append(Charset(charsets.Blocked(known), charsets.Allow(allow),
                             _epsilon(rule.get("epsilon", default_eps))))
    if len(found) > 1:
        raise ValueError("a request carries one CHARSET_PENALTY rule")
    if len(judges) > 1:
        raise ValueError("a request carries one PROMPT_JUDGE rule")
    if len(templates) > 1:
        raise ValueError("a request carries one TEMPLATE_GRAMMAR rule")
    return ((found[0] if found else None), (judges[0] if judges else None), (templates[0] if templates else None),
            tuple(skipped))


MAX_TEMPLATE_COLUMNS = 20_000


def _template(rule: dict, default_eps: float) -> Template:
    tool, argument = rule.get("tool", "MakeDataResponse"), rule.get("argument", "template")
    if not isinstance(tool, str) or not tool or not isinstance(argument, str) or not argument:
        raise ValueError("a TEMPLATE_GRAMMAR rule names its tool and argument")
    columns = rule.get("columns")
    if columns is not None:
        if (not isinstance(columns, list) or len(columns) > MAX_TEMPLATE_COLUMNS
                or not all(isinstance(c, str) and c for c in columns)):
            raise ValueError(f"TEMPLATE_GRAMMAR columns must be up to {MAX_TEMPLATE_COLUMNS} names")
        columns = tuple(dict.fromkeys(columns))
    return Template(columns, _epsilon(rule.get("epsilon", default_eps)), tool, argument)


def _decision(d) -> dict | None:
    if d is None:
        return None
    from .decision import parse as parse_decision
    return parse_decision(d)


def _linking(spec, p) -> dict | None:
    if spec is None:
        return None
    if p is None:
        raise ValueError("linking needs positions")
    from .linking import parse as parse_linking
    return parse_linking(spec)


def _positions(p, reader) -> tuple[int, ...]:
    if p is None:
        return ()
    if not reader:
        raise ValueError("positions needs a capture id or linking")
    if (not isinstance(p, list) or not 1 <= len(p) <= MAX_POSITIONS
            or not all(isinstance(x, int) and not isinstance(x, bool) and x >= 1 for x in p)):
        raise ValueError(f"positions must be 1-{MAX_POSITIONS} byte offsets of at least 1")
    return tuple(p)


def _capture(c) -> str:
    if c is None:
        return ""
    from .capture import valid_id
    if not valid_id(c):
        raise ValueError("capture must be an id of 1-200 characters from [A-Za-z0-9_.:-]")
    return c


def _dialect(d) -> str:
    if d not in DIALECTS:
        raise ValueError(f"dialect must be one of {DIALECTS}, got {d!r}")
    return d


def _epsilon(e) -> float:
    e = float(e)
    # 0 is a hard mask: a token leaving both the values and the question spans cannot be chosen.
    if not 0.0 <= e <= 1.0:
        raise ValueError(f"epsilon must be in [0, 1], got {e}")
    return e
