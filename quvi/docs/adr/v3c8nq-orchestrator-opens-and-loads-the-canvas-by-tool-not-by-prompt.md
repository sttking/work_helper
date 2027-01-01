# v3c8nq. Orchestrator 는 Canvas 를 도구로 열고 도구로 가져온다 — 열린 것을 prompt 에 싣지 않는다 — Decision Record

⚠️ **Partially superseded by ADR [dw530z](dw530z-the-orchestrator-edits-the-screens-unsaved-report-not-the-saved-one.md)** (2026-11-23) — 버린 접근 「저장 전 초안도 가져오기」: 저장된 보고서의 저장 전 변경은 질문에 실려 와 `LoadFromCanvas` 가 가져온다(턴 도중 왕복이 없다). 저장된 적 없는 초안은 여전히 가져오지 않는다.

> Date: 2026-10-22
> 영향 도메인: nl2sql_runtime (I18) · chat_workspace (I6 · 어휘) · ui_glossary
> 관계: [k3m7pz](k3m7pz-orchestrator-takes-the-whole-chat-input-and-the-screen-applies-the-edit.md) 의 결정 2(화면이 열어 둔 보고서를 prompt 에 싣는다)·결정 3(`RefineOpenReport`)을 **대체한다.** [r8t3wn](r8t3wn-report-surface-saves-queries-for-apps-outside-quvi.md) 가 남긴 공백 — "채팅 화면 안에서 여는 캔버스는 아직 없다" — 을 닫는다.

## 0. 요약 / TL;DR

Orchestrator 가 만든 HTML 화면을 화면의 **Canvas** 에 저장 전 보고서 초안으로 여는 도구(`OpenInCanvas`)와, 사용자가 Canvas 에 열어 둔 보고서·초안을 작업 공간으로 가져오는 도구(`LoadFromCanvas`)를 더한다. Canvas 는 새 자리가 아니라 **이미 있는 보고서 자리(고정 자리)** 다. 열린 것을 매 turn prompt 에 글로 싣던 `{screen_report}` 와 `RefineOpenReport` 는 걷는다.

## 1. 맥락 / Context

- Orchestrator 는 `WriteFile` 로 HTML 을 쓰지만 그 화면을 사용자 눈앞에 띄울 수단이 없었다. 파일은 답 아래 내려받기 칩으로만 갔다. 벤더의 아티팩트·캔버스는 만든 화면을 호스트가 바로 띄운다. 이 Orchestrator 의 자리는 그 벤더를 쓰지 못하는 사람들(q4w7rn)이라, 같은 능력이 안에 있어야 한다.
- 화면에는 이미 "초안을 보고서 자리에 열고 사람이 보고서 저장으로 저장한다" 는 길이 있다 — 답의 `report` part 를 「새 보고서」와 같은 `createNew` 로 여는 길(`openArrivedReport`). `MakeReport` 가 걷힌 뒤 채우는 곳이 없던 그 길이다(p4k9dm §4).
- k3m7pz 는 화면이 열어 둔 보고서의 제목·id·수정 가능 여부를 질문마다 system prompt 에 글로 실었다. 보고서와 무관한 turn 에도 그 문장이 서서 주의를 보고서 쪽으로 끌고, system prompt 가 turn 마다 달라지며, 모델은 제목만 알고 내용을 보지 못한 채 `RefineOpenReport` 로 수정 지시를 쓴다.

## 2. 결정 / Decision

1. **Canvas 는 보고서가 열리는 고정 자리를 도구 이름에서 부르는 말이다.** 새 자리·새 tab 을 만들지 않는다(`ui_glossary.md`).
2. **`OpenInCanvas(name)`** — 작업 공간 `outputs/` 의 `.html` 을 저장 전 보고서 초안으로 열라고 화면에 보낸다. 초안은 turn 의 `reportDraft` 에 실려 답의 `report` part 로 가고, 화면이 「새 보고서」와 같은 길로 연다(저장하지 않은 보고서를 덮기 전 확인도 같다). 저장은 사람이 보고서 저장으로 한다. 파일은 바꾸지 않고, 화면이 열었는지는 모른다. 한 답에 하나다.
3. **진입 파일이 든 폴더를 `index.html` 하나로 합쳐 넘긴다.** 보고서 조립(`ReportTemplateRenderer`)은 `index.html`·`styles.css`·`data/`·`ui/` 만 읽어서, 임의 이름의 `app.js` 는 쓰이지 않는다. 상대 경로 `script`·`stylesheet` 를 폴더의 파일 내용으로 채운다. 폴더가 없는 최상위 파일은 그 하나만 연다. 폴더 밖·외부 주소·없는 파일 참조는 그대로 둔다.
4. **초안의 데이터는 그 답의 마지막 성공 표다.** 조회가 없는 답(앞 turn 에서 만든 화면을 고쳐 다시 여는 경우)이면 데이터 없는 초안으로 열리고, 숫자는 HTML 에 끼운 스냅샷이다.
5. **`LoadFromCanvas(folder?)`** — Canvas 에 열린 것을 작업 공간으로 가져온다. 저장된 보고서면 파일을 `outputs/<folder>/`(기본 `report-<reportId>`)로 복사하고 — 서버가 그 사람의 열람 권한으로 다시 읽는다 — `OpenInCanvas` 로 연 저장 전 초안이면 복사 없이 이름만 돌려준다(그 파일들은 이미 작업 공간에 있다). 작업 공간 밖에서 만든 저장 전 초안은 서버가 읽을 곳이 없어 `UNSAVED_DRAFT`, 빈 Canvas 는 `CANVAS_EMPTY` 다.
6. **화면이 Canvas 에 무엇이 열려 있는지를 질문에 얹어 보내되(`screenCanvas`), prompt 에는 싣지 않는다.** 서버는 `LoadFromCanvas` 를 부를 때만 읽는다. wire 이름은 `screenReport` → `screenCanvas`, header 는 `X-Quvi-Screen-Report` → `X-Quvi-Screen-Canvas` 다(quvi 와 web_quvi 는 같은 릴리스로 나간다).
7. **걷는 것** — prompt 의 `{screen_report}`, `RefineOpenReport` 와 그 도구가 서는 문턱(열려 있고 고칠 수 있을 때만).

### 버린 접근

- **Canvas 를 별도 층·tab 으로 새로 만들기.** 처음 구현했다가 걷었다. 이미 있는 보고서 자리·초안·저장 길과 중복이고, 새 자리의 화면은 저장할 길이 없었다.
- **열린 것을 계속 prompt 에 싣기(k3m7pz).** 위 맥락 셋째 항목.
- **서버가 진입 HTML 을 파싱해 참조 파일만 보내기.** 동적 참조를 놓치고, 서버가 HTML 을 해석하는 자리가 생긴다.
- **저장 전 초안도 가져오기.** 저장 전 내용은 브라우저가 쥐고 있어, turn 도중 서버가 브라우저를 부르는 왕복이 필요하다 — 선례가 없다(k3m7pz 의 "서버가 열린 보고서를 직접 고치기"를 버린 이유와 같다).

## 3. 근거 / Why

열려 있는 것을 알려 주는 일은 **모든 turn 에 서는 prompt 문장이 아니라 필요할 때 부르는 도구**의 몫이다. 도구 설명은 turn 마다 변하지 않는 고정 글이고, 열려 있는지는 호출 시점에 확인한다. 가져온 파일을 모델이 직접 읽으면 보지 못한 문서에 수정 지시를 쓰는 일이 사라진다. 가져오기와 열기를 한 쌍으로 두면 "열기 → 읽기 → 고치기 → 다시 열기" 가 작업 공간 파일 도구만으로 닫히고, 저장은 이미 있는 사람의 손으로 남는다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md` I18** — 열린 보고서 단락이 Canvas 단락이 된다.
- **`chat_workspace.md`** — I6 의 Orchestrator 예외에서 수정 지시 전달이 빠진다.
- **`ui_glossary.md`** — Canvas.
- **배포된 도구** — `RefineOpenReport` 는 다음 기동에 비활성화되고 node 에서 떨어진다. `OpenInCanvas`·`LoadFromCanvas` 는 seed 가 ORCHESTRATOR node 에 건다(제품 소유 행).
- **저장 질의(Data Endpoint) 등록·「새 보고서」류 버튼** — 이 결정은 건드리지 않는다. Canvas 로 연 초안이 기존 저장 길을 타므로, Orchestrator 배포에서 「새 보고서」·「보고서에 추가」를 끄는 것은 별도 결정으로 이어서 할 수 있다.

## 5. 의도된 비대칭 / 예외

- ⚠️ **Orchestrator 가 서는 배포에서 저장된 보고서를 대화로 그 자리에서 고치던 길(`RefineOpenReport`)이 없어졌다.** 대신 `LoadFromCanvas` 로 가져와 고친 화면을 `OpenInCanvas` 로 다시 연다 — 저장하지 않은 보고서가 열려 있으면 덮어쓰기 확인을 거치고, 저장된 보고서에 곧바로 덮어쓰지는 않는다.
- **조회 없이 연 초안은 데이터 없는 보고서다.** 숫자는 HTML 에 끼운 스냅샷이라 갱신되지 않는다.
- **가져온 보고서 파일은 행을 담지 않는다.** view spec 은 데이터를 들고 있지 않고 화면 연결로 받아 오므로, 다시 열면 데이터가 비어 보일 수 있다.
- `screenAction`(`OPEN_REPORT`·`REFINE`) 응답 필드와 화면의 처리는 만드는 곳이 없어졌지만 이 결정에서는 지우지 않았다.

## Appendix

### Changelog
- **2026-10-22** — 신규 작성. 처음에는 Canvas 를 별도 층으로 구현했으나, 이미 있는 보고서 자리·초안·저장 길을 쓰도록 고쳤다.
