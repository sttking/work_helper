# mr9tq6. 따로 묻기는 대화를 읽는 LLM 호출 한 번이고 아무것도 남기지 않으며, 대화 화면에만 선다 — Decision Record

> ⚠️ **quring 에서는 따로 묻기를 없앴다** (2026-12-28, issue #12800) — 단추·Alt+Enter·글을 고르면 뜨는 [따로 묻기]·`POST /sessions/{id}/side-question`
>   이 없다. 이 결정은 옛 제품(web_quvi·quvi-data)의 기록으로만 남는다.

> Date: 2026-10-24
> 영향 도메인: conversation, quvibot, ui_ux, web_integration, context
> 관계: [k4f9ze](k4f9ze-a-message-sent-during-a-quvibot-turn-joins-at-the-next-tool-boundary.md) 의 보태기(도는 turn 에
>   합류하는 말)와 짝이다 — 보태기는 turn 의 입력이고, 따로 묻기는 turn 밖의 질문이다. Claude Code 의 side question(`/btw`)과
>   같은 모양이다.

## 1. 맥락 / Context

긴 turn(데이터 조회를 여러 번 하는 chat 의 답, test·편집을 잇는 QuviBot 의 turn)이 도는 동안 사람은 방금 본 것에 대해
작은 것을 묻고 싶다 — "그 12억이 세전이었나", "아까 고친 Expression 이름이 뭐였지". 지금 길은 둘인데 둘 다 그 질문의
자리가 아니다. 새 질문은 도는 turn 을 교체해 하던 일을 버리고(`conversation.md` I7 의 cancel-and-replace), 보태기는 그
말을 agent 의 일로 만들어 turn 의 방향을 바꾼다(k4f9ze). turn 이 끝난 뒤에 물어도 그 질문과 답이 대화에 남아 다음 turn 의
맥락을 차지한다.

## 2. 결정 / Decision

1. **따로 묻기는 지금까지의 대화를 읽는 LLM 호출 한 번이다.** 도구를 싣지 않고(조회를 실행하지 않는다),
   출력 상한을 낮게 둔다. 대화에 답이 없으면 없다고 말한다.
2. **아무것도 남기지 않는다.** Workflow 를 만들지 않고 message·trace·text store·QuviBot session history·화면 기록 어디에도
   쓰지 않는다 — 다음 turn 의 맥락에 없다. 남는 것은 서버 로그 한 줄(sessionId·글자 수)과 LLM 사용량 로그뿐이다.
3. **도는 turn 과 무관하다.** 합류하지도 멈추지도 않고, agent 는 그 질문이 있었다는 것을 모른다.
4. **읽는 대화는 그 사람이 본 것이다.** chat 은 다음 turn 이 읽는 것과 같은 history(끝난 turn·멈춘 turn·합류한 말)에, 도는
   turn 이 있으면 그 질문·합류한 말·데이터에 물어 답을 받은 질문을 더한다. QuviBot·Alchemist 는 그 접속의 모델 문맥(turn 이
   돌면 마지막 완료 node 까지)을 읽되 도구 호출은 이름과 짧은 인자로, 도구 결과는 앞부분만 싣는다. 상한을 넘으면 오래된
   쪽부터 버린다.
5. **모델은 그 사람의 기본 모델(범위 설정 + 개인 조정)이다.** node 가 아니라 node 조정은 없다. 지시문은 어느 node 에도 붙지
   않는 제품 소유 prompt `side_question`(`seed - system`)이고, `setup_suggest_questions` 와 같이 코드가 이름으로 부른다 —
   운영자가 `system` 이름으로 행을 만들면 그것을 읽는다.
6. **창구는 대화 화면뿐이다.** QuviBot console(Alchemist 포함)은 wire `side_question`/`side_answer`, chat 은
   `POST /sessions/{sessionId}/side-question` 이다. 대화의 주인만 부르고, QuviBot 접속 하나에 하나만 돈다.

### 버린 접근

- **MCP 도구로 밖의 agent 에게 연다.** 맡긴 질문이 도는 동안 옆에서 묻는 일을 실을 표준이 MCP(Tasks 포함)·A2A 어디에도
  없고, 답하려면 데이터 agent 의 진행 중 상태(중간 SQL·결과)를 밖으로 내야 한다 — 내부 구조를 계약으로 내는 것이고
  (`ui_ux.md` I4) 한 번 내면 회수할 수 없다(I3). 밖의 agent 는 자기 대화를 이미 들고 있어 자기 쪽에서 물으면 된다.
- **slash command(`/btw`).** `ui_ux.md` I7 — tool 이 없으니 손잡이가 아니고, 화면을 그리는 channel 이라 화면 대신 설 자리도
  아니다. QuviBot customer 의 슬래시 전용 channel 에도 그래서 없다.
- **agent tool.** agent 가 자기 대화를 두고 자기에게 묻는 꼴이라 뜻이 없다.
- **보태기의 한 갈래("답만 해 줘" 표시를 단 steer).** 보태기는 turn 의 입력이라 agent 가 읽고 turn 이 그 말에도 답한다 —
  정반대다. 그리고 turn 이 조회를 마친 뒤에는 받지 않아 정작 답을 쓰는 동안엔 물을 수 없다.
- **답을 대화에 접힌 칸으로 남긴다.** 남기면 다음 turn 의 맥락에 넣을지를 정해야 한다. 넣으면 agent 가 자기가 하지 않은
  말을 이어받고, 빼면 화면과 맥락이 갈린다(`conversation.md` I11 이 막는 두 저장소의 어긋남). 화면이 잠깐 보이고 닫는다.
- **도는 turn 의 agent 에게 대신 답하게 한다.** turn 을 멈추거나 그 문맥에 끼어들어야 한다 — 3번과 맞지 않는다.

## 3. 근거 / Why

옆 질문의 값은 하던 일을 건드리지 않는다는 데 있다. 그래서 turn 과 이어지는 모든 길(교체·합류·문맥 공유)을 끊고, 대화의
사본을 한 번 읽는 별도 호출로 둔다. 대가는 그 답이 대화에 없는 것을 모른다는 것이다 — 조회도 도구도 없다. 이 한계는
prompt 가 "대화에 없으면 없다고 말하라" 로 드러내고, 더 알아야 하면 본 대화에 물으면 된다. 남기지 않으므로 지울 것도,
맥락에서 뺄 것도, 화면과 맥락을 맞출 것도 없다 — 그 단순함이 이 기능을 싸게 둘 수 있게 한다.

## 4. 함의 / Consequences

- **`conversation.md`** — I12(대화의 상태를 바꾸지 않는다)와 §4 의 chat 창구 계약.
- **`quvibot.md`** — I9b(turn 과 무관하게 답한다)와 §4 의 wire 계약.
- **`ui_ux.md`** — §5 에 "대화 화면에만 있다" 를 I15·I7·I3·I4 로 적는다.
- **`web_integration.md`** — §4 에 web_quvi 의 중계(`POST /api/chat/sessions/{sessionId}/side-question`)와 QuviBot wire.
- **context** — seed prompt `side_question` 하나가 는다. node 배선 없음, pipelineTypes 없음.
- **code** — `SideQuestionService`(prompt·모델·호출), `SideQuestionTranscript`(대화 글과 상한), `Nl2sqlService.sideQuestion`
  (주인 확인·chat 대화 조립), `Nl2sqlWorkflowRegistry.runningTurn`(도는 turn 을 읽기만), QuviBot `Session` 의 wire 처리.
  새 table·설정 없음.

## 5. 의도된 비대칭 / 예외

- **chat 은 지난 답의 치환본을 읽는다.** 사람은 원문을 봤지만, 가린 값을 이 호출로 LLM 에 다시 내보내지 않는다 — 다음
  turn 이 읽는 것과 같은 글이다. 표의 값도 싣지 않는다 — 답 글에 있는 것만이다.
- **QuviBot 은 도구 결과까지 읽고 chat 은 질문·답만 읽는다.** 운영자 화면은 도구 카드를 보이고, 그 문맥이 그대로 그 접속의
  대화다. chat 의 사람에게 보인 것은 답이다.
- **한 번에 하나는 QuviBot 접속만 서버가 센다.** chat 은 화면이 하나씩 보내고 서버는 세지 않는다 — HTTP 호출이라 접속에
  매인 상태가 없다.

## Appendix

### 미결

- 실제로 얼마나 쓰이고 무엇을 묻는지 — 남기지 않으므로 trace·Audit Log 에 없다. 로그 한 줄로 셀 수 있는지가 먼저다.
- 답이 표를 다룰 수 있어야 하는지(지금은 글만).
