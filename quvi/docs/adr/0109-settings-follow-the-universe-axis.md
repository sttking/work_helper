# 0109. 설정도 Universe 축을 따른다 — `quvi_setting` 해체와 COMMON_SETTING_ID 폐기 — Decision Record

⚠️ **Partially superseded by ADR [9wrv2k](9wrv2k-wiring-is-a-version-value.md)** (2026-10-13) — node 배선(D3)은 Universe 의 값이 아니라 그 Universe 의 version 의 값이다. 설정이 사람이 아니라 Universe 를 따른다는 결정은 유효하다.

> Date: 2026-08-24
> 영향 도메인: universe(I9~I11 신설), pipeline(설정 묶음의 소유 축 · I10 루프 상한),
>   llm_provider(I6 신설), auth_and_roles(§5 virtual user 근거), code_mapping·sl_version(공유 모델 문장)
>   — 바뀌지 않는 것은 §4 말미
> 관계: [0087](0087-tenancy-model-universe-over-sources.md)·[0092](0092-domain-axis-unified-into-universe.md)·[0096](0096-overlay-model-retired-axis-a-flipped.md)
>   이 세운 축을 **설정까지** 연장한다. 0092 §5 의 "commonSettingId 모드에서는 가시성이 배포 전역이 된다"를 폐기로 대체.

## 1. 맥락 / Context

`QUVI_COMMON_SETTING_ID` 는 **결정된 적이 없다.** ADR 0건, 소유 spec 0건이고, `cdc4471b1`(2026-02-24,
"fix: seperate user id")에서 `loadByUserId` 앞에 6줄 분기로 들어왔다 — ADR 체계보다 앞선다.

**그 모드가 실제로 푼 문제**: 계정이 발급될 때마다 db·llm·context·semantic layer 를 처음부터 다시
설정해야 했고, `customer` 는 admin 화면에 못 들어가 스스로 할 수 없었으며 남이 대신 해줄 경로도
없었다. 그래서 "전원이 Setting 행 하나를 본다"로 눌렀다. 문제 정의로는 정확했다.

**문서가 말하는 것**은 그보다 좁다. 목적 진술은 `code_mapping.md` 와 `sl_version.md` 에 중복된 한
문장뿐이다 — *"LLM·시스템 설정처럼 Universe 를 넘는 글로벌 공유: `COMMON_SETTING_ID` 메커니즘."*
`auth_and_roles.md` §5 는 파생물(virtual user)의 이유만 적고 모드 자체는 "두 모드 분기는 운영 config
결정"으로 넘긴다. 나머지 언급은 전부 **파급 처리**다: 0092 §5(가시성이 배포 전역이 됨 — 이유가
"그 모드의 정의가 그래서"라는 순환), `mcp_client.md` §5(config `userId` 가 공유 Setting 소유자로
collapse → 2026-06-08 cross-user 유출), ADR 0007 changelog(common-setting 이 미patch gap 이었음).
축의 정본인 `universe.md` 는 이 모드를 **한 번도 언급하지 않는다.**

**그 사이에 축이 생겼다.** 0087 이 Universe 를 세우고, 0092 가 domain 축을 흡수하고, 0096 이
prompt·tool·response format·custom context 를 버전 축에 넣었다. 원래 고통의 목록 넷 중 **db 와
semantic layer 는 이미 Universe 공유로 넘어갔다** — `quvi_db_connections` 에는 `user_id` 컬럼이 없고
소스 결합은 `quvi_universe_source` 가 갖는다. 남은 것은 llm 과 context 다.

**실측하니 `quvi_setting` 에 개인 축이 없다.** 비-키 컬럼 33개를 성격으로 가르면:

| 축 | 개수 |
|---|---|
| 배포 인프라 (`llm_json_key_file_path` `llm_streaming` `llm_context_window_tokens` `quvi_engine_url`) | 4 |
| Universe — LLM base (`node_override` 와 2단 fallback 을 이루는 것들) | 11 |
| Universe — 튜닝·harness·test (topK 2, `prompt_formatter_db_date`, agent 5, test 9) | 17 |
| agent 루프 (`agent_max_iterations`) | 1 |

사람의 정체가 값을 결정하는 컬럼은 **하나도 없다.** 인증정보조차 Setting 이 아니라 배포 파일
`quvi_llm_key.json` 에 provider 별로 산다(`LlmConfigFactory:27`). `user_id` 키는 배포 축과 Universe
축을 담을 그릇이 없어 빌려 쓴 것이고, **COMMON_SETTING_ID 는 그 잘못 빌린 키를 상수로 눌러
무력화하는 장치**였다. 정확히 그래서 잘 들었다.

**그 비대칭이 데이터를 남겼다.** `v2.9.6/002` 백필은 `quvi_setting` 을 `user_id` 로 join 하는데,
common 모드에서는 사용자들이 자기 Setting 행을 갖지 않아 **전체가 no-op** 이 된다. 런타임
(`SettingService.universeIdOf`)은 common 을 short-circuit 하므로 살아남았고, 마이그레이션만 그
전제를 몰랐다 — q-play 의 `universe_id IS NULL` 세션 401건이 그 잔여다.

## 2. 결정 / Decision

### D1. `quvi_setting` 을 해체한다

33개 컬럼을 성격에 맞는 축으로 흩고 표를 없앤다. 남는 것은 `user_id → universe_id` 매핑 하나뿐이라
**`quvi_user` 로 흡수**한다. 설정 표가 아니라 배정값이었기 때문이다.

### D2. `quvi_universe_config` 를 만든다 (PK `universe_id`)

Universe 축 28개(LLM base 11 + 튜닝·harness·test 17)가 여기로 온다. 배포 인프라 3개
(`llm_json_key_file_path`·`llm_streaming`·`llm_context_window_tokens`)는 **표를 늘리지 않고**
`universe_id = 0` 배포 행 관례로 같은 표에 둔다. 운영자가 재기동 없이 고치는 값이라 yml 이 아니다.

### D3. `quvi_node_config` 가 Universe 로 이사한다 (`setting_id` → `universe_id`)

파이프라인 노드↔prompt·tool 배선은 개인 취향이 아니라 context 다. **같은 context 위에서 노드
배선만 다르면 애초에 동작하지 않는다.** 이 표는 이미 절반이 그쪽에 있었다 —
`DefaultNodeConfigSeeder.buildDefault(settingId, nt, versionId)` 가 tool 을 **versionId 로 읽어**
채우면서 행은 `setting_id` 에만 매달았다. 0096 이 context 넷을 버전 축으로 옮길 때 남은 잔여다.

### D4. 반복 설정은 `node_override` 를 떠난다

`node_override` 는 LLM 파라미터 10개와 agent 제어 2개(`maxIterations`·`retryCount`)를 한 JSON 에
담고 있었고, 소비처도 이미 갈려 있다 — `NodeLlmConfigFactory.mergeConfig` 는 앞의 10개만 읽고,
뒤의 둘은 `QuviSettingDefaults.effectiveMaxIterations`/`effectiveRetryCount` 가 따로 읽는다.

**"노드별 반복 설정"은 사실상 전체 반복 설정이었다.** 루프 실행자는 여섯인데
(`SQL_AGENT`·`QUVI_BOT`·`CUSTOM_REPORT_GENERATE`·`CUSTOM_REPORT_REFINE`·`ALCHEMIST`·`GOLD_DIGGER`),
아무도 노드 override 를 심지 않아 전원이 `AGENT_MAX_ITERATIONS = 10` 하나를 받는다. 성격이 다른
루프가 상한을 공유해 이미 한 번 깨졌고, 축을 고치는 대신 상수 하한으로 우회했다:

```java
// custom report(generate/refine) 전용 agent 루프 하한.
// 측정 근거: wf e5de8f01 refine 이 3파일 write + 반응형 polish 로 10칸 글로벌 천장 초과.
public static final int REPORT_AGENT_MIN_ITERATIONS = 16;
```

따라서 **반복 설정은 Universe 단위 설정**이고(`quvi_node_config` 가 Universe 로 가므로 노드마다
값을 갖는 것은 그대로다), 설정되지 않았을 때의 기본값은 루프마다 다르게 `PipelineNodeType` 이
갖는다 — 이미 `defaultContextName`·`optional`·`isToolCalling` 을 든 매트릭스 정본이고,
`DefaultNodeConfigSeeder` 가 Universe 마다 행을 심으므로 seed 값의 자리로 맞다.
`REPORT_AGENT_MIN_ITERATIONS` hack 과 `Setting.agent_max_iterations` 컬럼은 사라진다.

### D5. `LlmOverride` — 같은 모양이 두 자리에 선다

D4 를 걷고 나면 노드 축에 남는 것은 LLM 설정뿐이다. 그 10개를 `LlmOverride` 로 뽑는다.

| 담는 곳 | 소유 | 모양 |
|---|---|---|
| `quvi_node_config` 의 override | Universe | `LlmOverride` |
| `quvi_user.llm_override` | 개인 | `LlmOverride` |
| `quvi_node_config` 의 반복 설정 | Universe | `maxIterations` · `retryCount` (별도 칸) |

`mergeConfig` 시그니처는 `LlmOverride` 로 좁힌다 — 이미 그 10개만 읽으므로 **동작 변화가 0**이다.

### D6. 개인 층은 LLM 하나뿐이고, Universe 가 정한 것 전부를 덮는다

해소는 **필드 단위**로 아래 순서다. `null` 인 필드는 다음 층으로 통과한다.

```
quvi_user.llm_override  ??  ( node LlmOverride  ??  universe LLM base )  ??  배포 기본
```

노드별 LLM 설정과 기본 LLM 설정은 **둘 다 Universe 소유**라 개인 층과 경쟁하지 않는다 — 층은
구체성이 아니라 소유 축으로 갈린다. 개인이 `modelName` 만 적으면 노드가 정한 `temperature` 는
그대로 살아남는다.

**customer 편집 개방은 유예한다.** 컬럼과 해소 체인만 먼저 넣고, 편집은 admin(운영자가 대신
설정)으로 시작한다. 여는 조건은 §5 의 두 제약을 닫는 것이다.

### D7. engine URL 의 정본은 yml 하나다

`Setting.quvi_engine_url` 을 삭제한다. `app.engine.url`(`ConfigSurface:42`, `QUVI_ENGINE_URL`)이
이미 있고 **지금 두 출처가 갈려 있다** — `SqlVariantEngineClient:43` 은 `timeouts.url()` 로
라우팅하는데 `EngineClientFactory`·`BlobStoreConfigService`·`RemoteEngineSimilarity`·
`ExpressionTestCaseLabelLoader` 는 Setting 컬럼으로 라우팅한다. `QuviSettingDefaults:26` 에 같은
문자열의 세 번째 사본이 있다. engine 은 ADR 0049 로 quvi 이미지에 co-package 되므로 고를 값이 아니다.

### D8. COMMON_SETTING_ID 를 폐기하고 그 자리를 **기본 Universe** 가 받는다

D1~D7 후에는 공유할 설정이 남지 않는다. 다만 §1 의 원래 고통 중 하나 — 신규 계정의 축을 누가
정해주나 — 는 축 분해로 사라지지 않는다. 그 자리를 **배포 기본 Universe 하나**가 받는다.
`quvi_user.universe_id` 가 비면 그 값으로 떨어진다. common 모드의 virtual user(비영속 User)는 DB
행이 없어 자동으로 같은 경로를 탄다.

### D9. 이관은 값이 실제로 갈릴 때만 멈춘다

per-user 모드 배포의 N개 `quvi_setting` 행을 `quvi_universe_config` 1행으로 접을 때, **값이 하나면
그대로 쓰고 실제로 갈린 컬럼이 있을 때만 `preConditions onFail="HALT"` 로 멈춘다.** 자동으로 하나를
고르면 남의 설정이 조용히 남을 값을 덮는다. 갈려 있을 이유가 거의 없으므로(한 운영자가 admin
화면에서 설정한 것들이고, 갈렸다면 그게 바로 없애려는 고통이다) 실무상 거의 안 걸린다.
`v2.10.1` 이 라벨 전역 티어를 걷을 때 쓴 것과 같은 형태다.

## 3. 근거 / Why

**부등호를 뒤집은 것은 Universe 의 등장이다.** 2026-02 에는 설정을 공유할 축이 `user_id` 밖에
없었고, 그 축에서 공유란 "전원이 한 행"뿐이었다. 지금은 db 와 semantic layer 가 이미 Universe 로
공유되고 있어, 설정만 다른 축에 남아 있을 이유가 없다.

**Universe 만으로는 절반이다 — 그래서 3축이다.** 배포 인프라 4개는 Universe 에 옮겨도 집이
아니다. Universe N개면 같은 LLM 엔드포인트 사본이 N개가 되어, 계정마다 복사하던 문제가 규모만
줄어든 채 돌아온다. 그래서 배포 축을 별도로 남긴다(D2 의 `universe_id = 0` 행, D7 의 yml).

**개인 축을 다시 여는 것이 원래 고통의 재발이 아닌 이유**: 그 고통은 개인 축이 *있어서*가 아니라
개인 축이 **base 였기 때문에** 났다. 비어 있으면 Universe 값이 그대로 나오는 override 층은 신규
계정에 아무 부담도 주지 않는다. 판별식은 "개인 축이 있나"가 아니라 "개인 축이 비었을 때 동작하나"다.

**표면이 좁아서 값싸다.** `setting.getLlm*` 직접 호출 42건이 파일 4개에 있고(`LlmConfigFactory` 19,
`LlmCommand` 13, `AnalyticsStepResolver` 2, `QuviRuntimeConfigurationProvider` 2), 하류 전부는
`LLMConfig`/`QuviRuntimeConfiguration` 을 읽는다. **읽기 seam 이 이미 하나로 모여 있어 출처를 갈라도
하류는 모른다.** "74개 파일이 Setting 을 만진다"는 겉보기 숫자와 실제 비용이 다르다.

**버린 길**:
- *COMMON_SETTING_ID 존치 + 백필만 고치기* — `v2.9.6` 백필에 `common-setting-id` 파라미터를 주면
  q-play 잔여는 걷힌다. 기각: 같은 형태의 결함이 앞으로도 마이그레이션마다 재발한다. 원인은
  백필 쿼리가 아니라 "사용자마다 Setting 이 있다"가 배포 모드에 따라 참/거짓인 것이다.
- *`quvi_setting` 유지 + `universe_id` 만 Universe 로* — 표가 잡탕인 채 남아 축이 넷인 상태가
  지속된다. 이 ADR 이 답하려는 물음이 그대로 열려 있다.
- *반복 설정을 `quvi_universe_config` 스칼라 컬럼으로* — 여섯 루프가 다시 값 하나를 공유해
  `REPORT_AGENT_MIN_ITERATIONS` 와 같은 우회가 재발한다.

## 4. 함의 / Consequences

- **`universe.md`** — 축의 정본이 처음으로 설정을 포함한다. "사용자가 어느 Universe 에 서는지는
  `Setting.universeId` 가 정한다"(현재 `sl_version.md` 에 있는 문장)의 주어가 `quvi_user.universe_id`
  로 바뀌고, **기본 Universe**(D8)가 이 spec 의 어휘로 들어온다.
- **`auth_and_roles.md`** — §5 "commonSettingId 모드의 virtual user" 의 *이유*가 바뀐다. 비영속
  User 는 남지만(챗 세션마다 User 를 사전 생성하지 않는다는 목적은 유효) 그 근거가 "공유 Setting"
  이 아니라 "기본 Universe"가 된다. §1.4 "범위는 검사되는 것이 아니라 유도되는 것" 은 그대로다 —
  유도의 출처만 `Setting` 에서 `User` 로 옮긴다.
- **`llm_provider.md`** — 운영자 입력의 자리가 셋(배포 행·Universe base·노드)에서 넷(+개인)이
  된다. I1 의 URL 정규화는 층과 무관하게 최종 해소값에 적용된다는 점을 명시해야 한다.
- **`pipeline.md`** — node config 의 소유 축이 setting → Universe 로 바뀐다(D3). 루프 상한의
  기본값이 `PipelineNodeType` 에 산다는 것도 여기 정착한다(D4).
- **`code_mapping.md`·`sl_version.md`** — 중복된 "공유 모델" 문장에서 `COMMON_SETTING_ID` 갈래가
  사라진다. 남는 문장: 데이터 공유는 export/import, 시스템 설정은 **Universe**.
- **web_quvi 의 `QuviSettingDefaults` 사본** — quvi 쪽 javadoc 이 이미 경고하는 그 사본이 화면
  기본값의 출처다. 기본값이 루프별로 갈리면(D4) 두 사본을 짝 맞춰 고쳐야 한다.
**바뀌지 않는 spec 셋** — 처음에 영향 목록에 넣었으나 심문 결과 손댈 것이 없었다. 근거를 남긴다:

- **`config_binding.md`** — 이 spec 의 키 전수는 *yml 의 스냅샷*이고 정본은 yml 이라고 스스로
  적는다. D7·D8 이 구현되기 전에 목록에서 키를 빼면 지금 거짓이 된다. 구현 PR 이 yml 을 고칠 때
  같이 움직인다. (그때 닫히는 현재 결함 하나: quvi 의 `application.yml` 에 `common-setting-id` 가
  선언돼 있지 않아 — 코드가 relaxed binding 으로 raw env 를 읽는다 — yml 에서 생성한 env 전수에
  `QUVI_COMMON_SETTING_ID` 가 **web_quvi 목록에만** 있고 quvi 목록엔 빠져 있다.)
- **`data_layer.md`** — 이 spec 은 저장소 *경계*(정본은 무엇인가·긴 텍스트·blob·changeset 규율)를
  소유하지 표 목록을 소유하지 않는다. 표가 사라지고 생기는 것은 I3 아래의 통상 스키마 변경이다.
- **`mcp_client.md`** — §5 의 "common-setting 모드에서 config `userId` 가 공유 Setting 소유자로
  collapse 된다"는 서술은 invariant 의 `(이유: …)` 안에 있는 **시스템의 과거**이고, 그 invariant 가
  왜 이 모양인지의 근거다(`docs/spec/AGENTS.md` Hard rule 5 의 "가장 흔한 오독"). 모드가 사라져도
  지우지 않는다 — `actingUserId` 계약이 옳은 이유는 common 모드가 아니라 grant 키가 resource
  owner 여야 한다는 것이고, 그 사고가 이 결정보다 오래 산다.

**백필 no-op 은 원인 층위에서 닫힌다.** D1 후에는 common 모드에서도 사용자마다 행이 생기므로
(얇은 `quvi_user` 행) `v2.9.6` 이 밟은 형태 — `user_id` join 이 통째로 no-op — 가 재발하지 않는다.
남은 잔여를 걷는 `universe_id` NOT NULL 절단은 이 ADR 을 기다리지 않았다(범위가 작고 독립적이라
순서상 먼저다). `v2.10.6` 백필 · `v2.10.7`~`v2.10.9` 절단으로 랜딩했다.

## 5. 의도된 비대칭 / 예외

- **`quvi_universe_config` 에 `universe_id = 0` 인 행이 있다.** 그 행은 Universe 가 아니라 배포다.
  표를 하나 더 만들지 않기 위한 관례이며, 실재하는 `quvi_universe` 행을 참조하지 않는다(FK 없음 —
  참조무결성은 app 소유라는 기존 규율과 같은 자리).
- **개인이 override 할 수 있는 것은 LLM 파라미터 10개뿐이고, 그중 provider 를 바꾸는 셋은 자유
  입력이 아니다.** 인증정보는 배포 파일 `quvi_llm_key.json` 에 provider 별로만 있고, 없는 provider
  를 고르면 `LlmConfigFactory:87` 이 `return null` 하여 LLMConfig 가 아예 안 만들어진다(파이프라인
  전체 실패). 게다가 `mergeConfig` 주석이 적듯 *"modelType 을 다른 provider 로 바꿔도 endpoint 는
  credentials 파일에 없으므로 노드가 직접 지정해야 한다"* — provider 를 바꾸는 override 는 `url` 을
  함께 줘야 한다. 그래서 개인에게 노출할 표면은 모델명 목록이 아니라 **`(modelType, url, modelName)`
  묶음의 화이트리스트**여야 하고, 그 화이트리스트는 `quvi_universe_config` 가 갖는다.
  비용 경계도 같이 닫힌다 — 키가 배포 것이라 개인이 고른 비싼 모델의 비용은 배포가 문다.
- **`llm_context_window_tokens` 는 어느 override 대상도 아니다.** `mergeConfig` 가 base 값을 그대로
  통과시킨다("노드 단위 override 없음" — 모델이 노드마다 달라도 `ContextWindowResolver` 가 그
  모델에서 자동 조회한다). 배포 행에만 산다.
- **`llm_retry_count` 는 반복 설정처럼 보이지만 LLM 축이다.** 429 재시도는 루프 성격이 아니라
  provider 사정이고, 이름의 `llm_` 접두가 그 소속을 이미 말한다. 개인 override 대상에서는 빠진다
  (비용·지연 축이라 사용자가 정할 값이 아니다).

## Appendix

### Changelog
- **2026-08-24** — 신규 작성. `universe_id` NOT NULL 절단을 준비하다 `v2.9.6` 백필이 common-setting
  모드에서 no-op 인 것을 발견하고(q-play 잔여 401건), 원인을 추적하니 COMMON_SETTING_ID 의 존재
  이유를 결정한 문서가 없다는 데 닿았다. 모드를 심문한 결과 `quvi_setting` 에 개인 축이 0개이고
  표가 축 넷의 혼합이라는 것이 드러나, 모드를 고치는 대신 표를 해체하기로 결정.
