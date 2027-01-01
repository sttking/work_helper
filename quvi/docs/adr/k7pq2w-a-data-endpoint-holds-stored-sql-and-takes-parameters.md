# k7pq2w. Data Endpoint 는 저장 SQL 을 들고 파라미터를 받는다 — 틀은 두고 값만 바꿔 다시 부른다 — Decision Record

> Date: 2026-10-31
> 영향 도메인: mcp_server_forward (§8a MSF-IR1·IR3·IR4·IR5·IR6, MSF-IR8 신설) · custom_report (CR-I3·CR-A5·Vocabulary)
> 관계: [r8t3wn](r8t3wn-report-surface-saves-queries-for-apps-outside-quvi.md) 의 결정 1(질의는 text_store 칸 하나)을 바꾼다 — 칸은
> 남고 SQL 은 저장 SQL 로 간다. r8t3wn 이 버린 "(나) 보고서 dataset 에 매단다" 와는 다르다: 분석 경로(LLM)는 쓰지 않는다. 이슈 #2598.

## 0. 요약 / TL;DR

`CreateDataEndpoint` 가 `{{name}}` 자리를 든 SELECT 와 그 자리의 선언(`parameters`)을 받는다. 앱은 `CallDataEndpoint` 의 `params` 로
날짜·기간·정해 둔 목록의 코드를 바꿔 부른다. SQL 과 format field 는 저장 SQL(`quvi_sql_bookmark`, `source=ENDPOINT`)에 살고 endpoint
칸은 그 id 를 가리킨다. 정의를 id 그대로 바꾸는 `UpdateDataEndpoint` 를 더한다.

## 1. 맥락 / Context

고객 문의: 좋은 쿼리를 PreparedStatement 처럼 — 틀은 두고 값만 바꿔 — 다시 부를 방법이 없냐. Data Endpoint 는 고정 SELECT 를 그대로
다시 돌릴 뿐이고(`endpointId`·`limit`), 값을 바꾸려면 endpoint 를 새로 만들어야 했다. 보고서 bookmark 에는 날짜 format field 가
있지만 그 override 길은 운영 코드에서 쓰이지 않았고, 날짜 밖의 값(지점·상품 코드)은 받을 타입이 없었다.

## 2. 결정 / Decision

1. **파라미터는 호출자가 직접 표시한다.** SQL 의 `{{name}}` 과 `parameters` 선언(이름·타입·기본값, STRING_ENUM 은 허용 값). LLM 이
   literal 을 골라내는 bookmark 분석은 쓰지 않는다 — 데이터 표면은 LLM 없이 돌고(#2542), 어느 literal 이 바뀔 값인지는 쓴 쪽이 안다.
2. **타입은 DATE·DATE_RANGE 에 STRING_ENUM 하나를 더한다.** 자유 문자열·숫자는 받지 않는다 — 값이 SQL 문자열에 끼워지므로 허용
   범위가 곧 injection 경계다. STRING_ENUM 은 저장할 때 정한 목록의 값만, 따옴표 안('{{name}}')의 자리에만 들어가고, 목록에는 따옴표·
   역슬래시·제어 문자가 없다. 자유 값이 필요해지면 드라이버 바인딩(`?`)으로 간다 — 별도 결정.
3. **호출 값은 서버가 검증하고 맞지 않으면 거절한다.** 기본값으로 대신하지 않고 아무것도 돌지 않는다(CR-I4 와 같은 판정, 같은 자리
   `FormatFieldResolver`). 빠진 값은 선언한 기본값이다. 날짜는 언제나 yyyy-MM-dd 로 받고, 서버가 기본값의 자릿수(yyyyMM 등)로 끼운다.
4. **SQL 과 format field 는 저장 SQL 에 산다.** `source=ENDPOINT` 행은 DB 화면 목록에도 보고서 정리에도 잡히지 않고, endpoint 와 함께
   지워지며 계정과 함께 간다. format field 는 text_store 칸(`formatFields`)에 둔다 — 컬럼은 VARCHAR(4000) 이고 Oracle 에서는 byte 라
   한글 허용 값 목록이 금방 넘친다. 이 칸이 없는 행은 컬럼을 읽는다.
5. **`UpdateDataEndpoint` 는 정의를 id 그대로 통째로 바꾼다.** 만들 때와 같이 검증하고 기본값으로 한 번 돌려 보며, 실패하면 아무것도
   바뀌지 않는다. 지점이 하나 늘 때 endpoint 를 지우고 다시 만들면 그 id 를 쓰는 앱이 끊긴다.
6. **실행 좌표는 보고서 데이터셋과 같은 규칙으로 정한다**(`ReportDatasetSource#forSave`, UNI-C6) — 답 항목이면 그것이 돈 소스, 직접 쓴
   SELECT 면 테이블이 가리키는 소스. 전에는 기본 소스를 박아, 소스가 여럿인 범위에서 다른 소스의 테이블을 읽는 endpoint 가 빈 표가 됐다.
7. **저장 SQL 이 생기기 전에 만든 endpoint 는 옮기지 않는다.** 칸이 든 SQL 그대로 돌고 파라미터를 받지 않는다. Update 하면 그때 저장
   SQL 을 얻는다.
8. **Canvas 초안·보고서는 이 PR 에서 기본값으로 채운 문장을 받는다.** 보고서 안에서 값을 바꾸는 길(브리지가 `params` 를 싣는 것)은
   다음 PR 이다.

### 버린 접근

- **endpoint 칸(text_store)에 format field 를 함께 둔다.** 되돌리기는 더 쉽다. 그러나 파라미터를 든 SQL 의 거처가 두 벌(보고서 bookmark·
  endpoint 칸)이 되고, 다음 PR 에서 Canvas 로 옮길 때 같은 판정을 두 번 쓰게 된다.
- **bookmark 분석(LLM)으로 자리를 찾는다.** 날짜 밖의 값은 무엇이 바뀔 값인지 SQL 만 보고 알 수 없고, 데이터 표면에 LLM 의존이 생긴다.
- **HTTP URL 로 연다.** r8t3wn·m6t2yx 가 위임 인증 밖 bearer 를 이유로 버린 안이다. 파라미터는 MCP 도구 호출 안에서 받는다.

## 3. 근거 / Why

PreparedStatement 가 주는 것 중 여기서 필요한 것은 재사용과 injection 방지 둘이다. 값을 만드는 쪽이 LLM 이라 서버 검증이 경계이고,
문장을 고쳐 쓰지 않는 원칙(MSF-IR1) 아래에서는 "정해 둔 값만, 문자열 리터럴 안에만" 이 바인딩 없이 지킬 수 있는 선이다.

## 4. 함의 / Consequences

- 도구가 다섯이 된다. 읽기 전용을 원하는 배포는 Tool Policy 로 Create·Update·Delete 를 끈다(MSF-IR5).
- `quvi_sql_bookmark.source` 에 `ENDPOINT` 값이 생긴다. 값 집합에 CHECK 가 없어 changeset 은 없다.
- 이 결정 밖(다음 PR): 보고서 안에서 값 바꾸기(CR-C7 의 `params`), chip 의 "SQL 수정" 이 STRING_ENUM 을 잃는 문제,
  `SqlBookmark*` → 저장 SQL 이름 정리와 용어집 등재.
