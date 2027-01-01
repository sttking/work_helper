# n8m2xq. Expression·Join 은 name 과 expr 두 필드이고, 설명은 expr 안 주석이다 — Decision Record

> Date: 2026-10-14
> 영향 도메인: semantic_layer, retrieval, quvibot, agent_custom_context, pipeline
> 관계: ADR [`0001`](0001-smq-deprecation.md) 의 "expression `name`/`label` 폐기" 를 **되돌린다** — 이름을 다시 두되
>   이유가 다르다(아래 D1). description 필드는 없앤다.

## 0. 요약 / TL;DR

Expression·Join 은 **name** 과 **expr**(SQL) 두 필드만 갖는다. 정체는 name 이고, 설명은 필드가 아니라 expr 안의
`/* */` 주석이다. 주석·custom context 본문 속 `[[이름]]` 인용이 Expression·Join 을 name 으로 가리키고, **참조 검사**
버튼이 깨진 참조를 보인다.

## 1. 맥락 / Context

- description 이 expr 을 말로 다시 풀어 쓴 글이 되기 쉽고, expr 이 바뀌어도 따라 바뀌지 않아 어긋난다. 같은 정보를 두 번
  싣는 만큼 매 질문의 context 도 늘어난다.
- Expression 끼리 서로를 가리키는데 산문 참조라 대상이 사라지거나 바뀌어도 알 수 없다.
- Skill·memory 는 agent 가 SL 의 이름을 믿고 쓰는 지식인데 이름이 바뀌거나 사라져도 알려 주는 곳이 없었다.
- 0001 이 name 을 없앤 이유는 agent 가 expr 본문을 자기 SQL 에 직접 inline 하므로 이름이 실행 중 식별자가 아니라는
  것이었다. 그 이유는 지금도 맞다.

## 2. 결정 / Decision

- **D1. 식별자는 name 이다.** 이름의 쓰임은 실행이 아니라 **인용 대상**이다 — 한 version 안에서 유일하고, 테이블 이름과
  같을 수 없고, 점·대괄호·줄바꿈을 쓸 수 없다. 주석만 고쳐도 같은 항목의 수정이라 식별이 주석에 흔들리지 않는다.
- **D2. 설명은 expr 안 `/* */` 주석이다.** 재진술이 생길 자리가 없고, 설명이 그 SQL 바로 옆에 있다. Retrieval 색인·인용
  검증은 주석을 읽는다. 한 줄 주석은 쓰지 않는다.
- **D3. expr 은 text_store 에 둔다.** 주석이 들어가면 한 문자열이 4000자를 넘는다.
- **D4. 인용은 `[[이름]]`, 검사는 경고다.** 대상은 Table·Column·Expression·Join 의 설명과 켜져 있는 Universe 소유
  Skill·memory 본문이다. 개인 소유는 대조할 카탈로그가 없어 대상이 아니다. 결과는 **참조 검사** 버튼을 눌렀을 때만
  나온다. rename 은 인용을 따라 고쳐 쓴다.
- **D5. 여러 expression 에 걸친 쿼리 조립 절차는 Skill 로 옮기지 않는다.** Skill 본문의 참조 검사·rename 이 자리를
  잡기 전까지 그 글은 그것이 가리키는 항목 옆에 둔다.

## 3. 결과 / Consequences

- agent 도구의 대상 지정이 expr 문자열에서 name 으로 바뀐다(AddExpression·EditExpression·DeleteExpression·AddJoin·
  EditJoin·DeleteJoin 과 짝의 Suggest 도구).
- 기존 행의 name 은 이행에서 `expression_{id}`·`join_{id}` 임시 이름이 붙고 description 은 expr 맨 앞 주석으로 합쳐진다.
  의미 있는 이름은 Branch 에서 차례로 바꾼다.
- export 는 `name`·`expr` 이고, 옛 export(name 없음·description 있음)는 임시 이름과 주석 합치기로 읽는다.
