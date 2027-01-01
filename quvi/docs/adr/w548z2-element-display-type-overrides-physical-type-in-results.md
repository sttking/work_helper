# w548z2. element 에 Display Type 을 두어 결과 표시 타입을 물리 타입 대신 정한다 — Decision Record

> Date: 2026-10-12
> 영향 도메인: semantic_layer("Display Type" 신설, §9), ui_glossary
> 관계: `0046-sql-result-carrier-source-type-and-custom-wire-cutover.md` 가 표시 어휘를 6개로 닫았다 — 여기서
>   `time` 을 더해 7개가 된다. release/v3.0 라인의 같은 결정은 그 라인의 ADR 0133(저장이 text_store)이다.

## 1. 맥락 / Context

daquv-core/quvi#1692. 고객 DB 에는 날짜·시각을 `VARCHAR` 로 저장한 column 이 있다(`20260107`, `093000`).
결과 column 의 표시 타입(`ColumnMetadata.type`)은 agent·외부 소비처가 날짜·시간 포맷을 고르는 근거인데,
그 column 은 언제나 `varchar` 로 나갔다.

- 결과 라벨 해소는 **SL element `type` → Column Label 저장소 `displayType` → LABEL node** 순으로, 앞이 비어
  있을 때만 다음을 본다(`nl2sql_runtime.md` I10). SL 에 있는 column 은 첫 단계에서 물리 타입으로 확정된다 —
  "실제 값을 보고 판단하라" 는 LABEL prompt 도, 저장소에서 지정한 `displayType` 도 닿지 않는다.
- element `type` 은 물리 축이다(정본 = 대상 DB). 편집 화면의 Data Type 칸은 잠겨 있고, 재import·JSON
  import·schema sync 어느 것도 그 값을 운영자 뜻대로 바꾸지 않는다.
- 표시 어휘에 `time` 이 없어, DB column 이 진짜 `TIME` 이어도 `varchar` 로 나갔다.

## 2. 결정 / Decision

element 에 **Display Type**(`display_type` column, v2.14.0)을 의미 축 필드로 둔다. 결과 라벨 해소의 SL 단계는
Display Type 이 있으면 그것을 표시 타입으로 쓴다. 물리 `type` 은 그대로다. 소속 테이블을 모르는 결과 column 은
같은 이름 element 들의 값이 모두 같을 때만 쓴다. 표시 어휘에 `time` 을 더하고, `TypeMapper` 는 `TIME` 계열을
`time` 으로 매핑한다.

버린 안:
- **Column Label 저장소에서 지정한 `displayType` 을 SL 보다 먼저 보기.** 스키마는 그대로지만 저장소의 키가
  column 이름뿐이라 같은 이름의 다른 테이블 column 까지 바뀐다. 저장소는 버전이 없어 Branch 에서 고쳐도
  즉시 운영에 반영되고 되돌릴 수 없다. 그리고 `column_label_gate.md` 의 "지정" 이 이미 정해 둔 분담 —
  SL element 로 되짚어지는 column 은 저장소가 아니라 element 를 고친다(ADR `33yypy` D2) — 을 뒤집는다.
- **element `type` 의 잠금을 풀기.** 물리 축 불가침(I-IMP1)을 깬다 — JSON import 가 DB 값으로 되돌리고,
  schema sync 가 drift 로 보고하며, agent 에게 넘기는 schema 에 실제와 다른 타입이 실려 글자 column 에 날짜
  함수를 쓰게 만든다.

## 3. 근거 / Why

표시 타입은 "그 column 이 무엇인가" 의 한 면이라 label·description 과 같은 자리(SL element)에 있어야
버전·Branch·merge·export 를 같이 탄다. column 하나를 더하면 버전 복사(entity column 반사)와 diff·merge
(`VERSIONED_FIELDS`)가 저절로 따라오고, 편집·JSON 왕복만 손으로 잇는다 — `notation` 이 같은 길을 걸었다.

## 4. 함의 / Consequences

- **`semantic_layer.md`** — "Display Type — 결과 표시 타입" 신설(I-DT1~3), §9 export 예시·두 정본 축 표.
- **`ui_glossary.md`** — Display Type.
- 결과 라벨 사전에서 label 이 비어 있어도 Display Type 이 있으면 그 element 가 색인된다(label 은 비운 채).
- `TypeMapper` 가 `TIME` 을 `time` 으로 매핑하므로, 기존에 `varchar` 로 import 된 `TIME` column 은 schema
  sync 에서 타입 변경으로 보고된다(보고만 한다).
- seed 는 제품 소유라 LABEL prompt·response format 의 `time` 은 기존 배포에도 다음 기동에 들어간다.

## 5. 의도된 비대칭 / 예외

**release/v3.0 라인과 저장 위치가 갈린다.** 그 라인은 Liquibase 를 더하지 않으려고 같은 값을 text_store
(`GRAPH_ELEMENT` / `display_type`)에 둔다(그 라인의 ADR 0133). 동작(I-DT1~3)과 화면은 같다. 두 라인의
changelog 가 이미 갈라져 있어 라인 사이 업그레이드 경로가 정해져 있지 않으므로, text_store 값을 이
column 으로 옮기는 처리는 그 경로를 정할 때 함께 다룬다.

## 6. Out of scope

- 값을 보고 표시 타입을 자동으로 정하는 것 — 운영자가 지정해야 바뀐다.
- `20260107` 을 `2026-01-07` 로 바꿔 보이는 포맷팅 — 소비처 몫이다.
- QuviBot `EditColumn` 으로 Display Type 고치기 — 이번에는 편집 화면과 JSON import 만 연다.
- 별칭이 column 명과 같은 변환 식(`SUBSTR(tr_dt, 1, 6) AS tr_dt`)은 결과 header 만으로 원본과 구분되지
  않아 그 element 의 Display Type 이 붙는다 — SL label 이 이미 같은 방식으로 붙는 것과 같다.
