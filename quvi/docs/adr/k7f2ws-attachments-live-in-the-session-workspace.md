# k7f2ws. 첨부는 session 작업 공간에 파일로 남고 agent 는 tool 로 연다 — Decision Record

> Date: 2026-10-09
> 영향 도메인: quvibot, tui
> 관계: `quvibot.md` §4 "File artifact 의 agent-side normalization" 을 "첨부와 session 작업 공간" 으로 바꾼다.
>   2026-06-29 ALCHEMIST inline 회귀(`SessionAttachmentMergeTest`)와 같은 축. 발단: daquv-core/quvi#1722.

## 0. 요약 / TL;DR

QuviBot 의 첨부는 더 이상 입력 줄에 글자로 합쳐지지 않는다. 올린 파일은 quvi VM 의 session 작업 공간에 올린 그대로
남고, agent 입력에는 파일 목록만 붙으며, agent 가 `ListFiles`·`ReadFile` 로 연다. 형식은 가리지 않고 받되 종류는
확장자로 가르고, 못 여는 것은 그렇게 말한다. 수명은 마지막 활동 뒤 7일이다.

## 1. 맥락 / Context

- QuviBot 은 첨부 본문을 입력 줄 뒤에 이어 붙였다(`AttachmentMerger`): 파일당 500KB·합계 1MB 에서 잘리고, 그 turn 이
  지나면 agent 가 다시 열 수 없었다. 엑셀은 base64 로 바뀐 뒤 그 base64 가 그대로 이어 붙어 모델이 읽을 수 없었다 —
  은행 현장의 입력은 대부분 엑셀이다.
- Alchemist 는 이미 반대로 한다 — 첨부를 inline 하지 않고 `GetOrigin` tool 로 열며, 2026-06-29 회귀가 그 이유를
  적어 두었다(작은 context window 모델의 첫 호출이 overflow). QuviBot 쪽에만 같은 회귀가 남아 있었다.
- q-play 는 첨부를 sandbox 에 올린 그대로 두고 agent 가 고정된 변환기로 연다(q-play ADR 0158·k7m2qx). 김하정 님 결정:
  그 방식을 quvi 에도, Alchemist 의 파일 모듈과 공유해서(#1722).

## 2. 결정 / Decision

- **D1. 작업 공간.** session 마다 `{root}/{userId}/{sessionId}/` 한 디렉토리. 첨부 스테이징과 다른 거처다 — 스테이징은
  기동 때 비우는 scratch 라 같은 자리에 두면 재시작마다 사라진다. 기본은 스테이징의 형제 `quvibot-workspace`,
  컨테이너는 Dockerfile ENV 가 선언한다.
- **D2. 입력에는 목록만.** 어느 mode 에서도 본문은 입력에 들어가지 않는다. QuviBot 은 이름·크기·종류 목록과 "ReadFile 로
  열라" 한 줄을 받는다. 첨부가 실린 첫 메시지는 session id 를 당겨 발급한다 — 작업 공간의 키다.
- **D3. 형식은 가리지 않고, 종류는 확장자로.** 표(csv·tsv·xlsx·xls)·문서(pdf·docx)·글은 열리고, 이미지는 남되
  agent 가 보지 못한다고 답하며, pptx·hwpx·hwp 는 "아직 열 수 없다" 로 답한다. zip 은 올릴 때 푼다. 표는 DuckDB 에
  적재하지 않는다(Note 의 구조화 ingest 와 다르다) — session scratch 를 dataset 으로 만들면 지우는 일이 생긴다.
  xlsx 는 Note 의 SAX 리더를 그대로 쓴다(공유).
- **D4. 이름만 지킨다.** 경로·`..`·제어 문자 제거, 같은 이름은 비켜 두기, 읽기는 session 디렉토리 아래 확인, zip
  항목도 같은 규칙 + 항목 수·전체 크기·항목당 크기 상한. 파싱 하드닝은 Note 와 같다(SafeXml·ZipBombGuard).
- **D5. 수명은 활동으로.** 마지막 활동 뒤 7일(설정값)이 지나면 파일만 지운다. 대화는 남는다. 지워진 파일을 읽으면
  "없다" 를 명시로 받는다 — 조용히 빈 글이 가지 않는다.
- **D6. MCP 표면에는 두지 않는다.** 그 channel 에는 파일이 없다.

**버린 접근.**
- *작은 글 파일은 지금처럼 inline, 큰 것만 tool* — 두 길이 생기면 어느 쪽인지 모델이 알아야 하고, 작은 context 모델
  에서는 작은 파일도 첫 호출을 넘친다. 한 길로 둔다.
- *Note 의 구조화 ingest(DuckDB dataset)를 그대로 쓴다* — dataset 은 db_connection 단위의 영구물이라 session 의
  scratch 가 그 목록에 섞인다.
- *hwp 를 1차에 넣는다* — 외부 jar 를 quvi JVM 안에서 돌리는 일이라 별도 격리가 필요하다(김하정 님 결정: 1차 제외).

## 3. 결과 / Consequences

- `AttachmentMerger` 는 없어졌다. QuviBot tool 둘(`ListFiles`·`ReadFile`)이 늘었고 Resident 는 아니다.
- 남은 것: agent 가 만든 파일을 내려주는 반대 방향(`WriteFile`·artifact wire·다운로드), pptx·hwpx 추출, vision 이
  있는 provider 에서 이미지 읽기. 각각 따로 간다.
