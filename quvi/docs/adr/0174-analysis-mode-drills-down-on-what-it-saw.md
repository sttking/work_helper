# 0174. 분석 mode 는 본 결과를 보고 파고든다 — 한 단은 SQL 하나, 원인 없음도 정상 종료 — Decision Record

⚠️ **Superseded by ADR [km4vs2](km4vs2-there-is-no-analysis-mode.md)** (2026-10-27) — 전체: 분석 mode 는 없다. 앞 결과에 기대는 다음 조회는 값 의존이든 모양 의존이든 기준이 정해지면 SQL 하나이고, 그 기준(기준 기간·재는 값·축과 그 순서·"변동의 대부분"·깊이)은 Semantic Layer 의 정의다. 조회/분석 가르기와 drill 절차(결정 1–4·6·7)도, 그 규칙이던 NR-I19·NR-C23–NR-C26 도 은퇴했다. 앞서 결정 5 와 결정 7 의 "등록 axis" 는 ADR [p76ee9](p76ee9-semantic-context-replaces-the-analytic-layer.md) 가 대체했다. 효력이 남은 결정은 없다 — seed 의 analyze prompt 는 지워진 채다.

> Date: 2026-09-28
> 영향 도메인: analytic_layer · context
> 관계: [0169](0169-analytic-layer-exists-for-its-semantic-layer-binding.md) 의 자격 판정(참조 없이 서는 분석 지시는 Analytic Layer 밖)을 전제로, 그 지시 중 drill 절차의 거처를 정한다.

## 0. 요약 / TL;DR

분석 mode 는 axis 를 우선순위대로 하나씩 도는 것을 그만두고 **drill-down** 한다. 한 단은 지금까지 좁힌 절단면 위에서 남은 axis 전부를 **SQL 하나**로 쪼개 보고, 변동을 가장 많이 설명하는 값 하나로 절단면을 좁혀 다음 단으로 간다. 어느 값도 변동을 몰아 설명하지 못하면 멈추고, **"특정 원인 없음" 은 정상 종료** 다. 절차는 제품이 심지 않는다 — 예시로 두고 쓰는 배포가 universe memory 로 옮긴다. seed 의 analyze prompt 는 지운다. 새 tool 은 두지 않는다. 등록 axis 밖의 축은 drill 중에 열지 않는다.

## 1. 맥락 / Context

분석 mode 의 의도는 "매출 하락 → 지역별로 보니 A 에 몰림 → A 안에서 제품별로 보니 B" 다. 다음 절단면을 앞 결과를 보고 고른다.

구현은 그렇지 않았다. analyze prompt 는 로드한 axis 를 하나씩 `GROUP BY [anchor, axis]` 로 돌고 종합했다. 다음 SQL 이 앞 결과에 의존하지 않으므로:

- 여러 번 실행할 이유가 없었다. 한 번의 집계와 같은 정보를 axis 수만큼의 실행 비용으로 샀다.
- 몰린 값으로 좁히는 단계가 없어 2단 이상의 locus(`region=A ∧ product=B`)에 닿지 못했다.
- 멈출 조건이 없었다. 원인이 없는 변동에도 무언가를 원인으로 지목할 압력이 걸렸다.

이 순회는 seed 의 analyze prompt(`sql_agent` / `analyze.system`)에 적혀 있었다. 그 prompt 는 기본 배선이 고르지 않아 운영자가 node 에 직접 걸어야 켜지는, 쓰는 배포만 쓰는 표준값이었다. 그리고 실제로 여러 단을 돌려면 `agent_deep_think` 가 켜져 있어야 했다 — 꺼져 있으면 SQL agent loop 는 첫 성공 ExecuteSql 에서 끝나고, prompt 의 "성공해도 종료되지 않는다" 는 그것을 넘지 못한다. 이 의존은 어디에도 적혀 있지 않았다.

## 2. 결정 / Decision

1. **분석 mode 의 절차는 drill-down 이다.** 한 단 = 누적 절단면(앞 단들이 고른 값의 AND) 위에서, 남은 axis 각각으로 쪼갠 집계. 각 값이 질문이 가리키는 변동에 기여한 몫을 본다.
2. **한 단은 SQL 하나다.** 남은 axis 들의 집계를 GROUPING SETS 또는 `UNION ALL` 로 한 SQL 에 담는다. 어느 쪽을 쓸지는 대상 dialect 가 받는 쪽이다.
3. **다음 절단면은 변동 기여가 가장 큰 값 하나다.** 그 값을 절단면에 더하고 그 axis 는 남은 목록에서 뺀다. 기여 몫은 그 단의 SQL 이 스스로 계산해 낸다. 계산해 주는 tool 은 두지 않는다. axis 우선순위는 기여가 비슷할 때 먼저 파고드는 쪽을 정한다.
4. **멈춤.** 어느 값도 변동의 대부분을 설명하지 못하거나, 남은 axis 가 없거나, 절단면이 좁아져 값이 판단할 만큼 남지 않으면 멈춘다. 첫 단에서 멈추면 답은 "특정 원인 없음" 이고 이것은 정상 종료다. 멈춘 자리까지 좁힌 절단면이 답이 가리키는 locus 다.
5. **분석 mode 지시는 제품이 심지 않는다.** 절차는 참조에 매달리지 않으니 Analytic Layer 에 두지 않고(0169), 쓰는 업무 domain 만 쓰니 표준 prompt 에도 두지 않는다(`context.md` I3). `docs/context_examples/analysis.md` 에 예시로 두고, 쓰는 배포가 universe memory 로 옮긴다. seed 의 `sql_agent` / `analyze.system` prompt 는 지운다.
6. **분석 mode 는 `agent_deep_think` 를 전제한다.** 꺼져 있으면 한 단에서 끝난다. 활성화 조건으로 spec 에 적는다.
7. **등록 axis 밖의 축은 drill 중에 열지 않는다.** 분석 주제를 찾았으면 그 axis 로만 파고든다. 등록 axis 로 원인이 잡히지 않으면 본 축을 밝히고 "특정 원인 없음" 으로 끝낸다. 분석 주제가 없을 때 agent 가 element·expression 으로 axis 를 직접 설계하는 경로는 그대로다.

버린 접근:
- **기여도 표를 계산하는 tool.** agent tool 은 존재만으로 매 대화에 과금되고, 그 계산은 그 단의 SQL 이 할 수 있는 집계다.
- **axis 마다 SQL 을 따로 돌리는 drill.** 첫 단부터 axis 수만큼 실행하고 drill 이 그 위에 더해져, 순회보다 실행이 오히려 는다.
- **drill 중 agent 가 축을 설계하는 경로.** 원인이 없을 때 축을 계속 만들어 설명을 찾아내는 쪽으로 기운다. 빠진 축은 catalog 의 결함이고 운영자가 axis 를 더해 고친다.

## 3. 근거 / Why

drill-down 은 앞 결과가 다음 SQL 을 바꿀 때에만 여러 번 실행할 값어치가 있다. 순회는 그 값어치 없이 실행 비용만 졌다. drill 로 바꾸면 실행 횟수는 axis 수가 아니라 파고든 깊이를 따른다. 한 단이 SQL 하나라서 1 + 깊이이고, 원인이 흩어져 있으면 첫 단에서 끝난다. axis 가 셋 이상인 분석 주제에서는 대개 순회보다 적다.

"특정 원인 없음" 을 정상 종료로 두는 것은 멈춤 조건과 한 몸이다. 멈춰도 되는 출구가 없으면 멈춤 조건은 무력하고, agent 는 가장 큰 값을 원인으로 지어낸다. 등록 axis 밖을 닫는 것도 같은 방향이다. 출구를 열어 두고 우회로도 열어 두면 출구로 나가지 않는다.

지시를 seed 에서 빼는 것은 분석 mode 자체가 opt-in 이기 때문이다. 켜려면 운영자가 prompt 를 node 에 걸고 deep_think 를 켜야 했다. 어차피 손으로 켜는 능력이라면, 켜는 자리가 prompt 선택이 아니라 memory 붙여넣기여도 운영자의 수고는 같다. 대신 표준값에는 쓰지 않는 배포가 받을 것이 남지 않는다. 기본 SQL agent prompt 의 "단 하나의 SQL" 은 memory 가 `{custom_context}` 자리에서 뒤에 덮으므로 부딪히지 않는다 — federation 예시가 이미 같은 모양으로 여러 번의 ExecuteSql 을 지시한다.

## 4. 함의 / Consequences

- **`analytic_layer.md`** — 본질 절의 용도가 "axis 순회형" 에서 drill-down 으로 바뀐다. 자격 판정 절과 agent runtime 절이 분석 mode 지시의 거처를 universe memory(예시에서 옮긴 것)로 적는다. axis 우선순위의 뜻이 "먼저 보는 축" 에서 "기여가 비슷할 때 먼저 파고드는 축" 으로 바뀐다. 분석 흐름이 단·절단면·멈춤·원인 없음·catalog 밖 축으로 다시 쓰인다. 활성화 경계가 지시·tool 광고·`agent_deep_think` 세 조건이 된다.
- **`context.md`** — 바뀌지 않는다. 예시 목록에 `analysis.md` 가 더해지는 것은 I4 의 적용이다.

## Appendix

### Changelog
- **2026-09-28** — 신규 작성.
