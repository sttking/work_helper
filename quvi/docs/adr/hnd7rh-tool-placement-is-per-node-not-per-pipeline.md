# hnd7rh. tool 의 배치 단위는 pipeline 이 아니라 node 다 — tool 의 pipelineTypes 를 걷는다 — Decision Record

> Date: 2026-10-02
> 영향 도메인: ui_ux (§5 비대칭 한 줄), context (I9), sl_version (I1), quvibot (name-contract 의 출처), mcp_server_forward (BOT·표면 catalog 의 출처 표기), analytic_layer (§7 seed 기본값)
> 관계: [0141](0141-pipeline-types-live-outside-the-version-axis.md) 의 **tool 부분을 되돌린다** — prompt·response format 의 pipelineTypes 와 그 저장소(Universe 단위, version 밖)는 그대로다.

## 1. 맥락 / Context

tool 의 `pipelineTypes` 는 "어느 Pipeline 이 그 tool 을 보는가" 였다. 0141 이 그 값을 Universe 단위로
옮기고, 고치는 창구를 설정 화면 Pipeline 탭의 pipeline 머리("Tools" button)에 두었다. 같은 화면의 각 node
에는 "Edit" 이 있어 그 node 가 실제로 쓰는 tool 을 고른다. 운영자에게는 tool 이름 체크리스트가 두 번 뜬다.

실물로 보니 두 단계가 하는 일이 없었다:

- **실행은 이 값을 보지 않는다.** 실제로 실리는 것은 node 의 `toolNameList` 뿐이다. 태그는 node 편집기의
  선택지를 거르고, 새 node 의 기본 tool 을 고르는 데에만 쓰였다.
- **tool 을 쓰는 node 는 pipeline 마다 거의 하나다** — NL2SQL 은 `SQL_AGENT`, BOT 은 `QUVI_BOT`, ALCHEMIST 는
  `ALCHEMIST`. "pipeline 이 볼 수 있는 후보" 와 "node 가 쓰는 것" 이 같은 고르기다.
- **둘인 곳은 그 단위가 틀렸다.** ANALYTICS 는 한 흐름이 아니라 질의 경로 밖의 일(보고서 저작·수정, bookmark
  분석, 채점표 초안 …)을 모은 묶음이고, tool 을 쓰는 `CUSTOM_REPORT_GENERATE`·`CUSTOM_REPORT_REFINE` 은
  서로 다른 tool 을 쓸 수 있다. 공통 후보가 설 자리가 없다.
- **배포에서는 필터가 사실상 꺼져 있었다.** 대부분 tool 이 universal(빈 태그)로 적혀, ANALYTICS 머리에
  Note·Semantic Layer 편집 tool 까지 수십 개가 "보인다" 로 떴다. 그 상태로 ALCHEMIST node 의 누락분 보정
  (union)이 태그를 기준으로 돌아, 태그가 universal 인 tool 은 ALCHEMIST 에도 붙을 후보가 됐다.

## 2. 결정 / Decision

1. **tool 에는 pipelineTypes 가 없다.** 어느 node 가 그 tool 을 쓰는가는 node 배선(`toolNameList`) 하나가
   말한다. 설정 화면 Pipeline 탭의 pipeline 머리에서 "Tools" 를 걷고, node 의 Edit 이 **그 node 에 핸들러가
   있는 active tool 전부**를 선택지로 보인다. 운영자가 고치는 값으로는 거르지 않는다(걸러 두면 거른 값을
   고칠 자리가 또 필요해진다). 핸들러 범위는 코드가 정한 사실이라 그 걱정이 없고, 거르지 않으면 골라도
   부를 때마다 실패하는 tool 이 선택지에 선다. 이미 링크된 것은 그 밖이어도 사유 꼬리표와 함께 보인다.
2. **기본 배치는 seed 에 node 단위로 적는다** — `tools.yaml` 의 `defaultIn: [<PipelineNodeType>…]`. 새 node 의
   기본 tool 과 system-managed node(ALCHEMIST)의 누락분 보정이 이것을 읽는다. tool-calling 이 아닌 node 를
   적으면 기동이 멈춘다. 값은 `quvi_tool` 에 싣지 않고 런타임이 manifest 를 읽는다(`residentIn`·`group`
   과 같은 이유 — 릴리스에 고정된 값이 insert-if-absent 로 배포마다 갈리지 않게).
3. **화면이 tool 을 묶는 머리도 seed 에 둔다** — `category`(영문, 표시 전용). 편집기는 묶음별로 고르게 하고,
   목록은 이름을 늘어놓지 않고 개수와 묶음별 개수, 해석 안 되는 이름만 보인다.
4. **콘솔·admin agent 도 tool 에서 그 축을 뺀다.** `/context` 의 Tools 는 pipeline 을 고르지 않고 전부를
   보이며, `ListContexts`·`GetContext` 의 tool 항목에 `pipelineTypes` 가 없다. `EditContext` 는 그 인자가
   오면 계속 거절한다(배포된 행의 옛 스키마가 광고하므로) — 안내만 "node 편집" 으로 바뀐다.
5. **Universe 저장소의 `tools` 필드는 지우지 않는다.** 아무도 읽지 않는다. 지우지 않는 이유는 되돌릴 길을
   남기는 것이다 — 이 결정을 물리면 값이 그대로 돌아온다.

**버린 접근 — 화면만 고친다(태그는 두고 머리의 Tools 를 숨긴다).** 그러면 태그는 고칠 곳 없이 기본 배선과
편집기 필터를 계속 정한다 — 운영자가 못 보는 값이 선택지를 깎는다.

**버린 접근 — 태그를 node 단위로 바꿔 Universe 에 둔다.** node 의 `toolNameList` 가 이미 그 값이다. 같은
사실을 두 곳에 두면 다시 둘을 맞추는 화면이 필요하다.

## 3. 근거 / Why

- **자리는 소비자가 정한다**(0141 §3 과 같은 원리). 0141 은 소비자를 "배선" 으로 보고 태그를 배선 화면에
  옮겼다. 한 걸음 더 보면 배선의 단위가 node 이고, node 의 tool 목록이 그 소비자 자신이다 — 앞에 선 필터가
  할 일이 없다.
- **agent 가 무엇을 받는지가 화면에서 한 번에 읽혀야 한다.** 두 단계 필터는 "왜 이 tool 이 선택지에 없나"
  를 다른 화면의 다른 값으로 미룬다. node 단위 하나면 그 질문이 생기지 않는다.

## 4. 함의 / Consequences

- **`ui_ux.md`** — §5 의 "같은 이름의 값이 resource 에 따라 화면과 console 로 갈린다" 에서 tool 이 빠진다.
  tool 의 배치는 화면(node 편집), prompt·response format 의 태그는 console 이다.
- **`context.md`** — I9 의 "tool 의 pipelineTypes 도 이 셈에 들지 않는다" 가 "tool 에는 pipelineTypes 가
  없다" 로.
- **`sl_version.md`** — I1 의 "행 밖" 목록에서 tool 이 빠진다.
- **`quvibot.md`** — name-contract 가 출처가 아닌 것의 목록에서 tag 가 빠진다.
- **`mcp_server_forward.md`** — BOT catalog 의 출처 표기가 `defaultIn:[QUVI_BOT]` 로.
- **`analytic_layer.md`** — §7 의 seed 기본값 표기가 `defaultIn` 으로.
- **seed `tools.yaml`** — `pipelineTypes` → `defaultIn` + `category`. `EditContext` 설명의 "Pipeline 탭에서
  정하도록" 이 "node 편집에서" 로 바뀐다. seed 는 insert-if-absent 라 **배포된 `EditContext` 행은 옛 문장을
  계속 싣는다** — 운영자가 `/context` 로 그 문장을 고친다.

## 5. 의도된 비대칭 / 예외

- prompt·response format·custom context 는 여전히 pipelineTypes 를 갖는다. tool 만 없다 — prompt·response
  format 의 태그는 console 목록을 거르는 값이고 custom context 의 것은 어느 pipeline 에 실리는가를 정하는
  값이라, tool 처럼 node 배선과 같은 사실을 두 번 말하는 값이 아니다.
- 옛 export 파일의 tool `pipelineTypes` 는 import 가 읽지 않고 버린다.

## Appendix

### Changelog
- **2026-10-02** — 신규 작성.
- **2026-10-02** — **결정 1 의 선택지를 "모든 active tool" 에서 "그 node 에 핸들러가 있는 active tool" 로 좁힘**
  (#1631). 초판은 옛 pipeline 태그라는 운영자 값으로 거르는 것을 버리면서 핸들러 범위는 따지지 않았고,
  그 결과 QuviBot node 에 `DeleteClip`·`Write` 같은 실행되지 않는 tool 이 섰다. node 별 핸들러 범위는
  `NodeToolHandlers` 가 말하고, seed 의 `defaultIn` 이 핸들러 없는 node 를 적으면 기동이 멈춘다.
