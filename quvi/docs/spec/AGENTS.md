# `docs/spec/` 작성법

> spec 작성법(다루는 것 · Hard rules · file 구조 · 작성 원칙)의 정본은
> [`../DOC_CONVENTION.md`](../DOC_CONVENTION.md)(daquv-core 공통)이고, 그 본문은 여기에 복사하지 않는다 —
> 복사본은 조용히 갈라진다. type 사이의 경계는 [`../AGENTS.md`](../AGENTS.md). 이 file 은 quvi 고유
> 사항(domain 지도·directory·공통 규칙에 quvi 가 더하는 것·예시·tool 연동)만 소유한다.

> **The shared convention** is `../DOC_CONVENTION.md`. Its 「Writing a spec」 part owns the card format — fields,
> the three shapes, `decide:`, the generated block. Do not write or edit a spec without it.

이 directory 는 **code 와 독립적인 business 의도** 를 담는다. code 가 무엇을 하는지(plan)가 아니라
무엇이어야 하는지(spec)를 적는다. agent가 code review 시 ground truth로 사용한다.

## quvi-data NL2SQL 핵심 concept

quvi-data NL2SQL은 세 domain 의 삼각관계로 동작한다:

- **eval gold SQL** — system 이 수렴해야 할 정답 분포. ground truth. harness(실행·분류·영속·
  multi-turn 구동)는 `eval_infrastructure.md`, 결과집합 동치 판정은 **`sql_eval.md`** 이며 두 file 이 invariant
  번호 공간을 공유한다. **Trajectory**(어떤 tool 을 어떤 인자로 어떤 순서로 불렀는가)의 판정과 "답 문장은
  채점하지 않는다" 는 규칙은 harness file 이 직접 소유한다.
- **Semantic Layer** — agent context를 gold 분포로 끌어가는 curation catalog. (`semantic_layer.md`)
- **operator tools** — agent 가 Semantic Layer·context 를 gold 분포로 맞춰 가는 도구. 데이터로 정할 수 있는 것은
  스스로 측정·편집하고 사람만 아는 것은 묻는다. 편집은 자기 Branch 에만 쓰고 main 에는 사람의 merge 로만 간다. (`mcp_server_forward.md`, `sl_version.md`)

본 절은 domain 간 위상만 정착시킨다. 각 domain 의 invariant·contract·예외는 해당 spec이 단일 진실.
다른 domain(`nl2sql_runtime`, `code_mapping`, `sl_version`, `agent`, `tui`, `auth_and_roles`,
`mcp_server_forward` 등)은 이 삼각형을 받쳐주는 실행·version·channel·관리·후처리 layer이며,
domain spec root 의 다른 file 들이 다룬다.

## directory 구조

```
docs/spec/
├── AGENTS.md                       ← 이 file (작성법)
├── sl_version.md                   ← domain spec (flat, root 직속)
├── code_mapping.md
├── nl2sql_runtime.md
├── ...
├── system/                         ← system/infra level spec
│   ├── SERVER_SPEC_BASE.md          ← 고객 제출용 단순 견적
│   └── SERVER_SPEC_INTERNAL.md      ← engineering 산정 model (단일 근거 + scenario 표)
└── bom/                            ← auto-generated SBOM artifact
    └── bom.*.json

docs/adr/                           ← Architecture Decision Record (spec의 형제 directory)
├── AGENTS.md                       ← quvi 고유의 ADR 규칙
├── _template.md                    ← ADR template
├── 0001-smq-deprecation.md         ← 옛 ADR — 4자리 번호 그대로
└── k7m2qx-kebab-title.md           ← 새 ADR — 임의 6글자 ID. 결정의 맥락(왜). spec은 결과를 cross-reference
```

결정 기록(ADR)과 spec 의 경계, domain spec 의 flat 구조는 공통 규약이 소유한다. ADR 의 quvi 고유
사항은 `../adr/AGENTS.md`.

**domain spec이 아닌 것은 하위 directory 에 둔다.** root 는 domain business 의도 문서만
있어야 intent review가 scan 범위를 명확히 잡는다.

- `system/` — system/infra level spec (server 구성, 배포, app 전반). domain 의도가 아니라
  운영 환경 정의이므로 domain spec과 갱신 주기·독자가 다름.
- `bom/` — `generate-sbom.sh`가 생성하는 SBOM JSON. 사람이 쓰는 spec이 아니라 artifact.

**`web_quvi` 를 부르는 card** — web_quvi 는 `main` 에서 빠졌고 릴리스 라인에만 있다. 그 이름으로 적힌 규칙은 그 라인의 것이다 —
`main` 의 code 와 맞대어 "없다" 고 적지 않는다. quring 이 이어받은 화면의 규칙은 quring 의 spec 이 이긴다.

intent review(`/quvi-review` skill)는 root 의 `*.md`만 domain spec으로 scan 한다.
새 domain spec을 만들 때는 root 에 직접 둘 것.

## 공통 규칙에 quvi 가 더하는 것

"spec이 다루는 것"·Hard rules·한 domain spec file 구조·작성 원칙은 공통 규약 본문을 따른다.
아래 번호는 **공통 규약의 Hard rule 번호**이고, 여기 적힌 것은 그 rule 에 quvi 가 더하는 것뿐이다.

### Hard rule 2 (business 용어) — quvi 의 표기

- **Rule card 로 옮긴 spec(머리에 `> ID prefix:` 가 있는 것)은 영어로 쓴다** — 공통 규약 「Language — English」.
  아래의 한국어 산문 규칙(음차 금지·서술어는 한국어 등)은 아직 옮기지 않은 spec 의 것이다. 제품 어휘가
  `ui_glossary.md` 표기 하나라는 규칙은 둘 다에 걸린다.
- business 에서 정착된 용어 예: "versionId", "branch".
- **제품 어휘는 영어 한 표기뿐이다 — `ui_glossary.md` 표기를 산문 안에서도 그대로 쓴다.**
  번역하지 않고(Document 를 "문서 항목"·"자료"로 바꿔 부르지 않는다), 동의어를 만들지 않고
  (Document Index 를 "문서 색인"으로 부르지 않는다), 옛 이름을 되살리지 않는다. 표에 없는 제품 어휘가
  필요하면 **표에 먼저 더하고** 쓴다 — spec 안에서 새 이름을 짓지 않는다.
  (이유: 같은 대상에 이름이 둘이면 독자는 그 둘이 다른 것이라고 읽는다. 특히 정의 없는
  한국어 조어는 *정의된 층이 하나 더 있다*는 인상을 만드는데, 찾아가면 아무것도 없다.
  화면과 spec 이 같은 말을 써야 운영자와 정비자가 같은 것을 가리킬 수 있다.)
- **⛔ 이름이 이미 정해진 어휘에 Vocabulary 가 두 번째 이름을 달지 않는다** —
  `- **Document (문서 항목)**:` · `- **Universe (범위)**:` 처럼 표기 옆에 괄호로, 또는
  `뜻풀이(= **이름**)` 처럼 등식으로. 뜻풀이는 정의 **본문**에 쓴다
  (`- **Universe**: … 가르는 범위`).
  **판정: 괄호 안의 말을 본문에서 쓸 것인가.** 쓸 것이면 이름이 둘이 되므로 하나를 고른다 —
  표에 있는 어휘면 표기가 이긴다. 안 쓸 것이면 그것은 뜻풀이이므로 본문으로 내린다.
  (이유: 별명은 등록되는 순간 그 file 본문이 그것으로 돌고 다른 file 은 표기를 쓰므로, 같은
  대상이 file 마다 다른 이름으로 불린다. 한 줄의 괄호가 수백 자리를 갈라놓는다.)
- **⛔ 등록한 이름을 본문이 쓰지 않으면 그것은 이름이 아니다** — 이름을 긴 형태로 등록해
  놓고 쓰는 자리는 전부 짧은 형태이거나, 영어로 등록하고 본문은 한국어 조어를 쓰는 식.
  **판정 둘을 함께 묻는다 — 그 이름으로 grep 하면 정의 한 줄만
  나오나, 그리고 본문은 그것을 *다른 이름으로* 부르나.** 둘 다 예일 때만 고친다(본문이
  이긴다). 본문이 그 구절을 그냥 되풀이하지 않을 뿐이면(`baseline path`·`guided decoding`
  처럼 서술형 이름) 이름이 둘인 것이 아니므로 놔둔다. 약어를 정의 이름에 다는 것도 같다
  (`- **PR**:`·`- **SL (Semantic Layer)**:`). 표기로 등록하고 축약은 `(이하 **PR**)` 처럼
  명시 선언한다.
- **⛔ 정의 본문이 별명을 선언하지 않는다** — `본문·화면의 X / Y 가 가리키는 대상과 같다`
  처럼. 같다고 적는 순간 그 file 은 세 이름으로 돌게 된다. 하나를 고르고 나머지는
  *어디서 그렇게 보이는지*로만 적는다 (`화면이 X 로 보이는 것이 이것`).
- **일반 기술 용어도 영어 표기로 쓴다** — `prompt`·`token`·`cache`·`index`·`embedding`·
  `vector`·`parser`/`parsing`·`cluster`·`degree` 처럼 **영어 정본이 있는 말**은 한글 음차
  (`프롬프트`·`토큰`·`캐시`…)로 적지 않는다. 음차는 표기가 갈리고(`캐시`/`캐쉬`), 조사에
  붙어 검색이 안 되며, 읽는 사람이 그것이 정의된 우리 용어인지 일반어인지 구분하지 못한다.
- **한국어로 두는 것은 서술어와 평서문이다.** 실행 주체·담당자·격리 축 같은 서술은 한국어로
  쓴다 — **영어 정본이 없는 말을 영어로 미는 것은 이 규칙이 요구하는 바가 아니다.** 판정:
  *이 말에 업계가 쓰는 영어 표기가 있나?* 있으면 영어, 없으면 한국어.
- **층·계층·gate·저장소처럼 들리는 이름을 정의 없이 쓰지 않는다.** 소유자가 없는 층은
  Vocabulary 에 정의하거나, 실재하는 spec file 명으로 바꿔 가리킨다.

### Hard rule 4 (code 어휘 금지) — quvi 의 보탬

- **"왜 이렇게 됐나"의 code 좌표는 ADR 소관.** class 제거·이관 같은 migration 기록은
  해당 ADR 본문에 남긴다 (예: supervisor→nl2sql 흡수는 ADR 0040).
- **keep-list (그대로 허용)**: business 정착 용어(`versionId`·`sessionId`·`branch` 등),
  SQL 표기(`DECIMAL(p,s)`·`SUM(amount)`), protocol·표준명(`MCP`·`WebSocket`·`SigV4`),
  타 spec invariant 참조(`(I5)`), domain 그 자체인 enum·op code(`ColumnVisibility`·`EQ`/`IN`·`RUNTIME`).
- **code 이름이 설 자리는 card 의 생성 block 하나다.** `script/spec_links.py` 만 그 block 을 쓰고
  (`code <ID> <symbol>...`·`sync`), PR check(`spec_links.py check`)가 symbol 의 실재를 대조한다.
- **이 금지는 domain 의도 spec 의 것이다.** domain 의도가 아니라 *code 에서 측정해 도출한 값* 을
  담는 문서(`system/` 의 sizing model)는 그 이름이 각 항의 정체 그 자체라 지우면 문서가 무의미해진다 —
  그런 문서는 자기 머리에 결합 규약을 선언하고, 휘발성 좌표(`.java:line`)는 부록으로 몰아 둔다.

### Hard rule 6 (branch 를 모른다) — quvi 의 보탬

- **line 분기의 정본은 `docs/VERSION_DIFF.md`** — q-play 의 PR 게이트웨이가 검수를 거친 머지마다 갱신 PR 로 유지한다. divergence 서사는 해당 ADR.
- ⚠️ **가장 흔한 오독**: *고객사에 배포된 외부 system* 의 version 은 대상이 아니다 — "v3.0 배포 gateway 의
  legacy 응답 format 을 한시 수용" 은 우리 branch 가 아니라 상대 system 을 가리키는 현재형 wire 계약이다.

### Hard rule 7 (번호 재사용 금지) — quvi 의 보탬

- code(주석·javadoc·test 이름·log)는 spec file 명·`§`·`I` 번호·ADR 번호를 인용하지 않는다 —
  주장 문장을 적는다. 좌표는 문서를 쪼개면 조용히 틀려지고, 문장은 spec 이 바뀌면 눈에 띄게
  거짓이 된다. ADR 은 기록이라 code 가 가리킬 대상이 아니다.
- **예외 하나: test class javadoc 의 `Rule: CL-I4, CL-I5` 줄.** rule card 로 옮긴 spec 의 *전체* ID 만
  쓴다. 이 줄은 좌표가 아니라 기계가 읽는 link 다 — 전체 ID 는 재사용되지 않고, 없는 ID 를 단 tag 는
  `spec_links.py check` 가 PR 에서 떨어뜨린다. 주장 문장은 그대로 `Purpose:` 에 쓴다.

### file 구조 — 골격이 걸리지 않는 문서

**골격은 domain spec 의 것이다.** 루트에 있으나 domain 의도가 아니라 *표* 인 문서 — 용어 정본,
명명 규칙, 설정 표면 — 는 이 골격을 따르지 않는다. 그런 문서의 계약은 산문이 아니라 표 자체이고,
빈 Contracts·Out of scope 절을 채우면 없는 약속을 지어내게 된다.

### Rule card 로 옮기기 — quvi 의 손

공통 규약 「Converting an existing spec」의 PR 하나가 quvi 에서 하는 일. 예: `column_label_gate.md`.

1. 머리에 `> ID prefix: XX` 를 단다 — 겹치면 `check_spec_format.py` 가 떨어뜨린다.
2. 영어 card 로 옮긴다.
3. 기존 번호는 ID 로 그대로 간다(`I4` → `CL-I4`). 애매한 자리는 `decide:` 칸 + Open questions.
4. 그 rule 을 잠그는 test class 에 `Rule:` 줄을 단다. 잠그는 test 가 없는 rule 은 `Tests: none` 으로 보이게 둔다.
5. card 마다 code 를 따라 읽고 `spec_links.py code <ID> <symbol>...` 로 Code 줄을 넣는다. 그다음 `sync`.
6. `check_spec_format.py`·`spec_links.py check`·`check_glossary.py`·`check_spec_alias.py` 가 통과한다.

## Writing a spec — the order

1. **Read the shared convention's 「Writing a spec」 and this file**, then the spec you are changing.
2. **Intent comes from the person, never from the code.** Read the code to find the gap, then ask — offer the
   readings as choices (`AskUserQuestion`) when they split into A/B. A cell nobody rules on is written
   `decide: <A> / <B>` and listed under Open questions; do not pick one reading silently.
3. **Ask only with evidence** — the code location and what it actually does (an input and its output). A suspicion
   without evidence is not a question.
4. **A bug is an issue, not a spec line.** If the answer is "the code is wrong", leave the spec as it is and open an
   issue (label `code-review-finding`).
5. **Write the card, then link it**: `spec_links.py code <ID> <symbol>...` for Code. A test that locks the rule gets a
   `Rule: <ID>` line, then `spec_links.py sync`. Check that the test fails with the fix reverted — a test that passes
   either way locks nothing. When the fix and the test land in one PR, the PR check runs this for you
   (`check_lock_revert.py`, a warning for now).
6. **Run the four checks**: `check_spec_format.py` · `spec_links.py check` · `check_glossary.py` · `check_spec_alias.py`.

## Good and bad cards

The shared convention has the full examples (a case table and an If / Then). These are the three mistakes quvi makes
most. `XX` stands for the spec's prefix.

### Assertive, with a reason
```markdown
#### XX-I2 · A version-aware operation names its version
- **Applies to**: every operation that reads or writes versioned data
- **Rule**: the caller passes the version context explicitly. A missing version is refused, never read as main.
- **Why**: a silent fallback overrides the caller's intent and becomes production drift.
```
- ❌ `- **Rule**: version context is handled appropriately` — vague
- ❌ `- **Rule**: if versionId is null, the bundle falls back to main` — this is the code reverse-engineered, not
  intent; and if it *is* intended, it is an asymmetry with its own Why

### An intended asymmetry states why
```markdown
#### XX-A1 · A branch reads main's auto-collected values
- **Applies to**: auto-collected values seen from a branch
- **Rule**: a branch has no auto-collection of its own; it reads main's values read-only.
- **Why**: auto-collection spends system resources, so one place owns it.
```
- ❌ `- **Rule**: a branch can also take main's values` — "can", and no Why

### No code names in rule text (Hard rule 4)
- ❌ `- **Rule**: AgentManagementService.evictCacheAfterCommit clears the cache after commit`
- ✅ `- **Rule**: a agent definition change leaves the resolver cache only after its commit succeeds.`
  `- **Why**: evicting before commit makes a rolled-back definition's stale entry permanent.`
  — the class and method go into the generated block through `spec_links.py code`, nowhere else.

## intent review와의 통합

`/quvi-review` skill 의 intent 단위가 이 directory 를 primary 입력으로 사용한다. 채점 기준으로는 공통 규약
(`../DOC_CONVENTION.md`)과 이 file 을 함께 읽는다 — 공통 규약을 못 찾으면 review 를 시작하지 않는다.
- 각 spec의 Invariants / Contracts와 code 를 대조 → drift 발견 시 finding
- 의도된 비대칭 section 은 false-positive 차단
- spec이 없는 domain 은 review 품질이 낮으므로 우선순위 낮음
