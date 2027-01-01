"""Where the SQL argument sits in a model's output, per tool-call format.

A format answers three things: when the reasoning is over, where the SQL argument starts, and how the
SQL is escaped inside it. The end of a JSON string argument is its closing quote; a raw one ends at `argument_end`.

The patterns are matched against the end of the text written so far, outside the SQL argument; `{name}` stands for the
tool or argument name. Special tokens reach the state as their text, so a pattern names them as written.
"""

import re
from dataclasses import dataclass

_JSON_KEY = r'"{name}"\s*:\s*"'
_ANY_NAME = r"[A-Za-z_][A-Za-z0-9_.:-]*"


@dataclass(frozen=True)
class Format:
    name: str
    reasoning_end: tuple[str, ...]
    escape: str  # "none" | "json"
    tool: str  # ends where the target tool call's arguments begin
    argument: str  # ends where the argument's value begins
    end: str | None = None  # ends a tool call: the next argument found belongs to another tool
    raw_end: str = r"<\s*/\s*parameter\s*>|<\s*parameter\s*=[^>]*>|<\s*/\s*function\s*>"  # escape "none" only
    # Set when the markers are control tokens: `reasoning_end` and this one, which opens a tool call. Then only the
    # control token counts, never the same text written in ordinary tokens.
    control_call_open: str | None = None
    # Ends where a tool call of any tool begins, for a format whose `tool` pattern would also read prose as a call.
    # Unset: `tool` with the name left open.
    call: str | None = None

    def call_open(self) -> re.Pattern | None:
        """Matched against the end of the text, outside any call: a tool call (of any tool) has begun. None where the
        markers are control tokens — only the token opens a call."""
        if self.control_call_open is not None:
            return None
        pattern = self.call if self.call is not None else self.tool.replace("{name}", _ANY_NAME)
        return re.compile("(?:" + pattern + ")$")

    def tool_start(self, tool: str) -> re.Pattern:
        return re.compile("(?:" + self.tool.replace("{name}", re.escape(tool)) + ")$")

    def argument_start(self, argument: str) -> re.Pattern:
        return re.compile("(?:" + self.argument.replace("{name}", re.escape(argument)) + ")$")

    def tool_end(self) -> re.Pattern | None:
        return re.compile(f"(?:{self.end})$") if self.end else None

    def argument_end(self) -> re.Pattern:
        """Seen in the SQL outside any string, ends a raw argument."""
        return re.compile(f"(?:{self.raw_end})$")


def _function_xml(name: str, reasoning_end: tuple[str, ...], control_call_open: str | None = None) -> Format:
    """<function=NAME><parameter=KEY>VALUE</parameter></function>, VALUE raw. A <function=NAME> outside the call block
    counts as well, except where the markers are control tokens."""
    return Format(name, reasoning_end, "none", r"<\s*function\s*=\s*{name}\s*>", r"<\s*parameter\s*=\s*{name}\s*>",
                  r"<\s*/\s*function\s*>", control_call_open=control_call_open)


def _arg_key_xml(name: str, reasoning_end: tuple[str, ...], tag) -> Format:
    """<tool_call>NAME<arg_key>KEY</arg_key><arg_value>VALUE</arg_value></tool_call>, VALUE raw; `tag` names each tag
    (some models prefix or suffix them). A separator may follow NAME (`tool_sep`)."""
    t = {k: re.escape(tag(k)) for k in ("tool_call", "tool_sep", "arg_key", "arg_value")}
    return Format(name, reasoning_end, "none",
                  rf"<{t['tool_call']}>\s*{{name}}\s*(?:<{t['tool_sep']}>)?\s*<{t['arg_key']}>",
                  rf"<{t['arg_key']}>\s*{{name}}\s*</{t['arg_key']}>\s*<{t['arg_value']}>",
                  rf"</{t['tool_call']}>", rf"</{t['arg_value']}>|<{t['arg_key']}>")


def _invoke_xml(name: str, reasoning_end: tuple[str, ...], prefix: str = "") -> Format:
    """<invoke name="NAME"><parameter name="KEY" ...>VALUE</parameter></invoke>, VALUE raw; DeepSeek prefixes each tag
    with `｜DSML｜`."""
    p = re.escape(prefix)
    return Format(name, reasoning_end, "none", rf'<{p}invoke\s+name="{{name}}"\s*>',
                  rf'<{p}parameter\s+name="{{name}}"[^>]*>', rf"</{p}invoke>",
                  rf"</{p}parameter>|<{p}parameter\s[^>]*>|</{p}invoke>")


FORMATS: dict[str, Format] = {f.name: f for f in (
    # Qwen3-Coder, Qwen3.5 and later (vLLM `qwen3_xml` / `qwen3_coder`); also K-EXAONE 2.0, Granite 4.2, Nemotron 3,
    # Step-3.5, MiMo-V2.6. A <tool_call> also ends the reasoning.
    _function_xml("qwen3_xml", ("</think>", "<tool_call>")),
    # Qwen4: the same call between control tokens — <think>, </think>, <tool_call>, </tool_call> — which its tokenizer
    # never forms from text. So only the control token ends the reasoning or opens a call, and <function=NAME> counts
    # only inside one. The prompt ends with <think>, or <think></think> with reasoning off.
    _function_xml("qwen4", ("</think>", "<tool_call>"), control_call_open="<tool_call>"),
    # Seed-OSS: the qwen3 call inside <seed:tool_call>, reasoning in <seed:think>.
    _function_xml("seed_oss", ("</seed:think>", "<seed:tool_call>")),
    # <tool_call>{"name": NAME, "arguments": {"KEY": "VALUE"}}</tool_call>, VALUE a JSON string: Hermes, Qwen2.5,
    # Qwen3 (to 2507 and Next), EXAONE 4.x, Mi:dm 2.0, kanana-2, A.X, VAETKI, Tri, Motif-3.
    Format("hermes_json", ("</think>", "<tool_call>"), "json", r'"name"\s*:\s*"{name}"', _JSON_KEY, r"</tool_call>"),
    # Llama 3.1+: {"name": NAME, "parameters": {"KEY": "VALUE"}}, no reasoning.
    Format("llama3_json", (), "json", r'"name"\s*:\s*"{name}"', _JSON_KEY),
    # OpenAI harmony (gpt-oss): a tool call is a commentary message addressed to `functions.NAME`, its arguments JSON.
    #   <|start|>assistant<|channel|>commentary to=functions.NAME <|constrain|>json<|message|>{"KEY": "VALUE"}<|call|>
    # The recipient may come before or after the channel. Reasoning is the `analysis` channel, ended by <|end|>; a
    # model that calls the tool without reasoning first names the recipient, which ends the reasoning too.
    Format("harmony", ("<|end|>", "to=functions."), "json", r"to=functions\.{name}(?:\s|<)", _JSON_KEY,
           r"<\|call\|>|<\|end\|>"),
    # GLM-4.5 to 5.x, Ling 3, HyperCLOVA X SEED Think, Gravity.
    _arg_key_xml("glm", ("</think>", "<tool_call>"), lambda t: t),
    _arg_key_xml("longcat", ("</longcat_think>", "<longcat_tool_call>"), lambda t: "longcat_" + t),
    # Hunyuan 3: tags end in `:opensource`, and calls sit in a <tool_calls:opensource> block.
    _arg_key_xml("hy3", ("</think:opensource>", "<tool_calls:opensource>"), lambda t: t + ":opensource"),
    # DeepSeek V3.2 (`function_calls` block) and V4 (`tool_calls` block).
    _invoke_xml("deepseek_dsml", ("</think>", "<｜DSML｜function_calls>", "<｜DSML｜tool_calls>"), "｜DSML｜"),
    _invoke_xml("minimax", ("</think>", "<minimax:tool_call>")),
    _invoke_xml("ernie", ("</ernie:think>", "<ernie:tool_call>")),
    # DeepSeek V3 / R1 (`function<｜tool▁sep｜>NAME` and a ```json fence) and V3.1 (`NAME<｜tool▁sep｜>`).
    Format("deepseek_v3", ("</think>", "<｜tool▁calls▁begin｜>"), "json",
           r"(?:<｜tool▁call▁begin｜>{name}<｜tool▁sep｜>|<｜tool▁sep｜>{name}\s*(?:```json\s*)?)\{", _JSON_KEY,
           r"<｜tool▁call▁end｜>"),
    # Kimi K2: <|tool_call_begin|>functions.NAME:0<|tool_call_argument_begin|>{"KEY": "VALUE"}<|tool_call_end|>.
    Format("kimi_k2", ("</think>", "<|tool_calls_section_begin|>"), "json",
           r"functions\.{name}:\d+\s*<\|tool_call_argument_begin\|>", _JSON_KEY, r"<\|tool_call_end\|>"),
    # Kimi K3 (XTML): <|open|>call tool="NAME" index="1"<|sep|><|open|>argument key="KEY" type="string"<|sep|>VALUE
    # <|close|>argument<|sep|>…<|close|>call<|sep|>, VALUE raw. Reasoning is the `think` element.
    Format("kimi_k3", ("<|close|>think<|sep|>", "<|open|>tools<|sep|>"), "none",
           r'<\|open\|>call\s+tool="{name}"[^<]*<\|sep\|>', r'<\|open\|>argument\s+key="{name}"[^<]*<\|sep\|>',
           r"<\|close\|>call<\|sep\|>", r"<\|close\|>|<\|open\|>"),
    # Gemma 4: <|tool_call>call:NAME{KEY:<|"|>VALUE<|"|>,…}<tool_call|>, VALUE raw between <|"|> tokens. Reasoning is
    # the <|channel>thought … <channel|> block.
    Format("gemma4", ("<channel|>", "<|tool_call>"), "none", r"<\|tool_call>call:{name}\{",
           r'[{,]\s*{name}:<\|"\|>', r"<tool_call\|>", r'<\|"\|>'),
    # Mistral (v11+ tokenizers): [TOOL_CALLS]NAME[ARGS]{"KEY": "VALUE"}; older ones write
    # [TOOL_CALLS][{"name": NAME, "arguments": {...}}]. Reasoning is [THINK] … [/THINK].
    Format("mistral", ("[/THINK]", "[TOOL_CALLS]"), "json",
           r'\[TOOL_CALLS\]\s*{name}\s*\[ARGS\]|"name"\s*:\s*"{name}"', _JSON_KEY, r"\[TOOL_CALLS\]"),
    # Solar Open: <|tool_call:begin|>ID<|tool_call:name|>NAME<|tool_call:args|>{"KEY": "VALUE"}<|tool_call:end|>; the
    # reasoning is its own <|think|> … <|end|> message.
    Format("solar_open", ("<|end|>", "<|tool_calls|>"), "json", r"<\|tool_call:name\|>{name}<\|tool_call:args\|>",
           _JSON_KEY, r"<\|tool_call:end\|>"),
    # Solar Open2: <|tool_call:start|>NAME <|tool_arg:start|>KEY<|tool_arg:value|>VALUE<|tool_arg:end|>, VALUE raw.
    Format("solar_open2", ("<|think:end|>", "<|tool_call:start|>"), "none",
           r"<\|tool_call:start\|>{name}\s*<\|tool_arg:start\|>", r"<\|tool_arg:start\|>{name}<\|tool_arg:value\|>",
           r"<\|tool_call:end\|>", r"<\|tool_arg:end\|>|<\|tool_arg:start\|>"),
    # Pythonic (Llama 4, Llama 3.2): [NAME(KEY="VALUE", …)], VALUE a double-quoted Python string, read as JSON. A
    # single-quoted one is not found. No reasoning.
    Format("pythonic", (), "json", r"(?:^|[\[,\s]){name}\s*\(", r'[(,]\s*{name}\s*=\s*"', r"\)\s*[,\]]",
           call=r"\[\s*[A-Za-z_][A-Za-z0-9_]*\s*\("),
)}
