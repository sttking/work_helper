# 나만의 비서 에이전트 — 새 PC(다른 회사)에서 처음부터 띄우기

> 켜 두는 서버 PC 에 올려 밖에서 쓰려면 더 자세한 `SERVER_SETUP.md` 를 본다 (기존 PostgreSQL 컨테이너 재사용, Tailscale Funnel, 자동 시작, 데이터 옮기기).

quvi(quring) 포크 위에 만든 개인용 에이전트다. 내 git 저장소를 읽어 답하고, 내 DB 에 SQL 을 쏴서 답과 보고서(Canvas)를 만든다.
한 사람만 쓰는 전제라 권한·그룹은 모두 열려 있다. 원본 quvi 배포나 그 DB 와는 어떤 연결도 없다.

## 0. 준비물 (Windows)
| 것 | 버전 | 확인 |
|---|---|---|
| JDK | 17 (Temurin) | `java -version`, `JAVA_HOME` |
| Maven | 3.9+ | `mvn -v` |
| Node | 20+ | `node -v` (quring-web 화면 번들) |
| Python | 3.10+ | `python --version` (knowledge-mcp, llm-bridge) |
| Git | 2.x | `git --version` |
| Docker Desktop | 아무 버전 | PostgreSQL 컨테이너 하나만 쓴다 |

`local/env.ps1` 위쪽의 Maven·Git 경로를 이 PC 에 맞게 고친다.

## 1. 저장소와 DB
```powershell
git clone <이 저장소> C:\project\work_helper
cd C:\project\work_helper
docker run -d --name quvi-postgres -p 127.0.0.1:15432:5432 -e POSTGRES_USER=quvi -e POSTGRES_PASSWORD=<DB비번> -e POSTGRES_DB=quvi -v quvi-pgdata:/var/lib/postgresql/data postgres:16-alpine
```
`local\.env.local` 을 만든다 (git 제외):
```
QUVI_AT_REST_KEY=<base64 32바이트: python -c "import os,base64;print(base64.b64encode(os.urandom(32)).decode())">
QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID=admin
QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD=<첫 비밀번호>
DB_USERNAME=quvi
DB_PASSWORD=<DB비번>
```

## 2. 빌드와 실행
```powershell
.\local\build.ps1                 # 세 모듈 (처음엔 10분쯤)
cd knowledge-mcp; python -m venv .venv; .venv\Scripts\pip install -r requirements.txt; cd ..
.\local\start.ps1                 # bridge · knowledge · data · agent · web 창 다섯 개
```
첫 실행에서 quvi-data 가 DB 스키마를 만든다(몇 분). `http://localhost:8199/health/ready` 가 200 이면 끝.

## 3. LLM 연결
- 키가 있으면: `cd llm-bridge; $env:ANTHROPIC_API_KEY="<키>"; python setup_quring.py --url https://api.anthropic.com/v1/messages --api-key-env ANTHROPIC_API_KEY --name anthropic`
- 키가 없으면: `python setup_quring.py` — Claude Code 가 대신 답하는 브리지를 등록한다 (`llm-bridge/README.md`)

이 명령이 첫 로그인의 비밀번호 변경까지 처리하고 새 비밀번호를 `.env.local` 의 `QUVI_ADMIN_PASSWORD` 로 적는다.

## 4. 내 지식과 내 DB 붙이기
1. git 저장소: `knowledge-mcp\repos.json` 에 적거나(`url` 또는 `path`), 대화에서 "knowledge 에 저장소 추가: …"
2. DB: `cd llm-bridge; python setup_data.py connect --universe my-data --db-type POSTGRESQL --host <호스트> --port <포트> --database <db> --schema public --db-user <user> --db-password-env <비번이 든 env 이름>` → `python setup_data.py import`
   (MySQL·MariaDB·MSSQL·Oracle·Snowflake·ClickHouse·DuckDB 도 같은 식. `python setup_data.py db-types`)
3. 브라우저 http://localhost:8030 에 `admin` 으로 로그인하고 대화창에서 MCP 서버 둘을 붙인다 (확인 카드 승인):
   - "내 MCP 서버 등록해줘. 이름 knowledge, 주소 http://127.0.0.1:8040/mcp, 인증 없음"
   - "배포 MCP 서버로 quvi-data 를 등록해줘. 이름 quvi-data, 주소 http://localhost:8199/mcp/data, 쓰기 전에 서버가 묻는 옵션 켜줘"

## 5. 써 보기
- "내 저장소에서 배포 절차 찾아서 요약해줘" → `my_knowledge__search`/`read_file` 로 읽고 출처(repo:path)를 단다
- "지역별 주문 금액 합계 알려줘" → `ListTables`→`GetTableSchema`→`ExecuteSql`→`MakeDataResponse` (숫자는 서버가 채운다)
- "이 데이터로 보고서를 Canvas 에 만들어줘" → Data Endpoint 등록 → HTML 작성 → `WriteFile(endpoints)` → Canvas. 저장하면 앱이 된다
- 트리거("매일 아침 9시에 …"), 공지(Settings 의 announcements), 내 MCP 서버·스킬 등록은 원본 quring 그대로다

## 6. 자주 막히는 곳
| 증상 | 까닭·해법 |
|---|---|
| `.ps1` 이 "string is missing the terminator" | 파일을 UTF-8 **BOM** 으로 저장 |
| MCP 등록 카드에서 `metadataUnreadable` | quvi-data 가 루트에 서는지(`SERVER_SERVLET_CONTEXT_PATH=/`), `QUVI_PUBLIC_BASE_URL` 이 실제 주소인지 |
| quvi-data 로그 `external issuer token rejected: iss` | `QUVI_OAUTH_TRUSTED_ISSUER_URL` 이 `QUVI_AGENT_ISSUER_URL`(web 주소)과 같아야 한다 |
| 답이 "(llm-bridge) 답이 제 시간에 오지 않았습니다" | 브리지 모드에서 Claude Code 가 `bridge.py wait` 로 보고 있지 않았다. 같은 대화에서 "계속 진행해줘" |
| 빌드에서 jar rename 실패 | 그 모듈이 돌고 있다. 창을 닫고 다시 빌드 |
| 메모리 부족 | `QUVI_AGENT_XMX`/`QUVI_DATA_XMX` 를 줄이거나 `start.ps1 -NoData` |
