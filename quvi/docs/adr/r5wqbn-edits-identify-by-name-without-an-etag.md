# r5wqbn. 편집은 이름으로 대상을 짚고, etag 를 받지 않는다 — Decision Record

> Date: 2026-10-16
> 영향 도메인: quvibot, mcp_server_forward, analytic_layer, agent_custom_context, suggestion, semantic_layer, ui_glossary
> 관계: ADR [e7tgq4](e7tgq4-read-before-edit-evidence-travels-in-the-call-as-an-etag.md) 를 **통째로 대체한다** —
>   read-before-edit 의 증거(etag)를 걷고, e7tgq4 가 걷은 server 의 읽은 기록(read-set)도 되살리지 않는다.
>   신원이 `name` 이 된 것은 ADR [n8m2xq](n8m2xq-expression-and-join-are-name-and-expr.md) 다.

## 0. 요약 / TL;DR

expression·join·context·Analysis Context 의 수정·삭제 여덟 도구는 `etag` 를 받지 않고, 대상을 이름으로 짚는다
(context 는 지금처럼 type·소유자·description 한정자와 함께). 조회 도구는 항목에 etag 를 싣지 않고, 추가·수정 응답도
etag 를 돌려주지 않는다. 사람 사이의 충돌은 쓰는 순간이 아니라 Branch 의 merge(diff·PR 승인)에서 다룬다.

## 1. 맥락 / Context

e7tgq4 의 gate 는 두 가지를 막으려 했다.

- **추측한 신원으로의 편집(blind-edit).** gate 가 expression·join 에만 걸리고 column·table 에는 없었던 이유가 이것이다
  — expression·join 의 신원이 긴 `expr` 전문이라 agent 가 추측한 expr 로 엉뚱한 항목을 짚을 수 있었고, column·table 은
  신원이 이름이라 이름 resolver 가 이미 그것을 막았다. n8m2xq 로 expression·join 의 신원도 `name` 이 됐다. 이름 resolver
  가 wrong-target 을 막는 것은 column·table 에서와 같고, 그 비대칭의 근거가 남지 않았다.
- **session 사이의 lost update.** 읽은 뒤 다른 session 이 바꾼 값을 옛 값 기준 편집이 말없이 덮는 것. 이것을 다루는 자리는
  따로 섰다 — SL version 이 SL data 만이 아니라 prompt·response format·universe 소유 custom context·배선·Test Case·설정·
  Analysis Context 까지 덮고(`sl_version.md` I1), 편집은 Branch 에서 일어난다. 사람마다 자기 Branch 에서 일하는 것이 작업
  형상이라 사람 사이의 충돌은 merge 의 diff 와 PR 승인에서 보인다. 그리고 etag 는 편집 표면의 절반에만 걸려 있었다 —
  column·table 은 처음부터 이 보호 없이 같은 Branch 위에서 고쳐졌다.

version 밖에 있는 것은 개인(user 소유) custom context 하나다. 그것은 소유자(와 그를 대신한 운영자)만 고치고, 고치거나
지우기 직전에 커밋이 찍혀 내 컨텍스트에서 되돌릴 수 있다. etag 가 더하는 것이 없다.

반면 비용은 매 대화 치렀다.

- etag 는 agent 가 옮겨 적어야 하는데 스스로 검증할 수 없는 불투명한 값이다. 옆 항목의 값을 옮겨 적어도 호출한 뒤에야
  거부로 안다.
- context 가 압축되거나 비워지면 이름을 알고 있어도 다시 읽어야 했고, 지우기 전에도 반드시 읽어야 했다.
- 여덟 도구의 schema 와 조회 셋의 설명에 실린 etag 안내가 매 대화에 실렸다.

## 2. 결정 / Decision

1. **수정·삭제 여덟 도구(EditExpression·DeleteExpression·EditJoin·DeleteJoin·EditContext·DeleteContext·
   EditAnalysisContext·DeleteAnalysisContext)는 `etag` 인자가 없다.** 대상은 이름으로 짚는다. 없거나 낡은 증거를 이유로
   거부하는 길도 없다.
2. **조회(GetTableSchema·GetContext·GetAnalysisContext)는 항목에 etag 를 싣지 않고, 추가·수정 응답도 싣지 않는다.**
3. **MCP dispatch 의 "etag 가 빈 write 는 fork 전에 거부" 를 걷는다.** 걸러 낼 대상이 없다.
4. **Suggestion 판정 카드의 [반영] 은 저장된 인자를 그대로 대화의 Branch 에서 실행한다.** 카드가 지금 값을 읽어 증거를
   붙이던 단계가 없다. 카드의 "지금 값" 은 그대로 보여 준다.
5. **사람 사이의 충돌은 merge 에서 다룬다.** 쓰는 순간의 token 으로 막지 않는다.

그대로 두는 것:

- **편집 소비자의 GetTableSchema 는 좁히지 않는다**(top-K 좁히기 없음, 질의할 수 없는 table 도 가리지 않음). 이유가
  바뀐다 — agent 에게 보이지 않는 항목은 agent 가 있는 줄 모르는 항목이라, 같은 것을 하나 더 만들거나 지금 값을 보지
  않고 고친다.
- `NO_OP_EDIT` 검사와 DeleteExpression 의 확인 단계.
- web_quvi 의 tool 카드는 `etag` key 를 계속 가린다 — 옛 대화 기록에 그 key 가 남아 있다.

버린 것:

- **etag 를 선택 인자로 남기기.** 싣지 않아도 통과하는 증거는 보호가 아니고, schema 의 안내와 조회 응답의 값은 그대로
  매 대화의 비용이다.
- **read-set 을 되살리기.** e7tgq4 가 걷은 이유(session 수명과 agent context 수명의 어긋남)가 그대로 남아 있다.

## 3. 근거 / Why

- e7tgq4 가 옳았던 것은 그 시점의 신원과 version 의 넓이에서다. expression 의 신원이 `expr` 전문이던 동안 추측 편집의
  위험은 실재했고, 그 위험이 이름 resolver 로 닫히자 gate 는 column·table 에 없던 보호를 expression·join 에만 거는 꼴이
  됐다.
- lost update 를 쓰는 순간에 막는 것은 하나의 Branch 를 여럿이 함께 쓸 때만 값이 있다. 작업 형상은 사람마다 자기
  Branch 이고, 그 사이의 충돌은 merge 가 diff 로 보여 준다 — 같은 일을 두 자리에서 할 이유가 없다.
- 남는 위험(아래 §4)은 계정 하나를 여럿이 쓰는 배포의 것이고, 그 처방은 계정·Branch 를 가르는 것이다. 그 위험을 위해
  모든 대화가 불투명한 값을 옮겨 적는 비용을 치르는 쪽이 더 크다.

## 4. 함의 / Consequences

- **`quvibot.md`** — §4(1) 의 read-before-edit 강제 invariant 를 걷고 "수정·삭제 도구는 대상을 이름으로 짚는다" 로 바꾼다.
  I11 의 이유, 편집 소비자 축약 금지 invariant 의 이유, expression/join 신원 항목의 etag 문장을 고친다. element 와
  expression/join 사이의 의도된 비대칭 항목은 없앤다 — 비대칭이 남지 않았다.
- **`mcp_server_forward.md`** — I4 의 "read-before-edit 증거는 etag" 문단, `branch` prompt 전환의 etag 문장, tools/call 의
  "etag 가 비면 fork 전에 거부" 를 걷는다. REPORT 표면의 read-before-edit 증거(draftId 별 읽은 VFS path)는 이 결정의
  대상이 아니다.
- **`analytic_layer.md`** — 수정·삭제의 etag 요구를 걷는다.
- **`agent_custom_context.md`** — tool 의 read-before-edit 문장을 걷는다.
- **`suggestion.md`** — [반영] 이 증거를 읽어 붙이던 문장과 "Suggestion 은 etag 를 싣지 않는다" 를 고친다.
- **`semantic_layer.md`** — 편집 소비자의 GetTableSchema 를 좁히지 않는 이유를 고친다.
- **`ui_glossary.md`** — read-before-edit 는 보고서 저작 도구의 gate 만 가리킨다.
- **seed** — 여덟 도구의 schema 에서 `etag` 를, 그 도구들과 조회 셋·Suggest 도구·ReviewSuggestion 의 설명에서 etag
  안내를 걷는다. tool 의 description·parameters 는 제품 소유라 기존 배포도 기동이 맞춘다.
- **받아들이는 것** — 여럿이 계정 하나(그래서 Branch 하나)를 쓰며 같은 항목을 동시에 고치면 나중 쓰기가 말없이 이긴다.
  처방은 계정·Branch 를 가르는 것이다. MCP 에서 거부된 write 가 빈 branch 를 남기던 문제는 gate 와 함께 사라진다.

## 5. 의도된 비대칭 / 예외

- **보고서 저작 도구의 read-before-edit 은 남는다.** 그 도구는 아직 읽지 않은 VFS path 를 고치지 못한다(MCP 의
  REPORT 표면도 같다) — `oldString` 을 정확히 맞추려면 지금 내용을 봐야 하고, 거부 응답이 현재 내용을 실어 주어 재조회
  왕복도 없다. 이름으로 짚는 항목이 아니라 본문 속 문자열을 바꾸는 도구라 이 결정과 사정이 다르다.

## Appendix

### Changelog
- **2026-10-16** — 신규 작성. e7tgq4 를 대체.
