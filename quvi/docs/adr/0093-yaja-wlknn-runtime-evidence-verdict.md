# 0093. yaja 라이브 게이트를 wlknn(실측 이력 + 권고 판정)으로 — Decision Record

> Date: 2026-08-18
> 영향 도메인: yaja_and_predict_timeout

## 1. 맥락 / Context

ADR 0078 이 wlgraph 를 라이브 백엔드로 승격한 뒤 게이트 판정은 "안전 SQL 과 얼마나 닮았나"의 top-1
점수에 quvi 가 임계(`0.5`)를 거는 것이었다. 두 은행 시범 데이터(Woori 23건·KJB 30건 판정, 느린 원본을
이력에 둔 상태)로 재면 wlgraph 는 느린 질의를 거의 잡지 못한다 — woori 13건 중 3건, kjb 17건 중 0건. 원인은
모델이 아니라 **판정 축**이다: 느린 질의는 대개 안전 SQL 의 작은 변형(조인 하나·서브쿼리 하나)이라 안전
SQL 과도 충분히 닮았고, "닮았으니 통과"는 그 변형을 볼 수 없다.

연구 패키지(`firstmate/projects/wlknn`)는 같은 WL 커널로 **빠른 이력과 느린 이력 양쪽**의 최근접을 재고
어느 계급이 더 가까운가로 판정한다(텍스트 필터 veto/discount/tie/safe_shape, BINARY 프로필 = REVIEW 를 BLOCK
으로 접음). 같은 데이터에서 woori 13/0/5, kjb 16/1/2(잡음/놓침/오차단). engine 은 이것을 `/similarity-wlknn`
백엔드로 이식했고(`model_version = wlknn-binary-v1`, wlgraph 와 점수 bit-identical), 응답에 optional
`verdict`/`verdict3`/`evidence` 를 실어 준다. 남은 것은 quvi 가 그것을 소비하는 결정이었다.

## 2. 결정 / Decision

- **라이브 게이트의 기본 백엔드는 wlknn 이다.** `RemoteEngineSimilarity` 의 라우트는
  `quvi.yaja.similarity.path`(기본 `/similarity-wlknn`)가 정한다. `/similarity` 로 두면 wlgraph + threshold
  경로로 돌아간다 — 롤백은 이 한 줄이고, 그 경로의 코드는 지우지 않고 남긴다.
- **quvi 는 판정측에 이력을 실어 보낸다**: SAFE 전량 + timeout 실측이 있는 BLOCKED 행, 각 행에 최신
  `quvi_yaja_execution` 을 `last_measured {execution_time_ms, timed_out}` 로. 실측이 없는 행에는 키를 만들지
  않는다(빠름을 지어내지 않는다). timeout 실측이 없는 BLOCKED 는 싣지 않는다(느린 증거가 아니라 빠른 pool
  의 희석). wlknn 이 아닌 라우트에는 느린 행을 싣지 않는다 — wlgraph 는 pool 전체를 안전 SQL 로 읽으므로
  느린 행을 보내면 그것이 최근접 안전 대안이 되어 롤백이 롤백이 아니게 된다.
- **게이트는 권고 판정을 따른다**: `verdict` 가 있으면 `BLOCK` ↔ 차단, 점수 임계는 적용하지 않는다(기록은
  한다). rationale 은 `evidence` 에서 만든다(최근접 느림/빠름의 유사도와 sql id, 판정을 옮긴 규칙).
  `verdict` 가 없으면 오늘의 threshold 경로 그대로. 빈 이웃 + 판정 없음 = PASS_NO_BASELINE, engine 호출
  실패 = fail-closed BLOCK — 기존 가드 전부 유지.
- **최소 건수 가드는 접힌 REVIEW 에만 건다**(`verdict3 == REVIEW`, 익숙한 이웃이 없음 = 근거 없음).
  증거 있는 BLOCK(`verdict3 == BLOCK`, 느린 실측이 더 가깝다)은 pool 이 작아도 그대로 막는다.
- **상태 전이·판정 기록은 불변**: BLOCK → BLOCKED, PASS → PENDING, `recordVerdict(top_score, applied_threshold,
  model_version)` 그대로.

버린 대안:
- *판정을 점수에 인코딩*(예: 느린 쪽이 가까우면 점수를 0 으로 눌러 threshold 로 걸리게) — 점수의 의미가
  라우트마다 달라지고, "최근접 안전 대안"으로 보여 줄 이웃 점수까지 거짓이 된다.
- *threshold 유지 + wlknn 점수만 사용* — 판정 축을 바꾸지 않으면 위 결과가 나오지 않는다(wlknn 의 fast
  최근접 점수에 0.5 를 걸면 wlgraph 와 같은 판정이다).
- *engine 이 최종 판정* — Q-026 은 quvi 가 판정 결과를 소비한다고 했지 판정 소유권을 넘긴다고 하지 않았다.
  권고(advisory)로 두어 가드·기록·전이는 quvi 가 쥔다.

## 3. 근거 / Why

- 오류비용 비대칭(Q-002)에서 놓침(느린 질의 통과)이 오차단보다 비싸다. 두 은행에서 놓침이 10+17 → 0+1 로
  내려가는 대가가 오차단 2+2 → 5+2 다.
- 실측 이력은 이미 있다(`quvi_yaja_execution`, Q-014 라벨 파생). 새 테이블·새 수집 없이 wire 의 named 필드
  하나(`last_measured`)로 판정측에 닿는다 — 되돌리기 쉬운 형태다.
- 백엔드 교체 = 점수 스케일 교체(ADR 0056): `model_version` 이 `wlknn-binary-v1` 로 바뀌므로 threshold 재보정
  규칙은 그대로 적용된다. 다만 이 경로에서 threshold 는 적용되지 않고 기록만 되므로 재보정은 롤백 시의
  일이다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — Q-027 의 "라이브 백엔드는 wlgraph 하나다" 는 "기본은 wlknn, wlgraph 는
  `quvi.yaja.similarity.path` 뒤의 롤백 경로" 로. 판정 소유권 문장은 "게이트가 threshold 를 적용한다" 에서
  "게이트가 권고 판정을 소비하고(없으면 threshold) 최종 결정·기록·전이를 소유한다" 로.
- **알려진 한계**: engine 은 dialect `None` 으로 파싱한다(wlgraph 와 같음). 백틱 식별자 등 특정 방언 SQL 은
  파싱 실패 → `UnusableInput` → 5xx → fail-closed BLOCK. 연결별 dialect 는 wire 필드로 열어야 하는 후속.
- 벤치 UI 는 아직 `verdict`/`evidence` 컬럼을 보여 주지 않는다(별도 작업 — 2026-08-21 처리, 아래 Changelog).

## 5. 의도된 비대칭 / 예외

- 최소 건수 가드가 BLOCK 의 종류에 따라 걸리거나 안 걸린다(REVIEW 접힘에만). 코드만 보면 일관성 결여로
  보이지만, 가드의 존재 이유가 "낮은 점수 = 근거 없음" 이라 근거 있는 BLOCK 에는 적용될 이유가 없다.
- `applied_threshold` 는 wlknn 경로에서 판정에 쓰이지 않은 값이 기록된다 — 롤백 전후 판정 행을 같은
  컬럼으로 비교하기 위해서다.

## Appendix

### Changelog
- **2026-08-21** — 판정측에 실리는 "느린 증거"의 정의를 넓힘: timeout 실측이 붙은 BLOCKED **+ 운영자가
  직접 내린 BLOCKED**. 후자는 실측 없이 실리고 소요는 적재 시점에 캡으로 파생한다(관측으로 저장하지
  않는다 — 실행한 적 없는 실측 행을 만들지 않기 위해). 위 §2 의 "timeout 실측이 없는 BLOCKED 는 싣지
  않는다"는 그만큼 좁아졌다.
- **2026-08-21** — 벤치 하니스(Q-027)가 이 결정을 따라오게 함. 라우트를 `YajaSimilarityRoute` 한 곳에서
  읽어 라이브 게이트와 <b>공유</b>한다(벤치가 `/similarity` 로 고정돼 있어 라이브가 wlknn 인데 하니스는
  wlgraph 를 재고 있었다). 벤치 `probe` 가 `verdict`/`verdict3`/`evidence` 를 실어 오고, ③ 판정은 게이트와
  같은 순서(권고 판정 우선, 없으면 임계)로 낸다 — 권고 판정 경로에서는 임계 스윕 대신 "훑을 축이 없다"를
  적는다. 느린 행을 못 읽는 라우트에는 벤치도 timeout 행을 싣지 않고 그 건수를 화면에 낸다.
- **2026-08-18** — 신규 작성. engine `/similarity-wlknn`(같은 날 이식) 을 quvi 라이브 게이트 기본 백엔드로.
  검증: quvi 실 코드 경로(`YajaSqlLifecycleService.loadSafeEntries` → `RemoteEngineSimilarity` →
  `YajaGateService.evaluate`, H2 + engine HTTP)로 두 은행 시범 데이터 재현 — woori 13/0/5, kjb 16/1/2, 참조
  워크북과 행 단위 0건 차이; `/similarity` 롤백은 wlgraph 결과(3/10/2, 0/17/2) 그대로.
