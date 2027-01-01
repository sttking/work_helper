# 0055. SI 플랫폼 LLM provider — dev/main 라인에서 제거 (release/v3.0 전용 축으로 정리)

> ⚠️ **Partially superseded by ADR [`0061`](0061-si-platform-io-log-telemetry-release-line-only.md)** (2026-07-27) — §2·§5 의 "SI 플랫폼 io_log 접착부는 dev 에 남긴다" 예외가 철회된다 — 그 예외가 근거로 든 "양쪽 공유" 전제가 실측과 어긋났다. 나머지 결정은 유효.
> Date: 2026-07-24
> 영향 도메인: llm_provider, SI 플랫폼 provider spec(→ release/v3.0 전용). [[0018-langqv-dissolution-into-quvi]] 가 흡수한 provider 집합의 dev 라인 정리. 관련: [[0019-single-egress-transport]], [[0032-openai-compatible-provider-url-and-shared-core]].

## 1. 맥락 / Context

[[0018-langqv-dissolution-into-quvi]] 가 langqv 를 `com.daquv.quvi.llm.*` 로 흡수할 때, **SI 플랫폼** provider(고객사 사내 LLM Proxy 경유 B2B)도 그 안의 한 provider 로 같이 들어왔다. (이하 SI 플랫폼 축의 클래스·패키지·스크립트·설정의 정확한 이름은 `release/v3.0` 에 있다.) 봉투-속-봉투 요청을 조립하는 SI 플랫폼 provider client(`VLLMClient` 상속)와, 게이트웨이 7필드(dialect/session/user/chat/svc/apiPath/node)를 공용 config 에 *조건부로만* 부착하는 `GatewayContext` 가 그 흔적이다(ADR 0018 §맥락의 "고객사 gateway 7필드"가 이것).

그 흡수 시점(2026-06-15)엔 `dev`·`release/v3.0` 가 아직 갈라지기 전이라 **하나의 llm 모듈을 두 라인이 공유**하는 게 맞았다. 이후 두 라인은 크게 갈라졌고(merge-base 2026-06-05, 이후 dev 736 / v3.0 247 커밋, 양방향 머지 0건), SI 플랫폼 provider 의 위치가 비대칭해졌다:

- **SI 플랫폼 배포 축은 이미 `release/v3.0` 전용이다.** SI 플랫폼 동기화 스크립트, 루트의 SI 플랫폼 플러그인 디렉토리, `web_quvi` 의 `xml/SVC`·`menu.yml`, `docker-entrypoint.sh` 의 SI 플랫폼 연동 env 분기 — 전부 `release/v3.0` 에만 있고 `dev` 체크아웃엔 존재조차 안 한다. **SI 플랫폼 LLM provider 하나만** dev 로 새어 들어와 있다.
- **dev 에서 SI 플랫폼 provider 는 100% 죽은 코드다.** `LlmConfigFactory` 는 `modelType` 이 SI 플랫폼 provider 값일 때만 `GatewayContext` 를 채우고 그 외엔 `null` 로 둔다 — dev 는 SI 플랫폼 배포가 없어 그 `modelType` 이 세팅될 경로가 없으므로 `gateway` 는 항상 null, `LlmClient` 의 SI 플랫폼 dispatch 분기(7곳)는 한 번도 밟히지 않는다.
- **그런데 코드가 dev 에 있다는 이유만으로 동기화 세금이 계속 나간다.** 실제 사례: SI 플랫폼 게이트웨이 인증 헤더 이름이 두 라인에서 갈렸다(dev `Infer-API-Key` vs v3.0 `Infer-Auth-Key`). v3.0 이 langqv 정정(`fix/llm-proxy-header-key`)을 받아 고쳤으나 dev 는 그 fix 이전 스냅샷에서 흡수해 **틀린 값이 그대로 남았고, 그 틀린 값을 SI 플랫폼 provider client 테스트가 잠그고 있다** — 죽은 코드가 "green" 으로 위장한 상태다. `llm/` 의 공용 dispatch·config 를 건드리는 변경마다 실행되지도 않는 provider 를 매번 고려해야 한다.

## 2. 결정 / Decision

**SI 플랫폼 LLM provider(`com.daquv.quvi.llm.<si>.*` + `GatewayContext` 게이트웨이 배선)를 dev/main 라인에서 제거한다.** SI 플랫폼 provider 는 배포 축(동기화 스크립트/plugin/SVC)과 마찬가지로 **`release/v3.0` 전용 관심사**로 정리해, SI 플랫폼 축 전체의 라인 파티션을 균일하게 만든다.

- **제거 범위(자기완결 파일 통삭제)**: `llm/<si>/`(SI 플랫폼 provider client +테스트), `llm/config/GatewayContext.java`, **gateway 라우팅 integration(`integration/<gw>/`) 전체**(`GatewayBoundLlmClient` 등 +테스트). 이 integration 은 존재 이유가 gateway 라우팅 메타데이터 주입뿐이고 `isActive()` 가 SI 플랫폼 `modelType` 과 특정 gateway `dialect` 값으로 게이트돼 dev 에선 100% 미실행이다.
- **제거 범위(공유 파일에서 걷어낼 훅)**: `LLMConfig` 의 `gateway`·`proxyApiKey` 필드, `LlmConfigFactory`·`NodeLlmConfigFactory` 의 gateway-build 블록, `LlmCredentialsLoader` 의 proxyApiKey/gatewayDialect/userId/chatId/svcName, `LlmClient` 의 SI 플랫폼 dispatch 분기(5곳)·필드·생성자·에러 메시지 provider 목록, `NodeLlmConfigFactory.bind`/`bindForCall` 의 gateway 라우팅 integration 래핑(+호출부 `AbstractSingleLlmNode`·`AbstractToolCallingNode` 는 이미 v3.0 과 갈라져 있어 인라인 정리). dev provider 집합은 `vllm / gemini / gpt / claude / openrouter / vertex / vertex-endpoint` 로 줄어든다.
- **명시적 제거 제외 — SI 플랫폼 io_log 이벤트 리스너(`integration/<si>/`)는 dev 에 남긴다.** 이건 provider 가 아니라 SI 플랫폼 io_log 테이블에 Generation 이벤트를 싣는 **양쪽 공유 텔레메트리 접착부**이고, v3.0 이 활발히 개발 중이다(`promptNm`·`totalTokens`·`thinkingTokens`·`tool` 필드). dev 에서 빼면 공유 코드를 *잘못된 방향으로* 벌린다. (§5 참조)
- **명시적 제거 제외 — `workflowType`(agentState/`Nl2sqlInternalOptions` 사슬)은 남긴다.** gateway 라우팅 integration 이 이 키를 소비했지만 *전용은 아니다* — `ReportAgentExecutor`(report cold-start 완전성 게이트)·`SqlNoveltyTrigger`(novelty 평가)가 같은 필드를 읽는다. gateway 라우팅 integration 만 뜯고 키는 유지한다. 단 `Nl2sqlInternalOptions.workflowType` 의 javadoc("gateway 라우팅 integration 의 라우팅 키")은 낡은 서술이 되므로 "workflow 분류 키(report/novelty 소비)"로 정정. (§4)
- **버린 접근:**
  - **A. 유지 + 동기화 커밋(현행 drift 를 고쳐 계속 맞춤).** `Infer-Auth-Key` 를 바로잡고 앞으로도 두 라인을 맞춰 dev 에서 SI 플랫폼을 쓸 가능성을 이론상 보존하는 안. 그 현실적 미래가 없어 기각(§3).
  - **B. 반쪽 동기화 현상 유지(drift 된 죽은 코드 방치).** 지금 상태 — 바로 위 `Infer-Auth-Key` 처럼 *틀린 값이 테스트로 잠긴* 최악의 중간 상태를 낳는다. 기각.

## 3. 근거 / Why

이건 **방향 전환** 결정이라 이전 접근의 탄생 맥락과 부등호가 뒤집힌 맥락을 같이 적는다.

**이전 접근(SI 플랫폼 provider 를 공유 llm 모듈에 둠)의 탄생 맥락.** [[0018-langqv-dissolution-into-quvi]] 는 langqv 를 *통째로* 용해했고, SI 플랫폼 provider 는 그 SDK 안의 한 provider 였으므로 자연히 딸려왔다. 흡수 시점(2026-06-15)엔 두 라인이 갈라지기 전이라 "하나의 llm 모듈을 공유"가 정답이었다. 그 시점에 이 provider 만 따로 떼어낼 이유가 없었다.

**부등호가 뒤집힌 맥락.**
- **(a) dev/main 에서 SI 플랫폼을 통합할 전망이 희박하다.** 그 SI 플랫폼과의 협력 관계가 1년 이상 유지될 가능성은 낮게 본다(10% 미만, 아키텍트 판단). 그리고 *설령 유지되더라도* 신규 SI 플랫폼 기능은 그 배포 축이 이미 사는 **`release/v3.0` 위에 얹히지, dev 에서 SI 플랫폼을 새로 붙이는 형태가 아니다.** dev 라인의 SI 플랫폼 코드가 앞으로 실행되거나 확장될 시나리오가 사실상 없다.
- **(b) 제거해도 잃는 런타임 능력이 0.** dev 에서 SI 플랫폼 provider 는 전부 죽은 코드(`gateway` 항상 null, dispatch 미실행)라, 삭제는 기능 회귀가 아니라 죽은 분기의 정리다.
- **(c) 동기화 세금이 실재하고 이미 물리고 있다.** `Infer-Auth-Key` 가 dev 에서 틀린 채 테스트로 잠긴 것이 그 증거다. 공용 dispatch·config 를 건드릴 때마다 실행 안 되는 provider 를 계약에 넣고 다녀야 한다.
- **(d) 일관성.** SI 플랫폼 축의 나머지(동기화 스크립트/plugin/SVC/menu.yml/entrypoint 분기)는 **이미 `release/v3.0` 전용**이다. LLM provider 만 dev 로 샌 유일한 예외였고, 제거하면 파티션이 균일해진다 — "SI 플랫폼은 v3.0 축" 이라는 이미 성립한 규칙에 provider 도 맞추는 것.
- **(e) 되돌리기 비용이 싸다.** 만약 dev 가 SI 플랫폼 provider 를 다시 필요로 하면, 복원 = `release/v3.0` 에서 cherry-pick — 이는 이 repo 의 표준 백포트 흐름 그 자체다. 옵션 가치는 거의 0 비용으로 보존된다.

**받아들인 trade-off.** 제거는 공용 파일(`LlmClient`·`LLMConfig`·팩토리들)을 v3.0 과 *더* 벌린다 — 앞으로 이 파일들의 SI 플랫폼과 무관한 변경도 라인 간 cherry-pick 이 어려워진다. 그러나 이 파일들은 [[0018-langqv-dissolution-into-quvi]] 후속 정리(`LlmHttpTransport` DI 전환·`LLMConfig` telescoping→builder)로 **이미 두 라인에서 구조가 갈려 손 포팅만 되는 상태**다. 즉 분기 비용은 대부분 이미 지불됐고, 이 제거가 새로 파괴하는 수렴은 없다. 순수 이득(죽은 코드·동기화 세금 제거)만 남는다.

## 4. 함의 / Consequences

- **`llm_provider.md`** — dev/main 의 provider 집합에서 SI 플랫폼 provider 를 뺐다. provider 목록·dispatch 계약이 `vllm/gemini/gpt/claude/openrouter/vertex/vertex-endpoint` 로 좁혀지고, SI 플랫폼을 가리키던 cross-reference(2단 봉투·`/proxy/llm/chat`·SI 플랫폼 provider spec 포인터)는 제거했다. Last updated 에 ADR 0055 로 사유 기록.
- **SI 플랫폼 provider spec** — dev 에서 서술 대상(코드)이 사라졌으므로 **이 라인에서 파일째 삭제**했다(2026-07-24). v3.0 은 그대로 정본을 유지한다. (spec↔코드 일치 원칙상 dev 에 코드 없는 SI 플랫폼 spec 을 남기면 drift 신호이고, `web_transport.md` 식 "가져온 파일" 배너는 이 라인에 소스가 아예 없으므로 부적합 → 삭제가 맞다.)
- **`web_integration.md`** — "In-memory routing key … gateway 라우팅 integration 의 라우팅용" 서술(§2·§실행)은 dev 에서 gateway 라우팅 integration 이 사라져 *거짓*이 되므로(drift 신호) dev 실상인 "실행 진입 분류 key — report cold-start 게이트·novelty 평가 소비"로 정정했다. 공유 spec 이나 이미 두 라인이 갈라져 있고(dev 07-05 / v3.0 05-23), 코드에 없는 걸 서술하는 게 더 나쁘다. SI 플랫폼 *배포 인증 채널* 서술은 축 B(아래)라 무관 — 손대지 않음.
- **`Nl2sqlInternalOptions.workflowType` javadoc 정정** — "gateway 라우팅 integration 의 라우팅 키" → "workflow 분류 키(`ReportAgentExecutor` cold-start 게이트·`SqlNoveltyTrigger` 소비)". 필드는 유지, 서술만 실제 소비처로 정정.
- **`Infer-Auth-Key` 문제의 자동 소멸** — dev 에 SI 플랫폼 provider client 가 없어지면 그 헤더를 넣는 코드도, 틀린 값을 잠근 테스트도 함께 사라진다. 별도 정정 불필요.
- **축 B(SI 플랫폼 배포 통합)는 이 결정 밖.** SI 플랫폼 통합 spec(stub)·`auth_and_roles.md` 의 "SI 플랫폼 인증 채널"·`web_integration.md` 의 SI 채널 서술은 "quvi 가 SI 플랫폼 *을 통해 LLM 을 호출*하는" 축이 아니라 "quvi 가 SI 플랫폼 *안에 배포되어* SI 세션을 신뢰하는" 별개 축이다. 그것도 v3.0 전용 관심사일 수 있으나 별도 미결(에어갭에서 결정)이라 이 ADR 은 건드리지 않는다.
- **`release/v3.0` 무영향** — v3.0 은 SI 플랫폼 provider 를 완전히 보유한다. 이 결정은 dev/main 라인에만 적용된다.

## 5. 의도된 비대칭 / 예외

- **SI 플랫폼 io_log 접착부(`integration/<si>/`)는 두 라인 모두에 남는다.** provider(`llm/<si>/`)와 달리 이건 SI 플랫폼 io_log 테이블로 이벤트를 싣는 공유 텔레메트리 접착부이고 v3.0 이 능동 개발 중이다. dev 에 남아 있는 것은 의도이며, 이 결정과 모순되지 않는다 — 코드만 보면 "SI 플랫폼 provider 를 뺐다면서 그 io_log 접착부는 왜 남았나" 로 읽힐 수 있어 여기 못박는다.
- **`workflowType` 키는 남고 그 소비자 gateway 라우팅 integration 만 사라진다.** 코드만 보면 "gateway 라우팅 integration 을 뜯었는데 workflowType threading 은 왜 남았나" 로 읽힐 수 있으나, 이 키는 `ReportAgentExecutor`·`SqlNoveltyTrigger` 가 자기 분기에 쓰는 일반 분류 키다(gateway 라우팅 integration 은 여러 소비자 중 하나였을 뿐). 유지가 맞다.
- **provider-SPI(빌드 오버레이) 는 고려 후 보류.** dev·v3.0 base 를 통일하고 SI 플랫폼 provider 를 순수 빌드타임 오버레이로 만드는 안(그 코드를 양쪽 base 에서 빼고 SI 플랫폼 빌드에서 주입)을 검토했다. 걸림돌은 자기완결 파일(~440줄)이 아니라 6개 공유 파일에 꿰인 훅(~126줄)이다 — `LlmClient` dispatch 가 provider 별 고유 메서드명(`callGptModel`/`callGeminiModel`…)이라 다형적이지 않고, `LLMConfig.gateway` 가 공유 값객체 필드라 "주입"되지 않는다. 오버레이는 provider 레지스트리 + config extras 화(= 전 provider 표면 리팩터) + SI 플랫폼 동기화 스크립트의 quvi-core 확장 + v3.0 live 배포 재검증을 요구해 별도 프로젝트다. **재추가가 필요해지면(→ 10% 시나리오) 이 오버레이 방향을 우선 검토하되, 지금은 단순 제거(이 ADR)로 간다.** SI 플랫폼 dispatch 는 이미 통일된 `callModel`(VLLMClient 상속)을 써서 레지스트리화 시 걸림돌이 아님을 부기해 둔다.
- **dev 와 release/v3.0 의 provider 집합이 다르다.** 이는 사고 드리프트가 아니라 이 ADR 이 소유한 의도된 라인 분기다. dev = SI 플랫폼 provider 없음 / v3.0 = 있음.

## Appendix

### Changelog
- **2026-07-24** — 신규 작성. [[0018-langqv-dissolution-into-quvi]] 가 흡수한 provider 중 SI 플랫폼 provider 를 dev 라인에서 덜어내는 후속 결정. 발단: dev↔v3.0 드리프트 감사에서 SI 플랫폼 provider 가 dev 에서 죽은 코드이자 `Infer-Auth-Key` 동기화 세금의 진원지로 드러남.
