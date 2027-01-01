# 서버 PC 에 나만의 비서 에이전트를 올려 계속 돌리기 (Windows, 아주 자세한 판)

이 문서는 **이미 PostgreSQL 컨테이너(내 업무 DB `my`)와 Tailscale 이 돌아가는 Windows PC** 에 이 저장소의 에이전트를 올려,
그 PC 를 켜 두는 동안 어느 기기에서든 `https://<그 PC 이름>.<tailnet>.ts.net` 으로 들어와 쓰는 것을 목표로 한다.
지금 개발 PC 에서 돌고 있는 구성을 **그대로** 옮기는 방식이라(JDK 위에서 jar 를 직접 실행), 새로 만드는 것은 없다.

읽는 순서대로 하면 된다. 각 장 끝의 **확인** 이 통과해야 다음 장으로 간다. 명령은 모두 PowerShell 이다.

---

## 0. 전체 그림

```
 어느 기기의 브라우저 ──https──▶ Tailscale Funnel ──▶ quring-web :8030  (화면)
                                                        │  /api/** 프록시
                                                        ▼
                                                   quring-agent :8020 (대화 엔진, LLM 호출, 도구)
                                                    │            │
                      ┌─────────────────────────────┘            └─────────────┐
                      ▼                                                        ▼
            quvi-data :8199 (내 DB 에 SQL, Data Endpoint, 보고서 자료)     knowledge-mcp :8040 (내 git 저장소 읽기·쓰기)
                      │
                      ▼
        PostgreSQL 컨테이너 :5435 ── DB `my`(업무 데이터, 읽기 전용 계정 my_reader)
                                  └─ DB `my_meta`(에이전트 자체 저장소: 계정·대화·설정·Semantic Layer)
```

| 구성 요소 | 포트 | 무엇 | 밖에 여나 |
|---|---|---|---|
| quring-web | 8030 | 브라우저 화면. 브라우저는 이것만 연다 | **이것만** (Funnel) |
| quring-agent | 8020 | 대화 엔진 | 아니오 |
| quvi-data | 8199 | 데이터 서버 (SQL·Data Endpoint) | 아니오 |
| knowledge-mcp | 8040 | 내 git 저장소 MCP 서버 (Python) | 아니오 |
| llm-bridge | 8050 | LLM 키가 없을 때 Claude Code 가 대신 답하는 가짜 API (선택) | 아니오 |
| PostgreSQL | 5435 | 이미 있는 컨테이너. `my` 와 `my_meta` 두 DB | 아니오 (Tailscale 대역만) |

메모리: agent 1g + data 1g + web 0.4g + knowledge 0.2g + PostgreSQL ≈ **3.5GB**. PC 에 8GB 이상 있으면 된다.

---

## 1. 서버 PC 준비

### 1-1. 절전 끄기 (자면 에이전트가 멈춘다)
관리자 PowerShell:
```powershell
powercfg /change standby-timeout-ac 0
powercfg /change hibernate-timeout-ac 0
powercfg /change monitor-timeout-ac 10      # 화면만 끈다
powercfg /hibernate off
```
노트북이면 **설정 → 시스템 → 전원 → 덮개를 닫을 때 → 아무 것도 안 함** 으로 바꾼다.

### 1-2. 이미 있는 것 확인
```powershell
docker ps --format '{{.Names}}  {{.Image}}  {{.Ports}}'     # PostgreSQL 컨테이너 이름과 5435 확인
tailscale status | Select-Object -First 3                    # 이 PC 의 Tailscale 이름·IP
tailscale ip -4
```
컨테이너 이름(예: `my-db-postgres-1`)을 적어 둔다. 5장에서 쓴다.

### 1-3. Docker Desktop 자동 시작
Docker Desktop → 설정(톱니) → General → **Start Docker Desktop when you sign in** 켬.
PC 가 켜질 때 DB 컨테이너가 먼저 떠야 에이전트가 붙는다. 컨테이너 자체는 `restart: unless-stopped`(compose) 또는
`docker update --restart unless-stopped <컨테이너>` 로 해 둔다.

**확인**: `docker ps` 에 PostgreSQL 컨테이너가 있고 `tailscale status` 가 이 PC 를 보인다.

---

## 2. 프로그램 설치

관리자 PowerShell 에서 차례로. `winget` 이 없으면 Microsoft Store 에서 "앱 설치 관리자" 를 먼저 설치한다.

```powershell
winget install --id EclipseAdoptium.Temurin.17.JDK -e      # Java 17
winget install --id Git.Git -e                              # Git
winget install --id OpenJS.NodeJS.LTS -e                    # Node 20 LTS (화면 번들 빌드)
winget install --id Python.Python.3.12 -e                   # Python 3.12 (knowledge-mcp, 설정 스크립트)
winget install --id GitHub.cli -e                           # GitHub 로그인용 (비공개 저장소를 읽을 때)
```
Maven 은 winget 판이 불안정해 zip 으로 둔다:
```powershell
New-Item -ItemType Directory -Force C:\tools | Out-Null
Invoke-WebRequest https://dlcdn.apache.org/maven/maven-3/3.9.16/binaries/apache-maven-3.9.16-bin.zip -OutFile C:\tools\maven.zip
Expand-Archive C:\tools\maven.zip C:\tools -Force; Remove-Item C:\tools\maven.zip
```
(주소가 죽어 있으면 https://maven.apache.org/download.cgi 에서 "Binary zip archive" 를 받아 `C:\tools\apache-maven-3.9.16` 이 되게 푼다.
다른 버전이면 5장의 `.env.local` 에 `MAVEN_HOME=C:\tools\apache-maven-<버전>` 을 적는다.)

JAVA_HOME 을 시스템 변수로:
```powershell
$jdk = (Get-ChildItem "C:\Program Files\Eclipse Adoptium" -Directory | Where-Object Name -like "jdk-17*" | Select-Object -First 1).FullName
[Environment]::SetEnvironmentVariable("JAVA_HOME", $jdk, "Machine")
```
**새 PowerShell 창을 열고** 확인:
```powershell
java -version        # openjdk version "17.x"
& C:\tools\apache-maven-3.9.16\bin\mvn -v
node -v              # v20.x
python --version     # 3.12.x
git --version
```

---

## 3. 저장소 받기

개발 PC 에서 먼저 최신 커밋을 올려 둔다 (`git push origin main`). 그 다음 서버 PC 에서:
```powershell
New-Item -ItemType Directory -Force C:\project | Out-Null
git clone https://github.com/sttking/work_helper.git C:\project\work_helper
Set-Location C:\project\work_helper
```
폴더 구조:
```
C:\project\work_helper
 ├─ quvi\            에이전트 본체 (quvi-data · quvi-agent · quvi-web) — 개인 포크
 ├─ local\           이 PC 에서 띄우는 스크립트 (env.ps1, build.ps1, start.ps1, stop.ps1, install-autostart.ps1, db-dump.ps1)
 ├─ knowledge-mcp\   내 git 저장소를 읽고 쓰는 MCP 서버 (Python)
 ├─ llm-bridge\      LLM 등록·DB 연결 스크립트 (setup_quring.py, setup_data.py) + 브리지 서버
 ├─ my-db\           내 업무 DB 의 스키마·기본 데이터 (schema.sql, seed.sql)
 ├─ SETUP.md         개발 PC 기준 설치 순서
 └─ SERVER_SETUP.md  이 문서
```

---

## 4. DB 준비

에이전트는 DB 두 개를 쓴다. **둘 다 이미 있는 PostgreSQL 컨테이너 안에 둔다.**

| DB | 용도 | 계정 | 누가 만드나 |
|---|---|---|---|
| `my` | 내 업무 데이터 (질문·보고서 대상) | `my_reader` (읽기 전용) | `my-db/schema.sql` (이미 적용했으면 생략) |
| `my_meta` | 에이전트 자체 저장소 (계정·대화·설정·Semantic Layer) | `my_admin` | 첫 기동 때 quvi-data 가 표를 만든다 |

### 4-1. my_meta 가 있는지, 비어 있는지
```powershell
$c = "<컨테이너 이름>"          # 1-2 에서 적어 둔 것
$env:PGPASSWORD = "<my_admin 비밀번호>"
docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d postgres -Atc "select datname from pg_database where datname in ('my','my_meta')"
docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d my_meta -Atc "select count(*) from pg_tables where schemaname='public'"
```
- `my_meta` 가 없으면: `docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d postgres -c "create database my_meta"`
- 표 수가 0 이면 새로 시작하는 것이고, 개발 PC 의 데이터를 옮겨 오려면 **14장** 을 이 단계에서 한다(표가 생기기 전에 복원해야 한다).

### 4-2. 업무 DB `my` 의 표
개발 PC 에서 이미 `schema.sql`·`seed.sql` 을 적용했다면 그대로다. 새 DB 라면:
```powershell
docker cp .\my-db\schema.sql ${c}:/tmp/schema.sql
docker cp .\my-db\seed.sql   ${c}:/tmp/seed.sql
docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d my -v ON_ERROR_STOP=1 -f /tmp/schema.sql
docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d my -v ON_ERROR_STOP=1 -f /tmp/seed.sql
```
**확인**: `docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d my -Atc "select count(*) from projects"` 가 숫자를 낸다.

---

## 5. `.env.local` 쓰기 (비밀값과 이 PC 만의 값)

`C:\project\work_helper\local\.env.local` 을 만든다 (git 에 올라가지 않는다). 메모장으로 만들어도 되고 아래를 그대로 실행해도 된다.
```powershell
$atRest = python -c "import os,base64;print(base64.b64encode(os.urandom(32)).decode())"
@"
# ── 비밀값 (이 파일은 git 제외) ──
QUVI_AT_REST_KEY=$atRest
QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID=admin
QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD=<첫 관리자 임시 비밀번호, 8자 이상>
DB_USERNAME=my_admin
DB_PASSWORD=<my_admin 비밀번호>

# ── 이 PC 만의 값 ──
QUVI_DB_URL=jdbc:postgresql://127.0.0.1:5435/my_meta
QUVI_PG_CONTAINER=<컨테이너 이름>
# 밖에서 들어오게 연 뒤(12장) 이 줄의 주석을 풀고 실제 주소로 바꾼다
# QUVI_PUBLIC_URL=https://<pc이름>.<tailnet>.ts.net
"@ | Set-Content -Encoding utf8 .\local\.env.local
notepad .\local\.env.local      # <...> 자리를 채운다
```

| 키 | 뜻 | 주의 |
|---|---|---|
| `QUVI_AT_REST_KEY` | 저장되는 비밀(2차 인증, 서명 키, LLM 키)을 봉인하는 키. base64 32바이트 | **잃으면 봉인된 값을 못 연다.** 개발 PC 의 DB 를 옮겨 오면 **그 PC 의 값과 같아야** 한다 |
| `QUVI_AGENT_BOOTSTRAP_ADMIN_*` | 첫 관리자 계정. 첫 로그인에서 비밀번호를 바꾸게 된다 | DB 를 옮겨 오면 이미 계정이 있어 쓰이지 않는다 |
| `DB_USERNAME`/`DB_PASSWORD` | `my_meta` 에 붙는 계정 | 표를 만들 수 있어야 한다 → `my_admin` |
| `QUVI_DB_URL` | `my_meta` 의 JDBC 주소 | 같은 PC 의 컨테이너라 `127.0.0.1:5435` |
| `QUVI_PG_CONTAINER` | `start.ps1` 이 켜 주는 Docker 컨테이너 이름 | 컨테이너를 직접 관리하면 `none` |
| `QUVI_PUBLIC_URL` | 브라우저가 여는 주소. 로그인 토큰의 발급자(iss)라 **실제 주소와 같아야** 한다 | 12장에서 채운다. 그 전엔 `http://localhost:8030` |
| `MAVEN_HOME` | Maven 을 다른 곳에 풀었을 때만 | 기본 `C:\tools\apache-maven-3.9.16` |

개발 PC 에서 LLM·DB 를 이미 등록해 두고 DB 를 옮겨 오는 경우, 그 PC 의 `.env.local` 을 통째로 복사한 뒤 `QUVI_DB_URL`·`QUVI_PG_CONTAINER`·`DB_*` 세 가지만 고치는 편이 쉽다 (`QUVI_ADMIN_PASSWORD` 줄이 바뀐 관리자 비밀번호다).

---

## 6. 빌드 (처음 한 번, 10~20분)

```powershell
Set-Location C:\project\work_helper
.\local\build.ps1
```
- 화면 번들은 `npm ci` + `npm run build`, 세 모듈은 Maven 으로 jar 를 만든다. 인터넷이 필요하다(의존성 내려받기).
- `BUILD SUCCESS` 세 번이 나오면 끝. 결과: `quvi\quvi-data\target\quvi-4.0.0-SNAPSHOT.jar`, `quvi\quvi-agent\target\quvi-agent-4.0.0-SNAPSHOT.jar`, `quvi\quvi-web\target\quvi-web-4.0.0-SNAPSHOT.jar`
- 실패하면 맨 위 `[ERROR]` 한 줄을 본다. `Unable to rename … jar` 는 그 모듈이 이미 돌고 있다는 뜻 → `.\local\stop.ps1` 뒤 다시.

knowledge-mcp 의 Python 환경:
```powershell
Set-Location C:\project\work_helper\knowledge-mcp
python -m venv .venv
.\.venv\Scripts\pip install -r requirements.txt
Set-Location C:\project\work_helper
```

---

## 7. 첫 기동과 첫 로그인

```powershell
.\local\start.ps1 -NoBridge        # LLM 키를 쓸 것이면 -NoBridge, 브리지를 쓸 것이면 없이
```
창 네 개(knowledge, data, agent, web)가 뜬다. **처음은 quvi-data 가 `my_meta` 에 표 200여 개를 만들어 3~5분 걸린다.** 그 뒤 agent, web 이 선다.

확인 (새 PowerShell):
```powershell
Invoke-RestMethod http://localhost:8199/health/ready        # quvi-data
Invoke-WebRequest http://localhost:8020/oauth/jwks | Select-Object StatusCode    # agent 200
Invoke-WebRequest http://localhost:8030 | Select-Object StatusCode              # web 200
```
첫 로그인과 비밀번호 변경은 8장의 스크립트가 같이 해 준다. 브라우저로 먼저 들어가 보려면 http://localhost:8030 → `admin` / `.env.local` 의 임시 비밀번호.

안 뜨면: `local\logs\` (숨김 실행 때) 또는 그 창의 마지막 줄을 본다. 15장 표.

---

## 8. LLM 연결

### 8-A. 진짜 API 키 (서버로 쓸 때 권장)
```powershell
Set-Location C:\project\work_helper\llm-bridge
$env:ANTHROPIC_API_KEY = "<키>"          # 채팅창·문서에 키를 적지 말 것. 이 창에서만 산다
python setup_quring.py --name anthropic --url https://api.anthropic.com/v1/messages --api-key-env ANTHROPIC_API_KEY --model claude-opus-5-6
```
이 명령이 (1) admin 첫 로그인 + 비밀번호 변경(새 값을 `.env.local` 의 `QUVI_ADMIN_PASSWORD` 에 적는다), (2) 공급자·모델 등록, (3) 연결 테스트까지 한다.
마지막 줄이 `"ok": true` 면 된다. 키는 에이전트 DB 에 봉인돼 저장되고, 이후 이 환경 변수는 필요 없다.

OpenAI 계열을 쓰려면 브라우저 Settings → LLM 화면에서 공급자 종류 `gpt` 로 등록한다.

### 8-B. 브리지 (키가 아직 없을 때)
그 PC 에서 Claude Code 를 열어 두어야 답이 나온다. `start.ps1` 을 `-NoBridge` 없이 띄우고 `python setup_quring.py` (인자 없음). 쓰는 법은 `llm-bridge/README.md`.
키가 생기면 8-A 를 한 번 더 돌리면 공급자가 바뀐다.

---

## 9. 내 업무 DB 연결 (quvi-data)

**DB 를 옮겨 왔으면 이미 연결돼 있으니 건너뛴다** (DB Source 가 `100.112.126.97:5435` 로 적혀 있어도 그 PC 자신의 Tailscale 주소라 그대로 붙는다).

새로 시작하는 경우 (첫 DB 는 설치 흐름 `connect`):
```powershell
Set-Location C:\project\work_helper\llm-bridge
$env:READER_PASSWORD = "<my_reader 비밀번호>"
python setup_data.py connect --universe my-work --db-type POSTGRESQL --host 127.0.0.1 --port 5435 --database my --schema public --db-user my_reader --db-password-env READER_PASSWORD --test-only
python setup_data.py connect --universe my-work --db-type POSTGRESQL --host 127.0.0.1 --port 5435 --database my --schema public --db-user my_reader --db-password-env READER_PASSWORD
python setup_data.py tables
python setup_data.py import --note "내 업무 DB. projects(프로젝트) ← tasks·work_logs·meetings·expenses·metrics·reports. 보고서 질문은 뷰 v_project_progress·v_weekly_hours·v_monthly_expenses 를 먼저 본다. 금액은 원화."
```
두 번째 DB 부터는 `connect` 대신 `add` (같은 인자) 를 쓴다.

**확인**: `python setup_data.py state` 의 `"step": "done"`, `"tableCount": 11`.

---

## 10. 내 git 저장소 (knowledge-mcp)

### 10-1. GitHub 로그인 (비공개 저장소일 때)
```powershell
gh auth login          # GitHub.com → HTTPS → 브라우저로 로그인
gh auth setup-git      # git 이 gh 의 로그인으로 push/pull 하게
```
### 10-2. 저장소 등록
`knowledge-mcp\repos.json`:
```json
{
  "root": "repos",
  "repos": [
    { "name": "project", "url": "https://github.com/sttking/project.git", "branch": "main" },
    { "name": "work_helper", "path": "..", "branch": "main" }
  ]
}
```
- `url` 은 `knowledge-mcp\repos\<name>` 에 clone 된다. `path` 는 이미 있는 폴더를 그대로 읽는다.
- 저장한 뒤 knowledge 창을 닫고 `.\knowledge-mcp\run.ps1` 로 다시 띄우거나, 대화에서 "knowledge 동기화해줘" (sync 도구가 clone 한다).
- 대화에서 "knowledge 에 저장소 추가: 이름 notes, 주소 https://…" 라고 해도 된다.

### 10-3. 쓰기
`write_file` 도구가 있어 "이 문서를 project 저장소 docs/ 에 넣어줘" 라고 하면 파일을 쓰고 commit·push 한다. push 는 10-1 의 로그인으로 한다.

**확인**: `knowledge-mcp\repos\project\.git` 이 생겼다.

---

## 11. 대화창에서 MCP 서버 두 개 붙이기

**DB 를 옮겨 왔으면 이미 돼 있다.** 새로 시작하면 브라우저 http://localhost:8030 에 로그인해서 두 문장을 보내고, 각각 뜨는 카드에서 **실행** 을 누른다.
1. `내 MCP 서버 등록해줘. 이름 knowledge, 주소 http://127.0.0.1:8040/mcp, 인증 없음`
   → 도구가 `my_knowledge__search`, `my_knowledge__read_file`, `my_knowledge__write_file` … 로 붙는다. **계정마다** 따로 붙인다.
2. `배포 MCP 서버로 quvi-data 를 등록해줘. 이름 quvi-data, 주소 http://localhost:8199/mcp/data, 쓰기 전에 서버가 묻는 옵션 켜줘`
   → `ListTables`, `ExecuteSql`, `CreateDataEndpoint` … 가 붙는다. 배포 전체라 한 번이면 된다.

**확인**: "내 저장소 목록 보여줘" 와 "프로젝트별 진행률 알려줘" 가 답한다.

---

## 12. 밖에서 들어오기 — Tailscale Funnel

Funnel 은 이 PC 의 포트 하나를 **공개 인터넷에 HTTPS 로** 연다(공유기 설정 없음, 인증서 자동). 주소는 `https://<pc이름>.<tailnet>.ts.net`.
같은 tailnet 기기에서만 쓰려면 Funnel 대신 `serve` 를 쓴다(아래).

1. Tailscale 관리 콘솔(https://login.tailscale.com/admin) → **DNS → HTTPS Certificates** 켬.
2. 같은 콘솔 → **Access controls** 에 Funnel 허용 속성이 있어야 한다. 처음 `tailscale funnel` 을 치면 안내 링크가 나오니 그 링크에서 켠다.
3. 서버 PC:
   ```powershell
   tailscale funnel --bg 8030           # 443 → 로컬 8030 으로, 백그라운드·재부팅 후에도 유지
   tailscale funnel status              # https://<pc이름>.<tailnet>.ts.net (Funnel on) 이 보이면 됨
   ```
   tailnet 안에서만 열 때: `tailscale serve --bg 8030` (주소는 같고 밖에서는 안 보인다).
4. 그 주소를 `.env.local` 에 적는다: `QUVI_PUBLIC_URL=https://<pc이름>.<tailnet>.ts.net`
5. 다시 띄운다: `.\local\stop.ps1` → `.\local\start.ps1 -NoBridge`
   (`env.ps1` 이 이 값으로 로그인 토큰 발급자, quvi-data 의 신뢰 발급자, CORS, secure 쿠키를 함께 맞춘다.)
6. **다른 기기**(휴대폰 LTE 로도) 브라우저에서 그 주소를 연다 → 로그인 화면.

이 주소는 인터넷 누구나 닿는다. 그래서:
- 계정은 내 것 둘(`admin`, `jiwonbond`)뿐이고 비밀번호는 길게 둔다. 로그인 실패 제한은 quring 이 기본으로 건다.
- 2차 인증을 켠다: 로그인 뒤 오른쪽 위 계정 메뉴 → 2차 인증 (또는 대화에서 "2차 인증 켜줘" → 카드).
- 구글 로그인만 허용하는 길은 16장.

**확인**: 휴대폰에서 Wi-Fi 끄고 그 주소로 로그인이 된다.

---

## 13. 계속 돌게 하기 (자동 시작)

관리자 PowerShell:
```powershell
Set-Location C:\project\work_helper
.\local\install-autostart.ps1              # LLM 키 모드 (브리지 없음)
# .\local\install-autostart.ps1 -WithBridge   # 그 PC 에서 Claude Code 로 답할 때만
Start-ScheduledTask -TaskName work_helper-agent   # 지금 바로 시험
```
- 작업 스케줄러에 "PC 시작 2분 뒤, 로그인 없이, 숨긴 창으로 `start.ps1 -Hidden`" 이 등록된다. 비밀번호를 물으면 Windows 로그인 비밀번호다.
- 로그: `local\logs\quvi-data.log`, `quring-agent.log`, `quring-web.log`, `knowledge-mcp.log`
- 끄기: `.\local\stop.ps1`. 등록 해제: `.\local\install-autostart.ps1 -Remove`
- Docker Desktop 은 1-3 처럼 로그인 때 자동 시작으로 두고, 자동 로그인이 싫으면 PostgreSQL 컨테이너의 restart 정책을 `unless-stopped` 로 둬서 Docker 엔진만 뜨면 DB 가 따라 뜨게 한다.

**확인**: PC 를 재부팅하고 3분 뒤 다른 기기에서 접속된다.

---

## 14. (선택) 개발 PC 의 데이터 옮기기

계정 2개, 대화, LLM 설정, MCP 등록, Universe 와 Semantic Layer 를 그대로 가져온다. **4-1 에서 `my_meta` 가 비어 있을 때** 한다.

개발 PC 에서:
```powershell
Set-Location C:\project\work_helper
.\local\db-dump.ps1                 # local\quvi-YYYYMMDD-HHMM.dump 가 생긴다
```
서버 PC 로 가져갈 것 셋:
1. 그 `.dump` 파일
2. `local\.env.local` (같은 `QUVI_AT_REST_KEY` 가 **반드시** 필요. 다르면 봉인된 LLM 키·2차 인증이 안 열린다)
3. `local\data\` 폴더 (DB Source 비밀번호 키, 작업 공간)

옮기는 법은 편한 것으로: Tailscale 의 Taildrop(`tailscale file cp <파일> <pc이름>:`), 또는 USB.

서버 PC 에서 (에이전트를 띄우기 **전에**):
```powershell
$c = "<컨테이너 이름>"; $env:PGPASSWORD = "<my_admin 비밀번호>"
docker cp .\quvi-20270101-2200.dump ${c}:/tmp/quvi.dump
docker exec -e PGPASSWORD=$env:PGPASSWORD $c pg_restore -U my_admin -d my_meta --no-owner --no-privileges /tmp/quvi.dump
docker exec -e PGPASSWORD=$env:PGPASSWORD $c psql -U my_admin -d my_meta -Atc "select count(*) from quvi_user"     # 2 가 나오면 됨
```
그 뒤 5장의 `.env.local` 에서 `QUVI_DB_URL`·`QUVI_PG_CONTAINER`·`DB_USERNAME`·`DB_PASSWORD` 만 이 PC 값으로 고치고 7장으로 간다.
8·9·11장은 건너뛴다(이미 들어 있다). 단, 12장에서 `QUVI_PUBLIC_URL` 이 바뀌면 브라우저 로그인만 다시 하면 된다.

---

## 15. 막힐 때

| 증상 | 까닭 → 해법 |
|---|---|
| `.ps1` 실행이 "이 시스템에서 스크립트를 실행할 수 없으므로" | `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned` 한 번 |
| `.ps1` 이 "string is missing the terminator" | 파일 인코딩이 UTF-8 **BOM** 이어야 한다. VS Code 에서 "UTF-8 with BOM" 으로 저장 |
| `java` 를 못 찾음 | JAVA_HOME 을 설정한 뒤 **새 창**을 열었는가 |
| quvi-data 가 `password authentication failed` | `.env.local` 의 `DB_PASSWORD` 가 `my_admin` 것인가 |
| quvi-data 가 `database "my_meta" does not exist` | 4-1 |
| agent 가 `relation "quvi_user" does not exist` 로 안 뜸 | quvi-data 가 먼저 다 떠야 한다. data 로그에 `Started` 가 난 뒤 agent 를 다시 띄운다 |
| 로그인하면 바로 튕김, 또는 `invalid issuer` | `QUVI_PUBLIC_URL` 과 브라우저 주소가 다르다 (http/https, 끝의 `/`, 포트) |
| 데이터 질문에 "서버 토큰 거절" | quvi-data 로그 `external issuer token rejected` → `QUVI_PUBLIC_URL` 을 바꾼 뒤 data 도 다시 띄웠는가 |
| MCP 등록 카드에 `metadataUnreadable` | quvi-data 가 떠 있는가, 주소가 `http://localhost:8199/mcp/data` 인가 |
| 답이 "(llm-bridge) 답이 제 시간에 오지 않았습니다" | 브리지 모드인데 Claude Code 가 보고 있지 않다 → 8-A 로 키를 쓰거나 그 PC 에서 Claude Code 를 연다 |
| 빌드에서 `Unable to rename … jar` | 그 모듈이 돌고 있다 → `.\local\stop.ps1` 뒤 빌드 |
| 메모리 부족 | `.env.local` 에 `QUVI_AGENT_XMX=768m`, `QUVI_DATA_XMX=768m`, 또는 `start.ps1 -NoData` |
| Funnel 이 `Funnel is not enabled` | 12장 1·2 (HTTPS 인증서, ACL 의 funnel 속성) |
| 휴대폰에서 주소가 안 열림 | `tailscale funnel status` 에 Funnel on 인가. `serve` 는 tailnet 안에서만 보인다 |

---

## 16. (나중에) 구글 계정으로 로그인

quring 에 OIDC IdP 연결 기능이 있고 Google 을 지원한다. **12장의 https 주소가 먼저 있어야** 한다.
1. https://console.cloud.google.com → API 및 서비스 → 사용자 인증 정보 → **OAuth 클라이언트 ID** (웹 애플리케이션)
   - 승인된 리디렉션 URI: `https://<pc이름>.<tailnet>.ts.net/api/auth/idp/callback`
   - 클라이언트 ID 와 보안 비밀이 나온다. **보안 비밀은 채팅에 적지 않는다.**
2. 브라우저 대화창에서: `IdP 연결 설정해줘. 발급자 https://accounts.google.com, 클라이언트 ID <아이디>, 버튼 이름 Google, 허용 이메일 <내 gmail>`
   → 카드가 뜨면 비밀 칸에 보안 비밀을 넣고 **실행**.
3. 로그아웃하면 로그인 화면에 "Google" 단추가 생긴다. 허용 이메일에 적은 계정만 들어온다.
4. 그 뒤 비밀번호 로그인을 막고 싶으면 대화에서 "admin 과 jiwonbond 의 비밀번호 제거해줘" (IdP 로만 들어오게 된다). 먼저 Google 로그인이 되는지 꼭 확인하고 한다.

---

## 17. 운영

- **업데이트**: 개발 PC 에서 push → 서버 PC 에서 `git pull` → `.\local\stop.ps1` → `.\local\build.ps1` → `.\local\start.ps1 -NoBridge`
- **백업**: `.\local\db-dump.ps1` 을 가끔. `.env.local` 과 `local\data\keys` 도 같이.
- **로그**: `local\logs\` (자동 시작 때), 또는 각 창.
- **절대 하지 말 것**: 원본 quvi 배포·DB 주소를 어디에도 적지 않는다. 이 에이전트는 내 PC 와 내 DB 만 본다.
