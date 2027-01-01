# 0106. 자율 loop 은 quvi 에서 성립하지 않는다 — 판단 재료가 workspace 밖에 있다 — Decision Record

> Date: 2026-05-29
> 영향 도메인: quvibot (§1 "별도 자율 loop agent 없음" 의 이유 · I2·I5 판정 기준),
>   test_infrastructure (test 실행과 진단의 분리), semantic_layer_retrieval (auto-tune 승격 판정)

> **backfill 기록 (2026-08-23).** 이 결정의 실행은 [ADR 0011](0011-quvibot-orchestrator-hub-sl-manager-absorption.md)
> 로 기록됐으나, 거기 §3 이 적은 근거는 *"QuviBot 의 범용 multi-step 능력이 성숙해 별도 autonomous
> loop 의 명분이 사라진 자연 귀결"* 이다. 그 문장은 읽는 사람을 **내부 역량**의 문제로 이끈다 —
> "능력이 더 좋아졌으니 흡수했다" 로 읽히고, 그렇다면 능력이 더 좋아질수록 자율 loop 을 되살릴
> 명분이 커진다는 정반대 추론이 따라 나온다. 실제 동인은 역량이 아니라 **제품이 놓이는 자리의
> 성립 조건**이었고, 그 조건은 능력이 올라가도 바뀌지 않는다.
> **결정 자체는 바뀌지 않는다 — 근거만 정정·이전한다** (근거 이전 선례: ADR 0100).
> 출처는 결정자의 진술(2026-08-23)이고, 늦게 적었을 뿐 판단은 0011 시점에 있었다.

## 1. 맥락 / Context

**자율 loop (Ralph Loop)** — 같은 지시로 agent 를 반복 기동하고, iteration 사이에 대화 memory 는
비워지되 **workspace**(파일·산출물·중간 기록)가 상태를 이어받아 누적해가는 실행 형태. 사람은
시작할 때 한 번 개입하고, 그 뒤 loop 은 스스로 다음 할 일을 정한다.

이 형태가 성립하려면 전제가 하나 필요하다: **매 iteration 의 판단에 필요한 정보를 agent 가
workspace 에서 전부 되찾을 수 있어야 한다.** memory 가 비워져도 무방한 이유가 여기 있다 —
잃어버린 것은 workspace 에 남아 있고, 다음 iteration 이 다시 읽으면 된다.

코드베이스에서 이 전제는 대체로 참이다. 소스가 곧 ground truth 이고, 컴파일러와 테스트가
"진전이 있었는가" 를 사람 없이 판정해준다.

quvi 에도 그 형태의 agent 가 있었다 — sl_manager. SL 개선 loop 이었다: 편집 → test 실행 →
실패 분석 → 다시 편집. 2026-05-29 에 제거됐다(ADR 0011).

## 2. 결정 / Decision

**quvi 의 운영 축에 자율 loop 을 두지 않는다. 사람의 개입은 loop 에서 덜어낼 비용이 아니라
loop 이 돌기 위한 입력이다.**

- 운영자는 단일 agent 와 대화하며, 매 턴이 사람의 입력으로 시작한다.
- **HITL 은 안전 게이트가 아니라 정보 채널이다.** 사람이 끼는 이유는 위험한 op 를 승인받기
  위해서가 아니라, agent 가 가질 수 없는 사실을 그 자리에서 받기 위해서다. (위험 축은 별개
  근거로 존재한다 — `quvibot.md` I1·I2. 두 근거는 독립이며 서로를 대체하지 않는다.)
- 실행은 ADR 0011 이 이미 수행했다 — sl_manager 제거, test 실행 도구에서 자동진단 제거.
- **앞으로 올라오는 자율 loop 형태의 제안은 §3 을 먼저 반박해야 한다.** 반박 지점은 agent
  성능이 아니라 "그 loop 의 판단 재료가 workspace 안에 있는가" 하나다.

## 3. 근거 / Why

**(1) 전제가 깨지는 자리는 agent 의 능력이 아니라 정보의 소재다.**

quvi 가 고객사에 구축되고 나면, 판단에 필요한 것의 상당 부분이 **그 조직의 암묵지**다 — 이
용어가 사내에서 실제로 뜻하는 것, 스키마엔 살아 있지만 아무도 안 쓰는 컬럼, 문서화된 적 없는
집계 관행과 예외 처리, "그 수치는 저 부서 기준으로 봐야 한다" 류의 합의. 이것들은 DDL 에도,
데이터에도, 등록된 context 에도 없다. 사람 머릿속에 있고 **물어야 나온다.**

workspace 누적으로는 채워지지 않는다. 누적되는 것은 agent 자신이 만들어낸 산출물이지 조직이
가진 새 사실이 아니다. 즉 loop 을 오래 돌린다고 없던 재료가 생기지 않는다 — 없는 재료 위에서
내린 판단이 그럴듯한 형태로 쌓일 뿐이다.

**(2) 판정자가 없다.** 코드 loop 에서는 컴파일과 테스트가 진전을 판정한다. SL 개선 loop 의
판정 질문은 *"이 답이 이 조직의 업무 기준으로 맞는가"* 인데, 그 기준 자체가 (1) 의 암묵지다.
gold 가 있는 범위에서는 test pass rate 가 판정자 노릇을 하지만, **그 gold 를 만드는 것도
사람**이다. 판정자를 만들려면 사람이 필요하다는 구조는 loop 밖으로 나가지 않는다.

**(3) 판정자 없는 loop 은 멈추지 않는 게 아니라 진전 없이 돈다.** 2026-06-25 의 실증(case-17):
LLM 이 이미 등록된 것과 동일한 description 을 반복 제출하며 무한 루프를 돌았다. 자기 제출과
저장본이 같다는 것을 확인할 방법이 없었기 때문이다. 그 사건은 도구 응답 계약을 고쳐 닫았지만
(`quvibot.md` §4 no-op 거부·현재값 echo), 드러난 성질은 계약 이전의 것이다 — **외부 판정 없이는
"진전 없음" 을 loop 스스로 알 수 없다.**

**(4) 그래서 HITL 을 비용으로 놓으면 최적화 방향이 뒤집힌다.** 사람 개입을 승인 절차로 오해하면
자동 승인·일괄 승인·"확인 없이 진행" 같은 방향이 개선처럼 보인다. 그것들은 전부 (1) 의 정보
유입을 끊는 변경이고, 남는 것은 근거 없이 확신하는 loop 이다. 개입을 입력으로 놓으면 개선
방향이 반대가 된다 — **사람이 아는 것을 더 싸게 넣는 표면**(대화·slash·검토 큐)에 투자한다.

## 4. 함의 / Consequences

- **`quvibot.md`** — §1 의 "별도 자율 loop agent 없음" 이 본 결정의 현재형 표현이다. I5 의
  4 기준(reversibility / blast radius / audit sensitivity / payload size)은 *무엇을 도구로
  노출할까* 를 가르고, 본 결정은 그와 직교하는 축을 가른다 — *누가 다음 스텝을 시작하는가*.
- **`test_infrastructure.md`** — test 도구가 실행과 실패 보고만 하고 진단을 하지 않는 것은
  도구 책임 분리이자 본 결정의 귀결이다. 진단은 (1) 의 재료를 요구하므로 사람 축에 남는다.
- **`semantic_layer_retrieval.md` / `quvibot.md` Open question** — retrieval auto-tune 을 도구로
  승격할지의 판정에 기준을 준다. tune → 측정 → 유지/revert 의 loop 은 **gold 가 판정자 노릇을
  하는 범위 안에서만** 성립한다. 그 범위 밖으로 loop 을 넓히는 형태면 본 §3 을 먼저 반박해야
  한다.
- **코드** — 본 결정으로 달라지는 코드는 없다. 실행은 0011 이 이미 했고, 거기서 남긴 orphan
  어휘(historical row 호환)도 그대로다.

## 5. 의도된 비대칭 / 예외

- **agent 가 한 턴 안에서 도구를 여러 번 부르는 것은 자율 loop 이 아니다.** 판별자는 반복
  횟수가 아니라 **다음 iteration 이 사람 입력 없이 시작되는가** 다. 한 운영자 턴 안의 도구
  반복은 턴 경계마다 사람이 있고, 상한(반복 상한 노브)은 그 경계까지 가는 안전장치다.
- **트리거 뒤에서 도는 무인 처리(EK 검출·큐·트리거 — ADR 0095, gold digging)는 본 결정과
  충돌하지 않는다.** 사람이 시작을 소유하고 산출물이 사람의 검토 큐로 나온다. 판별자는
  "무인으로 도는가" 가 아니라 **"진전 판정을 누가 하는가"** 다.
- **자율 loop 이 유효한 자리는 여전히 있다 — 재료와 판정자가 workspace 안에 있는 곳.** 본
  결정은 loop 이라는 형태를 부정하지 않고, quvi 의 운영 도메인이 그 조건을 만족하지 않는다고
  말한다. 조건이 성립하는 하위 문제를 발견하면 그 자리에서는 성립한다.

## Appendix

### Changelog
- **2026-08-23** — backfill 작성. 결정 시점 2026-05-29(ADR 0011 과 동일 시점, 같은 판단의
  근거 면). ADR 0011 §3 의 "능력 성숙 → 자연 흡수" 서술이 내부 역량 서사로 오독되는 것을
  본 ADR 이 정정한다. 0011 의 결정·함의는 유효하므로 supersede 아님.
- **2026-11-26** — §2 머리 문장과 §3(4) 가 그은 개선 방향("개입을 줄이는 것이 아니다")은
  [ADR 7tnv2r](7tnv2r-what-a-person-puts-in-is-knowledge-not-labour.md) 가 정정한다 — 사람이 넣는 것은
  지식과 판단이지 수고가 아니다. 결정(자율 loop 없음)과 §3(1)–(3) 은 유효하므로 supersede 아님.

### Cross-reference
- [`0011-quvibot-orchestrator-hub-sl-manager-absorption.md`](0011-quvibot-orchestrator-hub-sl-manager-absorption.md)
  — 본 결정의 실행(sl_manager 제거, test 도구 자동진단 제거). §3 근거는 본 ADR 이 정정한다.
- [`0100-federation-engine-gate-reassessed-after-blobstore-precedent.md`](0100-federation-engine-gate-reassessed-after-blobstore-precedent.md)
  — 결정 유지·근거 이전의 선례.
- [`0095-ek-unattended-is-alchemist-behind-a-trigger.md`](0095-ek-unattended-is-alchemist-behind-a-trigger.md)
  — 무인 경로가 본 결정과 공존하는 방식(§5).
- `../spec/quvibot.md` §1, I1, I2, I5 — 현재형 invariant.
