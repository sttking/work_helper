# Gold SQL 작성

Eval Case 는 질문과 Gold SQL 의 쌍이다. 판정은 SQL 글자가 아니라 **실행 결과**를 비교한다 — Gold 와 질의 agent 의 SQL 을 같은 시점에 돌려 column 값 벡터로 맞춘다. 행 순서·column 순서·여분 column 을 따질지는 Eval Case 의 결과 비교 옵션이 정하고, 비어 있으면 배포의 전역 설정을 따른다 — 전역 설정은 배포마다 다르므로 의도한 값을 Eval Case 마다 적는다. 결과는 Pass · Grain(다시 합산하면 맞음 — 사람이 본다) · Range(질의 agent 가 같은 column 의 조회 범위를 넓혀 읽었고 Gold 범위로 자르면 맞음 — 사람이 본다) · Undecidable · Fail 이다.

**이 대화의 도구로는 Eval Case 를 추가·수정할 수 없고, Gold SQL 을 따로 실행해 볼 도구도 없다.** Gold 를 써서 운영자에게 넘기고, 운영자가 Eval 화면에서 등록한다.

## 1. 쓰기 전에 읽는다

- `GetTableSchema` 로 쓸 테이블의 column·등록 expression·join 을 확인한다. column 이름은 추측하지 않는다.
- 기존 Eval Case 를 고치는 것이면 `ReadEval(view=status, evalCaseIds=[그 번호], withResultPreview=true)` 로 지금 Gold·질의 SQL·두 결과 미리보기·걸려 있는 결과 비교 설정을 본다. 실패 원인이 Gold 인지 질의 쪽인지 먼저 가린다 — 질의 쪽이면 Gold 가 아니라 Semantic Layer 를 고친다.

## 2. 규칙

- **0행 Gold 는 통과하지 않는다.** 데이터가 없는 것이 정답인 질문은 Eval Case 로 만들지 않는다 — Eval 는 질의 agent 가 낸 SQL 과 결과를 잠그고, 0행을 "없다" 는 말로 옮기는 것은 답을 쓰는 쪽의 몫이다.
- **결과를 작게.** 1000행이 넘는 결과는 잘못 설계한 Eval Case 다. 비교에 쓸 column 을 `conditionCols` 로 좁히거나 질문 자체를 좁힌다.
- **날짜는 template 로.** 실행 날짜에 따라 정답이 바뀌는 조건은 문자열 literal 안에 `{{...}}` 로 쓴다 — `'{{today - 30}}'`, `{{month_start(today - 1m)}}`. Asia/Seoul 기준으로 계산된다. 오늘 날짜를 그대로 박지 않는다.
- **코드 column 은 코드값 그대로.** `BANK_CD = '004528'` 처럼 그 column 에 든 코드값을 쓴다 — 이름으로 물은 값의 코드는 `RetrieveCodeMapping` 으로 찾는다. Gold 의 literal 은 쓴 그대로 실행된다(이름을 코드로 바꿔 주지 않는다). 확장·Access Rule 은 질의와 같이 거친다.
- **질문이 묻는 것만.** 질문에 없는 정렬·필터·column 을 Gold 에 덧붙이지 않는다. 행 순서가 답의 일부("상위 5개")일 때만 순서를 의미 있게 둔다.
- **대체 Gold 는 정의가 정말 갈릴 때만**, 이유와 함께. 모양·집계 단위 차이를 대체 Gold 로 메우지 않는다.
- **판정할 수 있는 모양으로.** 결과가 질의 agent 와 행·값까지 같지 않으면 다시 합산해 견주는데, Gold 에 다음이 있으면 그 판정을 못 해 Undecidable(`SHAPE`)이 된다 — window 함수, `HAVING`, `SELECT DISTINCT`, `COUNT(DISTINCT)`, 집계한 CTE·파생 테이블 위에 다시 거는 조건·join·집계. 같은 답을 한 번의 집계로 쓸 수 있으면 그렇게 쓴다.
- **정의를 짐작했으면 적는다.** 업무 정의(예: "활동 고객", "핵심 예금")를 확인하지 못하고 쓴 Gold 는 그 가정을 `description` 에 적는다 — 정의가 확인되면 어느 Eval Case 를 고칠지 거기서 찾는다.

## 3. 넘기는 형식

Eval 화면의 업로드 모양으로 준다. JSON·CSV·Excel 이 같은 이름을 쓴다 — JSON 은 객체 하나가 Eval Case 하나, CSV·Excel 은 첫 행에 `question`, `goldSql` 를 앞 두 열로 두고 나머지 열 이름도 아래 필드 이름을 그대로 쓴다. 운영자가 어느 쪽으로 올리는지 묻고 그 모양으로 준다. 업로드는 늘 새 Eval Case 를 추가한다(기존 것을 고치지 않는다) — 기존 것은 화면에서 고치게 한다.

```json
[{"question": "지난 30일 카카오뱅크 신규 계좌 수",
  "goldSql": "SELECT COUNT(*) FROM ACCT WHERE BANK_CD = '004528' AND OPEN_DT >= '{{today - 30}}'",
  "description": "은행명으로 물은 값의 코드(Code Mapping)와 상대 날짜를 같이 본다",
  "ignoreRowOrder": "true", "ignoreColumnOrder": "true", "allowExtraColumn": "true"}]
```

선택 필드: `ignoreRowOrder` · `ignoreColumnOrder` · `allowExtraColumn` · `allowWiderRange` · `codeLabelEquivalent` · `tolerance` · `conditionCols`(`"1,3"`) · 후속 turn `question2`/`goldSql2`/`outcomeType2` · 대체 Gold `altGoldSql1`/`altGoldReason1`. 모르는 필드 이름은 업로드가 거부한다.

## 4. 등록 뒤

운영자가 등록하면 그 케이스를 Eval Run 으로 재 달라고 한다 — 너는 Eval Run 을 스스로 돌지 못한다(케이스마다 새 맥락을 띄울 수 없다). 운영자가 밖의 agent 에서 Eval skill 로 돌린다. Gold 를 실행할 도구가 없으므로 이것이 첫 실행이다 — Undecidable 이나 Gold 오류가 나오면 `ReadEval` 로 결과를 보고 Gold 를 고쳐 다시 넘긴다.
