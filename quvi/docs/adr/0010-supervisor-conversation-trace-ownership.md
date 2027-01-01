# 0010. Supervisor 통합 + conversation/trace ownership 재정착 — Decision Record

> ⚠️ **Superseded by ADR [`0040`](0040-supervisor-nl2sql-absorption.md)** (2026-07-04) — supervisor→nl2sql 흡수.
> 이 ADR 이 정착시킨 supervisor 통합·소유권 재정착은 0040 에서 supervisor agent 제거로 대체됐다 —
> 세션·conversation·trace 소유는 이제 nl2sql 진입 계층(`sessionId` 게이트)이 가진다. 아래 본문은
> 2026-05-21 결정의 역사적 기록으로 보존한다.
>
> Date: 2026-05-21
> 영향 도메인: `conversation.md`, `trace.md`, `web_integration.md`, `nl2sql_runtime.md`

## 0. 요약 / TL;DR

supervisor agent 가 quvi 로 통합되면서 conversation 영속화와 trace 4계층의 owner 를
재정착한다: (1) message ownership 을 quvi → web_quvi(`chat_message`) 단일 owner 로
이전, (2) parent/child workflow 폐기 — 한 turn = 한 workflow(같은 workflowId 전달),
(3) 4계층 trace(Session/Workflow/Node/Generation)는 quvi DB 단일 owner, (4) chat 진입
workflowId 는 서버(quvi/supervisor)가 발급.

## 1. 맥락 / Context

이전 모델: web_quvi 의 chat part 가 자기 conversation 상태(Session·Workflow·Message)를
자기 DB 에 박아두고, quvi 에는 NL2SQL 호출당 workflow 만 전달했다. supervisor agent 가
quvi 안으로 들어오면서 conversation history·thread·waiting 을 quvi 가 직접 다뤄야 했고,
이 과정에서 두 기존 가정이 깨졌다:

- **message dual-write**: quvi(`quvi_message`)와 web_quvi(`chat_message`)가 사실상 같은
  데이터를 양쪽에 적재. 정당화("supervisor 가 LLM input 용 condensed history 를 자기 DB
  에 보관, lifecycle/truncation 정책이 다르다")는 supervisor 가 실제로 truncation/요약
  정책을 갖고 있지 않아 약했다.
- **parent/child workflow**: supervisor 가 sub-agent 위임 시 child workflow 를 따로 발급
  하던 모델이 한 발화의 실행 흐름을 두 workflow row 로 갈라놓았다.

## 2. 결정 / Decision

1. **conversation 영속화(Session/Workflow lifecycle)를 quvi 가 흡수.**
2. **message ownership 이전: web_quvi `chat_message` 단일 owner.** supervisor 는 자기 DB
   에 message 를 영속화하지 않는다. chat 진입에서 history 가 필요하면 web_quvi 가 chat
   request 에 동봉해 보낸다 — direct NL2SQL caller 의 `conversationContext` 와 동일한
   stateless 모델.
3. **parent/child workflow 폐기 — 한 turn = 한 workflow.** supervisor 가 sub-agent(NL2SQL
   등)에 위임할 때 **같은 workflowId 를 그대로 전달**. (`Workflow.parent_workflow_id`
   컬럼은 B2B Liquibase 제약상 즉시 drop 하지 않고 NULL deprecated 유지.)
4. **4계층 trace(Session/Workflow/Node/Generation)는 quvi DB 단일 owner.** chat 진입
   workflowId 는 진입점(구 chat_quvi)이 아니라 **서버(quvi/supervisor)가 발급**.

## 3. 근거 / Why

- dual-write 제거로 drift 위험을 차단하고, chat 진입과 direct NL2SQL caller 가 history
  전달 방식에서 **대칭**이 된다(둘 다 request 에 동봉).
- parent/child 분리는 admin history view 가 supervisor row(`classifyIntent` 만) 만 보여주고
  NL2SQL 노드들(sqlAgent·respondent·label)은 안 보이는 **회귀**를 일으켰다. 한 turn 의
  모든 node 가 한 workflow tree 안에서 보이도록 회복(admin_quvi/chat_quvi 시절 모델).
- old chat_quvi 패턴이 이미 단일 영속화 모델로 검증돼 있어 위험이 낮다.

## 4. 함의 / Consequences

- **`conversation.md`** — I8(Session·Workflow 만 quvi owner, Message 는 web_quvi owner),
  message persistence(supervisor append → web_quvi append), history 전달(ChatRequest 동봉).
- **`trace.md`** — 4계층 entity 단일 owner, workflowId 발급자 분기(chat=서버 발급).
- **`web_integration.md`** — waiting registry 진입 경로별 owner(I8), workflowId 발급(I13).
- **`nl2sql_runtime.md`** — supervisor in-process caller contract(chat/direct/eval 동일),
  데이터 유무로 RESPONDENT vs `NODATA_RESPONDENT` dispatch.

## Appendix

### Changelog
- **2026-06-08** — `docs/spec/history/{conversation,trace,nl2sql_runtime}.md` sidecar 의
  결정 서사(2026-05-19~21)에서 salvage. history/ 폐지([../AGENTS.md](../AGENTS.md))에 따른
  backfill — 결정 자체는 2026-05-21.
