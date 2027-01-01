# 0137. 실행 추적 화면의 이름은 Trace 이고, 옛 주소는 남기지 않는다 — Decision Record

> Date: 2026-09-09
> 영향 도메인: web_integration · ui_ux · trace

## 1. 맥락 / Context

운영자 화면의 GNB 레일에 `History` 라는 항목이 있었고 주소는 `/admin/history` 였다. 이 화면이
실제로 하는 일은 `trace.md` 가 정의한 4계층(Session / Workflow / Node / Generation)을 펼쳐 보이는
것이다 — 기본 진입이 발화(Workflow) 목록이고, 상세에서 아코디언으로 `nodeStateJson` 과 각
Generation 의 prompt·output 까지 내려간다.

그런데 `trace.md` §1 은 그 위에 서는 두 소비자를 이미 다른 이름으로 갈라 놓았다:

> 사용자에게 "이 질문이 어떻게 처리됐는지" 보여주는 **history** 와 운영자가 "이 호출이 어디서
> 어떻게 동작했는지" 디버깅하는 **observability** 모두 같은 trace 위에서 이루어진다.

`/admin/history` 는 admin floor 뒤에 있고 GNB 주석도 "장애 중에 여는 화면" 이라고 적는다. 즉
뒤쪽(운영자 디버깅) 소비자인데 앞쪽(사용자) 이름을 달고 있었다. 같은 사실을 읽는 agent 쪽 창구는
`getWorkflowTrace` 이고, `ui_ux.md` I8 도 이 화면을 사례로 들 때 "실행 추적" 이라고 쓴다 — 세 자리
중 화면 라벨 하나만 다른 단어를 썼다.

여기에 `/admin/history/{workflowId}` 가 `workflows/{workflowId}` 로 보내는 리다이렉트가 하나
있었다. 주석은 "옛 admin_quvi path 호환" 이었고, admin_quvi 는 monorepo 통합(ADR 0002·0104)으로
이미 사라진 앱이다.

## 2. 결정 / Decision

**화면의 이름을 `Trace` 로 하고, 주소를 `/admin/trace` 로 옮긴다.** 라벨·주소·컨트롤러·템플릿·
정적 모듈이 모두 그 이름을 쓴다.

**옛 주소는 리다이렉트로도 남기지 않는다.** `admin_quvi` 호환 리다이렉트를 지우고, `/admin/history`
도 대체 경로 없이 사라진다. 저장소 안의 링크(GNB · VoC 상세 · 오류 화면 · 페이지네이션)는 새
주소로 함께 옮긴다.

**버린 대안 — `Agent Trace`.** direct NL2SQL caller(`/nl2sql`) 진입 workflow 도 같은 목록에
들어오고 그것은 대화가 아니다. 발화/세션 토글이 존재하는 이유가 바로 그 비대칭
(`conversation.md` I2)이라, "Agent" 를 붙이면 이 화면이 덮는 절반을 이름에서 지운다. 바로 아래
묶음의 `Agent Test` 와 눈으로 붙는 것도 값이다.

**이름은 판독 스택 끝까지 간다.** 화면 라벨에서 멈추지 않고 `quvi` 의 판독 표면
(`/history/*` → `/trace/*`, `TraceController` · `TraceReadService` · `TraceQueryRepository` ·
`dto.trace`)과 web_quvi 의 소비 계층(`TraceService` · `QuviTraceApiClient` · `dto.trace`)까지
같은 낱말을 쓴다. 두 아티팩트는 lockstep 으로 굴러가므로(ADR 0002) wire 이름을 함께 옮기는 데
드는 값이 없다.

**chat part 의 `history` 는 건드리지 않는다.** `ConversationHistoryService` · `ChatHistoryController`
가 다루는 것은 사용자에게 대화 기록을 보여주는 자리이고, `trace.md` 어휘에서 그쪽이 정확히
"history" 다.

## 3. 근거 / Why

**라벨은 이 화면의 유일한 이름이 아니라 세 이름 중 하나다.** 사람이 보는 자리와 agent 가 읽는
자리가 같은 사실을 다른 단어로 부르면, 운영자가 agent 에게 "이 trace 좀 봐" 라고 했을 때 자기가
방금 본 화면과 같은 것인지 알 수 없다. `ui_ux.md` I1 이 읽기 창구가 여럿인 것을 허용하는 근거는
"갈릴 상태가 없다" 인데, 이름이 갈리면 상태는 안 갈려도 사람이 갈린다.

**리다이렉트를 남기는 쪽이 오히려 비싸다.** `ui_ux.md` I3 은 밖에 낸 계약은 회수되지 않는다고
말하고, 그 대우는 *내지 않은 것에는 회수할 계약이 없다* 는 것이다. 이 주소의 소비자는 이 저장소
안의 화면과 링크뿐이라 지켜 줄 밖이 없다. 반면 리다이렉트는 죽지 않는 이름을 코드에 남기고,
다음 정비자는 그것을 "아직 누가 쓰는 이름" 으로 읽는다 — 실제로 이 리다이렉트는 그렇게 3년치
사라진 앱의 이름을 컨트롤러 안에 살려 두고 있었다.

**부등호가 뒤집힌 지점은 소비자의 위치다.** 통합 직후에는 옛 admin_quvi 북마크를 든 운영자가
실재할 수 있었고 그때 리다이렉트 한 줄은 쌌다. 지금은 그 앱도, 그 배포도, 그 북마크의 주인도
없다. 남은 것은 이름뿐이고 이름은 비용만 낸다.

## 4. 함의 / Consequences

- **`web_integration.md`** — "admin history view" 절이 "admin trace view" 로 바뀌고, 3-tier 주소가
  `/admin/trace` 계열로 정착한다. 목록의 기본 단위가 발화이며 세션 토글이 함께 있다는 사실과 그
  이유(direct caller 에는 session 이 없다)를 본문이 명시한다. 옛 주소를 남기지 않는다는 것도
  이 절이 정착시킨다.
- **`trace.md`** — 4계층 entity 정의와 소유권은 그대로다. 이 결정이 고정한 것은 그 위에 서는
  **운영자 화면의 이름**이며, "history" 라는 낱말은 이 spec 이 이미 쓰던 대로 *사용자에게 보여주는
  쪽* 을 가리키는 자리에 남는다.
- **`ui_ux.md`** — I8 이 사례로 드는 "실행 추적" 이 이제 화면 라벨과 같은 낱말이 된다. invariant
  자체는 바뀌지 않는다.

## 5. 의도된 비대칭 / 예외

- **`history` 라는 낱말은 chat part 에 그대로 남는다.** 운영자 화면이 Trace 로 옮겨간 뒤에도
  `ConversationHistoryService` · `ChatHistoryController` 는 그 이름을 유지한다. 코드 전체를
  grep 하면 두 낱말이 공존해 rename 이 덜 끝난 것처럼 보이지만, 그것이 `trace.md` 가 세운 구분
  그대로다 — 사용자에게 보여주는 쪽이 history, 운영자가 디버깅하는 쪽이 trace.

## Appendix

### Changelog
- **2026-09-09** — 신규 작성. 화면 라벨·주소를 Trace 로 옮기고 admin_quvi 호환 리다이렉트를 제거.
  판독 스택(quvi `/trace/*` seam 포함)의 이름도 함께 옮김.
