# 0007. action seam — QUVI는 write SQL을 쓰지 않고 정책-보유 도구를 *호출*한다 (MCP = thin-waist)

> ⚠️ **Partially superseded by ADR [ettnq4](ettnq4-a-statement-that-is-not-read-only-runs-once-a-person-approves-it.md)** (2026-12-06) — "QUVI never runs write SQL" (§0, §2(1)) no longer holds: a statement that is not read-only runs through `ExecuteSql` when its DB Source has writes on and a person approves it. Still in force: business policy (limits, approvals, business hours) stays in the action system and quvi calls that system's tool rather than copying the policy; MCP as the thin waist; the `McpToolClient` seam.

> Date: 2026-06-05
> 영향 도메인: `mcp_client.md`(신규), `nl2sql_runtime.md`, `quvibot.md`, `pipeline.md`, `knowledge.md`, `auth_and_roles.md`. [[0005-federation-execution-model]] 의 *action축* 형제(federation = data축).

## 0. 요약 / TL;DR

read 전용이던 QUVI에 "분석한 대로 실행"을 넣어야 하는 요구(분석→입금, 사내 직접 write,
공장 재고→SAP)가 쌓였다. 결정: **QUVI는 write SQL을 절대 실행하지 않는다 — write는 항상
*정책을 이미 인코딩한 행동 도구의 호출*로만 한다.** 진짜 축은 read/write가 아니라 *정책을
누가 소유하나*다. read의 제약은 substrate에 사는 capability(read-only grant), write의 제약은
app 티어에 사는 policy(한도·승인·영업시간)다 — policy는 행동 시스템(코어뱅킹·SAP·GWS)에 *이미
있다*. QUVI가 그걸 재인코딩하면 (a) 정책의 두 번째 사본을 만들어 drift하거나 (b) 정책 티어
자체(풀 SI)가 된다. 그래서 QUVI는 정책을 *구현*하지 않고 *가진 시스템을 호출*한다 — federation의
"데이터는 source에 머물고 지능이 읽으러 간다"의 action판 동형("정책은 행동 시스템에 머물고
QUVI가 호출하러 간다"). 그 호출 seam의 thin-waist 표준 = **MCP**(A2A는 컨텍스트 재분리,
OpenAPI는 bridge→MCP로 수렴). QUVI는 MCP wire가 아니라 내부 `McpToolClient` 추상에 결합해
교체 가능성을 확보한다. **1차 구현 = MCP client(외부 도구 소비, read-only)**; write의 안전장치
(preview-confirm·argument provenance binding·per-user identity 전파)는 채택된 방향이나 미구현.

## 1. 맥락 / Context

QUVI는 출범 이래 **고객 DB에 read-only로만 붙었다** — `ExecuteSql`의 compile gate가 read-only
AST를 *capability로* 강제(blocklist 아님), 한 connection에 단일 SELECT를 쏘는 게 전부였다.
그런데 "분석으로 끝나지 말고 그 결과대로 *행동*하고 싶다"는 요구가 세 모양으로 쌓였다:

| 케이스 | 원하는 행동 | 정책이 사는 곳 |
|--------|-------------|----------------|
| **출금 많은 계좌에 100만원 입금** | 분석→입금 트랜잭션 | 코어뱅킹 API (한도·플래그·승인) |
| **사내 GWS QUVI "DB를 우리가 소유하니 직접 쓰자"** | 메타데이터 갱신 | GWS API (메타DB는 GWS 활동의 *투영*, truth 아님) |
| **공장 재고 → SAP** | 재고 반영 | SAP BAPI (모든 검증이 거기 산다) |

세 경우 전부 "QUVI가 SQL을 못 쓴다"가 갭이 아니다 — **행동 시스템은 이미 있고**, 갭은 "QUVI가
그 시스템을 *호출*하고 결과를 분석과 같은 대화로 엮지 못한다"는 것이다. 사내 사례에서 "별도
write 에이전트가 redundant하다"던 불편의 진짜 정체도 SQL 부재가 아니라 **분석 컨텍스트와 실행
컨텍스트의 분리** — 실행 에이전트가 분석의 *산출물*(실제 결과 행·추론)을 못 보고 prose 요약에서
의도를 재구성(lossy handoff)해서 "분석대로"가 "다시-서술한 대로"로 변질된다.

이 결정은 cross-cutting이다: ExecuteSql의 read-only 경계, agent의 tool-calling 루프, 외부
시스템 인증, EK의 tool-call-only 패턴을 가로지른다. 한 번 "write를 어떻게 다루나"를 잘못
고르면(예: write SQL을 쥐거나, 정책을 ontology에 박거나) 되돌리는 비용이 크고 제품을 SI로
미끄러뜨린다 → ADR.

> 설계 논의 원본(전략 framing 포함 — orchestrator positioning, 동심원 monopoly)은
> `knowledge-storage/thinking/action_orchestration_thesis.md`.
> 본 ADR은 그 노트에서 *아키텍처 결정·불변식*만 동결한다. 제품 전략(specialist-not-generalist,
> middle node, monopoly doctrine)은 ADR/spec 대상이 아니므로 thinking에 잔류한다.

## 2. 결정 / Decision

**(1) never-write-SQL.** QUVI는 write/DML/DDL SQL을 실행하지 않는다. 부작용은 항상 *정책을
인코딩한 외부 행동 도구의 호출*로만 일어난다. read의 capability gate(read-only AST)는 유지된다.

**(2) transport-not-policy.** QUVI는 connector(transport/shape 어댑터 — "이 도구를 이 인자로
불러 이 결과를 받아")는 쥐지만 policy(검증·인가·비즈니스 룰 강제)는 절대 쥐지 않는다. "고객 X
입금 한도=100만원"을 QUVI 안에 쓰는 순간 선을 넘은 것 — 그건 행동 시스템의 일이다. 메타레이어/
ontology의 역할은 행동의 *서술*(무엇이 있고 무슨 의미고 어떻게 부르나)이지 *강제*가 아니다.

**(3) co-location.** 행동 도구는 *분석을 한 바로 그 에이전트의 같은 workflow/컨텍스트*에 쥐어준다.
"MCP 행동만 하는 별도 QUVI"로 라우팅하지 않는다 — 그건 §1의 컨텍스트 분리를 새 옷으로 재현한다.
이는 [[0001-smq-deprecation]] 이후 정착된 one-turn=one-workflowId(parent/child로 노드 숨긴 옛
설계를 *되돌린* 결정)의 연장이다.

**(4) argument provenance binding (write 한정, 미구현).** "분석대로 실행"의 correctness는 행동
인자가 분석 *산출물(실제 result rows)* 에 바인딩될 것을 요구한다 — prose 요약에서 계좌번호를 다시
타이핑(자릿수 누락·전치)하지 않는다. confirm preview가 출처를 표시(`deposit(acct ← 3단계 쿼리
결과 acct 컬럼, amount=1,000,000)`).

**(5) preview-then-confirm gate (부작용 도구 한정, 미구현).** 행동 시스템은 *정책 위반*은 막지만
*valid-but-wrong write*(100만원 대신 1000만원)는 기꺼이 실행한다 — read는 재질의로 복구되나 이건
비가역. 부작용 도구는 제안→preview 렌더→사람 confirm 후에만 발화한다. `DRY_RUN`+`ReQuestion`
(termination-matrix)의 확장.

**(6) MCP = thin-waist, 내부 추상에 절연.** 에이전트↔외부 정책시스템 seam의 1차 표준은 MCP다.
A2A(agent 위임)는 컨텍스트를 재분리하므로 (3)과 충돌, OpenAPI/REST는 *오늘의 bridge*이나 제대로
하면 MCP 재구현으로 수렴하므로 *secondary on-ramp*. QUVI는 MCP wire 디테일이 아니라 내부
`external action/tool` 추상(`McpToolClient` 인터페이스)에 결합한다 — 공식 MCP Java SDK / stdio
transport로 갈아끼워도 상위(registry·handler·discovery)는 그대로 돈다. 도구 스펙의 정본은 원격
서버이며 quvi DB(`quvi_tool`)에 복사하지 않는다(정책/스펙 사본 제조 회피, (2)와 동근).

**(7) identity 전파는 QUVI의 숙제 (미구현).** MCP가 강제하는 건 authz지 authn("누구로서
호출")이 아니다. 멀티유저 chat QUVI에서 행동이 *질문한 사용자로서* 안 나가고 god-cred로 나가면
권한 상승 — write는 행동이 귀속·비가역이라 급소다. "질문한 사용자로서 실행"은 *어느 프로토콜이든*
QUVI가 푼다 — 그 인증 모델은 (8)에서 동결한다. MVP의 connection별 static bearer(`McpServer.authToken`)는
deprecated placeholder다.

**(8) MCP client 인증 = 2점 모델(무인증 | OAuth 2.1), shared-secret 중간 티어 없음 (구현 완료 — Phase 2, 2026-06-06).**
보호된 도구의 유일한 인증 경로는 OAuth 2.1이다 — quvi는 표준 MCP **OAuth client**를 구현한다:
401→Protected Resource Metadata/AS discovery(RFC 9728/8414), authorization-code + PKCE(S256),
resource indicator(RFC 8707, audience 바인딩), bearer 제시, refresh-token lifecycle(회전), 1회 consent
bootstrap. per-user 신원(7)은 grant가 *resource-owner별*인 것으로 충족된다 — quvi가 (user × server)
grant를 보관하고 호출자 신원을 호출 지점까지 threading해 토큰을 고른다(브라우저 consent는 grant 수립
시 1회, 이후 refresh로 무인터랙션 호출). 고객사는 보호된 서버를 노출하려면 표준 AS(대개 기존 IdP) +
PRM + client 등록 경로를 제공한다; AS가 없으면 그 서버는 *무인증(open)* 으로만 노출 가능하고 되돌아갈
shared-secret 티어는 없다. 잘라낸 것은 `authToken` static bearer(connection god-cred) — audience·만료·
per-user가 전부 없어 write seam의 foot-gun(있으면 prod에서 그냥 쓰임)이므로 `McpServer.authToken`은
deprecated. **two-hop 토큰 분리(no passthrough):** quvi↔server는 *그 서버 전용* audience-bound 토큰이고,
downstream 외부 API 자격(SAP API key 등)은 server가 보유해 upstream에 *별도* 토큰으로 자기 client 노릇을
한다 — quvi는 downstream 비밀을 보거나 전달하지 않고, server는 quvi 토큰을 passthrough하지 않는다
(confused-deputy 금지, MCP 스펙 MUST). 정책처럼 *자격증명도* 외부 시스템에 산다((2)의 토큰판).

**1차 구현 범위:** (1)(2)(3)(6) + read-only 도구 소비(MCP **client**). 버린 것: write-by-SQL(=정책
티어화/SI), A2A(컨텍스트 재분리), ontology-as-policy(정책 사본·drift), shared-secret 인증 티어(god-cred
bearer — audience·만료·per-user 부재), 네이티브 in-process 플러그인을 외부 시스템에(어댑터 부담 최대,
단일 tool-calling 경로 상실).

## 3. 근거 / Why

**① read/write 비대칭의 기저는 "정책 소재지"다.** "read는 제약 없고 write는 제약투성이"의 한
겹 아래엔 — read의 제약은 capability(QUVI가 *이미* 붙는 read-only grant, QUVI는 정책을 0만큼 더함),
write의 제약은 policy(비즈니스 로직, 정의상 데이터 substrate가 아니라 *애플리케이션 티어*에 거주)다.
write SQL을 쥐면 QUVI는 둘 중 하나가 된다: (a) 정책 티어 자체(거부하는 그 "비즈니스 로직 앱" =
풀 SI) — (b) 정책이 사는 곳으로 호출을 넘김. **(b)만이 QUVI다.** 질문이 "QUVI가 write 하나"에서
"정책 도구를 *호출*하는 것이 여전히 QUVI인가"로 바뀌고, 답은 yes.

**② federation thesis의 action판 동형.** data축에서 "데이터는 source에 머물고 중앙 store를
안 짓는다([[0005-federation-execution-model]])"가 참이듯, action축에서 "정책은 행동
시스템에 머물고 raw write SQL을 안 쓴다"가 참이다. 은행은 분석 에이전트가 트랜잭션 *권위*가 되게
두지 않는다(live 트랜잭션 store와 분석 store는 영원히 별개). write SQL을 쥐는 건 분석 티어와
트랜잭션 티어를 한 store로 합치려는 action판 "완제품 AGI" — 거부한 설계와 같은 미학 위반.

**③ SI로 미끄러지지 않는 falsifiable한 선.** *메커니즘*(에이전트가 도구를 쥐고 인자를 정하고
결과를 엮음)은 완전히 일반적 — QUVI가 *이미 가진* tool-calling, EK의 tool-call-only 패턴이 그
증거. 고객별 엔지니어링 0. *도구 자체*는 고객 고유지만 정책은 고객 시스템에 이미 살아 QUVI 부담이
아니다. 남는 건 connector glue뿐이고, "이 API를 이 인자로 불러"(transport)는 build-type이지만
"비즈니스 룰 강제"(policy)는 SI다 — (2)의 선이 그 falsifier. SAP BAPI 어댑터 하나 = *모든 SAP
고객*, 비용은 시스템 타입별 installed base에 상각(고객별 bespoke 아님).

**④ 컨텍스트 국소성이 correctness 전제.** 분리된 실행 에이전트는 분석 산출물을 prose로만 받아
"분석대로"를 구조적으로 불신뢰하게 만든다(§1). co-location(3)은 *편의*를 풀고, provenance
binding(4)은 그 위에 얹히는 유일한 신규 엔지니어링으로 *correctness*("execute as analyzed" vs
"execute as re-narrated")를 가른다.

**⑤ MCP가 이 seam에서 이기는 이유 — 그리고 안 풀어주는 것.** 강점은 *생태계 중력*(정책시스템들이
스스로 공식 MCP 서버를 출하 → 벤더가 유지하면 QUVI connector 라이브러리가 줄어든다) + stdio
로컬 프로세스 transport의 air-gap 정합. 유일 리스크는 "역할에 비해 표준이 젊다" → 그래서 wire가
아니라 내부 추상에 절연(6). 안 풀어주는 것: authn(7) — 정직히 QUVI 숙제로 명시.

> ⚠ 상류 falsifier: §2-3 전부가 "거버넌스 데이터 분석이 *충분히 어려워서* specialist QUVI가
> generalist+thin-tool보다 낫다"에 조건부다. Claude Code + 얇은 semantic-layer MCP가 good-enough
> NL2SQL이 되면 이 전제가 증발한다(thinking 노트 §9 #1). 그건 본 ADR의 결정이 아니라 제품
> 베팅의 감시 대상 — thinking에 잔류.

## 4. 함의 / Consequences

- **`mcp_client.md` (신규)** — MCP **client**(외부 도구 소비) seam의 invariant·contract의 홈.
  도구 스펙 정본=원격 서버(quvi_tool 미복사), namespaced 이름(`alias__rawName`) 충돌 회피,
  discovery 실패 격리(서버 하나 죽어도 기동·나머지 도구 유지), MCP 도구는 native와 구분되지
  않는 "또 하나의 handler", read-only 경로는 domain state 불변. 인증 모델(7)(8)은 **구현 완료**,
  write 안전장치(4)(5)는 여전히 "미구현·예정"으로 명시. 근거는 본 ADR이 소유.
- **`nl2sql_runtime.md` (ExecuteSql)** — never-write-SQL(1)은 ExecuteSql의 read-only compile
  gate를 *capability로* 재확인한다. 부작용은 ExecuteSql이 아니라 외부 행동 도구로만.
- **`quvibot.md` / `pipeline.md`** — MCP 도구는 노드 toolNameList에 native 도구와 나란히 선택
  가능(activeToolNames 검증이 노드 정의 밖 호출 차단). 발견된 MCP 도구가 native Tool에 없으면
  NodeConfigResolver가 registry로 fallback 해석.
- **`knowledge.md`** — EK의 tool-call-only(서술-노출, 자동 prompt 주입 없음) 패턴이
  action판으로 일반화된다 — 메타레이어는 행동을 *서술*하지 *강제*하지 않는다(2).
- **`auth_and_roles.md`** — identity 전파(7)와 MCP client 인증 모델(8)이 등록된다. MVP의 connection별
  static bearer는 "질문한 사용자로서 실행"이 아니므로 deprecated; 목표는 2점 모델(무인증 | OAuth 2.1,
  shared-secret 티어 없음 · two-hop no-passthrough)이고 write 도구 graduate 전 per-user OAuth 전파가 선결.

## 5. 의도된 비대칭 / 예외

- **write 안전장치가 코드에 *부재* — 결함 아니라 단계.** preview-confirm·provenance binding·
  per-user identity는 (4)(5)(7)에서 채택됐으나 1차 구현엔 없다. 현재 MCP 경로는 *read-only*라
  domain state를 건드리지 않아 안전장치가 아직 load-bearing하지 않기 때문. write 도구 도입이
  이들의 graduate trigger다.
- **STDIO transport가 스키마엔 있고 클라이언트엔 없다.** `McpTransport.STDIO`는 air-gap 로컬
  프로세스용 forward-compat stub — 현재 STDIO 서버는 discovery/call 시 명시적 에러로 surface.
  HTTP만 동작(6의 절연이 추후 stdio 교체를 흡수).
- **도구 스펙을 DB에 저장하지 않는다(다른 도메인 객체와 비대칭).** native Tool은 `quvi_tool`에
  살지만 MCP 도구는 in-memory registry(tools/list 캐시)만 있다 — 원격 서버가 정본이고 사본 제조는
  (2)의 정책-drift 위험을 action 메타에 들이는 것이라 의도적으로 회피.
- **`authToken` 필드가 스키마엔 있고 목표 인증 모델엔 없다.** `McpServer.authToken`(static bearer)은
  MVP placeholder로, (8)이 shared-secret 인증 티어를 제거하며 deprecated됐다 — read-only MVP라 아직
  실연결이 의존하지 않아 코드엔 남아있으나 보호 경로의 정본이 아니다(STDIO stub과 같은 결: "스키마엔
  있고 채택된 방향엔 없는" 잔존 필드).

## Appendix

### Changelog
- **2026-06-05** — 신규 작성(Status: 채택). `knowledge-storage/thinking/action_orchestration_thesis.md`
  의 graduate 조건(§200)에 따라 *아키텍처 결정·불변식*(never-write-SQL, transport-not-policy,
  co-location, provenance binding, preview-confirm, MCP thin-waist 절연, identity 숙제)을 ADR로
  동결. MCP client(read 경로) 구현 완료를 반영해 채택; write 안전장치는 §6 미구현으로 분리. 제품
  전략 framing(§7-8)은 thinking에 잔류 — ADR §3은 결정 근거에 필요한 만큼만 인용.
- **2026-06-05** — §2에 **(8) MCP client 인증 모델** 추가(2점: 무인증 | OAuth 2.1, shared-secret 중간
  티어 제거). quvi=표준 OAuth client(401→PRM/AS discovery · authorization-code+PKCE(S256) · resource
  indicator · refresh lifecycle · 1회 consent), 고객사=표준 AS+PRM+client 등록 제공, two-hop 토큰 분리·
  no-passthrough(downstream 자격은 server 보유). (7)의 "MVP static bearer"를 deprecated placeholder로
  강등하고 `McpServer.authToken` deprecate 명시. §4(`mcp_client.md`·`auth_and_roles.md` 함의)·§5·§6 동기화.
  `mcp_client.md` §5·§6·Appendix에 미러. (배경: 표준 MCP 서버를 출하하는 B2B 고객사는 quvi가 표준
  OAuth client이길 기대 — shared-secret fallback은 비표준 shim 협상을 강요해 안 스케일하고 god-cred
  foot-gun을 남기므로, 보호 경로를 OAuth 단일화하고 저위험은 무인증 끝점으로 흡수.)
- **2026-06-06** — (8) 인증 모델 **구현 완료(Phase 2)**. quvi Core: `SecretCipher`(AES-GCM)·`OAuthDiscoveryService`
  (PRM RFC9728 / AS metadata RFC8414·OIDC)·`PkceUtil`(S256)·`OAuthTokenClient`(code/refresh/client_credentials/
  token-exchange RFC8693)·`McpOAuthService`·`McpOAuthController`(`/mcp/oauth/{authorize,callback}`)·실 credential
  provider(grant 조회·refresh·ConsentRequired)·`quvi_mcp_user_grant`/`quvi_mcp_auth_state` 테이블·`authToken`
  컬럼/필드 삭제·TUI OAuth 설정. web_quvi: Tier 2 OIDC RP federated login(`spring-boot-starter-oauth2-client`,
  conditional `oauth2Login`, `OidcLoginSuccessHandler` JIT 프로비저닝, 로그인 SSO 버튼). 양 모듈 빌드+단위
  테스트 통과. write 안전장치(4)(5)는 여전히 미구현 — MCP 경로는 read-only(I7) 유지.
- **2026-06-08** — §6 Out of scope 섹션 제거 (ADR=결정한 것만 원칙, [docs/AGENTS.md](../AGENTS.md)).
  미결 항목 처분: write 안전장치(preview-confirm·provenance)·STDIO 는 미착수(현재 문제 상황 부재);
  greenfield 베팅·제품 positioning → thinking(`knowledge-storage/thinking/action_orchestration_thesis.md`);
  per-user identity(구현 완료)·MCP server inbound(custom_api 홈) → 삭제. 위 06-05 entry의 '§6' 언급은 그 시점 기록.
- **2026-06-09** — **discovery 무인증화 · client_credentials(비-사용자 god-cred) 제거.** Phase 2(06-06)가
  discovery(`initialize`/`tools/list`)용으로 끼워넣었던 client_credentials 서비스 토큰을 삭제 — quvi는 이제
  비-사용자 자격을 *보유하지 않고*, discovery 요청에 Authorization 헤더를 붙이지 않는다. OAuth 인증은
  `tools/call`의 per-user 토큰뿐. (8)의 동결 결정엔 애초 서비스 토큰이 없었으므로 이는 *구현을 결정에
  재정렬*하는 것이다 — 사용자 없는 god-cred가 per-user 경로(`userId==null` 분기)로 새는 foot-gun을 구조적
  제거. 보호는 호출 지점에서, 발견은 무인증이라는 경계를 파트너 계약(list/initialize 무인증 + 세션에 신원 바인딩 금지 + bearer ignore-not-reject)과 `mcp_client.md` §5
  invariant에 정착. 코드: `serviceAccessToken`/`OAuthTokenClient.clientCredentials` 삭제, `DefaultMcpCredentialProvider`
  의 null 분기 → 무헤더. 직교 작업인 행위자 교정(`ChatActorRegistry`, 2026-06-08 cross-user `qv_dev` collapse
  방지)은 유지 — per-user 토큰이 *올바른* 행위자의 것이게 하는 전제다. (2026-07-04 에 이 mechanism 은 아래대로 교체됨.)
- **2026-07-04** — **행위자 신원 = `actingUserId` 1급 필드로 통일 · `ChatActorRegistry` 폐기.** 06-09 의 "행위자
  교정(ChatActorRegistry) 유지"를 대체한다. workflowId→행위자 in-memory map 은 (a) chat 경로만 교정하고 direct
  `/nl2sql`·common-setting 은 여전히 tenant(`qv_dev`)로 새었으며(미patch gap) (b) ForkJoinPool worker 로
  `AuthContext`(SecurityContext ThreadLocal)가 전파 안 되는 문제의 band-aid 였다. agent state(`ToolCallingAgentContext`)
  에 config tenant `userId` 와 별개의 `actingUserId`(인증된 resource owner)를 두고 각 진입(chat/direct/quvibot/
  report)이 1회 주입 → `McpToolHandler` 가 그 값으로만 호출하고, 비면 fail-closed(tenant 폴백 제거). registry·
  callTool 의 workflowId/fallbackUserId param 삭제. 모든 진입의 common-mode 유출을 닫는다. `mcp_client.md` §5
  신설 invariant 로 정착. 코드: `ToolCallingAgentContext.actingUserId`, `McpToolHandler`→`state.getActingUserId()`,
  `McpToolService.callTool(name,args,actingUserId)`, `ChatActorRegistry` 삭제.
