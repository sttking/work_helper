# p4t8rw. 보고서 화면에서 고른 요소는 `data-qid` 칩으로 질문에 실린다 — Decision Record

> Date: 2026-11-02
> 영향 도메인: chat_workspace · custom_report · nl2sql_runtime
> 관계: [k3m7pz](k3m7pz-orchestrator-takes-the-whole-chat-input-and-the-screen-applies-the-edit.md) §4 가 "후속"으로 남긴 요소 선택을 되살린다. [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md) 가 걷은 편집 상태는 되살리지 않는다.

## 1. 맥락 / Context

k3m7pz 가 수정 상태를 걷으면서 요소 선택(「수정 요소 선택」·우클릭 「이 요소 수정」)도 함께 빠졌다. 고른 요소가 수정 지시의 대상이 되는 길이 수정 상태 위에 있었기 때문이다. 보고서를 고치는 일은 Orchestrator 가 `LoadFromCanvas` → 파일 수정 → `OpenInCanvas` 로 하므로, 필요한 것은 "어느 요소인가"를 Orchestrator 에 넘기는 길 하나다.

`data-qid` 표식(`ReportElementIds`)은 내장 report agent 와 무관하게 남아 있다 — 화면을 그릴 때와 초안을 열 때 서버가 붙인다.

## 2. 결정 / Decision

1. **고르는 길은 보고서 화면의 우클릭 메뉴 「이 부분 고치기」다.** iframe 의 우클릭 스크립트가 클릭한 요소에서 `data-qid` 를 가진 가장 가까운 조상을 찾아 부모에 알린다. 표식이 없는 문서·Orchestrator 가 서지 않는 배포에서는 항목이 서지 않는다.
2. **고른 요소는 입력창 위 칩이 되고, 질문을 보낼 때 `[대상 요소 N]\ndata-qid="qN"` 블록으로 질문 앞에 붙는다.** 모양은 옛 수정 지시의 머리와 같다 — 운영자 발화 상세(`TraceQuestion`)가 그대로 칩으로 가른다. 요소의 HTML 은 싣지 않는다. 데이터 문맥 머리(`[참고 데이터]`)와 같이 서면 대상 요소 머리가 바깥이다.
3. **칩은 고를 때 열려 있던 문서의 것이다.** 다른 문서가 열리면 비운다 — 같은 번호가 다른 요소를 가리키기 때문이다.
4. **`LoadFromCanvas` 가 가져온 `index.html` 에 화면과 같은 표식을 붙인다.** 저장본에는 표식이 없을 수 있고 화면은 그릴 때 붙이므로, 같은 규칙(`ReportElementIds.stamp`, 결정적·멱등)으로 붙여야 칩의 번호가 이 파일에서 맞는다. `OpenInCanvas` 로 연 작업 공간 파일은 `LoadFromCanvas` 가 진입 파일에 붙인다(`OpenInCanvas` 는 파일을 바꾸지 않는다) — 합칠 때 바뀌는 태그(`link`·`script`)는 표식 대상이 아니라 번호가 같다. 도구 설명이 Orchestrator 에게 이 머리를 읽는 법을 알린다.

## 3. 근거 / Why

- 요소를 고르는 일과 고치는 일은 따로다 — 고르는 쪽은 화면, 고치는 쪽은 Orchestrator 이고 둘을 잇는 것은 표식 하나다. 수정 상태를 되살릴 이유가 없다.
- 표식 번호는 결정적이라 서버와 화면이 따로 계산해도 같다. 새 저장 형식도, 새 도구도 없다.

## 4. 함의 / Consequences

- 저장 전 초안을 작업 공간 밖에서 만들어 연 경우(`UNSAVED_DRAFT`)는 가져올 수 없어 고칠 수 없다 — 칩은 서지만 Orchestrator 가 먼저 저장을 청한다.
- 표식이 파일에 남는다. 지운 요소의 번호는 다시 쓰지 않는다(`ReportElementIds` 의 invariant).
