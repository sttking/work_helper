# my-db — 비서 에이전트가 질문·보고서에 쓰는 내 업무 DB

PostgreSQL 데이터베이스 `my` 의 스키마와 기본 데이터. 에이전트는 읽기 전용 계정(`my_reader`)으로 붙고, 표를 만들고 고치는 것은 `my_admin` 이다.
접속 정보와 비밀번호는 저장소 루트의 `my-db.env`(git 제외)에 있다.

## 표
| 표 | 내용 |
|---|---|
| `projects` | 프로젝트 (코드, 상태, 기간, 예산) |
| `tasks` | 할 일 (프로젝트, 상태, 우선순위, 마감, 예상 공수) |
| `work_logs` | 업무 일지: 날짜·프로젝트·작업별 투입 시간과 분류 |
| `meetings` | 회의 요약·결정·후속 조치 |
| `contacts` | 함께 일하는 사람 |
| `expenses` | 업무 지출 (항목, 금액, 결제수단) |
| `metrics` | 날짜별 수치 지표 (커밋 수, 집중 시간 …) |
| `reports` | 에이전트가 만든 보고서 대장 |
| `v_project_progress` | 뷰: 프로젝트별 작업 수·완료율·지연·누적 공수 |
| `v_weekly_hours` | 뷰: 주별·프로젝트별·분류별 시간 |
| `v_monthly_expenses` | 뷰: 월별·항목별 지출 |

표·열 주석이 곧 LLM 에게 주는 설명이다. 표를 더하면 주석도 같이 쓴다.

## 적용 (이 PC 의 quvi-postgres 컨테이너에 든 psql 을 빌려 쓴다)
```powershell
$e = Get-Content .\my-db.env | ForEach-Object { $p = $_.Split('=',2); @{ ($p[0]) = $p[1] } }
docker cp .\my-db\schema.sql quvi-postgres:/tmp/schema.sql
docker cp .\my-db\seed.sql   quvi-postgres:/tmp/seed.sql
docker exec -e PGPASSWORD=<POSTGRES_PASSWORD> quvi-postgres psql -h <TAILSCALE_IP> -p 5435 -U my_admin -d my -v ON_ERROR_STOP=1 -f /tmp/schema.sql
docker exec -e PGPASSWORD=<POSTGRES_PASSWORD> quvi-postgres psql -h <TAILSCALE_IP> -p 5435 -U my_admin -d my -v ON_ERROR_STOP=1 -f /tmp/seed.sql
```
둘 다 여러 번 돌려도 된다. seed 는 표가 비어 있을 때만 넣는다.

## quvi 에 붙이기
```powershell
cd llm-bridge
python setup_data.py add --universe my-work --db-type POSTGRESQL --host <TAILSCALE_IP> --port 5435 --database my --schema public --db-user my_reader --db-password-env READER_PASSWORD
python setup_data.py tables
python setup_data.py import --note "내 업무 DB: 프로젝트·작업·업무 일지·회의·지출·지표·보고서 대장"
```
`READER_PASSWORD` 는 `my-db.env` 의 값을 환경 변수로 올려 둔다.
