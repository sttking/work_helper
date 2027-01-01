# 83buhx. 알 수 없는 node 이름은 읽을 때 건너뛴다 — 쓰지 않는 node 와 내장 report agent 를 걷는다 — Decision Record

> Date: 2026-10-23
> 영향 도메인: pipeline · data_layer · agent_custom_context · custom_report · chat_workspace · web_integration · nl2sql_runtime · mcp_server_forward · trace · deployment · config_binding · ui_glossary
> 관계: [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md) 결정 2(은퇴한 값은 enum 에 남기고 은퇴로 표시한다)와 §4·§5 의 "enum 값은 남는다" 를, [nwb8mh](nwb8mh-agent-test-does-not-grade-the-answer-sentence-it-locks-the-data-recipe.md) 결정 2·§4 의 "`RUBRIC_DRAFT` enum 값은 남긴다" 를, [wnvaek](wnvaek-agent-test-drops-natural-language-outcome-kinds-zero-rows-and-sqlless-answers-are-the-orchestrators.md) §4 의 "`RUBRIC_DRAFT` 를 optional node 로 둔다" 를 **대체한다**. [e7etyh](e7etyh-orchestrator-stays-an-nl2sql-node-and-takes-the-answer-writers-custom-context.md) 결정 2 의 대신 받기는 결과를 그대로 두고 형태를 바꾼다(읽을 때 이름을 옮긴다). 내장 report agent 를 세운 [0015](0015-report-viewspec-authoring-agent-on-vfs.md) 의 저작 agent, [0029](0029-report-loop-overflow-fatal-and-image-budget-guard.md) 의 저작 loop, [wq3rnd](wq3rnd-report-agent-sees-its-page-run-instead-of-being-fenced.md) 전부, [h6m2zx](h6m2zx-report-creation-buttons-are-removed-the-orchestrator-opens-drafts.md) 결정 4, [k3m7pz](k3m7pz-orchestrator-takes-the-whole-chat-input-and-the-screen-applies-the-edit.md) 결정 6, [0120](0120-chat-workspace-floor-and-volatile-layers.md) 의 편집 토글을 **대체한다**. 보고서를 만들고 고치는 길은 [v3c8nq](v3c8nq-orchestrator-opens-and-loads-the-canvas-by-tool-not-by-prompt.md) 의 Orchestrator 다.

## 1. 맥락 / Context

### 재배포가 섰다

재배포한 quvi 가 뜨지 못했다. `quvi_node_config.node_type` 이 코드가 더는 정의하지 않는 node 이름을 들고 있었다. 그 column 은
`@Enumerated(STRING)` 이라 Hibernate 는 그런 행을 하나라도 든 조회에서 던진다. 기동의 배선 맞추기가 version 마다 node 행을
읽으므로 기동이 그 자리에서 섰다. 실행 배선 해석·node 편집기·version fork·version 삭제도 같은 조회를 지난다.

같은 사고는 처음이 아니다. 2026-09-01 에 node 하나를 걷을 때도 `node_type` 이 깨졌고, 그때는 그 이름의 행을 지우는
changeset 을 더하고 "enum 값을 지우면 purge changeset 을 쓴다" 를 test 로 걸었다. 그 뒤로 이 repo 는 두 길 중 하나를
골라 왔다.

- **enum 값을 지우지 않는다.** ivxzbl 은 답 작성 node 넷을, nwb8mh 는 `RUBRIC_DRAFT` 를 이 길로 남겼다. 부르는 곳이 없는
  값이 여섯이 되었고, node 편집기·실행 순서·custom context·test 가 저마다 "은퇴" 분기를 들었다.
- **지우고 purge changeset 을 쓴다.** 이번 재배포가 그 changeset 이 닿지 않는 자리에서 섰다.

### cleanup changeset 을 쓰지 않는 이유

이번에도 남은 이름의 행을 지우는 changeset 을 쓸 수 있다. 쓰지 않는다.

- **Liquibase 이력 없이 깔린 설치에서는 그 changeset 이 돌지 않는다.** `/update-ddl` 로 만든 baseline 으로 깐 온프렘
  배포, DBA 가 SQL 을 손으로 적용하는 에어갭 배포, `LIQUIBASE_ENABLED=false` 로 띄운 배포가 그렇다. 바로 그런 배포가 기동에서 선다.
- **rolling 배포에서는 changeset 뒤에도 행이 생긴다.** 새 instance 가 changeset 을 돌린 뒤에도 아직 내려가지 않은 옛
  instance 가 옛 이름으로 node 행을 쓸 수 있다.
- **같은 버그가 다음 node 에서 되풀이된다.** node 를 걷거나 이름을 바꿀 때마다 changeset 을 잊지 않아야 하는 구조가 이번 사고의 원인이다.

필요한 보증은 "남은 행이 없다" 가 아니라 "남은 행이 있어도 아무 경로도 깨지지 않는다" 다.

### 걷을 node

부르는 곳이 없는 값은 여섯이다 — `RUBRIC_DRAFT`·`NOTE_GENERATE`·`CLASSIFY_INTENT`·`KILLJOY`·`RESPONDENT`·`NODATA_RESPONDENT`.

남은 둘(`CUSTOM_REPORT_GENERATE`·`CUSTOM_REPORT_REFINE`)은 quvi 안의 내장 report agent 다. 보고서를 만들고 고치는 일은
이미 Orchestrator 가 한다. Orchestrator 가 화면 코드를 쓰고 `OpenInCanvas` 로 Canvas 에 저장 전 초안을 열며,
`LoadFromCanvas` 로 열린 보고서를 가져와 고친다(v3c8nq). h6m2zx 가 만들기 버튼을 걷었고, k3m7pz 가 Orchestrator 배포의
수정 상태를 걷었다. 그 결과 report agent 에 남은 일은 둘뿐이었다.

- Orchestrator 가 없는 배포의 「보고서 수정」
- 보고서가 쓰는 dataset chip 을 지울 때 화면 코드를 맞추는 정합화(`sync-chip-delete`)

h6m2zx 결정 4 는 이것을 "저장된 보고서를 제자리에서 고치는 길이 Orchestrator 로 옮겨 간 뒤의 일" 로 미뤄 두었다.

## 2. 결정 / Decision

제품 책임자가 내린 결정이다.

### 저장된 node 이름 읽기

1. **코드가 정의하지 않는 저장된 node 이름은 읽을 때 건너뛴다.**
   - `node_type` 은 `@Enumerated` 대신 AttributeConverter(`PipelineNodeTypeConverter`)로 읽는다. 저장 문자열은 전과
     같이 enum 이름이라 schema 는 그대로다. 모르는 이름은 null 로 읽는다.
   - `NodeConfigRepository` 에서 행을 돌려주는 조회는 null 행을 거른다. 호출자는 node 가 없는 행을 보지 않는다.
   - 거르지 않은 조회(`findAllRowsBy…`)는 범위를 통째로 지울 때만 쓴다 — version 삭제, Universe 해체, 옛 Universe
     단위 행의 이행. 그래서 모르는 이름의 행도 그 범위와 함께 지워진다.
   - version fork·diff·merge·SL export 는 거른 조회를 탄다 — 모르는 행을 복사하거나 내보내지 않는다. diff 를
     적용하는 자리와 SL import 는 모르는 node 이름을 건너뛴다.
   - 거르는 자리는 SQL 이 아니라 repository 다. `@SQLRestriction` 에 아는 이름을 적으면 enum 과 같은 목록을 한 벌 더
     두게 되고, 한쪽만 고치면 알려진 node 의 행이 조용히 사라진다.
2. **다른 자리에 저장된 node 이름도 같은 규칙이다.**
   - custom context 의 node 집합은 읽을 때 모르는 이름을 버린다(결정 5).
   - 실행 기록의 `pipelinePlan` 에 든 모르는 node 는 "안 돌았다" 로 세지 않는다.
   - trace 화면의 node label 은 옛 이름의 것도 그대로 든다.
   - seed manifest(`tools.yaml` 의 `defaultIn`·`residentIn`)만 예외로, 모르는 이름이면 기동이 멈춘다. 그 값은 코드와 함께
     배포되므로 틀리면 build 와 기동 test 가 잡는다.
3. **changeset 은 없다.** 배포에 남은 행은 남는다.
4. **부르는 곳이 없는 node 는 enum 에서 지운다** — `RUBRIC_DRAFT`·`NOTE_GENERATE`·`CLASSIFY_INTENT`·`KILLJOY`·`RESPONDENT`·
   `NODATA_RESPONDENT`·`CUSTOM_REPORT_GENERATE`·`CUSTOM_REPORT_REFINE`.
   - 은퇴 표시를 걷는다 — `isRetired()`, node 편집기의 "retired — nothing runs it", 실행 순서와 test 의 은퇴 제외.
   - 그 이름의 행은 node 편집기에 서지 않는다.

### custom context

5. **`RESPONDENT`·`NODATA_RESPONDENT` 를 고른 저장분은 `ORCHESTRATOR` 를 고른 것으로 읽는다.** e7etyh 결정 2 의 대신 받기에서
   바뀌는 것은 형태뿐이다. 전에는 ORCHESTRATOR 의 prompt 가 그 두 node 의 항목도 받았고, 이제는 저장된 문자열을 읽는
   자리에서 이름을 옮긴다.
   - 그 항목을 고쳐 저장하면 `ORCHESTRATOR` 로 적힌다.
   - 실릴지는 그 node 의 prompt 가 항목의 agent 를 읽는지로 판정한다. ORCHESTRATOR 의 prompt 는 NL2SQL 항목도 읽으므로,
     NL2SQL 항목에서 ORCHESTRATOR 를 고른 것은 실린다.
6. **그 밖에 걷은 이름만 고른 항목은 어디에도 실리지 않는다.**
   - 그 항목을 고쳐 저장하려면 node 를 다시 골라야 한다. 거부 문구는 "실릴 node 가 없다" 와 다시 고를 일을 함께 말한다.
   - 빈 값을 채우는 기동 이행과 import 는 node 가 **적힌 적 없는** 값만 채운다. 적혔는데 읽히는 이름이 없는 값을 채우면,
     어디에도 안 실리던 항목이 그 agent 의 node 전부에 실린다.
7. **ANALYTICS 에는 custom context 를 받는 node 가 없다.** AddContext·SuggestAddContext 의 `pipelineTypes`·`nodes` 선택지에서
   `ANALYTICS`·`customReportGenerate`·`customReportRefine` 을 뺀다.

### 내장 report agent

8. **보고서를 만들고 고치는 길은 Orchestrator 하나다.** 내장 report agent 를 걷는다.
   - **quvi**
     - node 와 그 실행기·도구(`List`·`Read`·`Write`·`Edit`·`Delete`·`Render`)·prompt builder
     - seed prompt `custom_report_generate`·`custom_report_refine` — 기동이 내린다(rrrewd)
     - seed tool 여섯 — 기동이 내리고 node 배선에서 뗀다(0083)
     - REST `POST /custom-report/generate`·`/refine`·`/{id}/sync-chip-delete`·`/breakage`, `GET /custom-report/image-budget`
     - WS `/ws/custom-report`와 그 진행 frame `section_patch`·`partial_build`. 진행 frame 의 `workflowType` 도 걷는다 —
       chat 과 report 진행을 가르던 칸이다.
     - 렌더 확인 client(agent-sandbox `/render` 호출)
     - 저작 turn 의 문서·고른 요소·깨진 표본을 적던 쪽. 옛 turn 이 남긴 것은 발화 상세가 그대로 읽는다.
   - **web_quvi**
     - 위 endpoint 의 proxy
     - chat 의 편집 상태 — 「보고서 수정」, 요소 선택, 우클릭 「이 요소 수정」, `/` 단축키, 수정 첨부와 이미지 상한, 편집 배너
     - 깨진 보고서의 자동 복구, chip 삭제 정합화 modal
     - 운영 설정의 `reportRefine`·`reportInspect`·`reportInspectSource` 자리. 저장된 값은 이름을 키로 한 sparse JSON 이라 남아도
       읽히지 않을 뿐이다.
9. **Orchestrator 가 없는 배포의 chat 은 저장된 보고서를 다룬다** — 열기·저장·갱신·공유·내보내기·버전 기록. 보고서를 만들거나
   고치는 자리는 화면에 없다.
10. **보고서가 쓰는 dataset chip 을 지우면 저장 전에 확인을 받는다.** 확인 문구는 그 데이터를 쓰던 차트·표 자리가 빈 채로
    그려진다고 알린다 — 옛 정합화의 PLACEHOLDER 와 같은 결과다. chip 의 SQL 을 결과 모양이 바뀌게 고친 경우도 화면 코드는
    자동으로 고쳐지지 않는다.
11. **저장 전 draft 저장소(`CUSTOM_REPORT_DATA_DRAFT`)는 남는다.** 렌더 미리보기·기간 방식 미리보기·chip SQL 편집이 쓴다.
    Orchestrator 의 초안은 행을 들지 않아 이 저장소를 쓰지 않는다.

### 버린 접근

- **남은 행을 지우는 changeset.** §1.
- **`@SQLRestriction` 으로 거르기.** 결정 1.
- **enum 값을 남기고 은퇴로 표시하기**(ivxzbl 이 고른 길). 값이 늘수록 편집기·순서·custom context·test 가 은퇴 분기를 하나씩
  더 든다. 그리고 이름을 지울 수 없으면 바꿀 수도 없다.
- **report agent 를 Orchestrator 가 없는 배포에만 남기기.** 같은 화면에 보고서를 고치는 길이 둘 남는다. 그 배포 하나를 위해
  prompt 둘·도구 여섯·렌더 sidecar·화면의 편집 상태를 계속 유지해야 한다.

## 3. 근거 / Why

node 이름은 코드가 정하지만, 그 이름을 든 행은 배포가 쥐고 있다. 코드는 배포보다 빨리 바뀌고, 배포에 깔린 행을 언제
어떻게 고칠지는 그 배포의 설치 방식에 달렸다. 그래서 "모든 배포의 행을 코드에 맞춘다" 는 보증할 수 없다. 대신 읽는
쪽이 모르는 이름을 견디면 그 보증이 필요 없어진다. node 를 걷는 일은 enum 한 줄을 지우는 일이 되고, 이름을 바꾸는 일은
새 이름을 더하는 일이 된다.

잃는 것은 둘이다.

- **배포에 행이 남는다.** 화면에 보이지 않고 아무 실행에도 들지 않으며, 그 version 이나 Universe 가 지워질 때 함께 간다.
- **Orchestrator 가 없는 배포는 보고서를 고치지 못한다.** 만들기는 h6m2zx 에서 이미 잃었다. 저장된 보고서는 계속 열리고
  갱신되며 공유된다.

얻는 것은 셋이다.

- 같은 종류의 기동 사고가 설치 방식과 무관하게 닫힌다.
- enum·편집기·custom context 에서 은퇴 분기가 사라진다.
- 보고서를 고치는 길이 하나가 된다.

## 4. 함의 / Consequences

- **`pipeline.md`** — node 표에서 걷은 node 와 은퇴 행이 빠진다. "저장된 node 이름 중 코드가 정의하지 않는 것은 읽을 때 건너뛴다"
  를 invariant 로 세운다.
- **`data_layer.md`** — 코드가 정의하는 집합을 든 enum column 은 모르는 값을 없는 것으로 읽는다.
- **`agent_custom_context.md`** — 답 작성 node 이름을 ORCHESTRATOR 로 읽기, 걷은 node 만 고른 항목, 채우기의 조건.
- **`custom_report.md`** — 저작 agent·수정·정합화·렌더 확인·깨진 표본 기록을 걷는다. chip 삭제 확인을 적는다.
- **`chat_workspace.md`** — I6: 편집 상태가 없다. 모든 배포에서 입력은 질문이다.
- **`web_integration.md`·`nl2sql_runtime.md`·`mcp_server_forward.md`·`trace.md`·`deployment.md`·`config_binding.md`·`ui_glossary.md`** —
  report agent 와 그 endpoint·frame·sidecar 호출·knob 의 언급을 걷는다.
- **`RetiredEnumStringsAreMigratedTest`** — `node_type` 의 purge changeset 요구를 걷고 `promotion_basis` 만 지킨다.
  `node_type` 은 incident test 가 잠근다.
- **agent-sandbox 의 `/render` 와 Chromium** — 이제 부르는 쪽이 없다. sidecar image 를 줄이는 일은 이 결정에 넣지 않는다 —
  RunPython 만 남는 image 의 구성은 그 일에서 정한다.
- **knowledge-storage** — merge 뒤 `/product-spec-sync` 로 PRODUCT_ARCHITECTURE 를 갱신한다.

## 5. 의도된 비대칭 / 예외

- **모르는 이름의 행은 보이지 않고, 따로 지울 길도 없다.** 그 version 이나 Universe 가 지워질 때만 간다. 운영자에게
  보이지 않는 행이 DB 에 남는 것은 의도다 — 보이면 고칠 것도 켤 것도 없는 행을 운영자가 다루게 된다.
- **seed manifest 의 node 이름은 모르면 기동이 멈춘다.** 저장된 값이 아니라 코드와 함께 배포되는 값이다.
- **답 작성 node 의 이름은 ORCHESTRATOR 로 읽히고, 다른 걷은 이름은 버려진다.** 답에 건 지시("숫자는 정수로")는 답을 쓰는
  자리가 받을 수 있다. 범위 판정·거절·보고서 저작에 건 지시는 받을 자리가 없다.
- **trace 의 node label 은 걷은 node 의 것도 남는다.** 옛 실행 기록이 제 이름으로 읽혀야 한다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
