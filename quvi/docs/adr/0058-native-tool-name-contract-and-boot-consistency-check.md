# 0058. 내장 도구 이름 단일화 (name-contract) + 기동 정합성 검사 — Decision Record

> Date: 2026-06-30
> 영향 도메인: `quvibot.md`

## 0. 요약 / TL;DR

내장(native) 도구의 이름을 손복제된 문자열 리터럴에서 **단일 name-contract 집합(enum/Set)** 으로
수렴시킨다. 이 집합은 *이름 목록*일 뿐 *도구 정의(description·parameters)의 출처가 아니다*.
I6 의 세 자리 정합을 두 시점으로 나눠 강제한다: **코드 두 다리(등록 ≡ 핸들러) = 컴파일타임 잠금**,
**데이터 다리(정의) = 기동 fail-fast**. 단일 집합이 두 검사의 공유 이음매가 된다.

## 1. 맥락 / Context

QuviBot agent 는 이름 문자열로 식별되는 *도구(tool)* 를 호출하고, 시스템은 그 이름으로 핸들러를
찾는다. 지금은 같은 내장 도구 이름이 **여러 곳에 손으로 복제된 문자열 리터럴**로 흩어져 있어,
한 곳만 어긋나도 컴파일러가 못 잡고 도구가 조용히 끊긴다(silent gap). 전수조사로 확인한 어긋남
표면은 3종이다:

| 표면 | 어디 | 증상 | 규모 |
|---|---|---|---|
| **X. 등록 ↔ 핸들러** (코드↔코드) | factory 조건부 등록의 `allowedToolNames.contains("…")` vs 핸들러 `canHandle` 의 `"…".equalsIgnoreCase(…)` | 핸들러 미등록 → 도구가 LLM 에서 사라짐 | quvibot 17 + alchemist 8 = **25** |
| **Y. 특별취급 ↔ 핸들러** (코드↔코드) | `"ExecuteSql"` 이 핸들러 외 3곳(RespondentNode·ToolCallSummaryBuilder·SqlAgentIterationExecutor)에 별도 복제 | 특별취급만 조용히 빠지는 논리버그 | 3 |
| **Z. 정의 ↔ 핸들러** (데이터↔코드) | DB 의 도구 이름 ↔ 핸들러 이름 불일치 | 도구 사라짐 | 모든 도구 |

핵심 통찰은 **실무에서 진짜 터지는 건 Z** 라는 점이다. 운영자는 도구 이름을 못 바꾸므로
(`ToolManagementService.updateTool` 이 description·parameters·pipelineTypes 만 수정, `toolName`
미수정 — `ToolManagementService.java:109~126`) Z 의 발생 지점은 **개발/배포 시점**이다. 가장
현실적·위험한 경로는 **내장 도구 rename 후 stale-seed**: `SeedLoader` 가 insert-if-absent
(`SeedLoader.java:121` — `findByToolName(entry.name)` 존재 시 skip)라, 코드가 `getLog→getLogs` 로
바뀌고 seed manifest 도 갱신돼도 **이미 배포된 DB 는 옛 `getLog` 행을 유지** → 코드/데이터가
영구 drift 한다. 이 insert-if-absent 는 `CLAUDE.md` 가 "의도된 동작"으로 명문화한 성질이라
changeset 으로 갱신하지 않는다 — 그래서 drift 는 **데이터를 건드리지 않고 신호로만** 잡아야 한다.

세 다리(I6: (a)정의 (b)pipeline link/등록 (c)핸들러) 중 (a)(b)는 런타임 data 라 컴파일 상수가 될
수 없다. 정의를 컴파일 상수로 박으면 운영자의 런타임 도구 편집이 깨진다(이하 §3 "함정").

## 2. 결정 / Decision

**옵션 B 를 채택한다** — 코드 두 다리는 컴파일 잠금, 데이터 다리는 기동 fail-fast. 가벼운 복제
제거(옵션 A)의 효과를 흡수하고, ExecuteSql 특별취급(표면 Y) 정리를 동봉한다.

1. **닫힌 내장 도구 이름 집합 = 단일 name-contract enum/Set.** 내장 이름은 빌드 시점에 닫혀
   있으므로(동적 계산 이름 0개) 정적 집합으로 표현 가능. 이 집합은 *이름 계약*이지 도구 정의가
   아니다.
2. **핸들러 `canHandle` 와 factory 조건부 등록이 그 집합을 참조** → 표면 X(quvibot 17 +
   alchemist 8)가 컴파일타임에 잠긴다. 이름 오타는 컴파일 에러. 옵션 A 의 효과를 공짜로 흡수.
3. **기동 ApplicationRunner(SeedLoader 옆)가 대조** — 집합의 모든 native 이름에 대응하는 ACTIVE
   `quvi_tool` 행이 있는지, 그리고 seed 된 native 정의가 집합에 있는지. 어긋나면 **부팅 실패
   (loud)** → 표면 Z(rename 후 stale-seed)를 업그레이드 직후 부팅에서, 누가 쓰기 전에 노출.
4. **(덤) 표면 Y 정리** — `"ExecuteSql"` 특별취급 3파일이 같은 상수를 참조.

**버린 접근**:
- **옵션 A (가벼운 복제 제거)** — 코드↔코드(X)만 닫고 데이터 다리(Z)는 손도 못 댐. 실제로 터지는
  위험을 못 잡는다.
- **옵션 C (조건부 등록 구조 제거)** — 가장 침습적이고, 자체로 정의↔핸들러 대조 장치가 없어 결국
  B 의 기동 검사를 또 붙여야 한다. EditContextHandler 의 editContext+legacy 1:N alias 가 "핸들러
  1개 = 이름 1개" 전제를 깨 설계 부담이 크다.
- **현행 유지** — 강제 장치 0. 논외.

## 3. 근거 / Why

- **문제가 두 세계에 걸쳐 있다.** 핸들러·등록은 *코드*라 컴파일러가 매 빌드마다 공짜로 검사할 수
  있고(단, 둘이 같은 심볼을 공유할 때만), 정의는 *DB data* 라 컴파일러가 못 본다 — 검사 가능한
  가장 이른 시점이 "앱이 켜져 데이터를 읽는 순간"이다. **두 반쪽의 "가장 싸고 가장 이른 검사
  지점"이 서로 다르다.** 하나의 장치로 둘 다 잡으려 하면 반드시 하나가 망가진다(정의까지 상수화 =
  운영자 편집 파괴). 그래서 둘로 나눈다.
- **함정 — 컴파일 상수를 도구 *정의*의 단일 출처로 삼지 않는다.** 운영자가 런타임에 DB(YAML seed
  적재)로 도구 정의를 추가·수정한다. 상수/목록이 될 수 있는 건 *정의*가 아니라 핸들러↔등록 사이의
  *이름 계약*(닫힌 내장 집합)뿐이다. 둘을 섞으면 런타임 도구 편집이 깨진다. 본 결정은 이름표만
  고정하고 description·parameters·pipelineTypes 는 DB data 로 남긴다.
- **이름표 고정이 운영자가 할 수 있는 일을 하나도 막지 않는 이유**: ① 내장 이름은 빌드 시점에
  닫혀 있고(동적 이름 0), ② 운영자는 내장 도구 이름을 못 바꾼다(`updateTool` 이 `toolName`
  미수정). 따라서 §3 함정에서 **완전히 벗어난다** — 단, 기동 검사가 비교하는 대상은 *이름의 존재*
  뿐이고 정의 내용(description·parameters)은 절대 비교·강제하지 않는다는 경계를 구현이 지켜야 한다.

## 4. 함의 / Consequences

- **`quvibot.md`** — §I6 ("(a)정의 + (b)BOT pipeline link + (c)handler 세 자리 일치") 가 이 시행
  방식의 정착처다. I6 본문에 **시행(enforcement)** 항목 추가: (b)≡(c) 컴파일 잠금 + (a) 기동 대조.
  §4 "Tool registration mechanism (I6 의 운영 절차)" 의 factory 등록 step 이 name-contract 집합을
  참조하고, 기동 대조 step 이 추가된다. Glossary 매핑(§ Appendix)에 name-contract 집합 이음매를
  cross-reference 한다.

## 5. 의도된 비대칭 / 예외

- **stale-seed insert-if-absent 는 그대로 유지** (`CLAUDE.md` 가 "의도된 동작"으로 명문화 —
  배포된 DB 의 stale context 는 admin UI 로 수정, data changeset 금지). 본 결정은 그 동작을 바꾸지
  않고, 기동 대조가 drift 를 *부팅 신호*로만 노출한다(데이터 자동 수정 안 함).
- **HumanInTheLoop `"ReQuestion"`** 은 같은 파일 내 리터럴 ×2(canHandle + handle 가드)라 위험이
  가장 낮다 — name-contract 편입 대상이되 우선순위 낮음.
- **EditContextHandler 의 editContext + legacy alias (1:N)** 는 "핸들러 1개 = 이름 1개" 전제의
  예외다 — name-contract 집합은 한 핸들러가 가리키는 alias 묶음을 표현할 수 있어야 한다(구현 주의점).

## Appendix

### Changelog
- **2026-06-30** — 신규 작성. 내장 도구 이름 단일화 8턴 분석에서 옵션 B(A 흡수,
  Y 정리) 결정을 정착. 시행 방식은 `quvibot.md §I6` 에 invariant 로, 결정 근거는 본 ADR 에.
  코드 구현(enum 신설, canHandle·factory 의 집합 참조 전환, 기동 ApplicationRunner, ExecuteSql
  특별취급 통합)은 후속 plan.
- **2026-07-02** — 구현. `com.daquv.quvi.agent.common.tool.ToolName` enum(네이티브 37개 canonical
  + `EDIT_CONTEXT` 1:N alias) 신설, quvibot 17 + alchemist 8 factory 등록·핸들러 canHandle 이 enum
  참조로 전환(표면 X 컴파일 잠금), ExecuteSql 특별취급 3파일 + ReQuestion 통합(표면 Y),
  `NativeToolContractValidator`(ApplicationRunner, SeedLoader 뒤) 가 enum ↔ ACTIVE `quvi_tool` /
  seed manifest 대조(표면 Z). §2.3 "ACTIVE 행" 기준 유지 — DEACTIVE 네이티브 도구도 노출 조회에서
  빠지는 silent gap 이므로 부팅 실패가 정탐(soft-delete 는 `createTool` 동명 재생성으로 복구 가능).
