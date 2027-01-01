# 화면 용어 정본 (UI Glossary)

web_quvi 의 화면 문자열(운영자 console·chat part·로그인 전 화면)은 사람마다 고르는 언어(영어·한국어)의
문자열 파일에 산다. 제품 어휘는 아래 표기 그대로 쓰고 **어느 언어로도 번역하지 않는다** — 한국어 문장 안에서도
이 표기다. 화면 골격의 공통어는 언어마다 표의 표기 하나로만 쓴다. 관계식·근거는 `ui_ux.md` 가 정본이고 여기는
표기만 둔다.

- 제품 어휘는 산문 안에서도 **대문자로 시작**한다 (`Pick a Universe`, `This Universe has no Documents`,
  `이 Universe 에는 Document 가 없습니다`). 번역기가 고유명사로 읽게 하는 장치다.
- 영어 문장 속 낱말이 제품 어휘와 철자만 같고 다른 뜻이면(chat 의 개인 설정 창 "Settings" 등) 문자열 파일의
  그 key 바로 위에 `# not-term: <낱말>` 을 단다 — 검사(`script/check_glossary.py`)가 그 key 의 그 낱말을 건너뛴다.
- 새 화면·문자열을 만들 때 이 표에 없는 제품 어휘가 필요하면 표에 먼저 더한다. 동의어를 만들지 않는다.
- 「쓰지 않는 말」 칸의 괄호가 `(은퇴한 이름…)` 으로 시작하면 그 낱말은 옛 제품 어휘다 — 괄호 뒤의 말은 다른 뜻의 소문자
  낱말을 가리킬 뿐이라, 검사가 그 표기를 대소문자 그대로(복수형 포함) 화면·문자열 파일·spec 산문에서 센다. 같은 철자의
  다른 뜻(LLM 의 `Model name`, DOM 의 `Element`)은 그 key 위에 `# not-term:` 을 단다.
- **table·column 은 접두어로 가른다.** Semantic Layer 의 단위는 Semantic Table·Semantic Column 이고 원본 DB 쪽은
  Physical Table·Physical Column 이다. agent 에게(prompt·tool 설명·tool 응답) 접두어 없는 table·column 은 semantic
  쪽이다. spec·화면에서는 두 쪽을 다 뜻할 수 있는 자리에 접두어를 반드시 붙이고, 한쪽만 다루는 자리(semantic 쪽만
  세는 `Table top-K`·`Table selection`·`Table Coverage` 등)는 붙이지 않는다. 화면은 어느 언어로도 이 영어 표기이고,
  spec 산문은 소문자(`semantic table`·`physical column`)로 쓴다. 식별자(code·DB·export key·manifest key·REST 경로·응답
  field)도 이 이름을 따르고, 옛 이름 `model`·`element` 는 import 가 계속 받는 옛 export key 에만 남는다.
- **아래 「제품 어휘」 표는 화면을 넘어 `docs/spec/` 산문의 정본이기도 하다** — spec 도 이 표기를
  번역 없이 그대로 쓴다 (`AGENTS.md` Hard rule 2). 화면 밖이 대상이 아닌 것은 이 문서의 나머지,
  즉 「화면 골격의 공통어」와 대문자 표기 규칙이다.

## 제품 어휘

| 표기 | 뜻 | 쓰지 않는 말 |
|---|---|---|
| Universe | data·문맥·사용자를 가르는 범위 | Domain, Scope(범위 일반어로만), Workspace(Chat Workspace 는 다른 것) |
| Canvas | 대화 옆 Chat Workspace — 무언가를 만들고 고치는 작업 자리. agent 도구가 가리키는 자리이고, 탭 줄에 대화가 만든 페이지와 SQL 편집기 탭이 나란히 선다(SQL 편집기는 층이 아니라 Canvas 의 탭이다). 여기 올라오는 것은 셋이다 — ① **앱**: 화면 묶음과 manifest 로, 저장하기 전의 초안도 여기 있다. 저장해야 주인·공유가 생기고 첫 화면으로 지정할 수 있으며 대화 밖(앱 목록)에서 열린다. ② **데이터 도구가 결과에 붙여 내는 화면**(MCP Apps 의 `ui://`, 데이터 브라우저가 그 예): 저장하지 않고 그 도구의 결과가 있는 자리 — 대화의 호출 줄 밑, 또는 그것을 부른 SQL 편집기 탭 안 — 에 서며, 앱이 아니다. ③ **파일**: 사람이 올렸거나 샌드박스 `outputs/` 에 남은 것이고 앱이 아니다. 누르면 형식을 가리지 않고 Canvas 에서 열리고, 내려받기는 그 머리에 있다. 볼 수 없는 형식(zip·doc 등)은 이름과 크기가 선다. 코드에서는 화면 코드(HTML·CSS·JS)를 그리는 쪽 — renderer·VFS·iframe·저장 전 초안 — 이 이 이름이고, 저장한 것은 앱이다(보고서·대시보드로 만들던 것도 같다 — 옛 코드 이름 `Custom Report` 는 DB·설정 key 에만 남는다) | 캔버스(벤더의 Claude 아티팩트·ChatGPT canvas 를 가리킬 때·보고서 화면의 그리는 영역을 가리킬 때는 다른 것), Artifact |
| Semantic Layer | table·column·expression·join 의 의미 정의 층 | SL (산문 약어로만), 시맨틱 레이어, 시멘틱 레이어, Schema(물리 schema 는 다른 것) |
| Tool Tuning | Branch 에서만 사는 tool 설명·응답 문구의 임시 덮어쓰기 — 제품 소유 값(seed·핸들러 코드)은 그대로 두고 그 Branch 로 도는 질의·Eval Run 에만 걸린다. main 에는 오르지 않아, 좋은 결과는 seed·코드를 고치는 PR 로 옮긴다 | Override(Node 의 LLM override 와 다른 것), Overlay, 튜닝 덮어쓰기 |
| Semantic Context | Universe 소유이고 NL2SQL 의 sqlAgent 에 실리는 Memory·Skill — 본문이 Semantic Layer 를 `[[이름]]` 으로 인용하고, Semantic Layer 는 그 가운데 Skill 만 인용한다(Memory 는 인용 대상이 아니다). Skill 의 이름을 바꾸면 인용이 따라온다. Semantic Layer 화면에서 이것을 다루는 곳의 이름이기도 하다 | Context Layer, 시맨틱 컨텍스트, Analytic Layer(은퇴), Analysis Context(은퇴 — 그 항목들은 Semantic Context 의 Skill 로 옮겨졌다), Anchor·Measure·Axis(은퇴한 Analysis Context 의 칸), 분석 컨텍스트 |
| Semantic Table | Semantic Layer 의 table 단위 — Physical Table 하나에 description 을 달고, 필요하면 이름을 덮어쓴다(그 이름이 semantic 이름이고, 덮어쓰지 않으면 physical 이름 그대로다). agent 에게는 접두어 없이 table 이다 | Model(은퇴한 이름 — LLM 의 model 은 다른 것), Entity, Table(Physical Table 로도 읽힐 수 있는 자리에서만) |
| Semantic Column | Semantic Layer 의 column 단위 — Physical Column 하나에 description·visibility·type 을 달고, 필요하면 이름을 덮어쓴다. agent 에게는 접두어 없이 column 이다 | Element(은퇴한 이름 — HTML·DOM 의 element 는 다른 것), Field(format field 는 다른 것), Attribute(Request Attribute 는 다른 것), Column(Physical Column 으로도 읽힐 수 있는 자리에서만) |
| Physical Table / Physical Column | 원본 DB 에 실제로 있는 table / column — Semantic Table·Semantic Column 이 가리키는 대상이고, 이름은 DB 의 철자 그대로다. agent 가 읽는 Semantic Layer(`{table_schema}`·`GetTableSchema`)에서는 semantic 이름과 다를 때만 그 옆에 alias 로 실린다 | — |
| Semantic Table Map | Join 이 있는 Semantic Table 과 그 사이에 등록된 Join 을 그린 Semantic Layer 의 지도, 그리고 Semantic Table 목록 — 그려진 Join 은 권장 Join 이지 FK·카디널리티가 아니다 | Semantic Model Map(은퇴한 이름), ERD, Join Graph(agent prompt 에 싣는 Semantic Layer 의 Join 구조를 가리킬 때만), Overview(Statistics 의 금지어) |
| Drift | Semantic Layer 가 가리키는데 원본 DB 에서 보이지 않는 table·column, 또는 import 때 기록한 것과 달라진 DB comment. Semantic Layer 화면에서 이것을 다루는 곳의 이름이기도 하다 | — |
| Unverified | DDL 로 만들어 원본 DB 에서 아직 확인하지 않은 Semantic Table 의 상태 — Import Tables from DB 가 그 Physical Table 을 찾으면 풀린다. 남아 있는 Branch 는 main 에 병합되지 않는다 | Virtual Table(본문 SQL 을 가진 정의로 읽힌다), 가상 테이블, Provisional |
| Drift Watch | Universe 가 켜 두면 정해진 주기로 원본 DB 를 다시 읽어 Drift 를 표시하는 감시 — 표시만 하고 Semantic Layer 는 바꾸지 않는다 | 드리프트 감시 |
| Expression | agent 가 쓰도록 curation 한 SQL 조각 — 계산·조건·join·window 무엇이든. 부를 수 있게 켠 것은 SQL 이 `EXPRESSION('name')` 으로 부른다 | Metric, Formula, Measure(Query Guard 의 측정은 다른 것), SL_EXPRESSION |
| Semantic SQL | Semantic Layer 가 DB 위에 씌운 것이 하나라도 든 SQL 문장 — Semantic Table·Semantic Column 이름이나 `EXPRESSION('name')` 호출. physical 이름이 섞여도 Semantic SQL 이다. 누가 썼는지·어느 화면이 돌리는지가 아니라 글로 가른다 (`sql_execution.md`) | semantic vocabulary, 의미 어휘, Logical SQL |
| Physical SQL | Semantic Layer 가 씌운 것이 하나도 없어 그 DB 에서 쓴 그대로 도는 SQL 문장 — Physical Table·Physical Column 이름과 DB 가 가진 값만 쓴다. 사람이 편집기에 쓴 문장도 이렇게 썼으면 Physical SQL 이다 | — |
| Extraction SQL | federation 에서 agent 가 소스 하나에 대고 그 소스의 방언으로 쓰는 SELECT — 무엇을 얼마나 가져올지는 agent 가 정하고, 시스템은 쓴 그대로 돌린다. 뒤 문장이 읽겠다고 하면 그 결과를 그 turn 에 보관한다 (`federation.md`) | — |
| Assembly SQL | 그 turn 에 보관한 결과만 읽는 substrate(DuckDB) 방언의 SELECT — join·집계·정렬이 여기서 일어나 최종 결과를 낸다. 시스템은 고쳐 쓰지 않고, 읽기 전용이며, 보관한 결과가 turn 과 함께 사라지므로 따로 저장하지 않는다 (`federation.md`) | — |
| Federation SQL | federation(Extraction SQL 들과 그 Assembly SQL)을 한 SQL 문장으로 쓴 것 — 소스 하나의 Semantic Table 만 읽는 CTE·괄호 subquery(piece)는 그 소스의 방언으로, 나머지는 piece 를 이름으로 읽는 Assembly SQL 로 substrate(DuckDB) 방언으로 쓴다. Gold·보고서 dataset·Data Endpoint 가 federation 을 이 모양으로 담고, 돌 때마다 piece 로 다시 나뉜다 (`federation.md`, `eval_infrastructure.md`) | Spanning SQL |
| Join | Semantic Table 사이의 권장 join — 조건 한 줄과 설명으로 등록해 둔다 | Relation |
| Access Rule | Semantic Table 의 source 한 자리를 다시 쓰는 규칙 — 행 제한 · 열 제한 · table 거부, 그리고 물리 주소(이것만 권한이 아니다) | 접근 규칙, RLS(행 수준 보안 기제 이름으로만), Policy(표준 이름의 일부인 것은 다른 것) |
| Audit Log | 누가 무엇을 바꿨고 무엇이 막혔는가의 기록 — 대화가 든 조회(질문·SQL·결과·분석 근거)는 여기 아니고, 대화가 없는 조회(정의 열람·MCP agent 의 조회 tool)만 여기다 | Activity Log, 감사 기록, History(그 밖의 이력은 다른 것), Trace(실행 추적과 다른 것) |
| Actor / Action / Target / Allowed / Reason | Audit Log 한 줄의 다섯 칸 — 누가 · 무엇을 하려 했나 · 무엇에 대고 · 통과했나 · 통과하지 않았다면 왜 (열 머리) | Operation, Verb |
| Organization Limit | agent 가 닿는 곳을 조직이 최대로 어디까지 여는가 — Group 이 끄거나 먼저 묻게 한 도구, 서버를 쓸 수 있는 사람, PC 파일의 배포 설정, 화면 조작의 목록. 관리자가 정한다 | 조직 한도 |
| Limit Version | Organization Limit 이 바뀔 때마다 오르는 배포의 번호 — Audit Log 의 줄이 그때의 한도를 가리킨다 | 한도의 판 |
| Allowance | 사람이 Organization Limit 안에서 스스로 해 둔 허용 — 거둘 때까지 다시 묻지 않는다(다시 묻지 않기로 한 명령, PC 에서 연 폴더, 연결한 MCP Server) | 개인 허용 |
| Basis | Audit Log 의 줄이 무엇에 따라 실행됐거나 막혔는가 — 사람이 누름 · Allowance · 규칙 · Organization Limit | 실행 근거 |
| Assignment Condition | 어떤 요청 속성을 가진 사람이 이 Universe 에 서는가 — Universe 하나에 하나 | Mapping(Code Mapping 은 다른 것), Routing Rule, Access Rule(규칙이 아니라 배정이다) |
| Request Attribute | 요청이 신원과 함께 싣는 부서·팀·그룹 등 권한 조건 값 | Claim, User Property, 속성값(HTML 속성값은 다른 것) |
| Inquiry Purpose | 사람이 데이터를 왜 조회하는지 Universe 가 정한 목록에서 고른 목적(과 이용 사유) — 고른 한 번이 누가·언제·어디서·무엇을 물었는지와 함께 기록되고, 고른 code 는 Request Attribute 로 실려 Access Rule 이 읽는다. Universe 가 켜야 걸리고, 언제 고르는지(로그인 · 조회마다 · 조회한 뒤)도 Universe 가 정한다. Settings 의 카드와 그 기록 화면의 이름이기도 하다 (`inquiry_purpose.md`) | Query Purpose, Access Purpose, Purpose of Use |
| Encryption | gateway(PROXY)가 암호화·복호화하는 column 의 설정·미리보기 (열 머리·button 명) | Cipher |
| Encryption Key Name / Decryption Key Name | column 값을 조건에서 암호화할 / 결과에서 복호화할 gateway 쪽 이름 (`enc_key` / `dec_key`) | Policy(Access Rule 과 충돌), Key(key 값 자체로 읽힌다) |
| Masking | column 값을 누구에게·어디까지 가리는가 — 일반 사용자에게만(`Hide from users`) / 사람 누구에게나 화면에서만(`Hide on screens`) / 사람 누구에게나 + 남는 기록(`Hide from everyone`) (열 머리·편집 칸) | Encryption(gateway 소관이라 다른 것), Redaction, Anonymization |
| Masking Format | 가릴 때 남기는 모양 — 목록의 방식(`FULL` / `HEAD_TAIL` / `LAST4` / `NAME` / `ACNO` / `CARD` / `PHONE`) 또는 자리로 지정·정규식 규칙 | Mask Type, Pattern(정규식 규칙의 찾을 패턴은 다른 것) |
| Masking Exception | Universe 가 관리 화면 묶음(같은 역할이 여는, SQL 결과가 보이는 관리 화면들)과 역할마다 Masking 과 다르게 원본·가림을 정한 것 — Semantic Column 마다 두지 않는다 (편집 칸) | 화면 예외, Masking override |
| API 응답에 싣는 마스킹 정책명 | Semantic Column 에 두는 자유 입력 정책명 — quvi-data 는 가리지 않고 API 응답의 columnMetadata 에 `mask`·`maskPolicy` 를 붙여 원본과 함께 보낸다. 가리는 것은 API 를 호출한 시스템이다. Masking 과 따로 동작한다 | 에이전트 마스킹, 호출자 마스킹 정책명 |
| Fallback Policy Name | Universe 의 DB Source 마다 하나 두는 자유 입력 정책명 — 결과 컬럼 하나에 API 응답에 싣는 마스킹 정책명이 서로 다른 컬럼이 섞이면 columnMetadata 의 `maskPolicy` 에 이 이름이 실린다(비우면 SQL 에 먼저 나온 컬럼의 정책명). Version 의 것이 아니라 Branch 와 무관하게 저장 즉시 걸린다 (Semantic Layer 화면의 가림 설정 줄·열 머리) | 예외 정책명(Masking Exception 과 충돌), 대체 정책명, 기본 정책명 |
| Notation | 같은 값을 구분자를 넣어서도 빼서도 적는 Semantic Column 의 표기 — `####-##` 처럼 `#` 가 값의 한 글자, 그 밖이 구분자 자리이고 여럿이면 쉼표로 나열한다. SQL 평가만 읽는다 (편집 칸) | Format(Masking Format·response format 과 충돌), Pattern(정규식 규칙의 찾을 패턴은 다른 것), 표기 형식 |
| Display Type | 질의 결과에서 column 을 어떤 타입으로 보일지(`date`·`time` 등) — 물리 Data Type 대신 결과에 나간다. 질의 생성은 읽지 않는다 (편집 칸) | Data Type(물리 타입이라 다른 것), Format(Masking Format·Response Format·File Format 은 다른 것), 표시 형식(값을 문자열로 적은 모양은 다른 것) |
| Hide from users / Hide on screens / Hide from everyone | Masking 의 세 선택지 — 일반 사용자(customer)에게만 화면에서 가린다 / 사람 누구에게나 화면에서만 가린다(남는 기록은 원본) / 사람 누구에게나 가리고 남는 기록에도 원본을 두지 않는다. 편집할 때는 "누구에게"·"어디까지" 를 따로 고른다 | Viewer masking, Display masking, Sensitive |
| Retrieval | 질문에 맞는 Semantic Table·expression 을 찾는 단계와 그 설정 | Search(동작어로만) |
| Version / Branch | Semantic Layer 의 snapshot / 작업 갈래 | Revision, Snapshot |
| Report Version | 저장 한 번이 남긴 그 앱의 정의 — 앱마다 따로 쌓인다. 이 이름이 앱에도 그대로 쓰일지는 `quvi_app.md` 의 열린 질문이다 | Version(Semantic Layer 의 것을 가리킬 때만), Revision, Snapshot(data snapshot 은 다른 것) |
| MCP Server Version | MCP Server(또는 Webhook)의 등록·수정·삭제 요청 한 건이 남긴 그 서버의 server.json(Webhook 이면 정의)·연결 칸 — Resources Version 의 MCP Server 항목이고, 승인이 켜진 배포에서는 승인돼야 쓰인다 | Version(Semantic Layer 의 것을 가리킬 때만), Revision, Snapshot |
| Resources Version | Resources 묶음의 정의(Universe 의 Assignment Condition·Semantic Table Owner, DB Source, Pipeline, MCP Server, Tool Policy, Guardrail, API Key)를 바꾼 한 건이 남긴 그 항목의 전후 모습 — 배포에 사슬 하나로 쌓이고, 되돌리기는 항목 하나 단위다 | Version(Semantic Layer 의 것을 가리킬 때만), Revision, Snapshot, Resource History |
| Pipeline | 원천(HTTP API, 다른 DB Source, 사람이 올린 파일, 정의에 적은 값 표) 하나에서 Stream 여럿을 받아 표로 바꿔, 정해진 시각마다 또는 앞 Pipeline 이 성공하면 대상 DB Source 에 싣는 정의 하나와 그 실행들 — System Admin 이 저장하는 것이 곧 승인이다. QUVI 가 대상에 만든 스키마·테이블은 Pipeline Object 로 목록에 남는다 (Resources 묶음의 화면 이름은 Pipelines) | ETL, Job, 적재 작업 |
| Stream | Pipeline 이 원천에서 받는 레코드 한 종류(HTTP 경로 하나, DB 원천의 문장 하나, 올린 파일 하나 또는 값 표 하나) — 대상 테이블 하나(와 그 자식 테이블)에 싣는다 | 스트림(응답을 흘려 보내는 stream 은 다른 것) |
| Sync Mode | Stream 하나를 대상 테이블에 싣는 방식 — full refresh overwrite · full refresh append · incremental append · incremental dedup · history(SCD Type 2) 다섯 중 하나 | 싱크 모드, 동기화 모드 |
| Users Version | Users 화면의 정의(계정·역할·IdP 역할 매핑·Signup Code)를 바꾼 한 건이 남긴 그 항목의 전후 모습 — Resources Version 과 같은 방식이다 | Version(Semantic Layer 의 것을 가리킬 때만), Revision, Snapshot, User History |
| IdP | 로그인을 맡는 바깥 신원 공급자 — IdP 가 보낸 값으로 역할·Universe 배정·이름을 맞추는 설정은 Users 화면이 든다 | Identity Provider(풀어 쓰지 않는다) |
| Pull Request | Branch 의 변경 중 전부 또는 일부를 골라 main 반영을 제안하는 상태 | PR(산문 약어로만), Merge Request |
| Auto-close Rule | Universe 마다 운영자가 정하는, 며칠 동안 아무도 쓰지 않은 Branch 를 자동으로 닫는 규칙 — 정하지 않으면 닫지 않는다 | Stale Rule, Idle Rule, Branch Cleanup, Branch 정리 |
| Conversation Trigger | quring 에서 사건 원천(끝난 turn·일정·밖의 호출·주인이 붙인 MCP Server — 원천이 내는 항목 하나가 사건 하나) + skill + 주인 한 사람이고, 사람 없이 여는 모드가 없다 — 발화마다 주인의 보통 대화에서 주인이 친 turn 처럼 돈다. 대상 키가 같은 사건은 그 대상의 대화 하나에 이어 붙고, 한 사건은 그것을 지켜보는 주인마다 각자의 대화로 간다. 화면은 없고 `ListTriggers`·`EditTrigger` 로 다룬다 (`quring_trigger.md`) | Scheduled Question, 예약 질문, Alert, Webhook(밖으로 알리는 것은 다른 것) |
| Proposal | 자동 측정이 내는 설정 변경 제안 | |
| Coverage | Retrieval 이나 Linking Decision Node 가 정답을 찾은 비율 — 질문 단위(질문 Coverage: 정답을 모두 찾은 질문의 비율)와 항목 단위(Table Coverage·Expression Coverage) | Recall(검색 일반 개념·지표 이름으로만), 재현율 |
| Document | Document Query 결과의 행 하나 — Document Key 하나가 가리킨다. 이어지는 행은 각각 Document 이고 설명에서 `[[이름]]` 으로 서로 가리킨다. 본문은 고객 DB 에 있고 quvi-data 는 복사하지 않으며, agent 는 `DOCUMENT_SEARCH` 로 찾고 `DOCUMENT_READ` 로 읽는다. Semantic Layer 화면에서 이것을 다루는 곳의 이름이기도 하다 (`document.md`) | Unstructured, Origin(은퇴 — Code Mapping 값의 출처 열 머리는 다른 것), Note(은퇴 — 비고·메모 같은 일반어는 다른 것), Clip |
| Document Index | Universe·version 마다 둔 Document 의 이름·설명(`name`·`description`) — Document Indexer 가 쓴 항목 위에 사람이나 agent 가 그 version 에서 쓴 항목이 이긴다. 별도 저장소가 아니라 Document 행과 쓴 항목 행이고, `DOCUMENT_SEARCH` 가 호출 때 그 행에서 바로 어휘로 찾는다. 본문은 담지 않고, 지워져도 Document Query 만으로 다시 만든다 | Note catalog |
| Document Indexer | Document 마다 LLM 이 `name`·`description` 을 쓰는 Agent 의 node — 질문마다가 아니라 문서를 처음 보거나 내용이 바뀔 때, 긴 본문은 구간마다. 이름은 처음 한 번만 쓴다. quring 에서는 Document Query 의 Operator 가 가진 Conversation Trigger 가 돌리는 같은 이름의 Product skill 이다 | Alchemist, Assay, Assayer, Digester |
| Document Query | Document 를 정의하는 SELECT 문장. 결과의 문서 하나가 Document 하나 | Source Query(DB Source 와 충돌), Collection Query(Code Mapping 과 충돌) |
| Document Key | Document Query 결과에서 Document 하나를 지목하는 출력 column(들). 결과에서 유일해야 한다 — 같은 값이 여러 행에서 나오면 그 Document 는 읽지 않는다 | Row Key, Primary Key, PK(물리 table 의 것은 다른 것) |
| Skill | gate 설명으로 당겨오는 본문 — 제품이 주는 것(Product skill)과 소유자가 등록한 것(custom skill). model 이 `Skill` tool 로 load 한다 | Rule(Access Rule 은 다른 것), 스킬(Console chat 작성창의 `메모리 · 스킬` 구역 이름과 슬래시 후보는 다른 것), Playbook, Capability, LoadSkill(tool 옛 이름) |
| Resident | 정의째 처음부터 실려 있는 agent 의 tool — 도구가 많은 agent 에서 거의 매 작업에 부르는 것 | Core tool, Pinned(Branch·신원의 pin 은 다른 것), Always-on |
| Deferred | 이름만 실려 있다가 model 이 `LoadTools` 로 펼친 뒤에 실리는 agent 의 tool | Lazy, Hidden(Masking 의 가림은 다른 것), Loaded(펼친 뒤의 상태를 가리킬 때만) |
| Memory | 조건 없이 prompt 에 실리는 저작 context | Rule(Access Rule 은 다른 것), Instruction, Always rule |
| Gold | 정답으로 등록한 SQL·그 실행 결과 | Answer(agent 가 낸 답을 가리킬 때만), Ground truth, 정답 SQL |
| Candidate | 아직 확정되지 않아 사람의 판정을 기다리는 항목 — Query Guard Pool 의 미편입 SQL (탭·filter) | Pending(상태값으로만), 후보(이 판정을 가리킬 때만) |
| Suggestion | 사용자 질문에 답하던 agent 나 Prospector 가 남긴, 아직 반영되지 않은 편집 한 건 — agent 의 Semantic Layer·context 편집 호출(편집 도구마다 선 Suggest 도구로 낸다)이나 새 Eval Case 이고, 운영자가 확인 카드로 확인해야 들어간다. 그 큐의 화면 이름은 복수 `Suggestions` | Knowledge Candidate, Proposal(자동 측정의 것은 다른 것), Gold Digger(은퇴한 화면 이름), Gold Candidate(은퇴) |
| Batch | 한 MCP session 이 남긴 Suggestion 둘 이상을 모아 보는 단위 — 저장되지 않고 목록에서 유도하며, 반영·버림은 건마다 한다 | Group(사람을 묶는 Group 은 다른 것) |
| Prospector | 끝난 turn 을 뒤에서 읽고 Suggestion 과 Detection 을 남기는 무인 agent, 그리고 그 화면의 이름 — 반영하거나 판정하지 않는다. Suggestion 몫은 질문한 사람마다 그 사람의 설정(Universe 기본값 위에 Universe Admin 이 자기 turn 에 채운 항목)으로, Detection 몫은 Anomaly Watch 를 켠 Universe 에서 모든 사람의 turn 을 그 규칙 설정으로 읽는다 — 질문한 사람이 Detection 몫을 끌 수 없다 (`suggestion.md`·`anomaly_watch.md`). quring 에서는 Conversation Trigger 가 주인의 대화에서 돌리는 같은 이름의 Product skill 이다 (`quring_trigger.md`) | Gold Digger(은퇴한 화면 이름), Miner, Scout, Audit read(은퇴) |
| Survey | Semantic Layer 와 DB 값을 집계 SQL 로 대조해, 값이 정하는 것은 그 대화의 Branch 에서 고치고 값이 정하지 못하는 것은 묻는(대화하는 사람에게, 또는 Question 으로) agent 의 Product skill. 자기 설정·화면·Operator 가 없다 — 사람 없이 돌리는 것은 Conversation Trigger 가 여는 agent turn 이다 | Bottom-up, Profiling, Scout(Prospector 의 옛 후보), Audit(Audit Log 는 다른 것) |
| Eval | 등록해 둔 질문(Eval Case)으로 agent 를 돌려 그 답을 Gold 와 견주는 회귀 묶음과 그 화면 — 답을 견주는 기준은 Eval 마다 두는 `Eval Settings`(결과 비교 설정)다 | Agent Test(은퇴한 이름: 옛 화면 이름), Test Suite(은퇴한 이름), Grading, Scoring |
| Eval Case / Eval Run | Eval 에 등록해 둔 질문과 그 Gold 한 건 / Eval 을 한 번 돌린 실행 | Test Case(은퇴한 이름), Test Run(은퇴한 이름: 연결 시험·시험 실행 button 은 다른 것) |
| Eval Profile | Eval 이 Eval Case 를 돌릴 때 실행한 사람의 것 대신 싣는 이름 붙은 Request Attribute 묶음 — Universe 에 살고 Eval Case 는 이름으로 가리킨다. Access Rule 미리보기에서도 고른다 | Test Profile(은퇴한 이름), RLS 프로필, 권한 프로필, Persona, Impersonation |
| Pass / Grain / Range / Undecidable / Fail | 결과 비교가 내는 다섯 판정 — 맞음 / roll-up 하면 맞음 / gold 범위로 자르면 맞음 / 맞다·틀리다를 말할 수 없음 / 틀림 (열 머리·filter button) | 단위 불일치, 범위 확장, 판정 불가(이 판정을 가리킬 때만), Mismatch(구조 대조의 결과는 다른 것), Error(실행 오류는 다른 것) |
| Trajectory | 답에 이르는 동안 어느 tool 을 어떤 인자로 어떤 순서로 불렀는가 — 그 열을 보는 판정 축 | Trace(관측 Trace 와 충돌), 궤적 |
| Expected Call / Prohibited Call | Trajectory 가 선언하는 두 가지 — 이 tool 을 이 인자로 불러야 한다 / 부르면 안 된다 (button) | 기대 호출, 금지 기대 |
| Query Guard | DB 에 무거운 SQL 이 닿기 전에 막는 domain — 느린 SQL 을 예측해 판정한다 (Bench · Pool · Schedule) | Yaja, YAJA, Predict(predict-timeout gate 는 다른 것), Slow SQL |
| Bench | Query Guard 의 임계값 실측 화면 | Benchmark |
| Guard Rule | Query Guard 가 DB Source 마다 거는 선언형 규칙 — 이름 치환 뒤 물리 SQL 의 구조를 보고 판정하며 유사도 판정과 독립이다 (`query_guard_and_predict_timeout.md`). 이름 치환 전 문장을 거절하는 statement rule(`db_connection.md`)과 다른 층이다 | Constraint(DB 제약은 다른 것), Statement Rule(DB Source 의 statement rule 은 다른 것), 가드 규칙 |
| Pool | Query Guard 가 SQL 을 두는 집합 — safe / candidate / blocked 셋이고 화면이 다루는 것은 Safe Pool 이다 | Queue(Query Guard 밖의 대기열은 다른 것) |
| Verdict | 판정측이 실어 보내는 권고 — PASS / REVIEW / BLOCK (열 머리) | Decision(Decision Node·Decision Head 는 다른 것), Judgment |
| Schedule | Query Guard 의 주기 실행 | Cycle(한 회차를 가리킬 때만) |
| Code Mapping | 코드값→label 대응 | Code Table, 코드 매핑 |
| Column Hint | Code Mapping 하나가 걸리는 DB column 이름 — 그 column 의 값을 사전으로 모은다 | Mapping Key, Code Column |
| Decoding Rule | 모델이 agent 출력을 쓰는 동안 quvi-data 가 인식한 자리(SQL 속 column 과 견준 값 등)에서 token 을 고르는 확률을 바꾸는 규칙 — Version 에 살고, 직접 서빙하는 모델에만 걸린다 (`decoding_rule.md`) | Logit Rule, Value Guard(Query Guard·Guardrail 과 다른 것), Constraint(DB 제약은 다른 것), 디코딩 규칙 |
| Column Profile | Physical Column 하나를 관측한 값 — 행 수·null 수·distinct 수와 distinct 값 목록. 쓰는 기능이 요구한 column 만 모으고 Version 들이 함께 쓴다 (`column_profile.md`) | Column Catalog(DB 의 catalog 축과 다른 것), Value Set, Statistics(Trace 의 집계는 다른 것), Domain(Universe 의 금지어), 컬럼 프로파일 |
| Decision Node | 정해진 선택지 중 하나를 고르고 끝나는 Agent 의 node — LABEL_REVIEW·ANALYSIS_INTENT·STARTER_HARVEST·SCHEMA_LINKING·EXPRESSION_LINKING 이 그렇다. Agent 의 node 그대로다 (`decision.md`) | 판정 노드 |
| Decision Head | Decision Node 의 판정을 모델의 forward 한 번으로 내도록 학습한 작은 가중치 — 서빙 중인 모델의 답 자리 hidden state 위에 얹는다. 학습한 node prompt·모델과 같을 때만 쓰인다 | Decision Readout(학습 없이 선택지 확률만 읽는 것은 다른 것), 판정 헤드 |
| Training Set | 한 Universe 에서 한 Decision Node 의 Training Example 모음 | 학습 세트 |
| Analysis Review | 분석가가 끝난 turn 의 분석 답변에서 걸린 곳·나라면·기준 후보를 자기 말로 남긴 기록 — 항목 틀이 없고 turn 하나에 하나다 (`decision.md`) | 분석 판정, 분석 평가 |
| Training Example | 판정 입력 하나와 사람이 고른 정답 — Trace 에서 가져오거나 직접 넣는다. | 학습 예제 |
| Schema Linking | 질문에 필요한 Semantic Table·Semantic Column 을 고르는 일 — node `SCHEMA_LINKING`(`schemaLinking`), 옛 이름 `TABLE_SELECTOR` | 스키마 링킹, Table Selector(옛 node 이름) |
| Expression Linking | 고른 Semantic Table 범위의 Expression 가운데 질문에 필요한 것을 고르는 일 — node `EXPRESSION_LINKING`(`expressionLinking`). 끄면 lexical 검색이 고른다 | 표현식 링킹 |
| Linking / Classification | Decision Node 의 두 종류 — Linking 은 후보 여럿 가운데 뒤 단계가 쓸 것을 모두 고르는 node(SCHEMA_LINKING·EXPRESSION_LINKING)라 질문 Coverage 와 결과 크기로 재고, Classification 은 정해진 선택지 하나를 고르는 node(LABEL_REVIEW·ANALYSIS_INTENT·STARTER_HARVEST)라 정확도로 잰다 | 연결형, 분류형 |
| Column Label | 결과 column 의 표시 이름 | Header(무엇이 머리 column 인가는 다른 것), 열 이름(결과 column 을 가리킬 때만), Alias(MCP Server 의 Alias 는 다른 것) |
| Saved SQL | 다시 돌리려고 저장해 둔 SQL 한 건 — 사람이 DB 화면에서 이름 붙여 저장한 것, 보고서가 dataset 마다 만든 것, Data Endpoint 가 파라미터째 든 것 셋이 한 거처(`quvi_sql_bookmark`)에 살고 누가 만들었나(`source`)로 갈린다. DB 화면 목록에 서는 것은 사람이 저장한 것뿐이다. code·DB·wire 의 `bookmark` 식별자(`bookmarkId`·`/sql-bookmark` 등)는 옛 이름 그대로다 | bookmark(브라우저 즐겨찾기는 다른 것), 북마크(브라우저 즐겨찾기는 다른 것), stored SQL(turn 항목 등 다시 돌릴 SQL 일반은 다른 것) |
| Data Endpoint | 보고서 화면 밖의 app(artifact 등)이 최신 행을 얻도록 SELECT 하나를 MCP tool 호출로 부르는 손잡이(`endpointId`)로 바꿔 둔 것 — 부를 때마다 부르는 사람의 권한으로 다시 돌고(cache 없음), 행은 일반 사용자에게 가리는 만큼 가려서 나간다. 승인받은 쓰기를 들 수도 있다. SQL·파라미터는 Saved SQL(`source=ENDPOINT`) 한 건에 산다 (`mcp_server_forward.md`) | 데이터 엔드포인트, Endpoint(MCP Server·LLM 공급자의 주소는 다른 것) |
| Starter Question | 대화를 시작하기 전에 보여 주는 추천 질문 | Suggested Question(답변 뒤 후속 추천은 다른 것), Example(Training Example 은 다른 것) |
| DB Source | 고객 data source 하나의 등록 단위 — 문법·전송 방식·접속 좌표·자격증명을 함께 든다 | Connection(연결 동작·대기를 가리킬 때만), Datasource |
| Execute as subject | DB Source option — 실행을 요청자·담당자의 DB 신원으로 session 을 바꿔 내보낸다 (`SET ROLE` 류) | Impersonation, 실행 주체로 실행, Run as user, Proxy auth(Oracle 기제 이름으로만) |
| MCP Server | 연결된 외부 MCP server. agent 가 쓰는 MCP Server 에는 quvi-data 자신의 MCP 서버가 표면마다(데이터·보고서) '내장 MCP Server' 로 하나씩 든다 — 읽기만 할 수 있고 등록·수정·삭제 대상이 아니다 | Tool Server |
| Webhook | QUVI 가 밖으로 알리는 곳 하나 — 등록한 URL 로 POST 를 보낸다. MCP Server 와 한 목록에 종류만 달리해 들고 같은 MCP Server Version 승인을 거친다. 다른 기능은 URL 이 아니라 그 Alias 로 고른다. tool 을 내지 않는다 | Callback, Hook(Claude Code hook 은 다른 것) |
| MCP Gateway | 대화가 부르는 tool 호출이 지나는 관문 — Tool Policy·Guardrail·호출 기록·신원 연결을 한 자리에서 보는 화면 | Gateway(PROXY 실행 mode 의 gateway 는 다른 것), Tool Gateway |
| MCP Event | 운영자가 정한 데이터 조건(SELECT 하나)을 MCP client 가 구독해(또는 운영자가 Notification 받는 곳으로 구독해) 조건이 맞으면 알림을 받는 기능, 그리고 그 event 조건을 요청·승인하고 구독을 보는 화면(QuFeed 묶음)의 이름 — event 조건 하나가 MCP Events 확장의 event 하나이고, 조건 SQL 은 구독한 사람의 신원으로 돈다. 실험 기능이고 기본 꺼짐이다 (`mcp_event.md`) | Data Alert, Event(MCP Events 확장의 일반어로만), 데이터 알림, Alert |
| Tool Policy | tool 마다 누가 부를 수 있는가 — 역할·Universe·이름을 올린 사람 | Access Rule(data 접근 규칙은 다른 것), Tool Permission |
| Guardrail | quvi 로 들어오는 사람 입력과, 바깥 agent(MCP)든 quvi 안의 agent 든 부르는 모든 tool 의 인자(Inbound)와 결과(Outbound)를 같은 정책으로 검사하는 규칙 묶음 — 들어온 문으로 정책이 갈리지 않는다. 정책을 정하고 시험해 보고 걸린 기록을 읽는 것은 MCP Gateway(대화가 부르는 tool 호출이 지나는 관문)의 일이다. 규칙과 모드는 배포 층(모든 호출)과 Universe 층(그 Universe 사람의 호출에 더해진다) 두 층에 산다. 상시 모드는 Monitor(잡기만)와 Enforce(Block·Mask 적용)이며, 읽기 전용 SQL 검사·Access Rule·Tool Policy 같은 결정적 관문을 대신하지 않는다 (`mcp_guardrail.md`) | Input Guardrail(방향이 둘이라 Input 만 가리키지 않는다), Content Filter, Prompt Firewall, 가드레일(산문 표기로만) |
| QuFeed | 사람 없이 데이터를 지켜보고 대화를 열거나 밖에 알리는 설정 묶음 — Trigger·MCP Event·Notification (화면 묶음명). 묶음의 항목이 하나라도 켜진 배포에만 선다. Issue 종류 QuFeed 는 받는 곳 하나와 보낸 Trigger 하나의 Notification 이 모이는 Issue 다 — agent 가 보낼 때마다 보낸 그대로가 댓글 한 줄로 쌓이고, 받은 사람이 메일로 답한 응답도 그 댓글이 된다 | |
| Resources | Universe · DB Source · Pipeline · MCP Server · MCP Gateway · License · Query Guard · Resources Version 묶음명 (화면 묶음명 — web_quvi 는 License 자리에 API Key 를 둔다) | Sources(DB Sources 는 DB Source 의 복수다) |
| Context | Semantic Layer · Agent · Version · Code Mapping · Column Label · Suggestions · Prospector · Eval 묶음명 (화면 묶음명) | Semantics, Modeling |
| Inbox | 사람이 처리할 것이 들어오는 화면 — 나에게 맡겨진 Issue, agent 가 연 질문, 답을 기다리는 VOC. 어느 화면 묶음에도 들지 않고, 그 안의 한 건은 계속 Issue 다. 기다리는 일의 수는 맡겨진 열린 Issue 와 답을 기다리는 VOC 를 합친 것이다 (옛 화면 이름 `Issues`) | Issues(화면 이름으로), Notifications(QuFeed 의 Notification 은 다른 것) |
| Trace | session·workflow 관측 화면 | Log(Audit Log·Slow Log·Verdict Log 는 다른 것), History(Version 의 Main History 는 다른 것) |
| Session / Workflow | 대화 단위 / 질문 한 건의 실행 단위 | Conversation(VOC 의 Conversation 은 다른 것), Run(실행 button 과 Eval Run 은 다른 것) |
| 에이전트 | 사람마다 하나인, 그 사람의 Session 들을 찾고 열고 말을 거는 Session — 처음부터 켜져 있어 사이드바 맨 위에 서고, 각자 설정에서 끈다. 영문 화면에서는 Agent. 대화를 가리켜야 하는 문장에서는 "에이전트 대화"라고 쓴다. spec 과 code 의 개념 이름은 default chat 이다 (`sub_session.md`) | 기본 채팅(code 주석에서 default chat 을 이르는 말은 다른 것), 기본 세션, 메인 채팅, 메인 대화, 메인 세션, 비서, Default chat(spec 과 code 의 개념 이름은 다른 것), Main chat, 홈 채팅 |
| CallHuman | 에이전트가 자기 대화의 주인에게 한두 문장을 전하고 울리는 내장 도구 (`sub_session.md`) — quring 에 등록된 다른 사람을 부르는 도구가 아니다. 사람이 읽는 화면 문장에서는 도구 이름 대신 "부른다"고 쓴다 | CallPerson(은퇴한 이름 — People 은 quring 에 등록된 계정이라 그중 누군가를 부르는 것으로 읽힌다) |
| 서브 세션 | 에이전트(default chat)가 일을 맡기려고 연 Session — 그것을 꺼도 보통 Session 으로 남고, 다른 서브 세션을 열지 못한다. 영문 화면에서는 Sub-session (`sub_session.md`) | 하위 대화, 자식 세션, Child session, 서브 에이전트(한 turn 안에서 도는 것은 다른 것) |
| 채팅방 | 사람끼리 말하는 Session — 에이전트와의 Session 목록에 서지 않고, 에이전트는 `@` 와 제품 이름(배포의 설정, `quring.md` QRG-I7)으로 부를 때만 답한다. 종류는 셋이고 바뀌지 않는다: 두 사람의 1:1, 여러 사람의 단체방(영문 Group chat), Group 하나를 따라가는 공지방(영문 Notice Room). 영문 화면에서는 Room (`messages.md`) | Channel(말이 들어오는 문은 다른 것), Thread(JVM thread 는 다른 것), DM, Group room(quring 의 Group 은 다른 것), 대화방 |
| 메시지 | 사이드바에서 채팅방의 목록과 방을 여는 자리 — 영문 화면에서는 Messages. 확인할 메시지는 AI 대화까지 든 다른 목록이다 (`messages.md` MSG-I22) | Messenger |
| 공지방 | 채팅방 가운데 참가자가 Group 하나를 그대로 따르고 정한 사람만 쓰는 것 — 영문 화면에서는 Notice Room. 화면 위에 잠시 뜨는 Announcement 와 다른 것이다 (`messages.md` MSG-I20) | Announcement(다른 것), 공지 채널, Broadcast |
| 묻는 순서 | 에이전트가 어떤 일로 사람에게 물을 때 누구에게 어떤 순서로 묻고 한 차례마다 얼마나 기다리는지를 이름 붙여 정해 둔 것 — 영문에서는 Ask Order. 에이전트는 이름으로 고를 뿐 사람과 순서를 바꾸지 못한다 (`ask_order.md`) | Escalation Policy, 결재선 |
| 비우는 날 | 사람이 자리를 비운다고 스스로 말해 둔 날들 — 영문에서는 days away. 그날에는 묻는 순서가 그 사람을 바로 건너뛴다 (`ask_order.md`) | 부재 설정 |
| 공휴일 | 회사 전체가 쉬는 날의 목록 — 영문에서는 Holidays. 묻는 순서의 근무 시간이 이날은 흐르지 않는다 (`ask_order.md`) | |
| 작업창 | 대화 왼쪽에 여닫는, 그 사람의 AI Session 목록 — 찾기·새 대화·고정·삭제를 여기서 한다. 영문 화면에서는 Work (`conversation_list.md`) | 작업 목록(할 일을 적은 목록은 다른 것), Work window |
| 작업 기록 | 대화 오른쪽 판에 펴는, 한 turn 이 부른 도구와 인자·성패·도중의 말 — Trace 와 달리 그 대화를 보는 사람의 것이다. 영문 화면에서는 Work log | 도구 로그, Tool log |
| 둘러보기 | 여는 앱의 목록과 마켓을 탭으로 함께 둔 화면. 영문 화면에서는 Explore (`market.md`) | 앱 스토어 |
| Support Call | turn 밖에서 LLM 을 한 번 부른 기록 — 발화 재작성·문서 설명처럼 질문 한 건이 아니고 붙을 turn 도 없는 호출. 한 건이 Workflow 하나(Node 하나)다. 끝난 turn 을 읽는 라벨 검토는 Support Call 이 아니라 그 turn 의 Node 다 | Auxiliary Call |
| Statistics | Trace 가 보여 주는 집계 — 한 기간의 Workflow 를 질문 묶음·질의 유형·Table selection 비율로 센다 | 분석 근거(답변 하나의 Semantic Layer 후보·채택과 Semantic Table 별 page 의 이름이다), Overview |
| 조회 정보 | SQL & 데이터 화면에서 한 결과에 적용된 권한·조회 기준·분석 근거를 함께 담은 정보 — 보일 것이 하나도 없으면 없다. 권한 고지는 여기 들지 않는다 | 결과 정보 |
| Agent | Workflow 가 지나는 node 들과 그 설정 — NL2SQL · BOT(콘솔 대화의 agent · Prospector) · Orchestrator 와, 어느 agent 에도 속하지 않고 한 번 부르고 끝나는 node 를 모은 Utility 로 묶인다 (Context 묶음의 화면 이름). 바깥에서 MCP 로 붙는 agent(MCP client)는 이것이 아니다 | Pipeline(데이터를 원천에서 받아 싣는 Pipeline 은 다른 것), Flow, Graph(Join Graph 는 다른 것), QuviBot(은퇴한 이름 — 도구 묶음은 operator tools, 에이전트는 agent) |
| AgentOps Agent | quring 의 agent 가 QUVI 의 agent 들 — Universe 의 질문 agent 가 읽는 Semantic Layer·context·prompt·tool 정의, 그것을 채점하는 Eval, 그것이 한 일의 trace·log — 을 보살필 때 맡는 역할이다. 보고·재고·고치는 일은 agent 가 하고 판정은 사람이 한다. 별개의 agent 가 아니라서 자기 정체성·설정·화면·일정이 없고, 같은 도구를 데이터 문으로 부르는 어느 agent 에도 같은 조건이 걸린다 | AgentOps(`Agent` 없이 쓰지 않는다 — 같은 이름의 관측 SDK 제품과 구별한다) |
| Node | Agent 의 한 단계 — Settings 에서는 prompt·tool·LLM override 가 붙는 설정 단위, Trace 에서는 그 단계의 실행 기록 (열 머리·카드 제목) | Step(Schedule 의 Step 은 다른 것), Stage |
| Effort Preset | 한 질문이 도는 생각 수준 단계 — 생각 안 함·낮음·보통·높음 넷으로 고정이다. node 설정이 단계마다 그 node 의 생각 수준을 정하고, 질문은 Chat 에서 사람이, 또는 API·MCP 호출이 고른 단계(없으면 version 의 기본 단계)로 돈다 | 생각 수준 프리셋, Thinking preset, Effort tier, 프로필(Eval Profile·Column Profile 은 다른 것) |
| Pass 단계 | Eval Case 마다 정하는 가장 낮은 Effort Preset — 그 단계와 그 위 단계로 돈 Eval Run 은 이 케이스에서 Pass 해야 한다. 정하지 않아도 된다 | 통과 단계, 합격 단계, 통과 수준 |
| Train / Held-out | Eval Case 가 Eval 에서 서는 두 쪽 — Train 은 판정 상세를 읽고 고치는 데 쓰고, Held-out 은 건수로만 읽어 고친 것이 일반화했는지 잰다. 정하지 않으면 case_key 로 정해 다섯에 하나가 Held-out 이다 (`eval_infrastructure.md` TI-I99) | test set(Query Guard bench 의 SQL 묶음은 다른 것), 검증 세트, 홀드아웃 |
| Slow Log | 지연 신호 목록(신호 필터에서 `ERROR 로그` 를 고르면 로그 수준이 ERROR 인 줄). 한 줄은 Time · Source · Signal · Message (열 머리) — 이 `Signal` 은 Trace 목록의 `Signals` 와 다른 것이다 | |
| VOC | 사용자가 받은 답변에 남긴 이의 — 운영자에게는 종류가 VOC 인 Issue 로 열리고, 거기서 신고자에게 답한다 | Feedback, Report(저장한 보고서를 가리킬 때만) |
| Issue | Universe 안에서 누가 언제까지 무엇을 고치는지 남긴 작업 한 건 — 담당자·기한·종류·연결을 들고, 닫는 연결로 가리킨 Branch(또는 그 Pull Request)가 merge 되면 닫힌다(Pull Request 는 닫지 않는 참조로도 가리킨다. 종류 VOC 는 merge 로 닫히지 않고, 운영자가 닫는다 — 신고자에게 답하지 않고도). 사람이 남긴 작업(Work) 말고도, VOC 처럼 Issue 의 한 종류로 agent 가 열어 사람이 선택지를 고르거나 자유 답을 써서 닫는 질문(Question)이 있다 — 따로 여는 도구 없이 Issue 를 여는 길로 열리고, 질문은 일반어라 제품 어휘로 세우지 않는다 | Ticket, Work item |
| Conversation | VOC 하나에서 신고자와 운영자가 주고받은 말 | Thread(JVM thread 는 다른 것), Replies |
| Notification | quvi-data 가 직접 내보내는 알림 한 건 — 부른 사람이 쓴 제목·글과 근거 표 하나를, 그 사람의 Universe 에 이름 붙은 받는 곳(메일 주소 또는 Webhook)으로 보낸다. 받는 곳·받는 곳마다의 SQL 조건·보내기 전 조건은 Universe 마다 운영자가 정한다. 데이터 표면 도구 `SendNotification`, 운영자가 MCP Event 를 받는 곳으로 건 구독, 받는 곳에 고른 종류의 Issue 가 열린 것, 그리고 Pipeline 의 실패·신선도 초과가 만든다. 그 설정 화면의 이름도 `Notification` 이다 | |
| Anomaly Watch | Universe 의 질의 이력을 점검해 과도한 조회·비정상 시간대·반복 조회·이상 질의 패턴을 가려내 Detection 으로 남기고 Prospector 화면과 Notification 으로 보이는 기능. Universe 마다 켜고 기본은 꺼짐이다. 건수·시간대는 규칙 점검이, 질의의 의도는 Prospector 가 읽고 가린다. 자기 화면은 없다 (`anomaly_watch.md`) | Anomaly Detection, Query Monitoring, 이상 탐지 |
| Detection | Anomaly Watch 가 가려낸 비정상 조회 한 건 — 사용자·갈래·걸린 이유·심각도·확인 상태를 든다. 확인(Confirmed)·오탐(False positive)으로 처리하면 상태만 바뀌고 지워지지 않는다 | Alert(MCP Event 의 금지어), 이상 알림 |
| Announcement | 운영자가 모든 사용자에게 알리는 공지 | Notice(Console chat 의 Notice — 대화 밖에서 오는 봇 메시지 — 는 다른 것), Banner |
| Orchestrator | chat 의 turn 맨 위에서 요청을 보고 도구를 차례로 부르는 agent — quring-agent 가 돌리고, 데이터는 quvi-data 의 데이터 표면(MCP)을 client 로 불러 얻는다. quvi-data 에는 Agent 분류·node 설정의 이름으로만 남는다 | Supervisor(ADR 0040 이 걷은 옛 분류 layer), Router, Planner |
| quvi-data | 데이터 agent 서버 — Semantic Layer·Document Index 를 돌리고, MCP 문 하나(`/mcp/data`, 별칭 `/mcp`)를 연다. 저장소의 모듈(`quvi-data/`)·이미지(`ghcr.io/daquv-core/quvi-data`)의 이름이다. 소문자 그대로 쓰고 번역하지 않는다. `quvi` 는 이 서버가 아니라 quvi-data·quring-agent·quring-web 을 함께 부르는 제품 전체의 이름이고, 사람이 보는 제품 이름은 QUVI 그대로다. 옛 이미지 이름 `ghcr.io/daquv-core/quvi` 도 같은 이미지로 계속 나가고, 고객 배포에 박힌 이름(compose 서비스 `quvi`·`QUVI_*` 키·Java 패키지 `com.daquv.quvi`)도 그대로다. MCP 문은 경로(`/mcp/data`)로 부른다 — data-mcp 는 서버 이름이 아니다 | Data MCP, 데이터 MCP, data-mcp(서버 이름으로), quvi(제품 이름 QUVI·quring 전체·옛 이미지 이름·Java 패키지를 가리킬 때는 다른 것) |
| quring | 사람(로그인·역할·Group)·대화(Session·Workflow)·앱·Conversation Trigger 를 맡고 quvi-data 를 MCP 서버 하나로 붙이는 제품의 부분 — 저장소의 모듈 `quring-agent`·`quring-web`(옛 이름 `quvi-agent`·`quvi-web`)이 함께 만든다. 소문자 그대로 쓰고 번역하지 않는다. 표(`quring_*`)·권한(`quring.*`)·compose(`docker-compose.quring.yml`)가 이 이름이고, `quvi_*` 는 quvi-data 의 표다. quring 은 MCP 서버 quvi-data 의 인가 서버이고, 사람이 다른 quring 이나 MCP client 에서 이 quring 을 다루는 자기 MCP Server(`/mcp/quring`)를 하나 낸다. 환경변수 접두어는 `QUVI_AGENT_*`·`QUVI_WEB_*` 이다(옛 `QUVI_AGENT_*`·`QUVI_WEB_*` 는 읽지 않는다) | quvi-platform, quvi_platform |
| Chat | 고객 대화 화면 (chat part) | |
| SQL agent | NL2SQL agent 안에서 SQL 을 쓰고 실행하는 node — node `sqlAgent`, node 설정·Trace 에 찍히는 이름이 이것이다. NL2SQL agent 의 node 는 SCHEMA_LINKING → SQL_AGENT → LABEL 이고, Orchestrator·BOT 과 함께 agent 셋으로 센다 | quvi 호출(quvi 는 제품 전체의 이름이다) |
| Settings | 배포 설정 화면 | Config(Config Binding 은 다른 것), Preferences |
| Signup Code | 가입 초대 code | Invite(채팅방에 사람을 더하는 것은 다른 것) |
| API Key | 외부 호출 key | Token(LLM token 은 다른 것) |
| License | 배포 하나에 하나, Daquv 가 서명해 건넨 사용 허가 — 사람이 적는 것은 배포처 이름·기한·설명(선택) 셋이고, 값은 배포의 `.env` 의 `QUVI_LICENSE` 다. 각 컴포넌트가 스스로 검증하고, 기한이 지나면 작동하지 않되 DB 는 그대로 둔다. 주소·IP·DB 어디에도 묶지 않는다. 그것을 읽기만 하는 Resources 묶음의 화면 이름이기도 하다 (`deployment.md` DEP-D23) | License Key, 라이선스, API Key(외부 호출 key 는 다른 것) |
| System Admin | 역할 — Universe 조립·해체, DB Source, API Key, 배포 설정 | 시스템 관리자, Super Admin, Master(은퇴한 등급 이름 — 사람의 권한은 역할뿐이다) |
| Access Admin | 역할 — 사람을 만들고 지우고 역할을 주고 거둔다 | 권한 관리자, Security Admin |
| Universe Admin | 역할 — 자기 Universe 안의 운영(파이프라인·테스트·지식·배정·Signup Code) | Universe 운영자, Universe Operator, Admin(은퇴한 등급 이름) |
| Semantic Layer Editor | 역할 — Semantic Layer 단계의 맨 아래. Semantic Layer 를 branch 에서 고치고 PR 을 연다 | SL 편집자, Modeler |
| Semantic Layer Approver | 역할 — Editor 가 하는 일에 더해, 남이 연 PR 을 승인하고 merge·revert 한다. 자기 PR 은 다른 Approver·Maintainer 가 들인다 | SL 승인자, Reviewer |
| Semantic Layer Maintainer | 역할 — Approver 가 하는 일에 더해, 자기 PR 을 승인 없이 main 에 들이고 남의 PR 을 merge 하지 않고 닫는다 | SL 관리자, SL Master, Owner(Semantic Table Owner 는 다른 것) |
| Auditor | 역할 — 이력·diff·승인 기록·Audit Log 와 운영 기록을 읽고, 댓글·Question·Suggestion 으로 말만 남긴다 | Viewer |
| 앱 | quring 위에서 화면 한 칸을 맡아 도는 것 하나, 영어로는 App — 묶음(HTML·JS·CSS)과 manifest 로 올라가고, 데이터·설정은 manifest 가 선언한 MCP 도구로만 다룬다. 제품이 싣는 것도 조직이 올리는 것도 사람이 만든 것도 이 이름이고, 셋은 수식어로 가른다(제품이 싣는 앱 · 조직이 올린 앱 · 사람이 가진 앱). 보고서·대시보드는 따로 있는 종류가 아니다 — 그렇게 만들던 것은 모두 앱이고, 첫 화면으로 지정해 둔 것은 로그인하면 열리는 앱이다. 사람이 대화에서 만드는 동안의 초안은 Canvas 에 있고, 저장해야 앱이 된다. 이 표의 다른 말과 달리 언어마다 표기가 다르다 — 한국어 문장은 "앱", 영어 화면 문장과 agent 가 읽는 글은 문장 안에서 소문자 app, spec 산문은 App. PC·휴대폰에 설치하는 것은 이 말이 아니라 데스크톱 앱(desktop app)·휴대폰 앱(phone app)이고, 헷갈릴 자리에는 반드시 그렇게 적는다 | Quvi App(은퇴한 이름), 커스텀 앱, Custom App, pre-built 앱, pre-built app, 대시보드(BI 도구의 것은 다른 것) |
| 첫 화면 | 사람이 로그인하면 열리도록 지정한 앱 하나의 자리, 영어로는 first screen — 한 사람에게 하나이고, 다른 앱을 지정하면 옮겨 간다. 집 아이콘으로 그린다. 지정하지 않은 사람은 대화 화면에서 시작한다 | 별표(로그인하면 열리는 앱을 가리킬 때), star(로그인하면 열리는 앱을 가리킬 때), 시작 앱, 홈 앱 |
| 보이스 | 말로 quring 을 쓰는 음성 기능 전반 — 사람의 말을 듣고 말로 답한다. 앱 화면에서는 열린 앱을 함께 보며 묻고 답하고 일을 시키며, 앱을 처음부터 설명하는 것은 부탁받으면 하는 일의 하나다. 소리 물결 아이콘으로 그린다(마이크 아이콘은 마이크가 닫힌 것을 보일 때만 쓴다). 영어로는 Voice. 이름 앞에 배포의 제품 이름이 붙고(`{product} 보이스`·`{product} Voice`, `quring.md` QRG-I7) 코드에는 제품 이름을 박지 않는다. 말한 것을 콘솔의 칸에 그대로 적는 것도 보이스가 한다. 다른 프로그램의 창에 말로 쓰는 받아쓰기(dictation)는 이것이 아니다 | 음성 모드, Voice Mode, 음성 비서, 프레젠테이션(이 기능을 가리킬 때), Presentation(이 기능을 가리킬 때) |
| Group | quring 이 사람을 묶는 단위 — 한 사람이 여럿에 들고, 고객사 IdP 가 SCIM 이나 로그인으로 넣은 것(IdP 쪽에서만 바뀐다)과 quring 에서 만든 것이 있다. Group 이 Universe 에 이어져 그 구성원이 그 Universe 에 서고, 구성원이 쓸 것을 좁히기만 하며, Memory·Skill 을 구성원과 나눈다. 배포 하나가 회사 하나라 Group 위의 층은 없다 (`quring_identity.md`) | 그룹(표기는 Group), Department(부서는 Request Attribute 의 값이다), Tenant(배포 위의 층은 두지 않는다), Batch(Suggestion 묶음은 다른 것) |
| Custom Role | 역할 — Access Admin 이 이름을 붙여 만들고 사람에게 준다(직접, 또는 IdP 매핑으로). quring 에서는 Access Admin 이 준 Permission 만큼 열고, data 면에서는 아무것도 열지 못하며 Approval Rule 이 승인할 사람으로 가리킬 때만 힘이 생긴다 | 커스텀 권한(그 역할이 가진 것은 Permission 이다) |
| Permission | 부품(제품·제품이 싣는 앱·확장 MCP Server)이 선언하는 quring 행위 하나 — 고객은 만들지 못하고, 내장 역할은 부품이 정한 만큼, Custom Role 은 Access Admin 이 준 만큼 갖는다 | 권한 항목, Capability, Scope(OAuth 의 scope 는 다른 것), Tool Permission(Tool Policy 는 다른 것) |
| Approval Rule | Universe 가 승인이 필요한 동작 하나마다 정하는 방법 — 승인 방식(Built-in · External), 승인할 사람(Custom Role 또는 Universe Admin), Permit 의 최장 기간 | Approval Policy(Review policy 는 다른 것) |
| Approval Request | 사람이 승인이 필요한 동작 하나를 하게 해 달라고 낸 신청 한 건 — Pending · Approved · Rejected · Canceled · Revoked | 해제 요청(Masking Release 의 신청은 이 말로 부른다) |
| Permit | 승인으로 얻은, 범위와 기간이 있는 허가 — 기간이 끝나거나 거둬지면 다음 읽기부터 사라진다 | 허가증, Grant(Role 을 주는 일은 grant 다) |
| Masking Release | Masking 으로 가려진 자기 결과의 행을 승인받은 기간 동안 보는 일 — 승인이 필요한 동작의 첫 항목 | 마스킹 해제 권한, Unmask |
| Semantic Table Owner | 한 Semantic Table 을 계속 맡는 담당자(현업·IT) — 그 Semantic Table 이 바뀌는 PR 은 오너 승인이 있어야 merge 된다 | Model Owner(은퇴한 이름), 모델 오너, Data Steward |
| Operator | 사람이 유발하지 않은 실행이 누구의 권한으로 나가는가 — Document Query·Code Mapping 수집에 얹는 담당자 (열 머리). spec 산문의 소문자 operator 는 이 용어가 아니다 — 그 spec 이 정의에서 역할(Universe Admin·System Admin)로 풀어 둔다 | Owner(Semantic Table Owner 는 다른 것), Runner |

## 화면 골격의 공통어

같은 뜻엔 같은 말 하나만 쓴다.

| 자리 | 표기 | 쓰지 않는 말 | 한국어 표기 |
|---|---|---|---|
| 행 조작 열 머리 | Actions | Operations, Manage, 작업 | 관리 |
| 상태 열 | Status | State | 상태 |
| 만든·바꾼 시각 | Created / Updated | Created At, Modified, Registered | 생성 / 수정 |
| 시작·끝 시각 | Started / Ended | Start, End, Finished(완료 의미일 때만) | 시작 / 종료 |
| 걸린 시간 | Elapsed | Duration, Took, Latency | 소요 시간 |
| 다시 볼 만한 turn 의 표식 | Signals | Flags, Warnings, Alerts, Issues(Issue 는 다른 것) | 신호 |
| 분석 근거의 단계 칩 — Semantic Layer 후보(`Candidate`·후보, Query Guard Pool 의 Candidate 와 다른 것이라 not-term)가 답변 SQL 에 이르기까지의 나머지 세 단계 | Looked up / Selected / Used | Picked, Chosen, Found, Fetched, 고름, 찾아봄 | 조회 / 선택 / 사용 |
| 목록 위 건수 요약의 축 | turns / error / signals | Total(표 안의 열은 다른 것), Count(표 안의 열은 다른 것), Failures | turn / 오류 / 신호 |
| 만료 | Expires | Expiry, Expiration | 만료 |
| 마지막 사용 | Last Used | | 마지막 사용 |
| 이름 / 종류 | Name / Type | Title(제목일 때만), Kind | 이름 / 종류 |
| filter 전체 | All | Any, Everything | 전체 |
| 검색 실행 | Search | Find, Query(질의 그 자체를 가리킬 때만) | 검색 |
| 새로 만들기 | New | Create, Add(기존 목록에 항목을 더할 때만) | 새로 만들기 |
| 저장 / 취소 / 삭제 / 편집 / 닫기 | Save / Cancel / Delete / Edit / Close | Submit, Remove(목록에서 빼는 것은 다른 것), Modify | 저장 / 취소 / 삭제 / 편집 / 닫기 |
| 실행 / 중지 / 새로고침 | Run / Stop / Refresh | Execute, Abort, Reload | 실행 / 중지 / 새로고침 |
| 켬 / 끔 / 전역 따름 | On / Off / Global | Enabled, Disabled, Default | 켬 / 끔 / 전역 따름 |
| loading 빈 상태 | Loading… | Please wait | 불러오는 중… |
| 누른 일이 진행 중 | Running… | Processing, Please wait, Checking…, Validating… | 실행 중… |
| 결과 없음 | No results | Empty, Nothing found | 결과 없음 |
| 사이드바의 확인할 메시지 — 이 사람의 답·승인을 기다리거나 읽지 않은 말이 있는 대화의 목록 (`conversation_list.md`). 제품 어휘 Notification(밖으로 내보내는 알림)과 Inbox 는 다른 것 | Messages to check | Notifications, Alerts, Activity, Inbox(Inbox 화면은 다른 것), 알림, 알림함, 최근 메시지 | 확인할 메시지 |
| quring 의 하나뿐인 설정 화면과 사이드바의 그 줄 — 대화가 작동하는 데 필요한 것(LLM 제공자·모델, Claude·Codex 계정, 어댑터의 모델)만 담는다. 탭은 모델(Models)과 Claude·Codex 계정(Claude and Codex accounts) 둘이다 (QRG-I8) | Agent settings | 나의 설정, Settings(quvi-data 의 배포 설정 화면은 다른 것) | 에이전트 설정 |
| 사람의 답이나 승인을 기다리는 대화의 표시 | Human needed | Needs you, Pending, 대기 중 | 확인 필요 |
| 사람이 읽는 화면 문장에서 Conversation Trigger 를 부르는 말 — 사람이 시켜 두어 스스로 도는 일 | Scheduled work | Job, Automation, 예약, 자동화 | 시켜 둔 일 |
| 등록한 MCP Server 의 도구 하나에 붙여 그 결과를 그리는 HTML 한 장 — 서버·도구마다 하나를 배포 전체에 두고, 서버를 등록할 수 있는 사람이 대화에서 붙이고 되돌린다 (`tool_screen.md`). 앱이 아니라서 주인·공유가 없고 첫 화면으로 지정할 수 없으며 앱 목록에 나오지 않는다 | Tool Screen | Tool Card, Tool View, 툴 화면 | 도구 화면 |
| 제품 어휘 앱의 영어 표기 | App | | 앱 |
