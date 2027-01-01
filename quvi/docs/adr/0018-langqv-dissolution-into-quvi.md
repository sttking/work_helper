# 0018. langqv 흡수 — quvi 안의 LLM 모듈로 용해 (별도 아티팩트/submodule 해체)

> Date: 2026-06-15
> 영향 도메인: repo 구성·빌드 (langqv, quvi 빌드 파이프라인). [[0002-monorepo-transition]] / [[0003-engine-subtree]] 의 langqv 관련 전제를 대체.

## 1. 맥락 / Context

langqv 는 *"사내 여러 프로젝트가 쓸 범용 Java LLM 접근 SDK"* 로 만들어져 [[0002-monorepo-transition]] 시점에 **git submodule** 로 편입됐고, [[0003-engine-subtree]] 가 engine 을 subtree 로 inline 하면서도 **langqv 는 submodule 로 명시적으로 남겼다** — 그 근거가 §3 에 "langqv 는 범용 LLM SDK … lockstep 이 아니므로 pinned pointer 가 맞다"로 박혀 있다.

그 전제가 무너졌다:

- **소비자가 quvi 하나뿐.** daqode 는 quvi 에 흡수됨([[0008-daqode-poc-inspiration-absorption]]), kite 에서 에이전트 기능 분리, 신규 내부 에이전트는 Python 예정 → 다른 Java 소비자 전망 없음(아키텍트 전언, 2026-06-15). web_quvi·engine·script 어디도 langqv 를 의존하지 않음(조사 확정).
- **별도임의 비용은 매달 나간다.** 전용 Docker 빌드 stage(`mvn install` → `.m2` copy-forward) + submodule init/stale-pointer + 수동 버전 핀, **Jackson 2.15.2(langqv) vs 2.17.0(quvi)** 스큐, **JUnit 4 vs 5** 불일치, lifecycle 주인 부재가 강요한 `LLMHttpClient.SHARED_CLIENTS` static-map hack, `GatewayBoundLangQv` 경계 어댑터, 12단 telescoping `LLMConfig`(최신 필드가 죄다 quvi 개념 — 고객사 gateway 7필드·`firstToolChoice`), "범용" 라이브러리 안의 도메인 누수(`util/LlmOutputHandler` 의 NL2SQL SQL/Python 추출, 고객사 gateway specifics).
- **형태는 SDK 인데 내용물은 이미 quvi-shaped.** quvi 는 좁은 facade(메서드 3개 `callLLM`/`callLLMStream`/`fetchContextWindow` + DTO + 예외 2종, **provider 내부 import 0**)로만 쓰고, 그 위에 `GatewayBoundLangQv extends LangQv` 로 자기 컨텍스트를 주입 중 — SDK 가 quvi 를 모르니 quvi 가 어댑터를 덧댄 셈.

**부등호를 뒤집은 결정타(forcing function).** 고객사 사내 CA·self-signed 엔드포인트의 TLS 검증 skip 이 **공유 langqv `main` 에 머지됐다**(`1cf5357`, env `LANGQV_INSECURE_TLS`, `VLLMClient` 게이트 → 내부망 provider 전부; 클라우드 공인 CA provider 는 계속 검증). quvi 는 langqv 를 **소스에서 빌드**하고 버전 라벨이 `1.9.2` 로 유지됐으므로, `dev` 는 이 skip 을 **pom·코드 변경 0** 으로 상속한다(submodule pointer `259188f → 1cf5357`). 이는 "Track A=v3.0 / Track B=main/dev" 분할을 깨뜨렸다 — skip 이 *공유* 라이브러리에 살아 두 브랜치가 같이 받기 때문이다. 그 결과 "흡수할지 말지"의 go/no-go 가 더는 미룰 수 없는 문제가 됐다.

## 2. 결정 / Decision

**langqv 를 quvi 안의 LLM 모듈로 흡수한다.** 별도 Maven 아티팩트(`com.daquv:langqv`)·git submodule·전용 Docker 빌드 stage 를 해체하고, 소스를 quvi 내부 패키지 **`com.daquv.quvi.llm.*`** 로 용해한다. 결과: **단일 아티팩트·단일 빌드·단일 Jackson/JUnit·단일 ObjectMapper.**

- 버린 접근:
  - **B. 현행 유지(별도 라이브러리)** — 정당화 근거(범용 재사용)가 소멸했고 split 비용이 실재해 기각.
  - **C. 중간(submodule 만 풀어 내부 디렉터리 + 별도 Maven 모듈 유지)** — 빌드/버전 고통은 줄지만 Jackson/JUnit 수렴·DI 전환·HTTP 통일 같은 이득을 못 가져와 기각.
- **engine(subtree, [[0003-engine-subtree]])보다 한 발 더 간다.** engine 은 별도 Python 런타임이라 Java 패키지로 합칠 수 없어 subtree 가 천장이지만, langqv 는 Java 이고 quvi 전용이라 **패키지로 완전 용해**가 가능하다.
- **추상화는 자산으로 보존.** "없앤다"가 아니라 "경계만 해체" — provider request builder/response parser, 3종 SSE accumulator, `ToolChoiceMappers`, `FinishReason` 정규화, `LLMException` 재시도 taxonomy, LLM-JSON 복구 파서는 **재작성 금지·이동만**. `com.daquv.quvi.llm.*` 단일 패키지(facade 1개 뒤)로 "LLM 접근 관심사 격리"를 quvi 안에서도 유지.
  - **문서 자산도 보존(2026-06-18 추가).** langqv `docs/api-specs/`(provider별 wire-format 차이 — system prompt 위치·tool_choice 매핑·tool call 형식·인증 헤더·thinking)는 코드 추상화와 함께 옮겨야 하는 자산인데 초기 목록에서 누락됐다. langqv repo 아카이브(아래 역사 앵커)만으로는 quvi 작업 지식에서 사라지므로, **`docs/reference/llm-api-specs/`** 로 이관하고 `com.daquv.langqv.*` → `com.daquv.quvi.llm.*` 재앵커 + 임베딩 제거(ADR 0019) 반영. (코드 보존이 "재작성 금지·이동만"이듯, 그 코드의 wire-format 설명서도 같은 원칙으로 quvi 안에 둔다.)
- **역사 앵커.** 흡수 시점의 upstream langqv 최종 커밋 `1cf5357` 을 이 ADR 에 못박고, langqv GitHub repo 는 history 기록으로 아카이브한다(subtree-merge 불필요 — 파일이 재패키징되므로 history 보존 이득이 작다).

흡수에 *딸려오지만 별도로 결정화*하는 것:
- **HTTP 스택 통일 + TLS 수렴**(TLS 파편화의 root 해소)은 [[0019-single-egress-transport]] 로 분리한다 — 흡수의 자연스러운 자리지만 "어느 스택으로 통일하나"가 독립 결정이라 별도 ADR.
- **도메인 누수 환원·config/lifecycle 수렴**(`LlmOutputHandler`→quvi, 고객사 gateway 배선→gateway SPI/gateway 라우팅 integration, `LLMConfig` telescoping→builder, `SHARED_CLIENTS`→Spring bean)은 흡수의 후속 정리.

## 3. 근거 / Why

이건 **방향 전환** 결정이라 이전 접근의 탄생 맥락과 부등호가 뒤집힌 맥락을 같이 적는다.

**이전 접근(submodule)의 탄생 맥락.** [[0002-monorepo-transition]]/[[0003-engine-subtree]] 시점엔 langqv 가 "사내 공용 LLM SDK"였고 quvi 와 lockstep 이 아니었다 — 독립 lifecycle 을 가진 자산에는 pinned pointer(submodule)가 맞다. engine 만 inline 하고 langqv 를 남긴 [[0003-engine-subtree]] 의 비대칭은 그 시점엔 정당했다.

**부등호가 뒤집힌 맥락.**
- **(a) 유일 소비자 = quvi.** "공용 SDK" 전제가 사실상 소멸 → 독립 lifecycle 의 근거가 사라짐.
- **(b) 언어 철학과 충돌 없음.** Java 를 쓰던 이유는 ①인력 수급 ②배포 ③범용성인데, 코딩 에이전트가 개발하니 ①이 무의미해지고 **배포-임계(고객사 설치)만 Java 를 강제하는데 지금 배포되는 건 quvi 뿐**이다(아키텍트 전언). langqv 는 이미 Java 이고 그 유일 소비자 quvi 가 배포되므로, 흡수는 "Java 를 새로 데려오는" 게 아니라 *이미 Java 인 코드를 그 하나의 Java deliverable 에 합치는 것*이다.
- **(c) 저위험.** quvi 가 좁은 facade(15개 타입, provider 내부 import 0)로만 쓰므로 흡수는 비즈니스 로직 리팩터가 아니라 **기계적 relocation** 이다. quvi 테스트가 이미 `LangQv` 를 mock 하고, provider wire-format 단위 테스트가 행동을 잠근다.
- **(d) split 비용 실재** + **(e) forcing function**(공유 skip 상속) → 흡수를 *미루는* 비용까지 음수가 됐다.

## 4. 함의 / Consequences

- **repo 구성·빌드** — `.gitmodules` 에서 langqv 항목 제거, `git rm` submodule, `Dockerfile`·`Dockerfile.test` 의 langqv-build stage 제거(소스가 quvi 빌드에 직접 포함), `.dockerignore`·`script/deploy/{build-jar,war}.sh`·`generate-sbom.sh` 의 langqv pre-build 정리, **`.github/workflows/deploy.yml` 의 `git submodule update --init langqv` 스텝 + `langqv/**` path-filter 제거**(누락 시 GHCR 배포가 `pathspec 'langqv' did not match` 로 실패). langqv 의 compile 의존(google-genai/guava; google-auth 는 기존, commons-lang3·httpclient 는 미사용이라 제외)은 quvi pom 으로 병합, Jackson 은 quvi 의 2.17.0 단일화. (`google-cloud-vertexai` 도 처음엔 병합했으나 死코드 임베딩 제거로 후속 드롭 — ADR 0019.)
- **테스트** — langqv 테스트를 quvi 의 JUnit 5 + surefire 로 포팅(`com.daquv.quvi.llm.*` 하위). CLAUDE.md
  test-purpose taxonomy 상 대부분 `boundary`/`refactor-safety`(provider wire-format·SSE accumulation·
  exception taxonomy)로, 흡수가 행동을 보존했음을 잠그는 net. **검증: `test-compile` 전체 통과 + 포팅
  테스트 115개 green (Failures 0, Errors 0).** 단, **`LangQvTest` + `LangQvTestFactory` 는 미포팅(제거)** —
  실제 LLM provider 를 호출하는 live smoke 테스트(`test-env.yml`+실제 키+네트워크 필요)라 CLAUDE.md
  "LLM 호출 절대 real call 금지" 위반이고 hermetic 빌드에서 못 돈다(langqv 에선 Dockerfile `-DskipTests`
  로 한 번도 CI 에서 안 돌던 수동 테스트). `LangQvBuilderTest.testBuilderWithAllFields` 의 `jsonKeyFile`
  필드도 제외(build() 가 Vertex SDK 를 즉시 init 하며 실제 GCP 키 요구 — 환경 결합). 이 live 테스트들은
  아카이브된 langqv repo 에 남는다.
- **이전 ADR 갱신** — [[0003-engine-subtree]] §3·§5 의 "langqv 는 submodule 로 남는다" 진술과 [[0002-monorepo-transition]] 의 langqv-as-shared-SDK 전제는 이 ADR 로 대체된다. **CLAUDE.md Architecture 절의 "langqv: … git submodule" 표기도 이 흡수 적용 시 "quvi 내부 패키지 `com.daquv.quvi.llm`"로 정정**해야 한다(drift 방지).
- **TLS 트랙 B(root 해소)** — [[0019-single-egress-transport]] 가 소유한다.
- **TLS/egress** — 통일 후 고객-경계 skip 이 단일 SSLContext/플래그로 수렴(현재 `CUSTOM_API_INSECURE_TLS`=v3.0 한정 + `LANGQV_INSECURE_TLS` 분할). 상세 [[0019-single-egress-transport]].
- **v3.0 분리** — 배포 버전(`release/v3.0`)은 흡수 대상 아님. v3.0 의 TLS 는 트랙 A(skip 두 군데)로 독립 처리.

## 5. 의도된 비대칭

- **engine=subtree · knowledge=submodule · langqv=완전 용해(package)** — 셋이 서로 다른 통합 모델인 건 의도된 비대칭이다. 기준: **lockstep 여부 × 같은 언어 여부.**
  - engine: quvi lockstep 이나 별도 Python 런타임 → Java 패키지 불가, subtree 가 천장.
  - knowledge: 독립 자산·lockstep 아님 → submodule(pinned pointer).
  - langqv: quvi lockstep + 같은 Java + 유일 소비자 → 패키지로 용해.
- [[0003-engine-subtree]] §5 의 "engine=subtree vs langqv/knowledge=submodule" 비대칭 항목은 이 ADR 로 갱신된다(langqv 가 더는 submodule 아님).

## Appendix

### Changelog
- **2026-06-15** — 신규 작성. 흡수 go/no-go 를 결정 A(흡수)로 정착. 발단: 공유 langqv `main`(`1cf5357`)에 LLM TLS skip 이 머지돼 `dev` 가 상속 → 흡수 go/no-go 가 강제됨. 실행은 Phase A(흡수)부터, egress transport 통일은 [[0019-single-egress-transport]] 로 분리.
