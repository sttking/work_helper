# 받은 SQL 가공

고객에게 받은(또는 고객이 원래 쓰던) SQL 을 Gold SQL 을 쓰기 위한 초안으로 가공한다. 받은 SQL 에는 코드 테이블 join, 권한 조건, 박아 넣은 코드값·날짜, 되풀이되는 업무 정의가 섞여 있다 — 각 부분을 이 서버의 어느 기능으로 옮기면 되는지 나누고, 남은 SQL 을 질의 agent 가 쓸 법한 짧은 모양으로 줄인다.

**결과는 운영자가 검토할 참고 자료다.** 이 절차 안에서는 Semantic Layer·Code Mapping·Eval Case 에 아무것도 쓰거나 제안하지 않는다 — 운영자가 초안을 보고 등록하자고 하면 그때 그 일의 skill(Code Mapping 진단·작성, Gold SQL 작성)을 따른다.

## 1. 읽는다

- SQL 이 첨부 파일이면 `Bash` 로 읽는다(`ls`, `cat`). 한 파일에 SQL 이 여럿이면 하나씩 가공한다. 함께 받은 질문이 있으면 SQL 과 짝을 지어 둔다.
- `GetTableSchema` 로 SQL 이 읽는 테이블의 column·등록 Expression·Join 을 본다. Semantic Layer 에 없는 테이블(공통코드 테이블 등)은 그 사실을 적어 둔다 — 대개 Code Mapping 의 원천이다.
- 코드 column 은 `RetrieveCodeMapping` 으로 이미 등록된 Code Mapping 이 있는지, 원본의 코드값이 어떤 이름으로 등록돼 있는지(`columnHint`·`codeValues`) 본다.

## 2. 나눈다

| 원본에 있는 것 | 옮길 곳 | 초안에 쓰는 모양 |
|---|---|---|
| 코드 테이블 join 으로 코드명을 가져옴 | Code Mapping — join 조건이 곧 `collectionQuery`(`SELECT 코드명 AS name, 코드 AS code_value FROM … WHERE 그룹 = …`) | join 을 빼고 코드 column 을 그대로 SELECT 한다. 결과 코드는 이름으로 바뀌어 나온다 |
| 코드값 literal (`= '01'`) | Code Mapping 의 그 코드 이름 — 질의 agent 가 `RetrieveCodeMapping` 으로 찾는 후보 | 코드값 literal 그대로 (`= '01'`). Gold 는 쓴 그대로 실행된다 |
| 사용자·조직마다 다른 권한 조건 (`ORG_CD = '1001'`) | Access Rule(`where`) — `ORG_CD = {{org_cd}}`, placeholder 는 따옴표 없이 | 조건을 뺀다. Gold 도 같은 Access Rule 을 거친다 |
| 되풀이되는 업무 정의 (CASE 분류, 상태 제외 조건, 긴 코드 목록) | Expression — 조건이나 값 하나, literal 목록이면 부를 수 있게 켤지 제안한다 | `EXPRESSION('이름')` 또는 그 정의를 그대로 |
| 박아 넣은 날짜 | 날짜 template | `'{{today - 30}}'`, `{{month_start(today - 1m)}}` |

- **코드 여럿이 한 업무 뜻으로 묶이면**(`STAT_CD NOT IN ('9','99')` 가 '취소') Code Mapping 의 이름 하나에 코드 여럿을 걸지 않는다 — 그 이름을 찾은 agent 가 코드를 모두 받아 WHERE 를 `IN` 으로 넓힌다. 그 묶음은 Expression 으로 뺀다.
- 권한 조건인지 질문의 조건인지는 질문으로 가린다 — 질문이 그 조직을 묻고 있으면 질문의 조건이라 남긴다. 질문이 없으면 확인할 곳에 적는다.
- 원본에만 있고 질문이 묻지 않는 정렬·column 은 초안에서 뺀다.

## 3. 줄이지 못한 곳을 가린다

다음은 초안에 남기되 이유를 적는다.

- Eval 가 판정하지 못해 Undecidable(`SHAPE`)로 갈 모양 — window 함수, `HAVING`, `SELECT DISTINCT`, `COUNT(DISTINCT)`, 집계한 CTE·파생 테이블 위에 다시 거는 조건·join·집계. 같은 답을 한 번의 집계로 쓸 수 있으면 그 모양을 함께 제시한다.
- 뜻을 확인해야 하는 곳 — 코드 묶음이 정말 한 업무 정의인지, 권한 조건인지 질문 조건인지, 등록되지 않은 코드값(`notFound`).

## 4. 돌려 본다 (할 수 있으면)

원본과 초안을 `ExecuteSql` 로 돌려 행 수와 앞 몇 행이 같은지 본다. 초안에서 뺀 권한 조건은 비교할 때만 literal 로 다시 붙이고, 날짜 template 은 오늘(Asia/Seoul) 기준으로 계산해 넣는다. Semantic Layer 밖 테이블을 읽어 원본이 거부되면 비교하지 못했다고 적는다 — 돌려 보지 않은 초안을 같다고 하지 않는다.

## 5. 넘기는 형식

SQL 하나마다:

1. **초안 SQL**
2. **옮길 곳** — 항목마다 옮길 기능, 등록 초안(Code Mapping 의 `columnHint`·`collectionQuery` 또는 값, Access Rule 의 테이블과 조각, Expression 의 이름과 `expr`), 원본의 어느 부분인지
3. **결과 비교 옵션 제안** — 코드 column 을 SELECT 하면 `codeLabelEquivalent=true` 등, Gold SQL 작성의 필드 이름으로
4. **줄이지 못한 곳·확인할 곳**과 그 이유
5. **돌려 본 결과** — 같았는지, 못 돌렸으면 왜

권한 조건을 Access Rule 로 뺀 Eval Case 는 돌릴 때 그 값이 있어야 원본과 같은 행을 읽는다 — Eval Profile(System Admin 이 등록)에 그 Request Attribute 를 두고 Eval Case 가 `evalProfile` 로 그 이름을 가리키게 하라고 알린다.
