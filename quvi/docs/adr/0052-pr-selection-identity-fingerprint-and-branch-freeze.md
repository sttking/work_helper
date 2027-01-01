# 0052. SL 부분 merge 선택의 identity — 원문 보존 → 고정폭 지문 + PR freeze — Decision Record

> Date: 2026-07-21
> 영향 도메인: docs/spec/sl_version.md (§2 Vocabulary · §3 I9~I11 · §4 · §5 추가), docs/spec/semantic_layer.md (`expr` 무한 표현력이 I9 의 전제 — 개정 불요), docs/spec/quvibot.md · docs/spec/mcp_server_forward.md (branch 포인터 — 개정 불요)
> 관계: ADR [0001](0001-smq-deprecation.md) 이 만든 "expression identity = 본문" 이 이 결정의 출발 조건이다. 포인터 처리는 ADR [0051](0051-mcp-session-to-explicit-state-handle.md) 의 "관측 불가능한 컨텍스트 이동 금지" 를 잇는다.

## 1. 맥락 / Context

### 터진 것

2026-07-21, 긴 expression 을 골라 PR 을 열면 PR 생성이 통째로 실패했다. PR 의 선택 항목 식별자는
`quvi_pr_selected_entry.entry_key VARCHAR(500)` 에 저장되는데, expression 의 identity 는 v1.6.3 부터
**SQL 본문 전체**다 (`RefKeyResolver:51`, `SlVersionDiffService#buildExpressionMap:255` — `name`/`label`
컬럼을 폐기하고 identity 를 `expr` 로 옮긴 결과). 약 900자 expression 이 500자를 넘겨 PostgreSQL 22001
로 배치 INSERT 가 통째 롤백됐다.

### 폭 확장이 닫지 못하는 이유

1차 대응(PR #934)은 컬럼을 `VARCHAR(4000)` 으로 넓히는 것이었다. **경계를 넘지 못한다:**

- `quvi_semantic_expression.expr` 자체가 `VARCHAR(4000)` 이다 (`db/changelog/v1.0.0/002-create-tables.xml:697`,
  이후 어떤 changeset 도 이 컬럼을 수정하지 않았다).
- 저장되는 키는 종류 접두사가 붙은 파생값이다 — `"expression:" + expr` (`SlVersionDiffService#buildEntryKey:205`).
  **최대 4011자**. 컬럼을 4000 으로 넓혀도 경계값에서 여전히 넘친다.
- Oracle 에서는 **넓힐 수조차 없다.** `VARCHAR2` 상한이 4000 bytes(STANDARD)라 4011자를 담을 컬럼을
  선언할 방법이 없다. Liquibase 는 추상 타입 `VARCHAR(n)` 을 CHAR 한정자 없는 `VARCHAR2(n)` 으로 생성하고
  (전 changelog 에 컬럼 타입 `modifySql` 오버라이드 없음), 다국어 데이터에서는 문자 수보다 훨씬 앞서
  바이트가 소진된다. **실제 소진 시점은 배포 인스턴스의 `NLS_LENGTH_SEMANTICS` 에 달려 있어 repo 에서
  확정할 수 없다** — CLAUDE.md 가 말하는 "배포 서버 env 는 커밋값과 다를 수 있다" 의 전형.

근본 원인은 폭이 아니다. `semantic_layer.md` §`expr 정의` 가 expr 을 "subquery·복합 JOIN·윈도우 함수·
UNION ALL·CTE 안의 fragment" 를 포함한 **모든 가능한 SQL fragment** 로 정의한다. 즉 **identity 의 상한이
원리적으로 없는데 저장 폭에는 항상 상한이 있다.** 폭을 늘리는 대응은 경계를 옮길 뿐 없애지 못한다.

### 같은 지점에서 나온 두 번째 결함

선택 항목은 merge 시점에 **재계산된** branch 변경분과 문자열 대조로 매칭된다
(`SlMergeService#partialMerge:424`, `SlMergeCheckService#filterByPrScope:88`). 매칭에 실패한 선택은
아무 신호 없이 버려진다 — 걸러내는 필터일 뿐 검증이 아니다.

그리고 **PR 이 열린 branch 는 편집이 막혀 있지 않다.** 편집 차단은 main + `ACTIVE` 에만 걸려 있다
(`VersionWriteGuard#rejectIfMainActive`). 따라서 리뷰 중 운영자가 branch 를 수정하면, 승인자가 고른
항목이 조용히 빠진 채 merge 가 **성공으로 보고된다.** 부분 merge 기능의 존재 이유를 무너뜨리는 실패다.

### 잠금 장치는 대부분 이미 있었다

조사 결과 freeze 에 필요한 게이트는 이미 대부분 존재한다. 빠진 것은 write seam 하나뿐이다.

| 경로 | 현재 |
|---|---|
| rebase (`SlMergeService:192`) | 이미 `ACTIVE` 요구 → PR 열린 branch rebase 불가 |
| MCP 채널 포인터 (`BranchContextService#resolveMcpBranch:295`) | 이미 `ACTIVE` 요구 → PR 열린 branch 자동 탈락 |
| TUI active branch (`BranchContextService#validPersistedBranch`) | 동일 |
| merge base (`SlMergeCheckService#resolveMergeBase:128`) | fork 지점 고정 — main advance 가 branch 변경분을 바꾸지 않음 |
| **SL write seam** (`VersionWriteGuard#rejectIfMainActive`) | **main+ACTIVE 만 차단 — PR 열린 branch 편집 통과** |

## 2. 결정 / Decision

세 가지를 **함께** 정한다. 하나만 고치면 나머지가 새는 구조다.

### (1) 선택 집합의 identity 는 고정폭 지문으로 저장한다

원문 대신 **고정 길이 지문**을 저장하고, 사람이 읽을 **잘린 라벨**을 함께 둔다. 라벨은 표시 전용이며
매칭에 쓰지 않는다.

- **정규화하지 않고 원문 그대로 지문화한다.** 현재 매칭은 문자열 완전 일치이고, 리터럴 밖 공백만 다른
  두 expression 은 **서로 다른 항목 2개**다 (`buildExpressionMap` 이 raw `expr` 을 map key 로 씀).
  여기에 `SqlExprNormalizer` 를 끼우면 둘이 한 지문으로 뭉쳐 **하나를 고르면 둘 다 반영된다** — 동작
  변경이다. (그 유틸 자신도 정규형 충돌을 `AMBIGUOUS` 로 안전 처리하도록 설계돼 있는데, PR 경로에는
  그 안전장치가 없다.) 지문화는 저장 경계에서만 일어나고 **매칭 의미는 byte 단위로 현행과 동일**해야 한다.
- **의존성 확장은 지문이 아니라 원문 위에서 계속 동작한다.** cascade 는 항목 이름 구조를 해석한다
  (`SlMergeCheckService:315` 가 `model.element` 를 쪼개고 `:330` 이 join 의 모델 이름을 파싱). 지문은
  구조를 잃으므로 이 경로에 들어갈 수 없다.

### (2) PR 이 열린 branch 는 freeze 한다

편집 차단을 "main + `ACTIVE`" 에서 "main + `ACTIVE` **또는 PR 이 열린 branch**" 로 넓힌다. write seam
한 곳이 유일한 강제 지점이므로 TUI·MCP·admin UI 가 자동으로 함께 닫힌다.

리뷰 피드백 반영은 **PR 취소 → 편집 → 재 open** 경로로만 이뤄진다. 별도 '수정' 상태를 두지 않는다.

### (3) 선택 항목이 merge 시점에 발견되지 않으면 merge 를 거부한다

(2)에 의해 정상 흐름에서는 일어날 수 없다. 따라서 발생 자체가 **freeze 가 뚫렸다는 신호**이고, 조용히
넘기면 안 되는 무결성 위반이다.

### (4) 승인은 제안의 부분집합으로만 좁힐 수 있다

승인자는 merge 시점에 선택을 다시 고를 수 있으나(`/pr/partial-merge`, `diff-modal.js:509` 가 실사용),
**고정된 선택에 없던 항목을 더할 수는 없다.** 서버에서 강제한다.

이 규칙은 구현 계획 검증(2026-07-21) 중 발견됐다. UI 는 **이미 이렇게 동작한다** — 승인 화면이 렌더하는
diff 가 PR 범위로 필터된 것이라(`SlMergeCheckService#filterByPrScope:88` → `diff-modal.js:401,413`)
승인자에게는 제안된 항목만 보이고 체크 해제만 가능하다. 그러나 **API 는 임의 키를 받는다.** UI 관습으로만
지켜지는 성질을 서버 계약으로 올린다.

(2)를 도입하면서 이걸 열어두면 일관성이 깨진다 — 제안자의 편집은 막으면서 승인자가 검토되지 않은 항목을
넣을 수 있으면 freeze 가 지키려던 것이 반만 지켜진다.

### 포인터는 자동으로 옮기지 않는다

PR 이 열려도 작업 채널의 branch 포인터는 그 branch 를 계속 가리키고, **편집 시도만** 명시 거부된다.
읽기는 계속 허용된다. 현행은 `ACTIVE` 조건 때문에 포인터가 자동으로 main 으로 떨어지는데, 그러면
이후 편집이 main 에서 **새 branch 를 fork** 해 작업이 조용히 갈라진다 — ADR 0051 §1 이 "관측 불가능한
오염" 이라 부르며 닫은 바로 그 경로다. 취소하면 포인터가 그대로 유효해 편집이 재개되고, merge 되면
branch 종료와 함께 자연 정리된다.

### 기각한 것

- **컬럼 폭 확장** (PR #934, 2026-07-21 닫음). 위 4011 경계 + Oracle `VARCHAR2` 상한.
- **분할 텍스트 저장소(`quvi_text_store`)로 이전.** identity 는 *읽는* 값이 아니라 *대조하는* 값이다 —
  저장된 값을 다시 읽는 지점이 전 코드베이스에 없고, 두 소비 지점 모두 집합 포함 판정만 한다
  (`SlMergeService:424`, `SlMergeCheckService:88`). 분할 저장은 대조·인덱스·제약을 불가능하게 만들어
  용도와 정반대다. **이 repo 는 같은 판단을 이미 내렸다**: v1.4.0 에서 같은 테이블의 `description` 은
  분할 저장소로 옮기고 (`v1.4.0/001-migrate-expression-description-to-text-store.xml`) `expr` 은 인라인
  으로 남겼다 — 읽는 값과 대조하는 값의 구분.
- **안정 row id 저장.** 이론적으로 가장 옳지만 diff 계산 자체가 이름 기반이라 id-aware 로 바꾸는 수술이
  필요하고, 삭제된 항목은 branch 에 row 가 없어 base 쪽 id 를 써야 하는 비대칭이 남는다.
- **선택 집합에 유일성 제약 추가.** 중복은 이미 앱에서 제거되고 (`openPullRequest` 의 dedup), 기존 배포에
  중복 행이 있으면 제약 추가가 migration 을 실패시켜 **앱 기동을 막는다.** 이득(이미 있는 dedup) 대비
  위험이 맞지 않는다.
- **PR 을 독립 엔티티로 분리.** 감사 요건이 확인되지 않았고, branch 가 단명이라(`sl_version.md` I4)
  부속 기록만 영속시키는 것은 비대칭. 필요해지면 별도 결정으로.

## 3. 근거 / Why

**폭 대응과 지문 대응의 부등호.** 폭 확장은 "얼마나 긴 입력까지 버티나" 를 옮기고, 지문은 그 질문 자체를
없앤다. identity 상한이 없는 도메인(임의 SQL fragment)에서 전자는 언제나 다음 경계를 남긴다. 그리고
여기서는 후자가 **더 작은 변경**이다 — wire 계약이 바뀌지 않는다. 클라이언트는 지금처럼 전체 식별자를
요청 본문으로 보내고(HTTP body 에는 길이 제약이 없어 문제였던 적이 없다), 바뀌는 것은 저장 형식뿐이다.

**세 결정을 묶은 이유.** 지문만 도입하면 freeze 없는 상태에서 선택이 계속 어긋나고, freeze 만 걸면 경계값
overflow 가 남고, 거부만 넣으면 정상 흐름에서 실패가 난다. (2)가 (3)을 "일어나지 않는 일" 로 만들고,
(3)이 (2)의 강제를 검증한다.

**정규화를 거부한 이유.** 최초 검토에서 `SqlExprNormalizer` 재사용을 제안했으나 기각했다. 그것은 매칭
의미를 바꾸는 변경이고, 이 결정의 전제는 "저장 형식만 바꾸고 매칭 의미는 보존" 이다. 정규화는 별도
결정으로 다뤄야 할 독립 사안이다.

### 받아들인 trade-off

- **지문은 되돌릴 수 없다.** 운영 중 DB 만 보고 "이 PR 이 무엇을 골랐나" 를 복원할 수 없다. 라벨이 그래서
  선택이 아니라 **필수**다. 라벨 자체도 바이트 기준으로 잘라야 한다 — 문자 기준으로 자르면 Oracle 에서
  같은 함정에 다시 빠진다.
- **지문 규칙을 바꾸면 열린 PR 이 전부 무효**가 된다. 규칙을 처음에 확정해야 하고, 나중에 바꾸려면
  마이그레이션 시 열린 PR 을 강제 종료해야 한다.
- **freeze 는 리뷰 중 수정 비용을 올린다.** 취소 → 편집 → 재 open 이므로 선택을 다시 골라야 한다. branch 가
  바뀐 이상 다시 고르는 게 오히려 정합이라고 판단했다.

### 마이그레이션 — 컬럼 교체가 아니라 추가

지문을 vendor-neutral SQL 로 계산할 수 없어 Liquibase 만으로 백필이 불가능하다. 컬럼을 교체하면 **열려
있는 PR 들의 선택이 증발한다.** 따라서 지문 컬럼을 **추가**하고 기존 컬럼을 nullable 로 완화한 뒤,
읽을 때 "지문이 있으면 지문 대조, 없으면 기존 원문 대조" 폴백을 둔다. 기존 행은 옛 경로로 계속 동작하고
**데이터 이전 자체가 없다.** 한 릴리스 뒤 정리한다.

## 4. 함의 / Consequences

- **`sl_version.md`** — 이 도메인에 PR·부분 merge 개념이 한 줄도 없었다. Vocabulary 3항, invariant 3개
  (identity 의 유한 표현 / PR freeze / 미발견 시 거부), contract 4개(open·cancel·merge·freeze 중 포인터),
  의도된 비대칭 2개를 정착시킨다.
- **`semantic_layer.md`** — 개정 불요. 다만 이 spec 의 "`expr` = 임의 SQL fragment, 시스템에 opaque" 가
  I9 의 **전제**다. 이 정의가 바뀌면 I9 의 근거도 재검토 대상.
- **`quvibot.md` / `mcp_server_forward.md`** — 개정 불요. 포인터 유지 결정은 ADR 0051 의 결론(사람이 다루는
  축, 관측 불가능한 이동 금지)을 그대로 잇는다.

### 구현 상태 — 미착수 (spec 선행, Hard rule 1)

1. 편집 차단을 PR 열린 branch 로 확장 (`VersionWriteGuard`)
2. 지문 + 라벨 컬럼 추가 & 폴백 대조 (write 1곳 / read 2곳)
3. 미발견 선택 시 merge 거부
4. 포인터 status 조건 완화 (PR 열린 branch 도 포인터 유지)
5. 경계 회귀 테스트 — 4011자 및 다국어 바이트 경계

## 5. 의도된 비대칭 / 예외

- **지문은 저장 경계에만 존재한다.** 대조는 지문으로, 의존성 확장·diff 항목 생성은 원문으로. 코드만 보면
  "왜 전부 지문화하지 않았나" 로 보이지만, cascade 는 이름 구조를 해석해야 하므로 지문이 들어갈 수 없다.
- **라벨은 identity 가 아니다.** 잘린 값이 저장되므로 서로 다른 두 항목의 라벨이 같을 수 있다. 라벨로
  항목을 매칭하는 코드가 생기면 그 자체가 위반.
- **포인터가 편집 불가한 branch 를 가리킨다.** 코드만 보면 "쓸 수 없는 곳을 가리키는 포인터" 는 결함으로
  보이지만, 자동 이동이 만드는 조용한 분기가 더 나쁘다는 판단의 결과다 (ADR 0051).

## Appendix

### Changelog

- **2026-07-21** — 신규 작성. 2026-07-21 PR open overflow 사고에서 출발해, 폭 확장 대응(PR #934)이 4011자
  경계와 Oracle `VARCHAR2` 상한을 넘지 못함을 확인하고 지문 + freeze + 거부의 3-결정 묶음으로 전환.
  초안에서 제안했던 "정규화 후 지문화" 는 매칭 의미를 바꾸는 회귀라 기각.
- **2026-07-21 (같은 날, 구현 계획 검증 중)** — 결정 (4) 추가. 승인자 재선택 경로(`/pr/partial-merge`)가
  UI 실사용인데 서버가 부분집합을 강제하지 않음을 발견. (2) freeze 만으로는 "승인된 것 ⊆ 제안된 것" 이
  안 지켜지므로 같은 묶음에 편입. `sl_version.md` §4 PR merge 계약을 이에 맞춰 개정.
