# 0096. overlay 모델을 폐기한다 — 축 A 를 뒤집어 prompt·tool·response format·custom context 를 Universe 버전 축에 넣는다 — Decision Record

> Date: 2026-08-20
> 영향 도메인: sl_version(§5·§6·I1·I5), agent_custom_context, pipeline, column_label_gate,
>   code_mapping(§5 공유 모델), test_infrastructure
> 관계: ADR [0088](0088-version-models-three-timelines-two.md) **D6** 이 *"축 A 를 먼저 뒤집어야 한다 —
>   인스턴스 전역 자원에 anchor 를 주는 별개의 큰 결정이고 이 ADR 밖이다"* 라며 명시적으로 비워 둔 칸을
>   여기서 채운다. ADR [0087](0087-tenancy-model-universe-over-sources.md)·[0092](0092-domain-axis-unified-into-universe.md)
>   가 옮긴 anchor 의 마지막 잔여.

## 1. 맥락 / Context

### 1.1 재-anchoring 이 두 라운드 끝났고 넷만 남았다

`v2.9.4`(003~006)가 `db_connection_id` 축을, `v2.9.6`(001~004)이 `domain_name` 축을 `universe_id` 로
옮겼다. 그러고 남은 것은 넷이다 — `quvi_prompt_main` · `quvi_tool_main` ·
`quvi_response_format_main` · `quvi_agent_custom_context`. 넷 다 `universe_id` 도 `version_id` 도 없다.

ADR 0088 D2 의 **축 A**(*"이 자원이 anchor(Universe) 안에 사나, 인스턴스 전역인가"*)가 이 넷을
overlay 칸에 앉힌 근거는 *"인스턴스 전역이라 격리 단위가 없다"* 였다. 그 진술은 이제 순환이다 —
격리 단위가 없는 이유는 **아무도 준 적이 없기 때문**이고, 다른 모든 자원은 그 사이에 받았다.

### 1.2 결손이 세 곳에서 새고 있다 — 전부 같은 모양

- **rebase forward apply** — `SlMergeService` 의 되돌리기 경로는 제외 카테고리를 상수로 들었는데
  rebase 경로는 같은 목록을 손으로 나열해 `STRATEGY_RULE` 이 빠졌다. rebase 한 번이 운영 중인 전역
  행을 덮고 그 직전 값을 branch 오버레이로 고정해서, 작업자가 건드린 적 없는 값이 그 branch 의 merge
  로 되돌아갔다.
- **`SlExportImportService.mergePrompts`** — 매칭 identity 가 `(promptName, description)` 이고 쓰기
  대상이 전역 행이다. **Universe A 의 export 를 같은 배포의 Universe B 로 import 하면 B 의 prompt 가
  덮인다.** export/import 의 단위는 Universe 인데 이 경로만 배포 전역이다.
- **`AgentCustomContextService.forkToScope`** — `findAll()` 이라 개인 소유 행까지 모든 branch 로
  복사된다.

셋 다 **"Universe 로 좁힌 입력 → 배포 전역 write"** 한 모양이다. 개별 버그로 고칠 수 있고 첫째는
실제로 고쳤지만, 근원은 상수도 필터도 아니라 **전역 행이 존재한다는 사실**이다. 전역 행이 있는 한
이 모양은 경로가 하나 늘 때마다 다시 나온다.

같은 모양이 라벨 게이트에도 있다 — `LabelGateScorecard` 는 운영자의 Universe 로 거른 gold 로 θ/k
권고를 계산하는데, 그 권고를 confirm-apply 하는 `LabelGateConfigService.apply` 는 행이 하나뿐인
테이블에 upsert 한다. **한 Universe 의 gold 로 전 배포의 라벨 게이트가 움직인다.**

### 1.3 축 B 는 원래 성립했다

prompt 는 사람이 편집하고, 매 요청 작동하고, gold SQL 이 회귀를 잡는다. ADR 0088 의 표가 이 넷을
*"격리 불가 × **gate 성립**"* 칸에 앉힌 것 자체가 그 인정이다. 그래서 **축 A 만 뒤집으면 이 넷은
자동으로 branch 칸으로 간다** — 새 모델을 만드는 것이 아니라 이미 있는 칸으로 옮기는 것이다.

## 2. 결정 / Decision

### D1. 축 A 를 뒤집는다

prompt · tool · response format · custom context 에 Universe anchor 를 준다. ADR 0088 D6 이 유보한
결정을 **뒤집는 것이 아니라 채우는 것**이다 — 그 ADR 은 이 결정이 필요하다는 것까지 적어 두었다.

### D2. overlay 모델을 폐기한다 — 버전 모델은 셋에서 둘로

넷은 SL 핵심과 **동형**이 된다: 행이 `version_id NOT NULL` 을 들고 커밋마다 복사된다. branch 는 그
branch 의 versionId 를 가진 행일 뿐이다.

- `quvi_prompt_branch` · `quvi_tool_branch` · `quvi_response_format_branch` ·
  `quvi_agent_custom_context_branch` — **네 테이블을 drop 한다.**
- `SlMergeService` 의 제외 상수와 `SlVersionDataCopyService.copyMainPromptToolRfToBranch` 를 **삭제한다.**
  항목 단위 되돌리기 · rebase forward apply · `revertMain` 이 별도 코드 없이 넷에 걸린다.
- ADR 0088 D1 의 *"버전 모델은 셋"* 은 **둘**(branch · checkpoint)이 되고 2×2 의 overlay 칸이 빈다.

버린 것 — **축만 내리고 overlay 를 유지**(main 행에 `universe_id` 만 추가): 격리는 얻지만 타임라인이
없어 되돌리기가 여전히 불가능하고, 제외 상수는 이름만 바뀐 채 남는다. §3.1.

### D3. `AgentCustomContext` 는 `owner_type` 으로 가른다 — `scope` 이 아니다

- `owner_type=GLOBAL` (`owner_key="*"`) ⇔ `version_id IS NOT NULL` — 버전 축 안.
- `owner_type=USER` (`owner_key=userId`) ⇔ `version_id IS NULL` — 버전 축 밖.
- 두 방향 모두 **app 이 강제한다**(DB CHECK 아님 — 참조무결성·불변식을 app 이 소유하는 기존 규약).
- `scope`(`PRESENTATION`|`STRATEGY`)은 **직교 축으로 그대로 둔다.** 이 결정은 그 축을 건드리지 않는다.

버린 것 — **`scope=STRATEGY` 기준으로 가르기**: `USER+STRATEGY` 를 축에 넣고 `GLOBAL+PRESENTATION`
을 축에서 빼서 네 조합 중 둘이 반대로 간다. §3.2.

버린 것 — **테이블 분리**: `AgentCustomContextResolver` 가 두 저장소를 합쳐 읽게 되고, 개인·운영자
행이 같은 주입 자리를 공유한다는 사실이 스키마에서 사라진다.

### D4. `quvi_label_gate_config` 에는 Universe 축만 준다 — 버전 축은 아니다

`column_label` 이 앉은 칸(Universe-scoped · 버전 축 밖)에 같이 앉힌다. θ/k 는 SL 정의가 아니라 그
Universe 의 운영 파라미터이고, 되돌리기·PR 이 성립하는 대상이 아니다. 싱글턴 캐시는 Universe 별로
바뀐다.

### D5. seed 가 새 항목을 발견하면 그 Universe 의 main 을 advance 시킨다

**I5 가 강제하는 결정이다.** 넷이 버전 축에 들어오는 순간, 부팅 시 `SeedLoader` 가 active main 에
행을 INSERT 하는 것은 *"살아있는 versionId 의 데이터는 immutable snapshot"* 위반이 된다. 지금은 넷이
축 밖이라 문제가 되지 않던 것이다.

- 부팅 시 각 Universe 의 active main 을 기준으로 insert-if-absent 를 계산하고, **넣을 것이 하나라도
  있으면 새 main commit 을 만들어 거기에 넣는다.** 넣을 것이 없으면 커밋도 없다.
- Universe 가 0 개인 배포는 아무것도 심지 않는다. Universe 생성이 최초 main commit 을 만드는
  트랜잭션(I7)에서 seed 를 심는다.
- 다중 인스턴스 동시 부팅은 I3 의 조건부 UPDATE 가 한 쪽만 통과시키고, 진 쪽은 재계산 시 넣을 것이
  없어 커밋을 만들지 않는다.

버린 것 — **active main 에 직접 INSERT**: I5 를 넷에만 예외로 뚫는 것이고, 그 예외는 "prompt 는 SL
데이터가 아니다" 라는 폐기된 전제 위에서만 성립한다.

### D5-1. 버전 해석의 출처는 자리마다 다르다 — 행위자가 아니라 <b>가장 가까운 좌표</b>

`versionId` 를 안 받은 자리는 "지금 이 행위자의 active main" 으로 편다. 그런데 **파이프라인 해석
경로에는 행위자가 없다** — 그 스레드에는 SecurityContext 가 전파되지 않아 인증 주체를 물으면 실제
권한과 무관하게 항상 실패한다(`AgentCustomContextService#listForConsole` 가 같은 이유로 신원을 인자로
받는다). 그래서 해석의 출처를 자리마다 정한다:

- **파이프라인 해석** — `settingId` → 그 Setting 의 Universe. settingId 는 이미 손에 있고 Universe 를
  정하기에 충분하다.
- **무인 저작(alchemist)** — 코드 계약 도구는 버전을 가로질러 찾는다. 정의가 버전마다 갈리지 않고,
  이 경로에는 Universe 를 정할 주체가 없다.
- **그 외(사람이 부른 자리)** — 행위자의 Setting.

해석 규칙이 흩어지지 않게 셋 다 `ContextVersionResolver` 한 클래스에 둔다.

### D5-2. Universe 가 없는 배포는 도구 계약 검사를 보류한다

seed 가 Universe 의 버전에 심게 되면서, 조립 전 배포에는 도구 행이 <b>한 건도</b> 없다. 부팅 검증이
그것을 계약 위반으로 읽으면 새 배포가 뜨지 못한다 — Universe 를 만들려면 앱이 떠야 하는데 앱이
뜨려면 Universe 가 있어야 하는 순환이다. Universe 수가 0 이면 검사를 건너뛰고 로그만 남긴다.
**Universe 가 있는데 행이 없으면 종전대로 던진다** — 그건 진짜 계약 위반이다.

### D6. 백필은 각 Universe 의 **모든** main 커밋에 한다

active main 에만 백필하면 과거 커밋의 prompt 행이 0 건이 되고, 그 커밋으로 `revertMain` 하는 순간
새 main 이 prompt 없이 태어나 파이프라인이 선다. 과거 커밋에 넣는 값은 **이관 시점의 전역 행**이다 —
그 시점의 진짜 prompt 를 알 방법이 없으므로 정확한 복원이 아니라 **안전한 하한**이고, 이는 알려진
잔여 노출이다(§5).

## 3. 근거 / Why

### 3.1 축만 내리는 것으로는 문제가 안 풀린다

`universe_id` 만 추가하고 overlay 를 유지하면 main 은 여전히 *(Universe 당) 단일 행* 이다. 단일 행에는
이력이 없고, 이력이 없으면 되돌릴 대상이 없다 — ADR 0088 §1.2 가 *"갈래 2 는 자기 타임라인이 없다"*
로 적은 그대로다. `GLOBAL_MAIN_ROW` 는 `UNIVERSE_MAIN_ROW` 로 개명될 뿐 §1.2 의 세 결손 중 (a)·(c)
가 남는다. **격리는 blast radius 를 좁히지 목적을 바꾸지 못한다.**

반대로 버전 축에 넣으면 제외 목록 자체가 사라진다. 유지해야 할 예외가 없는 것이 예외를 한 곳에 모으는
것보다 낫다 — 이번에 고친 버그가 정확히 "예외 목록이 두 곳에서 갈라진" 버그였다.

### 3.2 왜 `owner_type` 이고 `scope` 이 아닌가

두 축은 서로 다른 질문에 답한다. `owner_type` 은 *"이 행이 무엇에 매달려 있나"*, `scope` 은
*"이 행이 무엇을 지시할 수 있나"* 다. 버전·Universe 스코프는 **행의 거처**에 대한 질문이므로
`owner_type` 의 일이다.

그리고 둘은 직교라 대체재가 아니다 — `AgentCustomContextService.create` 는 `scope=STRATEGY` 에
운영자 권한만 요구하고 소유자를 강제하지 않는다(주석: *"소유자가 누구든 운영자만 등록한다"*). 그래서
네 조합이 전부 도달 가능하고, `scope` 으로 가르면 `USER+STRATEGY`(개인에 매달린 행)가 버전 축에
들어가고 `GLOBAL+PRESENTATION`(운영자가 전원에게 거는 행)이 축에서 빠진다.

`owner_type=GLOBAL` 의 sentinel `owner_key="*"` 가 존재하는 이유가 *"컬럼이 NOT NULL 이라 sentinel 이
필요하다"* 는 것 — 즉 **진짜 소유자가 없다** 는 뜻이고, 그 자리가 정확히 Universe 가 들어갈 자리다.
`agent_custom_context.md` 가 유예해 둔 문장(*"소유 축에 값을 추가한다"*)이 지목한 축도 같다.

### 3.3 왜 게이트는 Universe 축이되 버전 축은 아닌가

θ/k 는 **판정의 파라미터이지 판정의 대상이 아니다.** SL 데이터는 "무엇이 참인가"를 담아 diff·승인이
의미를 갖지만, θ/k 는 커버리지와 정밀도의 운영 손잡이라 PR 로 승인할 내용이 없다. `column_label`
자체가 이미 같은 이유로 버전 축 밖에 있고(`sl_version.md` §6), 파라미터가 대상보다 더 강한 축을 갖는
것은 뒤집힌 배치다.

Universe 축은 필요하다 — 권고를 **계산하는 쪽**이 이미 Universe 로 걸러져 있어서다. 입력이 좁고 출력이
넓은 비대칭이 §1.2 의 다른 셋과 같은 결손이다.

### 3.4 왜 seed 가 커밋을 만드나

*"릴리스가 prompt 를 추가했다"* 는 **SL 이 바뀐 사건**이다. 버전 축의 존재 이유가 그런 사건을 이력으로
남기는 것이므로, 커밋을 만드는 것이 예외적 처리가 아니라 그 축의 정상 동작이다. 부수 효과로 운영자가
main history 에서 *"업그레이드가 무엇을 더했나"* 를 읽을 수 있게 되는데, 지금은 읽을 방법이 없다.

비용은 **배포당 Universe 수만큼의 커밋이 업그레이드마다 생긴다**는 것이다. 넣을 것이 없으면 커밋도 없어
정상 재기동에서는 0 건이고, 실제로 늘어나는 시점은 릴리스가 seed 를 건드린 부팅뿐이다.

## 4. 함의 / Consequences

- **`sl_version.md`** — §5 의 *버전 모델 셋* 어휘가 **둘**이 된다. ADR 0088 D2 의 2×2 는 남기되 overlay
  칸이 빈 칸이 되고, *"Prompt/Tool/RF 는 되돌리기 대상이 아니다"* 및 §6 의 규칙 문단은 **삭제**된다
  (예외가 아니라 소멸이다). I1 의 열거에 넷이 들어간다. D5 를 I5 의 귀결로 §4 에 명시.
- **`agent_custom_context.md`** — `owner_type` 이 버전 축 참여 여부를 정한다는 invariant 신설.
  §"파이프라인 단위 소유" 유예 항목은 이 ADR 로 해소되어 **Open questions 에서 내린다.** `scope` 축은
  변경 없음을 명시(직교가 유지된다는 것 자체가 읽는 사람에게 필요한 정보다).
- **`column_label_gate.md`** — θ/k override 의 단위가 배포에서 Universe 로 바뀐다. §6 성적표 루프의
  *"계산은 Universe, 적용은 배포"* 비대칭이 해소된다.
- **`pipeline.md`** — node config 의 prompt/tool 참조 resolve 가 setting 의 Universe 를 탄다.
  `main scope / branch scope` 어휘(`versionId=null` = main)가 **깨진다** — main 도 versionId 를 갖는다.
- **`code_mapping.md` §5** — *"Universe 끼리의 자동/강제 공유는 지원하지 않는다"* 의 마지막 예외
  (`mergePrompts` 의 전역 write)가 사라진다. 서술 보강만.
- **Liquibase (`v2.9.11`)** — **한 릴리스 안에서 닫는다.** 데이터 이동이 `CustomTaskChange` 라
  changelog 순서 안에서 돌기 때문에, expand 와 contract 를 릴리스로 가를 이유가 없다:
  컬럼 추가 → 전역 유일성 걷기 → 이동+원본 절단 → 버전 축 유일성 → 오버레이 표 drop → NOT NULL.
  `agent_custom_context.version_id` 만 nullable 로 남는다(개인 소유 행의 정상값 — D3).
  `quvi_label_gate_config` 에 `universe_id` 추가는 같은 릴리스의 독립 축이다. 신규 FK 는 `onDelete`
  없음 + `context="with-fk"`, 부모 정리는 app 이 명시 구현. 식별자는 `{접두}_{테이블}_{컬럼}` ·
  63 자 규약을 탄다.
- **`TextStoreEntityType`** — `PROMPT_BRANCH` · `AGENT_CUSTOM_CONTEXT_BRANCH` 가 화석이 된다. 본문은
  버전 행 자신의 id 로 키된다.
- **`VersionRef` 삭제** — main(현재/과거) vs branch 를 타입으로 가르던 sealed interface 는 쓰는 곳이
  diff 하나뿐이었고, 그 분기의 근거(`main 은 version_id IS NULL`)가 사라져 함께 없어진다. diff 는
  이제 두 versionId 를 받아 같은 방식으로 비교한다 — main 이력 전용 경로 넷도 같이 사라진다.

## 5. 의도된 비대칭 / 예외

- **개인 소유 행만 `version_id` 가 NULL 이다.** 한 테이블 안에서 축 참여가 갈리는 것은 코드만 보면
  일관성 결손으로 보이지만, 개인 규칙은 사용자에 매달려 있고 사용자는 `SettingService.universeIdOf`
  로 이미 Universe 에 닿는다 — 축을 한 번 더 주면 두 축이 서로를 부정할 수 있다(D3).
- **과거 main 커밋의 prompt 는 이관 시점의 값이지 그 커밋 당시의 값이 아니다.** 복원할 원본이 존재하지
  않는다. ADR 0088 이 `ek_commit_id` 를 nullable 로 둔 것과 같은 종류의 잔여이며, 다른 점은 여기서는
  NULL 을 둘 수 없어(파이프라인이 선다) 하한을 채워 넣었다는 것이다(D6).
- **`scope` 축은 이 결정에 참여하지 않는다.** `owner_type` 만 바뀌고 `PRESENTATION`/`STRATEGY` 의
  정책 차이(평가 포함 여부·활성 토글 종속·상한·허용 `kind`)는 그대로다.
- **규칙 diff 만 MODIFIED 를 유지한다.** 다른 셋은 ADDED/DELETED 도 만드는데 규칙만 안 만드는 것은
  정책이 아니라 wire 의 한계다 — diff 항목이 `scope`·`kind`·`priority` 를 나르지 않아 규칙을 다시
  만들 정보가 없다. 그래서 브랜치에서 <b>새로 만든</b> 규칙은 merge 로 넘어가지 않는다. wire 를
  넓히는 것은 별개 결정이다.
- **편집이 브랜치를 요구하게 됐다.** 옛 모델에서 prompt/tool/RF 의 생성·삭제만 main 직접 조작이었던
  것은 branch 에 담을 자리가 없어서였고, 그 자리가 생기면서 SL 핵심과 같은 규율로 통일된다.
  운영자 입장에서는 *"prompt 하나 만들려고 브랜치를 파야 하나"* 로 보이지만, 그것이 정확히 SL 모델을
  하나 만들 때 이미 하고 있는 일이다.
- **게이트는 Universe 를 얻지만 버전을 얻지 않는다.** 넷과 나란히 놓으면 미완성으로 보이나 §3.3 의
  귀결이다.

## Appendix

### Changelog
- **2026-08-20** — 신규 작성. ADR 0088 D6 이 비워 둔 축 A 를 뒤집고(D1), overlay 모델을 폐기해 버전
  모델을 셋에서 둘로 줄이고(D2), `AgentCustomContext` 의 축 참여 기준을 `owner_type` 으로 못 박고(D3),
  라벨 게이트에 Universe 축만 부여하고(D4), I5 와의 충돌을 seed-advance 로 해소하고(D5), 백필 범위를
  전 main 커밋으로 정했다(D6).
