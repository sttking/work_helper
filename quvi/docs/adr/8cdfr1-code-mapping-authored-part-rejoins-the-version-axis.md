# 8cdfr1. Code Mapping 의 사람이 쓴 부분은 Version 축으로 돌아온다 — Decision Record

> Date: 2026-10-12
> 영향 도메인: code_mapping · sl_version · semantic_layer · data_layer
> 관계: ADR a9l6pt 의 "main 은 승인된 PR 로만 바뀐다" 를 Code Mapping 에 넓힌다. Code Mapping 을 Universe 직속으로
> 되돌렸던 이전 정리(ADR 없이 `code_mapping.md` I1·§5 에 정착)를 뒤집되, 그 정리가 막으려던 두 사고가 다시 설 자리는
> 없앤다.

## 1. 맥락 / Context

Code Mapping 은 Universe 직속이었다 — 저장 즉시 전역 반영, 승인 없음, fork·diff·merge·revert 어디에도 실리지 않음.
그렇게 된 것은 두 사고 때문이다.

- **2026-08-05** — branch 가 fork 시점의 Code Mapping 사본을 들고 있었는데 편집은 main 에서 직접 일어났다. merge 가
  main 을 branch 의 사본으로 통째로 덮어써, 다른 사람이 그 사이 main 에 넣은 수기 값이 사라졌다. branch 를 만든 사람은
  Code Mapping 을 건드린 적도 없었다.
- **2026-09-03** — 사본 복사를 막은 뒤에도 행이 version 좌표를 들고 있었다. diff·merge 에는 실리지 않는데 main advance
  가 행을 복사했고, revert 가 그 옛 사본을 되살려 이후에 등록한 mapping 을 조용히 지웠다.

두 번 모두 원인은 같다. **Code Mapping 이 축에 반만 걸쳐 있었다** — version 조작이 통째로 복사·덮어쓰기는 하는데,
편집은 branch 를 거치지 않았고 merge 는 diff 로 하지 않았다.

그 사이 제품이 바뀌었다. main 은 승인된 PR 로만 바뀌고(ADR a9l6pt, `sl_version.md` I13) 쓰기 게이트가 active main
편집을 모든 Semantic Layer 자원에서 거부한다. "개발/운영 server 가 분리돼 있어 Code Mapping 에 승인 line 이 필요 없다"
는 Universe 직속의 근거는, 제품 안에 승인 흐름이 생기면서 더 이상 서지 않는다 — 은행 평가가 묻는 "누가 고치고 누가
승인했나" 에 Code Mapping 만 답이 없었다.

## 2. 결정 / Decision

**Code Mapping 의 사람이 쓰는 부분을 Version 축에 완전히 올린다.**

- **축에 오르는 것(저작)**: mapping 정의 — Column Hint·설명·collection query·수집 담당자(Operator)·일정 — 와 수기
  (manual) 값. version 마다 자기 행을 갖는다. fork 는 행을 새 id 로 복사하고, merge 는 mapping 하나씩 diff 로 반영하며,
  revert 는 그 시점의 정의를 되살린다.
- **편집은 branch 에서만.** active main 과 PR 이 열린 branch 는 쓰기 게이트가 거부하고, Semantic Layer Editor 여야 한다.
  변경은 diff 항목(`code_mapping`, Column Hint 로 식별)으로 보이고 승인된 PR 로만 main 에 간다.
- **축에 오르지 않는 것(관측)**: auto 값(collection query 를 돌린 결과)과 수집 상태. 그것을 만든 것 — (Universe,
  collection query, 담당자) — 을 key 로 version 들이 함께 쓴다. main 과 branch 가 같은 쿼리·담당자를 들면 같은 값을
  보고, 쿼리를 바꾼 branch 는 자기 key 에 모은다. **수집은 관측이지 편집이 아니다** — 어느 version 에서든(active main
  포함) 돌릴 수 있고, 쓰는 곳은 그 공유 자리뿐이다.
- **manual 이 auto 를 가리는 것은 읽을 때다.** 수기 쓰기는 같은 이름의 auto 값을 지우지 않고, 수집은 수기 값과
  이름이 겹치는 행도 담는다. forward/reverse map 을 만들 때 수기 이름이 같은 이름의 auto 값을 가린다.
- **JSON 표면**: SL export/import 가 `codeMappings` 를 다시 싣는다(그 version 의 것). Code Mappings 화면의
  Export/Import JSON 은 그대로 두되, 가져오기는 branch 에 쓴다.
- **옛 행의 이동**: version 좌표가 없던 행은 기동 시 한 번, 그 Universe 의 **모든** version(active main·branch·PR 이
  열린 branch·지난 main 커밋)에 정의와 수기 값으로 실리고, auto 값과 수집 상태는 공유 자리로 옮겨진다. version 이
  하나도 없는 Universe 의 옛 행은 그 Universe 에 첫 main 이 생기는 순간 같은 길로 옮겨진다.

**버린 접근**

- **Universe 직속을 유지하고 승인만 따로 붙이기.** Code Mapping 전용 승인 흐름이 하나 더 생기고, 그 승인은 Semantic
  Layer PR 의 diff·부분 merge·revert 와 묶이지 않는다. 같은 질문("이 변경을 누가 승인했나")에 답하는 자리가 둘이 된다.
- **auto 값까지 축에 올리기.** 수집은 사람이 쓰는 것이 아니라 관측이다. 축에 두면 main 에서 돌린 수집이 branch 행을
  못 바꾸고(branch 가 낡은 값을 본다), merge 가 branch 가 들고 있던 옛 관측으로 main 의 새 관측을 덮는다 — 08-05 의
  모양이 auto 값에서 다시 선다. 수만 행이 merge 마다 복사되는 비용도 따라온다.
- **수기 쓰기가 같은 이름의 auto 값을 지우는 옛 규칙 유지.** auto 값이 version 들이 함께 쓰는 자리에 살게 되면, branch
  의 수기 등록이 main 이 읽는 행을 지우는 축 교차 쓰기가 된다.

## 3. 근거 / Why

두 사고의 전제가 사라진다.

- **08-05 (merge 가 main 을 branch 사본으로 덮음)** — merge 가 통째로 덮어쓰지 않는다. 새 main 은 현재 main 의 사본에서
  시작하고 branch 의 diff 만 얹는다. Code Mapping 을 건드리지 않은 branch 는 diff 에 그 항목이 없으므로 main 의 Code
  Mapping 을 바꾸지 않는다 — fork 뒤에 다른 PR 이 main 의 수기 값을 바꿨어도. 둘 다 같은 mapping 을 고쳤으면 기존
  3-way 충돌 검사가 잡는다. 그리고 main 을 직접 고치는 길 자체가 없다.
- **09-03 (revert 가 옛 사본을 되살려 이후 mapping 을 지움)** — 이제 그것이 의도된 동작이다. revert 는 승인자가 하는
  일이고, 되살아나는 정의는 그 커밋의 diff 로 보인다. 사고였던 이유는 "편집이 version 축 밖에서 일어났는데 revert 는
  축을 따랐다" 는 어긋남이었고, 편집이 축 위로 올라오면서 어긋남이 없어졌다.

부등호가 뒤집힌 지점은 승인 흐름이다. Universe 직속을 고를 때는 "축에 반만 걸친 위험" 과 "승인 line 이 필요 없음" 이
같은 쪽을 가리켰다. 승인 흐름이 제품에 들어오면서 후자가 사라졌고, 축에 **완전히** 올리면 전자도 사라진다.

auto 값을 관측으로 가른 것은 data 의 성질 때문이다: 사람이 쓴 것은 시점의 정본이 있고(누가 언제 무엇으로 정했나),
수집한 것은 고객 DB 의 그때 상태라 정본이 고객 DB 에 있다. 앞의 것만 version 이 의미를 갖는다. export 가 이미 auto 를
싣지 않던 것(대상에서 다시 만들어지는 파생값)과 같은 판단이다.

## 4. 함의 / Consequences

- **`code_mapping.md`** — I1 을 다시 쓴다(저작은 version 축, 관측은 공유). I5 의 publish 표를 version 단위로(정의·수기
  값은 VersionChanged, 수집은 UniverseChanged). §4 의 진입점 좌표·편집 경계·수기 입력 계약의 auto 충돌 행, §5 의
  "Version 축을 타지 않는다" 비대칭과 "manual 이 auto 를 override" 를 읽기 시점으로.
- **`sl_version.md`** — I1 의 version-bound 목록에 Code Mapping 을 더한다. §5 의 Code Mapping 비대칭을 "저작은 축,
  관측은 공유" 로 바꾸고, revert 가 Code Mapping 을 되돌리는 것이 의도임을 적는다.
- **`semantic_layer.md`** — 복사 목록과 SL export/import 부록에서 Code Mapping 이 축 밖이라던 문장을 고친다.
- **`data_layer.md`** — 바꿀 것 없음. schema 는 changeset 이, 옛 행의 이동은 기동 러너가 한다(I3).

## 5. 의도된 비대칭 / 예외

- **수집은 active main 에서도 된다.** 쓰기 게이트를 지나지 않는다 — version 의 행이 아니라 공유 자리를 쓰기 때문이다.
  그래서 main 위의 Code Mappings 화면은 편집 단추를 잠그되 Collect 는 남긴다.
- **auto 값을 지우는 손잡이가 없다.** 다음 수집이 다시 채우고, 같은 쿼리를 쓰는 다른 version 도 그 값을 본다. 원하지
  않는 auto 값은 같은 이름의 수기 값으로 가린다.
- **수집 상태는 mapping 이 아니라 (쿼리, 담당자) 의 것이다.** branch 에서 쿼리를 바꾸면 그 branch 의 mapping 은 아직
  수집되지 않은 것으로 보인다 — main 의 상태가 따라오지 않는다.
- **Column Label 은 여전히 축 밖이다.** 이 결정은 Code Mapping 만 옮긴다.

## Appendix

### Changelog
- **2026-10-12** — 신규 작성.
