# hatnqt. test run 은 돈 version 에 남고, 결과는 version 사슬을 따라 찾는다 — Decision Record

> Date: 2026-10-13
> 영향 도메인: test_infrastructure, sl_version, starter_question
> 관계: `test_infrastructure.md` I22 의 "merge 는 결과를 새 main 으로 carry" 를 뒤집고, I25 의 baseline fallback 을 한 단계
>   base 에서 version 사슬 전체로 넓힌다. ADR [c4tq8w](c4tq8w-test-cases-ride-the-semantic-layer-version-axis.md) 가 알려진
>   공백으로 남긴 "부분 merge 는 run 을 옮기지 않는다" 가 이 결정으로 닫힌다.

## 1. 맥락 / Context

run 이 어느 version 에 속하는지를 세 자리가 서로 다르게 다뤘다.

- **fork**: main 의 run 은 branch 로 오지 않는다. 화면과 GetTestStatus 는 branch 에 결과가 없는 case 를 fork 한 main 의
  결과로 채워 `baseline` 으로 보였다(display 전용).
- **merge**: branch 의 run 을 새 main 으로 **옮겼다**(`version_id` 를 고쳐 씀). 옛 main 의 run 은 은퇴한 옛 version 에
  남아 새 main 에서 끊겼다. 부분 merge 는 옮기지 않았고, branch 를 닫을 때 run 이 지워졌다.
- **직전 run**: RunTest 가 알리는 `previousRunId` 는 같은 version 안에서만 찾았다. 그래서 Semantic Layer 를 고치고
  branch 에서 처음 돌린 run — "main 보다 나아졌나" 를 물을 바로 그 run — 에는 견줄 것이 없었다. 화면은 main 결과를
  baseline 으로 보여 주는데 RunTest 의 비교는 그것을 몰랐다.

복사는 "돌지 않은 실행이 생긴다" 는 이유로 막아 두었는데, merge 의 이관도 같은 왜곡이다 — 새 main 에서 돈 적 없는 run 이
새 main 의 것이 된다.

## 2. 결정 / Decision

- **run 은 어느 경우에도 옮기지 않는다.** merge(전체·부분) 뒤에도 branch 의 run 은 branch 에 남고, branch 를 닫을 때
  지우지 않는다. branch 의 Test Case 행은 닫을 때 지워지므로, 그 전에 결과가 새 main 의 같은 Test Case 행을 `case_key`
  로 다시 가리키게 한다.
- **결과를 찾는 세 자리가 같은 사슬을 따른다** — version 에서 `source_version_id` 를 따라 거슬러 오르는 version 들, 가까운
  것부터. branch 는 fork(rebase 했으면 그 뒤) 한 main 을, merge 로 선 main 은 그 branch 를 가리키므로 사슬은
  `새 main → branch → 옛 main → …` 이다.
  - case 별 최신 결과(화면·GetTestStatus): 그 version 의 결과가 `current`, 없는 case 는 사슬에서 가장 가까운 version 의
    결과를 `baseline` 으로. main 조회에도 같은 규칙이 걸린다.
  - 직전 run 좌표: 같은 version 에 앞선 완료 run 이 없으면 사슬에서 처음 만나는 완료 run.
  - Starter Question 의 gold 판정: 같은 사슬의 마지막 판정.

버린 것: merge 의 이관은 두고 직전 run 만 사슬을 따르게 하는 것. 비교 공백은 메우지만, 새 main 이 돈 적 없는 run 을
제 것으로 들고 옛 main 결과가 끊기는 어긋남이 남는다.

## 3. 근거 / Why

- run 은 "그 version 에서 돌았다" 는 기록이다. 기록을 옮기지 않고 찾는 쪽이 사슬을 따르면, fork·merge·rebase 어디서도
  같은 규칙 하나로 답이 나온다. 세 자리가 각자 다른 규칙을 들던 것이 어긋남의 원인이었다.
- 가까운 version 이 이기는 이유: 먼 version 에서 더 늦게 돈 결과는 이 version 이 들인 편집을 거치지 않았다.
- 새 main 이 branch 의 결과를 `current` 가 아니라 `baseline` 으로 보는 것은 정직한 표시다 — 새 main 의 내용은 branch 가
  돈 시점의 내용과 다를 수 있다(그 사이 main 이 나아갔거나 부분 merge 가 일부만 골랐다).

## 4. 함의 / Consequences

- **`test_infrastructure.md`** — I21 의 "영속은 version scope" 에서 이관이 빠진다. I22 가 "merge 는 run 을 옮기지 않는다"
  로 바뀌고, I23 에 닫힌 branch 의 run 이 남는다는 것과 사람이 그 행을 지우면 사슬이 끊긴다는 것이 들어간다. I25 가
  version 사슬 전체로 넓어지고, I26(직전 run 좌표)이 새로 선다. §9.5 의 "옛 main 결과 carry"·"부분 merge 의 결과 carry"
  공백이 닫힌다.
- **`sl_version.md`** — merge 가 run 을 옮긴다는 서술이 "branch 에 남고 결과만 새 main 의 행을 다시 가리킨다" 로 바뀐다.
- **`starter_question.md`** — gold 의 마지막 판정이 merge 뒤에도 끊기지 않는다(사슬로 읽는다). 본문 변경은 없다.

## 5. 의도된 비대칭 / 예외

- **run 이력의 branch 표시가 바뀐다.** merge 된 branch 에서 돈 run 은 이력에 그 branch 이름으로 남는다(전에는 새 main 으로
  보였다).
- **닫힌 branch 행을 지우면 그 너머가 끊긴다.** 사람이 merge 된 branch 행을 지우면 그 run 이 함께 가고, 새 main 은 그 branch
  와 그 너머 옛 main 의 결과를 baseline 으로 보지 못한다. 지운 것은 기록이라 기록이 가리키던 것도 함께 간다.
- **revert 로 선 main 은 사슬이 없다.** `source_version_id` 를 들지 않으므로 자기 run 만 본다 — 지금과 같다.

## Appendix

### Changelog
- **2026-10-13** — 신규 작성.
