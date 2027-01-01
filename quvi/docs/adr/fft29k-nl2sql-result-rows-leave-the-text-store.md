# fft29k. NL2SQL 결과 행은 text_store 를 떠나 결과 행 테이블에 산다 — Decision Record

> Date: 2026-10-15
> 영향 도메인: nl2sql_runtime · data_layer
> 관계: `nl2sql_runtime.md` 「NL2SQL 결과 영속화 식별자 구조」가 유보한 "별도 table 로 additive 승격" 을 행에 한해 연다.
> ADR 0175(첫 page 만 남기고 나머지는 다시 읽는다)는 그대로다 — 무엇을 남기나가 아니라 어디에 남기나를 바꾼다.

## 1. 맥락 / Context

결과 행은 `quvi_text_store` 에 `entity_type='NL2SQL_RESULT'`, `field_name='exec:<i>:row:<n>'` 로 행 하나당 한 칸씩
남았다. 같은 테이블에 Semantic Layer·prompt 의 본문이 함께 산다.

- 결과 행은 turn 마다 쓰이고 보관 정리로 지워진다. 그 쓰기·지우기가 정의 본문과 같은 테이블·인덱스에서 일어나,
  밀린 결과를 거두는 정리가 도는 동안 SL Branch merge 가 300초 timeout 으로 끝났다(2026-10-15).
- page 를 읽을 때마다 그 항목의 행 이름을 `ORDER BY LENGTH(field_name), field_name` 으로 전부 정렬하고 OFFSET
  을 건넜다. 다시 읽을 원천이 없어 행을 전부 남기는 항목(Federation 조립·Note catalog·첨부)은 page 가 뒤로 갈수록
  느려진다.
- 행마다 `NL2SQL_RESULT`·workflowId·field 이름 문자열이 함께 실린다.

## 2. 결정 / Decision

결과 **행만** `quvi_nl2sql_result_row (workflow_id, exec_index, row_no, seq, content)` 로 옮긴다. PK 는
`(workflow_id, exec_index, row_no, seq)` 하나다. 한 행의 JSON 이 4000 byte 를 넘으면 `seq` 로 나뉜다 — text_store
와 같은 byte 단위 절단이다. page 는 `row_no` 범위로 읽는다.

SQL·meta·columns·답변 같은 항목별 본문은 text_store 에 남는다 — 엔티티 하나에 붙은 긴 글이라 text_store 의 쓰임에
맞는다.

옛 행은 옮기지 않는다. 결과 행 테이블에 그 항목의 행이 없으면 text_store 의 옛 행을 읽는다. 옛 행이 보관 정리로
다 빠지면 그 읽기 길을 걷는다.

버린 접근:
- **행 여럿을 한 칸에 묶기** — 다시 읽을 수 있는 항목은 첫 page(기본 1,000행)만 남아 행 수가 이미 묶여 있다.
  묶어서 얻는 행 수 절감보다 page 경계 계산이 늘리는 복잡도가 크다.
- **옛 행을 changeset 으로 옮기기** — 밀린 결과를 옮기는 일 자체가 이 결정이 떼어 내려는 대량 쓰기·지우기다.

## 3. 근거 / Why

text_store 는 vendor 마다 다른 LOB type 을 피하려고 둔 분할 저장소다(ADR 0004). 그 이유는 결과 행에도 그대로
적용되므로 결과 행 테이블도 같은 `VARCHAR(4000) × seq` 모양이다. 바뀐 것은 자리뿐이다 — 수명과 읽는 방식이 다른
데이터를 한 테이블에 두면, 한쪽의 부하가 다른 쪽의 응답 시간이 되고, 행 순서를 문자열에서 되살리는 비용을 page
마다 낸다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — I5 의 보관 자리와 「NL2SQL 결과 영속화 식별자 구조」가 결과 행 테이블을 가리킨다.
- **`data_layer.md`** — I6 의 분할 text 저장소가 둘이 된다: 범용 text_store 와 결과 행 테이블.

## 5. 의도된 비대칭 / 예외

- 보고서 dataset 행(`ds:<i>:row:`)은 같은 모양으로 text_store 에 남아 있다 — 소유자가 달라 따로 옮긴다.

## Appendix

### Changelog
- **2026-10-15** — 신규 작성.
