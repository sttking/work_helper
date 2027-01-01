#!/usr/bin/env python3
"""Dump DDL from live database into a baseline for an install that skips changelog replay.

Usage:
    script/.venv/bin/python3 script/dump_ddl.py psql      # PostgreSQL DDL (.env.qvdev)
    script/.venv/bin/python3 script/dump_ddl.py oracle    # Oracle DDL (.env.test-v3-0)
    script/.venv/bin/python3 script/dump_ddl.py all       # Both

DB 설정은 `script/.env.<profile>` 의 DB_* 키를 사용합니다 (`script/_db.py` 참고).
다른 프로필을 쓰려면 `--psql-profile`, `--oracle-profile` 로 지정.
"""

import argparse
import os
import re
import shlex
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

import _db

SCRIPT_DIR = Path(__file__).resolve().parent
PROJECT_ROOT = SCRIPT_DIR.parent

# 브라우저 계층은 여기 없다 — 그쪽은 DB 에 붙지 않고 자기 스키마도 못 올린다. 대화 데이터의
# 정본은 quvi-data 의 quvi_chat_* 이고, 그건 아래 quvi 덤프가 이미 긁는다.
QUVI_RESOURCES = PROJECT_ROOT / "quvi-data/src/main/resources"
QUVI_POM = PROJECT_ROOT / "quvi-data/pom.xml"

# baseline 은 설치 요청 때 그 버전으로 만드는 산출물이라 repo 에 두지 않는다(build/ 는 gitignore).
# 배치는 test_liquibase.sh baseline 이 읽는 <version>/<profile>/<dialect>/ 그대로다.
BASELINES_DIR = PROJECT_ROOT / "build/baselines"
VALIDATE_19C = SCRIPT_DIR / "db_validation/validate_ddl.py"

LB_NS = {"lb": "http://www.liquibase.org/xml/ns/dbchangelog"}
MVN_NS = {"m": "http://maven.apache.org/POM/4.0.0"}

PG_DUMP = shlex.split(os.environ.get("PG_DUMP_BIN", "/usr/lib/postgresql/16/bin/pg_dump"))


def clean_pg_dump(raw: str) -> str:
    """Remove pg_dump preamble (SET, SELECT), footer, and trailing noise."""
    lines = raw.splitlines()
    result = []
    for line in lines:
        # Skip pg_dump preamble/footer lines
        if line.startswith(("SET ", "SELECT ", "\\", "-- Dumped from", "-- Dumped by")):
            continue
        if line.strip() == "-- PostgreSQL database dump" or line.strip() == "-- PostgreSQL database dump complete":
            continue
        result.append(line)

    text = "\n".join(result)
    # Collapse 3+ consecutive blank lines into 2
    text = re.sub(r"\n{3,}", "\n\n", text)
    # Strip leading/trailing whitespace and orphan comment lines
    text = re.sub(r"^(\s*--\s*\n)+", "", text)
    text = re.sub(r"(\n\s*--\s*)+\s*$", "", text)
    return text.strip() + "\n"


# baseline/스냅샷 DDL 의 FK 를 사이드카(ddl_*_fk.sql)로 분리해 배포별 토글을 지원한다.
# 단일 스위치(LIQUIBASE_CONTEXTS=with-fk/no-fk)가 changelog replay 경로를 게이팅하고, raw DDL 직접
# 적용(air-gap) 경로에서는 이 사이드카를 FK on 배포만 본체+inserts 뒤에 적용한다. DB FK 금지 배포는
# 사이드카를 생략하고, baseline 뒤에 붙는 changeset 을 위해 같은 스위치(no-fk)도 둔다 — 둘은 한 스위치다.
# 참조무결성·cascade 는 app 이 단일 소유하므로 FK 분리는 안전하다.
_FK_STMT_RE = re.compile(
    r"\n*ALTER TABLE[^;]*?ADD CONSTRAINT[^;]*?FOREIGN KEY[^;]*?;",
    re.IGNORECASE | re.DOTALL,
)


def _quvi_version() -> str:
    return ET.parse(QUVI_POM).getroot().find("m:version", MVN_NS).text.strip()


def _baseline_dir() -> Path:
    # changelog_inserts 는 지금 체크아웃의 changelog 를 RAN 으로 찍는다 — 덤프한 DB 도 이 버전이어야
    # 짝이 맞는다(어긋나면 Liquibase 가 changeset 을 재실행하거나 건너뛴다).
    return BASELINES_DIR / f"v{_quvi_version()}"


def _fk_sidecar_path(ddl_path: Path) -> Path:
    return ddl_path.with_name(ddl_path.stem + "_fk" + ddl_path.suffix)


def write_ddl_with_fk_sidecar(ddl_path: Path, ddl_text: str, label: str) -> None:
    """FK 를 분리해 본체(ddl_*.sql, FK 제외) + 사이드카(ddl_*_fk.sql, FK ALTER 만)로 나눠 쓴다."""
    fks = _FK_STMT_RE.findall(ddl_text)
    base = _FK_STMT_RE.sub("", ddl_text)
    base = re.sub(r"\n{3,}", "\n\n", base).strip() + "\n"
    ddl_path.parent.mkdir(parents=True, exist_ok=True)
    ddl_path.write_text(base, encoding="utf-8")
    print(f"[{label}] Written (FK-free base): {ddl_path}")

    sidecar = _fk_sidecar_path(ddl_path)
    header = (
        "-- Auto-generated FK sidecar by script/dump_ddl.py — DO NOT EDIT.\n"
        "-- DB FK 를 끄는 배포는 이 파일을 적용하지 않고, 이후 앱 기동·업그레이드 때마다 LIQUIBASE_CONTEXTS=no-fk 를 둔다\n"
        "-- (안 두면 뒤에 붙는 with-fk changeset 이 FK 를 더한다). FK on 배포만 본체 DDL + inserts 뒤에 적용.\n"
        "-- 참조무결성·cascade 는 app(Java)이 단일 소유 — 이 FK 는 검증 tripwire 일 뿐 삭제 actor 가 아니다.\n\n"
    )
    body = "\n".join(s.strip() for s in fks) + ("\n" if fks else "")
    sidecar.write_text(header + body, encoding="utf-8")
    print(f"[{label}] Written (FK sidecar, {len(fks)} FKs): {sidecar}")


def dump_psql(profile=None):
    if profile is None:
        profile = _db.get_default_profile("psql")
    _db.load_profile_env(profile)
    pg = {
        "host": os.getenv("DB_HOST"),
        "port": os.getenv("DB_PORT", "5432"),
        "name": os.getenv("DB_NAME"),
        "user": os.getenv("DB_USERNAME"),
        "password": os.getenv("DB_PASSWORD"),
    }
    if not all([pg["host"], pg["name"], pg["user"], pg["password"]]):
        print(f"[ERROR] DB_HOST/DB_NAME/DB_USERNAME/DB_PASSWORD not set in script/.env.{profile}")
        sys.exit(1)
    print(f"[PSQL] Using profile: {profile} (host={pg['host']} db={pg['name']})")

    env = os.environ.copy()
    env["PGPASSWORD"] = pg["password"]

    base_args = [
        *PG_DUMP,
        "-h", pg["host"],
        "-p", pg["port"],
        "-U", pg["user"],
        "-d", pg["name"],
        "--schema-only",
        "--no-owner",
        "--no-privileges",
        "--no-comments",
    ]

    # quvi: all quvi_* tables (+ seq_quvi_* sequences referenced via DEFAULT nextval)
    print("[PSQL] Dumping quvi tables...")
    args = base_args + ["-t", "public.quvi_*", "-t", "public.seq_quvi_*"]
    result = subprocess.run(args, capture_output=True, text=True, env=env)
    if result.returncode != 0:
        print(f"[ERROR] pg_dump failed: {result.stderr}")
        sys.exit(1)
    write_ddl_with_fk_sidecar(_baseline_dir() / "full/pg/ddl_quvi_admin.sql", clean_pg_dump(result.stdout), "PSQL")


def _oracle_get_ddl(cursor, otype, name, owner):
    """GET_DDL 한 객체 → 문자열(CLOB 이면 .read())."""
    cursor.execute("SELECT DBMS_METADATA.GET_DDL(:t, :n, :o) FROM DUAL",
                   {"t": otype, "n": name, "o": owner})
    val = cursor.fetchone()[0]
    return (val.read() if hasattr(val, "read") else val).strip()


def _oracle_dump(cursor, schema, table_prefix, seq_prefix):
    """빈 oracle 에 그대로 적재 가능한 DDL: 시퀀스 → 테이블(FK 제외) → 비제약 인덱스 → FK ALTER. 스키마 neutral.
    REF_CONSTRAINTS=FALSE 로 FK 를 빼고 GET_DDL('REF_CONSTRAINT')로 끝에 ALTER 분리(forward-ref 회피).
    PK/UK 백업 인덱스는 인라인 제약이 생성 → GET_DDL('INDEX')에서 제외(ORA-00955 회피)."""
    parts = []
    cursor.execute("SELECT sequence_name FROM all_sequences WHERE sequence_owner = :o "
                   "AND sequence_name LIKE :p ORDER BY sequence_name", {"o": schema, "p": seq_prefix + "%"})
    for (seq,) in cursor.fetchall():
        parts.append(_oracle_get_ddl(cursor, "SEQUENCE", seq, schema))
    cursor.execute("SELECT table_name FROM all_tables WHERE owner = :o AND table_name LIKE :p ORDER BY table_name",
                   {"o": schema, "p": table_prefix + "%"})
    tables = [r[0] for r in cursor.fetchall()]
    for t in tables:
        parts.append(f"-- {t}"); parts.append(_oracle_get_ddl(cursor, "TABLE", t, schema))
    for t in tables:
        cursor.execute("SELECT index_name FROM all_indexes WHERE table_owner = :o AND table_name = :t "
                       "AND index_name NOT IN (SELECT index_name FROM all_constraints WHERE owner = :o "
                       "AND table_name = :t AND constraint_type IN ('P','U') AND index_name IS NOT NULL) "
                       "ORDER BY index_name", {"o": schema, "t": t})
        for (idx,) in cursor.fetchall():
            try: parts.append(_oracle_get_ddl(cursor, "INDEX", idx, schema))
            except Exception: pass
    for t in tables:
        cursor.execute("SELECT constraint_name FROM all_constraints WHERE owner = :o AND table_name = :t "
                       "AND constraint_type = 'R' ORDER BY constraint_name", {"o": schema, "t": t})
        for (fk,) in cursor.fetchall():
            parts.append(_oracle_get_ddl(cursor, "REF_CONSTRAINT", fk, schema))
    print(f"[ORACLE] {table_prefix}: {len(tables)} tables")
    neutral = "\n\n".join(p for p in parts if p)
    # 스키마 neutral: 소스 스키마 한정자를 제거해 CURRENT_SCHEMA 기준으로 적재되게 한다.
    # 따옴표형 "SCHEMA". (테이블 한정자) + 비따옴표형 SCHEMA. (DBMS_METADATA 가 DEFAULT
    # <schema>.<seq>.nextval 로 뿜는 컬럼 default 한정자) 를 모두 대소문자 무관하게 스트립.
    # 비따옴표형은 뒤가 아닌 앞이 식별자 문자면(더 긴 식별자의 접미사) 건드리지 않는다.
    neutral = re.sub(rf'"{re.escape(schema)}"\.', "", neutral, flags=re.IGNORECASE)
    neutral = re.sub(rf'(?<![A-Za-z0-9_$#]){re.escape(schema)}\.', "", neutral, flags=re.IGNORECASE)
    return neutral + "\n"


def dump_oracle(profile=None):
    if profile is None:
        profile = _db.get_default_profile("oracle")
    db = _db.connect(profile=profile)
    if db.kind != "oracle":
        print(f"[ERROR] profile {profile!r} resolved to kind={db.kind}, expected 'oracle'."); sys.exit(1)
    cursor = db.conn.cursor()
    print(f"[ORACLE] Using profile: {profile} (host={os.getenv('DB_HOST')} db={os.getenv('DB_NAME')})")
    for k, v in (("STORAGE","FALSE"),("SEGMENT_ATTRIBUTES","FALSE"),("TABLESPACE","FALSE"),
                 ("SQLTERMINATOR","TRUE"),("REF_CONSTRAINTS","FALSE")):
        cursor.execute(f"BEGIN DBMS_METADATA.SET_TRANSFORM_PARAM(DBMS_METADATA.SESSION_TRANSFORM, '{k}', {v}); END;")
    schema = (os.getenv("DB_SCHEMA") or os.getenv("DB_USERNAME") or "").strip()
    ddl_path = _baseline_dir() / "full/oracle/ddl_quvi_admin.sql"
    # gate 를 지나기 전에는 기준 자리에 두지 않는다 — 막힌 스냅샷이 통과한 것과 같은 이름으로 남으면 기준 검증과
    # 넘겨받는 사람이 그것을 집는다. 앞서 통과한 스냅샷도 그대로 남는다.
    staged = ddl_path.parent / ".gate" / ddl_path.name
    write_ddl_with_fk_sidecar(staged, _oracle_dump(cursor, schema, "QUVI", "SEQ_QUVI_"), "ORACLE")
    db.close()
    # 덤프 원본이 23ai/21c 면 19c 가 거부하는 문법(BOOLEAN 등)이 실린다 — 실행해 봐서는 superset 이라
    # 통과하므로, 넘기기 전에 정적 gate 로 막는다. FK 사이드카도 넘기는 Oracle 산출물이라 배포가 적용하는
    # 순서(본체 → 사이드카)로 이어 한 번에 건다 — 따로 걸면 FK ALTER 의 대상 테이블·이름 중복을 못 본다.
    gate = subprocess.run([sys.executable, str(VALIDATE_19C), str(staged), str(_fk_sidecar_path(staged))])
    if gate.returncode != 0:
        for p in (staged, _fk_sidecar_path(staged)):
            p.unlink(missing_ok=True)
        print(f"[ERROR] 19c static gate failed — not written to {ddl_path}")
        sys.exit(1)
    os.replace(staged, ddl_path)
    os.replace(_fk_sidecar_path(staged), _fk_sidecar_path(ddl_path))
    print(f"[ORACLE] 19c gate passed: {ddl_path}")


def _includes_in_order(xml_path: Path):
    root = ET.parse(xml_path).getroot()
    return [inc.get("file") for inc in root.findall("lb:include", LB_NS) if inc.get("file")]


def _changesets_in_order(xml_path: Path):
    root = ET.parse(xml_path).getroot()
    return [(cs.get("id"), cs.get("author")) for cs in root.findall("lb:changeSet", LB_NS)]


def _walk_master_changelog(resource_root: Path):
    """Return ordered [(filename_for_db, changeset_id, author)] from master changelog."""
    master = resource_root / "db/changelog/db.changelog-master.xml"
    out = []
    for v_rel in _includes_in_order(master):
        v_path = resource_root / v_rel
        for cs_rel in _includes_in_order(v_path):
            cs_path = resource_root / cs_rel
            for cs_id, author in _changesets_in_order(cs_path):
                out.append((cs_rel, cs_id, author))
    return out


def _read_liquibase_table_name(resource_root: Path) -> str:
    """Extract spring.liquibase.database-change-log-table from any application*.yml."""
    candidates = sorted(resource_root.glob("application*.yml"))
    for app_yml in candidates:
        text = app_yml.read_text(encoding="utf-8")
        m = re.search(r"^\s*database-change-log-table:\s*(\S+)\s*$", text, re.MULTILINE)
        if m:
            return m.group(1)
    raise RuntimeError(f"database-change-log-table not found in any application*.yml under {resource_root}")


def _render_changelog_inserts(resource_root: Path, label: str) -> str:
    entries = _walk_master_changelog(resource_root)
    table = _read_liquibase_table_name(resource_root)
    lines = [
        f"-- Auto-generated by script/dump_ddl.py for {label} — DO NOT EDIT",
        f"-- Marks every changeset currently in db/changelog/ as RAN in {table}.",
        "-- Apply on a fresh DB AFTER the snapshot DDL is loaded (which creates the",
        "-- Liquibase meta tables) but BEFORE the app starts, so Liquibase skips",
        "-- re-running already-applied changesets.",
        "",
    ]
    for order, (filename, cs_id, author) in enumerate(entries, start=1):
        cs_id_e = (cs_id or "").replace("'", "''")
        author_e = (author or "").replace("'", "''")
        filename_e = filename.replace("'", "''")
        lines.append(
            f"INSERT INTO {table} "
            "(id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description) "
            f"VALUES ('{cs_id_e}', '{author_e}', '{filename_e}', "
            f"CURRENT_TIMESTAMP, {order}, 'EXECUTED', '', '');"
        )
    return "\n".join(lines) + "\n"


def dump_changelog_inserts():
    print("[CHANGELOG] Generating quvi changelog inserts...")
    path = _baseline_dir() / "changelog_inserts.sql"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(_render_changelog_inserts(QUVI_RESOURCES, "quvi"), encoding="utf-8")
    print(f"[CHANGELOG] Written: {path}")


def main():
    parser = argparse.ArgumentParser(description="Dump DDL from live database into build/baselines/<version>/")
    parser.add_argument("mode", choices=("psql", "oracle", "all"), help="dump target")
    parser.add_argument(
        "--psql-profile",
        default=None,
        help="PostgreSQL 프로필 (script/.env.<profile>). 미지정 시 .env 의 DEFAULT_PSQL_PROFILE",
    )
    parser.add_argument(
        "--oracle-profile",
        default=None,
        help="Oracle 프로필 (script/.env.<profile>). 미지정 시 .env 의 DEFAULT_ORACLE_PROFILE",
    )
    args = parser.parse_args()

    if args.mode in ("psql", "all"):
        dump_psql(args.psql_profile)
    if args.mode in ("oracle", "all"):
        dump_oracle(args.oracle_profile)

    dump_changelog_inserts()

    print("[DONE]")


if __name__ == "__main__":
    main()
