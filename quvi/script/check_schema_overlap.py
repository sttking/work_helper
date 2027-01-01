#!/usr/bin/env python3
"""quring-agent 의 새 changeset 이 배포 하나에서 더하기만 하는지 본다 (data_layer DL-I22). quvi-data 는 멈춰야 하는 version 을 적었는지 본다.

    python3 script/check_schema_overlap.py                 changeset 을 본다
    python3 script/check_schema_overlap.py --enums <base>  base 커밋보다 늘어난 저장 enum 값을 옛 버전이 읽어도 되는지 본다 (DL-I23)
    python3 script/check_schema_overlap.py --stops         옛 버전과 함께 돌 수 없는 quvi-data 의 version 이 quvi-data/schema-stops.txt 에 다 적혔는지 본다 (DL-I28)

배포하는 동안과 되돌린 뒤에는 옛 버전이 새 스키마 위에서 돈다. 옛 버전이 쓰는 것을 없애거나 좁히는 change 를 짚는다.
같은 version directory 에서 만든 table 은 옛 버전이 모르므로 보지 않는다. `<rollback>` 안도 보지 않는다.

옛것을 아무도 쓰지 않게 된 뒤의 배포라면 그 changeSet 안에 근거를 적어 지나간다:

    <!-- schema-overlap: <언제부터 어느 버전도 쓰지 않는지, 또는 옛 버전이 왜 괜찮은지> -->

`SCHEMA_OVERLAP_MODE` = enforce(기본) · warn(알리고 통과) · off. CI 는 저장소 변수 QUVI_SCHEMA_OVERLAP_MODE 로 정한다.

옛 버전은 모르는 enum 값을 `UNREAD` 로 읽는다(StoredEnumType). 새 값을 더하거나 `@ReadFirst` 를 떼는 PR 은 둘 가운데 하나를 고른다:

    // schema-overlap: <옛 버전이 이 값을 UNREAD 로 다뤄도 왜 괜찮은지, 또는 이 값을 읽는 버전이 언제부터 운영에서 도는지>
    NEW_VALUE,

    @ReadFirst      이 배포는 읽기만 한다 — 저장하면 서버가 거절한다. 읽는 버전이 배포된 다음 PR 에서 떼고 위의 근거를 적는다
    NEW_VALUE,

글자열이나 JSON 으로 저장하는 enum 에는 `@StoredEnum` 을, 코드가 드는 글자열 칸에는 `@StoredCodes` 를 붙이면 같은 규칙을 받는다. 이름이 코드의
것인 칸(kind·status·type·visibility …)에 `@StoredCodes` 가 없으면 실패한다. 그 칸의 새 값의 근거는 annotation 바로 위에 적는다.

⚠️ `<update>` 가 옛 버전이 읽는 값의 뜻을 바꾸는 것은 보지 못한다. 옛 이미지를 띄워 보는 쪽은 `schema_overlap_boot.sh` 다.
"""
from __future__ import annotations

import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA = "quvi-agent/src/main/java"
CHANGELOG = ROOT / "quvi-agent/src/main/resources/db/changelog"

# 이 규칙보다 먼저 배포된 것 — 고칠 수 없다(DL-I15). 새 directory 를 여기 더하지 않는다.
BEFORE_THE_RULE = {"v1.0.0", "v1.0.1", "v1.0.2", "v1.0.3", "v1.0.4", "v1.0.5", "v1.0.6", "v1.0.7", "v1.0.8",
                   "v1.1.0", "v1.1.1", "v1.1.2", "v1.1.3", "v1.1.4", "v1.1.5", "v1.1.6", "v1.1.7", "v1.1.8", "v1.1.10"}

BREAKS = {
    "dropTable": "옛 버전이 쓰는 table 이 없어진다",
    "dropColumn": "옛 버전이 쓰는 column 이 없어진다",
    "dropView": "옛 버전이 쓰는 view 가 없어진다",
    "dropSequence": "옛 버전이 쓰는 sequence 가 없어진다",
    "dropPrimaryKey": "옛 버전이 기대는 유일함이 없어진다",
    "dropUniqueConstraint": "옛 버전이 기대는 유일함이 없어진다",
    "dropDefaultValue": "값을 적지 않는 옛 버전의 INSERT 가 실패할 수 있다",
    "renameTable": "옛 이름이 없어진다",
    "renameColumn": "옛 이름이 없어진다",
    "renameView": "옛 이름이 없어진다",
    "renameSequence": "옛 이름이 없어진다",
    "mergeColumns": "합친 column 이 없어진다",
    "modifyDataType": "옛 버전의 값이나 type 검증과 맞지 않을 수 있다",
    "addNotNullConstraint": "옛 버전이 비워 두는 INSERT 가 실패한다",
    "addPrimaryKey": "옛 버전의 INSERT 가 실패할 수 있다",
    "addUniqueConstraint": "옛 버전의 INSERT 가 실패할 수 있다",
    "addForeignKeyConstraint": "옛 버전의 INSERT·DELETE 가 실패할 수 있다",
    "addCheckConstraint": "옛 버전의 INSERT 가 실패할 수 있다",
    "sql": "무엇을 바꾸는지 이 검사가 읽지 못한다",
    "sqlFile": "무엇을 바꾸는지 이 검사가 읽지 못한다",
    "customChange": "무엇을 바꾸는지 이 검사가 읽지 못한다",
    "executeCommand": "무엇을 바꾸는지 이 검사가 읽지 못한다",
}
# quvi-data 가 멈춰야 하는 version 의 목록 — image 에 실려 배포가 읽는다. 이보다 앞선 version 은 적지 않는다.
DATA_CHANGELOG = ROOT / "quvi-data/src/main/resources/db/changelog"
STOPS = ROOT / "quvi-data/schema-stops.txt"
STOPS_SINCE = (3, 3, 0)
STOP_LINE = re.compile(r"^(v\d+\.\d+\.\d+|data-[a-z0-9-]+) (\S.*)$")
REASON = re.compile(r"^\s*schema-overlap:\s*(.*)$", re.S)
MIN_REASON = 15
TRUE = re.compile(r"^(true|1)$", re.I)


def local(tag: object) -> str:
    return tag.rsplit("}", 1)[-1] if isinstance(tag, str) else ""


def parse(path: Path) -> ET.Element:
    return ET.parse(path, ET.XMLParser(target=ET.TreeBuilder(insert_comments=True))).getroot()


def breaks_of(change: ET.Element) -> str | None:
    name = local(change.tag)
    if name == "createIndex" and TRUE.match(change.get("unique", "")):
        return "옛 버전의 INSERT 가 실패할 수 있다"
    if name == "addColumn":
        for column in change:
            if local(column.tag) != "column":
                continue
            has_default = any(k.startswith("defaultValue") for k in column.attrib) or TRUE.match(
                column.get("autoIncrement", ""))
            for c in column:
                if local(c.tag) != "constraints":
                    continue
                if c.get("nullable", "true").lower() == "false" and not has_default:
                    return f"기본값 없는 NOT NULL column {column.get('name')} — 이를 모르는 옛 버전의 INSERT 가 실패한다"
                if TRUE.match(c.get("unique", "")) or TRUE.match(c.get("primaryKey", "")):
                    return f"유일해야 하는 column {column.get('name')} — 옛 버전의 INSERT 가 실패할 수 있다"
        return None
    return BREAKS.get(name)


def violations(directory: Path) -> list[str]:
    files = [(f, parse(f)) for f in sorted(directory.glob("*.xml"))]
    created = {e.get("tableName", "").lower() for _, root in files for e in root.iter() if local(e.tag) == "createTable"}
    out = []
    for path, root in files:
        for changeset in (e for e in root.iter() if local(e.tag) == "changeSet"):
            reasons = [m.group(1).strip() for e in changeset.iter() if e.tag is ET.Comment
                       and (m := REASON.match(e.text or ""))]
            if any(len(r) >= MIN_REASON for r in reasons):
                continue
            for change in changeset:
                if local(change.tag) in ("preConditions", "rollback"):
                    continue
                table = change.get("tableName") or change.get("baseTableName") or change.get("oldTableName") or ""
                why = breaks_of(change)
                if why and table.lower() not in created:
                    out.append(f"{path.name} · {changeset.get('id')} · <{local(change.tag)}> {table}: {why}")
    return out


ENUMERATED = re.compile(r"@Enumerated\b[^;]*?\bprivate\s+([\w.]+)\s+\w+\s*[;=]", re.S)
COMMENTS = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)


ANNOTATED = re.compile(r"@ReadFirst\b")
STATED = re.compile(r"schema-overlap:\s*([^\n]*(?:\n\s*(?://|\*)(?!/)[^\n]*)*)")
STRING = re.compile(r'"(?:\\.|[^"\\\n])*"')


def blank(m: re.Match) -> str:
    return re.sub(r"[^\n]", " ", m.group(0))


def enum_constants(source: str, name: str) -> dict[str, str] | None:
    """상수 이름 → 그 상수 앞에 적힌 글(주석과 annotation). 자리를 지키려고 주석과 글자열은 빈칸으로 바꿔 읽는다."""
    code = COMMENTS.sub(blank, STRING.sub(blank, source))
    head = re.search(rf"\benum\s+{re.escape(name)}\b[^{{]*{{", code)
    if head is None:
        return None
    names, depth, word, start = {}, 0, "", head.end()
    for at in range(head.end(), len(code)):
        ch = code[at]
        if depth == 0 and ch in ",;}":
            if m := re.search(r"([A-Za-z_]\w*)\s*$", word):
                names[m.group(1)] = source[start:at]
            word, start = "", at + 1
            if ch != ",":
                break
        elif ch in "({":
            depth += 1
        elif ch in ")}":
            depth -= 1
        elif depth == 0:
            word += ch
    return names


def written(constants: dict[str, str]) -> set[str]:
    """이 버전이 저장할 수 있는 값 — UNREAD 와 @ReadFirst 가 붙은 것은 저장되지 않는다."""
    return {n for n, before in constants.items() if n != "UNREAD" and not ANNOTATED.search(COMMENTS.sub("", before))}


def stated(before: str) -> bool:
    return any(len(re.sub(r"[\s/*]+", " ", m.group(1)).strip()) >= MIN_REASON for m in STATED.finditer(before))


def stored_enums() -> tuple[set[tuple[Path, str]], set[str]]:
    """(enum 이 선언된 file, enum 이름) 들과, 선언을 찾지 못한 것들."""
    found, lost = set(), set()
    for entity in (ROOT / JAVA).rglob("*.java"):
        source = entity.read_text(encoding="utf-8")
        found.update((entity, name) for name in STORED_ENUM.findall(COMMENTS.sub(blank, source)))
        for type_name in set(ENUMERATED.findall(source)):
            outer, _, name = type_name.rpartition(".")
            wanted = (outer or name).split(".")[0]
            imported = re.search(rf"^import\s+([\w.]+\.{re.escape(wanted)});", source, re.M)
            places = [entity] if not outer else []
            if imported:
                # 안쪽 enum 을 import 하면 file 은 그 바깥 class 의 것이다
                path = imported.group(1).split(".")
                places += [ROOT / JAVA / ("/".join(path[:n]) + ".java") for n in range(len(path), 1, -1)]
            places += [entity.parent / f"{wanted}.java", *sorted(entity.parent.glob("*.java"))]
            home = next((f for f in places if f.is_file()
                         and enum_constants(f.read_text(encoding="utf-8"), name) is not None), None)
            if home is None:
                lost.add(f"{entity.name}: {type_name}")
            else:
                found.add((home, name))
    return found, lost


STORED_ENUM = re.compile(r"@StoredEnum\b[^;{]*?\benum\s+(\w+)")
TEXT_COLUMN = re.compile(r"((?:@\w+(?:\((?:[^()]|\([^()]*\))*\))?\s*)+)private\s+String\s+(\w+)\s*[;=]")
CODE_NAME = re.compile(r"(?:^|_)(?:kind|status|state|type|mode|scope|visibility|source|adapter|outcome|role)$")
# 코드 같은 이름이지만 코드가 아닌 칸 — 사람이나 밖의 서버가 정한 글이거나, 이미 text 의 열쇠다
NOT_CODES = {("quring_mcp_client_auth", "state"), ("quring_text_store", "entity_type"), ("QuviTextPiece", "entity_type"),
             ("quring_mcp_server", "oauth_scope")}


# 저장된 이름을 valueOf 로 읽으면 모르는 이름 하나에 함께 읽던 모두가 실패한다
STRICT_READ = re.compile(r"\b(?!(?:String|Integer|Long|Double|Float|Boolean|Character|BigDecimal|Duration|HttpStatus)\b)"
                         r"[A-Z]\w*\.valueOf\(\s*\w+\.get[A-Z]\w*\(\)")


def codes_of(source: str) -> dict[str, tuple[str, set[str] | None, str]]:
    """칸의 field → (column 이름, @StoredCodes 의 값들 또는 None, 그 field 위의 글)."""
    # 주석과 글자열 안의 괄호가 자리를 흩지 않게 빈칸으로 바꿔 찾고, 값은 본래의 글에서 읽는다
    code = COMMENTS.sub(blank, source)
    masked = STRING.sub(lambda m: '"' + " " * (len(m.group(0)) - 2) + '"', code)
    found = {}
    for m in TEXT_COLUMN.finditer(masked):
        column = re.search(r'@Column\([^)]*?\bname = "(\w+)"', code[m.start(1):m.end(1)])
        if column is None:
            continue
        head = masked.find("@StoredCodes(", m.start(1), m.end(1))
        values = None
        if head >= 0:
            opened, closed = masked.index("{", head), masked.index("}", head)
            values = set(re.findall(r'"([^"]*)"', code[opened:closed]))
        above = source[max(source.rfind(";", 0, m.start(1)), source.rfind("{", 0, m.start(1))) + 1:m.end(1)]
        found[m.group(2)] = (column.group(1), values, above)
    return found


def new_codes(base: str) -> tuple[int, list[tuple[str, str]]]:
    seen, found = 0, []
    for entity in sorted((ROOT / JAVA).rglob("*.java")):
        source = entity.read_text(encoding="utf-8")
        relative = entity.relative_to(ROOT).as_posix()
        found += [(relative, f"저장된 이름을 {m.group(0)}…) 로 읽는다 — StoredValues.read 로 읽는다")
                  for m in STRICT_READ.finditer(COMMENTS.sub(blank, source))]
        if "@Entity" not in source:
            continue
        table = re.search(r'@Table\([^)]*?\bname = "(\w+)"', source)
        now = codes_of(source)
        old = None
        for field, (column, values, above) in now.items():
            if values is None:
                if CODE_NAME.search(column) and not {(table and table.group(1), column), (entity.stem, column)} & NOT_CODES:
                    found.append((relative, f"{column} 은 코드의 이름인데 @StoredCodes 가 없다 — 적는 값과 모르는 값을 읽는 뜻을 적는다"))
                continue
            seen += 1
            if old is None:
                before = subprocess.run(["git", "show", f"{base}:{relative}"], cwd=ROOT, capture_output=True, text=True)
                old = codes_of(before.stdout) if before.returncode == 0 else {}
            known = old.get(field, (None, None, ""))[1]
            for value in sorted(values - known) if known else []:
                if not stated(above):
                    found.append((relative, f"{column} 에 '{value}' 가 늘었는데, 이를 모르는 옛 버전이 어떻게 되는지 적혀 있지 않다"))
    return seen, found


def new_enum_values(base: str, mode: str) -> int:
    subprocess.run(["git", "rev-parse", "--verify", "-q", f"{base}^{{commit}}"], cwd=ROOT, check=True, capture_output=True)
    enums, lost = stored_enums()
    found = [(e.split(":")[0], f"저장되는 enum 의 선언을 찾지 못해 보지 못했다: {e}") for e in sorted(lost)]
    for path, name in sorted(enums):
        relative = path.relative_to(ROOT).as_posix()
        before = subprocess.run(["git", "show", f"{base}:{relative}"], cwd=ROOT, capture_output=True, text=True)
        # file 이 새로 생겼거나 옮겨졌으면 견줄 것이 없다
        old = enum_constants(before.stdout, name) if before.returncode == 0 else None
        if old is None:
            continue
        new = enum_constants(path.read_text(encoding="utf-8"), name)
        for value in sorted(written(new) - written(old)):
            if not stated(new[value]):
                found.append((relative, f"저장되는 {name} 에 {value} 가 늘었는데, 이를 모르는 옛 버전이 어떻게 되는지 적혀 있지 않다"))
    codes, more = new_codes(base)
    found += more
    if not found:
        print(f"✓ 저장되는 enum {len(enums)}개·코드 칸 {codes}개 — 옛 버전을 따지지 않고 늘어난 값 0")
        return 0
    print(f"{'⚠' if mode == 'warn' else '✗'} 옛 버전이 읽지 못하는 저장 값 {len(found)}건 (data_layer DL-I23)")
    for file, line in found:
        print(f"::{'warning' if mode == 'warn' else 'error'} file={file}::{line}")
    print("그 상수나 @StoredCodes 위에 `// schema-overlap: <근거>` 를 적거나, 옛 버전이 UNREAD 로 읽어서는 안 되면 `@ReadFirst` 를 붙여 이번 배포는 읽기만 한다.")
    return 0 if mode == "warn" else 1


def read_stops(text: str) -> tuple[dict[str, str], list[str]]:
    """(멈춰야 하는 이름 → 까닭, 읽지 못한 줄들)."""
    stops, bad = {}, []
    for line in (raw.strip() for raw in text.splitlines()):
        if not line or line.startswith("#"):
            continue
        m = STOP_LINE.match(line)
        if m and len(m.group(2)) >= MIN_REASON and m.group(1) not in stops:
            stops[m.group(1)] = m.group(2)
        else:
            bad.append(line)
    return stops, bad


def stops_missing(changelog: Path, text: str) -> list[str]:
    stops, bad = read_stops(text)
    out = [f"읽지 못한 줄(`<version> <까닭 {MIN_REASON}자 이상>`, 한 번씩): {line}" for line in bad]
    versions = {d.name: d for d in changelog.iterdir() if d.is_dir() and re.fullmatch(r"v\d+\.\d+\.\d+", d.name)}
    for name, directory in sorted(versions.items()):
        if tuple(int(n) for n in name[1:].split(".")) >= STOPS_SINCE and name not in stops and (found := violations(directory)):
            out.append(f"{name} 은 옛 버전과 함께 돌 수 없는데 적히지 않았다 — {found[0]}" + (f" 외 {len(found) - 1}건" if found[1:] else ""))
    out += [f"{name} 이라는 version directory 가 없다" for name in sorted(stops) if name.startswith("v") and name not in versions]
    return out


def check_stops() -> int:
    found = stops_missing(DATA_CHANGELOG, STOPS.read_text(encoding="utf-8"))
    if not found:
        print("✓ quvi-data — 옛 버전과 함께 돌 수 없는 version 이 모두 schema-stops.txt 에 있다")
        return 0
    print(f"✗ quvi-data/schema-stops.txt 와 changeset 이 맞지 않는다 {len(found)}건 (data_layer DL-I28)")
    for line in found:
        print(f"::error file=quvi-data/schema-stops.txt::{line}")
    print("먼저 나눌 수 있는지 본다: 이번 배포는 더하고 옮기기만 하고, 옛 이름은 어느 버전도 쓰지 않게 된 뒤의 배포에서 지운다. 그 지우는 changeSet 에는")
    print("`<!-- schema-overlap: <근거> -->` 를 적는다. 나눌 수 없으면 그 version 과 까닭을 schema-stops.txt 에 적는다 — 그 배포는 서비스를 멈춘다.")
    return 1


def main() -> int:
    mode = os.environ.get("SCHEMA_OVERLAP_MODE") or "enforce"
    if mode not in ("enforce", "warn", "off"):
        print(f"✗ SCHEMA_OVERLAP_MODE 는 enforce · warn · off 다: {mode}")
        return 2
    if mode == "off":
        print("SCHEMA_OVERLAP_MODE=off — 보지 않았다")
        return 0
    if sys.argv[1:2] == ["--enums"] and len(sys.argv) == 3:
        return new_enum_values(sys.argv[2], mode)
    if sys.argv[1:] == ["--stops"]:
        return check_stops()
    if sys.argv[1:]:
        print(__doc__)
        return 2
    directories = [d for d in sorted(CHANGELOG.iterdir()) if d.is_dir() and d.name not in BEFORE_THE_RULE]
    found = [f"{d.name}/{v}" for d in directories for v in violations(d)]
    if not found:
        print(f"✓ 규칙 뒤의 version {len(directories)}개 — 옛 버전이 쓰는 것을 없애거나 좁히는 changeset 0")
        return 0
    print(f"{'⚠' if mode == 'warn' else '✗'} 옛 버전이 함께 도는 동안 깨질 수 있는 changeset {len(found)}건 (data_layer DL-I22)")
    for line in found:
        print(f"  {line}")
        print(f"::{'warning' if mode == 'warn' else 'error'}::{line}")
    print("이번 배포는 더하기만 하고, 없애는 것은 어느 버전도 쓰지 않게 된 다음 배포로 미룬다. 이미 그렇다면 changeSet 안에 근거를 적는다:")
    print("  <!-- schema-overlap: <근거> -->")
    return 0 if mode == "warn" else 1


if __name__ == "__main__":
    sys.exit(main())
