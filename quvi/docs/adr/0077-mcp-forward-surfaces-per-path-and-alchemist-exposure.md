# 0077. 정방향 MCP 를 경로별 표면으로 가르고 Alchemist 를 노출한다 — Decision Record

> ⚠️ **Partially superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the Alchemist MCP surface (`/mcp/alchemist`) is retired; the split of the forward MCP server into per-path surfaces
> stands for the rest.

> ⚠️ **Partially superseded by ADR
> [`fach2e`](fach2e-the-operator-surface-offers-every-tool-quvibot-is-given.md)** (2026-11-26) — §3's allow-list on the
> BOT surface: it now offers every tool QuviBot is wired with, external MCP Servers' tools included, and a deployment
> hides tools with Tool Policy. The per-path surface split stands.

> Date: 2026-08-05
> 영향 도메인: mcp_server_forward (§5 카탈로그 계약·I7 경로·I9 prompts·§6 비대칭), knowledge (EK digest 가 밖의 agent 에게 열린다)
> 관계: ADR [0048](0048-quvi-as-forward-mcp-server-control-plane.md) 이 세운 정방향 서버에 표면 축을 더한다. [0051](0051-mcp-session-to-explicit-state-handle.md) 의 세션·branch pin 모델은 BOT 표면에 그대로 선다. Gold Digger 를 열지 않기로 한 근거는 [0076](0076-gold-digger-deferred-adjudication-and-open-conversation.md) 이 세운 판정 창구 계약이다.

## 0. 요약 / TL;DR

정방향 MCP 서버는 `/mcp` 한 경로에 quvibot 카탈로그 하나뿐이었다. TUI 의 세 mode 가 모두 session + tool agent 로 수렴하면서 "나머지도 MCP 로 낼 수 있나" 가 실질 질문이 됐다.

**표면을 경로로 가른다** — `/mcp/quvibot`(관리 평면)과 `/mcp/alchemist`(EK digest 큐레이션). 한 목록에 합치지 않는다. `/mcp` 는 quvibot 의 **별칭**으로 남긴다(redirect 아님). **Alchemist 7종을 전량 노출**하고, **Gold Digger 는 열지 않는다.**

## 1. 맥락 / Context

정방향 서버는 "headless quvibot" 이다 — LLM 노드도 executor 도 만들지 않고 BOT tool 표면만 조립해 직접 부른다. driver 는 밖의 frontier agent 고, quvi 는 대화를 소유하지 않는다(I9). 따라서 **MCP 로 무언가를 "노출한다" 는 것은 mode 를 노출하는 것이 아니라 그 mode 의 tool 카탈로그를 노출하는 것**이다. TUI 쪽 세션 통합(mode 별 버퍼·resume·compact)은 이 축에 거의 쓰이지 않는다. 공유되는 것은 세션 배관이 아니라 tool 표면 조립 경로 하나다.

그 관점에서 세 mode 를 보면 답이 갈린다.

**Alchemist 는 오히려 quvibot 보다 조건이 좋다.** 도구 7종이 전부 `EkDigestService` 위임이고, 핸들러에도 서비스에도 `versionId`·`VersionWriteGuard` 가 없다. 즉 정방향 서버 구현의 제일 큰 덩어리 — branch pin, main→fork 승격, 채널 포인터, stale pin 거부, `branch` prompt(I1·I2·I9) — 가 통째로 해당 없음이다. read-before-edit 게이트도 없다.

**Gold Digger 는 도구 두 개가 각각 다른 벽에 막힌다.** `ProposeCandidate` 는 운영자 판정이 올 때까지 스레드를 블록하고 콘솔에 picker 를 그리는데, 정방향 transport 는 순수 POST 요청/응답이라 서버→client 채널이 없다(§7). 그리고 이건 배선이 아니라 계약 문제다 — MCP 에서 driver 는 frontier agent 이므로, picker 를 빼고 채택을 인자로 받으면 **agent 가 자기 SQL 을 자기가 채택**한다. `0073` §5 "자기 교정은 허용, 자기 판정은 금지" 와 `0076` §2-2 "채택 창구는 picker 하나" 를 정면으로 깬다. 남는 `RunSql` 은 사실상 임의 SQL 실행이라 §9 out-of-scope 첫 줄이 금지한다.

## 2. 결정 / Decision

1. **표면을 경로가 정한다.** `/mcp/quvibot` = BOT, `/mcp/alchemist` = ALCHEMIST. 표면마다 카탈로그·capability 광고·세션이 따로다. client 설정에는 서버 두 개로 등록되므로 슬래시 네임스페이스도 갈린다.
2. **`/mcp` 는 BOT 의 별칭으로 남긴다 — redirect 가 아니라 같은 핸들러 매핑.** client 설정은 작업자 머신에 있어 서버가 옮길 수 없다.
3. **표면은 `initialize` 때 세션에 각인되고, 다른 표면 경로로 온 세션 id 는 404 다.** 비교는 경로 문자열이 아니라 표면 enum 으로 한다.
4. **branch 축은 BOT 표면에만 건다.** ALCHEMIST 는 pin·fork·채널 포인터를 모두 건너뛰고 `prompts` 를 광고하지 않는다.
5. **표면마다 allow-list 로 좁힌다.** pipeline 이 주는 정의 목록을 그대로 쓰지 않는다.
6. **Alchemist 는 7종 전량 노출**(`DeleteDigest` 포함).
7. **Gold Digger 는 열지 않는다.**

### 버린 접근

**(가) 한 서버에 카탈로그 합치기.** 24종이 한 `tools/list` 에 섞이고, BOT 에만 유효한 `branch` prompt 가 alchemist 도구에도 걸린 것처럼 보인다. 표면마다 계약이 다른데 창구가 하나면 그 차이를 client 가 알 방법이 없다.

**(나) `/mcp` → `/mcp/quvibot` HTTP redirect.** 표면이 생긴 뒤 이름 없는 경로가 "기본" 으로 읽히는 문제는 실재하지만, redirect 는 대가가 크다 — POST redirect 에서 `Authorization` 을 떼는 HTTP 스택이 있어 자격이 조용히 탈락하고(`initialize` 는 api key + password 를 헤더로 싣는다), 301/302 는 method 를 GET 으로 격하하며, quvi context-path(`/v3`)가 섞인 `Location` 을 프록시가 다시 써야 한다. 별칭 매핑은 관측 가능한 결과가 같고 이 셋이 전부 없다.

**(다) `/mcp/**` 와일드카드 매처.** `/mcp/oauth/**`(client 축 OAuth)가 형제 경로라 함께 잡힌다.

**(라) Gold Digger 를 비동기 판정으로 열기.** 후보를 판정 대기 큐에 넣고 즉시 반환하는 안. 기술적으로 가능하고 `0076` 의 보류(DEFERRED) 의미론과도 맞물리지만, `0073` 의 핵심 이득 — 거절 이유가 별도 배선 없이 같은 컨텍스트에 즉시 쌓이는 것 — 이 사라진다. **MCP 전용 판정 모델을 새로 설계하는 별건**이라 이 결정에 얹지 않는다.

## 3. 근거 / Why

**표면을 가르는 기준은 취향이 아니라 branch 축이다.** BOT 의 대상(semantic layer)은 branch 로 버전이 갈려 pin·fork·포인터·prompt 가 전부 필요하지만, EK digest 는 `versionId` 를 아예 모른다. 한 표면에 두 계약을 담으면 절반에만 유효한 기계를 나머지 절반이 이고 다닌다. 경로를 가르면 그 기계가 애초에 안 걸린다.

**매처를 하나로 유지하는 것이 이 변경의 안전 핵심이다.** 정방향 경로 목록은 정반대 목적 두 곳에서 쓰인다 — 2-layer 전략은 "매칭되면 처리", api key 전략은 "매칭되면 손 뗀다"(I8). 목록을 두 벌로 갈라두면 언젠가 한쪽만 갱신돼 **새 엔드포인트가 password 없이 1-layer 로 조용히 통과**한다. 표면을 늘리는 비용을 "매처 한 줄" 로 묶어두는 것이 이 형태의 값어치다.

**allow-list 가 아니면 남의 도구가 샌다.** alchemist handler 목록 끝에도 `McpToolHandler`(quvi 가 client 로 붙은 외부 MCP 서버로 나가는 역방향 패스스루)가 달려 있다. 게다가 tool 정의 로더는 대상 노드 매핑이 비면 "첫 tool-bearing step" 으로 fallback 하므로, 필터가 없으면 BOT 정의가 alchemist 카탈로그에 실릴 수도 있다. allow-list 는 두 경로를 한꺼번에 닫는다.

**`DeleteDigest` 노출은 위험을 몰라서가 아니라 알고 내린 결정이다.** EK digest 에는 branch 안전망이 없다 — BOT 의 write 는 non-main branch 에 떨어져 병합 전까지 되돌릴 수 있지만, digest write 는 호출 즉시 라이브 데이터에 확정되고 `DeleteDigest` 는 하드 삭제 + 고아 origin 동반 정리다. 그럼에도 전량을 여는 근거는 이 표면의 소비자가 **신뢰된 운영자의 frontier agent**(§2)이고, 큐레이션에서 은퇴 판단을 빼면 반쪽이 되기 때문이다. 무인 정비 agent(`ASSAYER_ALLOWED_TOOLS`)의 코드 floor 와는 층이 다르다 — 그쪽은 사람이 루프에 아예 없다.

**"branch 가 없어 간단하다" 를 "위험이 적다" 로 읽으면 안 된다.** 이 둘이 같은 사실의 양면이라는 것이 이 결정에서 가장 오해하기 쉬운 지점이고, 그래서 코드 주석·spec 양쪽에 남긴다.

## 4. 함의 / Consequences

- **`mcp_server_forward.md`** — §5 `tools/list` 계약이 "BOT 17종" 단수에서 표면별 카탈로그로 바뀐다. I7 에 경로 목록과 매처 단일화가 들어간다. I9 의 prompts 는 branch 표면 한정임이 명시된다. §6 에 branch 안전망 비대칭이 추가된다. §9 out-of-scope 에 Gold Digger 축의 근거가 남는다.
- **`knowledge.md`** — digest write/삭제가 TUI Alchemist 말고 MCP 표면에서도 도달 가능해진다. 저장 계층·계약은 불변.
- **egress** — digest 내용이 밖의 model 로 나간다. §6 이 이미 세운 all-or-nothing(`quvi.mcp-server.enabled`)에 흡수되며 별도 knob 을 만들지 않는다.
- **web_quvi 프록시** — 투명 pass-through 성질은 그대로이고, 경로 allow-list 만 늘어난다. **nginx 는 무변경**(`location / → web-quvi` 가 하위 경로까지 보낸다).
- **client 설정** — 운영자는 표면마다 서버를 하나씩 등록한다. `/mcp` 를 쓰던 기존 config 는 그대로 동작한다.

**잃는 것.** ① 경로 하나가 서버 하나였던 단순함 — 이제 "어느 표면인가" 가 세션 상태의 일부다. ② `/mcp` 별칭이 남는 동안 같은 표면에 이름이 둘이다. 표면이 canonical 로 옮겨간 뒤 정리한다.

## Appendix

### Open questions

- **Gold Digger 축** — 판정을 비동기로 돌리는 설계(§2 버린 접근 (라))가 실수요로 오면 그때 별건으로 착수한다. 그 전엔 Gold Digger 는 사람이 지켜보는 채널(TUI)에만 있다.
- **`/mcp` 별칭 은퇴 시점** — client config 가 canonical 로 옮겨간 것을 확인할 방법이 서버에 없다(접속 로그로만 추정). 접속이 끊긴 것을 확인한 뒤 지운다.

### Changelog
- **2026-08-05** — 신규 작성. 표면을 경로로 분할, `/mcp` 를 별칭으로 강등, Alchemist 7종 노출, Gold Digger 미노출 확정.
