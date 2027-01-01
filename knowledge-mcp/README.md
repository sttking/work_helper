# knowledge-mcp — 내 git 저장소를 에이전트가 읽게 하는 MCP 서버

내가 올려 둔 git 저장소(문서·코드·메모)를 quring 대화창에서 검색하고 읽게 한다. 읽기만 하고, 저장소 안의 내용은 바꾸지 않는다.

## 실행
```powershell
# 최초 1회
python -m venv .venv
.venv\Scripts\pip install -r requirements.txt

# 실행 (http://127.0.0.1:8040/mcp)
.\run.ps1
```

## 저장소 등록 — 둘 중 하나
1. `repos.json` 에 적는다
   ```json
   { "root": "repos", "repos": [
       { "name": "team-docs", "url": "https://github.com/<me>/<team-docs>.git", "branch": "main" },
       { "name": "notes",     "path": "C:\\work\\notes" }
   ] }
   ```
   - `url` 로 적으면 `repos/<name>` 아래에 clone 한다. 비공개 저장소는 `gh auth setup-git` 또는 Git Credential Manager 로 인증해 둔다.
   - `path` 로 적으면 이미 PC 에 있는 clone 을 그대로 쓴다.
2. 대화창에서 말한다 — "knowledge 에 저장소 추가: 이름 team-docs, 주소 https://…" → 에이전트가 `add_repo` 도구를 부른다.

## quring 에 붙이기
1. quring 의 `QUVI_AGENT_MCP_ALLOW_LOOPBACK=true` (local/env.ps1 에 켜져 있다)
2. 로그인 뒤 대화창에서: "내 MCP 서버 등록해줘. 이름 knowledge, 주소 http://127.0.0.1:8040/mcp, 인증 없음"
3. 도구는 `my_knowledge__search`, `my_knowledge__read_file` … 로 보인다.

## 도구
| 도구 | 하는 일 |
|---|---|
| `list_repos` | 등록된 저장소와 HEAD |
| `repo_overview` | README 앞부분, 최상위 폴더, 최근 커밋 |
| `list_files` | 파일 목록 (하위 폴더·glob) |
| `search` | 전문 검색 (git grep, 커밋 안 된 파일 포함) |
| `read_file` | 파일 읽기 (줄 범위) |
| `git_log` | 커밋 이력 |
| `sync` | pull --ff-only (없으면 clone) |
| `add_repo` / `remove_repo` | 등록·해제 |
