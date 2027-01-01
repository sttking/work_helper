# rrrewd. 제품 소유 context 는 매 기동 표준값으로 맞춘다 — tool·response format 은 이름으로, prompt 는 `seed` description 으로 — Decision Record

> Date: 2026-10-02
> 영향 도메인: context (I1·I6·I7·I9, §2·§4·§5), pipeline (I6c, §5 SQL_AGENT 기본 user prompt), sl_version (§5 prompt 식별, merge 충돌), quvibot (stale-seed 신호)
> 관계: `context.md` I1(표준값은 부재한 자리만 채운다)을 **제품 소유 행에 한해 뒤집는다.** 운영자 행에는 I1 이 그대로다.

## 1. 맥락 / Context

I1 은 운영자가 배포 뒤 고친 값을 upgrade 가 되돌리지 않게 하려는 원칙이었다. 정할 때는 배포 사정을 담을
자리가 표준 행을 직접 고치는 것뿐이었다. 지금은 사정이 다르다.

- **배포 사정을 담는 자리가 따로 생겼다.** custom memory·skill(소유자 공간, I5)이 있고, I3·I4 가 표준값에는
  모든 업무 domain 공통의 것만 담도록 이미 강제한다.
- **tool·response format 은 curation 이 아니라 계약이다.** handler·parser 코드와 같은 릴리스에 묶여 있어 낡으면
  고장이다. 2026-10-02 다큐브 개발망 테스트서버의 두 Universe 에서 도구 행이 옛 릴리스 내용으로 남아 있었다 —
  `runTest` 의 `testIds` 가 "0-based 인덱스"(서버는 display_no 를 받는다), `addJoin` 의 옛 `joinType` 인자, Alchemist
  도구의 digest·unit 시절 문구 등. 이를 `EditContext` 로 4건 + 32건 손으로 맞췄고, 도구를 고칠 때마다 배포·Universe
  마다 같은 일이 반복된다. 인자 이름만 조립 시점에 채우던 예외(§5)는 이 증상의 한 조각만 덮었다.
- **prompt 는 둘 다다.** 코드와 맞물리는 부분(치환 토큰, 도구 이름)은 갱신이 필요하고, 배포마다 튜닝한 부분은
  지켜야 한다. 둘이 한 본문에 섞여 있어 행 단위로 "덮는다/안 덮는다" 를 정할 수 없다.

## 2. 결정 / Decision

1. **제품 소유 행은 매 기동 표준값으로 맞춘다.** 없으면 넣고, 내용이 manifest 와 다르면 manifest 로 되돌린다.
   - tool·response format: **manifest 에 있는 이름**(대소문자 무시)이 제품 소유다. 행 이름은 바꾸지 않는다(node 배선이
     그 철자로 가리킨다).
   - prompt: **description 이 `seed` 로 시작하는 행**(대소문자 무시)이 제품 소유다. `seed` 는 예약어다. 표준 prompt 의
     description 은 `seed`(단일)·`seed - system`·`seed - user`·`seed - user.gettable` 처럼 적는다.
   - 운영자 행(그 밖의 모든 행)은 건드리지 않는다. **배포가 prompt 를 다르게 쓰려면 예약어가 아닌 description 으로
     자기 행을 만들어 node 에 배선한다.**
2. **main 은 새 커밋을 만들어 맞춘다**(살아 있는 snapshot 을 고치지 않는 지금의 방식). 덮어쓰기 전 값은 직전
   커밋에 남고, 커밋 메시지가 갱신한 이름을 적는다. 바꿀 것이 없으면 커밋을 만들지 않는다.
3. **살아 있는 Branch 도 맞춘다** — fork 뒤에 그 Branch 가 고치지 않은 행만. 고친 행은 남겨 merge 에서 main 의 갱신과
   충돌로 드러나게 한다. 그리고 **양쪽이 같은 값으로 바꾼 항목은 merge 충돌이 아니다**(일반 규칙으로 둔다).
4. **편집 표면이 제품 소유 행을 거부한다** — 콘솔 `/context`(편집·삭제 선택지를 내보이지 않는다)와 `EditContext`,
   그리고 그 아래 service. 막지 않으면 고친 값이 다음 기동에 조용히 되돌아간다. import 도 제품 소유 행의 본문을
   싣지 않는다. pipelineTypes(Universe 의 값)는 영향 없다.
5. **예약어 이전 이름의 표준 prompt 는 아무도 안 고쳤을 때만 옮긴다.** 배포 행의 본문이 그 (name, description) 으로
   심겼던 표준값의 어느 판과 같으면(git 이력에서 뽑아 얼려 둔 지문, `seed/prompt_history.yaml`) description 을
   `seed` 이름으로 바꾸고 그 이름을 가리키던 node 배선도 옮긴다. 다르면 운영자 행으로 남기고 표준값은 따로 넣는다 —
   node 는 계속 운영자 행을 가리킨다. 살아 있는 Branch 가 그 옛 행을 고쳐 두었으면 옮기기를 미룬다.
6. **node 배선 없이 코드가 이름으로 부르는 prompt**(alchemist·note_section·note_reduce·setup_suggest_questions)는
   운영자가 역할 이름(`system`·`user`)으로 만든 행이 있으면 그것을, 없으면 `seed - <role>` 를 읽는다. 배선 화면이 없는
   자리라 운영자 행을 고르는 길이 이름 하나다.
7. **인자 이름 채우기 예외(§5)를 걷는다.** 행이 표준값과 같아지므로 할 일이 없다.
8. **실행할 코드가 없는 tool 행은 내린다** — manifest 에도 없고 핸들러도 없는 `quvi_tool` 행은 비활성으로 바꾸고 node
   배선에서 뗀다. 운영자가 만든 tool 도 같다: quvi 의 핸들러는 이름이 고정돼 있어 그 행을 실행할 길이 없고, 외부 tool 은
   MCP 로 붙는다(MCP tool 은 이 표에 행이 없다). 같은 이유로 운영자가 그런 tool 을 새로 만드는 것도 막는다.
   manifest 에서 빠진 `seed` 이름의 prompt 도 내린다. #1634 는 이것을 범위 밖에 두었으나, "운영자가 만든 tool 일 수
   있다" 는 유보가 근거를 잃었다.
9. **공급을 끄는 스위치(`quvi.context-seed.enabled`)를 걷는다.** 끈 배포는 제품 소유 행이 코드보다 낡아 고장만
   남고, 그 배포가 원했던 "context 를 전부 운영자가 소유" 는 운영자 행과 custom context 로 이미 된다.
10. **tool 이름의 legacy alias 를 걷는다** — 개명한 tool 의 옛 이름은 manifest 의 `formerNames` 에 적고, 기동이 그
   이름의 배포 행을 지금 이름으로 바꾸고 node 배선도 옮긴다. handler 는 지금 이름만 받는다. 같은 이유로 옛 인자
   이름(`@JsonAlias`)·옛 type 값(`rule`)·옛 response format 키(`models`)를 받던 자리도 걷는다 — 배포 행이 맞춰지므로
   agent 가 옛 이름을 볼 일이 없다. MCP 클라이언트는 연결마다 도구 목록을 다시 받으므로 따로 유예하지 않는다.
   운영자 행 prompt 의 옛 토큰(`{agent_context}`)은 남긴다 — 그 행은 기동이 맞추지 않는다.

**버린 접근 — prompt 도 manifest 의 (name, description) 으로 소유를 정한다.** 그러면 기존 배포의 `system`·`user`
행이 운영자가 고친 것이든 아니든 덮인다. 고쳤는지는 내용을 봐야 알고, 이름 관례만으로는 가를 수 없다.

**버린 접근 — 소유 표시 컬럼을 둔다.** schema 변경이 들고, 운영자 화면에서 보이지 않는다. description 예약어는 목록에서
그대로 읽힌다.

**버린 접근 — prompt 는 지금처럼 insert-if-absent 로 둔다**(#1634 초안). 코드와 맞물리는 토큰·도구 이름이 낡는 문제가
그대로 남고, tool 만 갱신하면 도구 이름을 부르는 prompt 가 옛 이름을 계속 말한다.

## 3. 근거 / Why

- I1 의 부등호는 "운영자 curation 의 자리가 표준 행뿐" 이라는 전제 위에 섰다. 자리가 따로 생긴 지금, 표준 행을
  curation 의 자리로 두는 값(배포마다 손으로 맞추기, 낡은 계약)이 지키는 값보다 크다.
- 소유를 행의 이름에 담으면 판정이 저장소 하나로 끝나고 운영자가 목록에서 바로 본다 — "이건 제품 것이라 다음 기동에
  돌아온다" 를 따로 알릴 자리가 필요 없다.

## 4. 함의 / Consequences

- **`context.md`** — I1 이 운영자 행으로 좁혀지고 제품 소유 행은 매 기동 맞춘다는 invariant 가 선다. §2 에 제품 소유·
  운영자 행, §4 의 공급 계약·description 약속이 `seed` 이름으로, §5 의 인자 이름 예외가 빠지고 전환·Branch·코드 직결
  prompt 의 비대칭이 든다.
- **`pipeline.md`** — I6c 와 §5 의 관례 이름이 `seed - system`·`seed - user`·`seed`·`seed - user.gettable` 로.
- **`sl_version.md`** — 양쪽이 같은 값으로 바꾼 항목은 충돌이 아니다. prompt 식별 예시가 `seed` 이름으로.
- **`quvibot.md`** — stale-seed 를 "신호로만 잡는다" 던 근거(insert-if-absent)가 낡는다. 제품 소유 행은 기동이 맞춘다.
- **`CLAUDE.md`** Context Seed Data 절 — seed 를 고치면 다음 기동이 배포에 반영한다.

## 5. 의도된 비대칭 / 예외

- prompt 는 description 으로, tool·response format 은 이름으로 소유를 가른다 — prompt 만 같은 이름 아래 여러 행이 서고
  node 가 그중 하나를 고르기 때문이다.
- Branch 에서는 fork 뒤에 고친 tool·response format 행을 덮지 않는다(main 은 덮는다). Branch 의 편집에는 되돌릴
  커밋이 없다.
- 2026-05-15(seed manifest 도입) 이전에 손으로 심은 prompt 는 지문이 없어 운영자 행으로 남는다.

## Appendix

### Changelog
- **2026-10-02** — 신규 작성 (#1634).
- **2026-10-03** — 결정 8(실행할 코드가 없는 tool 행을 내린다)·9(스위치 제거)·10(alias 제거) 추가.
