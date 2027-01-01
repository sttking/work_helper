---
name: write-db-changeset
description: >
  quvi-data 의 Liquibase XML changeset 을 새로 작성한다 — table·column·index·FK·sequence 추가/변경, 옛 식별자
  rename, 제약 정리. Use when: "changeset 작성", "changeset 추가", "table 추가", "column 추가", "index 추가",
  "FK 추가", "schema 변경", "DB migration", "liquibase changeset", "write changeset"
---

# Write DB Changeset

규약의 정본은 `docs/spec/data_layer.md` 다(I2·I3·I4·I5·I15·I16·I17, §4 식별자 이름). 이 skill 은 그 규약을
XML 로 옮기는 절차다. 규약과 여기가 어긋나면 spec 이 맞다.

## 0. 먼저 사용자에게 version 을 묻는다

새 changeset 은 **반드시** `v{major}.{minor}.{patch}/` 새 directory 에 둔다. 어떤 version 으로 올릴지는
사용자가 정한다 — 묻지 않고 기존 version directory 에 추가하지 않는다(배포된 changeset 은 불변이다, I15).

## 1. 자리

```
quvi-data/src/main/resources/db/changelog/
  db.changelog-master.xml                 ← 맨 끝에 새 version include 를 한 줄 더한다
  v{X.Y.Z}/
    db.changelog-v{X.Y.Z}.xml             ← 이 version 의 파일들을 순서대로 include
    001-{무엇을-하는지}.xml
    002-...
```

- 이 changelog 는 **quvi-data 의 것 하나뿐**이다.
- changeset `id` 는 `v{X.Y.Z}-{무엇을}` 형태, `author="claude"`.
- 기존 version directory 의 `db.changelog-v*.xml` 모양을 그대로 따른다.

## 2. 멱등 — 실패를 숨기지 않는다 (I16)

`failOnError="false"` 금지. 대신 `<preConditions onFail="MARK_RAN">` 에 표준 검사를 건다:

`<tableExists>` · `<columnExists>` · `<indexExists>` · `<sequenceExists>` · `<primaryKeyExists>` ·
`<foreignKeyConstraintExists>` (필요하면 `<not>` 으로 감싼다)

위 목록으로 표현이 안 되는 검사(예: CHECK 제약 존재)는 **DBMS 마다 catalog 조회가 갈린다** — 그 변경은
changeset 으로 하지 말고 application 이 지는 쪽을 찾는다(I4). `dbms="..."` 로 갈라 쓰지 않는다.

## 3. 하지 않는 것

- **값 집합(enum) CHECK 제약** — 허용 값은 application 의 enum 이 진다(I4).
- **context data(prompt·tool·response format) INSERT/UPDATE/DELETE** — `quvi-data/src/main/resources/seed/` 소관(I3).
- **배포된 행의 일회성 data 보정** — changeset 에 남기지 않는다(I3).
- **vendor 전용 type·문법** — native SQL 은 ANSI 만(I2). 긴 text 는 column 이 아니라 `quvi_text_store`(I6).

## 4. FK (I5)

새 부모-자식 관계를 걸 때:

- `onDelete` 속성을 **생략**한다(= NO ACTION). `CASCADE` 금지.
- 모든 `addForeignKeyConstraint` changeset 에 **`context="with-fk"`** 를 붙인다 — 배포가
  `LIQUIBASE_CONTEXTS=no-fk` 로 FK 를 끌 수 있어야 한다. 설치 때 만드는 baseline 은 `dump_ddl.py` 가 FK 를
  사이드카(`ddl_*_fk.sql`)로 따로 내며 같은 스위치를 따른다.
- FK 가 거는 **column 의 index 는 gating 하지 않는다** — application 이 그 column 으로 조회·삭제하므로 FK 가
  꺼져도 필요하다.
- 같은 변경에서 부모 삭제 Service 경로에 자식 정리(손자→자식→부모, `quvi_text_store` 포함)를 **명시 repo
  delete** 로 넣고, 자식 삽입 시 부모 실재 검증을 넣는다. DB cascade 나 JPA `cascade=ALL`/`orphanRemoval` 에
  기대지 않는다.

## 5. 이름 (spec §4)

`{접두}_{table 명 전체}_{column 전부}` — 계산해서 쓴다. 63자를 넘을 때만 column 부를 한 낱말로 줄인다.
`IdentifierNamingConventionTest` 가 v2.6.10 이상 changeset 의 index·FK·UNIQUE·PK·sequence 이름을 검사한다.

**table 을 rename 할 때 sequence 는 그대로 둔다** — entity 의 `@SequenceGenerator(sequenceName=…)` 를 옛 이름 그대로
두면 된다. sequence rename 은 DBMS 마다 문법이 달라 갈라진 changeset 이 된다.

**옛 이름 갚기(rename)** 는 domain 하나씩: (1) 대상 배포의 live DDL 과 대조 → (2) rename changeset.
한꺼번에 내지 않는다.

## 6. 기능 flag 뒤의 table (I17)

기능이 꺼질 수 있어도 그 table 의 changeset 에 `context` gating 을 걸지 않는다. schema 검증이 flag 와 무관하게
모든 entity 를 본다.

## 7. quring-agent 의 changeset — 배포 하나에서는 더하기만 (I22)

changelog 는 `quvi-agent/src/main/resources/db/changelog/` 다. 새 버전이 뜨며 스키마를 바꾸는 동안 옛 버전이 같은 DB 에서 돌고,
되돌리면 옛 버전이 바뀐 스키마 위에 다시 뜬다. column 을 바꾸는 일은 배포 둘로 나눈다:

1. **더한다** — 새 column 을 비울 수 있게(또는 기본값과 함께) 더하고 값을 옮긴다. 새 버전은 새 column 을 읽고 **옛 column 에도 계속
   쓴다** — 옛 버전이 그것을 읽는다. 옛 column 이 NOT NULL 이면 더더욱 비워 둘 수 없다.
2. **없앤다** — 옛 column 을 매핑에서도 뺀 버전이 배포되고, 도는 버전과 되돌릴 버전이 모두 그것을 쓰지 않게 된 다음 배포. 그 changeSet 안에
   근거를 적는다: `<!-- schema-overlap: <언제부터 어느 버전도 쓰지 않는지> -->`

DB 에 저장하는 enum 의 새 값(이나 옛 버전이 거절하는 JSON 모양)도 같다(I23) — 옛 버전은 모르는 값이 든 행을 읽지 못한다. 읽을 줄 아는
버전을 먼저 배포하고 적는 것은 다음 배포부터다.

`python3 script/check_schema_overlap.py` 가 change 의 종류를 보고, PR check 가 `script/schema_overlap_boot.sh` 로 직전 이미지를 새 스키마에
띄워 본다.

## 8. 끝나면

1. `cd quvi-data && mvn test` — `IdentifierNamingConventionTest`·`LiquibaseChangelogTest`·
   `EntitySchemaCoherenceTest` 가 여기서 걸린다.
