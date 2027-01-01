---
name: baseline-snapshot
description: >
  Liquibase 를 돌리지 못하는 고객사(DBA 가 DDL 을 손으로 적용한다)에 줄 설치 스냅샷 — DDL + FK 사이드카 +
  changelog RAN 마킹 — 을 만든다. 그 dialect 의 빈 DB 를 띄워 설치 버전의 changelog 를 Liquibase 로 적용하고
  덤프한다. 산출물은 repo 에 두지 않는다. Use when: "baseline 생성", "baseline snapshot", "설치용 DDL",
  "DDL 덤프", "dump ddl", "Liquibase 없이 설치", "온프렘 설치 DDL", "DBA 에게 줄 DDL"
user-invocable: true
---

# Baseline Snapshot

Liquibase 를 못 돌리는 고객사에 넘기는 **설치 한 번짜리 스냅샷**이다 — 그 버전의 스키마 DDL 과, 나중에
Liquibase 가 붙어도 이미 적용된 것으로 보게 하는 RAN 마킹.

**repo 에 두지 않는다.** 요청이 올 때 그 설치 버전으로 만드는 생성물이다. 커밋해 두면 버전이 오를 때마다
낡고, 낡은 스냅샷으로 깔면 이후 changeset 을 거의 다 다시 돌아 스냅샷의 의미가 없어진다.

## 순서

1. 설치 버전의 tag 를 checkout 하고 `cd quvi-data && mvn -q compile` — changelog 가 custom change class 를 부른다.
2. 그 dialect 의 **빈 DB 를 띄운다**(아래 표).
3. changelog 를 적용한다 — 실 DBMS 적용 IT 를 그대로 쓴다:
   ```bash
   cd quvi-data && DB_URL=<jdbc url> DB_USER=<user> DB_PASS=<pw> LIQUIBASE_CHANGELOG_TABLE=quvi_databasechangelog \
     mvn -q -P liquibase-it -Dliquibase.it=true verify
   ```
   `LIQUIBASE_CHANGELOG_TABLE` 을 빼면 기본 `databasechangelog` 에 기록돼 앱·`changelog_inserts.sql` 과 짝이 안 맞는다.
4. 덤프한다 — `script/.env.<프로필>` 에 그 DB 의 `DB_HOST`·`DB_PORT`·`DB_NAME`·`DB_USERNAME`·`DB_PASSWORD` 를
   적고(gitignore 대상, 키 규약은 `script/_db.py` 헤더):
   ```bash
   uv venv script/.venv && uv pip install --python script/.venv/bin/python python-dotenv oracledb psycopg2-binary
   script/.venv/bin/python script/dump_ddl.py psql --psql-profile <프로필>       # oracle 이면 oracle --oracle-profile
   ```
5. 검증한다 — 또 하나의 빈 DB 에 `ddl_quvi_admin.sql` → (FK on 배포면) `ddl_quvi_admin_fk.sql` →
   `changelog_inserts.sql` 을 적용하고, 그 DB 를 가리켜 3 을 다시 돌린다(FK off 배포면 `LIQUIBASE_CONTEXTS=no-fk`
   를 붙여). 통과 = 남은 changeset 0(IT 의 멱등 단언).
6. 파일로 건넨다. 커밋하지 않는다. DB FK 를 끄는 배포에는 **한 스위치**로 건넨다 — 사이드카를 적용하지 않고,
   그 뒤 앱이 Liquibase 를 돌리는 모든 기동·업그레이드에 `LIQUIBASE_CONTEXTS=no-fk` 를 둔다. 사이드카만 빼면
   baseline 뒤에 붙는 `with-fk` changeset 이 업그레이드 때 FK 를 더한다.

## 샌드박스에서 띄울 수 있는 것 / 없는 것

판정 기준: **서버 배포본을 계정 없이 받을 수 있고, root·privileged·가상화 없이 도는가.** 샌드박스에는 root 와
container runtime 이 없고, 사용자 namespace(`unshare -Ur`)와 인터넷은 있다. 회사 내부망은 닿지 않는다.

| dialect | 샌드박스에서 | `dump_ddl.py` 모드 | 상태 (2026-11-04) |
|---|---|---|---|
| PostgreSQL | 서버가 깔려 있다 — `/usr/lib/postgresql/16/bin` 의 `initdb`·`pg_ctl` 로 띄운다 | `psql` | **1~5 끝까지 확인** |
| MSSQL | 공개 배포본, 공식 image 가 root 아닌 사용자로 돈다 | 없음 | 미검증 |
| MySQL / MariaDB | 공개 tarball | 없음 | 미검증. 빈 DB 에 changelog 적용이 아직 안 된다(known-fail) |
| Oracle Free 23ai | 공개 image (`container-registry.oracle.com`) | `oracle` | 덤프는 미검증. 빈 DB 에 changelog 를 처음부터 끝까지 적용할 수 있다(ADR 0006 §7) — 3 을 그대로 돌린다. 19c 는 공개 image 가 없어 덤프 때 정적 gate 로만 막는다 |
| Tibero · Db2 · SAP ASE · SAP HANA | 설치본이 계정·라이선스 뒤에 있다(Db2 image 는 privileged 를 요구) | 없음 | 샌드박스 혼자 못 띄운다 |

**못 띄우는 dialect 는 따로 서빙한다** — 사람이 띄운 DB(샌드박스가 닿는 곳)의 접속 정보를 받아 3~5 를 똑같이 돈다.
설치본·라이선스를 첨부로 받으면 샌드박스에서 띄워 볼 수도 있다.

**덤프 모드가 없는 dialect 는 `dump_ddl.py` 에 모드를 더하는 것이 먼저다** — 그 카탈로그에서 `quvi_*` 의 시퀀스·
테이블·인덱스를 뽑고 FK 는 사이드카로 떼는 것. `psql`·`oracle` 모드가 본보기다.

## 출력 파일

`build/baselines/v<quvi-data/pom.xml 의 version>/` 아래에 쓴다(`build/` 는 gitignore).
FK 는 본체에서 분리돼 `_fk.sql` 사이드카로 따로 쓰인다(DB FK 를 끄는 배포는 사이드카를 적용하지 않고, 이후
changeset 적용에 `LIQUIBASE_CONTEXTS=no-fk` 를 둔다 — 6).

| 모드 | 출력 |
|------|------|
| psql | `full/pg/ddl_quvi_admin.sql` (+ `ddl_quvi_admin_fk.sql`) |
| oracle | `full/oracle/ddl_quvi_admin.sql` (+ `ddl_quvi_admin_fk.sql`) — 쓴 뒤 19c 정적 gate 를 돌려 실패하면 멈춘다 |
| 항상 | `changelog_inserts.sql` |

**quvi-data 뿐이다.** 브라우저 계층은 DB 에 붙지 않아 뜰 스키마가 없다. 대화 데이터의 정본은
quvi-data 의 `quvi_chat_*` 이라 위 quvi-data 덤프에 이미 들어 있다 — 옛 `chat_*` 표를 따로 뜨면
아무도 안 쓰는 표를 신규 환경에 심게 된다.

`changelog_inserts.sql` 은 **지금 체크아웃의** `db/changelog/` 안의 모든 changeset 을 RAN 으로 마킹하는 INSERT 모음(dialect 무관).
그래서 **체크아웃·덤프한 DB·설치 버전이 같아야 한다** — 덤프는 `quvi_*` 와일드카드로 그 DB 에 실재하는 테이블을
그대로 긁으니, 빈 DB 에 그 tag 의 changelog 만 적용한 DB 를 덤프한다(1~3).

**changeset 이 넣는 데이터는 baseline 에 실리지 않는다** — 덤프는 스키마만 담고 RAN 마킹이 그 changeset 의 `<insert>` 를 건너뛴다. 기동이 반드시 있어야 하는 행(배경 작업 락의 sentinel)은 앱이 기동 때 채운다(`SchedulerLockSentinelInitializer`). 새 changeset 에 그런 상수 행을 넣으면 같은 initializer 에도 함께 더한다 — 안 그러면 baseline 설치에서만 그 행이 없다.

## 주의사항

- 산출물을 손으로 고치지 않는다 — 고칠 것이 있으면 changeset 으로 고치고 다시 덤프한다.
- Oracle dump 는 시퀀스 → 테이블(FK 제외) → 인덱스 → FK ALTER 순으로 뽑고 스키마 한정자를
  제거해(neutral) 빈 Oracle 에 그대로 적재 가능하게 만든다.
