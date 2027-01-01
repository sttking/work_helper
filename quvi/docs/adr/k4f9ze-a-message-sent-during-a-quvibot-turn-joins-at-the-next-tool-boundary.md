# k4f9ze. 돌고 있는 QuviBot turn 에 말을 보태면 다음 도구 사이에 합류한다 — Decision Record

> Date: 2026-10-22
> 영향 도메인: quvibot, conversation, nl2sql_runtime, mcp_server_forward
> 관계: q-play 대화의 같은 결정(`daquv-core/q-play` ADR 0154 (3))을 QuviBot console 로 옮긴다. Claude Agent SDK 의
>   streaming input 이 말을 대기열에 두고 순서대로 처리하는 것과 같은 모양이다.

## 1. 맥락 / Context

QuviBot console 은 turn 이 도는 동안 입력창을 잠갔다. 운영자가 도구를 여럿 부르는 긴 turn(RunTest 등)을 보다가
"그건 orders 만 봐" 같은 한마디를 보태려면 turn 을 취소(ESC)하고 다시 써야 했다. 서버도 turn 동안 wire 를 읽는
스레드(취소 감시)가 Cancel·Disconnect·session 전환만 보고 나머지 Input 은 흘려 버렸다 — 화면이 풀려도 말이 소리 없이
사라졌을 것이다.

q-play 대화는 이미 Claude Agent SDK 의 streaming input 으로 이 문제를 풀었다: 돌고 있는 turn 에 보낸 말은 다음 도구
경계에 합류하고 그 turn 의 답 하나가 두 말에 모두 답한다. QuviBot 의 agent loop 도 node(LLM 한 번 + 그 도구 호출)
단위로 도는 loop 라 같은 경계가 이미 있다 — 취소가 보존하는 checkpoint 가 찍히는 자리다.

## 2. 결정 / Decision

처리 중에도 입력창은 열려 있고, 보낸 말은 **다음 node 경계에 합류**한다.

- 말은 turn 의 우편함에 쌓이고, loop 가 도구를 부른 node 가 끝날 때 비워 다음 LLM 호출 전에 대화에 user 메시지로
  싣는다. 답으로 끝나는 node 에서는 비우지 않는다.
- turn 이 말을 가져가지 못한 채 끝나면 맨 앞 말이 제 turn 의 입력이 되고 나머지는 그 turn 에서 다시 합류를 기다린다
  (SDK 의 순차 처리).
- 합류하지 못한 말은 취소 때 **입력창으로 돌아온다** — 버리지도, 몰래 실행하지도 않는다.
- 화면은 보낸 말을 대화에 바로 올리지 않고 입력창 위 대기 줄에 둔다. agent 가 받으면 대화의 그 자리로 옮긴다.
  화면 기록도 받힌 자리(도구 카드 사이)에 남겨, 다시 열었을 때 순서가 같다.
- 슬래시 명령과 Alchemist 는 대상이 아니다 — turn 을 멈춘 뒤에 보낸다.

**chat 화면으로 확장한다.** 같은 모양을 web_quvi chat 의 turn 에도 둔다. chat 은 `conversation.md` I7(새 발화 = 도는 turn
취소)이 서버 정책이라, 합류는 **명시적 호출**(`POST /sessions/{id}/steer`)로 따로 둔다 — 화면이 "도는 중 보내기"일 때만
부르고 중단은 지금처럼 Stop 이다. 합류 자리는 조회 agent 의 반복 경계(도구를 부른 회차 뒤, 다음 LLM 호출 전)다. 조회가
이미 성공했어도 보탠 말이 있으면 끝내지 않고 한 번 더 돈다. 우편함은 turn 의 상태에 두고(영속하지 않는다 — 합류한 말은
대화 메시지로 영속된다), 종단마다 닫아 합류한/못한 말을 응답에 싣는다. 화면은 못 가져간 말을 새 turn 으로 보내고, 중단이면
입력창으로 돌린다.

**외부 API 와 MCP 로도 연다.** 보태기는 화면의 기능이 아니라 agent turn 의 정책이라 표면마다 같아야 한다. 외부 API 는
같은 `POST /sessions/{id}/steer` 와 응답의 `steer{taken, untaken}` 을 계약으로 삼는다(`nl2sql_runtime.md` §4). MCP 데이터
표면은 session 대신 맡긴 질문의 `workflowId` 를 받는 `AddToAnswer` 를 둔다 — `GetAnswer`·`CancelAnswer` 와 같은 소유 규칙과
`AskData` 의 Tool Policy 를 따르고, 받을 수 없으면 오류가 아니라 `accepted: false` 다(`mcp_server_forward.md` I-D12). 두
표면 모두 새 질문은 그대로 cancel-and-replace 이고, 못 가져간 말을 다시 보내는 것은 호출자의 몫이다. chat 의 Orchestrator 는
`AddToAnswer` 를 모델에게 내지 않는다 — 모델은 `WORKING` 인 질문을 보지 못하고, chat 사용자의 보태기는 화면이 session 에 보낸다.

**Orchestrator turn(`OrchestratorLoop`)은 여전히 이 결정 밖이다.** 회차 경계의 checkpoint 가 없어 합류한 말을 취소 뒤에도
보존하려면 보존부터 정해야 하고, 기본 off 인 선택 node 라 그 비용을 지금 치를 이유가 없다.

버린 접근: (a) 말을 보낸 즉시 turn 을 취소하고 새 turn 으로 돌리기 — 긴 turn 의 진행(RunTest 등)을 잃는다.
(b) 대화에 즉시 올리고 도구 카드는 그 아래에 이어 그리기 — 실제로 받힌 자리와 화면 기록의 자리가 갈린다.

## 3. 근거 / Why

도구 경계 밖에서 말을 끼우면 tool_call 과 결과의 짝이 끊긴다 — 경계는 이미 그 짝이 완결된 유일한 자리다. 그 자리가
checkpoint 자리이기도 해서, 합류한 말은 취소가 와도 모델이 받은 대로 보존본에 든다(I9). 취소 때 돌려주는 것은 SDK 문서가
정하지 않은 자리라 이쪽이 고른 것이다 — 모델이 한 번도 보지 않은 말을 turn 이 멈춘 뒤 몰래 실행하면 취소한 사람이 놀란다.

## 4. 함의 / Consequences

- **`quvibot.md`** — I9a. 화면 기록의 user 칸은 turn 의 첫 말에 한정되지 않는다.
- **`conversation.md`** — I7 에 "호출자가 명시한 보태기" 예외. 명시 없는 새 발화는 그대로 cancel-and-replace. I6 의 history 는
  합류한 말을 그 turn 의 질문 뒤에 싣는다.
- **`nl2sql_runtime.md`** — §4 "도는 turn 에 보태기"가 외부 API 계약이다.
- **`mcp_server_forward.md`** — I-D12 `AddToAnswer`.
- **`trace.md`** — I1. 합류한 말은 Workflow 를 새로 만들지 않는다.

## 5. 의도된 비대칭 / 예외 (선택)

- chat 은 첨부를 보태는 말에 싣지 않는다 — 글만 받고, 파일은 답이 끝난 뒤 보낸다. 보고서 작업·편집 중과 화면에서 떨어진 turn 에는
  보탤 수 없다. 합류를 알리는 frame(`steer_taken`)은 WebSocket 모드에만 있고, HTTP 모드는 응답의 `steer.taken` 으로 한꺼번에 안다.

- 첨부는 q-play 처럼 작업 공간에 두는 같은 길로 간다. 취소로 돌아온 말에서는 글만 입력창에 돌아오고 칩은 돌아오지
  않는다(파일은 작업 공간에 남는다).

## Appendix

### Changelog
- **2026-10-22** — 신규 작성.
- **2026-10-23** — 외부 API·MCP(`AddToAnswer`)로 확장. Orchestrator turn 은 계속 범위 밖.
