# 0045. auto-alchemist 무인 저작 — 조건부 WriteDigest + 원천 소멸 retire + 사후 감사 backstop — Decision Record

> ⚠️ **Superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — unattended Note authoring (auto-Alchemist) is retired with the Alchemist; a Document Index refresh runs on a
> schedule, on save and on Index now.

> Date: 2026-07-09
> 영향 도메인: knowledge.md (§5·I9·§4.6 개정, retire lifecycle 신설)
> Supersedes: 0028 §2-D5·§5 (무인 경로 WriteDigest·DeleteDigest 전면 배제)

## 1. 맥락 / Context

ADR 0028 D5·§5 는 무인 정비 진입점의 blast radius 를 **prompt 가 아니라 capability 로** 잘랐다 — 무인
스케줄러는 읽기 + surgical `EditDigest` 만 쥐고 `WriteDigest`(통째 재작성)·`DeleteDigest` 는 구조적으로 안
준다. 그 부등호는 **"무인 정비 = *이미 있는* 문서형 digest 를 origin 대조로 소폭 교정"** 이라는 좁은
스코프에서 성립했다: 사람이 loop 안에 없으니 통째 재작성 능력을 빼 over-correction·조용한 오염을 구조적으로
막고, 첫 저작·대폭 재작성은 대화형 Alchemist·review 큐로 돌린다.

무인 대량 수집이 그 스코프를 넓힌다 — 연결된 저장소(q-play 위키 → S3)에 문서를 쏟아두면 **사람 손 없이 origin
등록·첫 digest 저작·라이프사이클**까지 도는 무인 대량 수집(첫 dogfooding 고객). 여기서 0028 D5 의 부등호가
뒤집히는 세 맥락:

- **무인 첫 저작은 `EditDigest` 로 불가능** — 편집할 기존 body 가 없다. bootstrap 은 `WriteDigest` 를 요구한다.
- **대폭 변경은 surgical `EditDigest` 보다 통째 재작성이 정직** — origin 이 크게 바뀌면 조각 교정이 오히려 오염.
- **살아있는 코퍼스는 삭제/rename 이 일상** — 위키 페이지가 지워지면 origin 이 유령으로 남아, 없는 문서에서
  합성한 stale digest 를 영구 서빙한다. 자동 등록(add)만 있고 은퇴(retire)가 없으면 코퍼스는 늘기만 한다.

## 2. 결정 / Decision

**무인 `WriteDigest` 를 *능력으로 전면 배제*(0028 D5)에서 *per-connection 토글 조건부 + 사후 감사 보장* 으로
재정의한다. `DeleteDigest` 는 여전히 무인에서 배제한다(코드 floor 불변).**

1. **§5 flip = auto-alchemist 토글(A-i).** 무인 진입점의 `WriteDigest` 부여를 `quvi_ek_auto_ingest` 의
   per-connection `enabled` 로 게이트한다. **default OFF** — 기존 배포 전부는 0028 D5 그대로(surgical
   EditDigest only). ON 인 연결의 origin 에 한해 무인 진입점이 `WriteDigest` 를 조건부로 쥔다. 능력을 *더할*
   뿐, 기존 OFF 경로(I9 propose-and-approve)는 불변.

2. **안전 논거 재구성 = 낙관 발행 + 보장 사후 감사(A).** 0028 D5 의 "human-not-in-loop → 능력 배제" 를 ON
   경로에선 **"기계가 쓰고 바로 live, 사후 faithfulness 감사가 잡아 escalate/fix-forward"** 로 대체한다. 무인
   저작·재작성분은 `needs_audit` 로 태깅(framework auto-tag — tool arg 아님)되고, 감사 pass 가 origin 대조로
   재검증해 불충실하면 review 큐로 escalate, 통과하면 태그 해제. 변경 무관 전수 재감사는 연결 재점검 mode
   (`sweep`/`both`)로 점등.

3. **`DeleteDigest` 는 양쪽 다 배제 — 비대칭 안전(A 정밀화).** 낙관 발행이 성립하는 유일한 근거가 "사후
   감사가 덮어 고친다" 인데, 감사 집합은 `findAll()` 순회라 **삭제된 digest 는 집합에서 빠져 backstop 이
   구조적으로 못 잡는다**(오저작은 다음 감사가 덮지만 오삭제는 고칠 원본이 없다). 그래서 무인이 삭제를
   원하면 실행 대신 `Escalate`(propose-only, admin 이 `DeleteDigest`).

4. **conservative N:M.** digest 는 origin 과 N:M 이라, 한 digest 에 무인 `WriteDigest` 를 허용하려면 **구성
   origin 이 전부 ON** 이어야 한다 — ON origin 하나가 OFF(수동 큐레이션) 연결의 digest 를 통째 덮지 않도록.

5. **원천 소멸 retire(결정 C).** 무인 liveness probe 가 origin 의 외부 정본이 사라진 것(명시적 not-found —
   S3/Drive 404·FS 파일 부재)을 **연속 N회 grace** 로 관측하면(일시장애 오-retire 방지) origin 을 은퇴
   마킹한다. 걸린 digest 는 **삭제하지 않고** `Escalate`(propose-only) — §5 코드 floor 와 정합. retire 는
   origin *콘텐츠* 를 수정하지 않는다(§5 "origin read-only" 불변) — 시스템 측 lifecycle 플래그일 뿐.

6. **무인 등록 폴러(벽②)·bootstrap(벽③).** ON 연결을 주기 배치가 walk 해 새 파일을 origin 으로 자동 등록
   (discover→registerAndInspect, `STATUS_NEW` 만 = 멱등)하고, digest 없는 신규 origin 을 무인 저작
   (bootstrap)한다. `RegisterOrigin` 은 무인 allow-list 에 **넣지 않는다** — 등록은 폴러 out-of-band 이고
   agent 는 저작만(A-iv). tick 당 저작 상한(cost cap)으로 대량 유입의 LLM 비용을 막는다. 트리거는 I8 의 주기
   배치만 — origin 변경에 거는 즉시 event-push 는 아니다(I8 누락 논거 유지).

**버린 접근:** (a) 무인 `WriteDigest` 를 *prompt* 로만 지시("통째 재작성 신중히") — 0028 D5 논거대로 LLM 이
어길 수 있어 각하. (b) 발행 *전* 승인 큐(draft+approve)를 기본값으로 — 대량 유입에 admin 부하 폭발, 소스
신뢰 연결의 처리량 이득을 죽임(A-ii). (c) `DeleteDigest` 도 토글 조건부 — 감사 backstop 이 삭제를 구조적으로
못 잡아 각하(위 3). (d) retire 를 즉시 실행(무인 digest 삭제) — §5 floor 위배, propose-only 로.

## 3. 근거 / Why

0028 D5 의 부등호("무인엔 능력을 빼는 게 prompt 제약보다 안전")는 **여전히 옳다 — 단 그 전제(human-not-in-
loop 라 사고가 조용히 오염)가 성립하는 범위 안에서**. 이 결정은 그 전제를 두 층으로 회수한다: **(1)
admin opt-in 토글** — 무인 저작을 켜는 건 배포 운영자의 명시적 선택이라 "loop 안에 사람이 없다" 가 아니라
"운영자가 이 연결을 무인 저작에 맡긴다고 선언했다" 로 바뀐다. **(2) 보장 사후 감사** — 발행 전 게이트를
발행 후 backstop 으로 옮겨, 처리량(대량 무인 저작)과 안전(불충실 회수)을 동시에 얻는다. 소스가 신뢰되는
대량 파이프라인에선 propose-and-approve 의 건건 승인이 병목이고, 낙관+감사가 그 병목을 푼다.

**왜 토글인가(능력 상수 아님):** 대부분 배포는 사람 큐레이션 EK 라 무인 저작이 필요 없다 — default OFF 로
0028 D5 를 그대로 보존하고, q-play 같은 무인 대량 수집만 opt-in 한다. 불변식을 배포별로 켜고 끄는 게 아니라
**"이 연결을 무인 저작에 맡길지"라는 운영 정책**을 능력 부여의 게이트로 쓴다.

**왜 `DeleteDigest` 만 다르게:** 안전 backstop(사후 감사)의 커버리지가 비대칭이다 — 감사는 *존재하는*
digest 를 재검증하므로 오저작(`WriteDigest`)은 다음 감사가 덮는다. 오삭제는 감사 집합에서 사라져 backstop
밖이다. 능력을 줄 근거(감사가 회수)가 삭제엔 성립하지 않으므로 floor 로 남긴다.

**왜 retire 가 필요:** 무인 대량 수집은 삭제/rename 이 일상이라 retire 없이는 유령 digest 가 단조 증가한다.
grace + propose-only 로 저비용·저위험 — 안 켜지면(안정 코퍼스) 조용하고, 켜져도 삭제 아닌 제안이며, 일시
장애(403/5xx/timeout)는 not-found 와 구분해 오-retire 를 막는다.

## 4. 함의 / Consequences

- **`knowledge.md`** — §5(무인 도구셋: 조건부 `WriteDigest` + 보장 감사 + `DeleteDigest` 배제 유지 +
  retire lifecycle 비대칭), I9(ON=낙관 발행+감사 / OFF=현행 propose-and-approve), §4.6(무인 저작 트리거:
  폴러·bootstrap·낙관 재작성 + 사후 감사 contract + retire 대조 contract) 개정. I8 주기 배치 트리거는 불변.
- **벽②(폴러)·벽③(무인 저작)·결정 A/C** — 이 ADR 이 결정화한다. 벽①(문서 seam)은 ADR 0044.
- **코드** — `quvi_ek_auto_ingest`(v2.2.3), origin `retired_at`·`gone_streak`·digest `needs_audit`·
  `audited_at`(v2.2.4), `OriginGoneException`, Assayer 스케줄러 Track C(폴러)·R(retire)·A2(감사). default
  OFF 라 기존 배포 무영향.

## 5. 의도된 비대칭 / 예외

- **OFF = 0028 D5 그대로, ON = 조건부 write + 감사.** 같은 무인 agent 가 연결 토글에 따라 도구셋(±`WriteDigest`)
  과 프롬프트(propose-and-approve ↔ optimistic)가 갈린다 — 코드만 보면 inconsistent 하나 auto-ingest 토글로
  선택되는 의도된 capability 변형이다(0028 D2=a 의 config-driven 재사용 그대로 — 새 agent·새 tool schema 없음).
- **`WriteDigest` 는 토글 조건부, `DeleteDigest` 는 무조건 배제.** 감사 backstop 커버리지의 비대칭(§3).
- **retire 는 origin 을 "수정" 하지 않는다.** §5 "시스템은 origin 을 절대 수정하지 않는다(read-only)" 는
  외부 정본 *콘텐츠* 를 안 건드린다는 뜻 — retire 는 시스템 측 lifecycle 플래그(`retired_at`)만 쓴다.

## Appendix

### Changelog
- **2026-07-09** — 신규 작성. 연결 origin 무인 digest 라이프사이클의 결정 A·C 결정화. ADR [[0028-ek-drift-maintenance-agent-merge-assayer-digester]] §2-D5·§5(무인 `WriteDigest`·
  `DeleteDigest` 전면 배제)를 supersede — `WriteDigest` 는 조건부 부여 + 사후 감사로 재정의(`DeleteDigest`
  배제는 유지).
- **2026-08-04** — 채택. 여기 정한 것이 전부 spec `knowledge_assay.md`(I9·§4.1·§5) 본문으로 정착했고 무인
  경로가 실제로 돌고 있다. 토글 축은 ADR [[0072-ek-unattended-trigger-and-authority-axes]] 가 개정했고
  (trigger × authority) 그 개정본이 이미 채택이라, 원본이 제안으로 남아 있을 자리가 없다.
