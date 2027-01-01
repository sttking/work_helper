# 0032. OpenAI-호환 provider — URL 정규화(A1) + 공통 요청 빌더 추출(B2) — Decision Record

> Date: 2026-06-24
> 영향 도메인: llm_provider(신규), egress_transport

## 1. 맥락 / Context

발단은 운영 incident(2026-06-23): `modelType=gpt` + LLM URL `https://qap.daquv.com`(끝에 `/v1`
없음) 설정에서 모든 노드가 `404 page not found` 로 죽었다(`classifyIntent`/`modelSelector`/`sqlAgent`
연쇄 실패). quvi 의 OpenAI-호환 provider 무리(gpt·vllm·gateway·vertex·openrouter)는 같은 OpenAI
Chat Completions wire 를 말하는데도 두 가지가 어긋나 있었다:

- **A — URL 조립 규칙이 provider마다 달랐다.** vllm 은 bare host 에 `/v1/chat/completions` 를 *무조건
  concat*(풀 경로 입력 시 중복), gpt 는 `…/chat/completions`/`…/v1/responses`/`…/v1` 만 보정하고
  **bare host 는 아무것도 안 붙이고 그대로 POST** → 404. 같은 URL 을 vllm 으로 줬으면 동작했을 것이고
  gpt 로도 `…/v1` 만 붙였으면 동작했다 — 운영자가 "어느 provider 엔 어디까지" 를 외워야 하는 상태.
- **B — 요청 body 빌더가 provider마다 ~90% 중복**이었다. `GptRequestBuilder`·`VLLMRequestBuilder`·
  `OpenRouterRequestBuilder` 가 같은 messages/tools/tool_choice/response_format 조립을 따로 들고 있고,
  진짜 vendor 차이는 소수였다.

이 둘은 옵션(A1/A2/A3, B1/B2/B3)으로 열려 있었고 "무엇이 공통이고 무엇이 vendor 차이인가"
의 전수 매핑이 리서치 과제였다. 본 ADR 이 그것을 닫는다.

배경 함정 두 가지가 결정을 제약했다:
- **라벨 ≠ backend.** incident 의 `qap.daquv.com` 응답에는 SGLang 류 필드(`matched_stop`/`weight_version`)
  와 Vertex MaaS 필드(`extra_properties.google.traffic_type`)가 섞여 있었다 — `modelType=gpt` 로
  설정됐지만 실제 backend 는 진짜 OpenAI 도 vLLM 도 아닌 **Vertex AI MaaS**(project 997032326654 /
  us-central1, `openai/gpt-oss-120b-maas` 서빙)였다. gpt 빌더가 보낸 `reasoning_effort` 는 맞았고 URL 만
  틀렸다. provider 라벨이 실제 wire/확장과 1:1이 아니다.
- **버전 드리프트.** vLLM 은 버전에 따라 응답 필드(`reasoning_content`→`reasoning`)·구조화 파라미터
  (`guided_*`→`structured_outputs`)를 갈아치운다. flavor 표를 코드에 박으면 특정 버전에 베팅하는 것.

## 2. 결정 / Decision

**A1 + B2 를 한 PR 로 채택한다.**

- **A1 (URL 정규화).** `common/OpenAiUrlNormalizer` 를 신설해 입력 형식(bare host/`…/v1`/`…/v1/responses`/
  풀 경로)을 `…/v1/chat/completions` 로 수렴시킨다(idempotent). gpt(structured+stream)·vllm 의 URL 빌드를
  이 normalizer 로 교체. **버린 것**: A2(설정 UI 검증만), A3(현행 유지).
  - **두 모드로 나눴다**(단일 적용 문구에서의 의식적 deviation). 풀 정규화(`chatCompletions`)는
    gpt·vllm 용. gateway·vertex-endpoint 는 base 가 이미 풀 경로(게이트웨이 prefix·dedicated endpoint
    DNS)라 `/v1` 을 끼워넣으면 깨지므로 `/chat/completions` 만 부착하는 suffix-ensure(`ensureChatCompletions`)
    를 쓴다 — 이들은 *이미* 중복 부착을 가드하고 있었으므로 이 적용은 버그 수정이 아니라 중복 로직의 DRY.
  - vertex managed(`modelType=vertex`)는 URL 을 자체 조립하므로 정규화 대상에서 제외.

- **B2 (공통 base + 얇은 flavor).** `common/OpenAiRequestBuilder`(공통 core: messages/tools/tool_choice/
  parallel_tool_calls/response_format/stream) + `common/OpenAiFlavor`(vendor 차이 기술자)를 신설하고,
  gpt·vllm·openrouter 의 `buildStructuredRequest` 를 공통 호출 + flavor 위임으로 얇게 만든다. **버린 것**:
  B1(현행 유지 — 90% 중복 표류), B3(gpt 를 VLLMClient 계열로 전체 흡수 — simple/Responses·멀티모달·auth
  표면이 너무 넓어 drive-by 금지).
  - **공개 빌더 시그니처(`buildStructuredRequest`)는 유지** → `GatewayClient`/`VertexClient` 는 무변경으로
    `VLLMRequestBuilder` 를 상속해 그대로 동작.
  - flavor 6축으로 차이를 한정: ①토큰 필드(`max_completion_tokens`/`max_tokens`) ②temperature vs
    reasoning_effort ③reasoning 제어(`reasoning_effort` flat / `chat_template_kwargs.enable_thinking`)
    ④멀티모달 이미지 수용 ⑤auth 스킴 ⑥tool-args 직렬화 방어(gpt 만 `"{}"`). 이 중 **⑤ auth 는 요청
    body 가 아니라 client/dialect 레벨**이라 공통 빌더가 아니라 각 client 가 그대로 들고 있다 — flavor
    축으로 명시는 하되 빌더 통합 대상은 ①②③④⑥.
  - gpt simple/Responses API 경로(`input`/`text.verbosity`/`reasoning.effort`)는 별도 wire 라 건드리지 않음.

## 3. 근거 / Why

- **A1 vs A2/A3**: incident 의 root 통증은 "운영자가 provider별 URL 규칙을 외워야 함" 이었다. A2(UI 검증)
  는 이미 배포된 환경의 stale 설정을 못 고치고, A3(현행 유지)는 통증을 그대로 둔다. 정규화를 호출
  직전 단일 지점에 두면 입력 형식 인지부하가 0이 되고 같은 호스트가 provider 에 따라 죽지 않는다. 부등호:
  *호출 직전 수렴의 단순함 > 입력 자유도 제약의 안전함* — OpenAI SDK de-facto 표준(base 는 `…/v1` 까지)
  도 수용하는 게 더 관대하고 깨질 일이 없다.
- **normalizer 2-모드**: 단일 풀 normalizer 를 gateway/vertex-endpoint 에 적용하면 `else → +/v1/chat/completions`
  분기가 풀-base URL(`…/endpoints/{id}`)을 `…/endpoints/{id}/v1/chat/completions` 로 망가뜨린다. `/v1`
  위치는 풀-base provider 에서 시스템이 알 수 없으므로 모드를 가르는 게 정합적이다(문서가 코드와
  다르면 코드를 따른다는 원칙).
- **B2 vs B3**: gpt·openrouter 는 `VLLMClient` 비계열로 `AbstractLLMProvider` 를 직접 상속한다. 따라서
  통합은 *상속*(B3 — gpt 를 VLLMClient 계열로 흡수)이 아니라 *공통 빌더 추출*(B2)이어야 표면을 최소로
  건드린다. B3 는 gpt simple/Responses·멀티모달·auth(gpt 항상-Bearer vs vllm 조건부) 표면이 넓어
  동작 보존 리팩터의 범위를 초과한다. 부등호: *추출의 국소성 > 단일 클라이언트의 이상적 단순함*.
- **flavor 를 라벨이 아니라 wire 확장 기준으로**: 라벨 ≠ backend(§1) 이므로 flavor 는 "필요한 wire
  확장 플래그" 를 축으로 해석한다. gpt flavor 가 보낸 `reasoning_effort` 는 Vertex MaaS backend 에서도
  맞았다 — 틀린 건 URL 뿐이었다.
- **동작 보존을 테스트로 못박음**: 모든 OpenAI-호환 호출이 공통 빌더를 통과하므로, flavor별 body
  동일성 테스트(`OpenAiRequestBuilderTest`)와 URL 수렴 테스트(`OpenAiUrlNormalizerTest`, incident 재현
  포함)로 리팩터 전후 동작 동일성을 잠갔다.

## 4. 함의 / Consequences

- **`llm_provider.md`**(신규) — OpenAI-호환 무리의 URL 수용 규약(I1·I2·I5)과 공통 core/flavor 경계
  (I3·I4)를 자기 invariant 로 정착. 본 ADR 이 그 결정 맥락.
- **`egress_transport.md`** — 변경 없음. URL 정규화는 TLS 신뢰·transport 수렴(egress 소관)과 직교한다.
  egress 는 "어떻게 안전하게 나가나", 본 결정은 "어느 경로로 나가나(URL)·무슨 body 로". 경계 확인만.

## 5. 의도된 비대칭 / 예외

- **같은 "정규화" 가 대상에 따라 다른 모드**: gpt·vllm 은 풀 정규화, gateway·vertex-endpoint 는
  suffix-ensure. `/v1` 위치를 시스템이 아는지 여부가 가른다(§3).
- **auth(⑤)는 flavor 축이지만 공통 빌더가 안 만든다**: 요청 body 가 아니라 헤더·transport 결정이라
  client/dialect 레벨에 남는다. 빌더는 wire body 만 책임진다.
- **gpt 만 tool-args 직렬화 `"{}"` 방어**: gpt 경로에서 관측된 실패 대응 vendor 특이 동작 — 무리
  전체로 일반화하지 않는다(다른 flavor 는 throw).
- **gpt simple/Responses 경로는 통합 밖**: Chat Completions 와 다른 wire 라 공통 core 로 합치지 않는다
  (범위 밖).

## Appendix

### Changelog
- **2026-06-24** — 신규 작성. A1+B2 채택. `OpenAiUrlNormalizer`/`OpenAiRequestBuilder`/
  `OpenAiFlavor` 신설, gpt·vllm·openrouter 빌더 위임 전환, gateway/vertex-endpoint URL DRY. spec
  `llm_provider.md` 신설.
