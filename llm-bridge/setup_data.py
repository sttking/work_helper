"""
quvi-data 에 '내 DB' 를 처음 연결한다 — 첫 DB Source + Universe 를 한 번에 만들고(/setup), 테이블을 Semantic Layer 에 들여온다.

  python setup_data.py state
  python setup_data.py db-types
  python setup_data.py connect --universe my-data --db-type POSTGRESQL --host localhost --port 15432 \
         --database sample --schema public --db-user quvi --db-password-env DB_PASSWORD [--test-only]
  python setup_data.py add --universe my-work ... (connect 와 같은 인자)   두 번째 DB 부터: 콘솔 API 로 DB Source + 새 Universe
  python setup_data.py tables                       들여올 수 있는 테이블 목록
  python setup_data.py import orders customers      테이블 들여오기 (없으면 전부)

quvi-data(8199)에 quring 의 관리자 계정(.env.local 의 QUVI_ADMIN_PASSWORD)으로 로그인한다 — quvi_user 표를 둘이 같이 쓴다.
DB 비밀번호는 인자로 직접 주지 말고 --db-password-env 로 환경 변수 이름을 준다(.env.local 의 키도 된다).
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from http.cookiejar import CookieJar

import setup_quring as q

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

DATA = os.environ.get("QUVI_DATA_URL", "http://localhost:8199")


class DataClient:
    def __init__(self, base: str):
        self.base = base
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(CookieJar()))

    def call(self, method: str, path: str, body=None):
        data = None if body is None else json.dumps(body).encode("utf-8")
        req = urllib.request.Request(self.base + path, data=data, method=method,
                                     headers={"Content-Type": "application/json", "Accept": "application/json"})
        try:
            with self.opener.open(req, timeout=120) as r:
                raw = r.read().decode("utf-8")
                return r.status, (json.loads(raw) if raw else {})
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", "replace")
            try:
                return e.code, json.loads(raw)
            except ValueError:
                return e.code, {"raw": raw[:2000]}


def login(c: DataClient, env: dict) -> None:
    user = env.get("QUVI_ADMIN_USER") or env.get("QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID") or "admin"
    for key in ("QUVI_ADMIN_PASSWORD", "QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD"):
        pw = env.get(key)
        if not pw:
            continue
        st, res = c.call("POST", "/api/auth/login", {"userId": user, "password": pw})
        if st == 200 and not res.get("secondFactor"):
            print(f"[data] signed in to quvi-data as {user}")
            return
        print(f"[data] login with {key}: {st} {json.dumps(res, ensure_ascii=False)[:300]}")
    sys.exit("[data] could not sign in to quvi-data — run setup_quring.py first (it saves QUVI_ADMIN_PASSWORD)")


def show(st, res):
    print(st, json.dumps(res, ensure_ascii=False, indent=1)[:6000])


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("state")
    sub.add_parser("db-types")
    s = sub.add_parser("connect")
    s.add_argument("--universe", required=True)
    s.add_argument("--db-type", required=True, help="POSTGRESQL, MYSQL, MARIA, MSSQL, ORACLE, ... (db-types 로 확인)")
    s.add_argument("--host", required=True)
    s.add_argument("--port", type=int, required=True)
    s.add_argument("--database", required=True)
    s.add_argument("--schema", default="")
    s.add_argument("--sid", default="")
    s.add_argument("--db-user", required=True)
    s.add_argument("--db-password-env", required=True, help="비밀번호가 든 환경 변수(또는 .env.local 키) 이름")
    s.add_argument("--test-only", action="store_true")
    # 두 번째 DB 부터는 설치(/setup) 길이 닫힌다 — 운영자 콘솔 API 로 DB Source 를 만들고 새 Universe 를 조립해 나를 거기에 세운다.
    s = sub.add_parser("add", help="이미 설치가 끝난 뒤 다른 DB 를 새 Universe 로 붙인다 (System Admin)")
    s.add_argument("--universe", required=True)
    s.add_argument("--db-type", required=True)
    s.add_argument("--host", required=True)
    s.add_argument("--port", type=int, required=True)
    s.add_argument("--database", required=True)
    s.add_argument("--schema", default="")
    s.add_argument("--sid", default="")
    s.add_argument("--db-user", required=True)
    s.add_argument("--db-password-env", required=True)
    s.add_argument("--test-only", action="store_true")
    sub.add_parser("tables")
    s = sub.add_parser("import")
    s.add_argument("names", nargs="*")
    s.add_argument("--note", default="", help="domainNote: 이 데이터가 무엇인지 한두 줄")
    a = ap.parse_args()

    env = q.read_env()
    c = DataClient(DATA)
    login(c, env)

    if a.cmd == "state":
        show(*c.call("GET", "/setup/state"))
    elif a.cmd == "db-types":
        show(*c.call("GET", "/setup/db-types"))
    elif a.cmd == "connect":
        pw = os.environ.get(a.db_password_env) or env.get(a.db_password_env)
        if not pw:
            sys.exit(f"[data] no value in env/.env.local for {a.db_password_env}")
        body = {"universeName": a.universe, "dbType": a.db_type, "host": a.host, "port": a.port,
                "databaseName": a.database, "schemaName": a.schema or None, "sid": a.sid or None,
                "dbUserId": a.db_user, "dbUserPw": pw}
        st, res = c.call("POST", "/setup/datasource/test", body)
        print("[data] connection test:", st, json.dumps(res, ensure_ascii=False)[:600])
        if a.test_only or st != 200 or not (res.get("data") or {}).get("ok", res.get("success")):
            return
        show(*c.call("POST", "/setup/datasource", body))
    elif a.cmd == "add":
        pw = os.environ.get(a.db_password_env) or env.get(a.db_password_env)
        if not pw:
            sys.exit(f"[data] no value in env/.env.local for {a.db_password_env}")
        source = {"dbType": a.db_type, "host": a.host, "port": a.port, "databaseName": a.database,
                  "schemaName": a.schema or None, "sid": a.sid or None, "dbUserId": a.db_user, "dbUserPw": pw}
        st, res = c.call("POST", "/db-connections/test", source)
        print("[data] connection test:", st, json.dumps(res, ensure_ascii=False)[:600])
        if a.test_only or st != 200 or not (res.get("data") or {}).get("ok", res.get("success")):
            return
        st, res = c.call("POST", "/db-connections", source)
        if st != 200:
            sys.exit(f"[data] DB Source 생성 실패: {st} {json.dumps(res, ensure_ascii=False)[:400]}")
        source_id = res["data"]["id"]
        print(f"[data] DB Source 생성: id={source_id} {res['data'].get('label')}")
        st, res = c.call("POST", "/universes", {"name": a.universe, "dbConnectionIds": [source_id]})
        if st != 200:
            sys.exit(f"[data] Universe 조립 실패: {st} {json.dumps(res, ensure_ascii=False)[:400]}")
        universe_id = res["data"]["universeId"]
        print(f"[data] Universe 조립: id={universe_id} name={a.universe}")
        me = env.get("QUVI_ADMIN_USER") or env.get("QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID") or "admin"
        st, res = c.call("POST", f"/universes/{universe_id}/assign", {"targetUserId": me})
        print(f"[data] 나({me})를 그 Universe 에 배정:", st, json.dumps(res, ensure_ascii=False)[:200])
        print("[data] 다음: python setup_data.py tables → python setup_data.py import <테이블…>")
        show(*c.call("GET", "/setup/state"))
    elif a.cmd == "tables":
        show(*c.call("GET", "/setup/tables"))
    elif a.cmd == "import":
        names = a.names
        if not names:
            st, res = c.call("GET", "/setup/tables")
            names = [t.get("tableName") or t.get("name") for t in (res.get("data") or [])]
            print("[data] importing every table:", names)
        show(*c.call("POST", "/setup/tables", {"tableNames": names, "tableComments": {}, "domainNote": a.note or None}))


if __name__ == "__main__":
    main()
