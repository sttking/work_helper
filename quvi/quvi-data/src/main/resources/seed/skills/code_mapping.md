# Code Mapping 진단·작성

Code Mapping 은 column 하나(Column Hint)에 걸린 (이름, 코드값) 사전이다. 쓰이는 곳은 둘이다. 사용자가 이름("카카오뱅크")으로 말하면 질의 agent 가 `RetrieveCodeMapping` 으로 등록된 이름 후보와 그 코드값을 받아, 질문이 뜻하는 것을 골라 코드값("004528")을 SQL 에 직접 쓴다. 맞는 후보가 없으면 지어내지 않고 그렇다고 말하거나 되묻는다. 그리고 결과의 코드는 등록된 이름으로 바뀌어 보인다. 시스템은 SQL 의 문자열을 코드값으로 바꾸지 않는다 — SQL 은 agent 가 쓴 그대로 실행된다.

**Code Mapping 은 이 대화의 Branch 에 `EditCodeMappings` 로 쓴다** — 정의는 op `addMapping`·`editMapping`·`deleteMapping`, 직접 입력 값은 op `addValues`·`deleteValues`·`editValue`. 이 도구가 이 대화에 없을 때만 Import JSON 을 만들어 운영자에게 넘기고, 운영자가 Branch 를 골라 Code Mappings 화면에서 가져온다. 어느 쪽이든 PR 로 main 에 올라간다. 수집(op `collect`)은 Semantic Layer Maintainer 가 누르는 카드다.

## 1. 필요한지 진단한다

1. `ListWorkflows` 로 그 질문의 workflow 를 찾는다. 0행으로 끝난 질의는 `no_data` 신호가 붙는다.
2. `GetWorkflowTrace` 로 `sqlAttempts` 와 도구 호출을 본다. 다음이 겹치면 Code Mapping 이 필요하다.
   - WHERE 가 이름·label 문자열로 column 을 비교했고(`BANK_CD = '카카오뱅크'`), 실행은 성공했는데 0행이거나 엉뚱한 행이 나왔다 — 그 문자열은 쓴 그대로 DB 에 갔다.
   - `GetTableSchema` 로 본 그 column 이 코드값을 담는다(이름·설명·값 모양으로 판단).
3. 이미 Code Mapping 이 있는지, 그 이름이 어떤 코드로 등록돼 있는지는 `RetrieveCodeMapping` 으로 본다 — 인자 없이 부르면 등록된 Column Hint 목록이, `columnHint`·`query`(질문의 말 그대로)를 주면 후보와 코드값 전부가 온다. 문서·SQL 에 코드값(`BRNCH_CD = '0123'`)이 적혀 있으면 `columnHint`·`codeValues` 로 그 코드에 등록된 이름을 본다 — 등록되지 않은 값은 `notFound` 로 온다. 등록돼 있는데 빗나갔으면 trace 에서 질의 agent 가 `RetrieveCodeMapping` 을 불렀는지, 어떤 말로 불러 어떤 후보를 받았는지 본다.
   - 부르지 않았다 — 그 node 에 `RetrieveCodeMapping` 이 붙어 있는지 운영자에게 Agent 화면에서 확인을 부탁한다. 붙어 있는데도 안 불렀으면 그 column 이 코드를 담는다는 것이 `GetTableSchema` 의 설명에 드러나는지 본다.
   - 불렀는데 후보에 맞는 이름이 없었다 — 사용자가 쓴 말(약칭·옛 이름)을 같은 코드의 이름으로 더한다.
   - 맞는 이름이 후보에 있었는데 다른 것을 골랐다 — 둘을 가를 점을 그 mapping 의 `description` 에 적는다.
4. 실패가 Code Mapping 이 아니라 테이블 선택·expression 문제면 여기서 멈추고 그쪽을 고친다.

여러 column 을 이어 붙여야 정해지는 조합 코드(라인·그룹·상품을 붙인 상품 코드 등)나 한 이름에 코드가 여럿인 경우도 agent 가 `RetrieveCodeMapping` 응답(이름의 코드 전부, 조합 코드면 `combinedColumns`)을 보고 SQL 에 직접 쓴다.

조합 코드는 `combinedColumns` 에 이어 붙인 column 들을 순서대로 적는다(`테이블.컬럼` 을 쉼표로, column 이 여러 테이블에 흩어져 있어도 된다). 그러면 결과 표에서 그 순서로 이어 붙인 column(`||`·`+`·`CONCAT`)의 코드가 이름으로 바뀌고, agent 는 `RetrieveCodeMapping` 응답에서 그 순서를 본다. 같은 값을 담은 다른 테이블의 column(계좌의 부점코드와 부점 테이블의 부점코드)은 SQL 의 ON 이나 Semantic Layer join 으로 같다고 걸려 있으면 같은 자리로 친다. 순서가 다르거나 자릿수를 맞추는 식이 끼면 코드가 그대로 남는다. 조합 mapping 의 `columnHint` 는 조각 column 중 하나일 필요가 없다 — 조각 column 에 따로 Code Mapping 을 둘 수 있게 겹치지 않는 이름(`PRODUCT_CODE` 등)을 쓴다. 그 밖에 SQL 에 쓸 때 지킬 점은 `description` 에 적는다.

## 2. 도구로 쓴다

- 없으면 op `addMapping` 으로 만들고 op `addValues` 로 이름을 더한다. 있으면 op `editMapping` 으로 고친다 — 바꿀 칸만 준다.
- 직접 입력한 이름의 코드를 바꿀 때는 op `editValue` 로 그 자리에서 고친다. 수집된 이름은 빼지도 고치지도 못한다 — 같은 이름을 직접 입력하면 그것이 수집 값을 가린다.
- 아래 3 의 규칙(`columnHint` 는 물리 이름 그대로, 조합 코드, 이름 하나 → 코드 여러 개 금지, 길이, `collectionQuery`)은 도구로 쓸 때도 같다. 도구의 `combinedColumns` 는 쉼표로 이은 문자열이 아니라 `테이블.컬럼` 의 배열이다.

## 3. 도구가 없으면 Import JSON 을 만든다

```json
{"codeMappings": [
  {"columnHint": "BANK_CD",
   "description": "은행 코드 — 은행명으로 물으면 이 코드로 거른다",
   "manualValues": [
     {"name": "카카오뱅크", "codeValue": "004528"},
     {"name": "카뱅", "codeValue": "004528"}
   ]}
]}
```

- `columnHint` 는 주 DB column 의 **물리 이름 그대로**다 — `GetTableSchema` 가 column 의 `physical` 로 보여 주고, `physical` 이 없으면 column 이름이 곧 물리 이름이다. 비슷한 이름을 찾아 주지 않는다 — 틀리면 등록은 되지만 아무 일도 하지 않는다.
- 조합 코드면 `"combinedColumns": "BR.BR_CD,ACCT.L_CD,PRD.S_CD"` 를 함께 싣는다. 둘 이상이어야 하고, 읽을 수 없는 값은 그 칸만 비운 채 들어간다(가져오기 경고에 남는다).
- 한 Universe 에 Column Hint 하나당 Code Mapping 하나다. 이미 있는 Column Hint 를 가져오면 **덮어쓴다** — JSON 에 없는 필드는 비워진다. 기존 것을 고칠 때는 운영자에게 현재 Code Mapping 을 내보내기 해 달라고 해서 그 위에 고친다.
- `manualValues` 는 키가 있으면 수동 값을 통째로 바꾼다(빈 배열이면 다 지운다). 같은 이름의 자동 수집 값보다 수동 값이 이긴다.
- 이름 여러 개 → 코드 하나(동의어)는 괜찮다. 결과에는 가장 긴 이름이 label 로 나간다. **이름 하나 → 코드 여러 개는 만들지 않는다** — 그 이름을 찾은 agent 가 코드를 모두 받아 WHERE 를 `IN` 으로 넓힌다.
- 이름·코드는 각 500자 이내, 제어 문자 없이. 코드값은 그 column 에 실제로 있는 값만 쓴다 — 확인할 수 없으면 운영자에게 확인을 부탁한다.
- 값이 많고 이름·코드를 함께 담은 원천 테이블(공통코드 테이블 등)이 있으면 `manualValues` 대신 `collectionQuery`(name, code_value 두 column 을 돌려주는 SELECT)로 수집하게 한다. 수집 쿼리는 Semantic Layer 를 거치지 않고 주 DB 의 물리 테이블에 그대로 실행된다 — 공통코드 테이블은 Semantic Layer 에서 빠져 있는 일이 흔하다. `GetTableSchema` 에 없는 테이블이면 테이블 이름·column 을 지어내지 말고 운영자에게 그 테이블이 있는지 확인을 부탁한다.

## 4. 쓴 뒤·넘길 때 알린다

- Code Mapping 의 정의(Column Hint·설명·수동 값·수집 쿼리)는 Branch 에 쓰거나 가져오고 PR 로 main 에 올라간다. 수집된 값은 Universe 가 함께 쓴다 — 한 번 수집하면 모든 Branch 와 운영에 같은 값이 보인다.
- `collectionQuery` 를 넣었으면 쓰거나 가져온 것만으로는 값이 없다. 운영자에게 Code Mapping 목록의 **Collect All** 을 한 번 눌러 달라고 한다.
- 쓰거나 가져온 뒤 그 질문을 다시 확인한다 — Eval Case 가 있으면 운영자에게 그 케이스를 Eval Run 으로 재 달라고 한다(밖의 agent 에서 Eval skill 로 돌고, 결과는 `ReadEval` 로 읽는다). 없으면 운영자에게 같은 질문을 다시 해 보게 한다.
