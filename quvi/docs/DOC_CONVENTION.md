# daquv-core 문서 규약 — `docs/spec/` · `docs/adr/`

이 파일은 daquv-core의 **모든 repo가 공유하는** 문서 규약의 정본이다. `docs/spec/`과 `docs/adr/`을
두는 repo는 예외 없이 이 규약을 따른다.

출처: `daquv-core/quvi`가 2025-11 이후 실사용으로 다듬은 규약이다. 여기 있는 것은 **repo에 무관한
부분뿐**이다 — quvi 고유의 도메인 지도와 도구 연동(`code_review.sh`, `tmp_plan/`, `VERSION_DIFF.md` 등)은
quvi가 자기 `docs/AGENTS.md`에 소유한다.

## 이 규약이 소유하지 않는 것

각 repo가 자기 것으로 갖는다. 여기에 복사하지 않는다.

| 그 repo의 것 | 어디에 |
|---|---|
| 이 repo가 어떤 도메인으로 갈라지는가 | 그 repo `docs/AGENTS.md` |
| spec 도메인 지도 (spec이 어떻게 갈라지는가) | 그 repo `docs/spec/README.md` — 문서마다 행을 더하는 목록이 아니다(아래 「동시 작업」) |
| 세 칸 밖의 디렉토리 (`reference/`, `runbook/`, 벤더 자료 등) | 그 repo `docs/AGENTS.md` |
| 감사·리뷰 도구 연동 | 그 repo |

## 파일 이름 — 역할로 가른다

두 이름이 경쟁하는 이유는 하나가 **규칙**이고 하나가 **목록**인데 같은 칸에 놓였기 때문이다.
역할로 가른다.

| 이름 | 역할 | 내용 |
|---|---|---|
| `AGENTS.md` | **규칙** | 이 규약을 가리키는 포인터 + 그 repo 고유 사항만 |
| `README.md` | **안내** | 그 디렉토리를 읽는 길잡이(spec 도메인 지도 등). 규칙을 적지 않고, 문서마다 행을 더하지 않는다 |

`docs/AGENTS.md`는 아래 한 줄로 시작한다. 규약 본문을 복사하지 않는다 — 복사본은 조용히 갈라진다.

> 문서 규약(spec/adr 작성법)의 정본은 `q-platform/docs/DOC_CONVENTION.md`.
> 이 파일은 이 repo 고유 사항만 소유한다.

## 동시 작업 — 새 문서는 자기 파일만 더한다

새 spec·ADR을 더하는 변경(PR이든 기본 브랜치 직접 커밋이든)은 **그 문서 파일 하나만 더한다.** 이 규약은
새 문서마다 공유 파일의 같은 자리를 고치게 하거나, 쓰는 순간 repo 전체 상태(다른 브랜치·열린 PR)를 알아야
하는 규칙을 두지 않는다.
(이유: 여러 에이전트와 사람이 같은 repo에 동시에 문서를 더한다. 공유 자리는 내용과 무관하게 충돌하고,
"지금 가장 큰 번호"는 쓰는 쪽이 볼 수 없는 값이다.)

- **ADR 목록은 디렉토리다** — 아래 「ADR 목록은 디렉토리다」.
- **ADR 핸들은 임의 ID다** — 아래 「작성 규약」.
- **spec 인덱스는 도메인 지도다.** spec은 flat이라 파일 목록은 디렉토리가 든다. `docs/spec/README.md`는
  도메인이 어떻게 갈라지는가를 적고, spec 파일마다 행을 더하지 않는다.

## 세 칸

| 칸 | 한 문장 | 시제 | 정본 |
|---|---|---|---|
| **spec** | "지금 X가 참이다 (invariant·계약)" | 현재 | **문서** — 코드가 conform |
| **deployment** | "이렇게 빌드되고 이렇게 배포된다" | 현재 | **코드·compose·script** — 문서가 따라감 |
| **adr** | "우리는 X로 하기로 했다 (왜)" | 현재→과거 (결정 서사) | 동결·append-only |

파이프라인: **(결정) → adr + (spec | deployment) → code.**

adr은 spec의 하위가 아니라 **형제**다. 하나의 결정이 서사(adr)와 계약(spec)을 동시에 낳는다.
종속시키면 spec이 재작성될 때 그 adr들이 고아가 된다.

## 판별자 셋

타입이 헷갈릴 때 "결정됐나/안 됐나"로 묻지 않는다 — 그 축은 `adr 제안`을 엉뚱한 곳으로 보낸다.

1. **spec ↔ deployment = 정본이 어느 쪽인가.**
   spec은 문서가 정본이라 코드가 어긋나면 **코드가 틀린 것**이고, 그 어긋남을 찾는 것이 감사다.
   deployment는 코드가 정본이라 문서가 어긋나면 **문서가 틀린 것**이다.
   판정: *이 문장이 코드보다 먼저 참인가?* 그렇다면 spec.
2. **spec ↔ code = 의도(WHAT/WHY) vs 구현(HOW).**
3. **adr ↔ 나머지 = 서사(왜·과거) vs 진실(무엇·현재).**

### ⚠ spec은 "아직 안 만든 설계"가 아니다

가장 흔한 오용이다. spec을 미구현 설계함으로 쓰면 구현 세부와 변경 기록이 계속 흘러들어온다.
**spec은 구현 여부와 무관하게 현재형 계약이다.** 안 만들어진 것은 그 spec의 invariant가
아직 코드에서 참이 아니라는 뜻일 뿐이고, 그 어긋남이 바로 감사가 찾는 것이다.

아직 아무도 방향을 고르지 않은 물음은 그 spec의 `Open questions`로 간다.

## ADR 게이트 — 무엇이 바뀌었는지 지목할 수 없으면 ADR이 아니다

ADR은 durable한 무언가를 *바꾼* 결정만 적는다. 어느 spec의 어느 invariant가, 또는 어느 배포·빌드
형상이 이 결정으로 달라졌는지 지목할 수 없으면 ADR이 아니다.

- 통과: repo 구성 전환, 통합 모델 변경, 런타임 co-packaging — spec은 안 건드려도 **배포 형상을 바꿨다**.
- 탈락: **가지 않은 길을 닫은 결정.** 시스템에서 아무것도 달라지지 않는다. 거처는 `README.md`
  ("왜 제품이 이 모양인가").

"결정됐다 + 왜가 있다"만으로는 부족하다. 그 둘만 보면 상품·포지셔닝 판단까지 ADR로 샌다.

## "결정 안 된 것"의 거처

미결은 ADR에 적지 않는다. 거처는 셋뿐이다.

| 상태 | 거처 |
|---|---|
| **미결** ("아직 안 정함") | spec `Open questions` |
| **소유된 미결** ("내가 정하는 중, 비준 전") | adr `제안` |
| 결정됨 (+ 무언가 바뀜) | adr `채택` |

`adr 제안`은 미결이 샌 것이 아니라 **소유된 결정의 비준 대기**다. 근거를 들어 한 방향을 *고른*
순간 그건 소유다.

---

# Writing a spec

## What a spec covers

- **WHAT/WHY**: what must be true and why. HOW is in the code.
- **No tense**: domain intent is absolute. A spec changes only when the business changes.
- **Relation to code**: the spec is ground truth, and the code conforms to it.
- **Update cadence**: only on business change. It is not updated by every implementation PR.
- **Size**: a spec is a compact summary of the intent behind the code. It does not restate the code, it states each rule once, and it refers to a rule elsewhere by its ID.

## Language — English

Specs are written in English. The one exception is product wording quoted exactly as the repo's glossary or screen shows it, in whatever language that is.
(Reason: in the same rule, Korean costs about 15% more tokens than English with `o200k_base`, and about 69% more with `cl100k_base` (measured 2026-10-24). Mixed-language prose also wraps English terms in Korean particles, and most spec maintenance churn came from transliteration and terminology fixes.)

## Structure

Domain specs are **flat**: one file per domain, directly under `docs/spec/`.
**No version directories** (`v3.0/` and the like): copying 99% of the previous version is redundancy and drift.
Anything that is not a domain spec (system estimates, generated artifacts, working drafts) goes into a subdirectory.

## Hard rules

2. **Write in business terms.** Exception: terms the business itself has settled on.
3. **Do not fear staleness.** If the business has not changed, the spec should not change either.
   "It doesn't match the code" is itself the critical signal.
4. **Rule text carries no code vocabulary.** Class, method, field and package names appear only in a card's generated link block. They never appear in rule text, Why, Vocabulary or an appendix.
   (Reason: a code name is a fact with a tense. Written by hand it rots quietly, because a rename does not fail anything. In the generated block a script writes the names and a PR check verifies they exist, so a name can be wrong for at most one PR and is fixed by rerunning the script, not by editing the spec.)
   - Keep-list for rule text: settled business terms, SQL notation, protocol and standard names, references to other rules by ID, and enum or op codes that are the domain itself.
5. **Write only what must be true now. Never write how *this document* has changed.**
   Test: does this sentence say what is true now, or how this document changed? If the latter, delete it, whatever its form (section title, bullet, header line, parenthesis).
   - Where the deleted material belongs: decision narrative in `docs/adr/`, pure change in git log.
   - When an open question closes, settle its conclusion in the body and delete the question. Leave no tombstone.
   - **No `Last updated`, `Amended YYYY-MM-DD` or `Checked <date>` lines.** When a file was last touched says nothing about what is true now. git holds the update time, and the ADR holds the decision date.
   - ⚠ **Most common misreading**: a Why such as "(previously the system did X)" is the *system's* past and explains why the rule has this shape. Keep it. Only the *document's* past is deleted.
   (Reason: a document's past does not just go stale, it **asserts the opposite of current fact**. The body gets updated while nobody fixes that record, and one stale sentence reads to an implementer as a constraint.)
6. **A spec does not know which branch it is on.** No branch names, PR numbers or "this line only".
   (Reason: specs are written on the development line and flow into release branches.)
   - ⚠ Not covered: versions of *external* systems. Those are present-tense wire contracts that point at the other system.
7. **Rule IDs and section numbers are never reused or renumbered.** A deleted ID stays empty.
   (Reason: frozen ADRs, tests and review findings cite rules by ID. A recycled ID silently moves those citations onto a different claim, and the ADR cannot be fixed. **This is the one rule a machine cannot catch**, because it is a violation along time that no snapshot check sees.)

## Domain spec file layout

```markdown
# {Domain} — Business Intent

> ID prefix: CL                         ← required. Permanent; see 「Rule cards」
> Related: {paired specs·ADRs}          ← optional. Timeless topology only (Hard rule 5)

## 1. Purpose / Why      One paragraph: the business reason this domain exists.
## 2. Vocabulary         Two tables, States and Actions. Every term a rule uses is defined here.
## 3. Invariants         One rule card each.
## 4. Contracts          What the public interfaces promise. Meaning, not implementation. Rule cards.
## 5. Intended asymmetries  Patterns that look inconsistent from the code alone but are deliberate.
                         Stops review false positives. Rule cards.
## 6. Out of scope       What this domain explicitly does not own. The more you list, the more accurate review gets.

## Appendix (optional)
### Open questions      Undecided. Every `decide:` cell is listed here. When it closes, settle the
                        conclusion in the body and delete the question.
```

**Section numbers follow from the section names and order; they are not a convention in themselves.** The numbers above are what a spec written in this layout from the start receives. **When an existing spec drops a section while moving into this layout, Hard rule 7 wins**: the deleted number stays empty, so headings may read `1, 3, 4, 5, 6, 7`, and that is compliant. Do not renumber them 1–6.
(Reason: frozen ADRs cite spec sections by number. Shifting numbers moves those citations silently onto another section. An empty number shows the reader that something was removed there; a shifted number leaves no trace. **A visible scar beats an invisible lie.**)
⚠️ This allowance applies **only when a section is removed during conversion**. A new spec uses 1–6.

## Vocabulary — States and Actions

Two small tables, never one mixed list:

- **States**: the values a domain object can be in (`ACTIVE`, `PENDING`, `REJECTED`, …), with one line each on what the state means.
- **Actions**: what the system does (save, freeze, display, …), each with one meaning.

A rule that says something "stops", "allows" or "skips" names which action it acts on. The action columns of a case table and the verbs after **Then** are terms from the Actions table.
(Reason: an action word used without a definition is the commonest source of drift that is really ambiguity. "DEACTIVE stops 적립" was implemented as stopping the freeze while rows were still saved, and review then reported the other reading as drift.)

## Rule cards

Every invariant, contract and intended asymmetry is a card.

- **Heading**: `#### <PREFIX>-<ID> · <one-line title>`, e.g. `#### CL-I4 · How the turn's label is stored`.
- **ID**: the spec's prefix plus the rule's number. An existing spec keeps its numbers (`I4` → `CL-I4`), so old citations still read correctly. The full ID is permanent (Hard rule 7). When a spec is split or renamed, each card keeps its full ID, prefix included.
- **Fields**: `Applies to` or `When` (required), the body in one of the shapes below, `See` (optional; other rules by ID), and `Why` (required, short). After them comes the generated link block (「Links」).
- **One rule, one place.** If a condition belongs to another rule, refer to it with `See`; don't restate it.

### Shapes

| Use | When |
|---|---|
| **Case table** | Three or more cases. Add `Evaluation: first matching row, top to bottom`. The last row is `otherwise`. |
| **If / Then** | One condition. Fields `If all:` or `If any:` with one condition per bullet, then `Then`, then `Otherwise`. An inner **or**/**and** is written out in bold. |
| **Prose** | Rules about ordering in time or locking (lock order, "count after saving") and pure rationale. Fields `Rule` and `Why` only. |

- **Every case is covered.** A case table ends with `otherwise`, and an If / Then card always has `Otherwise`, even when it is "nothing happens".
- **Undecided is written as undecided.** A cell nobody has ruled on reads `decide: <A> / <B>` and is listed under Open questions. Don't write one reading and leave the other implicit.

### Example — case table

```markdown
#### CL-I4 · How the turn's label is stored
- **Applies to**: the turn's label for one (column, Universe)
- **Evaluation**: first matching row, top to bottom

| # | Condition                                          | Save              | Freeze                              | Display    |
|---|----------------------------------------------------|-------------------|-------------------------------------|------------|
| 1 | a REJECTED row exists for the (column, label, type) | no                | —                                   | turn label |
| 2 | the column has an ACTIVE row                       | no                | —                                   | turn label |
| 3 | the column has a DEACTIVE row                      | decide: no / PENDING | no                               | turn label |
| 4 | otherwise                                          | yes               | yes, unless CL-I5 or CL-I7 holds it | turn label |

- **See**: CL-I5 (when not to freeze) · CL-I6 (display) · CL-I7 (gate)
- **Why**: the machine never revives a label a person took down, and overwriting a frozen
  label would silently push out wording a person approved.

<!-- generated: spec-links — do not edit -->
- **Code**: `ColumnLabelService#saveGeneratedLabels` · `ColumnLabelService#upsert`
- **Tests**: `ColumnLabelGateIntegrationTest#deactivatedColumnIsNotAutoFrozen`
<!-- /generated -->
```

### Example — If / Then

```markdown
#### YJ-Q028 · Failing leftover RUNNING cycles at startup
- **When**: an instance starts
- **If all**:
  - the cycle is RUNNING
  - its owner is this instance **or** unrecorded (legacy)
  - it is older than the stale threshold
- **Then**: fail the cycle
- **Otherwise**: leave it
- **Why**: failing every RUNNING cycle would kill one really running on another instance,
  including during failover overlap.
```

## Links — the generated block

Each card ends with one block between `<!-- generated: spec-links — do not edit -->` and `<!-- /generated -->`:

- **Code**: the symbols that enforce the rule.
- **Tests**: the tests that lock it. A rule with no test says `Tests: none`, which is visible, not silent.

The rules:

- **Nobody edits the block by hand.** A script in each repo rewrites it from two sources: tests that name the rule (`Rule: CL-I4` in the test's purpose line), and the symbols a review run traced for that rule.
- **A PR check verifies the links**: every listed symbol exists, and every rule ID a test names exists. A rename that breaks a link fails the PR. The fix is to rerun the script.
- **Tests cite the rule they lock by full ID.** That is safe because IDs are permanent (Hard rule 7) and checked.

## Drift

- **The unit of checking is a card, or one row of its case table.** Each row is one yes/no question: does the code do this?
- **A finding is keyed by rule ID and row** (`CL-I4 row 3`), so the same drift is recognized from one run to the next.
- **A finding carries a witness**: a failing test, or a concrete input and the wrong output. Without one it is a question for the spec owner, not a finding.
- **Review is scoped to the change**: the cards whose links name a changed file, plus any card the change edits. A full sweep is the exception, not the routine.
- **A fix locks itself.** A drift fix and a test naming the rule go in the same commit.

## Checks each repo runs

The tooling belongs to each repo (「이 규약이 소유하지 않는 것」). The checks it must enforce as PR checks are fixed here:

| Check | Fails when |
|---|---|
| Format | a card lacks `Applies to`/`When` or `Why`; a case table has no `otherwise` row; an If / Then card has no `Otherwise`; an action column or Then verb is not in the Actions table; a `See` ID does not exist; an ID repeats; a `decide:` cell is missing from Open questions; a spec this PR converts has more tokens than it had before conversion |
| Links | a symbol in a generated block does not exist; a test names a rule ID that does not exist; a generated block was edited without the script |

(Reason: the token limit binds only the converting PR, because only there is the rule set unchanged, so more tokens can only mean prose added or left unreduced in translation. After conversion a spec grows when rules are added; that growth is the cost of the feature, not of the wording, and restatement is caught in review by "One rule, one place" and the short Why.)

## Converting an existing spec

- **A spec converts whole, in one PR**: English, rule cards, and the generated blocks together. Never half-converted, and never a bulk translation of many specs.
- The PR is reviewed once for intent, because translation can quietly change meaning. Ambiguities found along the way become `decide:` cells, not silent choices.
- **Until a spec converts, its current form is compliant.** New specs are written in this form.

## Writing principles

- **No vagueness**: no "appropriately", "if needed", "as far as possible". A rule is assertive.
- **Grouping is explicit**: `If all` / `If any`, with any inner **or**/**and** in bold. Never "X (or Y) and Z" in one sentence.
- **No implementation leakage**: no "in this method", "this class". Interfaces and contracts only.
- **State the reason**: every card has a short Why, so the reader knows the intent and review does not raise false positives.
- **List out of scope generously.**

---

# ADR 작성법

`docs/spec/`이 "지금 무엇이 참인가"라면 ADR은 "왜 그렇게 결정했고, 무엇을 버렸고, 어떤 trade-off를
받아들였나"다.

| | `docs/spec/` | `docs/adr/` |
|---|---|---|
| 시제 | 현재형 ("~여야 한다") | 과거형 ("~하기로 결정했다") |
| 질문 | 무엇이 invariant인가 | 왜 그렇게 결정했나 |
| 갱신 | 비즈니스가 바뀔 때 본문 수정 | **append-only** (결정은 일어난 사실) |
| 독자 | 구현자·code review (ground truth) | "왜 이렇게 됐지?"를 묻는 사람 |
| 안정성 | drift 신호로 취급 | 동결 (결정 시점의 기록) |

> ⚠ **이 분리는 한 번 하고 끝나지 않는다.** Changelog 절을 비운 뒤에도 같은 서사가 헤더의
> `Last updated` 세대 스택이라는 다른 형태로 되살아난다. 형태를 막는 것으로는 안 되고
> **"여기(ADR)에 쓸 것을 저기(spec)에 쓰고 있는가"**로 읽어야 한다.

## 무엇이 ADR이 되나

- **cross-cutting 결정** — 여러 도메인 spec을 가로지르는 설계 변경.
- **단일 도메인 진화** — 한 spec 안의 방향 변경·정정. 잘못 세운 invariant를 뒤집은 결정 같은 것.
- **되돌리기 어려운 trade-off** — 맥락을 잃으면 다음 결정이 같은 함정에 빠지는 종류.
- **방향 전환** — 이전 접근을 폐기하고 갈아탄 결정.

ADR이 **아닌** 것: 순수 기계적 변경(rename, field drop — git log로 충분), 구현 세부(코드·PR로).

### 방향 전환 ADR은 「무엇을 버렸는지」와 그것이 왜 깨졌는지까지 적는다

되돌려진 형태는 시간이 지나 새 제안으로 다시 올라오고, 그때 기록이 있으면 설계 논쟁을 열지 않고
조사 한 번으로 닫힌다. 대상은 **있었다가 되돌려진 형태**다 — 가지 않은 길은 여전히 ADR이 아니다
(위 게이트).

- **거처가 ADR만은 아니다.** 뒤집힌 결정이 spec의 「의도된 비대칭」이나 invariant의 이유 절에
  정착해 있는 것이 정상이다. 쓸 때도 읽을 때도 `adr/`과 `spec/`을 둘 다 본다.
- ⚠ **「지금 왜 안 되는가」와 「그 모양이 왜 사라졌는가」는 다른 근거다.** 현재 구현·계약으로 반대
  이유를 열 개 대도 *전에 그렇게 했다가 깨졌다*는 그 목록에 들어 있지 않다. 둘 다 적는다.

## 작성 규약

- 파일명 `<ID>-kebab-title.md`. **ID는 임의로 뽑은 6글자** — 소문자 Crockford base32(`0-9`와 `i l o u`를 뺀
  영소문자), 첫 글자는 영문자(`k7m2qx`). 아무것도 보지 않고 뽑는다:
  `python3 -c "import secrets as s;L='abcdefghjkmnpqrstvwxyz';print(s.choice(L)+''.join(s.choice('0123456789'+L) for _ in range(5)))"`
  한 번 쓴 ID는 재사용하지 않는다.
  (이유: 「동시 작업」. 뽑을 수 있는 ID가 약 7.4억 개라 ADR 2,000개에서도 둘이 겹칠 확률이 약 0.3%다.
  첫 글자가 영문자라 ID가 옛 번호로 읽히지 않는다.)
- **이미 있는 ADR은 파일명·번호를 그대로 둔다.** 4자리 번호(`0182`)는 그 ADR의 핸들로 남고, 두 형식이 한
  디렉토리에 섞인다. 기존 ADR에 이미 두 번 쓰인 번호도 고치지 않는다.
- **ID는 인용 핸들일 뿐 연대기가 아니다.** 연대기는 `Date`(결정 시점)가 carry한다. 옛 결정을 backfill해도
  `Date`엔 실제 결정 시점을 적는다. `ls` 순서를 timeline으로 읽지 말 것.
- **기록된 적 없는 옛 결정은 발견 즉시 backfill.** 늦게 적어도 결정은 일어난 사실이고, 그 맥락은
  git diff가 복원해주지 못한다. backfill의 수익은 연표를 채우는 데 있지 않고, 같은 형태가 다시
  제안됐을 때 조사 한 번으로 끝난다는 데 있다.
- 영향받는 spec은 ADR 본문에 명시한다. 그 spec들은 자기 invariant를 자기 본문에 정착시키고,
  결정 맥락은 이 ADR로 cross-reference한다.
- **머리말이 목록의 한 행이다.** 제목 줄 `# <ID>. 제목`, supersession 배너, `Date:` 줄(첫 `YYYY-MM-DD`가
  결정 시점). ADR 하나에 대해 목록이 알려줄 것은 모두 그 파일 자신이 든다.
- **New ADRs are written in English.** An existing ADR stays in the language it was written in. It is a record, and translating it would rewrite it.
- **A new ADR's header states the decision briefly**, right after `Date:`:
  ```markdown
  > Date: 2026-10-24
  > Decision: <what was decided, 1–3 lines>
  > Rejected: <path not taken> — <why it failed or was not taken>; <…>
  ```
  `Decision:` is required. `Rejected:` is required whenever an alternative was weighed, and each entry carries its reason.
  A reader judging whether an ADR is relevant ("has this been tried, and why did it go?") reads only the header. The body is for a reader who needs the argument.
  (Reason: quvi's ADRs were a median of about 2.5k tokens each and 711k in total, measured 2026-10-24 with `o200k_base`. The question asked before re-proposing a shape (was it tried, and why did it go?) is answered by those two lines.)
- **A rule is cited by its full ID** (`CL-I4`), never by a bare number. A bare `I4` exists in many specs; the full ID names one rule permanently (「Writing a spec」 Hard rule 7).

## ADR 목록은 디렉토리다

ADR마다 행을 더하는 목록(인덱스 표)을 두지 않는다. `docs/adr/`의 파일들이 목록이고, 각 파일의 머리말이
그 행이다. 새 ADR은 파일 하나만 더한다.
(이유: 손으로 쓰는 표는 모든 새 ADR이 같은 자리 — 표 끝 — 에 행을 더해서, ADR을 쓰는 변경 둘이 동시에
있으면 내용과 무관하게 부딪힌다.)

- **읽는 법.** 제목은 파일명(kebab)과 첫 줄에, 결정 시점은 `Date:`에, 효력은 제목 아래 배너에 있다.
  결정 시점순으로 보려면:
  `grep -m1 -HiE '^[>-] *(\*\*)?date(\*\*)?:' docs/adr/*.md | sort -t: -k3`
- **옛 인덱스 표.** 지우거나, 동결 표시를 달아 남긴다 — 새 행은 더하지 않는다. 표에만 있던 열(근거·영향
  도메인 등)이 필요하면 그 ADR 본문에 이미 있는지 먼저 본다.
- **버린 길.**
  - 머리말에서 표를 만들어 커밋하는 워크플로 — 충돌은 없애지만 repo마다 워크플로·공유 도구 참조·봇의
    기본 브랜치 push가 따라온다. 디렉토리가 이미 목록이라 그 값이 없다.
  - "최댓값 + 1" 순번과 열린 PR 대조 — 대조는 PR에서만 돌고, 필수 체크로 걸 수 없는 repo에선 권고에
    그친다. 직접 커밋은 대조할 곳이 없다.
  - PR 번호를 ADR 번호로 — 직접 커밋에는 PR 번호가 없다(2026-09 quvi는 ADR 39개 중 32개를 기본 브랜치에
    직접 커밋했다). 섞어 쓰면 "최댓값 + 1"이 앞으로 올 PR 번호와 겹친다.
  - 날짜-제목 파일명(`YYMMDD-제목.md`) — 같은 날 여럿이면 제목에 기대고, 핸들이 길어 인용이 무겁다.
  - 손으로 쓰는 표에 `merge=union` — GitHub의 머지 가능 판정은 `.gitattributes` 머지 드라이버를 따르지 않는다.

## ADR의 완료 조건 = spec 개정

ADR이 할 일은 영향 도메인의 spec을 고치는 것까지다. ADR 머리말에 쓰지 않는 것 둘:

- **구현 상태** — "구현 완료", "구현 미착수", "Phase A 적용"
- **status 필드** — "제안", "채택", "동결"

(이유: 둘 다 시제가 있는 사실이라 동결 문서에 두면 낡는다. 구현 상태는 코드와 이슈가, 결정의
생사는 아래 supersession 배너가 든다.)

## Supersession 배너

배너 없는 ADR은 유효하다. 배너는 옛 ADR이 후속 ADR에 밀렸을 때만 단다. 자리는 **제목 바로 아래,
`Date:` 위**. 마커는 문장 맨 앞에 오고 둘뿐이다.

| 마커 | 조건 |
|---|---|
| `⚠️ **Superseded by ADR [ID](파일.md)** (YYYY-MM-DD) — …` | 본문 전체가 효력 상실 |
| `⚠️ **Partially superseded by ADR [ID](파일.md)** (YYYY-MM-DD) — …` | 일부만 |

**`개정`·`반전`·`철회`·`Amended`·`Deprecated` 같은 변종을 만들지 않는다.** 결정이 바뀌었으면
새 ADR을 쓰고 옛 것에 배너를 단다 — 옛 ADR 본문을 고쳐 "사실은 이제 이렇다"고 덧쓰지 않는다.
ADR은 사실의 기록이라 사라지지도, 다시 쓰이지도 않는다.

배너 본문에 셋을 담는다: **(a) 어느 ADR이** — 링크 · **(b) 무엇을** — `§N` 범위, `Partially`면 필수 ·
**(c) 남은 것 중 무엇이 여전히 유효한가**. 후속 ADR의 `관계:` 줄에 무엇을 대체하는지 함께 적는다.

---

# 서술 문서를 만들지 않는다

**한 파일에 정본 방향이 반대인 두 층을 겹치지 않는다.** "구조 개요"·"아키텍처 지도" 류의 서술
문서는 코드를 보고 쓰이므로 코드가 정본인데, 시간이 지나면 그 안에 invariant를 끌어들인다.
그러면 그 invariant는 "코드가 정본" 선언 아래 묻혀 **감사 대상에서 빠진다.**

새 문서를 만들기 전에 묻는다: **이 문서의 정본은 문서인가 코드인가?** 답이 갈리면 파일을 나눈다.
