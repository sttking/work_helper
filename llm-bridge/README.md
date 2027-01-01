# llm-bridge — LLM 키가 없는 동안 Claude Code 가 대신 답하는 자리

quring-agent 는 Anthropic Messages API 모양으로 LLM 을 부른다. 이 폴더의 `bridge.py` 는 그 자리에 서는 로컬 서버로,
들어온 요청을 `queue/` 에 파일로 두고, Claude Code 세션(또는 사람)이 `reply` 로 답을 써 넣으면 그것을 quring 에 돌려준다.
진짜 API 키가 생기면 `setup_quring.py` 로 공급자만 바꾸면 되고, 이 폴더는 그대로 둬도 된다.

## 파일
| 파일 | 하는 일 |
|---|---|
| `bridge.py` | 가짜 Anthropic API 서버 + 큐 CLI (`serve`, `wait`, `pending`, `show`, `reply`, `drop`) |
| `run.ps1` | `python bridge.py serve --port 8050 --timeout 900` |
| `setup_quring.py` | quring 에 로그인해 LLM 공급자·모델·기본을 등록하고 연결 테스트까지. 첫 로그인의 비밀번호 변경도 처리해 `.env.local` 에 `QUVI_ADMIN_PASSWORD` 를 적는다 |
| `setup_data.py` | quvi-data 에 첫 DB Source + Universe 를 만들고 테이블을 Semantic Layer 에 들여온다 (`/setup` API) |
| `chat_cli.py` | 대화를 API 로 돌려 보는 자가 테스트 도구 (`new`, `say`, `show`, `cards`, `answer`, `files`, `get`, `post`) |

## 쓰는 법 (브리지 모드)
1. `.\run.ps1` (또는 `local\start.ps1` 이 띄운다)
2. 처음 한 번: `python setup_quring.py` — 공급자 "Claude Code bridge", 모델 `claude-opus-5-6`(이름만 빌린다) 등록 + 연결 테스트 OK
3. Claude Code 에서 이 폴더를 열고 답을 준다:
   ```powershell
   python bridge.py wait            # 새 요청이 오면 id 를 찍고 끝난다 (없으면 --timeout 뒤 종료코드 3)
   python bridge.py show <id>       # system·tools·messages 요약 (--full 전부)
   python bridge.py reply <id> --text "답"                       # 글로 답
   python bridge.py reply <id> --file answer.json                # content 블록 배열로 답 (tool_use 포함)
   ```
   `answer.json` 예 — 도구를 부르는 답:
   ```json
   {"content": [
     {"type": "text", "text": "저장소를 검색할게요."},
     {"type": "tool_use", "name": "LoadTools", "input": {"names": ["my_knowledge__search"]}}
   ]}
   ```
   도구 결과는 다음 요청(`messages` 의 마지막 `tool_result`)으로 돌아오고, 글만 있는 답을 주면 턴이 끝난다.
   PowerShell 에서 JSON 을 인자로 넘기면 따옴표가 깨지므로 `--file` 을 쓴다.
4. 연결 테스트의 토큰 표본·그림 탐침("OK" 만 바라는 것)은 서버가 자동으로 답한다. 제목 짓기·후속 질문 제안 같은 보조 요청도
   같은 큐로 오니 `pending` 에서 `tools=0` 인 것은 짧게 답하면 된다.

## 진짜 키로 바꾸기
```powershell
$env:ANTHROPIC_API_KEY = "<키>"     # 채팅창에 키를 적지 말 것
python setup_quring.py --url https://api.anthropic.com/v1/messages --api-key-env ANTHROPIC_API_KEY --name anthropic --model claude-opus-5-6
```
그 뒤 브리지 창은 닫아도 된다 (`start.ps1 -NoBridge`).

## 주의
- `queue/`·`done/` 에는 대화 내용이 그대로 남는다. git 에서 제외돼 있다.
- 요청은 `--timeout`(기본 900초) 안에 답해야 한다. 넘기면 quring 에 "답이 제 시간에 오지 않았다" 는 글이 간다.
