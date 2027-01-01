# 0028. EK drift 정비 — Assayer 판정·Digester 를 Alchemist 머신러리 재사용 정비 agent 로 통합 — Decision Record

> ⚠️ **Superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the maintenance agent that authored and fixed Notes (Alchemist, Assayer, Digester) is retired with the Note
> machinery; the Document Index refresh replaces the periodic check.

> Date: 2026-06-29
> 영향 도메인: knowledge

> 발단: "②③ 을 합치고 정비를 agent 화한다(혹은 Alchemist 로 흡수한다)" 결정과 그 이유를 기록한다.

## 1. 맥락 / Context

EK(External Knowledge — 운영자가 올린 외부 문서를 정제해 agent 에게 노출하는 기능)는 2단 모델이다:
**origin**(외부에서 들어온 정본, 시스템이 못 고침) → **digest**(하나 이상의 origin 을 종합한 정제
지식, agent 가 읽는 단위). origin↔digest 는 N:M. origin 이 바뀌면 digest 가 낡는다(**drift**).

결정 시점, 이 drift 를 지키는 일이 **서로 호출하지 않는 세 컴포넌트**로 쪼개져 있었다:

- **① Alchemist** (`agent/alchemist/`) — `InspectOrigin`·`GetDigest`·`WriteDigest`·`EditDigest` 등 7개
  tool 을 쥐고 도는 EK 의 유일한 진짜 tool-calling agent. 운영자(또는 chat 맥락)가 영구 digest 를
  *처음 등록* 할 때 origin 을 읽고 본문을 저작한다.
- **② Assayer** (`service/knowledge/ExternalKnowledgeAssayerService` + `…AssayerScheduler`) —
  `@Scheduled` 배치. **LLM 을 한 번도 안 쓴다.** `hasDrift()` 는 origin 의 현재 `content_checksum` 이
  digest 에 박제된 `collation_checksum` 과 같은지 비교(`checksumEquals`)하는 게 전부. 다르면 라우팅만
  한다 — 문서형이면 ③ 호출, 구조화형이면 사람 검수로 escalate.
- **③ Digester** (`service/knowledge/DigesterService`) — `synthesize(userId, name, origins)`.
  origin 목록만 받아 digest 의 description+body 를 LLM 으로 한 방에 생성하는 stateless 호출. **옛 digest
  본문은 입력에 안 들어간다** — patch 가 아니라 origin 에서 새로 찍는다. 호출자는 Assayer 하나뿐.

흐름은 `assayOne()` → `hasDrift()` → 문서형이면 `Digester.synthesize().join()` 로 통째 재생성, 구조화형
이면 `createReview()` 로 escalate. 이 분리는 spec `knowledge.md` 의 I6~I10·I23 으로 결정화돼
있었다.

짚인 **세 가지 문제**:

1. **checksum drift 는 byte 단위로 멍청하다.** origin 이 조금이라도 바뀌면 drift=true — 오타·공백·
   리포맷에도 발화하고, 그러면 사람이 정성껏 저작한 digest 를 통째로 full-regen 으로 갈아엎는다
   (**over-correction**).
2. **"품질 보장" 이 실은 없다.** Assayer 의 비교는 *origin-now vs origin-at-collation* 이지 **origin↔digest
   내용 비교가 아니다.** 그래서 *저작 시점부터 부실했던* digest 는 origin 이 안 바뀌는 한 영원히 안 잡힌다.
3. **한 관심사를 세 조각이 나눠 쥐어 아무도 끝까지 못 한다.** Assayer 는 판정만(reasoning 불가),
   Digester 는 옛 digest 를 안 보고 한 방에 통째 재생성(surgical patch 불가), Alchemist 만 둘 다 할 수
   있는데 정비 경로엔 안 들어온다. 매번 정보를 잃으며 다음 조각에 넘긴다.

## 2. 결정 / Decision

**②③ 을 하나의 정비 agent 로 합치고, 그 agent 는 Alchemist 머신러리를 재사용한다.** 새 agent 클래스는
짓지 않는다.

1. **단일 agent, Alchemist 머신러리 재사용 (D2=a).** 정비 agent 는 별도 산출물이 아니라 공용 executor
   `ExecuteQuviBot` + 기존 tool handler(`InspectOrigin`/`GetDigest`/`EditDigest` …)를 재사용한 **Alchemist
   의 또 다른 진입점**이다. 차이는 코드가 아니라 데이터 — `nodeType + promptKey + tool-link config`. 따라서
   추가 코드는 공유 factory 메서드 한 개 수준이며 중복은 config 로 흡수돼 ≈ 0.

2. **싼 결정적 게이트 *뒤에* agent (D1=a).** I8 의 배치+증분 checksum 비교를 **공짜 pre-filter** 로 유지
   하고, 통과한 작은 집합에만 agent 를 돌린다. checksum 은 "들여다볼 가치 있음"이라는 신호로만 쓰이고,
   "정말 의미 있게 틀어졌나"는 그 뒤의 agent 가 내용으로 판단한다. 비용은 변경량에 비례(I8 의 cost∝change
   보존).

3. **agent 는 언제나 origin↔digest 를 대조해 교정안을 생성하며, 차이는 *반영* 경로뿐이다 (D3=옵션1/1-A).**
   하나의 reconciliation 능력이 세 진입점으로 노출된다:

   | 진입점 | 맥락 | tool 권한 | 반영 |
   |---|---|---|---|
   | **① 저작 직후 self-check** | 인터랙티브 (사람이 봄) | full Alchemist (Write 포함) | 즉시 |
   | **② 무인 정비 · 문서형 명백** | 무인 | 읽기 + surgical `EditDigest` | 자동 |
   | **③ 무인 정비 · 문서형 애매 / 구조화 전부** | 무인 | 읽기 + `EditDigest` + escalate(교정안 첨부) | **admin 승인 후** |

   - 문서형 drift 는 명백하면 surgical `EditDigest` 로 **자동 반영**(full-regen 폐기), 애매하면 escalate.
   - 구조화형 drift 는 항상 escalate — 자동 *반영* 금지(I23 유지).
   - escalate 는 **propose-and-approve (1-A)**: agent 가 교정안을 생성·첨부하고, admin 은 승인/거절만 한다.

4. **저작 직후 self-check 도입.** 저작 turn 안에서 본문 저작 직후, 같은 agent 가 origin↔digest 를 1회
   대조 검증한다. 문제 2(저작-시점 부실 digest)의 정공법. 인터랙티브 맥락이라 full 권한이어도 안전하다.

5. **무인 경로의 blast radius 는 prompt 가 아니라 capability 로 제한한다.** 무인 정비 진입점이 link 하는
   tool set = `InspectOrigin`·`GetOrigin`·`GetDigest` + `EditDigest` + escalate. **`WriteDigest`(통째
   재작성)·`DeleteDigest` 는 무인 surface 에서 제외** — 큰 사고를 구조적으로 불가능하게 한다. self-check
   진입점(인터랙티브)은 full Alchemist 그대로.

6. **트리거 (D4=D4-1).** 정비 트리거는 **I8 의 주기 배치 + 증분을 그대로 유지**한다(이벤트 구동으로
   전환하지 않음). self-check 는 *digest 저작* 이라는 시스템 내부의 단일·명확한 이벤트 직후 동기 훅으로
   추가된다 — I8 의 "origin 변경 이벤트 누락" 논거와 직교(저작 이벤트는 누락이 없으므로). origin *변경*
   자체에 즉시-정비 훅을 거는 것은 채택하지 않는다.

**버린 접근:** D1(b) 전수 agent 감지(매 tick 전 digest LLM loop = 비용 폭발) 및 백그라운드 sweep
(base-rate 낮은 안정 corpus 에 자율 mutation = phantom drift). D2(b) 전용 신규 정비 agent(차이가 config
로 흡수되므로 코드 중복만 남음). D3 옵션 2 "항상 propose-for-review"(문서형 자동화까지 죽여 admin 부하
폭증). D3 옵션 3 "전부 자동/confidence"(구조화 자동 = blast radius 최대 + self-reported confidence 가
overconfident 로 샘). 1-B "flag-and-redirect"(사람이 재등록 = 부담 큼). D4 이벤트 구동 전환(I8 누락 논거
정면).

## 3. 근거 / Why

**D1=a — 게이트가 아니라 교정 단계에서 문제를 푼다.** 문제 1(over-correction)·3(정보 흘림)은 *감지가 너무
자주 발화* 라서가 아니라 *발화하면 통째 갈아엎음* 이라서 아팠다. checksum 을 싼 신호로 격하하고 그 뒤
agent 가 surgical 하게 처리하면 false-positive 가 "파괴적"에서 "agent 가 보고 no-op" 으로 떨어진다 — (a)
만으로 문제 1·3 이 풀린다. (b) 가 더 사는 건 문제 2 하나뿐인데, 문제 2 는 detection 문제가 아니라
"origin 이 안 바뀌어도 다시 읽기" 라서 어떤 change-detection 게이트로도 못 잡고 오직 비용으로만 산다.
전수 agent·sweep 은 I8 의 "변경 없으면 공짜" 성질을 깨고 상시 흐르는 세금을 만들며, 그 비용의 95%+ 가
"이 digest 멀쩡함"을 재확인하는 데 쓰인다. 더 나쁜 건 오염: 안정 corpus 의 실제 부실률은 낮아, base rate
가 낮은 곳에 자율 mutation 을 걸면 agent 가 "찾아낸" 문제의 다수가 false positive 가 된다(I9 가 존재하는
이유를 정면으로 건드림).

**D2=a — 이 코드베이스에서 agent 차이는 코드가 아니라 config 다.** tool set 은 이미 config-driven
(파이프라인에 link 된 도구만 conditional 등록)이고 prompt 도 DB 행이다. 그래서 "near-clone 두 agent"가
아니라 "공유 factory 하나 + DB config 두 벌"이며, D2(b)의 우려(중복)는 native 확장 메커니즘으로 사라진다.
그러면서 분리(좁힌 persona)가 위임(full Alchemist 호출)보다 오염에서 우위인데, 핵심 원칙은 **무인 자율
loop 의 blast radius 는 *지시* 가 아니라 *능력* 으로 제한해야 한다** 는 것이다. `WriteDigest`(통째
재작성)가 손에 있으면 LLM 은 어려운 surgical edit 보다 쉬운 통째 재작성으로 기울어, D1 에서 없애려던
문제 1 이 슬그머니 되살아난다. prompt("삭제 마")는 어길 수 있지만 도구가 없으면 어길 방법이 없다.

**D3=옵션1/1-A — 옵션 3 의 문제는 *자동* 이 아니라 게이트가 *self-reported confidence* 라는 점이다.**
구조화 자동 수정의 위험은 origin 가용성과 무관하다. 등록 시점에도 스키마는 agent 가 아니라 engine 이
결정적으로 만들고(I17, "LLM 판단은 digest/description 에만"), agent 는 설명만 붙인다. 정비가 위험한 진짜
이유는 **이미 그 테이블 위에 쌓인 것** — L1 사용자 편집(`quvi_ek_mutate_history`, I24)·federation
의존(I21)이 스키마 변동에 조용히 깨지고, 무인·조용 맥락에서 깨진/빈 파일이 자동으로 새 진실이 된다.
"등록=빈 땅, 정비=사람 사는 집." 이 위험 판단을 LLM 의 자가 확신에 위임하면 overconfident 한 순간
새어나가므로, 구조화는 **규칙으로** escalate 한다(현 코드·I23 정합). 단 escalate 를 1-A(propose-and-approve)
로 두어 agent reasoning 의 가치(②③ 통합 취지 — "이미 origin/digest 를 본 주체가 직접 고친다")는 살리고
*반영* 만 사람이 게이트한다 → 현 Assayer 의 "판정만"보다 풍부하고 I10(admin 확정)과 강하게 정합한다.
"이론상 안전한 구조화 자동 하위집합(L1·join 의존 없음 + 결정적 스키마 호환)"은 존재하나, 그를 가려내는
정밀 스키마-diff 기계는 구조화 drift 의 드묾 대비 복잡도 이득이 약해 *별건* 으로 미뤘다.

**self-check — 문제 2 는 origin 무변경 시 어떤 change-detection 으로도 못 잡으므로, 저작 직후 1회 대조가
정공법이다.** blast-radius 우려는 처음부터 *무인* 경로에만 걸린 얘기였고, self-check 는 admin 이 결과를
즉시 보는 인터랙티브 맥락이라 full 권한이어도 안전하다.

**방향 전환 맥락.** I6/I8/I9 는 "싸고 결정적인 게이트 + 명시 증거 자동교정"으로 정당하게 섰다 — origin
변경이 여러 경로라 이벤트가 누락되므로 배치+증분이 맞았고(I8), 잘못된 자동교정이 정제 지식을 조용히
오염시키므로 명시 증거만 자동 적용했다(I9). 부등호가 뒤집힌 건 그 분리가 **reasoning 을 끝까지 가져가지
못하는 비용**(문제 2·3)을 드러내면서다. 이 ADR 은 싼 게이트(I8)는 그대로 두고, 그 뒤에서 reasoning 을
한 주체가 끝까지 책임지게 바꾼다 — 게이트를 버리는 게 아니라 게이트 *뒤* 를 채운다.

## 4. 함의 / Consequences

각 spec 은 자기 invariant 를 자기 본문에 정착시키고(별건 spec PR), 여기서는 결과를
cross-reference 로 묶는다.

- **`knowledge.md`**
  - **I6** (저작·교정 주체 모델) — 자동교정 주체가 stateless digester → Alchemist 머신러리 정비 agent 의
    surgical `EditDigest` 로 바뀐다. *개정.*
  - **I8** (트리거/감지) — 배치+증분 게이트는 **유지**(pre-filter 로 의미 확장: 전체 감지가 아니라 agent
    reasoning 앞단). self-check 가 *저작-직후* 별도 트리거로 추가된다. *명확화.*
  - **I9** (자동교정 경계) — full-regen → surgical `EditDigest`. 명백한 문서형만 자동 반영, 애매/구조화는
    propose-and-approve(승인 게이트). *개정.*
  - **I10** (admin 확정 권한) — escalate 가 propose-and-approve 로 강화된다(agent 제안 + admin 승인).
    *정합·강화.*
  - **I23** (구조화 자율성) — escalate **유지**(자동 반영 금지 불변), 단 agent 가 진단·교정안을 첨부한다.
- **review 큐 확장 (1-A).** `ExternalKnowledgeReview` 가 admin 에게 보여줄 **교정안 본문**을 담아야 한다
  (현재 `question` 텍스트 한 줄뿐) — 긴 본문은 `TextStoreService` 로 분할 저장. 신규 인프라.
- **운영 제약 carry (구현에서 반영, 이 ADR 의 결정 아님).** digest 단위 동시편집 lock(admin 저작 중
  정비 agent 가 같은 digest 를 고치는 충돌), 배치 안 agent loop 의 timeout·retry 상한·멱등성.

## 5. 의도된 비대칭 / 예외

- **문제 2(저작-시점 부실 digest)는 self-check 로 닫힌다.** origin 무변경 분까지 전수 상시 sweep 으로
  덮는 것은 §3 의 비용·오염 논거로 기각.
- **같은 reconciliation 능력이 진입점별로 권한이 다르다** — 인터랙티브(self-check)=full Alchemist,
  무인 정비=surgical only. 코드만 보면 "같은 agent 인데 도구가 다름"이 inconsistent 해 보이나, 이는
  blast radius 를 능력으로 자른 의도된 capability gate 다.
  - **⚠️ D5·§5(무인 = surgical only, WriteDigest 전면 배제)는 [[0045-ek-auto-alchemist-unattended-authoring]]
    가 supersede** — auto-alchemist per-connection 토글(default OFF)이 켜진 연결에 한해 무인 진입점이
    `WriteDigest` 를 조건부로 쥐고 낙관 발행 + 사후 감사한다. OFF 배포는 이 §5 그대로. `DeleteDigest` 무인
    배제는 유지. (나머지 결정 D1~D4·self-check 은 불변.)
- **origin 은 여전히 못 고친다 (I7 불변).** drift 원인이 origin 노후면 사람에게 교체를 요청만.

## Appendix

### Changelog
- **2026-06-29** — 신규 작성. Assayer 를 agent merge digester 로 합치는 결정.
  D1=(a)·D2=(a)·D3=(옵션1/1-A)·self-check·D4=(D4-1) 소유. spec 본문 개정(I6/I8/I9/I10/I23)은 별건.
- **2026-07-09** — **§2-D5·§5(무인 경로 `WriteDigest`·`DeleteDigest` 전면 배제)를
  [[0045-ek-auto-alchemist-unattended-authoring]] 가 supersede** — auto-alchemist 토글 조건부 `WriteDigest`
  + 사후 감사로 재정의(`DeleteDigest` 배제는 유지, OFF 배포는 D5 그대로). 나머지 결정 불변.
