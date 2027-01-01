# Intent review (Part 2)


목적: `docs/spec/`에 적힌 **비즈니스 의도**와 구현 코드 사이의 drift를 찾는다.
패턴 매칭이 아니라 spec invariant/contract와 코드 동작의 비교.

## 개념적 차이 (Hygiene vs Intent)

| | Hygiene 8축 | Intent |
|---|---|---|
| 입력 | `hygiene.md` 의 checklist | `docs/spec/v{ver}/*.md` (코드 무관 spec) |
| 방식 | 모듈 순회 + 패턴 검사 | spec invariant·contract와 코드 비교 |
| 출력 | findings (확정적) | findings (spec 명백 위반) + questions (spec 모호) |
| 범위 | project 전체 | scope-based (subpath) |
| 빈도 | 가끔 (대규모 review) | 자주 (refactor 직후, PR 후) |

## Methodology

### Step 1: Build mental model from specs
대상 도메인의 spec 전부 읽기:
- `docs/DOC_CONVENTION.md` — spec 작성 규칙의 정본 (`docs/spec/AGENTS.md` 는 quvi 가 더하는 것만)
- `docs/spec/*.md` — 도메인 spec (루트 직속 flat 구조). 시스템 spec은 `docs/spec/system/`, SBOM은 `docs/spec/bom/`에 분리되어 있어 자동 제외됨

각 spec에서 추출:
- **Vocabulary**: 도메인 용어
- **Invariants**: 항상 참이어야 하는 명제 (코드는 이걸 어기면 안 됨)
- **Contracts**: 인터페이스가 약속하는 의미
- **의도된 비대칭**: 코드만 보면 이상하지만 의도된 것 (false-positive 차단)
- **Out of scope**: 이 도메인이 책임지지 않는 것 (review 범위 외)

### Step 2: Read target code
지정된 scope의 모든 source file 읽기.

### Step 3: Compare code vs spec — TWO output channels

**Channel A: FINDINGS (spec 명백 위반)**
- spec invariant "X must Y"인데 코드가 Y'
- spec contract "method M의 input은 non-null"인데 method M이 null 받아 silent substitute
- spec과 코드의 명백한 어긋남이 있을 때만 finding으로

**Spec-vocabulary 우선 룰 (CRITICAL — Intent 특화)**:
Intent finding 의 1차 인용 단위는 **spec 의 invariant / contract 좌표 + quote** 다.
코드 좌표(`File`, `Found at`) 와 코드 quote 는 *재현 위치를 가리키는 보조* 일 뿐, finding 의
주장 근거가 아니다.

- `Spec` (invariant/contract id) + `Spec quote` (1-3 lines) 는 **MANDATORY**.
  둘 다 인용 못 하면 → Intent finding 이 아님. Channel B (Question) 으로 보내거나 drop.
- `Found at` (file:line) 는 MANDATORY (재현용). `Evidence` (code quote) 는 **OPTIONAL** —
  코드 한 줄로 위반이 자명할 때만 짧게 (1-5 lines). spec quote 가 이미 위반을 설명하면 생략.
- `Issue` / `Suggestion` 본문은 **spec 어휘** 로 쓴다. 클래스 / 메서드 이름을 쓰지 말 것 —
  rename 시 finding 이 stale 해진다. 코드 식별자가 꼭 필요하면 `Found at` 의 backtick 인용에만.

**Channel B: QUESTIONS (spec 모호, 사용자 답 필요)**
- 코드에 anomaly (asymmetric calls, silent fallback, comment-code drift, inconsistent application)
- AND spec이 직접 다루지 않음 (invariants에도 없고 의도된 비대칭에도 없음)
- 사용자가 의도 확인해야 finding으로 승격

### Step 4: Skip 조건
- spec의 "의도된 비대칭"에 명시된 패턴 → 보고 금지
- spec의 "Out of scope"에 명시 → 보고 금지
- hygiene 영역 (logging, naming, missing test) → 보고 금지 (hygiene 책임)
- 추측만으로 evidence 없음 → 보고 금지
- `worth.md` 에 걸리는 것 (넓고 가치 낮은 Info, 문장만 근거로 화면을 바꾸는 수정) → 빼지 말고 `**Worth**` 칸을 달아 보고

### Step 5: Question 품질 게이트
질문을 쓰기 전에 (버리는 관문이 아니라 잘 묻는 법이다):
1. 파일을 더 읽으면 답이 나오나? 나오면 먼저 읽는다.
2. 답할 사람이 고를 수 있게 A/B/C 로 쓴다. 고를 것을 못 쓰겠으면 무엇을 모르는지 그대로 쓴다.
3. "bug" 라는 답이 무엇을 바꾸는지 한 줄로 쓴다.

## Output Format

Work queue 통합용으로 hygiene 과 같은 marker / ID / Verdict 필드를 유지하되, **인용
우선순위는 spec 좌표가 1차, 코드는 보조**. 위 Step 3 의 Spec-vocabulary 우선 룰 적용.

```
<!-- FINDING:001 -->
### [Intent] Critical: <Title>
- **ID**: `{project}_intent_{seq}`
- **Spec**: `<spec-file>` <invariant-or-contract-id>      ← MANDATORY
- **Spec quote**:                                          ← MANDATORY (1-3 lines)
  > spec 본문에서 위반당하는 invariant / contract 문장
- **Found at**: `path/to/file.java:lineNumber`             ← MANDATORY (재현 좌표)
- **Evidence** (OPTIONAL, 1-5 lines):                      ← spec quote 로 자명하면 생략
  ```java
  drift 가 한눈에 안 보이는 경우에만 코드 인용
  ```
- **Issue**: spec 어휘로 drift 1-2 sentences (클래스/메서드 이름 금지 — rename rot 방지)
- **Suggestion**: 정렬 방법 1-3 sentences (spec 어휘)
- **Verdict**: `pending`
---
```

Spec 좌표 / Spec quote 가 둘 다 없는 finding 은 Intent 카테고리가 아니다. Channel B 의
Question 으로 옮기거나 drop.

Severity 매핑:
심각도는 어긴 규칙의 종류가 아니라 지금 누가 무엇을 잃는가로 정한다 (area 리뷰와 같은 자).
- 지금 사용자나 데이터가 다친다 — 권한 없는 사람이 보거나 바꾼다, 데이터·입력을 잃는다, 틀린 답을 맞는 것처럼 낸다, 흔한 길에서
  기능이 멈춘다 → `Critical`. Issue 에 그 피해와 거기에 이르는 길을 적는다. 적지 못하면 Critical 이 아니다.
- 실제 문제지만 닿는 폭이 좁다 — 드문 순서·설정에서만 난다, 운영자만 겪는다, 기록이 빠진다 → `Warning`
- 오늘 잃는 것이 거의 없다 — 미세 drift, 문서화 부족 → `Info`
invariant 를 어겼다는 것만으로 `Critical` 이 되지 않는다.

질문은 별도 섹션 `## Questions`에 출력 (work queue에는 안 들어감, 사용자가 답 후 finding으로 승격):

```
## Questions

<!-- QUESTION:001 -->
### Q1: <Title>
- **Severity if bug**: critical / warning / info
- **Location**: file:line
- **Code evidence**:
  ```code
  1-10 lines
  ```
- **Possible intents**:
  - A) ... (intentional reason)
  - B) bug — should be ...
- **Why uncertain**: 1-2 sentences
- **Spec impact if intentional**: which spec section to update
- **User answer**: _(blank)_
```

## What NOT to do

- spec content를 finding으로 그대로 적기 X
- 모호한 open question ("이 코드의 의도는?") X
- hygiene 질문 (logging, naming, test coverage) X — hygiene 영역
- 파일 단위 순회 X — spec invariant 단위로 trace
- spec 좌표(invariant/contract id) + spec quote 둘 다 인용 못 하면 finding drop
  (코드 evidence 만 있고 spec 좌표 없는 건 Intent finding 이 아니라 Question 후보)
- `Issue` / `Suggestion` 본문에 클래스 / 메서드 이름 박지 말 것 — rename 시 finding stale.
  spec 어휘로 적고, 코드 식별자는 `Found at` 의 backtick 인용에만

## Project-Specific 메모

spec 작성된 도메인은 `docs/spec/` 디렉토리 참조 — `nl2sql_runtime.md`, `semantic_layer.md`,
`code_mapping.md`, `agent.md`, `mcp_server_forward.md`, `sl_version.md`, `trace.md`,
`eval_infrastructure.md`, `auth_and_roles.md`, `proxy.md`, `web_integration.md` 등.

spec이 없는 도메인은 review 품질이 낮으므로 우선순위 낮음. 신규 spec 추가는
공통 규약 `docs/DOC_CONVENTION.md` 와 `docs/spec/AGENTS.md` 참조.
