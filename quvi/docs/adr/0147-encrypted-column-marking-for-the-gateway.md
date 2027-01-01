# 0147. 암호화 컬럼은 게이트웨이에 표시만 한다 — 합의한 wire 형식과, main 관문에서 권한 셰이핑 앞에 서는 자리 — Decision Record

> Date: 2026-09-14 (wire 형식 합의 2026-09-04, `index` 생략 규칙 2026-09-08)
> 영향 도메인: proxy · semantic_layer · sql_execution · ui_glossary
> 관계: release/v3.0 라인의 ADR `0062-encrypted-column-wire-format-agreed-with-dbproxy.md` 를 이 라인으로
>   옮긴다. main 의 0062 는 이미 다른 결정(socket TUI 은퇴)이 쓰고 있어 번호를 새로 받았다. wire 형식(§2 D1~D5)은
>   그 ADR 과 같고, 적용 자리(D6)와 적용 범위(D7)는 이 라인의 실행 관문 구조 때문에 다르다.

## 1. 맥락 / Context

정본 DB 가 일부 컬럼을 암호화해 보관하는 배포에서, 조회 조건 값의 암호화와 결과 컬럼의 복호화는
quvi 가 아니라 DBProxy(게이트웨이)가 한다 — 키도 모듈(petracipher / api-q)도 그쪽에 있다. quvi 는 "이 자리는
이 이름으로 암호화될 값이다 / 이 컬럼은 이 이름으로 풀어 달라" 를 SQL 과 요청 body 에 **표시만** 한다. 그
표시 형식이 양쪽에서 같아야 해서 wire 형식을 먼저 정했고, release/v3.0 에 구현됐다.

main 은 그 사이 실행 경로가 바뀌었다. 의미 어휘 문장은 전부 `SemanticSqlGateway` 한 관문을 지나 실행문
(`ExecutableSql`)이 되고(`sql_execution.md` I1), 권한 셰이핑은 행 필터에 더해 열 권한(인라인 뷰 투영)까지
한다. release 구현은 에이전트 도구 한 곳에서 RLS 뒤에 감쌌는데, 그 자리를 그대로 옮길 수 없었다.

## 2. 결정 / Decision

**wire 형식** (2026-09-04 웹케시 협업 스레드 합의 — quvi 측 제안, DBProxy 측 결정권자가 위임·수용):

- **D1. 조건 토큰은 `{{enc.<이름>:<원본값>}}`.** 이름과 값은 첫 콜론으로 갈린다(이름에 점이 들어갈 수 있다 —
  `order.acno`). 그 배포의 petracipher 가 이름 단위로 동작해 이름이 필수다.
- **D2. 토큰은 따옴표 안에 둔다** — `WHERE a = '{{enc.이름:값}}'`. 게이트웨이가 따옴표를 붙이지 않는다
  (SI 플랫폼 문의방 요청). 따옴표 안이라 토큰이 든 SQL 도 문법이 온전하다.
- **D3. 복호화는 boolean 이 아니라 컬럼별 이름이다.** `params.decrypt.columns[]` 항목마다 `decryptKeyName`
  을 싣는다: `{ index, resultColumn, sourceColumn, decryptKeyName }`.
- **D4. `index` 는 optional 이다 (2026-09-08).** SELECT 절에 별표가 있으면 결과 자리를 셀 수 없어 키 자체를
  뺀다. 게이트웨이는 그때 `resultColumn` 으로 맞춘다.
- **D5. 암호화 이름과 복호화 이름은 따로 둔다.** 그 배포는 둘이 같지만 다른 고객사에서 갈릴 수 있고, 조건
  전용 컬럼(주민번호)·출력 전용 컬럼(로그 payload)이 실재한다. element 에 `enc_key`/`dec_key` 두 칸.

**main 라인의 자리와 범위**:

- **D6. 관문 안, 값 해소 뒤·권한 셰이핑 바로 앞에서 감싼다.** 후처리는 포맷 치환 → 이름 해소 → 값 해소 →
  **암호화 표시** → 권한 셰이핑의 다섯이 된다. 복호화 목록은 실행문(`ExecutableSql`)에 실려 PROXY 요청
  `params` 까지 간다.
- **D7. 관문을 지나는 모든 의미 어휘 문장에 걸린다** — 에이전트 실행만이 아니라 Gold·저장 질의·보고서 재실행도.
  PROXY 연결일 때만 문구를 바꾼다. 물리 문장 관문(`PhysicalSqlGateway`)은 감싸지 않는다.
- **D8. 저장물은 감싸기 전 본문으로 보관한다** (`unshapedSql`). 재실행이 관문을 다시 지나며 감싼다.

## 3. 근거 / Why

- **이름을 SQL 안에 싣는 이유**: 값을 암호화할 주체가 게이트웨이라 quvi 는 어느 이름으로 감쌀지만 알려 줄 수
  있다. bind parameter 가 아니라 본문 토큰인 것은 권한 placeholder 와 같은 이유다(게이트웨이는 SQL string
  하나를 받는다, `proxy.md` I4).
- **`index` 를 null 로 보내지 않는 이유**: "0 번째" 로 읽힐 여지가 있다. 어긋난 번호는 문법 오류가 아니라
  엉뚱한 컬럼을 복호화하는 조용한 오답이다.
- **셰이핑 뒤가 아니라 앞인 이유 (D6)**: release 는 RLS 뒤에 감쌌고 그러려고 placeholder 를 임시 리터럴로
  접었다 펴는 장치를 따로 뒀다. main 에서는 두 가지가 그 자리를 막는다. ① 셰이핑본은 따옴표 없는
  `{{변수}}` 를 담아 다시 파싱되지 않는다(`sql_execution.md` I4). ② 열 권한은 `FROM t` 를
  `FROM (SELECT cols FROM t) t` 로 바꿔 바깥 조건의 소속 테이블을 파생 테이블로 만든다 — 셰이핑 뒤에서는
  암호화 컬럼 조건이 전부 "소속 미확정" 으로 거부된다. 반대로 셰이핑 앞의 토큰은 따옴표 안 리터럴이라 셰이핑의
  파싱을 깨지 않는다. 대가: 권한 규칙이 주입한 조건은 감싸지 않는다 — 그 값은 게이트웨이가 채우는
  placeholder 이거나 운영자가 적은 리터럴이라 암호화 컬럼에 거는 규칙의 값 처리는 규칙 작성자·게이트웨이
  소관이다.
- **에이전트 한 곳이 아니라 관문 전체인 이유 (D7)**: 암호화 컬럼이 등록된 PROXY 배포에서 감싸지 않은 문장은
  평문을 암호문과 비교해 예외 없이 0 건이 된다. 경로마다 고르게 두면 Gold 채점·보고서 재실행이 조용히 틀린다
  — 관문이 생긴 이유(`sql_execution.md` I1)와 같은 실패다.
- **감싸기 전 본문을 보관하는 이유 (D8)**: 감싸기는 멱등이 아니다 — 이미 감싼 값(`{{`/`}}` 포함)은 거부한다.
  토큰이 든 문장을 저장하면 재실행이 스스로를 거부한다.

## 4. 함의 / Consequences

- **`proxy.md`** — §4.1 `params.decrypt` 모양·`index` 생략 규칙, §4.5 I-ENC1~3(두 방향 별개 판정 / 토큰은
  따옴표 안 / 감쌀 수 없으면 거부), PROXY 한정, 권한 규칙 조건은 감싸지 않음, 조건 값 마스킹은 quvi 역할 아님.
- **`semantic_layer.md`** — §3.1 `encKey`/`decKey` 두 필드가 서로 참조하지 않는 이유(D5), model 의 DB Source
  단위 PROXY 판정과 UI 잠금, 의미 축(JSON import 키 부재=유지·명시 null=지우기), [Encryption] 미리보기.
- **`sql_execution.md`** — I1 후처리 다섯, I4 에 암호화 표시가 셰이핑 앞인 이유.
- **`ui_glossary.md`** — `Encryption`, `Encryption Key Name / Decryption Key Name`. `Policy` 는 Access Rule 의
  금지어라 쓰지 않는다.
- **스키마** — `quvi_semantic_element.enc_key`·`dec_key` (VARCHAR 200). changeset 은 release/v3.0 의
  `v2.4.1/001-add-semantic-element-enc-columns.xml` 을 경로·id·본문 그대로 옮겼다 — release 에서 올라온 DB 는
  적용된 것으로 보고 새 DB 에만 적용된다.

## 5. 의도된 비대칭 / 예외

- **release/v3.0 와 main 의 적용 자리가 다르다** (에이전트 도구·RLS 뒤 ↔ 관문·셰이핑 앞). wire 형식은 같아서
  게이트웨이 입장에서는 구분되지 않는다.
- **manifest 에는 활성 element 만 실린다** — `EXCLUDED`/`DEPRECATED` 인 암호화 컬럼은 감싸지지 않는다. agent
  는 그 컬럼을 보지 못하지만, 사람이 적은 저장 SQL 이 그 컬럼을 조건에 쓰면 평문으로 나간다. 요구가 생기면
  manifest 에 비활성 암호화 컬럼 목록을 따로 싣는다.

## 6. Out of scope

- DBProxy 측 구현·배포 일정, 게이트웨이 ↔ api-q 사이의 이름 전달 방식(웹케시 내부 협의).
- **quvi 쪽 화면·기록에서 <b>결과 값</b>을 가리는 일(Masking)은 이 ADR 밖이다** — 별도 결정이다
  ([0157](0157-masking-is-decided-by-who-looks.md)). 여기 `enc_key`/`dec_key` 와 달리 게이트웨이에게 아무것도
  부탁하지 않는다(PROXY 무관). 정본은 [`../spec/display_masking.md`](../spec/display_masking.md).
- **SQL 본문 안의 <b>조건 값</b> 마스킹은 여전히 범위 밖이다.** 합의는 wire 형식만 정했고 마스킹 요구는
  없었다 — 사용자가 `WHERE name = '홍길동'` 으로 물으면 그 리터럴은 저장된 SQL·trace 에 그대로 남는다.
