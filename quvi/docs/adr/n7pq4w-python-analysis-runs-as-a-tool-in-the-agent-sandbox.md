# n7pq4w. 분석은 agent 샌드박스에 얹은 도구(`RunPython`)로 돈다 — 샌드박스 없는 배포는 고정 도구로 — Decision Record

⚠️ **Superseded by ADR [x8k3vn](x8k3vn-the-agent-sandbox-is-removed-sql-and-system-functions-do-the-analysis.md)** (2026-11-01) — the sandbox and `RunPython`/`Bash` are removed.

⚠️ **Partially superseded by ADR [r5wq2k](r5wq2k-the-orchestrators-workspace-lives-in-the-agent-sandbox-and-bash-runs-in-it.md)** (2026-10-27) — §2 결정 1·3 과 버린 접근 "세션별 컨테이너", §5 의 "격리 경계는 컨테이너": 샌드박스가 있는 배포에서 작업 공간은 quvi 와 sidecar 가 함께 마운트한 볼륨이고, Orchestrator 는 그 안에서 `Bash` 로 명령을 돌린다(`RunPython` 은 없어졌다). 파일은 오가지 않는다. 격리는 컨테이너 하나 안의 계정별 uid 다. 샌드박스가 없는 배포는 고정 도구라는 결정 4 와 그 밖의 결정은 그대로다.

> Date: 2026-10-23
> 영향 도메인: nl2sql_runtime (I18) · deployment (D5) · agent_custom_context (I5e)
> 관계: [8ip7y9](8ip7y9-orchestrator-calls-agents-in-turn-and-keeps-results-in-one-turn.md) 와 [q4w7rn](q4w7rn-orchestrator-is-a-work-agent-with-a-session-workspace.md) 이 미룬 "분석·후처리를 Python sandbox 로 옮길지와 그 배포 형태" 를 받는다. 이슈 #2185·#2235 의 정할 것에 답한다. 보고서 렌더 sidecar 는 [wq3rnd](wq3rnd-report-agent-sees-its-page-run-instead-of-being-fenced.md) 가 세웠다.

## 0. 요약 / TL;DR

Orchestrator 에 내장 도구 `RunPython(code, files, timeoutSec)` 을 더한다. 코드와 작업 공간 파일을 agent 샌드박스 sidecar 로 보내 호출마다 새 폴더에서 python3 으로 돌리고, stdout·stderr 와 코드가 쓴 파일을 `outputs/` 로 받는다. 라이브러리는 sidecar 이미지에 굳히고(numpy·pandas·scipy·scikit-learn·statsmodels·matplotlib·openpyxl + helper `quvi_analysis`) 네트워크는 없다. **샌드박스가 없는 배포에서는 도구가 목록에 서지 않고** 분석은 고정 도구(`PredictOutcome`)와 SQL 집계로 한다. 어느 길로 가는지와 보호 장치는 제품 skill 「데이터 분석·예측」이 말한다.

## 1. 맥락 / Context

- Orchestrator 는 여러 조회 결과를 들고 있으니 그 위의 후처리·분석 요구가 따라온다. 지금 있는 것은 Java 로 짠 로지스틱 하나(`PredictOutcome`, #2189)뿐이고, 그 밖의 분석(다중회귀·시계열 예측·검정·군집, 결과를 보고 다시 돌리는 분석)은 길이 없었다. 모델은 표본 행을 보고 머릿속으로 셈하거나 못 한다고 답한다.
- #2185 는 "방법이 열려 있어 규칙 기반 도구 하나로 닫을 수 없다, Python sandbox 가 필요하다" 고 했고, #2235 는 에어갭·WAR 배포 형태, 격리 수준, 데이터 반출 매체, trace, 보호 장치를 정할 것으로 남겼다. #1699 는 "SqlAgent 처럼 Python 분석 스크립트를 짜는 PythonAgent node" 방향을 기다리며 닫혔다.
- 한편 고정 도구로도 되는 분석이 있고(Palantir AIP 식 — 사람이 게시한 함수를 agent 가 부른다), 샌드박스를 못 띄우는 온프레미스가 있다. 두 형태가 공존해야 한다.
- 재료는 이미 있었다. `agent-sandbox` sidecar(compose profile, 내부망, egress 없음), `SaveResultToFile`(가린 값 그대로 csv 로), 작업 공간과 내려받기 칩, 도구 호출을 통째로 남기는 node 기록(#2326).

## 2. 결정 / Decision

1. **`RunPython` 은 Orchestrator 의 내장 도구다 — 별도 node·agent 가 아니다.** 코드를 쓰는 주체는 Orchestrator 이고, 도구는 작업 공간과 sidecar 사이를 잇는다. #1699 가 기다린 "PythonAgent node" 는 두지 않는다 — node 를 더하면 어느 turn 이 거기 가는지 가르는 분류가 다시 생긴다(8ip7y9 가 버린 접근).
2. **샌드박스는 `agent-sandbox` sidecar 하나다.** 보고서 렌더와 같은 컨테이너·같은 profile·같은 주소(`quvi.agent-sandbox.url`)다. 이미지에 python3 과 라이브러리를 apt 로 굳히고 pip 을 지운다 — 에어갭에서 같은 판이 돌고, 의존성은 이미지가 정한다. 더할 라이브러리는 Dockerfile 한 줄이다.
3. **호출마다 새 폴더, 상태는 작업 공간이 진다.** 세션별 컨테이너를 할당·회수하는 주체를 만들지 않는다. 입력 파일은 작업 공간에서 sidecar 로, 코드가 쓴 파일은 sidecar 에서 `outputs/` 로 — **행이 모델을 거치지 않는다.** 값은 데이터 표면이 가린 그대로다(`SaveResultToFile` 의 csv). 원본을 읽는 다른 길을 두지 않는다.
4. **없으면 목록에 서지 않는다.** sidecar 주소가 비었거나 작업 공간이 없으면(WAR 포함) `RunPython` 은 모델의 도구 목록에서 빠진다 — 부를 수 없는 도구를 보이면 모델이 부른다. 그 배포의 분석은 고정 도구와 SQL 집계다.
5. **한도.** 호출당 기본 120초·최대 600초(sidecar 가 죽인다), stdout·stderr 각 64KB, 입력 200MB, 출력 파일 10개·각 20MB·합 100MB. 메모리·CPU 는 컨테이너 한도(기본 2G·1 CPU)다.
6. **실패는 결과다.** 종료 코드·stderr·시간 초과는 성공 응답 안의 값으로 돌아간다 — 모델이 고칠 수 있는 것이다. sidecar 에 닿지 못한 것만 오류(`SANDBOX_UNAVAILABLE`)이고, 같은 코드로 다시 부르지 말라고 말한다.
7. **보호 장치는 helper 와 skill 로.** hyd7ea 가 code 로 못 박았던 것(시간 분할 홀드아웃·요인당 사건 수 하한·완전 분리 거절·"탐색용, 인과 아님")을 `quvi_analysis` 의 함수로 두고, 제품 skill 「데이터 분석·예측」이 쓰라고 말한다. 모델이 방법을 고르는 자유는 열되, 빠뜨리기 쉬운 확인을 한 줄로 부를 수 있게 한다. 강제는 아니다 — 강제하면 sandbox 를 둔 이유(열린 방법)가 사라진다.
8. **기록.** 도구 호출은 node 기록에 코드·stdout·stderr·파일 이름으로 남는다 — 같은 코드와 같은 파일이면 다시 돌려 볼 수 있다. 결과 파일 자체는 작업 공간 수명이다.

### 버린 접근

- **PythonAgent node.** 위 1.
- **세션별 컨테이너.** 할당·회수·만료·파일 저장소가 전부 새 주체다. 호출마다 폴더로도 "이어 쓰기" 는 작업 공간 파일로 된다.
- **JVM 안 DuckDB 를 sandbox 가 읽기.** JVM 밖 process 가 못 읽고, Parquet·Arrow 반출 매체를 새로 둬야 한다. csv 로 충분하고 이미 있다.
- **Orchestrator 가 행을 인자로 넘기기.** 행이 모델을 거친다 — 창을 채우고 가림 경로가 둘이 된다.
- **보호 장치를 sidecar 가 강제하기.** 어떤 분석인지 sidecar 는 모른다.

## 3. 근거 / Why

도구를 늘리는 대신 **이미 있는 길 셋을 잇는다** — 가린 값의 파일(작업 공간), 격리된 실행(sidecar), 산출물 칩. 새로 생기는 것은 sidecar 의 route 하나와 quvi 의 handler 하나다. 샌드박스를 못 띄우는 배포가 있으므로 고정 도구와 공존하고, 어느 쪽인지는 도구 목록이 말한다. #2235 의 질문 — 에어갭·WAR(이미지에 굳힘·없으면 목록에서 빠짐), 격리(컨테이너·호출당 폴더·시간), 데이터(csv, 가린 값), trace(node 기록), 보호 장치(helper + skill) — 가 이 한 벌로 닫힌다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md` I18** — 내장 도구에 `RunPython`, "코드 실행 도구는 없다" 단락이 바뀐다.
- **`deployment.md` D5** — sidecar 의 일이 둘, 메모리 기본 2G.
- **seed** — ORCHESTRATOR node 의 기본 도구에 `RunPython`(제품 소유 행이라 기동에 반영), 제품 skill 「데이터 분석·예측」.
- **agent-sandbox 이미지** — python3 과 라이브러리로 커진다(수백 MB). 렌더만 쓰는 배포도 같은 이미지다 — 이미지를 둘로 가르지 않는다(profile 하나).
- **운영자 trace** — RunPython 호출의 코드·stdout 이 node 기록에 남는다. 로그·트레이스가 고객 데이터인 규칙은 그대로다.

## 5. 의도된 비대칭 / 예외

- ⚠️ **한 컨테이너가 그 배포의 모든 사용자 호출을 받는다.** 호출마다 폴더를 새로 만들고 지우며 이름은 무작위지만, 같은 컨테이너 안에서 동시에 도는 두 사용자의 코드 사이에 process·uid 격리는 없다 — 격리 경계는 컨테이너다(렌더 sidecar 와 같다). 이것이 허용되지 않는 배포는 sidecar 를 띄우지 않는다(그러면 `RunPython` 이 없다).
- **sidecar 를 띄운 배포에서만 Python 이 된다.** WAR 배포는 영영 고정 도구다.
- **가려진 열은 도구가 막지 않는다.** helper 가 찾아 주고 skill 이 빼라고 할 뿐이다 — 가린 값으로 돌린 분석은 그 값만큼 틀린다.
- **`PredictOutcome` 은 남는다.** 샌드박스 없는 배포의 길이고, 있는 배포에서도 표만 맞추면 코드 없이 끝나는 빠른 길이다. 어디에 사는지는 [t2kb6m](t2kb6m-compute-on-a-returned-table-is-the-chat-orchestrators-harness.md) 이 옮겼다 — Orchestrator 의 내장 도구.

## Appendix

### 미결

- ~~고정 도구 확장 — #1699 의 변동 분석(기준 비교·코호트 전이·drill)을 데이터 표면의 Java 도구로 되살릴지.~~ → [t2kb6m](t2kb6m-compute-on-a-returned-table-is-the-chat-orchestrators-harness.md): 데이터 표면이 아니라 Orchestrator 의 내장 도구 `BreakdownMeasure` 로, 변동의 기여도 분해(`view: change`)부터. 기준 비교·코호트 전이는 그 도구의 값으로 더할지 수요를 보고 정한다.
- 결과 그림을 Canvas 보고서에 끼우는 길 — 지금은 내려받기뿐이다.
- 사용자 간 process 격리(uid 분리·gVisor 류)가 필요한 배포가 나오면 그때.

### Changelog
- **2026-10-23** — 신규 작성.
- **2026-10-23** — 미결 첫 항목을 t2kb6m 이 받았다(고정 도구는 데이터 표면이 아니라 Orchestrator 의 것).
