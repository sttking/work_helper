"""invariant: the value penalty acts only inside the SQL argument of the target tool call, after the
reasoning, at a literal compared to a column that has a value set — nowhere else."""

import json
import re

import pytest

from quvllm import payload as payload_mod
from quvllm.sqlscan import SqlScanner
from quvllm.state import Caches, RequestState

from helpers import greedy_ids, index, toy_vocab

COLUMNS = {"MGMT_BRANCH_CD": {"type": "string", "values": ["B501", "B502", "서울지점"], "epsilon": 0.1}}


def make_state(fmt="qwen3_xml", reasoning=True, question="", columns=COLUMNS, events=None):
    p = payload_mod.parse(json.dumps({
        "format": fmt, "reasoning": reasoning, "columns": columns, "question": question, "trace_id": "w1",
    }))
    return RequestState(p, Caches(), events.append if events is not None else None)


def replay(state, text: str, vocab=None):
    """Feed `text` token by token; return the target column name after each token."""
    vocab = vocab or toy_vocab()
    seen = []
    for tid in greedy_ids(vocab, text.encode()):
        state.feed_bytes(vocab[tid])
        t = state.target()
        seen.append(t[0] and state._column_name if t else None)
    return seen


QWEN_PREFIX = "<think>\nmgmt_branch_cd = 'B999' looks wrong\n</think>\n\n<tool_call>\n<function=ExecuteSql>\n<parameter=sql>\n"


def test_reasoning_text_is_ignored():
    st = make_state()
    replay(st, "<think>\nWHERE mgmt_branch_cd = 'B")
    assert st.target() is None


def test_value_position_inside_sql_argument():
    st = make_state()
    replay(st, QWEN_PREFIX + "SELECT * FROM acct a WHERE a.mgmt_branch_cd = 'B5")
    t = st.target()
    assert t is not None and t[0].values[0] == "B501"


def test_other_tool_is_ignored():
    st = make_state()
    replay(st, "</think>\n<tool_call>\n<function=GetTableSchema>\n<parameter=sql>\nWHERE mgmt_branch_cd = 'B")
    assert st.target() is None


def test_column_without_value_set_is_ignored():
    st = make_state()
    replay(st, QWEN_PREFIX + "SELECT * FROM t WHERE cust_nm = '")
    assert st.target() is None


def test_events_in_set_and_leave():
    events = []
    st = make_state(events=events)
    replay(st, QWEN_PREFIX + "SELECT * FROM t WHERE mgmt_branch_cd = 'B501' AND mgmt_branch_cd = 'B599' AND x = 1"
           "\n</parameter>\n</function>\n</tool_call>")
    assert [e["event"] for e in events] == ["in_set", "leave"]
    assert all(e["trace_id"] == "w1" and e["column"] == "MGMT_BRANCH_CD" for e in events)
    assert all("B5" not in json.dumps(e) for e in events)  # no values in logs


def test_question_span_event():
    events = []
    st = make_state(events=events, question="강남지점의 잔액")
    replay(st, QWEN_PREFIX + "SELECT * FROM t WHERE mgmt_branch_cd = '강남지점' ")
    assert [e["event"] for e in events] == ["question_span"]


def test_in_list_each_item_is_a_value_position():
    events = []
    st = make_state(events=events)
    replay(st, QWEN_PREFIX + "SELECT * FROM t WHERE mgmt_branch_cd IN ('B501', 'B502', 'B7') ")
    assert [e["event"] for e in events] == ["in_set", "in_set", "leave"]


def test_sql_argument_ends_at_closing_tag():
    st = make_state()
    replay(st, QWEN_PREFIX + "SELECT 1\n</parameter>\n</function>\n</tool_call>\nmgmt_branch_cd = '")
    assert st.target() is None


def test_case_when_is_a_value_position():
    events = []
    st = make_state(events=events)
    replay(st, QWEN_PREFIX + "SELECT SUM(CASE WHEN mgmt_branch_cd = 'B502' THEN bal END) FROM t")
    assert [e["event"] for e in events] == ["in_set"]


def test_korean_value_split_across_tokens():
    events = []
    st = make_state(events=events)
    vocab = toy_vocab()
    replay(st, QWEN_PREFIX + "SELECT 1 FROM t WHERE mgmt_branch_cd = '서울지점' ", vocab)
    assert [e["event"] for e in events] == ["in_set"]


def test_hermes_json_format():
    events = []
    st = make_state(fmt="hermes_json", reasoning=False, events=events)
    text = ('<tool_call>\n{"name": "ExecuteSql", "arguments": {"sql": '
            + json.dumps("SELECT * FROM t\nWHERE mgmt_branch_cd = 'B501' AND mgmt_branch_cd = 'B9'", ensure_ascii=False)
            + "}}\n</tool_call> mgmt_branch_cd = '")
    replay(st, text)
    assert [e["event"] for e in events] == ["in_set", "leave"]
    assert st.target() is None


def _harmony_call(sql: str, recipient_first: bool = False) -> str:
    header = ("<|start|>assistant to=functions.ExecuteSql<|channel|>commentary <|constrain|>json" if recipient_first
              else "<|start|>assistant<|channel|>commentary to=functions.ExecuteSql <|constrain|>json")
    return header + "<|message|>" + json.dumps({"sql": sql}, ensure_ascii=False) + "<|call|>"


HARMONY_SQL = "SELECT * FROM t\nWHERE mgmt_branch_cd = 'B501' AND mgmt_branch_cd = 'B9'"


def test_harmony_format_after_analysis():
    events = []
    st = make_state(fmt="harmony", reasoning=True, events=events)
    text = ("<|channel|>analysis<|message|>mgmt_branch_cd = 'B999' looks wrong<|end|>"
            + _harmony_call(HARMONY_SQL) + " mgmt_branch_cd = '")
    replay(st, text)
    assert [e["event"] for e in events] == ["in_set", "leave"]
    assert st.target() is None


def test_harmony_format_without_analysis_and_recipient_first():
    events = []
    st = make_state(fmt="harmony", reasoning=True, events=events)
    replay(st, _harmony_call(HARMONY_SQL, recipient_first=True))
    assert [e["event"] for e in events] == ["in_set", "leave"]


def test_harmony_other_tool_and_analysis_are_ignored():
    events = []
    st = make_state(fmt="harmony", reasoning=True, events=events)
    text = ("<|channel|>analysis<|message|>WHERE mgmt_branch_cd = 'B9'<|end|>"
            "<|start|>assistant<|channel|>commentary to=functions.ListTables <|constrain|>json<|message|>"
            + json.dumps({"sql": "WHERE mgmt_branch_cd = 'B9'"}) + "<|call|>")
    replay(st, text)
    assert events == []


QWEN4_MARKERS = ("<think>", "</think>", "<tool_call>", "</tool_call>", "<|im_end|>")


def replay_qwen4(state, text: str):
    """Feed `text` as Qwen4 writes it: a marker in ⟦ ⟧ is its control token, the rest ordinary tokens — so a marker
    written without brackets reaches the state as text, over several tokens."""
    vocab = [t for t in toy_vocab() if t.decode("latin-1") not in QWEN4_MARKERS]
    for i, part in enumerate(re.split(r"⟦(.*?)⟧", text)):
        if i % 2:
            state.feed_bytes(part.encode(), control=True)
        else:
            for tid in greedy_ids(vocab, part.encode()):
                state.feed_bytes(vocab[tid])


QWEN4_CALL = ("⟦<tool_call>⟧\n<function=ExecuteSql>\n<parameter=sql>\n"
              "SELECT * FROM t WHERE mgmt_branch_cd = 'B501' AND mgmt_branch_cd = 'B9'\n</parameter>\n</function>\n"
              "⟦</tool_call>⟧")


def test_qwen4_reasoning_ends_only_at_its_control_token():
    events = []
    st = make_state(fmt="qwen4", events=events)
    replay_qwen4(st, "the call is </think><tool_call>\n<function=ExecuteSql>\n<parameter=sql>\nWHERE mgmt_branch_cd = 'B")
    assert st.target() is None
    replay_qwen4(st, "⟦</think>⟧" + QWEN4_CALL + "⟦<|im_end|>⟧")
    assert [e["event"] for e in events] == ["in_set", "leave"]


def test_qwen4_a_tool_call_written_as_text_is_content():
    st = make_state(fmt="qwen4")
    replay_qwen4(st, "⟦</think>⟧<tool_call>\n<function=ExecuteSql>\n<parameter=sql>\nWHERE mgmt_branch_cd = 'B")
    assert st.target() is None


def test_qwen4_with_reasoning_off_and_an_argument_cut_by_a_control_token():
    events = []
    st = make_state(fmt="qwen4", reasoning=False, events=events)
    replay_qwen4(st, QWEN4_CALL)
    assert [e["event"] for e in events] == ["in_set", "leave"]
    replay_qwen4(st, "⟦<tool_call>⟧\n<function=ExecuteSql>\n<parameter=sql>\nSELECT 1⟦</tool_call>⟧ mgmt_branch_cd = '")
    assert st.target() is None


def test_control_flag_is_ignored_by_formats_whose_markers_are_text():
    st = make_state(fmt="qwen3_xml", reasoning=False)
    replay_qwen4(st, "<tool_call>\n<function=ExecuteSql>\n<parameter=sql>\nSELECT * FROM t WHERE mgmt_branch_cd = 'B")
    assert st.target() is not None



SQL = "SELECT * FROM t\nWHERE mgmt_branch_cd = 'B501' AND mgmt_branch_cd = 'B9'"
DECOY = "WHERE mgmt_branch_cd = 'B7' "  # in the reasoning: never a value position
ARGS = json.dumps({"sql": SQL}, ensure_ascii=False)

# Each as the model writes it after the generation prompt, from the model's chat template or encoder.
CALLS = {
    "seed_oss": f"{DECOY}</seed:think>\n<seed:tool_call>\n<function=ExecuteSql>\n<parameter=sql>{SQL}</parameter>\n"
                "</function>\n</seed:tool_call>",
    "glm": f"{DECOY}</think><tool_call>ExecuteSql<arg_key>sql</arg_key><arg_value>{SQL}</arg_value></tool_call>",
    "glm/newlines": f"{DECOY}</think>\n<tool_call>ExecuteSql\n<arg_key>limit</arg_key>\n<arg_value>5</arg_value>\n"
                    f"<arg_key>sql</arg_key>\n<arg_value>{SQL}</arg_value>\n</tool_call>",
    "longcat": f"\n{DECOY}\n</longcat_think>\n<longcat_tool_call>ExecuteSql\n<longcat_arg_key>sql</longcat_arg_key>\n"
               f"<longcat_arg_value>{SQL}</longcat_arg_value>\n</longcat_tool_call>",
    "hy3": f"{DECOY}</think:opensource><tool_calls:opensource>\n<tool_call:opensource>ExecuteSql<tool_sep:opensource>\n"
           f"<arg_key:opensource>sql</arg_key:opensource>\n<arg_value:opensource>{SQL}</arg_value:opensource>\n"
           "</tool_call:opensource>\n</tool_calls:opensource>",
    "deepseek_dsml": f'{DECOY}</think>\n\n<｜DSML｜tool_calls>\n<｜DSML｜invoke name="ExecuteSql">\n'
                     f'<｜DSML｜parameter name="sql" string="true">{SQL}</｜DSML｜parameter>\n</｜DSML｜invoke>\n'
                     "</｜DSML｜tool_calls>",
    "minimax": f'{DECOY}</think>\n\n<minimax:tool_call>\n<invoke name="ExecuteSql">\n<parameter name="sql">{SQL}'
               "</parameter>\n</invoke>\n</minimax:tool_call>",
    "ernie": f'{DECOY}</ernie:think><ernie:tool_call>\n<invoke name="ExecuteSql"><parameter name="sql">{SQL}</parameter>'
             "</invoke>\n</ernie:tool_call>",
    "deepseek_v3": f"{DECOY}</think><｜tool▁calls▁begin｜><｜tool▁call▁begin｜>ExecuteSql<｜tool▁sep｜>{ARGS}"
                   "<｜tool▁call▁end｜><｜tool▁calls▁end｜>",
    "deepseek_v3/fenced": f"{DECOY}</think><｜tool▁calls▁begin｜><｜tool▁call▁begin｜>function<｜tool▁sep｜>ExecuteSql\n"
                          f"```json\n{ARGS}\n```<｜tool▁call▁end｜><｜tool▁calls▁end｜>",
    "kimi_k2": f"{DECOY}</think><|tool_calls_section_begin|><|tool_call_begin|>functions.ExecuteSql:0"
               f"<|tool_call_argument_begin|>{ARGS}<|tool_call_end|><|tool_calls_section_end|>",
    "kimi_k3": f"{DECOY}<|close|>think<|sep|><|open|>response<|sep|><|close|>response<|sep|><|open|>tools<|sep|>"
               f'<|open|>call tool="ExecuteSql" index="1"<|sep|><|open|>argument key="sql" type="string"<|sep|>{SQL}'
               "<|close|>argument<|sep|><|close|>call<|sep|><|close|>tools<|sep|>",
    "gemma4": f'<|channel>thought\n{DECOY}<channel|><|tool_call>call:ExecuteSql{{sql:<|"|>{SQL}<|"|>}}<tool_call|>',
    "mistral": f"[THINK]{DECOY}[/THINK][TOOL_CALLS]ExecuteSql[ARGS]{ARGS}",
    "mistral/list": f'[TOOL_CALLS][{{"name": "ExecuteSql", "arguments": {ARGS}}}]',
    "solar_open": f"<|think|>{DECOY}<|end|><|begin|>assistant<|tool_calls|><|tool_call:begin|>c1<|tool_call:name|>"
                  f"ExecuteSql<|tool_call:args|>{ARGS}<|tool_call:end|><|calls|>",
    "solar_open2": f"{DECOY}<|think:end|><|tool_call:start|>ExecuteSql\n<|tool_arg:start|>sql<|tool_arg:value|>{SQL}"
                   "<|tool_arg:end|>\n<|tool_call:end|>",
    "pythonic": f"[ListTables(), ExecuteSql(limit=5, sql={json.dumps(SQL, ensure_ascii=False)})]",
    "llama3_json": '{"name": "ExecuteSql", "parameters": ' + ARGS + "}",
}


def _format_of(case: str) -> str:
    return case.split("/")[0]


@pytest.mark.parametrize("case", sorted(CALLS))
def test_each_format_finds_the_sql_argument_after_the_reasoning(case):
    """quvi always sends `reasoning: true`: a call that skips the reasoning, or a model that never reasons, is found
    too."""
    events = []
    st = make_state(fmt=_format_of(case), events=events)
    replay(st, CALLS[case] + " mgmt_branch_cd = '")
    assert [e["event"] for e in events] == ["in_set", "leave"]
    assert st.target() is None  # the argument has ended


@pytest.mark.parametrize("case", sorted(CALLS))
@pytest.mark.parametrize("tool", ["ListTables", "ExecuteSqlPlan"])
def test_each_format_ignores_another_tool(case, tool):
    events = []
    st = make_state(fmt=_format_of(case), events=events)
    replay(st, CALLS[case].replace("ExecuteSql(", "ListTables(").replace("ExecuteSql", tool))
    assert events == []

@pytest.mark.parametrize("sql,expected", [
    ("WHERE a.col = ", "col"),
    ('WHERE "Col X" <> ', "Col X"),
    ("WHERE [dbo].[t].[col] != ", "col"),
    ("WHERE col NOT IN (", "col"),
    ("WHERE UPPER(col) = ", None),
    ("WHERE col >= ", None),
    ("WHERE col <= ", None),
    ("-- col = \n", None),
    ("/* col = */", None),
    ("WHERE x > 'col = ", None),
])
def test_scanner_value_positions(sql, expected):
    s = SqlScanner()
    found = None
    for ch in sql:
        r = s.feed(ch)
        if r is not None:
            found = r
    assert found == expected


def test_payload_epsilon_range():
    masked = payload_mod.parse({"epsilon": 0, "columns": {"C": {"type": "string", "values": ["x"]}}})
    assert masked.column("C").epsilon == 0.0  # hard mask
    for bad in (-0.1, 1.5):
        with pytest.raises(ValueError):
            payload_mod.parse({"epsilon": bad})
    with pytest.raises(ValueError):
        payload_mod.parse({"format": "nope"})


def test_masses_are_the_maximum_over_the_literal():
    """incident: 2026-11-20, the event carried the closing quote's step only (~0), losing the departure."""
    events = []
    st = make_state(events=events)
    replay(st, QWEN_PREFIX + "SELECT * FROM t WHERE mgmt_branch_cd = '")
    st.note_mass(0.1, 0.9)
    st.note_mass(0.6, None)  # already off the set: only the question trie follows
    st.note_mass(0.0, None)  # the closing quote's step
    replay(st, "B501' ")
    assert events[-1]["mass_out"] == 0.6 and events[-1]["mass_off_set"] == 0.9
