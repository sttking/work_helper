# quvi Proxy Gateway 연동 가이드 — 입·출력 JSON (고객사용)

> **대상**: quvi가 자연어→SQL 결과를 얻기 위해 호출하는 **proxy gateway(HTTP)를 제공**하는
> 고객사 개발자. quvi는 base URL 뒤에 기능별 경로를 붙여 호출한다 — 완성된 SQL을 실행(`/sql`
> POST), 스키마 조회(`/schema` GET), Pipeline이 실을 값의 암호화(`/encrypt` POST — **암호화해 싣는 Pipeline이
> 이 gateway를 쓸 때만 필요하다**, §1.5), 그리고 실행계획 조회(`/explain` POST — **현재 quvi가 호출하지 않으며
> 구현하지 않아도 된다**, §1.3). 당신은 각 요청을 자기 환경에서
> 처리(또는 view function으로 rewrite 후 실행)해 결과를 **정해진 JSON**으로 돌려준다.
>
> **이 문서가 정의하는 것**: (1) quvi가 보내는 **요청 JSON·헤더**, (2) 당신이 돌려줘야 하는
> **응답 JSON**, (3) **타입 토큰**과 **값 인코딩** 규칙, (4) 0행·에러·introspection·타임아웃 처리,
> (5) 복사해서 시작할 **완전한 예제**와 **자주 틀리는 것** 체크리스트.
>
> **적용 범위**: quvi 가 당신의 엔드포인트로 outbound HTTP 를 거는 방식 하나뿐이다. 연결의 transport
> 값으로는 `PROXY` 라고 부르며(옛 이름 `CUSTOM` — 2026-08 개명), quvi 가 직접 붙지 않는 모든 경로가
> 여기로 들어온다. 반대 방향(quvi 가 인바운드를 listen)은 제공하지 않는다.
>
> **정본**: 이 문서는 고객사 배포용 파생본이다. 규범적 계약의 정본은 `docs/spec/proxy.md`
> §4, 결정 서사는 ADR 0046. 세부가 어긋나면 spec/코드가 이긴다.

---

## 0. 한눈에

quvi는 연결 설정의 `host`(+`port`)를 **base URL**로 삼아, 뒤에 **기능별 경로**를 붙여 4가지를 호출한다.
(host에 공통 prefix를 포함시켜 등록할 수 있고, 그 경우 아래 경로가 그 뒤에 붙는다.)

| 기능 | 메서드 | 엔드포인트 | 요청 본문 |
|---|---|---|---|
| **SQL 실행** | POST | `{base}/sql` | `{"sql", "workflowId", "userId", "params"}` |
| **실행계획(plan)** *(구현 불필요 — §1.3)* | POST | `{base}/explain` | `{"explain", "workflowId", "userId"}` |
| **스키마 조회** | GET | `{base}/schema/tables[?schema=]`, `{base}/schema/table/{tableName}[?schema=]` | (본문 없음, 경로/쿼리로) |
| **값 암호화** *(암호화해 싣는 Pipeline이 쓸 때만 — §1.5)* | POST | `{base}/encrypt` | `{"keyName", "values", "workflowId", "userId"}` |

- **공통 응답**: 네 엔드포인트 모두 **컬럼 헤더 1회 + 위치 기반 행 배열**
  `{"success", "columns", "rows", "meta", "error"}`. row마다 컬럼명을 반복하는 `[{컬럼:값}]` 형태가 **아니다**.
- **공통 헤더**: `Authorization`(연결 설정의 인증 비밀 값 그대로), `X-API-User`(사용자 ID, 선택). `Content-Type: application/json`.
- **핵심 3규칙**(모든 엔드포인트):
  1. `columns[]`는 **0행이어도 반드시** 싣는다.
  2. `DECIMAL` 컬럼은 `precision`·`scale`이 **필수**이고, 값은 **문자열**로 싣는다(정밀도 보존).
  3. 쿼리 실패는 **HTTP 200 + `{"success": false, "error": ...}`** 로 알린다(4xx/5xx 아님).
- **`/schema`만 하위호환 예외**: quvi는 구(舊) v3.0 응답 포맷(`{"success", "message", "data": [{...}]}`)도
  한시적으로 받아준다. **신규 구현은 위 공통 응답(columns+rows)을 쓰라** — 레거시 수용은 종료 예정이다.

---

## 1. 요청 — quvi → gateway

### 1.1 HTTP (네 엔드포인트 공통)

- **base URL**: quvi가 연결 설정의 `host`(+`port`)를 base로 삼아 뒤에 `/sql`·`/explain`·`/schema/...`·`/encrypt`를
  붙인다. host에 공통 path prefix를 포함시켜 등록할 수 있다(예: `https://gw.example.com/api/v1/query`
  → quvi가 `.../api/v1/query/sql` 호출). `Content-Type: application/json`.
- **헤더** (네 엔드포인트 동일):

| 헤더 | 값 | 비고 |
|---|---|---|
| `Authorization` | 연결 설정의 인증 비밀 값을 **그대로** | quvi는 `Bearer ` 같은 접두사를 임의로 붙이지 않는다. 필요하면 등록 값에 직접 포함(예: `Bearer eyJ...`). 값이 없으면 헤더 생략 |
| `X-API-User` | 연결 설정의 사용자 ID | 값이 있을 때만 추가 |

인증 스킴(JWT·HMAC·basic·mTLS 등)은 **당신의 자유**다. quvi는 위 헤더를 운반만 하고 해석하지 않는다.

### 1.2 `POST {base}/sql` — SQL 실행 요청 본문

```json
{
  "sql": "SELECT dept_nm, SUM(amount) AS amount FROM sales WHERE yyyymm = '202606' GROUP BY dept_nm",
  "workflowId": "wf-8f3a...",
  "userId": "user-123",
  "params": null
}
```

| 필드 | 타입 | 의미 |
|---|---|---|
| `sql` | string | **실행할 SQL**. quvi가 호출 전에 식별자·리터럴을 모두 인라인한다 — **bind parameter/placeholder를 보내지 않는다.** 항상 **단일 조회문(SELECT/WITH)** 이며 read-only다 |
| `workflowId` | string \| null | 실행 하나를 가리키는 추적용 식별자. 감사·rate limit·디버깅에 자유롭게 쓰거나 무시해도 되며, 어떤 권한도 정하지 않는다 |
| `userId` | string \| null | **실행 주체** — 이 SQL을 누구의 권한으로 실행할지 가리킨다. 사람이 일으킨 질의면 그 사람, 시스템이 구성한 실행이면 그 책임자로, quvi는 항상 사람을 채워 보낸다. 당신은 이 값으로 role·권한 컨텍스트를 고른다. **무시하면 문장이 다른 권한으로 실행된다** |
| `params` | object \| null | 게이트웨이에 주는 추가 지시. 키는 **`decrypt` 하나**(§1.2.1)이며, 풀어야 할 컬럼이 없으면 빈 객체가 아니라 **`null`** 로 보낸다. 암호화 컬럼을 쓰는 배포에서는 `null`이 아닐 수 있으니 **무시하면 안 된다** |

응답은 §2의 공통 응답(columns+rows)이다.

#### 1.2.1 암호화 컬럼 — 조건 토큰과 `params.decrypt`

정본 DB가 일부 컬럼을 암호화해 두는 배포용이다. **키와 암·복호화 로직은 전부 당신(gateway)의 몫**이고, quvi는
"이 자리의 값을 이 이름으로 암호화하라 / 이 컬럼을 이 이름으로 복호화하라"는 표시만 한다. 표시는 Semantic
Layer 요소에 적힌 Encryption Key Name(조건 방향)과 Decryption Key Name(출력 방향)에서 오며, **PROXY DB
Source 에서만** 붙는다. 이름의 문법은 당신 환경이 정하고 quvi는 해석하지 않는다. 암호화 컬럼이 없는 배포는
이 절을 무시해도 된다(`params`는 `null`, `sql`에 토큰 없음).

**(1) 조건 값 — `sql` 안의 토큰.** `WHERE`·`HAVING`·`JOIN ON`·`CASE WHEN` 의 암호화 컬럼 비교 값
(`=`, `!=`, 문자열 `IN`)은 **따옴표로 감싼 토큰**으로 온다.

```sql
SELECT acct_nm FROM account WHERE enc_acct_no = '{{enc.account.enc_acct_no:123-456}}'
```

- 형식은 `'{{enc.<Encryption Key Name>:<값>}}'`. **따옴표는 이미 토큰에 들어 있으니 당신이 더 붙이지 않는다.**
- 이름에 점이 들어갈 수 있으므로(`order.acno`) 이름과 값은 **첫 번째 콜론**에서 가른다. 값 속 콜론은 값의 일부다.
- 접근 규칙 placeholder `{{VAR}}`(따옴표 없음)와는 따옴표 유무로 구분한다.
- 토큰을 암호화 값으로 바꾸지 않고 DB에 넘기면 평문과 암호문을 비교해 **오류 없이 0행**이 나온다.

**(2) 결과 컬럼 — `params.decrypt`.** 조회 결과에 암호화 컬럼이 나가면 풀어야 할 컬럼 목록이 온다.

```json
"params": { "decrypt": { "columns": [
  { "index": 0, "resultColumn": "계좌번호", "sourceColumn": "enc_acct_no", "decryptKeyName": "account.enc_acct_no" }
]}}
```

| 키 | 의미 |
|---|---|
| `index` | 결과 컬럼의 0 기반 위치. **`SELECT *`·`t.*` 가 있으면 키 자체가 없다**(null 이 아니라 부재) |
| `resultColumn` | 결과에서의 컬럼 이름(별칭이 있으면 별칭) |
| `sourceColumn` | 원래 물리 컬럼 |
| `decryptKeyName` | 그 컬럼의 Decryption Key Name. 복호화 모듈에 **그대로** 넘기면 된다 |

- `index`가 없는 항목은 `resultColumn`(이름)으로 결과 컬럼을 찾아 맞춘다. 별(`*`)이 몇 컬럼으로 펼쳐지는지는
  당신 DDL의 일이라 quvi가 위치를 셀 수 없기 때문이다.
- 같은 컬럼을 별칭을 달리해 두 번 고르면 별칭마다 항목이 하나씩 온다.
- 함수를 씌운 컬럼(`NVL(enc, '없음')`, `SUBSTR(enc, …)` 등)도 값이 결과 셀로 흐르면 목록에 들어 있다. 풀 수
  없는 셀은 **암호문을 그대로 내보내지 말고 `success:false`로 알리는 것**이 당신 몫이다.
- 응답 형식은 §2 그대로이며, 복호화한 값을 `columns`/`rows`에 실어 돌려준다.

> **`params`를 무시하는 gateway는 암호화 컬럼을 암호문 그대로 사용자 화면에 낸다 — 오류 없이.**

> **SQL은 그대로 실행 가능한 완성문이다.** 파싱해서 재조립할 필요가 없다. 당신 환경이 생 SQL이 아니라
> view function만 허용한다면, 그 rewrite(테이블→함수, 식별자 매핑 등)는 **당신의 비즈니스 로직**이며
> quvi는 관여하지 않는다.

### 1.3 `POST {base}/explain` — 실행 계획(plan) 조회

> ⚠️ **현재 quvi는 이 엔드포인트를 호출하지 않는다 — 구현하지 않아도 된다.** 실행계획을 쓰던 기능이
> 그 신호를 더는 입력으로 받지 않기로 바뀌었다. 계약은 나중을 위해 남겨 둔 것이고, 이미 구현했다면
> 그대로 두어도 무해하다(호출이 오지 않는다).

실제 결과가 아니라 **plan 행**을 돌려주는 경로다.

```json
{
  "explain": "SELECT dept_nm, SUM(amount) AS amount FROM sales WHERE yyyymm = '202606' GROUP BY dept_nm",
  "workflowId": null,
  "userId": null
}
```

| 필드 | 타입 | 의미 |
|---|---|---|
| `explain` | string | **plan을 뽑을 SQL**(`sql`이 아니라 `explain` 키). `/sql`과 동일하게 이미 완성된 SQL이다 |
| `workflowId`/`userId` | — | `/sql`과 동일(대개 null). `params`는 없다 — 복호화할 결과 컬럼이 plan 행에는 없다 |

- **당신이 할 일**: 이 SQL을 당신 DB의 `EXPLAIN`(Oracle이면 `EXPLAIN PLAN` + `PLAN_TABLE` 조회,
  PostgreSQL이면 `EXPLAIN (FORMAT JSON)`)으로 돌려 그 **plan 출력을 §2 공통 응답(columns+rows)** 으로
  싣는다. 행 모양은 **당신 DB의 native EXPLAIN 그대로**면 된다 — quvi가 dialect별로 파싱한다.
- **Oracle 예 (plan_table 투영)**:

```json
{
  "success": true,
  "columns": [
    { "name": "id", "type": "INTEGER" }, { "name": "parent_id", "type": "INTEGER" },
    { "name": "operation", "type": "VARCHAR" }, { "name": "options", "type": "VARCHAR" },
    { "name": "object_name", "type": "VARCHAR" }, { "name": "cardinality", "type": "BIGINT" },
    { "name": "cost", "type": "BIGINT" }
  ],
  "rows": [
    [0, null, "SELECT STATEMENT", null, null, 12, 45],
    [1, 0, "SORT", "GROUP BY", null, 12, 45],
    [2, 1, "TABLE ACCESS", "FULL", "SALES", 8500, 42]
  ],
  "meta": null, "error": null
}
```

- **PostgreSQL 예 (단일 `QUERY PLAN` 텍스트)**:

```json
{
  "success": true,
  "columns": [ { "name": "QUERY PLAN", "type": "VARCHAR" } ],
  "rows": [
    ["[{\"Plan\":{\"Node Type\":\"Aggregate\",\"Strategy\":\"Sorted\",\"Plan Rows\":12,\"Total Cost\":45.0,\"Plans\":[{\"Node Type\":\"Seq Scan\",\"Relation Name\":\"sales\",\"Plan Rows\":8500,\"Total Cost\":42.0}]}}]"]
  ],
  "meta": null, "error": null
}
```

### 1.4 `GET {base}/schema/...` — 스키마 조회 (introspection)

quvi가 테이블/컬럼 목록을 얻는 경로다. **SQL을 보내지 않는다** — 전용 REST 경로를 GET으로 호출하고,
당신은 당신 카탈로그(당신 DB의 dialect에 맞게)에서 메타데이터를 뽑아 돌려준다.

| 요청 | 의미 |
|---|---|
| `GET {base}/schema/tables[?schema={schema}]` | 테이블/뷰(및 함수) 목록. `schema` 미지정 시 전체 |
| `GET {base}/schema/table/{tableName}[?schema={schema}]` | 한 테이블의 컬럼 메타 |

- **응답 (권장 = 공통 응답)**: §2의 `{success, columns, rows, ...}`. 컬럼 **이름**으로 아래 필드를 실어라
  (대소문자 무관, 순서 자유):
  - `/schema/tables`: `table_name`, `table_schema`, `table_type`, `table_remarks`
  - `/schema/table/{tableName}`: `column_name`, `data_type`, `is_nullable`, `ordinal_position`,
    `column_default`, `character_maximum_length`, `numeric_precision`, `numeric_scale`, `column_remarks`
  - 코멘트(`*_remarks`)는 행에 인라인으로 싣는다(별도 호출 없음). 값은 없으면 `null`.
- **값 규약**: `is_nullable` = `"YES"`/`"NO"` 문자열. `data_type` = 소스 DB의 타입명 문자열(예: `VARCHAR2`,
  `NUMBER`, `TIMESTAMP` — quvi가 내부 타입으로 매핑). `ordinal_position`·`character_maximum_length`·
  `numeric_precision`·`numeric_scale` = 정수 또는 `null`. (carrier로 보낼 때 이 메타 컬럼의 `type`은
  대개 `VARCHAR`/`INTEGER`면 충분 — quvi는 §3의 타입 토큰이 아니라 **필드 이름**으로 해석한다.)
- **하위호환**: quvi는 구 v3.0 포맷 `{"success", "message", "data": [{"table_name": ..., ...}]}`
  (row-object 리스트, 같은 필드 이름)도 한시적으로 받아준다. **신규 구현은 위 공통 응답을 쓰라** —
  레거시 수용은 종료 예정이다.
- `information_schema`를 직접 노출하지 않는 환경이면, 이 REST 응답을 당신 카탈로그로 채우는 것도 당신 몫이다.

### 1.5 `POST {base}/encrypt` — Pipeline이 실을 값의 암호화

> **암호화해 싣는 컬럼이 있는 Pipeline이 이 gateway를 고른 배포에서만 필요하다.** 그런 Pipeline이 없으면
> 구현하지 않아도 된다. 구현하지 않은 gateway를 Pipeline이 고르면 **그 Pipeline의 실행이 실패한다.**

quvi가 Pipeline으로 데이터를 실을 때, 암호화해 싣기로 정한 컬럼의 **값만** 보내 암호문을 돌려받는 경로다.
**SQL을 보내지 않으며, 당신은 아무것도 DB에 쓰지 않는다** — 돌려받은 값은 quvi가 대상 DB에 직접 싣는다.

```json
{
  "keyName": "account.enc_acct_no",
  "values": ["123-456", null, "789-012"],
  "workflowId": "wf-8f3a...",
  "userId": "user-123"
}
```

| 필드 | 타입 | 의미 |
|---|---|---|
| `keyName` | string | 그 컬럼의 Encryption Key Name. 암호화 모듈에 **그대로** 넘기면 된다(§1.2.1의 토큰에 오는 이름과 같은 체계). quvi는 해석하지 않는다 |
| `values` | array (string \| null) | 암호화할 평문 값들(텍스트 형태). 한 요청의 값은 모두 같은 `keyName`이다 |
| `workflowId`/`userId` | string \| null | `/sql`과 동일 — 이 값들을 싣는 실행의 식별자와 실행 주체 |

응답은 §2의 공통 응답이며, **컬럼은 하나**(이름은 자유), **행은 보낸 값마다 정확히 하나씩, 보낸 순서대로** 싣는다.

```json
{
  "success": true,
  "columns": [ { "name": "value", "type": "VARCHAR" } ],
  "rows": [ ["q8Zk1f..."], [null], ["Xw03bd..."] ],
  "meta": null,
  "error": null
}
```

- 각 셀은 암호문 **문자열**이다. 암호문이 이진이면 base64 등 문자열로 바꾸고 `type`은 `VARCHAR`로 보낸다
  (`BINARY`/`BLOB`으로 선언하면 quvi가 이진 값으로 복원해 **응답을 거부**한다).
- **`null`은 보낸 값이 `null`인 자리에만** 싣는다. 그 행을 빼면 안 된다.
- 행 수가 보낸 값 수와 다르거나 셀이 문자열도 `null`도 아니면 quvi가 **응답을 거부**한다. 앞 행만 잘라서 주지 말라.
- 암호화하지 못한 값이 하나라도 있으면 평문이나 `null`로 채우지 말고 **`success:false`로 알려라**(§5.1).

---

## 2. 응답 — gateway → quvi

### 2.1 봉투(envelope)

```json
{
  "success": true,
  "columns": [ ... ],
  "rows":    [ ... ],
  "meta":    null,
  "error":   null
}
```

| 필드 | 타입 | 의미 |
|---|---|---|
| `success` | boolean | 실행 성공 여부 |
| `columns` | array | **컬럼 헤더**(§2.2). `success=true`면 **필수**, 0행이어도 필수 |
| `rows` | array \| null | **위치 기반 행 배열**(§2.3). `null`이면 빈 결과로 간주 |
| `meta` | object \| null | 부가 정보 슬롯. quvi가 읽는 키는 **`typeVocabulary`**(§3.4)와 **`truncated`**(§5.4) 둘 — 그 외는 무시. 생략(`null`) 가능 |
| `error` | string \| null | `success=false`일 때의 에러 메시지 |

### 2.2 `columns` — 컬럼 헤더 (한 번만)

```json
"columns": [
  { "name": "dept_nm", "type": "VARCHAR" },
  { "name": "amount",  "type": "DECIMAL", "precision": 18, "scale": 2 },
  { "name": "closed_at","type": "TIMESTAMP" }
]
```

| 키 | 타입 | 규칙 |
|---|---|---|
| `name` | string | 컬럼 이름. 중복 이름 허용(순서로 구분) |
| `type` | string \| int | **§3의 19개 토큰** / **`java.sql.Types` 숫자 코드** / **`Types` 상수 이름** 중 아무거나(대소문자 무관). 벤더 원문(`VARCHAR2` 등)/부분 문자열 금지 |
| `precision` | int | **`DECIMAL`일 때만 필수.** 그 외 타입에선 생략/`null` |
| `scale` | int | **`DECIMAL`일 때만 필수.** 그 외 타입에선 생략/`null` |

- **`columns`의 순서 = `rows`의 원소 순서**다.
- **0행이어도 `columns`는 실어야 한다**(`"rows": []`). "결과가 비었다"와 "스키마를 모른다"는 다르다 —
  quvi에는 결과가 비어도 스키마만 소비하는 경로가 있어 여기에 의존한다. `columns`가 없으면 quvi가
  **응답을 거부**한다.

### 2.3 `rows` — 위치 기반 행 배열

```json
"rows": [
  ["영업1팀", "1234567.89", "2026-07-01T09:30:00"],
  ["영업2팀", null,          "2026-07-02T14:05:00"]
]
```

- 각 행은 **`columns` 인덱스에 정렬된 배열**이다. row-object(`{"dept_nm": ...}`)로 보내지 **않는다.**
- **`null`은 자리를 지킨다** — 값이 없다고 원소를 생략하면 안 된다(배열 길이 = 컬럼 수).

---

## 3. 타입 어휘 — 세 가지 표기법 중 아무거나

`columns[].type`은 **아래 셋 중 아무 형태로나** 보낼 수 있다. 셋 다 정식이며 quvi가 동등하게 해석한다.

**형태 (1) — 토큰 문자열** (아래 **19개**):

```
BOOLEAN · TINYINT · SMALLINT · INTEGER · BIGINT · DECIMAL · REAL · DOUBLE ·
CHAR · VARCHAR · CLOB · BINARY · BLOB ·
DATE · TIME · TIME_TZ · TIMESTAMP · TIMESTAMP_TZ · OTHER
```

**형태 (2) — `java.sql.Types` 숫자 코드** (JSON number, §3.1 표의 왼쪽 열):

```json
{ "name": "closed_at", "type": 93 }      ← 93 = Types.TIMESTAMP, "TIMESTAMP" 과 동등
```

**형태 (3) — `java.sql.Types` 상수 *이름*** (§3.2):

```json
{ "name": "closed_at", "type": "TIMESTAMP_WITH_TIMEZONE" }   ← 2014 · "TIMESTAMP_TZ" 와 동등
```

셋 중 어느 것도 아닌 값(벤더 원문명 `VARCHAR2`, 부분 문자열 등)을 보내면 quvi가 `WARN` 로그를 남기고
`OTHER`로 취급한다(적재 시 텍스트로 접힘). 응답 자체를 거부하지는 않지만 **타입이 소실된다.**

`type`은 **소스 result-set이 말한 타입**을 담는다(표시용 라벨이 아니다). 표현할 수 없는 벤더 고유
타입은 `OTHER`로 보낸다.

### 3.1 JDBC 기반 gateway라면 (`java.sql.Types`)

당신의 gateway가 JDBC로 SQL을 실행한다면 **`getColumnType()` 숫자를 그대로 싣는 것이 가장 간단하다** —
매핑표를 직접 구현할 필요가 없다.

```java
col.put("type", rsmd.getColumnType(i));    // 끝. 변환 불필요
```

⚠️ **음수 코드도 그대로 보내라** (`BIT`=-7, `TINYINT`=-6, `BIGINT`=-5, `NCHAR`=-15, `NVARCHAR`=-9,
`LONGNVARCHAR`=-16 …). 부호를 떼면 절반이 다른 타입으로 오분류된다.

사람이 읽기 좋은 형태를 원하면 아래 표대로 토큰으로 옮겨도 되고(형태 1), `Types` 상수 이름을 그대로
써도 된다(형태 3 — §3.2). **셋 다 결과가 같다.**

⚠️ 단 `getColumnType()`(숫자·이름)을 쓰고 **`getColumnTypeName()`(벤더 원문 문자열, `VARCHAR2`/
`NUMBER` 등)은 쓰지 말 것** — 벤더 원문명은 계약 밖이며 `OTHER`로 접힌다.

| `java.sql.Types` | 토큰 |
|---|---|
| `BIT`, `BOOLEAN` | `BOOLEAN` |
| `TINYINT` | `TINYINT` |
| `SMALLINT` | `SMALLINT` |
| `INTEGER` | `INTEGER` |
| `BIGINT` | `BIGINT` |
| `REAL` | `REAL` (32-bit) |
| `FLOAT`, `DOUBLE` | `DOUBLE` (64-bit) — ⚠️ **JDBC의 `FLOAT`는 64-bit**다. 32-bit는 `REAL` |
| `DECIMAL`, `NUMERIC` | `DECIMAL` (+ `precision`/`scale`) |
| `CHAR`, `NCHAR` | `CHAR` |
| `VARCHAR`, `LONGVARCHAR`, `NVARCHAR`, `LONGNVARCHAR` | `VARCHAR` |
| `CLOB`, `NCLOB` | `CLOB` |
| `BINARY`, `VARBINARY`, `LONGVARBINARY` | `BINARY` |
| `BLOB` | `BLOB` |
| `DATE` | `DATE` |
| `TIME` | `TIME` |
| `TIME_WITH_TIMEZONE` | `TIME_TZ` |
| `TIMESTAMP` | `TIMESTAMP` |
| `TIMESTAMP_WITH_TIMEZONE` | `TIMESTAMP_TZ` |
| `ARRAY`, `STRUCT`, 그 외 | `OTHER` (내용을 살리려면 `VARCHAR` + JSON 문자열 권장) |

### 3.2 `java.sql.Types` 상수 이름을 그대로 써도 된다 (형태 3)

**`TIMESTAMP_WITH_TIMEZONE` 처럼 JDBC 상수 이름을 문자열로 그대로 실어도 된다.** 숫자 코드와 **같은
신호의 다른 표기법**이므로 quvi가 동일하게 해석한다 — 변환표를 만들 필요가 없다.

```json
{ "name": "closed_at", "type": "TIMESTAMP_WITH_TIMEZONE" }   ← OK
{ "name": "closed_at", "type": 2014 }                        ← 위와 동일
{ "name": "closed_at", "type": "TIMESTAMP_TZ" }              ← 위와 동일
```

배경을 알아두면 좋은 것: **§3의 19개 토큰은 JDBC 표준이 아니라 이 명세가 정한 목록이다.** JDBC 이름을
거의 빌려왔지만(19개 중 17개는 철자가 같다) 둘은 이름을 줄였고(`TIME_WITH_TIMEZONE`→`TIME_TZ`,
`TIMESTAMP_WITH_TIMEZONE`→`TIMESTAMP_TZ`), 몇 개는 비슷한 것끼리 접어서 목록에서 뺐다. **어느 쪽 이름을
쓰든 결과가 같으므로 신경 쓰지 않아도 된다.** 다만 접히는 타입은 **구분이 사라진다**는 점만 알아둘 것:

| 보낸 JDBC 이름 | quvi가 기록하는 타입 | 비고 |
|---|---|---|
| `NUMERIC` | `DECIMAL` | `precision`/`scale` 필수는 동일 |
| `FLOAT` | `DOUBLE` | ⚠️ JDBC `FLOAT`는 64-bit. 32-bit는 `REAL` |
| `NCHAR` / `NVARCHAR` / `LONGVARCHAR` / `LONGNVARCHAR` | `CHAR` / `VARCHAR` | 유니코드 여부는 기록되지 않음 |
| `NCLOB` | `CLOB` | |
| `BIT` | `BOOLEAN` | |
| `VARBINARY`, `LONGVARBINARY` | `BINARY` | |
| `ARRAY`, `STRUCT`, `ROWID`, `SQLXML`, 그 외 | `OTHER` | 내용을 살리려면 `VARCHAR` + JSON 문자열 권장 |

**정리 — 넷 중 아무거나 하면 된다:**

1. `getColumnType()` **숫자**를 그대로 싣는다 ← 가장 간단
2. `Types` 상수 **이름**을 그대로 싣는다
3. §3.1 표대로 **19개 토큰**으로 옮긴다
4. §3.3 논리 종류로 고른다 (JDBC를 안 쓰는 gateway)

**권하지 않는 것**: `getColumnTypeName()`이 돌려주는 **벤더 원문명**(`VARCHAR2`, `INT4`, `TINYTEXT` …)을
싣는 것. quvi가 주요 DB 제품에 대해 알아듣기는 하지만(§3.4), 제품마다 이름이 달라 표에 없으면 `OTHER`로
접혀 **타입이 소실된다.** 위 넷 중 하나가 항상 더 안전하다.

### 3.4 벤더 원문명을 보낼 수밖에 없다면 — `meta.typeVocabulary`

기존 gateway가 이미 `getColumnTypeName()` 값을 싣고 있어 바꾸기 어렵다면, **응답에 어휘를 선언**하라.

```json
{
  "success": true,
  "meta": { "typeVocabulary": "native" },
  "columns": [ { "name": "reg_dt", "type": "DATE" } ],
  "rows": [ ["2026-06-16 09:00:00.0"] ]
}
```

값은 **둘 중 하나**다:

| 값 | 뜻 |
|---|---|
| `"native"` | 내 DB가 쓰는 **원래 이름**을 그대로 복사해 보냈다 |
| `"carrier"` | **표준 어휘**를 썼다 — §3의 19개 토큰이든 `java.sql.Types` 이름·숫자든 |

(`"jdbc"` 라고 보내도 `"carrier"` 와 동일하게 처리한다. 둘을 나눠도 결과가 달라지는 경우가 없어
한 값으로 묶었다.)

⚠️ **왜 필요한가**: 벤더 원문명 중에는 §3의 토큰과 **철자가 같은데 뜻이 다른** 것이 있다. 이건 선언이
없으면 quvi가 원리적으로 가를 수 없다.

| DBMS | 보낸 값 | `"native"` 선언 시 | 선언 없을 때 |
|---|---|---|---|
| SQL Server | `TIMESTAMP` | **행 버전 바이너리**(시각 아님) | 시각으로 읽음 ← 틀림 |
| BigQuery / Databricks | `TIMESTAMP` | UTC instant (`TIMESTAMP_TZ`) | TZ 없는 시각으로 읽음 |
| MySQL | `BLOB` | `BINARY` | `BLOB` |
| Snowflake | `REAL` | 64-bit (`DOUBLE`) | 32-bit로 읽음 |

`"native"` 가 아니면 사실상 선언이 필요 없다 — 표준 어휘는 선언 없이도 정확히 읽힌다.
**이 필드는 실질적으로 "나 원문 이름 썼어요"를 알리는 용도다.**

선언이 없으면 quvi는 **§3의 토큰 해석을 우선**한다(계약을 지킨 gateway를 깨뜨리지 않기 위해).
즉 위 표의 오른쪽 열이 되며, SQL Server `TIMESTAMP` 는 값 파싱에서 실패한다.

> Oracle `DATE`만 예외로 선언 없이도 시각 포함(`TIMESTAMP`)으로 읽는다 — Oracle에는 날짜-only 타입이
> 아예 없어 두 해석이 충돌할 수 없기 때문이다.

📌 **다시 말하지만 숫자 코드를 보내면 이 문제가 통째로 사라진다.** 숫자는 모호할 수 없다.

### 3.3 논리 종류로 고르는 경우 (JDBC를 안 쓰는 gateway)

| 값의 종류 | 토큰 | 값 인코딩(§4) |
|---|---|---|
| 참/거짓 | `BOOLEAN` | JSON `true`/`false` |
| 정수(±2^31 이내) | `INTEGER` | JSON 숫자 |
| 큰 정수 | `BIGINT` | JSON 숫자 |
| 소수부 있는 수치·금액 | `DECIMAL` (+ precision/scale) | **문자열** |
| 근사 실수 | `DOUBLE` | JSON 숫자 |
| 문자열 | `VARCHAR` | JSON 문자열 |
| 날짜 | `DATE` | 문자열 `"YYYY-MM-DD"` |
| 시각 | `TIME` | 문자열 `"HH:MM:SS"` |
| 타임스탬프 | `TIMESTAMP` | 문자열 `"YYYY-MM-DDTHH:MM:SS"` |
| TZ 포함 타임스탬프 | `TIMESTAMP_TZ` | 문자열 `"YYYY-MM-DDTHH:MM:SS+09:00"` |
| 이진 데이터 | `BLOB` | **base64** 문자열 |
| 모르겠으면 | `VARCHAR` | 값을 문자열로 (안전한 기본값) |

---

## 4. 값 인코딩 — 정밀도의 실체

quvi는 **헤더 타입을 보고** 각 셀 값을 복원한다. 타입별로 아래 형식을 **정확히** 지켜야 한다.

| 헤더 타입 | JSON에 싣는 형식 | quvi가 복원하는 것 |
|---|---|---|
| `DECIMAL` | **문자열** `"1234567.89"` | `BigDecimal` |
| `DATE` | 문자열 `"2026-07-01"` | `java.sql.Date` |
| `TIME` | 문자열 `"09:30:00"` | `java.sql.Time` |
| `TIMESTAMP` | 문자열 `"2026-07-01T09:30:00"` (**'T' 구분자 권장**) | `java.sql.Timestamp` |
| `TIME_TZ` | 문자열 `"09:30:00+09:00"` | `OffsetTime` |
| `TIMESTAMP_TZ` | 문자열 `"2026-07-01T09:30:00+09:00"` | `OffsetDateTime` |
| `BINARY`, `BLOB` | **base64** 문자열 | `byte[]` |
| `BOOLEAN` | JSON `true`/`false` | Boolean |
| `TINYINT`~`BIGINT` (정수) | JSON 숫자 | 정수 |
| `REAL`, `DOUBLE` | JSON 숫자 | 실수 |
| `CHAR`, `VARCHAR`, `CLOB`, `OTHER` | JSON 문자열 | 문자열 |

> **`TIMESTAMP`는 날짜와 시각 사이에 `T`를 넣는 ISO-8601 형식이 정본이다** (`"2026-07-01T09:30:00"`).
> 다만 quvi는 **공백 구분자**(`"2026-07-01 09:30:00"`, `"2026-07-01 09:30:00.0"` — Java
> `Timestamp.toString()` 이나 대부분의 DB 클라이언트가 뱉는 형태)도 받아서 `T`로 정규화한다.
> `TIMESTAMP`인데 날짜만(`"2026-07-01"`) 오면 자정(`T00:00:00`)을 보충한다. 새로 만드는 gateway는
> ISO 형식으로 보내라 — 공백 수용은 관용이지 목표 형식이 아니다.

### 4.1 `DECIMAL`은 반드시 문자열 + precision/scale

- **`DECIMAL`을 JSON 숫자로 실으면 안 된다.** JSON에는 decimal 타입이 없어 받는 쪽이 double로 파싱하며
  정밀도가 소실된다(gateway가 JavaScript라면 직렬화 전에 이미 깨진다). **문자열 + 헤더 타입 복원이
  정밀도를 지키는 유일한 경로다.**
- **`precision`/`scale`을 빠뜨리면 quvi가 그 응답을 거부한다.** 이유: precision 미상은 quvi 내부에서
  "Oracle의 정밀도 미지정 `NUMBER`(정수로 간주)"와 구분되지 않아, 소수부가 있는 금액 컬럼이 **정수로
  잘릴 위험**이 있다. 정밀도를 모르면 `DECIMAL` 대신 **`VARCHAR`로 선언하고 값을 문자열로** 보내라.

---

## 5. 에러 · 0행 · 타임아웃

### 5.1 쿼리 실패는 HTTP 200 + `success:false`

```json
{ "success": false, "error": "table SALES not found" }
```

- **쿼리 레벨 실패(문법 오류, 테이블 없음, 권한 거부 등)는 HTTP 200 본문에 `success:false` + `error`로
  담아라.** quvi는 그 `error` 문자열을 **사용자 화면까지 그대로 전파한다** — 앞에 quvi가 원인을 분류해
  붙인 한국어 안내 문장이 오고, 뒤에 당신의 원문이 괄호로 따라붙는다. 따라서 `error` 에는 원인을 특정할
  수 있는 문구를 담되, **내부 경로·호스트·자격증명 같은 정보는 넣지 말라** — 그대로 사용자에게 보인다.
- **HTTP 4xx/5xx는 전송/인프라 장애 신호로만 쓰라.** quvi는 비-2xx 응답을 "DB Proxy 호출 실패"로 처리한다.
  이때 응답 body 와 요청 URL 은 quvi 서버 로그와 quvi API 응답에 남지만, **사용자 화면에는 일반 오류
  문구만 나간다**(웹 계층이 5xx 응답 본문을 노출하지 않는다). 즉 당신이 담은 원인은 사용자에게 닿지
  못한다 — 원인을 보여주고 싶으면 위처럼 200 + `success:false` 로 담아야 한다.

### 5.2 0행

빈 결과라도 `columns`는 채우고 `rows`는 빈 배열로:

```json
{ "success": true, "columns": [ { "name": "dept_nm", "type": "VARCHAR" } ], "rows": [] }
```

### 5.3 타임아웃

quvi는 응답을 **기본 300초**까지 기다린다(배포별 조정 가능). 무거운 쿼리는 이 안에 끝나거나 gateway가
자체적으로 잘라 에러로 응답해야 한다.

### 5.4 행을 잘라서 줄 때 — `meta.truncated`

gateway가 자기 정책(행 수·크기 상한)으로 결과의 **앞 행만** 돌려준다면, 반드시 `meta.truncated: true`를 싣는다.

```json
{
  "success": true,
  "columns": [ { "name": "dept_nm", "type": "VARCHAR" } ],
  "rows": [ ["영업1팀"], ["영업2팀"] ],
  "meta": { "truncated": true },
  "error": null
}
```

- 뒤에 행이 없으면 `false`이거나 키를 생략한다. 키가 없으면 quvi는 **전체 결과**로 읽는다 — 표시 없이 자르면
  quvi가 받은 행 수를 전체 행 수로 센다.
- 뒤에 행이 더 있는지 어떻게 판단할지, 상한이 행 수인지 크기인지는 gateway가 정한다. quvi가 읽는 것은 `truncated` 하나다.
  Databricks SQL Statement Execution API 를 감싸는 gateway라면 그 응답의 `manifest.truncated`를 그대로 옮기면 된다.
- 0행에 붙인 `truncated: true`는 무시된다.
- 요청은 바뀌지 않는다. quvi가 뒤 구간을 원하면 같은 SQL 끝에 그 dialect의 page 조건을 붙여(붙일 수 없으면 감싸서) 다시
  보낸다. 받은 SQL을 그대로 실행하고, 상한과 `truncated`도 똑같이 적용한다.

```sql
SELECT … ORDER BY closed_at
OFFSET 1000 ROWS FETCH NEXT 1000 ROWS ONLY    -- Oracle·Tibero·Db2·MSSQL(정렬 있음)

SELECT … ORDER BY closed_at
LIMIT 1000 OFFSET 1000                        -- PostgreSQL·MySQL·BigQuery·Databricks 등
```

---

## 6. 완전한 예제 (`/sql`)

(`/explain` 요청·응답 예는 §1.3, `/schema` 는 §1.4 참조.)

**quvi → gateway**

```
POST https://gw.example.com/sql
Authorization: Bearer eyJ...        (연결 설정의 인증 비밀 값 그대로)
X-API-User: svc-quvi
Content-Type: application/json
```
```json
{
  "sql": "SELECT dept_nm, SUM(amount) AS amount, MAX(closed_at) AS closed_at FROM sales WHERE yyyymm = '202606' GROUP BY dept_nm ORDER BY dept_nm",
  "workflowId": "wf-8f3a2c",
  "userId": "user-123",
  "params": null
}
```

**gateway → quvi** (성공, 2행)

```json
{
  "success": true,
  "columns": [
    { "name": "dept_nm",   "type": "VARCHAR" },
    { "name": "amount",    "type": "DECIMAL", "precision": 18, "scale": 2 },
    { "name": "closed_at", "type": "TIMESTAMP" }
  ],
  "rows": [
    ["영업1팀", "1234567.89", "2026-07-01T09:30:00"],
    ["영업2팀", null,          "2026-07-02T14:05:00"]
  ],
  "meta": null,
  "error": null
}
```

---

## 7. 자주 틀리는 것 (체크리스트)

- [ ] `rows`를 **위치 배열**로 보냈는가? (`[["a", 1]]` ✓ / `[{"col":"a"}]` ✗)
- [ ] **0행에도 `columns`를** 실었는가?
- [ ] `DECIMAL`에 `precision`·`scale`을 넣었고, **값을 문자열**로 보냈는가? (JSON 숫자 ✗)
- [ ] 정밀도를 모르는 수치를 `DECIMAL`로 보내지 않았는가? (모르면 `VARCHAR`)
- [ ] `TIMESTAMP` 값에 **`T` 구분자**를 넣었는가? (`"...T09:30:00"`)
- [ ] `BINARY`/`BLOB`을 **base64 문자열**로 보냈는가?
- [ ] 각 행의 배열 길이 = 컬럼 수인가? **`null`도 자리**를 지키는가?
- [ ] 쿼리 실패를 **HTTP 200 + `success:false`** 로 보냈는가? (4xx/5xx ✗)
- [ ] (행을 잘라서 준다면) **`meta.truncated: true`** 를 실었는가? 표시 없이 앞 행만 주지 않았는가? (§5.4)
- [ ] `type` 값이 §3의 **19개 토큰** / **`java.sql.Types` 숫자 코드** / **`Types` 상수 이름** 중
      하나인가? (벤더 원문명 `VARCHAR2`/`NUMBER` ✗ — `getColumnTypeName()` 이 아니라 `getColumnType()`)
- [ ] 숫자 코드를 쓴다면 **음수 코드의 부호를 보존**했는가? (`BIGINT`=-5, `NVARCHAR`=-9 …)
- [ ] `/sql`·`/schema` **두 엔드포인트**를 각각 구현했는가? (`host`가 base, 뒤에 경로가 붙는다.
      `/explain`은 현재 호출되지 않으므로 필수가 아니다 — §1.3)
- [ ] (암호화해 싣는 Pipeline이 이 gateway를 쓴다면) **`/encrypt`까지 세 엔드포인트**를 구현했는가? 컬럼 하나에 보낸 값마다
      한 행씩 **보낸 순서대로** 싣고, `null`은 보낸 값이 `null`인 자리에만 실었는가? (§1.5)
- [ ] (`/explain`을 구현한다면) `sql`이 아니라 **`explain` 필드**로 받는가? plan 출력을 columns+rows로 실었는가?
- [ ] (암호화 컬럼을 쓴다면) `sql` 의 `'{{enc.<이름>:<값>}}'` 토큰을 첫 콜론에서 갈라 암호화해 **따옴표 안에** 되돌려 넣었는가? 따옴표를 더 붙이지 않았는가? (§1.2.1)
- [ ] (암호화 컬럼을 쓴다면) `params.decrypt.columns` 를 읽어 `index`(없으면 `resultColumn`) 위치의 값을 `decryptKeyName` 으로 복호화했는가? (`params` 무시 ✗)
- [ ] `/schema/tables`·`/schema/table/{name}`는 **GET**이고, 지정된 필드 이름(`table_name`/`column_name`…)을 실었는가?

---

## 부록 — 관련 문서

- 규범적 계약(정본): `docs/spec/proxy.md` §4.0(결과 표현) / §4.1 `/sql` · §4.2 `/explain` · §4.3 `/schema` · §4.6 `/encrypt`.
- 결정 서사: `docs/adr/0046-sql-result-carrier-source-type-and-custom-wire-cutover.md` (결정 F/G — 3 엔드포인트 분리·`/explain`).
- 참조 구현 코드는 제공하지 않는다. **본 문서가 gateway 작성의 출발점**이다 — §의 완전한 예제를
  복사해 시작하고, 자기 환경의 실행·인증·rewrite 로직만 채워 넣으면 된다.
  (종전 `reference/if_agent` 예시는 위 wire 로 갱신되지 못한 채 낡아 2026-07-27 삭제됐다.)
