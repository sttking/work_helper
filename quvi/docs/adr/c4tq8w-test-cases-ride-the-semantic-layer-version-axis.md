# c4tq8w. Test Case 는 Semantic Layer 의 version 축을 탄다 — Decision Record

⚠️ **Partially superseded by ADR [nwb8mh](nwb8mh-agent-test-does-not-grade-the-answer-sentence-it-locks-the-data-recipe.md)** (2026-10-23) — §2 D1·D7 의 field 목록에서 Rubric, D9 의 마지막 문장(Rubric 제안): Rubric 과 그 정정 제안이 없어져 version 사본·diff 에 실리지 않는다. Test Case 가 version 축을 탄다는 결정과 나머지 field·D1~D10 은 그대로 유효하다.

> Date: 2026-10-12
> 영향 도메인: sl_version, test_infrastructure, semantic_layer, gold_digger, starter_question, quvibot, auth_and_roles
> 관계: `sl_version.md` §6 의 "Test Case 의 versioning — Universe 단위로 관리, version 별 격리 불필요" 와
>   `test_infrastructure.md` I14 의 "Test Case 풀은 version-unbound" 를 뒤집는다. ADR
>   [t6pc3m](t6pc3m-test-case-changes-are-proposed-and-a-person-applies-them.md) 의 맥락 중 "Test Case 는 version 밖이라
>   Branch 격리 없이 바로 반영된다" 는 이 결정으로 더 이상 참이 아니다 — 그 결정(agent 는 제안하고 사람이 적용한다)은
>   그대로이고, 사람의 적용도 다른 Test Case 쓰기처럼 Branch 에 쓴다. ADR
>   [a9l6pt](a9l6pt-roles-are-many-and-main-moves-only-by-approved-pr.md) 의 "main 은 승인된 PR 로만 바뀐다" 를 Test Case
>   에 넓힌다.

## 0. 요약 / TL;DR

Test Case 는 Universe 에 하나뿐인 공용 풀이 아니라 version 마다 자기 사본을 갖는 Semantic Layer data 가 된다. 쓰기는
Branch 에서만 되고, main 에는 승인된 PR 의 merge 로만 닿는다. version 을 가로지르는 같은 Test Case 는 생성 때 정해지는
`case_key` 로 짝짓고, 행 id 는 version 마다 다르다.

## 1. 맥락 / Context

- Test Case 는 Universe 단위 풀 하나였다. 결과(run)만 version 에 묶였다(`test_infrastructure.md` I21) — "Test Case 는
  version 을 비교하는 자라 대상을 따라 움직이지 않는다" 가 그 근거였다.
- 그래서 Semantic Layer 변경과 그 변경이 요구하는 gold 수정이 따로 갔다. merge 는 영향받는 Test Case 를 **미리 보여
  줄 뿐**이었고, 누군가 merge 뒤에 공용 풀의 gold 를 고쳤다. 그 수정은 진행 중인 모든 Branch 와 main 의 잣대를
  한꺼번에 바꿨고, 승인자는 그 수정을 본 적이 없다.
- 은행 평가 항목(이력관리·승인 워크플로)이 Test Case 에도 변경 이력과 승인 기록을 요구한다. Semantic Layer 는 ADR
  a9l6pt 로 그 둘을 PR 로 갖췄지만 Test Case 는 그 밖에 있었다.

## 2. 결정 / Decision

- **D1. Test Case 는 version 마다 자기 사본을 갖는다.** Test Case 본행, 그 본문 저장소 칸(질문·gold·후속 turn·Rubric
  등), 도구 상한이 함께 version 에 속한다. fork·merge·revert·main advance 가 prompt·tool 과 같은 context 복사 자리에서
  이것들을 복사하고, version 삭제는 그 version 의 run 다음에 그 version 의 Test Case 를 지운다. Universe 해체는 전부를
  지운다(그대로).
- **D2. 신원은 `case_key` 와 version 별 행이다.** 모든 Test Case 행은 `version_id` 와, 생성 때 한 번 정해지는 논리 key
  `case_key`(UUID 문자열)를 든다. 사본은 새 행 id 를 받고 `case_key` 를 그대로 든다. diff·merge·사본·결과 이관·session
  scope 재해석은 `case_key` 로 짝짓는다.
  **버린 접근 — Semantic Layer 핵심의 복합 key(`(논리 id, version_id)` primary key).** 아래 §3 의 두 이유.
- **D3. display_no 는 version 안의 번호다.** 유일 단위가 `(universe_id, version_id, display_no)` 로 좁아진다. display_no 는
  merge 가 옮기는 내용이 아니라 diff 에서 빠진다. merge 가 더하는 Test Case 는 대상 version 의 다음 번호(max+1)를 받고,
  merge 가 지우면 대상 version 을 dense 로 다시 매긴다(삭제와 같은 규칙). 그래서 merge 뒤 Branch 와 main 의 번호가
  다를 수 있다 — 대화는 Test Case 를 질문 문장으로 가리키고, RunTest 는 그 session 의 version 안에서 번호를 행 id 로
  푼다. 같은 질문 중복 거부(`test_infrastructure.md` I59)도 version 안에서 잰다.
- **D4. 쓰기는 Branch 에 간다.** 추가·편집·비교 설정·채점 설정 초기화·삭제·compact·변형·파일 반입(덮어쓰기 포함)·
  Gold Digger 승인이 다른 Semantic Layer 편집과 같은 관문을 지난다 — active main 과 PR 이 열린 Branch 에서는 거절되고,
  Semantic Layer Editor 역할을 요구한다. 행 id 로 Test Case 를 지목하는 쓰기는 그 행의 version 에 쓰이고, 추가는
  versionId 를 명시로 받는다 — 비어 있으면 호출자의 active main 으로 풀리고 그래서 거절된다. Agent Test 화면은 이미
  따르던 공유 active Branch 에 쓰고, main 위에서는 그 사실을 알리고 쓰기 버튼을 잠근다(거절은 server 가 한다).
- **D5. Gold Digger 승인은 승인자의 active Branch 에 쓴다.** Agent Test 화면이 따르는 것과 같은 운영자 channel pointer 다.
  승인자가 main 위에 있으면 승인은 Branch 로 옮기라는 말과 함께 거절된다. Candidate 는 승인 시점에 GOLD 가 되고, 그
  Test Case 가 main 에 닿는 것은 그 Branch 가 승인된 PR 로 merge 될 때다.
- **D6. 읽는 자리는 자기가 보는 version 의 Test Case 를 읽는다.** Starter Question 의 gold 뒷받침과 Gold Digger 의 중복
  판정·이웃 목록은 active main 의 것을, Semantic Layer 검증·참조 수·Access Rule 미리보기·retrieval tuning·변형 견고성·
  분류는 분석하는 version 의 것을, QuviBot RunTest·GetTestStatus·ListTestRuns 는 session 의 version(Branch, 없으면
  active main)의 것을 읽는다.
- **D7. merge 는 Branch 의 Test Case diff 를 3-way 로 얹는다.** 새 main = 지금 main 의 Test Case + Branch 의 Test Case
  diff. Test Case 를 건드리지 않은 Branch 는 fork 뒤에 main 이 바꾼 Test Case 를 되돌리지 않는다. 같은 Test Case 의 같은
  field 를 양쪽이 다르게 바꿨으면 기존 conflict gate 를 탄다. diff 에는 `test_case` 종류가 생긴다 — Test Case 하나가
  `case_key` 로 키된 항목 하나이고, 이름은 질문 문장이다. 싣는 field 는 질문·gold SQL(줄 단위 diff)·대체 gold·설명·후속
  turn·turn-0 기대 종류·Rubric·Trajectory·Gold Source·결과 비교 다섯·tolerance·condition_cols·성능 임계값 셋·도구 상한·
  변형이다. display_no 와 승급 근거(provenance)는 싣지 않는다. PR 검토 diff 는 Test Case 종류를 한데 모아 보여 gold
  변경이 눈에 띄게 한다 — 끄는 스위치는 없다.
- **D8. merge 전 영향 산출은 여전히 main 의 Test Case 를 분석한다.** 영향받는 Test Case 중 Branch 가 스스로 고치거나
  지운 것은 "이 Branch 에서 고침" 으로 표시된다 — gold 수정이 같은 PR 에 실려 있다는 뜻이다. Semantic Layer 변경이
  Test Case 를 고치거나 지우는 일은 여전히 없다.
- **D9. 결과는 그 run 의 version 행을 가리키고, version 을 건널 때 `case_key` 로 다시 가리킨다.** merge 가 Branch run 을
  새 main 으로 옮기면(`test_infrastructure.md` I22, 그대로) 그 결과는 새 main 의 같은 `case_key` 행으로 다시 가리킨다.
  새 main 에 그 Test Case 가 없으면 삭제 때처럼 가리킬 Test Case 를 잃는다. 표시용 baseline 채움(I25)과 version 없는 옛
  run 의 main 귀속(I21)은 결과를 보는 version 의 Test Case 에 `case_key` 로 짝짓는다. Rubric 제안은 같은 `case_key` 를
  가진 모든 version 사본의 피드백을 모은다.
- **D10. 이관은 기동이 한다.** changeset 은 `version_id`·`case_key` 칸과 새 유일 제약만 더한다(data 를 옮기지 않는다).
  기동 이관이 옛 행(version 없음)이 남은 Universe 마다 한 transaction 으로 — `case_key` 를 매기고, 옛 행 자체를 **active
  main 의 사본으로 삼고**(raw id 를 지킨다), 나머지 **모든** version(revert 대상인 지난 main commit, Branch, PR 이 열린
  Branch, 닫힌 Branch)에 Test Case 를 본문 저장소 칸·도구 상한째 새 id 로 복사하고, 그 version 에 묶인 run 의 결과를 그
  version 사본으로 다시 가리킨다. version 없는 run 과 main run 의 결과는 옛 id(= 이제 main 의 행)를 그대로 가리킨다.
  옛 행을 지우고 main 에도 새 사본을 세우는 길 대신 이 길을 고른 것은, 옛 id 를 이미 들고 있는 것들 — 결과, QuviBot
  session scope, Gold Digger 판정의 중복 상대 — 이 아무 재연결 없이 맞기 때문이다. active main 이 없는 Universe 는
  기동에서 건드리지 않고(옛 행이 유일한 사본이다), 그 Universe 에 main 이 생기는 순간 같은 이관이 그 Universe 하나에
  대해 돈다 — 재기동을 기다리면 그 사이 옛 행은 어느 version 으로도 읽히지 않는다. 여러 번 돌아도 같은 결과다.
- **D11. Semantic Layer 파일은 Test Case 를 싣고, 들이면 덮어쓴다.** SL export 가 그 version 의 Test Case 를 `testCases`
  로 싣고, import 는 새 Branch 의 Test Case 를 파일 내용으로 덮어쓴다 — 짝(`case_key`, 없으면 질문 문장)이 있으면 행을
  지킨 채 고치고, 없으면 더하고, 파일에 없는 것은 지운다. 화면은 들이기 전에 이 덮어쓰기를 확인받는다. gold 가 정의와
  함께 옮겨야 다른 환경으로 옮긴 Semantic Layer 를 같은 기준으로 잴 수 있고, 변경은 Branch 의 diff 로 보이며 승인된
  PR 로만 main 에 간다.

## 3. 근거 / Why

**Test Case 를 version 에 두는 이유는 둘이다.**
1. Semantic Layer 변경과 그것이 요구하는 gold 수정이 **PR 하나**로 가야 승인자가 둘을 함께 본다. 공용 풀에서는 gold
   수정이 승인 밖에서, 모든 version 에 동시에 걸렸다 — 잣대가 바뀐 것을 아무 version 도 기록하지 않는다.
2. 은행 평가가 Test Case 의 변경 이력과 승인 기록을 요구하고, PR 승인이 그것을 준다. 별도 승인 장치를 Test Case 에
   하나 더 세우면 같은 일을 두 벌로 갖는다.

"Test Case 는 version 을 비교하는 자" 라는 옛 근거는 Branch 가 자기 잣대를 고칠 수 있게 되어도 무너지지 않는다 —
Branch 의 잣대 변경이 PR diff 에 보이고, 승인자가 그것을 보고 고른다. 숨은 잣대 변경이 막아야 할 것이었지 잣대
변경 자체가 아니다.

**복합 key 를 버리고 `case_key` + version 별 행을 고른 이유.**
- 복합 primary key 는 `version_id` 가 NOT NULL 이어야 한다. 그런데 changeset 은 data 를 채우지 못한다(`data_layer.md`
  I3) — 옛 행이 version 을 받는 것은 changeset 뒤의 기동 이관에서다. 복합 key 로 가면 이관이 두 release 에 걸친다.
- 행 id 는 이미 run 결과·본문 저장소·변형·session scope 와 50 곳 가까운 code 경로의 join key 다. version 마다 행 id 가
  다르면 이 참조들은 손대지 않아도 자기 version 에 묶인다. version 을 건너는 자리(diff·merge·사본·결과 이관·scope
  재해석)만 `case_key` 를 쓰면 된다.

**display_no 를 diff 에서 뺀 이유.** 번호는 그 version 안의 삭제·추가 순서가 정하는 표시값이라 Test Case 의 내용이
아니다. diff 에 실으면 번호가 다르다는 것만으로 모든 Branch 가 서로 conflict 가 된다.

## 4. 함의 / Consequences

- **`sl_version.md`** — I1 의 version 소속 목록과 변경 항목 종류에 Test Case 를 더하고, §5 의 branch 방식 목록에 넣는다.
  §6 의 "Test Case 의 versioning" 제외는 지운다.
- **`test_infrastructure.md`** — I14(풀이 version 에 묶이고, 화면의 active Branch 가 쓰기 대상), §8 식별자(display_no 는
  version 안의 번호, `case_key` 가 version 사이 신원, 행 id 는 version 마다), I59(version 안), I21–I23·I25 의 `case_key`
  재지목.
- **`semantic_layer.md`** — §7 Merge-time Test Case 영향: merge 는 Branch 가 스스로 바꾼 Test Case 만 반영하고, Semantic
  Layer 변경 때문에 Test Case 를 바꾸지는 않는다. 영향 산출이 Branch 의 gold 수정을 표시한다. §6 deep copy 범위에 Test
  Case 를 더하고, 복합 key 규칙의 예외로 적는다.
- **`gold_digger.md`** — 승인은 승인자의 Branch 에 쓰고 main 위에서는 거절된다. 중복 판정은 active main 의 gold 와 잰다.
- **`starter_question.md`** — gold 뒷받침은 active main 의 Test Case 를 본다.
- **`quvibot.md`** — display_no 는 version 안의 번호다. Test Case 제안의 [Apply] 도 Branch 에 쓴다.
- **`auth_and_roles.md`** — Test Case 쓰기는 Semantic Layer Editor 역할을 요구한다. Universe Admin 만으로는 Test Case 를
  고치지 못한다.

**알려진 공백.**
- **부분 merge 는 run 을 옮기지 않는다.** 지금 동작 그대로다 — 부분 merge 뒤 새 main 에서 그 Branch 의 결과는 보이지
  않는다.
- **Branch 가 merge 없이 닫히면 그 Branch 에서 승인한 Gold Digger Candidate 는 GOLD 로 남지만 Test Case 는 사라진다.**
  Candidate 는 승인 시점에 GOLD 로 얼어붙고(`gold_digger.md` §5), 되돌리는 길은 아직 없다.
- **두 Branch 가 같은 질문을 따로 더하면 둘 다 merge 된 뒤 main 에 같은 질문의 Test Case 가 둘 선다.** 중복 거부는
  쓰는 시점에 그 version 안에서만 재고, merge 는 다시 재지 않는다 — `case_key` 가 다른 두 Test Case 는 diff 에서 서로
  다른 항목이다.
- merge 뒤 Branch 에서 부르던 번호와 main 의 번호가 다를 수 있다(D3).

## 5. 의도된 비대칭 / 예외

- **Semantic Layer 핵심은 `(논리 id, versionId)` 로 키되는데 Test Case 는 version 마다 새 행 id 와 `case_key` 를 쓴다.**
  같은 version 축 위에서 신원 방식이 둘이다. §3 의 이관 제약과 행 id 의 join key 역할 때문이다.
- **display_no 는 version 안에서 유일하지만 merge 가 옮기지 않는다.** 행 안의 값인데 diff 에 실리지 않는 유일한 칸이다 —
  편집 가능한 칸이 아니라(사람이 고치지 않는다) `sl_version.md` I1 의 "편집 가능한 field 는 전부 diff 에 실린다" 와
  어긋나지 않는다.

## Appendix

### Changelog
- **2026-10-12** — 신규 작성.
