# t2kb6m. 받은 표 위의 계산은 데이터 표면이 아니라 chat Orchestrator 의 도구다 — `BreakdownMeasure` 부터 — Decision Record

⚠️ **Partially superseded by ADR [01qlmk](01qlmk-the-data-surface-fills-the-numbers-of-the-callers-answer.md)** (2026-10-30) — 결정 1 의 "데이터 표면에 새 계산 도구를 더하지 않는다": 답 문장의 숫자를 채우는 `MakeDataResponse` 는 표면에 선다. 분석 도구(`BreakdownMeasure` 류)는 그대로 Orchestrator 의 것이다.

⚠️ **Partially superseded by ADR [q4zt8n](q4zt8n-computation-on-a-stored-result-is-a-table-function-in-assembly-sql.md)** (2026-10-31) — decisions 1–3 and 5–6: the table tools went. The factors and probability of a 0/1 outcome and the breakdown of a change are `PREDICT_OUTCOME`·`BREAKDOWN_MEASURE` in the data agent's assembly SQL; the surface's `PredictOutcome` went too. Decisions 4 (no `Analysis` in tool names) and 7 (branch by what comes back) stand.

> Date: 2026-10-23
> 영향 도메인: nl2sql_runtime (I18) · mcp_server_forward (§8 tools/list) · agent_custom_context (I5e 의 제품 skill 「데이터 분석·예측」)
> 관계: [n7pq4w](n7pq4w-python-analysis-runs-as-a-tool-in-the-agent-sandbox.md) 의 미결 "고정 도구 확장" 을 받는다. [m8qx2c](m8qx2c-mcp-identity-is-the-persons-token-and-the-orchestrator-is-a-client.md) 가 세운 "Orchestrator 는 데이터 표면의 client" 는 그대로다. #1699 의 `RunAnalysis` 가 간 자리(SQL agent·Analysis Context 결합)를 다시 가지 않는다.

## 0. 요약 / TL;DR

답의 표 하나(`workflowId`·`index`)를 받아 계산하는 도구는 **chat Orchestrator 의 내장 도구**다 — 데이터 표면(MCP `quvi-data`)의 도구가 아니다. 표면은 데이터를 내고(행·page·내려받기), 계산은 소비자의 몫이다. 밖의 orchestrator 는 자기 Python 이 있고, 자기 Python 이 없는 소비자는 chat 의 Orchestrator 하나다. 이에 따라 `PredictOutcome` 을 내장 도구로 옮기고(표면의 것은 호환용으로 남긴다), 변동의 기여도 분해 `BreakdownMeasure(view: change)` 를 내장 도구로 더한다. 어느 갈래인지는 사용자의 말이 아니라 **돌아올 것**으로 가른다 — 새 행(조회)·받은 표 위의 새 수(계산)·같은 수의 다른 모양(표현).

## 1. 맥락 / Context

- n7pq4w 는 `RunPython` 을 두면서 "샌드박스 없는 배포는 고정 도구" 라 했고, 고정 도구를 더 둘지(#1699 의 변동 분석)를 미결로 남겼다. 고객 실측(hyd7ea)에서 분석 수요의 대부분은 "왜 바뀌었나·어디서 빠졌나" 였다.
- 고정 도구를 어디에 둘지가 먼저였다. `PredictOutcome` 은 데이터 표면에 있다(#2189) — 밖의 orchestrator 도 부른다. 그러나 밖의 orchestrator(Claude Code 류)는 Python 을 가지고 있어 행만 받으면 스스로 계산하고, 표면이 강제하는 보호 장치는 그 client 가 지키지 않아도 된다. 표면의 계산 도구는 쓰는 이가 거의 없는 능력에 표면을 넓힌다.
- 도구를 어떻게 자를지도 문제였다. 교과서 방법(상관·회귀·시계열·분포·군집)마다 도구를 두면 Orchestrator 의 데이터 도구 목록(`AskData`·`GetResultPage`·`ListTables`·`RunPython`)이 드문 일의 도구로 반이 찬다. 반대로 "무슨 분석이든" 하나의 도구는 30 인자의 가방이 되어 모델이 잘못 부른다.
- 이름도 문제였다. #1699 는 `RunAnalysis` 였고 `Analysis Context`(Analytic Layer 의 분석 주제, `ListAnalysisContexts` 등 도구 다섯) 와 한 낱말을 나눈다 — 모델과 운영자가 "분석 주제를 실행한다" 로 읽는다.
- 사용자의 말로는 갈래가 안 갈린다. "분석해 줘" 는 Analysis Context 의 drill(조회)일 수도, 회귀(계산)일 수도, 차트(표현)일 수도 있다.

## 2. 결정 / Decision

1. **표면은 데이터를 내고, 계산은 소비자의 몫이다.** 데이터 표면에 새 계산 도구를 더하지 않는다. 표면의 `PredictOutcome` 은 호환용으로 남기고 client 가 옮길 시간을 둔 뒤 걷는다. chat 의 Orchestrator 는 표면의 `PredictOutcome` 을 받지 않는다(`hiddenFromOrchestrator`) — 같은 이름의 내장 도구가 선다.
2. **계산 도구는 Orchestrator 의 내장 도구다 — 둘 + `RunPython`.** `PredictOutcome`(0·1 결과의 요인과 확률 — 모형을 세우고 홀드아웃으로 재는 것)과 `BreakdownMeasure`(받은 표의 수를 다시 배열하는 것 — 모형 없음). 가르는 물음은 "믿으려면 홀드아웃이 필요한가" 다. 그 밖(검정·군집·생존·시계열 모형)은 `RunPython` 이고 샌드박스 없는 배포에는 없다.
3. **`BreakdownMeasure` 는 질문으로 자른 도구이고 방법은 안에 숨는다.** 입력은 늘 같다 — 표 좌표·값 열·시점 열·축 열. `view` enum 으로 분해를 고르되 `change`(두 시점 사이 변동의 기여도) 하나로 시작한다. 추세·집중도는 수요가 보이면 enum 값으로 더한다 — 도구를 더하는 것보다 싸고 되돌리기 쉽다.
4. **이름에 `Analysis` 를 쓰지 않는다.** 그 낱말은 Analytic Layer 의 것이다. 두 도구는 "동사 + 동사가 작용하는 열" 로 짝을 맞춘다 — `PredictOutcome`(`outcome` 열), `BreakdownMeasure`(`measure` 열). `Result` 는 답의 표(`GetResultPage`·`SaveResultToFile`)를 뜻하므로 두 도구의 명사를 `Result` 나 `Outcome` 으로 통일하지 않는다 — 한쪽이 거짓이 된다.
5. **문턱은 표면과 같다.** `StoredTableGate` 하나 — 호출자 자신의 답의 성공한 데이터 표만, 값이 그대로 나가는 열이 가려졌으면 거절. Orchestrator 자리는 역할을 모르므로 가림은 **일반 사용자 기준**이다(`display_masking.md` I2a "역할을 모르면 일반 사용자로 본다").
6. **`usableFor` 에 표 도구를 더하지 않는다.** 두 도구는 성공한 데이터 표를 전부 받으므로 항목마다 같은 이름이 서게 되고, 그것은 `error` 없음과 같은 말이다. 모양이 맞는지(값·시점·축 열)는 항목의 `columns` 만 말할 수 있고, 틀린 번호·열은 서버가 이유와 함께 거절한다. 표면의 `usableFor` 는 표면의 계약으로 그대로 둔다. 항목마다 받는 조건이 다른 도구가 생기면 그 도구에 한해 되살린다(표면의 옛 `MakeReport` 가 그런 경우였다 — 다시 돌릴 수 있는 SQL 만 받았다).
7. **갈래는 돌아올 것으로 가른다 — skill 이 말한다.** 제품 skill 「데이터 분석·예측」의 첫 표가 조회(새 행 — Analysis Context 의 drill 포함, `AskData`)·계산(받은 표 위의 새 수 — 이 도구들)·표현(같은 수의 다른 모양 — 「보고서·차트 만들기」·파일)을 가르고, 그 뒤에 계산 안의 길을 가른다. skill 의 `when` 은 계산 조건으로 좁히고 두 제외(Analysis Context 는 데이터 agent 의 것, 차트는 다른 skill)를 적는다. 두 번째 skill 은 두지 않는다 — `when` 이 겹치는 skill 둘은 읽기 전에 고르게 한다.

### 버린 접근

- **데이터 표면에 `BreakdownMeasure` 를 두기.** 위 1. #1699 의 자리(SQL agent 안, Analysis Context 결합)도 같은 이유와 이름 충돌로 가지 않는다.
- **방법마다 도구(`ExplainChange`·`ForecastTrend`·`RankConcentration` …).** 입력이 같은 셋을 도구 셋으로 쪼개면 목록만 길어진다.
- **분석 하나의 도구(`RunAnalysis(method, …)`).** 인자 가방과 이름 충돌.
- **명사 통일(`PredictResult`/`BreakdownResult`, `PredictOutcome`/`BreakdownOutcome`).** `Result` 는 입력(답의 표), `Outcome` 은 대상 열 — 한 낱말에 두 뜻.
- **skill 이 로드될 때만 도구를 보이기.** 그런 장치가 없다(spec 에도 없다). 도구를 둘로 줄이는 것이 답이다.
- **Orchestrator 가 `usableFor` 에 자기 표 도구를 더하기.** 처음 그렇게 만들었다가 걷었다 — 성공한 항목마다 같은 이름이 서서 모델이 읽어도 얻는 것이 없었다. 위 6.
- **운영자 역할을 Orchestrator 가 알아내기.** 요청 스레드의 SecurityContext 는 turn 과 도구 스레드에 없다. I2a 의 기본값(일반 사용자)으로 간다 — 운영자가 더 거절받는 쪽이 새는 쪽보다 낫다.

## 3. 근거 / Why

표면은 **누가 소비하든 같은 데이터**를 내는 자리고, 계산은 소비자마다 다르다. 계산 도구를 표면에 두면 쓰지 않는 client 에게 표면을 넓히고, Orchestrator 에 두면 그것을 쓸 유일한 client 에게만 보인다. 도구를 질문으로 자르고 입력을 하나로 묶으면 모델이 고를 것이 "어느 표·어느 열" 뿐이라 잘못 부를 자리가 줄고, `view` 는 enum 이라 분해가 늘어도 도구 수가 늘지 않는다. 갈래를 말이 아니라 돌아올 것으로 가르면 "분석" 이라는 낱말이 세 곳에 걸쳐 있어도 길이 하나로 정해진다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md` I18** — 내장 도구에 표 도구 둘, 표면 `PredictOutcome` 을 받지 않음, 항목 선택은 `error`·`columns` 로, 일반 사용자 기준 가림.
- **`mcp_server_forward.md` §8** — 표면 `PredictOutcome` 은 호환용, 새 계산 도구는 표면에 더하지 않음.
- **seed** — ORCHESTRATOR node 의 기본 도구에 `PredictOutcome`·`BreakdownMeasure`(제품 소유 행), skill 「데이터 분석·예측」의 `when`·본문.
- **code** — `StoredTableGate`(표면과 Orchestrator 가 같이 쓴다), `service/breakdown`(DuckDB 위의 `ChangeBreakdown`), 내장 handler 둘.
- **밖의 MCP client** — 당분간 그대로 `PredictOutcome` 을 부를 수 있다. 걷는 시점은 다음 release 에서 정한다.

## 5. 의도된 비대칭 / 예외

- ⚠️ **같은 이름의 도구가 둘이다.** 표면의 `PredictOutcome`(영문 설명, 밖의 client 용)과 Orchestrator 의 `PredictOutcome`(seed 의 한국어 설명). 계산 서비스는 하나(`OutcomePredictionService`)라 답은 같다. 표면의 것을 걷으면 사라지는 비대칭이다.
- **Orchestrator 의 가림은 운영자에게 더 엄하다.** 운영자가 chat 에서 `Hide from users` 열을 값 열로 주면 거절된다 — 표면(토큰으로 역할을 아는 자리)에서는 통과한다.
- **`BreakdownMeasure` 는 구성을 말하고 원인을 말하지 않는다.** 어느 값이 변동의 몇 % 인지까지다. skill 이 그렇게 답하라고 말한다.

## Appendix

### 미결

- 표면 `PredictOutcome` 을 걷는 release.
- `BreakdownMeasure` 의 다음 `view`(추세·집중도) — 수요가 보일 때.
- 상관을 어디에 둘지 — 집계 표에서 가장 오해를 낳는 계산이라 고정 도구에 넣지 않고 `RunPython` 과 skill 의 주의로 둔다. 바뀌면 여기.

### Changelog
- **2026-10-23** — 신규 작성.
- **2026-10-23** — 결정 6 을 뒤집었다: `usableFor` 에 표 도구를 더하지 않는다(성공한 항목마다 같은 이름이라 정보가 없다).
