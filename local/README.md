# 로컬 실행 (개인 quvi 포크)

이 폴더는 `quvi/` 포크를 이 PC 에서 혼자 돌리기 위한 것이다. 원본 quvi 배포·DB 와는 아무 관계가 없다.
처음부터 끝까지의 설치 순서는 저장소 루트의 `SETUP.md` 에 있다.

## 구성
| 것 | 어디 | 비고 |
|---|---|---|
| PostgreSQL 16 | Docker 컨테이너 `quvi-postgres`, `127.0.0.1:15432`, db/user `quvi` | 볼륨 `quvi-pgdata`. 시험용 `sample` DB(customers·orders)도 여기 |
| quvi-data | `run-data.ps1` → http://localhost:8199 | 데이터 서버: 내 DB 연결, SQL, Data Endpoint. 루트(`/`)에 선다 (원본은 `/v3`) |
| quring-agent | `run-agent.ps1` → http://localhost:8020 | 대화 엔진 |
| quring-web | `run-web.ps1` → http://localhost:8030 | 브라우저는 이 주소만 연다 |
| knowledge-mcp | `..\knowledge-mcp\run.ps1` → http://127.0.0.1:8040/mcp | 내 git 저장소를 읽는 MCP 서버 |
| llm-bridge | `..\llm-bridge\run.ps1` → http://127.0.0.1:8050/v1/messages | LLM 키가 없는 동안 Claude Code 가 대신 답하는 가짜 Anthropic API |

비밀값은 `.env.local`(git 제외)에 있다: at-rest 키, 첫 관리자 계정(`admin`)의 초기 비밀번호, DB 비밀번호,
그리고 첫 로그인 뒤 바뀐 관리자 비밀번호(`QUVI_ADMIN_PASSWORD`, `setup_quring.py` 가 적는다).

## 순서
1. Docker Desktop 실행 → `docker start quvi-postgres`
2. 빌드: `.\build.ps1` (전부) 또는 `.\build.ps1 agent|web|data`
3. `.\start.ps1` — 다섯 창(bridge, knowledge, data, agent, web)을 띄운다. `-NoData`, `-NoBridge` 로 뺄 수 있다
4. LLM 등록: `cd ..\llm-bridge; python setup_quring.py` (브리지) 또는 진짜 키로 `python setup_quring.py --url https://api.anthropic.com/v1/messages --api-key-env ANTHROPIC_API_KEY --name anthropic`
5. 내 DB 연결: `python setup_data.py connect --universe my-data --db-type POSTGRESQL --host … --db-password-env <키>` → `python setup_data.py import`
6. 브라우저 http://localhost:8030 → `admin` / `.env.local` 의 `QUVI_ADMIN_PASSWORD`
7. 대화창에서 MCP 서버 두 개를 붙인다 (각각 확인 카드 승인):
   - "내 MCP 서버 등록해줘. 이름 knowledge, 주소 http://127.0.0.1:8040/mcp, 인증 없음"
   - "배포 MCP 서버로 quvi-data 를 등록해줘. 이름 quvi-data, 주소 http://localhost:8199/mcp/data, 쓰기 전에 서버가 묻는 옵션 켜줘"

## 이 포크가 원본과 다른 점
- `QUVI_AGENT_SINGLE_USER=true`: 쓸 수 있는 계정이면 모든 `quring.*` 권한을 가진 것으로 본다 (`Permissions.holds`)
- `QUVI_AGENT_MCP_ALLOW_LOOPBACK=true`: 같은 PC(127.0.0.1) 의 MCP 서버 등록을 받는다 (`McpServerRegistrations`, `PersonalRoutes`, `PersonalMcpServers`)
- `SERVER_SERVLET_CONTEXT_PATH=/`: quvi-data 가 `/v3` 가 아니라 루트에 선다 — MCP 주소(`<base>/mcp/data`)와 실제 경로가 맞아 앞단 프록시가 필요 없다
- `QUVI_OAUTH_TRUSTED_ISSUER_*`: quring-agent 가 찍는 사람별 JWT 를 quvi-data 가 믿는다 (발급자 = `QUVI_AGENT_ISSUER_URL`, 키 = agent 의 `/oauth/jwks`, 사람 = `sub`)
- `DataEndpointRows.isListTool`: quvi-data 가 인자 없는 도구에도 `"required": []` 를 실어 WriteFile 의 `endpoints` 가 서지 않던 것을 빈 목록도 없는 것으로 본다 (Data Endpoint 행을 HTML 보고서에 끼우는 길)
- `skills/canvas_reports.md`: Data Endpoint 없이 문서·지식(git 저장소)에서 읽은 것으로 보고서를 그리는 절차(1b)를 더했다
- quvi-web 프론트: Windows 대소문자 충돌 때문에 `host/ToolFrame.tsx`→`ToolFrameView.tsx`, `shell/WorkPane.tsx`→`WorkPaneView.tsx`
- env 를 비우면(SINGLE_USER·ALLOW_LOOPBACK) 원본 동작으로 돌아간다.

## 스크립트
| 스크립트 | 하는 일 |
|---|---|
| `build.ps1 [data|agent|web]` | 빌드 |
| `start.ps1 [-NoData] [-NoBridge] [-Hidden]` | 창으로(또는 숨겨서) 띄운다. `.env.local` 의 `QUVI_PG_CONTAINER` 컨테이너를 먼저 켠다 |
| `stop.ps1` | 8020·8030·8199·8040·8050 의 java/python 만 끈다 |
| `install-autostart.ps1 [-WithBridge] [-Remove]` | PC 시작 때 `start.ps1 -Hidden` 을 돌리는 예약 작업 (관리자) |
| `db-dump.ps1` | quvi 자체 DB 를 `.dump` 로 (다른 PC 로 옮길 때) |

`.env.local` 로 바꾸는 값: `QUVI_DB_URL`(quvi 자체 DB), `QUVI_PUBLIC_URL`(브라우저 주소, https 면 secure 쿠키), `QUVI_PG_CONTAINER`, `MAVEN_HOME`, `QUVI_AGENT_XMX`, `QUVI_DATA_XMX`.

## 알아 둘 것
- `.ps1` 은 UTF-8 **BOM** 으로 저장한다 (PowerShell 5.1 이 한글 주석을 잘못 읽는다).
- PC 가 절전에 들어가면 돌던 턴이 시간 초과로 끝난다. 깨운 뒤 같은 대화에서 "계속 진행해줘" 라고 하면 이어진다.
- 메모리: agent 1g, web 384m, data 1g (SerialGC). `QUVI_AGENT_XMX`, `QUVI_DATA_XMX` 로 바꾼다.
