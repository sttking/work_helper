# 0jkuwi. quvi 계정은 한 사람이 쓴다 — 함께 일하는 사람은 계정이 아니라 Universe 를 나눠 쓴다 — Decision Record

> Date: 2026-10-16
> 영향 도메인: sl_version(「공유 방식」), quvibot(§5 운영자 channel pointer), mcp_server_forward(I2)

## 1. 맥락 / Context

daquv-core/quvi#2027. "지금 어느 branch 에서 일하나" 는 **계정 단위로 하나** 기억된다 — 웹·QuviBot 은
`quvibot:<userId>:<universeId>`, MCP 는 `mcp:<userId>:<universeId>` channel pointer 다(`quvibot.md` §5,
`mcp_server_forward.md` I2). 웹 admin 화면의 version 줄과 Semantic Layer 화면은 이 pointer 를 읽어 작업
branch 로 쓰고, 그 줄에서 고르면 pointer 를 옮긴다. MCP session 의 pin 은 pointer 의 사본이라 재접속마다
그 순간의 pointer 로 다시 덮인다.

고객사 프로젝트 계정(`qv_<고객사>` 꼴)은 프로젝트 인원이 같이 써 왔다. 그래서 한 사람의
branch 전환이 같은 계정의 다른 사람에게 말없이 번졌다 — 다음 재접속·화면 새로 고침에 남의 branch 로
붙고, 그 뒤의 편집·Test 실행이 남의 branch 에 떨어진다. 웹 pointer 시효(1시간)는 sliding 이라 같은 계정의
누군가가 일하는 동안 끝나지 않는다. branch 목록에서도 모두 같은 계정이 만든 것으로 보여 누구 것인지
가를 수 없었다. 2026-10-16 한 고객사 계정에서 재현됐고, 몇몇 고객사는 이를 사람이 기억해야 하는 운영 규칙으로
막고 있었다.

## 2. 결정 / Decision

**quvi 계정은 한 사람이 쓴다. 같은 Semantic Layer 를 여럿이 다루면 사람마다 계정을 두고 같은 Universe 에
배정한다.** 코드는 바꾸지 않는다 — pointer 는 지금처럼 `(계정, Universe)` key 이고, 계정이 사람 하나이므로
pointer 도 사람 하나의 것이 된다.

- 같은 Universe 의 계정들은 branch 를 그대로 함께 쓴다 — branch 는 Universe 에 속하고, 전환은 같은 Universe 인지만
  본다. 남의 branch 를 이어서 편집하려면 그 branch 로 명시 전환한다.
- branch·commit·PR 을 만든 사람이 계정 이름으로 남고 version 화면에 보인다.

버린 안:
- **pointer key 에 사람 식별자를 더한다** (MCP `initialize` 에 `X-Quvi-Actor` 같은 값을 받아
  `mcp:<userId>:<universeId>:<actor>`). 사람을 아는 MCP client 에서는 계정 발급 없이 갈라 주지만, 웹 로그인은
  계정 단위라 사람을 가를 값이 없어 웹·Semantic Layer 화면·agent-test 가 그대로 남는다. 웹까지 풀려면 결국 계정을
  나누거나 웹 로그인에 사람 식별을 더해야 하고, 그 사이 편집자는 계정이 아닌 별도 식별자로만 남는다.
- **pointer 를 MCP session 단위로 나눈다.** 재접속마다 직전 branch 를 잃고 main 에서 새로 fork 하던 회귀
  (ADR 0051)가 돌아온다. 웹도 session id 가 첫 turn 에 lazy 발급이라 다른 화면이 따라갈 값이 없다.

## 3. 근거 / Why

원인은 pointer 의 key 가 아니라 "계정 = 사람" 전제가 깨진 데 있다. pointer 가 계정에 하나인 것은 재접속에도
변하지 않으면서 사람을 가르는 값이 계정뿐이기 때문이고, 그 전제가 서면 웹과 MCP 가 한 번에 풀린다. 사람 식별자
안은 MCP 쪽 하나만 닫고 화면 전체를 남긴다 — 화면 쪽 영향이 더 넓다(#2027 원인 정리).
값은 운영 비용이다: 사람 × 프로젝트만큼 계정 발급·Universe 배정·password 관리가 늘고, 고객사 서버(air-gap 포함)
에서도 같은 일을 반복한다. 계정 발급은 이미 명단 sheet(`auth_and_roles.md` I12)·Signup Code(I10) 경로가 있어
이 비용이 코드 변경과 그것이 남기는 웹 미해결보다 작다고 본다. 한 고객사는 2026-07 같은 원인(공용 계정의 설정이 곧
전역 상태)으로 도메인 담당자별 계정으로 나눴다.

## 4. 함의 / Consequences

- **`sl_version.md`** — 「공유 방식」에 "여럿이 같은 SL 을 다루는 단위는 같은 Universe 를 가리키는 서로 다른
  계정" 을 적는다.
- **`quvibot.md`** §5 · **`mcp_server_forward.md`** I2 — channel pointer 가 계정 단위라는 것과, 그래서 계정을
  여럿이 쓰면 pointer 가 서로를 끈다는 전제를 적는다. 동작은 바뀌지 않는다.
- 공용 계정을 쓰는 배포는 사람별 계정으로 옮긴다 — 운영 일이라 이 repo 가 정하지 않는다.

## 5. 의도된 비대칭 / 예외

- **같은 사람이 MCP 대화 둘, 또는 웹 화면 둘을 동시에 열어 서로 다른 branch 로 일하면 둘이 한 pointer 를
  쓴다.** 범위가 한 사람으로 줄 뿐 성질은 지금과 같다 — 마지막 명시 선택이 이긴다(`quvibot.md` §5). MCP 대화
  (`mcp:`)와 웹 화면(`quvibot:`)은 pointer 가 따로라 서로를 끌지 않는다.
- **위임 행위자(virtual user)는 이 결정 밖이다.** `X-Quvi-User-Id` 로 상류가 대신하는 사람(`auth_and_roles.md` §5)은
  NL2SQL 질의자라 branch 를 고르지 않는다.

## Appendix

### Changelog
- **2026-10-16** — 신규 작성. daquv-core/quvi#2027.
