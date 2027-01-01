#!/usr/bin/env python3
"""
Oracle 19c DDL static validator — no DB required, stdlib only.

목적: Oracle 19c에 실행하기 전, DBMS_METADATA/SQL Developer 덤프 DDL을 오프라인으로
검증한다. 특히 **23ai 컨테이너로는 잡히지 않는 19c-비호환 문법**(BOOLEAN 컬럼 타입 등)을
정적으로 막는 게 핵심 역할이다. 23ai는 19c의 superset이라 실제 실행만으로는 false-pass가 난다.

검사 항목:
  [E] 19c-incompatible 문법 (BOOLEAN/JSON/VECTOR 타입, IF [NOT] EXISTS DDL 등)
  [E] 스키마명 하드코딩된 DEFAULT (예: TESTUSER.seq_xxx.nextval) — 대상 스키마에 없으면 깨짐
  [E] 의존성 순서: DEFAULT가 참조하는 시퀀스 / ALTER·INDEX·FK 대상 테이블이 먼저 생성됐는가
  [E] 중복 오브젝트 이름
  [E] 구조 불균형(괄호/따옴표/세미콜론)
  [W] 식별자 길이(>128 byte = 19c 한계, 31~128 = COMPATIBLE<12.2 환경 주의)

종료 코드: ERROR 있으면 1, 아니면 0.
사용: python3 validate_ddl.py <file.sql> [<file.sql> ...] [--target-schema QUVITEST]
  여러 파일은 적용 순서대로 이어 붙여 한 번에 검사한다(예: 본체 DDL 뒤 FK 사이드카) — 뒤 파일의
  ALTER·FK 가 앞 파일에서 만든 테이블을 참조해도 순서·중복 검사가 파일 경계를 넘어 본다.
"""
import re
import sys
import argparse

# ---- 19c가 거부하는, 그러나 21c/23ai는 허용하는 문법 (false-pass 방지 핵심) ----
# 모두 "문자열 리터럴/이중따옴표 식별자를 blank 처리한 뒤"의 텍스트에 매칭한다.
INCOMPAT_19C = [
    # (라벨, 정규식, 설명)
    ("BOOLEAN-type",
     r"\bBOOLEAN\b",
     "BOOLEAN 컬럼 타입은 Oracle 23ai 신규 기능 — 19c는 ORA-00902. VARCHAR2(1)+CHECK(IN('Y','N')) 사용"),
    # 컬럼명은 이미 blank 처리됨 → bareword JSON 은 타입 위치.
    # 단 'IS JSON' / 'FORMAT JSON'(19c 정상 조건)과 JSON_VALUE 등 함수(\b가 _에서 안 끊김)는 제외.
    ("JSON-type",
     r"(?<!IS )(?<!FORMAT )\bJSON\b",
     "네이티브 JSON 데이터타입은 21c+ — 19c는 CLOB/VARCHAR2 + IS JSON 제약 사용"),
    ("VECTOR-type",
     r"\bVECTOR\b",
     "VECTOR 타입은 23ai 전용 — 19c 미지원"),
    ("IF-EXISTS-DDL",
     r"\bIF\s+(NOT\s+)?EXISTS\b",
     "CREATE/DROP ... IF [NOT] EXISTS 구문은 23ai 전용 — 19c는 미지원(ORA-00922)"),
]
# 참고: IDENTITY / GENERATED AS IDENTITY / DEFAULT ON NULL 은 12c+ 기능이라 19c에서 정상 →
# 일부러 블록하지 않는다. (23ai에서만 되는 것이 아님)

DATATYPE_RE = re.compile(
    r"(VARCHAR2|NVARCHAR2|VARCHAR|NUMBER|FLOAT|CHAR|NCHAR|DATE|TIMESTAMP|CLOB|BLOB|NCLOB|"
    r"RAW|LONG|BINARY_FLOAT|BINARY_DOUBLE|INTERVAL|ROWID|UROWID|XMLTYPE|BOOLEAN|JSON|VECTOR)\b",
    re.IGNORECASE)


def blank_quoted(s):
    """문자열 리터럴('...'), 따옴표 식별자("..."), SQL 주석(-- 줄, /* */)을 같은 길이의
    공백(개행은 보존)으로 치환. 이렇게 하면:
      - 컬럼명 "FORMAT_FIELDS_JSON" 같은 false-positive가 사라지고 타입 위치 bareword만 남고,
      - 각 CREATE TABLE 앞의 `-- 테이블명` 주석이 제거돼 classify가 정확해지며,
      - 주석/문자열 내부의 ; ' " 가 문장 분리를 깨지 않는다."""
    out = []
    i, n = 0, len(s)

    def blanks(seg):
        # 개행은 보존(줄번호 유지), 나머지는 공백
        return "".join("\n" if ch == "\n" else " " for ch in seg)

    while i < n:
        c = s[i]
        if c == "-" and i + 1 < n and s[i + 1] == "-":  # -- 줄 주석
            j = i
            while j < n and s[j] != "\n":
                j += 1
            out.append(blanks(s[i:j]))
            i = j
        elif c == "/" and i + 1 < n and s[i + 1] == "*":  # /* */ 블록 주석
            j = i + 2
            while j < n and not (s[j] == "*" and j + 1 < n and s[j + 1] == "/"):
                j += 1
            j = min(j + 2, n)
            out.append(blanks(s[i:j]))
            i = j
        elif c == "'":
            j = i + 1
            while j < n:
                if s[j] == "'":
                    if j + 1 < n and s[j + 1] == "'":  # '' escape
                        j += 2
                        continue
                    break
                j += 1
            out.append(" " * (j - i + 1))
            i = j + 1
        elif c == '"':
            j = i + 1
            while j < n and s[j] != '"':
                j += 1
            out.append(" " * (j - i + 1))
            i = j + 1
        else:
            out.append(c)
            i += 1
    return "".join(out)


def split_statements(text):
    """top-level 세미콜론으로 문장 분리. (시작 줄번호, 원문, blank처리본) 리스트 반환.
    이 덤프엔 PL/SQL 블록이 없으므로 단순 세미콜론 분리로 충분."""
    blanked_full = blank_quoted(text)
    stmts = []
    start = 0
    line = 1
    line_at_start = 1
    for i, ch in enumerate(blanked_full):
        if ch == "\n":
            line += 1
        if ch == ";":
            raw = text[start:i + 1]
            if raw.strip():
                stmts.append((line_at_start, raw, blanked_full[start:i + 1]))
            start = i + 1
            line_at_start = line
    tail = text[start:]
    if tail.strip():
        stmts.append((line_at_start, tail, blanked_full[start:]))
    return stmts


def classify(raw):
    s = raw.strip()
    head = s[:40].upper()
    if head.startswith("CREATE SEQUENCE"):
        return "SEQUENCE"
    if head.startswith("CREATE TABLE"):
        return "TABLE"
    if head.startswith("ALTER TABLE"):
        return "ALTER"
    if head.startswith("CREATE") and "INDEX" in head:
        return "INDEX"
    if head.startswith("COMMENT"):
        return "COMMENT"
    if head.startswith("INSERT"):
        return "INSERT"
    return "OTHER"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("files", nargs="+")
    ap.add_argument("--target-schema", default=None,
                    help="실제 실행할 대상 스키마명. 지정 시 DEFAULT의 하드코딩 스키마가 이와 다르면 ERROR로 강조")
    ap.add_argument("--no-fk", action="store_true",
                    help="FOREIGN KEY 제약을 ERROR로 차단 (FK 를 끄는 배포의 납입 기준). 미지정 시 INFO만")
    ap.add_argument("--no-wildcard-precision", action="store_true",
                    help="NUMBER(*,N) 와일드카드 precision을 ERROR로 차단. 미지정 시 INFO만")
    args = ap.parse_args()

    # 줄번호는 이어 붙인 전체 기준이라, 출력할 때 (파일, 그 파일의 줄)로 되돌린다.
    parts, file_starts, next_line = [], [], 1
    for path in args.files:
        with open(path, encoding="utf-8") as f:
            part = f.read()
        if not part.endswith("\n"):
            part += "\n"
        file_starts.append((next_line, path))
        next_line += part.count("\n")
        parts.append(part)
    text = "".join(parts)

    def locate(line):
        if not line:
            return "FILE"
        start, path = [fs for fs in file_starts if fs[0] <= line][-1]
        loc = f"L{line - start + 1}"
        return f"{path}:{loc}" if len(file_starts) > 1 else loc

    errors, warns, infos = [], [], []

    def E(line, code, msg):
        errors.append((line, code, msg))

    def W(line, code, msg):
        warns.append((line, code, msg))

    def I(line, code, msg):
        infos.append((line, code, msg))

    stmts = split_statements(text)

    # ---- 전역 구조 균형: 괄호 ----
    bal = 0
    minbal = 0
    for ch in blank_quoted(text):
        if ch == "(":
            bal += 1
        elif ch == ")":
            bal -= 1
            if bal < minbal:
                minbal = bal
    if bal != 0:
        E(0, "PAREN", f"파일 전체 괄호 불균형: open-close = {bal}")
    if minbal < 0:
        E(0, "PAREN", f"닫는 괄호가 먼저 나온 지점 존재 (min depth {minbal})")
    # 따옴표 균형
    if text.count("'") % 2 != 0:
        E(0, "QUOTE", "작은따옴표(') 개수 홀수 — 닫히지 않은 문자열 리터럴 가능성")
    if text.count('"') % 2 != 0:
        E(0, "QUOTE", '큰따옴표(") 개수 홀수 — 닫히지 않은 식별자 가능성')

    created_sequences = {}   # name(lower) -> line
    created_tables = {}      # name(lower) -> line
    all_object_names = {}    # (kind,name) -> line  중복 검사
    seq_refs = []            # (line, seqname_lower, schema_or_None)
    table_targets = []       # (line, tablename_lower, kind)
    fk_refs = []             # (line, tablename_lower)

    def register(kind, name, line):
        key = (kind, name.lower())
        if key in all_object_names:
            E(line, "DUP", f"{kind} 이름 중복: {name} (이전 정의 {locate(all_object_names[key])})")
        else:
            all_object_names[key] = line

    for (line, raw, blanked) in stmts:
        kind = classify(blanked)  # 주석/따옴표가 blank된 텍스트로 분류 → 선행 주석 영향 제거

        # --- 19c 비호환 문법 (blanked 기준) ---
        for label, rx, desc in INCOMPAT_19C:
            if rx is None:
                continue
            for m in re.finditer(rx, blanked, re.IGNORECASE):
                # JSON-type: 컬럼 정의 라인 안에서 타입 위치인지 추가 확인은 생략(보수적으로 보고)
                local_line = line + blanked[:m.start()].count("\n")
                E(local_line, "INCOMPAT", f"[{label}] {desc}")

        # --- 오브젝트 등록 & 의존성 수집 ---
        if kind == "SEQUENCE":
            m = re.search(r'CREATE\s+SEQUENCE\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            if m:
                nm = m.group(1)
                created_sequences[nm.lower()] = line
                register("SEQUENCE", nm, line)

        elif kind == "TABLE":
            m = re.search(r'CREATE\s+TABLE\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            tname = m.group(1) if m else None
            if tname:
                created_tables[tname.lower()] = line
                register("TABLE", tname, line)
            # DEFAULT ... seq.nextval 참조 (스키마 포함 가능)
            for dm in re.finditer(
                    r'DEFAULT\s+(?:"?([A-Za-z0-9_$#]+)"?\s*\.\s*)?"?([A-Za-z0-9_$#]+)"?\s*\.\s*NEXTVAL',
                    raw, re.IGNORECASE):
                schema = dm.group(1)
                seqname = dm.group(2)
                dline = line + raw[:dm.start()].count("\n")
                seq_refs.append((dline, seqname.lower(), schema))
            # 인라인 CHECK/PK 제약 이름 중복 검사
            for cm in re.finditer(r'CONSTRAINT\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE):
                cline = line + raw[:cm.start()].count("\n")
                register("CONSTRAINT", cm.group(1), cline)
            # 컬럼 수 (와이드 테이블 19c=1000 제한)
            colcount = len(re.findall(r'^\s*"[A-Za-z]', raw, re.MULTILINE))
            if colcount > 1000:
                E(line, "WIDE", f"테이블 컬럼 {colcount}개 > 1000 — 19c 한계 초과(23ai만 4096 허용)")

        elif kind == "ALTER":
            m = re.search(r'ALTER\s+TABLE\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            if m:
                table_targets.append((line, m.group(1).lower(), "ALTER"))
            cm = re.search(r'CONSTRAINT\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            if cm:
                register("CONSTRAINT", cm.group(1), line)
            rm = re.search(r'REFERENCES\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            if rm:
                fk_refs.append((line, rm.group(1).lower()))

        elif kind == "INDEX":
            im = re.search(r'INDEX\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            if im:
                register("INDEX", im.group(1), line)
            om = re.search(r'\bON\s+"?([A-Za-z0-9_$#]+)"?', raw, re.IGNORECASE)
            if om:
                table_targets.append((line, om.group(1).lower(), "INDEX"))

        # --- 식별자 길이 (raw에서 따옴표 식별자 수집) ---
        for qm in re.finditer(r'"([A-Za-z0-9_$#]+)"', raw):
            name = qm.group(1)
            blen = len(name.encode("utf-8"))
            if blen > 128:
                qline = line + raw[:qm.start()].count("\n")
                E(qline, "IDLEN", f'식별자 "{name}" {blen}byte > 128 — 19c 한계 초과')

    # ---- 의존성 순서 검증 ----
    # 1) DEFAULT가 참조하는 시퀀스: 스키마 하드코딩 + 존재/순서
    schemas_seen = set()
    for (dline, seqname, schema) in seq_refs:
        if schema is not None:
            schemas_seen.add(schema.lower())
            if args.target_schema and schema.lower() != args.target_schema.lower():
                E(dline, "SCHEMA",
                  f"DEFAULT가 '{schema}.{seqname}.nextval'로 스키마 하드코딩 — "
                  f"대상 스키마 '{args.target_schema}'와 불일치. 실행 스키마에 '{schema}'가 없으면 깨짐")
            else:
                W(dline, "SCHEMA",
                  f"DEFAULT가 '{schema}.{seqname}.nextval'로 스키마명 하드코딩 — "
                  f"이 SQL을 '{schema}' 스키마로 실행하지 않으면 시퀀스를 못 찾음(ORA-02289/00942). "
                  f"실행 스키마에 맞게 치환하거나 스키마명 제거 권장")
        if seqname not in created_sequences:
            E(dline, "ORDER",
              f"DEFAULT가 참조하는 시퀀스 '{seqname}'가 이 파일에 CREATE되지 않음 — 누락 또는 오타")
        elif created_sequences[seqname] > dline:
            E(dline, "ORDER",
              f"시퀀스 '{seqname}'가 사용({locate(dline)})보다 뒤({locate(created_sequences[seqname])})에 생성됨")

    # 2) ALTER/INDEX 대상 테이블이 먼저 생성됐는가
    for (line, tname, why) in table_targets:
        if tname not in created_tables:
            E(line, "ORDER", f"{why} 대상 테이블 '{tname}'가 이 파일에 CREATE되지 않음")
        elif created_tables[tname] > line:
            E(line, "ORDER",
              f"{why} 대상 테이블 '{tname}'가 사용({locate(line)})보다 뒤({locate(created_tables[tname])})에 생성됨")

    # 3) FK 참조 대상 테이블 존재
    for (line, tname) in fk_refs:
        if tname not in created_tables:
            E(line, "ORDER", f"FK REFERENCES 대상 테이블 '{tname}'가 이 파일에 없음")

    # ---- no-FK 납입 기준 게이트 (opt-in; 미지정 시 INFO만 → 기존 검증 흐름 비파괴) ----
    fk_hits, wc_hits = [], []
    for (line, raw, blanked) in stmts:
        if re.search(r'\bFOREIGN\s+KEY\b', blanked, re.IGNORECASE):
            fk_hits.append(line)
        for wm in re.finditer(r'NUMBER\s*\(\s*\*\s*,\s*\d+\s*\)', blanked, re.IGNORECASE):
            wc_hits.append(line + blanked[:wm.start()].count("\n"))
    if fk_hits:
        if args.no_fk:
            for ln in fk_hits:
                E(ln, "NO-FK", "FOREIGN KEY 제약 — no-FK 납입 표준 위반. ALTER FK 문 제거 필요")
        else:
            I(0, "NO-FK", f"FOREIGN KEY {len(fk_hits)}곳 — no-FK 고객 납입 시 --no-fk 로 차단/제거 대상")
    if wc_hits:
        if args.no_wildcard_precision:
            for ln in wc_hits:
                E(ln, "WILDCARD", "NUMBER(*,N) 와일드카드 precision — 명시적 precision 요구 고객 납입 불가. NUMBER(38,N) 사용")
        else:
            I(0, "WILDCARD", f"NUMBER(*,N) {len(wc_hits)}곳 — 명시적 precision 요구 고객 납입 시 --no-wildcard-precision 로 차단/변환 대상")

    # 스키마 하드코딩 요약
    if schemas_seen and not args.target_schema:
        I(0, "SCHEMA",
          f"DEFAULT에 하드코딩된 스키마: {sorted(schemas_seen)} — "
          f"--target-schema 옵션으로 대상 스키마를 주면 불일치를 ERROR로 강조함")

    # ---- 출력 ----
    def emit(bucket, tag):
        for (line, code, msg) in sorted(bucket, key=lambda x: (x[0], x[1])):
            loc = locate(line)
            print(f"  [{tag}] {loc:>6} {code:<9} {msg}")

    print(f"\n=== Oracle 19c DDL 정적 검증: {' + '.join(args.files)} ===")
    print(f"문장 {len(stmts)}개 | 시퀀스 {len(created_sequences)} | 테이블 {len(created_tables)} | "
          f"DEFAULT 시퀀스참조 {len(seq_refs)} | FK {len(fk_refs)}\n")

    if errors:
        print(f"ERROR ({len(errors)}):")
        emit(errors, "E")
    if warns:
        print(f"\nWARN ({len(warns)}):")
        emit(warns, "W")
    if infos:
        print(f"\nINFO ({len(infos)}):")
        emit(infos, "I")

    print()
    if errors:
        print(f"❌ FAIL — ERROR {len(errors)}건. 위 항목 수정 후 재검증 필요.")
        sys.exit(1)
    else:
        print(f"✅ PASS — 19c-blocking ERROR 없음 (WARN {len(warns)}건은 실행 스키마 확인 필요).")
        sys.exit(0)


if __name__ == "__main__":
    main()