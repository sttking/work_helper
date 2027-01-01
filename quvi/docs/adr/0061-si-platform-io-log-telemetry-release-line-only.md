# 0061. SI 플랫폼 io_log 텔레메트리 접착부 — dev/main 라인에서 제거 (ADR 0055 §5 예외 철회)

> Date: 2026-07-27
> 영향 도메인: auth_and_roles(I8 신설 — SI 통합 축 spec 위치 교정), web_integration(I5 3번째 채널 서술 정정). 텔레메트리 접착부 자체는 어떤 spec 도 서술하지 않는다 — SI 플랫폼 축 라인 파티션 완결. 관련: [[0055-si-platform-llm-provider-release-line-only]](§5 첫 bullet 부분 대체).

## 1. 맥락 / Context

[[0055-si-platform-llm-provider-release-line-only]] 는 SI 플랫폼 LLM provider(`llm/<si>/`·`GatewayContext`·gateway 라우팅 integration)를 dev/main 에서 제거하면서, **SI 플랫폼 io_log 이벤트 리스너(`integration/<si>/`, 이하 접착부)는 명시적으로 제외**했다. (SI 플랫폼 축의 클래스·패키지·스크립트·설정·테이블의 정확한 이름은 `release/v3.0` 에 있다.) 근거는 §2·§5 에 이렇게 적혀 있다:

> 이건 provider 가 아니라 SI 플랫폼 io_log 테이블에 Generation 이벤트를 싣는 **양쪽 공유 텔레메트리 접착부**이고, v3.0 이 활발히 개발 중이다(`promptNm`·`totalTokens`·`thinkingTokens`·`tool` 필드). dev 에서 빼면 공유 코드를 *잘못된 방향으로* 벌린다.

**그런데 "공유"라는 전제가 작성 시점에 이미 거짓이었다.** 2026-07-27 실측:

- **dev 의 마지막 커밋은 `ce2385f3b`(2026-05-18)** — merge-base(2026-06-05) *이전*이다. ADR 0055 가 "활발히 개발 중"의 근거로 든 필드들은 전부 **v3.0 단독 커밋**이다: `ee34ca75c`(06-11 totalTokens) · `4def39c3a`(06-12 promptNm·tool) · `89bbeb3cb`(06-15 thinkingTokens). 분기 이후 dev 는 이 패키지를 **한 번도 건드리지 않았다.**
- **드리프트가 이미 76줄이다.** 5개 파일 중 node 이벤트 리스너 한 개가 갈렸고(나머지 4개는 동일), dev 에 없는 것은 `promptNm`·`totalTokens`·`thinkingTokens`·`tool` 필드와 `extractToolNames()` 메서드 전체다.
- **dev 는 적재하지 않는다.** SI 플랫폼 연동 on/off property 기본값 `false` → 접착부 설정 클래스의 `@ConditionalOnProperty` 가 막아 빈이 등록조차 안 되고, 애초에 dev 배포에는 싣을 대상 테이블(SI 플랫폼의 task 로그·io_log 테이블)이 없다. SI 플랫폼 배포 축 자체가 `release/v3.0` 전용이므로(ADR 0055 §1) 이 토글이 켜질 배포 형상이 dev 에 존재하지 않는다.
- **틀린 스냅샷을 테스트가 잠그고 있다.** 접착부의 리스너·repository 테스트 2개가 v3.0 대비 뒤처진 계약을 green 으로 유지한다.

즉 ADR 0055 가 provider 를 제거한 근거(§3(b) 실행 0 · §3(c) 드리프트 실재 + 틀린 값이 테스트로 잠김 — `Infer-API-Key` vs `Infer-Auth-Key`)가 **이 접착부에도 동일하게, 그리고 더 큰 규모로 성립**한다. 0055 는 이 축만 "아직 공유 중"으로 판정했는데, 그 판정이 실측과 어긋났다.

## 2. 결정 / Decision

**SI 플랫폼 io_log 접착부를 dev/main 라인에서 제거한다.** ADR 0055 §5 의 "dev 에 남긴다" 예외를 철회하고, SI 플랫폼 축 전체를 `release/v3.0` 전용으로 균일하게 만든다.

- **제거 범위**: `quvi/src/main/java/com/daquv/quvi/integration/<si>/` 5파일(설정 클래스·node 이벤트 리스너·로그 repository·이벤트 데이터 builder 인터페이스와 기본 구현), 테스트 2파일(리스너·repository), 설정 3곳(`application.yml` 의 SI 플랫폼 연동 on/off property, `docker-compose.yml`·`.env.example` 의 그 env). `integration/` 패키지는 하위가 비어 함께 사라진다.
- **함께 정리 — `SettingService.FIELD_META` 의 `llmModelType` 옵션에서 SI 플랫폼 provider 값 제거.** ADR 0055 가 provider 를 제거하며 dev provider 집합을 `vllm/gemini/gpt/claude/openrouter/vertex/vertex-endpoint` 로 못박았는데, web_quvi 의 admin 드롭다운에 그 값이 남아 **선택하면 dev quvi 가 해석할 수 없는 값**이 되는 상태였다. 0055 구현의 누락분이다.
- **제거하지 않는 것 — `NodeLifecycleEvent` 이벤트 인프라.** SI 플랫폼 리스너는 이 이벤트의 *한* 소비자였을 뿐이고, `NodeEventLoggingListener` 가 계속 소비한다. 발행부(`NodeService`)·이벤트 타입 모두 유지.
- **함께 정리 — SI 통합 축(축 B)의 spec 위치 교정.** SI 플랫폼 통합 spec(stub)을 dev 에서 삭제하고, 그 안의 유일한 참 명제를 `auth_and_roles.md` **I8** 로 옮긴다. 이 stub 은 "채널의 존재와 코드 진입점만 표시하고 contract 는 에어갭에서 결정"이라는 취지였으나, 실제로는 **미정(무엇을 신뢰하나)과 확정(어떻게 신뢰가 주입되나)을 한 파일에 섞어** 확정분까지 TBD 로 보이게 만들었다. 확정분은 인증 표면이라 spec 에서 사라지면 안 된다:
  - dev 의 `AuthContext.requireMaster(request)`·`requireAdminOrMaster(request)` 는 SecurityContext 가 비면 `CONTEXT_USER_ID`·`CONTEXT_USER_ROLE` attribute 를 폴백으로 신뢰해 비영속 User 로 복원한다(role 없으면 `customer`, `quvi_user` 부재 허용). **이 오버로드는 dev 전용 기능(`GoogleConnectionController`·`EkFileSourceController`)이 실제로 호출하는 살아 있는 경로다.**
  - 반면 그 attribute 를 *세우는* 주체는 quvi 코드에 없다 — v3.0 의 SI 플랫폼 동기화 스크립트가 싣는 인증 필터(`AdminQuviAuthenticationFilter`)가 SI 플랫폼 플러그인 오버레이로 세운다. 즉 채널 활성 여부·신뢰 근거는 배포 소유다.
  - 따라서 I8 은 *신뢰의 모양*(attribute 를 세울 수 있는 주체 = master 를 자칭할 수 있는 주체)만 고정하고, 구체 contract 는 배포로 넘긴다. SI 플랫폼 특정 필터의 정본은 v3.0 의 동명 spec 이 계속 소유한다.
- **제거하지 않는 것 — SI 통합 축의 코드.** web_quvi 의 `AuthContext.setExternalUser`·`ExternalUserInfo` 는 특정 SI 플랫폼에 비의존하도록 이미 일반화돼 있고 위 폴백 경로로 dev 에서 실행된다. SI 플랫폼 텔레메트리 접착부와 달리 죽은 코드가 아니다.
- **버린 접근:**
  - **A. 유지하되 ADR 0055 §5 서술만 실측에 맞게 정정** ("공유 중" → "v3.0 소유, dev 는 76줄 뒤처진 화석"). 거짓 서술은 없어지지만 죽은 코드·틀린 테스트·동기화 세금은 그대로 남는다. 0055 가 provider 에 대해 기각한 안 B(반쪽 동기화 현상 유지)와 같은 형태라 기각.
  - **B. v3.0 의 3커밋을 dev 로 백포트해 실제로 맞춤.** 0055 가 provider 에 대해 기각한 안 A 를 이 축에만 적용하는 것. dev 에서 실행될 일이 없는 코드를 맞추는 비용을 영구히 지불하겠다는 뜻이라 기각.

## 3. 근거 / Why

**이전 접근(dev 에 남김)의 탄생 맥락.** ADR 0055 는 SI 플랫폼 축을 정리하면서 provider 와 텔레메트리 접착부를 서로 다른 것으로 봤다 — provider 는 "dev 로 샌 예외", 접착부는 "두 라인이 공유하는 자산". 접착부가 공유라면 dev 에서 빼는 건 v3.0 의 개발 거점을 없애는 것이므로 남기는 게 맞았다. **판단 자체는 그 전제 위에서 옳았다.**

**부등호가 뒤집힌 맥락 — 전제가 틀렸다.**
- **(a) 공유가 아니다.** dev 는 분기 이후 이 패키지에 커밋한 적이 없고, 변경은 전부 v3.0 에서 나왔다. 개발 거점은 이미 v3.0 이고 dev 는 소비자도 기여자도 아니다. dev 에서 제거해도 v3.0 이 잃는 거점이 없다 — 애초에 dev 를 거점으로 쓰지 않았다.
- **(b) 벌어질까 봐 걱정한 게 아니라 이미 벌어져 있었다.** 0055 작성일(07-24) 기준 최신 v3.0 커밋(06-15)과 dev 최신(05-18) 사이에 한 달 이상, 76줄이 벌어져 있었다. "빼면 벌어진다"는 우려는 이미 실현된 상태에 대한 서술이 될 수 없다.
- **(c) 제거해도 잃는 런타임 능력이 0.** 토글 기본 off, 대상 테이블 부재, SI 플랫폼 배포 형상 부재 — 세 겹으로 죽어 있다.
- **(d) 틀린 계약이 green 으로 위장 중.** 0055 가 provider 제거의 결정적 근거로 든 바로 그 실패 양식(`Infer-Auth-Key`)이 여기서도 재현되고 있었다. dev 의 두 테스트는 v3.0 이 이미 고친 계약을 "통과"시킨다.
- **(e) 일관성.** SI 플랫폼 축의 나머지(동기화 스크립트/plugin/SVC/menu.yml/entrypoint 분기/provider)가 전부 v3.0 전용인데 접착부만 예외였다. 제거하면 **"SI 플랫폼 = v3.0 축" 규칙에 예외가 없어진다.**
- **(f) 되돌리기 비용이 싸다.** 복원 = `release/v3.0` 에서 cherry-pick. 0055 §3(e)와 동일하며, dev 가 뒤처진 쪽이라 **오히려 지금 복원하는 편이 정확하다**(dev 스냅샷을 되살리면 낡은 버전이 부활한다).

**받아들인 trade-off.** dev↔v3.0 의 동일 파일이 하나 더 사라져 라인 간 cherry-pack 표면이 줄어든다. 그러나 이 파일들은 이미 v3.0 단독 진화 중이라 dev→v3.0 방향의 이식이 발생할 여지가 없었고, 반대 방향(v3.0→dev)은 이 결정이 부정하는 바 그 자체다. 실질 손실 없음.

## 4. 함의 / Consequences

- **텔레메트리 접착부 자체는 spec 영향 없음** — 이를 서술하는 spec 이 애초에 없다(`docs/spec/` 전체에 SI 플랫폼 io_log·task 로그 테이블 언급 0건).
- **`auth_and_roles.md`** — **I8 신설**(외부 SI 컨텍스트 신뢰의 모양: attribute 폴백 경로·`customer` 기본 role·`quvi_user` 부재 허용, 그리고 진입 필터·신뢰 근거는 배포 소유). §2 의 spec 위치 교정 결과.
- **`web_integration.md`** — I5 3번째 채널 서술에서 SI 플랫폼 통합 spec 포인터를 걷고 `auth_and_roles.md` I8 로 재지정, Out of scope·Open questions 의 stub 참조 정리. 채널이 3개라는 사실은 그대로다 — **바뀐 것은 3번째 채널의 정본 위치**이고, 이 라인에 SI 플랫폼 통합 spec 은 더 이상 없다.
- **[[0055-si-platform-llm-provider-release-line-only]] §5 첫 bullet 은 이 ADR 이 대체한다.** 0055 는 append-only 기록이므로 본문을 고치지 않고, 해당 bullet 이 부분 대체됨을 0055 헤더에 표기한다. 0055 의 나머지(provider 제거 결정 전체)는 유효하다.
- **`llm_provider.md` 무영향** — dev provider 집합은 0055 가 이미 확정했다. `SettingService` 드롭다운 정리는 그 집합을 UI 에 반영한 것이지 집합 자체의 변경이 아니다.
- **`release/v3.0` 무영향** — v3.0 은 접착부를 완전히 보유하고 계속 개발한다. 이 결정은 dev/main 에만 적용된다.
- **워크스페이스 `~/src/CLAUDE.md` 갱신 필요** — "양쪽 공유는 Java io_log 접착부 하나뿐"이라는 서술이 거짓이 된다. SI 플랫폼 축의 dev↔v3.0 공유분은 **이제 0** 이다.

## 5. 의도된 비대칭 / 예외

- **`NodeLifecycleEvent` 는 남고 소비자 하나만 사라진다.** 코드만 보면 "SI 플랫폼 접착부를 뜯었는데 이벤트 인프라는 왜 남았나"로 읽힐 수 있으나, 이 이벤트는 SI 플랫폼 전용이 아니라 `NodeEventLoggingListener` 가 쓰는 일반 라이프사이클 훅이다. ADR 0055 가 `workflowType` 키에 대해 내린 판단과 같은 형태다.
- **web_quvi 에는 SI 플랫폼 흔적이 남는다** — `AuthContext` javadoc 의 SI 플랫폼 사용자 예시, agent-test 프론트의 SI 플랫폼 plugin 임베딩 대비 주석, `init.js` 의 mainframe AJAX 경로 추출. 전부 축 B(SI 배포 통합)이거나 임베딩 형상 대비이고, 이 ADR 의 대상인 텔레메트리 접착부와 무관하다.

## Appendix

### Changelog
- **2026-07-27** — 신규 작성. 발단: `docker-compose.yml` 의 SI 플랫폼 연동 env 가 dev 에 왜 있는지 묻는 과정에서, ADR 0055 §5 가 근거로 든 "v3.0 이 활발히 개발 중인 공유 코드" 전제를 커밋 이력으로 검증했더니 dev 의 마지막 커밋이 merge-base 이전(2026-05-18)이고 드리프트가 이미 76줄임이 드러남.
