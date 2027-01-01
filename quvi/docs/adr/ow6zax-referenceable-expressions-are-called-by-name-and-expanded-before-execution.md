# ow6zax. 부를 수 있게 켠 Expression 은 이름으로 부르고, 실행 전에 펼친다 — Decision Record

> Date: 2026-10-24
> 영향 도메인: semantic_layer, nl2sql_runtime, sql_execution, sl_version, test_infrastructure, quvibot
> 관계: `semantic_layer.md` §1.5·§4 의 "expression 은 wrapping rewrite 대상이 아니다 · 인용은 SQL 확장이 아니라
>   설명의 참조다", §7 의 "expression 본문은 다른 expression 을 확장하지 않는다", `nl2sql_runtime.md` 의
>   "별도 expansion 단계 없음" 을 뒤집는다. ADR [0001](0001-smq-deprecation.md) 의 판단 기준("이 문법을 읽고 써야 하는
>   주체가 몇이고, 그들이 감당하는가")을 그대로 따른다 — 아래 §3. ADR [0123](0123-stored-sql-canonical-form-post-expansion-pre-shaping.md)
>   의 "저장되는 SQL 은 의미 계층 전개 후" 가 이 전개를 포함한다.

## 0. 요약 / TL;DR

Expression 에 **부를 수 있음(referenceable)** 표시를 둔다. 켠 Expression 은 SQL(agent 의 SQL·다른 Expression 본문·사람이
쓴 Gold SQL)이 `EXPRESSION('name')` 으로 부르고, quvi 가 이름 해소 단계에서 그 본문으로 펼친 뒤 실행한다. 본문의 테이블
이름은 부르는 SQL 의 별칭으로 바뀐다. 펼치지 못하면 짐작하지 않고 문장 전체를 거부한다. 호출은 의존이라 cascade 가 따라간다.

## 1. 맥락 / Context

- 은행 업무의 조건 하나는 지점 코드 수십 개의 목록이다 — "활성 상품" 은 폐쇄 지점 30~40 곳을 `NOT IN` 으로 뺀다. 폐쇄는
  업무 결정이 먼저이고 DB 에 기록할 칸이 없어, 목록의 첫 기록이 Semantic Layer 의 Expression 이다.
- Expression 은 agent 가 **본문을 옮겨 쓰는** 조각이었다. 긴 목록·긴 CASE 를 옮겨 쓰면 LLM 이 항목 하나를 빠뜨리거나
  바꾼다 — error 없이 다른 행을 읽는다. 같은 CASE 를 SELECT 와 GROUP BY 에 두 번 옮기면 두 사본이 갈려 Oracle 이 거절한다.
- 원래 `SemanticRewrite` 에 이름을 컬럼 자리에 그냥 쓰면 본문으로 펴는 경로가 있었다(한 단계만, 표시 없이). 컬럼 이름과
  expression 이름이 같으면 컬럼이 조용히 식으로 바뀌는 자리였고, spec 은 "expansion 단계 없음" 이라고 적고 있었다.

## 2. 결정 / Decision

- **D1. 부를 수 있음은 운영자가 켜는 표시다.** Expression 마다 켜짐/꺼짐이 있고, 켜야 부를 수 있다. 자동으로 정하지 않는다 —
  "기간을 질문에 맞게 바꿔 쓰는 예시" 같은 조각도 조건 모양으로 읽히고, 그것이 그대로 불리면 예시가 정답이 된다.
  표시는 Version 축에 산다(fork·diff·merge·revert·export/import 가 함께 옮긴다). 저장은 본문과 같은 text_store 자리의
  필드 하나다 — 켜진 것만 행이 있다.
- **D2. 켤 수 있는 본문은 세 모양 중 하나다 — 값·조건·목록.** 값은 SELECT 항목 하나, 조건은 술어 하나, 목록은 리터럴을
  쉼표로 이은 것(문자·숫자 한 종류, 중복 없음). 모든 컬럼에 테이블 이름이 붙어야 한다(본문 안 서브쿼리가 세운 이름은 예외).
  JOIN 절·CTE 조각·완성 SELECT·별칭 붙은 항목은 켤 수 없다 — 부르는 자리가 정해지지 않거나 별칭을 바꿔 넣을 근거가 없다.
- **D3. 부르는 글자는 `EXPRESSION('name')` 이다.** 스키마를 붙이지 않은 그 이름의 함수, 따옴표로 감싼 이름 하나. SQL 로
  읽히므로 분석기가 자리를 정확히 안다. 이름은 agent 가 `GetTableSchema` 에서 보는 `expressions[]` 의 그 낱말이다.
  스키마를 붙인 호출(`FIN.EXPRESSION(…)`)은 고객 DB 의 같은 이름 함수라 건드리지 않는다 — 진짜 함수를 부를 유일한 길이다.
- **D4. 모양이 부를 자리를 정한다.** 목록은 `IN ( … )` 의 유일한 항목으로만, 조건은 WHERE·HAVING·JOIN ON·CASE WHEN 의 조건
  자리(AND·OR·NOT·괄호 안 포함)로만, 값은 조건 자리가 아닌 곳에만 선다.
- **D5. 펼침은 이름 해소의 첫 걸음이다.** 펼친 뒤 다시 읽어 model·element 이름 치환을 거친다 — 본문은 agent 가 보는 이름으로
  쓰여 있다. 순서는 format 치환 → (펼침 → 이름 치환) → 값 해소 → 암호화 표시 → access shaping 으로, 후처리 다섯은 그대로다.
  값·조건은 괄호로 싸서 넣는다. 안쪽 호출까지 펴되 3 겹까지다(부르는 SQL 의 호출이 1 겹).
- **D6. 고르지 않는다.** 이름이 없거나, 꺼져 있거나, 자리가 모양에 맞지 않거나, 본문의 테이블이 부르는 SQL 의 FROM·JOIN 에
  없거나 둘 이상이거나(같은 테이블 self-join), 고리·3 겹 초과면 실행하지 않고 거부한다. agent 는 `rejected.error`
  (`expression_*`)와 고칠 문장을 받는다. 짐작해 펴면 error 없이 다른 행을 읽는다.
- **D7. 호출은 의존이다 — cascade 가 거슬러 따라간다.** 지워지는 expression 을 (거슬러) 부르는 expression 도 지워진다 —
  column 의 EXCLUDED·DEPRECATED, table·column 삭제, expression 삭제 모두. expression 삭제는 다른 삭제처럼 먼저 부르는 쪽을
  보여 주고(`cascade=false`) 확인하면 함께 지운다. 이름을 바꾸면 부르는 본문의 `EXPRESSION('옛 이름')` 이 고쳐진다.
  누가 부르는 동안은 끌 수 없고 모양을 바꿀 수 없다. Join 본문에서는 부르지 않는다.
  **agent 의 손잡이도 같은 자리에 선다** — `DeleteExpression` 의 첫 호출은 지우지 않고 `callers`·`dependentContexts` 를
  돌려주고, 운영자가 동의한 뒤에만 `confirm=true` 로 지운다. 끄기·모양 바꾸기 거부는 부르는 expression 을 message 에 담는다.
- **D8. 저장되는 문장은 펼친 뒤의 것이다.** 실행 기록·trace·보고서·agent 가 등록한 gold 는 이미 실행문이라 호출이 없다.
  사람이 쓴 Gold SQL 은 저장할 때 호출만 그때의 정의로 펴 둔다(이름 치환은 하지 않는다) — 뒤에 expression 을 고쳐도
  잣대가 조용히 따라 움직이지 않는다. 펼 수 없으면 저장을 막는다.
- **D9. 쓰기 경로를 지나지 않은 깨진 호출은 version 검사가 ERROR 로 보인다** — merge·JSON import 는 저장 관문을 지나지 않는다.
- **D10. 이름이 컬럼 자리에 그냥 쓰인 것은 펴지 않는다** — 옛 펼침 경로를 걷는다.
- **D11. 연결 시험은 고객 DB 에 `EXPRESSION` 함수가 있으면 알린다** — 표준 JDBC 메타데이터로 보고, 읽지 못하는 드라이버는 넘긴다.

## 3. 다른 길과 버린 까닭

- **Code Mapping 에 실재하지 않는 columnHint 로 목록을 둔다.** 정본 위치는 Expression 과 같다(둘 다 Semantic Layer 의 사본) —
  다른 것은 쓰이는 길이다. 목록이 도구 뒤에 숨어 agent 가 "활성 상품 = 폐쇄 지점 제외" 를 알고, 도구를 부르고, 코드를 옮겨
  써야 한다. 빠뜨리면 error 가 없다. Code Mapping 은 말↔코드 번역이지 거르는 조건의 저장소가 아니다(`code_mapping.md` I11).
- **목록 전용 함수.** 목록만 부를 수 있으면 agent 가 "어떤 것은 부를 수 있고 어떤 것은 없다" 를 따로 배워야 한다. 흔한 것은
  복잡한 WHERE 조건과 GROUP BY 의 CASE 다.
- **`[[name]]` 을 SQL 안에서 편다.** 익숙하고 이름 변경이 이미 따라오지만 SQL 로 읽히지 않아 분석 전에 글자로 바꿔야 하고,
  그러면 별칭을 바꿔 넣을 자리를 모른다. 부를 수 있는 모양을 D2 로 좁힌 뒤에는 함수 꼴이 그 자리를 정확히 안다.
  같은 `[[ ]]` 이 주석에서는 가리킴, SQL 에서는 펼침이 되는 이중 뜻도 피한다.
- **함수 이름 `SL_EXPRESSION`·`SEMANTIC_LAYER_EXPRESSION`.** agent 는 "Semantic Layer" 라는 말을 거의 보지 않는다 — 보는 것은
  `expressions[]` 와 그 `name` 이다. "SL" 은 흔한 약어가 아니고 용어집도 산문 약어로만 둔다.
- **모든 Expression 을 표시 없이 부를 수 있게.** D1 의 까닭.
- **ADR 0001 과의 관계.** 사설 문법의 비용은 "읽고 써야 하는 주체 수" 다. 이 호출을 쓰는 것은 agent 하나이고, 저장·trace·
  보고서·QuviBot 의 실패 분석은 펼친 SQL 만 본다(D8). agent 에게도 숨긴 층이 아니다 — `GetTableSchema` 가 본문 전체와 함께
  `shape`·`call` 을 싣는다.

## 4. 결과 / Consequences

- `GetTableSchema` 는 테이블을 쓰는 expression 에 더해 그것이 부르는 것과 그것을 부르는 것을 함께 싣는다 — 본문에 테이블이
  없는 목록도 그 질의에 필요하다. 켠 것에만 `shape`(value·condition·list)와 `call` 이 붙는다.
- 폐쇄 지점 목록은 여전히 사람이 갱신하는 사본이다 — 이 결정은 사본을 없애지 않고, 그 사본이 글자 그대로 쓰이게 한다.
- 과거 기간을 그때의 목록으로 거르는 일(폐쇄 시점별 조건)은 다루지 않는다 — 목록은 하나의 집합이다.
