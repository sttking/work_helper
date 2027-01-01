"""script/ 전용 DB 연결 유틸.

규약 — 모든 DB 설정은 `script/.env.<profile>` 파일에 다음 키로 둔다:

    DB_HOST       호스트
    DB_PORT       포트 (1521 → Oracle 자동 감지, 그 외 → PostgreSQL)
    DB_NAME       DB 이름 / Oracle 서비스명
    DB_USERNAME   사용자
    DB_PASSWORD   비밀번호
    DB_KIND       (선택) "oracle" | "postgres" — 포트 자동 감지를 강제 오버라이드
    DB_MODE       (선택) "SYSDBA" | "SYSOPER" — Oracle 한정
    DB_SCHEMA     (선택) 접속 직후 세션 스키마 전환 (Oracle: ALTER SESSION SET CURRENT_SCHEMA, Postgres: SET search_path)

profile 별 .env 예시:
    script/.env.qvdev       — Postgres (qvdev)
    script/.env.test-v3-0   — Oracle (FREEPDB1)
    script/.env.test-v3-1   — Postgres (test set v3.1)
"""

import os
from pathlib import Path

import oracledb
import psycopg2
from dotenv import load_dotenv

SCRIPT_DIR = Path(__file__).resolve().parent


def resolve_env_file(profile=None):
    """프로필 이름에 해당하는 .env 파일 경로 반환.

    profile=None  → script/.env (기본)
    profile="qvdev" → script/.env.qvdev
    """
    env_path = SCRIPT_DIR / (f".env.{profile}" if profile else ".env")
    if not env_path.exists():
        raise FileNotFoundError(f"env file not found: {env_path}")
    return env_path


def load_profile_env(profile=None):
    """script/.env.<profile> 을 os.environ 에 로드. (override=True)"""
    env_path = resolve_env_file(profile)
    load_dotenv(env_path, override=True)
    return env_path


# 메타 .env (dialect 별 default profile 만 정의)
_META_ENV_KEYS = {
    "psql": "DEFAULT_PSQL_PROFILE",
    "postgres": "DEFAULT_PSQL_PROFILE",
    "oracle": "DEFAULT_ORACLE_PROFILE",
}


def get_default_profile(kind):
    """script/.env (메타 컨피그) 에 정의된 기본 프로필 이름을 반환.

    kind: "psql" | "postgres" | "oracle"
    """
    key = _META_ENV_KEYS.get(kind.lower())
    if not key:
        raise ValueError(f"unknown kind: {kind!r}; expected psql/postgres/oracle")
    meta_env = SCRIPT_DIR / ".env"
    if meta_env.exists():
        load_dotenv(meta_env, override=False)
    value = os.getenv(key)
    if not value:
        raise RuntimeError(
            f"{key} is not set. Add it to {meta_env} (e.g. {key}=qvdev)."
        )
    return value


class DB:
    """psycopg2/oracledb 양쪽을 지원하는 얇은 래퍼.

    SQL 은 placeholder 로 ``?`` 를 쓰고, LIKE 패턴은 항상 파라미터로 전달한다.
    named bind (`:owner` 등) 를 쓰는 스크립트는 ``db.conn`` 에서 raw cursor 를
    꺼내 그대로 사용한다 — wrapper 는 ``?`` 가 없으면 SQL 을 변형하지 않는다.
    """

    def __init__(self, conn, kind):
        self.conn = conn
        self.kind = kind  # "oracle" or "postgres"

    def execute(self, sql, params=()):
        if self.kind == "oracle":
            out = []
            i = 1
            for ch in sql:
                if ch == "?":
                    out.append(f":{i}")
                    i += 1
                else:
                    out.append(ch)
            converted_sql = "".join(out)
        else:
            converted_sql = sql.replace("?", "%s")
        cur = self.conn.cursor()
        cur.execute(converted_sql, params)
        return cur

    def close(self):
        self.conn.close()


def connect(profile=None):
    """프로필을 로드해 DB 래퍼를 반환. dialect 는 DB_KIND 또는 DB_PORT 로 결정."""
    load_profile_env(profile)
    host = os.getenv("DB_HOST", "localhost")
    port = int(os.getenv("DB_PORT", "5432"))
    name = os.getenv("DB_NAME", "")
    user = os.getenv("DB_USERNAME", "")
    password = os.getenv("DB_PASSWORD", "")

    kind = (os.getenv("DB_KIND") or ("oracle" if port == 1521 else "postgres")).lower()

    if kind == "oracle":
        dsn = f"{host}:{port}/{name}"
        kwargs = {"user": user, "password": password, "dsn": dsn}
        mode = (os.getenv("DB_MODE") or "").strip().upper()
        if mode == "SYSDBA":
            kwargs["mode"] = oracledb.AUTH_MODE_SYSDBA
        elif mode == "SYSOPER":
            kwargs["mode"] = oracledb.AUTH_MODE_SYSOPER
        conn = oracledb.connect(**kwargs)
    else:
        conn = psycopg2.connect(
            host=host,
            port=port,
            dbname=name,
            user=user,
            password=password,
        )

    schema = (os.getenv("DB_SCHEMA") or "").strip()
    if schema:
        cur = conn.cursor()
        try:
            if kind == "oracle":
                cur.execute(f'ALTER SESSION SET CURRENT_SCHEMA = "{schema}"')
            else:
                cur.execute(f'SET search_path TO "{schema}"')
        finally:
            cur.close()

    return DB(conn, kind)
