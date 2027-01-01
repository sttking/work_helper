# exsov2. chat 첨부는 Orchestrator 의 것이다 — 데이터 조회 경로는 첨부를 적재하지 않는다 — Decision Record

> Date: 2026-10-23
> 영향 도메인: note, attachment_table, nl2sql_runtime, unstructured_element, federation, note_storage, assay
> 관계: ADR [0138](0138-unstructured-knowledge-enters-as-a-column.md) 이 남긴 두 번째 입구(session 첨부)를 닫는다.
>   발단: daquv-core/quvi#2350 (닫음).

## 0. 요약 / TL;DR

chat 에 올린 file 은 그 대화의 Orchestrator 가 자기 작업 공간에서 연다. 표 선택·SQL agent 는 첨부를 보지 않는다 —
Note 로 만들지도, session 표로 옮기지도, `note_catalog` 에 싣지도 않는다. Orchestrator 가 서지 않은 turn 에 실려 온
첨부는 쓰지 않고, 쓰지 않았다고 답에 알린다.

## 1. 맥락 / Context

2026-10-23 미리보기에서, 영구 Note 가 없는 Universe 에 md 문서를 첨부해 물으니 SQL agent 가 첨부를 못 보고 "붙여넣어
달라" 고 되물었다. 데이터 조회 경로에서 문서 첨부는 `note_catalog` 의 runtime 행으로만 agent 에 닿는데, 그 표는 검색
가능한 영구 Note 가 있을 때만 목록에 오르기 때문이다. #2350 은 그 존재 조건에 "문서 첨부가 있는 대화" 를 더해 고치려
했다.

그런데 같은 대화에 Orchestrator 가 서면 첨부는 이미 그 작업 공간에 있고 Orchestrator 가 `ReadFile` 로 연다. 데이터
조회 경로의 첨부 적재(문서 추출·runtime 행·session 표·엑셀 안 그림의 표 추출)는 Orchestrator 가 없는 chat 을 위해
있던 길이다.

## 2. 결정 / Decision

- **첨부를 여는 것은 Orchestrator 뿐이다.** web_quvi chat 은 Orchestrator 의 화면이고, Orchestrator 를 기본 node 로
  둔다. 데이터 조회 경로는 첨부를 적재하지 않는다.
- **Orchestrator 가 서지 않은 turn 의 첨부는 쓰지 않고 알린다** — 배포가 Orchestrator 를 켜지 않았든, 데이터 표면에
  닿지 못해 그 turn 만 없이 돌았든. 첨부 버튼은 숨기지 않는다.
- **#2350 의 방향(존재 조건 넓히기)은 버린다.** 데이터 경로의 표면을 첨부 때문에 넓히는 쪽이라서다.
- 입구를 닫으면서 닿을 길이 없어진 적재 code 와 그것을 서술한 spec 을 함께 걷는다 — 첨부 적재·문서 추출 cache·
  엑셀 그림의 표 추출, catalog 의 runtime 행과 `is_runtime`·`session_id`·`created_at`, session 표와 그 회수(연결 종료
  evict·TTL sweep), web_quvi 의 `attachmentImages`.
- **옛 file 의 잔해는 쓰기가 걷고, 걷히기 전에는 읽기가 가린다.** catalog file 에 남은 runtime 행은 쓰기가 처음 닿을
  때 행·column·session 표와 함께 걷힌다. 그 전에 읽기 연결이 열면 view 가 그 행을 거른다 — 읽기 연결은 걷을 수 없고,
  거르지 않으면 한 사람이 올린 첨부가 그 Universe 의 모든 대화에 보인다.
- **구조화 Note 의 표 경로는 이번에 걷지 않는다.** 그 표의 재료는 첨부뿐이었으므로 이제 세울 입구가 없지만(영구
  구조화 표는 0138 이 이미 걷었다), 그 질의 경로(routing·federation C1·`GetOrigin` 구조화)는 첨부와 별개의 정리다 —
  `attachment_table.md` 에 남은 I17·I19·I20·I21 과 함께 따로 걷는다.

## 3. 근거 / Why

quvi 의 데이터 agent 는 데이터 표면(MCP) 뒤의 sub-agent 이고, MCP 에는 file 이 없다. file 을 들고 있다가 필요한 것을
질문에 담는 것은 표면을 부르는 쪽의 일이다 — 밖의 orchestrator 도 자기 file 을 자기가 읽는다. chat 의 Orchestrator 도
같은 문으로 데이터를 얻으므로 같은 자리에 선다.

두 경로가 같은 첨부를 각자 읽으면 같은 file 을 두 agent 가 다른 방식으로 해석하고, 데이터 경로에는 첨부 하나 때문에
`note_catalog` 의 존재 조건·session 표·runtime 행 같은 표면이 생긴다. 0138 이 영구 지식의 입구를 고객 RDB 컬럼 하나로
좁힌 것과 같은 방향이다 — 그때 남긴 두 번째 입구가 이제 Orchestrator 쪽으로 옮겨 갔다.

조용히 버리지 않는 것은 사용자가 첨부를 보고 답했다고 믿기 때문이다(README "조용히 줄이지 않는다").

## 4. 함의 / Consequences

- **`note.md`** — I43 신설. I11·I12·I31·§4.5 삭제(번호는 비운다). §1 의 자료 종류에서 session 첨부를 빼고, I1·I13·Iβ·§4.1·§5
  의 runtime 서술을 걷는다. Iβ 에 옛 runtime 행 걷기. I15 의 session 표 bullet 은 "첨부는 존재 조건에 들지 않는다" 로.
- **`attachment_table.md`** — I22·I23·I42 삭제(번호는 비운다). 제목을 구조화 Note 의 표로, 남은 I17·I19·I20·I21 에
  "세울 입구 없음" 표식.
- **`federation.md`** — C1 에 "입구 닫힘" 표식, I6 의 I22 참조 제거. **`note_storage.md`** — session 첨부 서술·I22 참조
  제거. **`assay.md`** — runtime Note 의 정비 면제 항목 삭제.
- **`nl2sql_runtime.md`** — Orchestrator 의 작업 공간 항목에 "첨부를 여는 것은 Orchestrator 뿐".
- **`unstructured_element.md`** — I9 의 첨부 행방을 Orchestrator 작업 공간으로.

## 5. 의도된 비대칭 / 예외

- 보고서 편집의 첨부(`custom_report.md` I17·I17b)와 QuviBot 의 첨부(`quvibot.md` I4)는 이 결정 밖이다 — 둘 다 자기
  agent 가 자기 작업 공간에서 연다.
- 명시 재개(되물음에 답하는 turn)는 전부터 첨부를 읽지 않았고 알리지도 않는다. 이번에 손대지 않았다.
- 보고서의 「대화 첨부 표 dataset」(`custom_report.md`)은 남는다 — 새로 생기지 않지만 이미 저장된 보고서가 그 turn 의
  행으로 열린다.

## Appendix

### Changelog
- **2026-10-23** — 신규 작성. 같은 날 걷기(#2352)를 같은 PR 에 합쳤다.
