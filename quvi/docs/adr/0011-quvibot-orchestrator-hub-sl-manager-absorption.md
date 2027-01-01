# 0011. QuviBot = admin orchestrator hub + sl_manager 흡수 — Decision Record

> Date: 2026-05-29
> 영향 도메인: `quvibot.md`, `test_infrastructure.md`, `trace.md`, `tui.md`

## 0. 요약 / TL;DR

QuviBot 을 "admin context 편집 agent + autonomous loop 두 모드"의 overloaded class 에서
**operator-facing admin orchestrator hub** 로 reframe(2026-05-23)하고, 이어 별도 SL
improvement loop agent(sl_manager)를 제거해 그 도구(runTest + SL CRUD)를 QuviBot 단독
소유로 흡수(2026-05-29)한다. runTest 는 자동진단·실패그룹핑을 버리고 실행+실패보고만
하며, 진단은 `getWorkflowTrace` 로 분리한다.

## 1. 맥락 / Context

같은 `ExecuteQuviBot` class 가 두 완전히 다른 workflow — interactive admin 편집과
autonomous SL 개선 loop — 를 hosting 하면서 LoopMemory 의 일부 mode 가 적용 안 되고
LLM_EARLY_STOP 의 의미가 반전되는 등 **spec fracture** 가 생겼다. chat 측의
`Supervisor → NL2SQL agent` hub-worker 분리와 같은 패턴이 필요했다.

## 2. 결정 / Decision

1. **(2026-05-23 reframe)** QuviBot = operator-facing admin orchestrator hub. SL manager 는
   internal sub-agent 로 분리(`sl_manager.md` 신규), TUI Shift+Tab 모드 전환으로 진입.
2. **(2026-05-29 흡수)** sl_manager 제거 — autonomous loop / context reset / failure
   analysis sub-agent / LoopMemory orchestration 폐기. 그 도구를 QuviBot 단독 흡수.
   TUI 3모드 → 2모드(QuviBot / Gold Digger). `sl_manager.md` 삭제(편집 invariant 는
   QuviBot spec 이 이미 보유).
3. **runTest 재설계**: analyzeFailure + 실패 그룹핑 + semanticSlice 제거 → 실행 + 실패
   인스턴스 보고만. 진단은 운영자/agent 가 **`getWorkflowTrace`(신설)** 로 직접.
4. **Branch lifecycle 도구 제거**: `mergeBranch`/`closeBranch`/`listBranches` 를 QuviBot
   surface 에서 제거. QuviBot 은 auto-fork branch 안에서 context 편집만, lifecycle 은
   운영자가 admin UI / TUI slash 로.

## 3. 근거 / Why

- hub-worker 분리로 한 class 가 두 패러다임을 hosting 하던 spec fracture 를 해소.
- 흡수는 QuviBot 의 범용 multi-step 능력이 성숙해 별도 autonomous loop 의 명분이 사라진
  자연 귀결 — 2026-05-23 entry 가 예고한 점진 전환("building block 먼저 → 능력 성숙 →
  자연 흡수")의 실행.
- runTest 의 "실행"과 "진단" 책임 분리 — 진단은 trace 조회로 충분하므로 도구에서 자동
  진단을 들어낸다.

## 4. 함의 / Consequences

- **`quvibot.md`** — hub framing(I1), runTest contract(실행+보고만, I8 우선순위·상한),
  `getWorkflowTrace` 신설, branch lifecycle 도구 제외.
- **`test_infrastructure.md`** — 식별자/번호(`display_no`) 도메인, runTest addressing
  positional → display_no.
- **`trace.md`** — agent progress 영속화 owner.
- **`tui.md`** — 모드 전환 2모드화, `/test` 표면.

## 5. 의도된 비대칭

- orphan 어휘(`SL_MANAGER`/`CONTEXT_SUMMARY` node type, `WorkflowType.SL_MANAGER`, 관련
  seed)는 historical DB row 호환을 위해 코드에 잔존하나 실행 경로는 없다 — spec 본문/표
  에서는 다루지 않는다.

## Appendix

### Changelog
- **2026-06-08** — `docs/spec/history/{quvibot,test_infrastructure,trace,tui}.md` sidecar 의
  결정 서사(2026-05-23, 2026-05-29)에서 salvage. history/ 폐지 backfill — 결정은
  2026-05-23(reframe)~2026-05-29(흡수).
- **2026-08-23** — §3 의 근거 정정은 [ADR 0106](0106-no-autonomous-loop-tacit-knowledge-outside-workspace.md)
  에 있다. 본 ADR §3 은 흡수를 *"능력 성숙 → 자연 흡수"* 로 적었으나 실제 동인은 내부 역량이
  아니라 제품 성립 조건(고객 조직의 암묵지가 workspace 밖에 있어 자율 loop 의 전제가 깨진다)
  이었다. 결정·함의는 유효하므로 supersede 아님 — 근거만 이전한다.
