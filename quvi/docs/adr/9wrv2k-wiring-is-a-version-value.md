# 9wrv2k. 배선은 version 의 값이다 — branch 에서 고치고 PR 로 main 에 오른다 — Decision Record

> Date: 2026-10-13
> 영향 도메인: pipeline · sl_version · context · agent_custom_context · universe · quvibot · tui
> 관계: ADR [`0141`](0141-pipeline-types-live-outside-the-version-axis.md)(prompt·response format 의 pipelineTypes 는
> version 밖), ADR [`0156`](0156-custom-context-pipeline-types-live-outside-the-version-axis.md)(custom context 의
> pipelineTypes 도 밖), ADR [`qgajfd`](qgajfd-custom-context-picks-the-nodes-it-loads-into.md) D5·D7(실릴 node 도 밖),
> ADR [`0109`](0109-settings-follow-the-universe-axis.md) D3(node 배선은 Universe 의 값), ADR
> [`ox6byw`](ox6byw-context-is-edited-on-screen-and-the-menu-groups-by-context.md) D3(배선은 version 밖)을 뒤집는다. ADR
> [`a9l6pt`](a9l6pt-roles-are-many-and-main-moves-only-by-approved-pr.md) 의 "main 은 승인된 PR 로만 바뀐다" 가 배선에도
> 걸린다.

## 1. 맥락 / Context

배선 — node 마다 어느 prompt·tool·response format·LLM override 를 거는가, 그리고 prompt·response format·custom
context 가 어느 agent·node 에 실리는가(pipelineTypes·실릴 node) — 은 Universe 에 하나였고 고치는 즉시 main 을 포함한
모든 version 에 걸렸다. 밖에 둔 근거는 "어디에 꽂는가는 본문이 아니라 배선이라 branch 의 실험 대상이 아니다" 였다
(0156). 0156 은 그 근거를 "노드 배선(NodeConfig)은 Universe 단위이고 브랜치 없이 즉시 운영에 걸린다 — 어느
프롬프트·도구를 노드에 꽂을지가 이미 그런 실험이 안 되는데" 로 받쳤다.

그 근거는 두 가지로 버티지 못한다.

- **배선을 바꿔 보는 것이 가장 흔한 실험이다.** tool 하나를 빼거나 더하고 agent test 를 돌리고, prompt 를 다른
  description 으로 바꾸거나 LLM 을 바꿔 돌려 보는 것이 운영자가 매일 하는 일이다. 배선이 version 밖이면 그 실험이 곧
  운영 변경이고, 실험할 자리가 없다. Pipeline 화면의 "카드에 모았다가 Apply" 는 그 사고를 줄이려고 덧댄 것이지 실험할
  자리를 주지 못했다.
- **"이미 밖이니까 밖" 은 근거가 아니다.** 0156 은 node 배선이 밖에 있다는 사실을 다른 값을 밖에 둘 이유로 썼다.
  `sl_version.md` §5 의 판정 축 둘 — 격리가 되나(Universe 안에 사나), gate 가 성립하나(사람이 고치고 매 요청 작동하고
  test 로 검증되나) — 로 보면 배선은 두 질문 모두에 "예" 다. branch 칸에 앉아야 하는 자원이다.

그리고 a9l6pt 로 "main 은 승인된 PR 로만 바뀐다" 가 섰다. 배선이 밖에 있으면 그 문장은 배선에서만 거짓이다 — 승인
없이 운영의 답을 바꾸는 길이 남는다.

밖에 두면서 생긴 결함도 셋 보였다: 은퇴한 tool 을 떼는 경로가 모든 Universe 의 배선을 훑었고, merge 가 prompt 를
맞추며 모든 Universe 의 배선을 고쳤고, import 가 branch 를 대상으로 해도 pipelineTypes 를 Universe 전체에 썼다.

## 2. 결정 / Decision

**배선은 version 의 값이다.** node 배선은 version 마다의 node 행이고, pipelineTypes·실릴 node 는 version 마다 이름이
key 인 묶음이다. 다른 SL data 와 같은 규칙을 탄다.

- **fork 가 복사하고, diff 가 배선 항목으로 세우고, merge·부분 merge·revert·되돌리기·version 삭제가 함께 옮기고 지운다.**
  항목 하나는 node 하나이거나 (종류, 이름) 하나다. diff category 는 `pipeline` 하나다.
- **고치는 것은 branch 에서만이다.** active main 과 PR 이 열린 version 은 거절이다 — node 배선 저장·node 켜고 끄기·
  pipelineTypes·custom context 의 실릴 자리 모두. 고치려면 Semantic Layer Editor 역할이 필요하다.
- **새 prompt·response format·custom context 를 PR 로 고르면 그 이름의 배선 항목이 함께 실린다.** 태그 없이 서면 엉뚱한
  agent 에 실리기 때문이다.
- **제품의 기본값 채움은 사람의 편집이 아니다.** 빈 version 의 기본 배선 seed, 빠진 required node 의 backfill, 둘 다
  빈 prompt 칸의 치유는 active main 에도 직접 쓴다. seed 가 표준 이름을 옮기며 main 의 배선을 고칠 일이 있으면 그것은
  표준 context 를 맞추는 system 커밋에 함께 실린다.
- **옛 Universe 단위 값은 기동이 옮긴다.** 그 Universe 의 모든 version(지난 main 커밋 포함 — revert 의 대상이다)에 같은
  값으로 옮긴다. node 행은 옮긴 뒤 지우고, 옛 pipelineTypes 칸은 지우지 않는다(아무도 읽지 않고, 지우면 그 위의 더 옛
  이행이 옛 구조에서 다시 채운다).
- **SL export 의 GLOBAL block 이 node 배선을 싣고(`pipelineNodes`), import 는 들여오는 branch 의 배선에 덮어쓴다.**

**버린 접근**

- **배선을 Universe 에 두고 승인만 따로 걸기.** 승인 대기 중인 배선 변경을 시험할 자리가 여전히 없다 — 실험이 막히는
  것이 문제의 절반이었다.
- **node 배선만 version 에 올리고 pipelineTypes 는 밖에 두기.** "어디에 꽂는가" 의 두 칸이 다른 규칙을 따르게 된다 —
  0156 이 피하려던 그 비대칭이다.

## 3. 근거 / Why

0141·0156 이 섰을 때 version 안의 값은 "고쳤는데 merge 전까지 안 보인다" 는 불편이었고, 그것을 피하는 쪽으로
부등호가 기울었다. 지금은 그 불편이 바로 바라는 성질이다 — branch 에서 고친 배선이 main 에 안 보이는 동안 agent test
가 그 배선으로 돌고, 승인자가 diff 를 본 뒤에 운영에 걸린다. 0154 가 처음에 universe 소유 pipelineTypes 를 version 의
값으로 두며 든 근거("밖에 두면 브랜치에서 agent 를 넓혀 보는 실험이 곧바로 운영을 바꾼다")가 다시 맞는 말이 됐다.

## 4. 함의 / Consequences

- **`pipeline.md`** — node config 는 version 에 속한다. I5·I6 의 단위가 version 이고, I7d 의 화면은 배선도 branch 에서
  고친다. seed·backfill·치유는 main 에 직접 쓴다.
- **`sl_version.md`** — I1 의 version 소속 목록에 배선. 배선은 행 밖의 저장 자리에 version 마다 한 벌. §6 의 "pipeline
  정의" 는 실행 토폴로지만 가리킨다.
- **`context.md`** — node 배선과 pipelineTypes 는 version 의 배선이다. seed 의 옛 이름 읽기는 배선이 version 축에 오르기
  전 커밋 때문이다.
- **`agent_custom_context.md`** — I7b: universe 소유의 pipelineTypes·실릴 node 는 version 의 배선이다. 사용처 판정·
  rename 은 그 version 안에서 한다.
- **`universe.md`** — I9: node 배선은 Universe 마다 정해지되 그 Universe 의 version 의 값이다.
- **`quvibot.md`·`tui.md`** — 배선된 prompt 의 삭제 거부와 실릴 자리 편집이 같은 version 을 본다.

## 5. 의도된 비대칭 / 예외

- **seed·backfill·치유는 active main 에 직접 쓴다.** 사람이 고르지 않은 빈 칸을 제품 기본값으로 채우는 일이라 PR 로
  올릴 결정이 없다. 사람이 고른 값은 덮지 않는다.
- **배선이 version 축에 오르기 전에 찍힌 main 커밋에는 기동이 지금의 배선을 옮겨 둔다.** 그 커밋으로 revert 하면 배선은
  이행 시점의 값으로 돌아간다 — 그 커밋이 찍혔을 때의 배선은 기록된 적이 없어 되살릴 재료가 없다.

## Appendix

### Changelog
- **2026-10-13** — 신규 작성.
