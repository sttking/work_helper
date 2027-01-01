# 로컬 실행 (개인 quvi 포크)

이 폴더는 `quvi/` 포크를 이 PC 에서 혼자 돌리기 위한 것이다. 원본 quvi 배포·DB 와는 아무 관계가 없다.

## 구성
| 것 | 어디 | 비고 |
|---|---|---|
| PostgreSQL 16 | Docker 컨테이너 `quvi-postgres`, `127.0.0.1:15432`, db/user `quvi` | 볼륨 `quvi-pgdata` |
| quvi-data | `run-data.ps1` → http://localhost:8199 | 처음 한 번 꼭 띄운다(스키마 생성). 그 뒤엔 데이터 도구가 필요할 때만 |
| quring-agent | `run-agent.ps1` → http://localhost:8020 | 대화 엔진 |
| quring-web | `run-web.ps1` → http://localhost:8030 | 브라우저는 이 주소만 연다 |
| knowledge-mcp | `..\knowledge-mcp\run.ps1` → http://127.0.0.1:8040/mcp | 내 git 저장소를 읽는 MCP 서버 |

비밀값은 `.env.local`(git 제외)에 있다: at-rest 키, 첫 관리자 계정(`admin`)의 초기 비밀번호.

## 순서
1. Docker Desktop 실행 → `docker start quvi-postgres`
2. 빌드: `.\build.ps1` (전부) 또는 `.\build.ps1 agent|web|data`
3. 터미널 셋에서 각각 `.\run-data.ps1`, `.\run-agent.ps1`, `.\run-web.ps1` (data 가 다 뜬 뒤 agent)
4. 브라우저 http://localhost:8030 → `admin` / `.env.local` 의 비밀번호 → 첫 로그인에서 비밀번호 변경
5. Settings → LLM 에 공급자(claude / gpt …)와 모델 등록 (키는 화면에서만 입력)
6. knowledge-mcp 를 띄우고, 대화에서 "내 MCP 서버 등록: 이름 knowledge, 주소 http://127.0.0.1:8040/mcp" 로 붙인다

## 이 포크가 원본과 다른 점
- `QUVI_AGENT_SINGLE_USER=true`: 쓸 수 있는 계정이면 모든 `quring.*` 권한을 가진 것으로 본다 (`Permissions.holds`)
- `QUVI_AGENT_MCP_ALLOW_LOOPBACK=true`: 같은 PC(127.0.0.1) 의 MCP 서버 등록을 받는다 (`McpServerRegistrations`, `PersonalRoutes`, `PersonalMcpServers`)
- quvi-web 프론트: Windows 대소문자 충돌 때문에 `host/ToolFrame.tsx`→`ToolFrameView.tsx`, `shell/WorkPane.tsx`→`WorkPaneView.tsx`
- 둘 다 env 를 비우면 원본 동작으로 돌아간다.
