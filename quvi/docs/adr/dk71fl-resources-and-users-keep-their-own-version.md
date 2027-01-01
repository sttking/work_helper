# dk71fl. Resources 와 Users 는 자기 Version 을 갖고, Request Attribute 이름 매핑은 Resources Version 에 오른다 — Decision Record

> Date: 2026-10-13
> 영향 도메인: resources_version(신설) · auth_and_roles · universe · db_connection · mcp_client · access_shaping ·
> sl_version · audit_log · ui_glossary
> 관계: ADR [`8fcw5t`](8fcw5t-llm-agent-and-grading-defaults-are-version-values.md)(LLM·agent·채점 기본값은 version 의
> 값)의 다음 걸음이다. `mcp_client.md` 의 MCP Server Version 을 Resources Version 의 한 항목으로 거둔다.

## 1. 맥락 / Context

운영자가 만들고 고치는 대상 가운데 내용 이력이 없는 것을 하나씩 따져 보면, 버전 관리가 필요한 것이 둘로 갈린다.

- **Resources 묶음의 정의** — Universe 의 Assignment Condition·Model Owner·묶은 source, DB Source(Execute as subject
  포함), MCP Server, MCP Gateway 의 Tool Policy, API Key, Request Attribute 이름 매핑. 누가 어느 데이터·도구·승인에
  닿는지를 정하는데, MCP Server 만 서버마다 따로 MCP Server Version 을 갖고 나머지는 Audit Log 의 요청 한 줄(본문
  앞부분)뿐이었다. 매핑·정책처럼 JSON 한 덩어리인 값은 그 한 줄로 그 시점의 상태를 되살릴 수 없다. 매핑은 IdP 가 보낸
  속성을 Access Rule 의 `{{deptCd}}` 같은 자리와 Assignment Condition·IdP 역할 매핑에 잇는다 — 한 줄을 바꾸면 행 권한과
  서는 Universe 가 함께 바뀐다.
- **Users 화면의 정의** — 계정, 역할 부여·회수, IdP 역할 매핑, Signup Code. 같은 형편이다.

둘 다 Semantic Layer version 에 올릴 수 없다 — DB Source·MCP Server·Tool Policy 는 여러 Universe 가 함께 쓰는
배포의 것이고, Assignment Condition·역할은 누가 어느 Universe 에 서는지를 정해 version 보다 앞에 있다. 그리고 branch
에 따로 세워 test 해 볼 수 있는 값이 아니다(DB 접속이나 MCP 서버를 branch 마다 따로 띄우지 않는다).

## 2. 결정 / Decision

- **D1. Request Attribute 이름 매핑은 배포에 한 벌이고, Resources Version 의 항목이다.** 받는 이름 하나가 항목 하나다 —
  되돌리기가 그 이름 하나씩이다. 저장 시점의 표기 겹침 검사(`access_shaping.md` I3a)는 그대로 배포의 한 벌 안에서 한다.
- **D2. Resources 는 Resources Version 을 갖는다.** 배포에 사슬 하나이고, 변경 한 건이 Resources Version 한 건이다.
  대상은 Universe 의 Assignment Condition·Model Owner·묶은 source, DB Source, MCP Server, MCP Gateway 의 Tool
  Policy, API Key, Request Attribute 이름 매핑이다. 방식은 branch 가 아니라 checkpoint — 선형으로 쌓고, 되돌리기는
  앞으로 가는 새 Resources Version 이다.
- **D3. Users 는 Users Version 을 갖는다.** 같은 방식이고, 대상은 계정·역할 부여와 회수·IdP 역할 매핑·Signup Code 다.
- **D4. 되돌리기는 항목 하나 단위다.** 사슬은 하나지만 배포 전체를 한 시점으로 통째 되돌리지 않는다 — 무관한 자원의
  변경까지 함께 되돌아간다.
- **D5. 비밀값은 값을 남기지 않는다.** DB 비밀번호·OAuth client secret·API key·계정 비밀번호는 "바뀌었다" 만 남는다.
  되돌리기는 비밀값을 옛 값으로 돌리지 않는다.
- **D6. 지운 자원·계정은 되살리지 않는다.** 지운 사실과 지우기 전의 모습은 남는다 — 이력의 수명은 자원의 수명보다
  길다. 그래서 MCP Server 를 지우면 그 서버의 이력도 함께 지워지던 규칙은 거둔다.
- **D7. MCP Server Version 은 Resources Version 의 MCP Server 항목이다.** 승인 단계(`quvi.mcp.approval-required`)는
  이 결정이 바꾸지 않는다 — 그대로 MCP Server 항목에 걸린다.
- **D8. IdP 로그인이 갈아 끼우는 역할은 Users Version 에 쌓지 않는다.** 그것은 사람이 고친 것이 아니라 IdP 역할 매핑을
  적용한 결과다 — 쌓으면 로그인마다 한 건이 생긴다. Users Version 에는 매핑의 변경이 남고, 적용 결과는 지금처럼
  Audit Log 에 남는다. 명단 시트 반입 한 번은 Users Version 한 건이다.

**축에 오르지 않는 것**: 배포 Settings, Universe 의 운영 값(test 배치 크기·결과 보관·고를 수 있는 모델 목록)과 Chat UI
하한선, Starter Question, 배포 공지, 테이블 비고 — 답이나 접근을 바꾸지 않는다. Unstructured 는 지식 checkpoint 에
그대로 있다. YAJA 의 안전 집합은 사람이 쓰는 정의가 아니라 실측이 쌓는 것이다.

**버린 접근**

- **Request Attribute 이름 매핑을 Semantic Layer version 의 값으로 두기.** 규칙과 매핑이 한 PR 에서 검토되는 장점이
  있지만, Semantic Layer version 은 Universe 마다 있고 매핑은 Universe 가 정해지기 전에도 쓰인다 — Assignment Condition
  은 이 사람을 어느 Universe 에 세울지를 매핑을 거친 이름으로 판정하고, IdP 역할 매핑은 login 때 배포 전체에서 돈다.
  그 둘에는 읽을 version 이 없다. 그리고 IdP 는 배포에 하나라 Universe 마다 다른 매핑을 둘 이유가 없다.

- **자원마다 따로 이력을 두기(MCP Server Version 의 모양을 넓히기).** DB Source 추가·Universe 조립·Tool Policy
  변경처럼 함께 일어나는 변경이 흩어지고, "그 시점에 무엇이 걸려 있었나" 를 자원 수만큼 따로 물어야 한다.
- **Resources·Users 를 Semantic Layer version 에 넣기.** 여러 Universe 가 함께 쓰는 자원은 Universe 의 version 으로
  가를 수 없고, branch 에서 시험할 수 있는 값도 아니다.
- **Audit Log 의 요청 기록으로 충분하다고 보기.** 요청 기록은 "무엇을 하려 했나" 를 답하지 "그 결과 무엇이 걸려
  있었나" 를 답하지 않는다. 본문도 앞부분만 남는다.

## 3. 근거 / Why

version 운영 방식은 이미 둘이다(`sl_version.md` §5) — 격리와 실험이 필요한 Semantic Layer 는 branch, 기록과
되돌리기가 필요한 지식은 checkpoint. Resources·Users 는 뒤쪽의 질문을 받는다: 감사·사고 대응에서 "T 시점에 누가 어느
데이터·도구·승인에 닿을 수 있었나". 매핑도 뒤쪽이다 — IdP 쪽 이름을 맞추는 배포의 값이고, Assignment Condition·
Tool Policy 처럼 바꾸는 즉시 접근을 바꾸되 branch 에서 시험할 값이 아니다. 대신 바꾼 사람과 전후 모습이 남고, 이름
하나씩 되돌린다.

## 4. 함의 / Consequences

- **`resources_version.md`**(신설) — Resources Version 의 대상·사슬·되돌리기·비밀값·지운 자원.
- **`auth_and_roles.md`** — Users Version(같은 방식, 대상과 IdP 동기화의 예외). Tool Policy 의 이력은 Resources Version.
- **`universe.md`** — Assignment Condition·Model Owner·묶은 source 의 이력은 Resources Version.
- **`db_connection.md`** — DB Source 의 이력은 Resources Version(비밀값은 바뀐 사실만).
- **`mcp_client.md`** — MCP Server Version 은 Resources Version 의 MCP Server 항목. 지워도 이력은 남는다.
- **`access_shaping.md`** — Request Attribute 이름 매핑의 이력은 Resources Version.
- **`audit_log.md`** — Audit Log 는 요청 기록, Resources·Users Version 은 상태 기록이다. 둘 다 남는다.
- **`ui_glossary.md`** — Resources Version · Users Version.

## 5. 의도된 비대칭 / 예외

- **Users Version 에 IdP 가 적용한 역할은 없다.** 그 시점의 실제 역할은 Users Version 의 매핑과 Audit Log 의 적용 기록을
  함께 봐야 답이 나온다.
- **이 결정 전의 변경은 이력이 없다.** 처음 기록할 때 지금 모습을 출처 모르는 첫 Resources Version·Users Version 으로
  남긴다 — MCP Server Version 이 생길 때와 같다.

## Appendix

### Changelog
- **2026-10-13** — 신규 작성.
