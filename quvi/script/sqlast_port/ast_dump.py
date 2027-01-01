#!/usr/bin/env python3
"""상류 sqlglot 을 살아있는 오라클로 세우는 절반 — `SqlGlotDiffIntegrationTest` 의 파이썬 짝.

    echo '{"sql":"SELECT 1","dialect":"postgres"}' | script/.venv/bin/python script/sqlast_port/ast_dump.py

stdin 으로 JSON 한 줄 = 질의 하나, stdout 으로 JSON 한 줄 = 답 하나. **입력 순서대로 답한다.**
프로세스를 하나 띄워 코퍼스 전체를 흘려보내는 구조라 질의당 프로세스 기동 비용이 없다.

    {"sql": "...", "dialect": "postgres"}   →   {"dump": "(Select …)", "scope": "[Select …]"}
                                            →   {"error": "ParseError"}

기동 직후 handshake 한 줄을 먼저 낸다(`{"sqlglot": "26.33.0"}`). **자바 쪽이 이 값을 검증한다** —
핀이 어긋난 sqlglot 이 깔리면 트리 차이가 아니라 상류 버전 차이를 우리 회귀로 읽게 된다.
핀은 `script/requirements.txt` 가 든다.

**`AstDump.java` 와 한 글자도 달라지면 안 된다.** 형식을 고치면 둘을 같이 고친다.

정규화 규칙은 `AstDump` 클래스doc 에 있는 셋(키 이름순 · 빈 값 생략 · 불리언 소문자)에
아래 하나가 더해진다:

**상류에만 있는 인자는 인쇄하지 않는다.** 트리의 차이가 아니라 상류의 내부 정규화라서다 —
이걸 지우지 않으면 diff 가 전부 거짓 불일치로 나온다. 무엇을 왜 빼는지는 `_UPSTREAM_ONLY` 에.
"""

import json
import sys

import sqlglot
from sqlglot import exp
from sqlglot.optimizer.scope import build_scope

# 상류 내부 정규화의 흔적. 이식본이 만들 이유가 없고, 만들면 오히려 상류를 흉내 낸 것이다.
_UPSTREAM_ONLY = {
    # Count 에 붙는다 — 결과 타입 폭 힌트. 파싱된 SQL 에 그런 정보는 없다.
    "big_int",
    # DataType 에 붙는다 — 중첩 타입 여부. 우리는 타입 이름만 든다.
    "nested",
    # DPipe 에 붙는다 — null 전파 방식 힌트.
    "safe",
    # Window 에 붙는다 — 항상 'OVER' 인 상수.
    "over",
    # Ordered 에 붙는다 — 방언 기본 null 순서를 상류가 채워 넣은 것. 원문에 없던 값이고,
    # 상류 스스로도 문맥에 따라 다르게 채운다(ORDER BY DESC 는 True, 윈도우 안에서는 False).
    "nulls_first",
    # Div 에 붙는다 — 정수 나눗셈 여부를 방언별로 재생성하기 위한 힌트.
    "typed",
    # Concat 에 붙는다 — null 인자 처리 방식 힌트.
    "coalesce",
}


def _write(value, out):
    if isinstance(value, exp.Expression):
        out.append("(")
        out.append(type(value).__name__)
        for key in sorted(value.args):
            if key in _UPSTREAM_ONLY:
                continue
            arg = value.args[key]
            if arg is None or (isinstance(arg, list) and not arg):
                continue
            out.append(" ")
            out.append(key)
            out.append("=")
            _write(arg, out)
        out.append(")")
    elif isinstance(value, list):
        out.append("[")
        for index, item in enumerate(value):
            if index:
                out.append(" ")
            _write(item, out)
        out.append("]")
    elif isinstance(value, bool):
        out.append("true" if value else "false")
    else:
        # DataType.this 는 Type enum 이라 값 문자열을 쓴다. 그 밖은 str() 이 곧 원문.
        text = value.value if isinstance(value, exp.DataType.Type) else str(value)
        out.append('"')
        out.append(
            text.replace("\\", "\\\\").replace('"', '\\"')
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t")
        )
        out.append('"')


def dump(node) -> str:
    out = []
    _write(node, out)
    return "".join(out)


def scope_dump(tree) -> str:
    """scope 트리의 정규 문자열. **`ScopeDump.java` 와 한 글자도 달라지면 안 된다.**

    컬럼은 싣지 않는다 — 이유는 그쪽 클래스doc 에 있다(상류는 IN 서브쿼리의 컬럼을 바깥
    scope 에도 실어 주고 이식본은 그러지 않는다. 의도한 편차라 오라클에서 뺀다).
    """
    root = build_scope(tree)
    if root is None:
        return ""
    parts = []
    for scope in root.traverse():
        srcs = []
        for name in sorted(scope.sources):
            source = scope.sources[name]
            srcs.append(f"{name}=" + (f"Table:{source.name}" if isinstance(source, exp.Table)
                                      else f"Scope:{type(source.expression).__name__}"))
        tbls = ",".join(t.name for t in scope.tables)
        parts.append(f"[{type(scope.expression).__name__} src({','.join(srcs)}) tbl({tbls})]")
    return " ".join(parts)


def _answer(request: dict) -> dict:
    try:
        tree = sqlglot.parse_one(request["sql"], dialect=request.get("dialect"))
    except Exception as e:
        # 상류가 못 읽는 것은 오라클이 없다는 뜻이지 이식본의 실패가 아니다.
        return {"error": type(e).__name__}
    answer = {"dump": dump(tree)}
    try:
        # scope 해소가 안 되는 입력(DML·DDL·식 하나)은 오라클이 "빈 문자열" 이 아니라 **없음**
        # 이다. 키를 두지 않아 대조에서 빠진다.
        scopes = scope_dump(tree)
        if scopes:
            answer["scope"] = scopes
    except Exception:
        pass
    return answer


def main() -> int:
    print(json.dumps({"sqlglot": sqlglot.__version__}), flush=True)
    for line in sys.stdin:
        if not line.strip():
            continue
        print(json.dumps(_answer(json.loads(line)), ensure_ascii=False), flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
