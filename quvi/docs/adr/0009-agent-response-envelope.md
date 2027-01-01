# 0009. 통합 Agent 응답 envelope (`AgentResponse` + content parts) — Decision Record

> ⚠️ **Partially superseded by ADR [`0040`](0040-supervisor-nl2sql-absorption.md)** (2026-07-04) — supervisor→nl2sql 흡수.
> 흡수 후 quvi 는 chat 용 `AgentResponse` 를 생성하지 않는다 — raw `Nl2sqlResponse`(flat) 를 반환하고,
> content-parts envelope 매핑은 web_quvi(`Nl2sqlEnvelopeMapper`)가 소유한다. 아래 envelope 구조·part
> 계약은 유효하되 "생산 주체 = supervisor" 서술은 옛 것이다.
>
> Date: 2026-06-07
> 영향 도메인: `web_integration.md`, `conversation.md`, `web_quvi.md`

## 1. 맥락 / Context

내부 agent 응답 DTO(`ChatResponse` 등)는 flat 도메인 필드(`sql`/`finalAnswer`/`resultData`/
`columnMetadata`/`rowCount`/…)를 top-level 에 늘어놓았다. 단일 NL2SQL agent 엔 충분했지만:
- 세부 필드가 바뀌거나(예: sql 표현 변경), 개발 중인 reportAgent 가 필드를 대량 추가하거나,
  quvibot 에 HITL 이 들어오면 — **DTO·클라이언트(web_quvi·frontend·TUI)가 같이 깨진다.**
- agent 마다 응답 모양이 제각각이라 클라이언트가 agent 별로 분기.

flat 필드를 늘리는 방향은 agent/도구가 늘수록 깨지기 쉬운 계약을 만든다.

## 2. 결정 / Decision

**내부 agent 응답을 안정 envelope `AgentResponse` + 확장 가능한 typed content `parts` 로 통합한다.**

- `AgentResponse{ status(COMPLETED|NEEDS_INPUT|FAILED), workflowId, sessionId, turnType,
  content: List<ContentPart>, interrupt, error, usage }`. top-level 은 camelCase 유지(기존 소비 호환).
- `ContentPart` = sealed union, Jackson 다형(`data_type` discriminator, snake_case — web_quvi
  UI ContentItem 컨벤션 1:1). 초기 집합: `TextPart` · `TablePart` · `DataPart`(open escape hatch).
- **Forward-compat 불변식**: 모르는 `data_type` 은 `DataPart` 로 역직렬화되고 클라이언트는 무시한다
  — 새 part/agent 추가가 기존 소비자를 깨지 않는다(additive evolution).
- 세부(finalAnswer/sql/table)는 part 로 내려간다 → flat 필드 churn 이 envelope·클라이언트를 안 건드림.
- 채택 범위: 내부 소비자만 있는 chat(완료) · reportAgent · quvibot. **외부 노출 `nl2sql` direct 계약은 불변.**
- 버린 접근: flat 필드 유지·확장(깨지기 쉬움), 모든 agent 를 한 wire 로(quvibot streaming 은 다른 패러다임 — 어휘만 공유).

## 3. 근거 / Why

Anthropic `content` blocks / OpenAI `output` items 와 동형인, 검증된 "안정 envelope + typed parts"
패턴. quvi 가 이미 TUI wire 에 sealed union 을 쓰므로 idiomatic. 부등호: agent/도구가 늘어나는
방향(MCP orchestration)에서 flat 확장의 깨짐 비용 > envelope 도입 1회 비용. `DataPart` open
escape hatch 가 "굳기 전엔 open, 굳으면 typed 승격" 을 허용해 과추상도 under-typing 도 피한다
(실현된 기본값은 "승격하지 않고 open 유지"; 승격은 신호-게이트 예외 — §5.1). nl2sql 을 뺀 건
그것만 외부 B2B 계약이라 변경 비용·리스크가 다른 부등호를 갖기 때문.

## 4. 함의 / Consequences

- **`web_integration.md`** — chat 응답 = `AgentResponse`(구 flat `ChatResponse` 폐기). §Glossary 갱신.
- **`conversation.md`** — message persistence 가 envelope content part 순회로 ContentItem 조립.
- **`web_quvi.md`** — `ChatMessageService` 가 flat-key 추출 → part 순회. frontend `supervisor-message.js`
  가 part → render content-item reshape. 둘 다 모르는 part skip.
- 코드: quvi `dto/agent/**`(envelope·parts·Interrupt·`AgentResponseMapper`). `ChatResponse` 삭제.
  chat producer(SupervisorService·ChatController·ChatWebSocketHandler) envelope 반환.

## 5. 의도된 비대칭 / 예외

- **nl2sql direct 는 flat `Nl2sqlResponse` 유지** — 외부 계약이라 envelope 미적용(의도적 비대칭).
- **quvibot 은 envelope 을 반환하지 않고 streaming wire 유지** — 단 `ContentPart`/`Interrupt`
  어휘만 공유(HITL·tool 결과). 다른 transport, 같은 vocab.

### 5.1 DataPart → typed part 승격 규율 (실현된 정책)

§3 의 "굳으면 typed 승격" 은 *자동 종착이 아니다.* 실현된 기본값은 **"승격하지 않고 `DataPart`
유지"** 이며, 승격은 두 신호가 모두 찰 때만 검토하는 예외다. 신호는 런타임 메트릭이 아니라
**사람이 그 shape 를 얼마나·왜 건드려 왔나(편집 이력)의 관찰**이다.

- **readiness** ("굳었나 — 타이핑이 안전·저렴한가"): ① payload 키가 최근 ~2 릴리스 변경 0(git
  이력) ② 각 키 nullability·타입 확정 ③ 같은 shape 를 읽는 소비자 ≥2.
- **trigger** ("지금 타이핑하면 값어치 있나"): ① untyped 라 소비자 버그 실제 발생 ② 3번째
  소비자가 같은 추출을 또 복붙 ③ flat 단일소스화로 `DataPart` 가 유일 출처가 됨.
- 승격 = `readiness ∧ trigger`. 하나라도 안 차면 `DataPart` 유지가 정당한 닫음(과추상 회피).

**quvi 한정 부등호 — typing 의 안전 상한이 구조적으로 낮다.** 대다수 part 는 producer 가 Java,
**terminal consumer 가 web_quvi/frontend 의 JavaScript** 다. typed 승격이 잡는 건 producer(Java)
측 컴파일 체크뿐이고, *정작 비싼* Java↔JS key-mismatch silent(`web_integration.md` I15 언어
경계)는 JS 에 컴파일 체크가 없어 typing 과 무관하게 안 잡힌다. 그래서 "untyped 가 무섭다" 논거가
quvi 에선 약해지고 — **기본값이 "DataPart 유지"** 로 기운다. 진짜 안전망은 typing 이 아니라
**forward-compat 불변식**(`defaultImpl=DataPart`, §2)이다: 안 굳혀도 unknown part 는 무시되어
아무도 안 깨지므로, typing 은 *필수가 아니라 선택적 2차 투자*다.

**정적 규율** (새 `ContentPart` 추가 시 반복 판단 회피): 범용·저-churn·다(특히 Java)소비
*primitive* 는 처음부터 typed(`TextPart`/`TablePart`); 한 도메인의 *어리거나 JS-terminal 인
payload* 는 `DataPart`. typed part 안의 미동결 가지도 loose 가 idiomatic — 선례
`TablePart.queryBreakdown` 의 `JsonNode`("실사용 검증 후 typed 승격" 주석).

적용: report wire = `DataPart` 영구 유지(readiness○/trigger△),
quvibot HITL = 트리거 시 `Interrupt` 에 typed variant(단 escape hatch 없음 — §5). 도메인별
적용·재개조건은 owning spec(`web_integration.md`·`quvibot.md`)이 소유.

## Appendix

### Changelog
- **2026-06-07** — 신규 작성. chat 경로(quvi+web_quvi+frontend) envelope 전환 + foundation 타입 채택.
- **2026-06-22** — report wire **flat 키 제거 + producer 대칭**(DataPart-단계 2건 졸업).
  `htmlCss`/`suggestedTitle`/`templateSource`/`draftId` flat 키를 WS 결과 프레임 body 와 consumer
  `extractReportResult` fallback 에서 제거 — report 응답은 `content:[{data_type:"report", …}]` 단일 소스.
  **producer 대칭**: `CustomReportGenerateResponse` 에 `content` + `toReportContent()` helper 추가, 직접
  HTTP(sync-chip-delete) 응답도 envelope 를 싣는다(WS·HTTP 동일 DataPart shape). dual-emit 소멸로 1MB
  프레임(ADR 0017) 헤드룸 회수 — `CustomReportResultFrameSizeTest`(property) 잠금. golddig 은 소비자 0,
  영구 `DataPart` 유지. typed 승격(`ReportPart`)은 열린 채로 뒀다.
- **2026-06-25** — **승격 규율 정착(§5.1).** report `ReportPart` 승격 가닥을
  영구 `DataPart` 유지로 닫고(readiness○/trigger△), quvibot vocab-share 를 "트리거 시 typed
  `Interrupt` variant" 로 졸업. 이 과정에서 도출한 `DataPart`→typed 승격 규율(readiness∧trigger
  절차, quvi 의 Java-producer/JS-consumer 비대칭, forward-compat 가 진짜 안전망)을 §5.1 로 정착 —
  §3 의 "굳으면 승격" 을 "기본 = 안 굳힘, 승격은 신호-게이트 예외" 로 정밀화. 도메인 적용은
  `web_integration.md`("report 종단 body content part")·`quvibot.md`("HTTP channel interactive
  confirm"). 코드 변경 0(문서만).
