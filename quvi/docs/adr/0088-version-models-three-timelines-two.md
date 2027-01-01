# 0088. 버전 모델은 셋, 타임라인은 둘 — 판정 축을 못 박고 SL→EK 단방향 포인터를 남긴다 — Decision Record

> Date: 2026-08-14
> 영향 도메인: sl_version(§5·§6·I6), knowledge_storage(I29), knowledge(I5),
>   gold_digging·test_infrastructure(TestRun 재현), semantic_layer
> 관계: ADR [0087](0087-tenancy-model-universe-over-sources.md) 이 세운 **자원 축의 시간 축 짝** —
>   0087 D5 가 *"SL 과 EK 버전 모델이 새 anchor 위에서 수렴하는지 따로 사는지는 정하지 않는다"* 고
>   명시적으로 남긴 칸을 여기서 정한다.

## 1. 맥락 / Context

### 1.1 버전 모델이 몇 개인지 아무도 센 적이 없다

코드에는 이미 **셋**이 있다.

| | 표현 방식 | 되돌리기 | branch | 실물 테이블 |
|---|---|---|---|---|
| **SL 핵심 자산** | 버전마다 **행 전체 복사** | forward revert (`SlMergeService.revertMain`) | 있음 | `quvi_layer_version` + `quvi_semantic_model`·`_expression`·`_join`·`_rls`·`quvi_code_mapping`·`quvi_analysis_context`·`quvi_retrieval_config` (각 `version_id NOT NULL`) |
| **SL 글로벌 자산** | main = **단일 행**, branch 동안만 오버레이 | **대상 아님** | overlay 만 | `quvi_prompt_main`(**anchor 컬럼 없음**) + `quvi_prompt_branch`, tool·response_format·agent_custom_context 동일 |
| **EK** | **content-addressed 해시 목록** — 본문 미복사 | forward revert | 없음 | `quvi_ek_commit` + `quvi_ek_commit_entry` + `quvi_ek_generation` |

두 번째 갈래는 `VersionedAsset` 인터페이스에 주석 한 줄로만 존재한다 —
*"main commit chain 미참여 — main = version_id IS NULL 단일 row, branch 동안만 branch versionId 로 fork."*
그리고 `quvi_prompt_main` 에는 **`version_id` 컬럼 자체가 없다.** `Prompt` POJO 의 `versionId` 필드는
읽을 때 조립되는 값이지 저장된 것이 아니다.

### 1.2 갈래는 셋인데 타임라인은 둘이다

- `quvi_layer_version` — 갈래 1 이 소유하고 **갈래 2 가 branch 동안만 얹혀 쓴다**
- `quvi_ek_commit` — 갈래 3 소유

**갈래 2 는 자기 타임라인이 없다.** `sl_version.md` 가 *"Prompt/Tool/ResponseFormat 은 되돌리기 대상이
아니다"* 라고 적은 것은 결함 서술이 아니라 이것의 직접 귀결이다 — 되돌아갈 이력이 애초에 없다.

### 1.3 갈라짐에는 근거가 있다. 뭉개진 것은 갈라짐이 아니라 **anchor 공유**다

`knowledge.md` I5 는 EK 가 SL Version lifecycle 을 안 타는 이유를 이미 논증해 두었다 — digest 는
tool-call 로만 로드돼 blast radius 가 작고, gold SQL 테스트 루프가 거의 건드리지 않아 test→promote 논리가
성립하지 않으며, 사람뿐 아니라 **Assayer 라는 자율 편집자**가 쓴다. 갈래 셋은 우연이 아니다.

우연인 것은 **셋이 같은 좌표(`db_connection`)에 매달려 있다는 사실**이다. 이건 결정된 적이 없다 — 연결이
하나뿐이라 질문이 뜨지 않았을 뿐이고, ADR 0087 D5 가 anchor 를 Universe 로 옮기면서 노출됐다.

### 1.4 결손은 추상적이지 않다 — 오늘 이미 두 곳에서 새고 있다

- **`quvi_test_run` 은 `version_id` 만 든다.** gold SQL 테스트가 어제 통과하고 오늘 실패하면 SL 이 변한
  것인지 EK 가 변한 것인지 **구별할 수단이 없다.** 같은 `version_id` 로 두 번 돌린 결과가 다를 수 있는데
  그 차이가 어디에도 기록되지 않는다.
- **`revertMain` 은 SL 만 되돌린다.** *"v10 으로 되돌렸다"* 의 실제 의미는 *"SL 만 v10, EK 는 현재"* 인데
  운영자에게 그렇게 보이지 않는다.

양방향 참조는 **0건**이다 — SL 코드는 `EkCommit` 을 모르고 EK 코드는 `LayerVersion` 을 모른다.

## 2. 결정 / Decision

### D1. 버전 모델은 셋이고, 셋으로 **확정**한다

§1.1 의 표를 의도된 상태로 승인한다. **오늘 상태를 바꾸는 결정이 아니라 이름을 주는 결정이다** —
`branch 모델` · `overlay 모델` · `checkpoint 모델`. 코드 변경 0, 새 테이블 0.

### D2. 갈래를 정하는 **판정 축 둘**을 못 박는다

갈래를 *세는 것*은 결론이 아니다. "셋이고 늘 수 있음" 으로 두면 새 자원마다 자기 버전 모델을 발명해도
된다는 허가증이 된다 — 오늘 상태가 정확히 그렇게 만들어졌다.

- **축 A — 격리가 가능한가.** 이 자원이 anchor(Universe) 안에 사나, 인스턴스 전역인가
- **축 B — gate 가 성립하는가.** 편집자가 사람이고, 변경이 매 요청 작동하고, 테스트로 검증되나

| | **B: gate 성립** | **B: gate 불성립** |
|---|---|---|
| **A: 격리 가능** | **branch 모델** — fork·PR·merge·conflict<br>SL 핵심 자산 | **checkpoint 모델** — 선형 commit·forward revert<br>EK |
| **A: 격리 불가** | **overlay 모델** — main 단일 행 + branch 중에만 fork<br>prompt·tool·response format·규칙 | *(비어 있음)* |

**새 자원은 모델을 고르는 것이 아니라 두 질문에 답해서 칸에 앉는다.** 네 번째 모델을 만들려면
*"이 두 축으로 분류가 안 된다"* 를 먼저 보여야 한다 — 그것이 넷째 갈래의 문턱이다.

빈 칸(격리 불가 × gate 불성립)이 채워지려면 *인스턴스 전역인데 무인 편집되는 자원* 이 나와야 한다 —
예컨대 Assayer 가 prompt 를 직접 고치게 되는 순간. 그때 이 표가 새 모델이 필요함을 미리 알린다.

### D3. anchor 는 공유하고 **타임라인은 분리한다**

Universe 하나 위에 타임라인 둘(`quvi_layer_version` · `quvi_ek_commit`)이 산다. 수렴시키지 않는다.
**오늘의 우연을 결정으로 승격하는 것**이고, 새로 만드는 것이 아니다.

버린 것:

- **(a) EK 에 branch 를 준다** — Assayer 가 *"어느 branch 에 쓸지"* 를 정해야 한다. 사람이 정할 수 없는
  것을 무인 편집자에게 미루는 것이고 I5 의 근거를 정면으로 뒤집는다.
- **(b) SL 을 checkpoint 로 격하한다** — gate 가 사라진다. 그것이 SL Version 의 존재 이유다.
- **(c) EK 를 SL 안으로 편입한다** — digest 편집마다 fork/merge 가 필요하고, Assayer 가 무인으로 도는
  이상 사람이 merge conflict 를 상시로 봐야 한다.

### D4. SL → EK **단방향 포인터**를 남긴다

```
quvi_test_run        + ek_commit_id     ← 이 실행이 어느 EK 기준선 위였나
quvi_layer_version   + ek_commit_id     ← 이 SL commit 이 어느 EK 기준선 위에서 찍혔나
```

**반대 방향(EK → SL)은 만들지 않는다.** 근거는 §3.4.

### D5. 포인터로 *무엇을 할지* 는 지금 정하지 않는다

`revertMain` 이 EK 도 함께 되돌릴 것인가는 열어 둔다. **기록을 먼저 남기고 동작은 나중에 정한다** —
지금 안 남기면 소급 복원이 불가능하지만, 남겨 두면 결정을 미뤄도 실물 데이터가 쌓인다
(`CLAUDE.md` 의 *"실험적/접근 미결 기능은 revertable 하게 도입"*).

### D6. 갈래 2 에 타임라인을 주지 않는다

명시적 비-결정이다. *"prompt 도 되돌릴 수 있어야 하지 않나"* 는 자연스러운 요구지만, 그러려면 축 A 를
먼저 뒤집어야 한다 — 인스턴스 전역 자원에 anchor 를 주는 별개의 큰 결정이고 이 ADR 밖이다.

## 3. 근거 / Why

### 3.1 세 갈래의 차이는 임의가 아니라 **두 축의 결과**다

- **SL 핵심**: 사람이 편집 · 매 요청 작동 · gold SQL 로 검증 가능 → gate 가 성립하고 필요하다 → branch
- **prompt/tool/RF**: 인스턴스 전역이라 **격리 단위가 없다** → gate 하고 싶어도 얹을 자리가 없다 → overlay
- **EK**: 무인 편집자가 연속 저작 · blast radius 가 작음 → gate 는 과잉, 되감기는 필수 → checkpoint

축을 적으면 갈래가 **목록이 아니라 결과**가 된다. 이것이 D2 가 갈래 수가 아니라 축을 못 박는 이유다.

### 3.2 판정 축이 사후 발명이 아니라는 증거

최근 `AgentCustomContext`(규칙)가 SL 버전 축으로 들어왔는데, **이 축을 모르는 상태에서 내린 그 결정이
정확히 overlay 칸에 앉았다.** `sl_version.md` §6 이 *"규칙은 prompt/tool/RF 와 같은 fork·branch 기계를
쓰고 **그 결과 제약도 함께 물려받는다** — 항목 단위 되돌리기와 rebase forward apply 에서 같이 빠진다"*
고 적었다. 축을 나중에 만들어 끼운 것이 아니라, **이미 이 축으로 결정하고 있었는데 이름이 없었다.**

### 3.3 수렴이 실현 불가능한 이유는 의미론이 아니라 **편집자**다

흔한 서술은 *"SL 은 branch 가 있고 EK 는 없어서 안 맞는다"* 지만 그건 증상이다. 근본은 **EK 의 편집자가
사람이 아니라는 것**이다. branch 는 *"이 변경을 언제 어디에 반영할지 사람이 판단한다"* 를 전제하는데,
Assayer 는 무인으로 연속 저작하므로 그 판단 주체가 없다. 반대로 SL 은 편집자가 사람이라 판단이 가능하고,
gold SQL 이 그 판단에 근거를 준다.

그래서 두 모델을 합치는 시도는 어느 방향이든 **없는 판단 주체를 만들어내거나(a·c) 있는 판단을
버리게(b) 된다.**

### 3.4 왜 포인터가 단방향인가

**갱신 빈도가 비대칭이다.** EK 는 Assayer 무인 저작으로 훨씬 자주 움직인다. 자주 움직이는 쪽이 느린 쪽을
가리키면 포인터가 상시 갱신돼야 하지만, **느린 쪽이 빠른 쪽을 가리키면 커밋 시점에 한 번 찍고 끝난다.**
git submodule 이 이 모양이고, 같은 이유다.

부수 효과로 **EK 쪽 코드 변경이 0** 이다 — EK 는 SL 을 계속 모른 채로 산다. 이는 I5 가 세운 독립성을
훼손하지 않고 관측만 붙이는 형태다.

### 3.5 포인터의 정당화는 대칭이 아니라 **재현성 결손**에서 나온다

*"타임라인이 둘이니 연결해야 대칭이다"* 는 근거가 아니다. 근거는 §1.4 의 구체적 결손 — `TestRun` 이
자기 입력을 완전히 식별하지 못한다는 것 — 이고, 그래서 포인터가 **두 테이블에만** 붙는다. 대칭을
근거로 삼았으면 모든 SL 테이블에 EK 참조를 다는 형태가 됐을 것이다.

## 4. 함의 / Consequences

- **`sl_version.md`** — §5 에 **버전 모델 셋과 판정 축 둘**을 어휘로 정착시킨다(이 spec 이 세 갈래 중 둘을
  이미 담고 있으므로 여기가 자리다). *"Prompt/Tool/RF 는 되돌리기 대상이 아니다"* 는 개별 예외 서술에서
  **overlay 칸의 정의로 승격**된다 — 예외가 아니라 축의 귀결이다. `LayerVersion` 이 `ek_commit_id` 를
  드는 것도 여기 명시.
- **`knowledge_storage.md`** — **I29** 는 그대로 유효하되, checkpoint 가 **셋 중 하나의 모델**임을 명시하고
  `db_connection` 단위 → Universe 단위(ADR 0087 D5)와 함께 재서술한다. EK 가 SL 을 참조하지 않는다는
  비대칭을 §5 에 남긴다.
- **`knowledge.md`** — **I5** 의 이유 문단이 이 ADR 의 축 B 와 같은 논증이므로, *"EK 는 SL
  Version 대상이 아니다"* 를 **checkpoint 칸에 앉은 결과**로 다시 건다. 새 invariant 는 필요 없다.
- **`gold_digger.md` · `test_infrastructure.md`** — `TestRun` 의 재현 계약이 바뀐다: 한 실행의 입력은
  `(version_id, ek_commit_id)` 쌍이다. **"같은 version_id 면 같은 입력" 은 거짓이었고 앞으로도 거짓이다** —
  둘 다 같아야 한다. ADR 0087 이 예고한 유일성 키 재-anchor와 같은 테이블을 건드리므로
  changeset 을 함께 묶는 것이 낫다.
- **`semantic_layer.md`** — 세 모델 어휘를 참조로만 연결. 본문 중복 금지.
- **Liquibase** — 컬럼 추가 2건. 식별자 규약(`{접두}_{테이블}_{컬럼}`, 63자) 통과 확인:
  `fk_quvi_test_run_ek_commit_id`(29) · `fk_quvi_layer_version_ek_commit_id`(34) ·
  `idx_quvi_test_run_ek_commit_id`(30). 신규 FK 는 `onDelete` 없음 + `context="with-fk"`, 부모 정리는
  app 이 명시 구현. **둘 다 nullable** — 과거 행은 포인터가 없고 소급 복원이 불가능하다.

## 5. 의도된 비대칭 / 예외

- **갈래 2 는 main 이력이 없다.** 코드만 보면 *"prompt 는 왜 못 되돌리나"* 로 보인다. 축 A 의 귀결이지
  누락이 아니다(D6).
- **EK 는 branch 가 없다.** SL 이 branch 를 갖는 것과 나란히 놓으면 미완성으로 보인다. 축 B 의 귀결이다.
- **포인터가 한 방향뿐이다.** `LayerVersion`·`TestRun` 은 EK 를 알지만 EK 는 SL 을 모른다. 갱신 빈도
  비대칭이 근거이고(§3.4), EK 독립성(I5)을 지키는 형태이기도 하다.
- **포인터가 답하는 것은 *어느 커밋된 기준선* 이지 *정확한 EK 상태* 가 아니다.** EK 는 커밋 사이의 편집이
  존재하고 `knowledge_storage.md` 가 그것을 *"커밋되지 않은 중간 상태는 garbage"* 라 부른다. 따라서 **무인 저작
  중에 돈 테스트는 이 포인터로도 완전 재현되지 않는다.** 이는 알려진 잔여 노출이며, 더 좁히려면
  "미커밋 편집 있었음" 플래그가 다음 단계다 — 이 ADR 은 거기까지 가지 않는다.
- **`ek_commit_id` 가 nullable 이다.** SL 데이터는 전부 versionId 에 속한다는 규율과 어긋나 보이지만,
  이 컬럼은 SL 데이터가 아니라 **다른 타임라인에 대한 관측**이다. 과거 행에는 채울 값이 존재하지 않는다.

## Appendix

### Changelog
- **2026-08-14** — 신규 작성. 코드에 이미 존재하던 버전 모델 셋을
  확정하고(D1), 갈래가 늘어나는 것을 막는 판정 축 둘을 못 박고(D2), anchor 공유 + 타임라인 분리를
  우연에서 결정으로 승격하고(D3), 재현성 결손을 메우는 SL→EK 단방향 포인터를 신설(D4). 포인터의
  사용처(revert 연동)는 의도적으로 열어 둠(D5).
