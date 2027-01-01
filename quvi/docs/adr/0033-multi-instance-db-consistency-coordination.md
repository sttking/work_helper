# 0033. 다중 인스턴스 DB 정합성 — DB-native 조정 + 수렴적 캐시 일관성 — Decision Record

> ⚠️ **§2 Class 2 메커니즘과 A2 TTL 표는 2026-08-04 코드 재확인으로 *근거가 무너져* 재도출이 필요하다 — 구현 지시로 읽지 말 것.** Class 6 도 착수 전제(라우팅/affinity 결정)가 미충족. A1·Class 1·3·4 는 유효
> ⚠️ **Partially superseded by ADR [`0080`](0080-multi-instance-class1-reclassification-and-version-retraction.md)** (2026-08-07) — §2 **Class 2 의 `@Version` 채택이 철회**되고 조건부 `UPDATE … WHERE …` 로 교체됐다(소급 일괄 적용 없음) — 아래 §2 Class 2 절과 §"Class 2 — `@Version` 채택의 위험과 게이트"는 역사적 기록으로만 읽을 것. 더불어 0080 이 §2 Class 1 의 **catch-retry 적용 조건(커밋 경계)** 을 명문화하고 Class 1 인벤토리 3행을 재분류했다. **A1·A2·Class 3·4·6 은 그대로 유효.**
> ⚠️ **Partially superseded by ADR [`0081`](0081-multi-instance-residual-axes-classification-and-epoch-cache.md)** (2026-08-07) — §2 **A2 의 4구간 TTL 표가 epoch 폴링으로 교체**됐고(단일 인스턴스 순비용 ⓐ·5-C 비용 오산 ⓑ 를 둘 다 해소), Class 5·6 의 **착수 시점이 active/active 도입과 묶였다**. 아래 TTL 표는 역사적 기록으로만 읽을 것. §4 가 지시한 rls·semantic_layer_retrieval·pipeline 의 TTL 기반 정착 문구도 함께 무효.
> Date: 2026-06-25
> 영향 도메인: yaja_and_predict_timeout.md(Q-008 — 종전 `yaja_distribution_model.md` 는 ADR 0079 가 2026-08-06 폐기·삭제), access_shaping.md, pipeline.md, semantic_layer_retrieval.md, auth_and_roles.md, nl2sql_runtime.md, Liquibase migration

## 1. 맥락 / Context

quvi(NL2SQL API 서버)는 *프로세스가 하나뿐*이라는 암묵 전제 위에 짜여 있었다 — 누구도 "단일
인스턴스만 띄운다"를 *결정한* 적이 없는데, 분산 조정 장치(Quartz cluster·ShedLock·공유 캐시·
`@Version`/pessimistic lock)가 전부 부재(전수 확인)한 채로 정합성이 그 전제에 기대고 있었다.
가용성을 위해 quvi 를 2대 이상 동시에 띄우면(이중화), DB 트랜잭션/제약 *바깥* 에서 "내가 유일"이라
가정한 코드가 **중복 실행·갱신 유실·stale 설정·취소 미전파**로 깨진다. 이 ADR 이 그 표면을
여섯 부류(Class 1–6)로 인벤토리하고, §"닫는 법"에서 **조정 메커니즘(A1)·캐시 전략(A2) 선택을 ADR
로 결정화**하라고 위임했다.

핵심 제약: **air-gap + 벤더중립.** 외부 분산 코디네이터(Redis/ZooKeeper/Hazelcast)는 runtime
도달이 불가하거나 *상시 의존* 추가 고비용이고, 어떤 DBMS(Oracle·PG·MySQL)와도 연동해야 하므로
벤더 종속 락 기법을 못 쓴다. 아키텍트 전언(2026-06-22): **active/active·active/standby 를 둘 다,
그리고 DB-HA(primary/standby·RAC)에서도** 올바로 동작해야 한다.

## 2. 결정 / Decision

**A1 = DB-native 만.** 외부 분산 코디네이터는 *기각* — air-gap·벤더중립상 상시 의존 불가. DB-native
픽스(UNIQUE·`@Version`·`SELECT … FOR UPDATE`·소유 컬럼)는 DB 토폴로지(primary/standby·RAC)와
무관하게 작동하는 이점도 있다. 부류별 채택 수단:

- **Class 1 (get-or-create / dedup TOCTOU)** → **UNIQUE 제약 + loser catch-retry.** `find().orElseGet(save())`
  의 race 를 DB UNIQUE 위반으로 원자적으로 거부하고, 패배 insert 는 winner 재조회로 흡수한다
  (`util/GetOrCreate` 헬퍼). *구현됨(Phase A) — `quvi_setting(user_id)` UNIQUE 신설, AnalyticRef 는
  기존 `uq_qar_version_kind_ref` 재사용.*
  - ↪ **2026-09-03 — 이 처방이 닿지 않는 사이트 하나를 다르게 닫았다(ADR 0164).** test 의 display_no
    순번 부여는 Class 1 이지만 0080 D4 의 catch-retry 전제를 못 맞춘다. 흡수 대신 Universe 행
    비관락으로 경합 자체를 없앴다 — 부류가 아니라 처방이 갈린 사례다.
- **Class 3 (yaja cycle 이중 시작)** → **sentinel 행 `SELECT … FOR UPDATE` claim.** 단일 sentinel
  행(`lock_id=1`)을 결정 구간 진입 시 pessimistic-write 로 잡아 scheduled tick 의 게이트(paused/
  running/started-today 판정)를 다중 인스턴스에서 직렬화한다. 인메모리 check-then-act 게이트가
  진짜 DB 게이트로 격상. *구현됨(Phase A) — `YajaSchedulerLock` + sentinel 시드.*
- **Class 4 (기동 stomp)** → **`owner_instance` 컬럼 + stale-timeout.** 기동 시 orphan 정리가 전역
  RUNNING 을 무차별 FAILED 하던 것을, "내 인스턴스(또는 legacy NULL) 소유 + stale 임계 초과" 행만
  사살하도록 좁힌다. *구현됨(Phase A) — `InstanceIdProvider` + `YajaPipelineRun.owner_instance`.*
- **Class 2 (공유 mutable 행 lost-update) → 메커니즘은 `@Version` 낙관적 락 (일부는 조건부
  `UPDATE … WHERE status=?`)으로 결정하되, 적용은 게이트 통과 후로 보류.** ↓ §아래 위험·게이트.
  - ⚠️ **2026-08-04 — 이 결정의 근거가 무너졌다.** `@Version` 을 이 부류
    *전체*의 메커니즘으로 세운 전제는 "상태 전이 + 카운터 유실"이었는데, 카운터 쪽 대표 사례가
    코드에 실물이 없는 것으로 확인됐다(`TestRun` 은 증분이 아니라 종료 시 절대값 1회 기록). 남은
    건 상태기계 전이뿐이고, 거기엔 조건부 `UPDATE … WHERE status=?` 와 원자적 UPDATE(이 repo 의
    선례: `EkGenerationRepository.bumpSeq`)가 **새 실패 모드 없이** 같은 문제를 닫는다. 부류별로
    수단을 나눌지 다시 봐야 한다 — **`@Version` 일괄 부착을 이 ADR 의 지시로 읽지 말 것.**
  - ⛔ **2026-08-07 — 철회됨(ADR 0080 D3).** 위 재도출이 끝났다. `@Version` 은 이 부류의 메커니즘
    에서 내려가고 조건부·원자적 `UPDATE … WHERE …`(선례 `EkGenerationRepository.bumpSeq`)가 그
    자리를 받는다. **기존 사이트 일괄 소급은 하지 않는다** — A4 분류에서 `both` 로 판정되는 사이트
    에만 적용한다. 아래 §"Class 2 — `@Version` 채택의 위험과 게이트" 절도 함께 무효다(그 게이트가
    지키려던 대상 자체가 없어졌다).
- **A2 (Class 5 캐시 일관성) = 수렴적 일관성(convergent consistency).** 즉시 pub/sub 전파는 *기각*
  (air-gap). in-process 캐시에 **보안 민감도별 차등 TTL safety-net** 을 깐다 — admin write 가
  다른 인스턴스에 *TTL 주기 내 수렴*. (캐시 대부분은 versionId-keyed 라 SL 버전 advance 시 자연
  만료되고, TTL 은 *활성 버전 in-place 편집*의 stale 창을 닫는다.)

  | 구간 | 대상 캐시 | TTL | 막는 stale 비용 |
  |---|---|---|---|
  | 5-A | RLS 규칙 (`ActiveMainManifestCache` + `SemanticRlsService` in-place 무효화) | **10s** | 잘못된 행 수준 보안 규칙 노출 (보안) |
  | 5-C | 노출-스코프 정합 (`ExpressionReferenceIndexLoader` — model 밖 expr 누출 차단, `NodeConfigResolver`) | **10s** | 선택 모델 밖 테이블/컬럼 프롬프트 노출 (보안 인접) |
  | 5-B | MCP 도구 레지스트리 (`McpToolRegistry`) | **5m** | 옛 외부 도구 목록 (기능 품질) |
  | 5-D | retriever 품질/설정 (`RetrievalConfigService`·`ExpressionRetrieverLoader`·`ExpressionTestCaseLabelLoader`·`CodeMappingService`) | **5m** | 옛 retrieval 품질 설정 (비보안) |

  ⚠️ **2026-08-04 — 이 표는 두 군데서 근거가 무너졌다.**
  ⓐ **무조건성**: TTL 은 Phase A 픽스와 달리 *단일 인스턴스에서 불활성이 아니다* — 이벤트 무효화가
  이미 즉시 정확한 배포에서도 잘 돌던 캐시를 주기적으로 버린다. "무조건 켠다"가 아니라 "다중
  인스턴스 배포에서만 켠다"(Phase A 가 만든 `InstanceIdProvider` 로 게이트)가 열린 대안이다.
  ⓑ **5-C 의 비용 산정**: 그 칸의 `ExpressionReferenceIndexLoader` 는 rebuild 가 DB 조회가 아니라
  **engine `analyze_sql` blocking 스윕**이다(클래스 javadoc 이 cold-build 비용을 명시하고,
  `load()` 가 `computeIfAbsent` 를 피하는 이유도 그것). 10s 면 활성 버전마다 10 초마다 전 expression
  재분석이 돈다 — 아래 §3 의 "저빈도 조회라 DB 부하가 작다"는 근거가 이 칸엔 닿지 않는다(비용이
  DB 가 아니라 engine 왕복). 같은 버킷의 5-A(DB 에서 JSON 한 덩이)와 자릿수가 다르므로 **5-C 는
  버킷에서 떼어 다시 값을 매겨야 한다.**

  ⛔ **2026-08-07 — 표 전체가 대체됨(ADR 0081 D4).** 재도출이 끝났다. TTL 은 기각되고 **단일 epoch
  행 bump + 경량 폴링**이 그 자리를 받는다 — 변경이 없으면 정수 SELECT 외에 아무 일도 일어나지
  않으므로 ⓐ(단일 인스턴스 순비용)와 ⓑ(5-C 의 engine 왕복)가 둘 다 사라지고, 위에서 언급된
  `InstanceIdProvider` 게이트도 불필요해진다. **착수 시점은 active/active 도입과 묶인다** — Class 5
  는 ADR 0081 D1 에서 `active/active-only` 로 확정됐다.

- **Class 6 (취소 미전파)** → **DB 취소 플래그 + 실행 루프 주기 폴링.** 인메모리
  `AgentCancellationRegistry` 는 취소를 누른 인스턴스 밖으로 전파되지 않으므로, 취소 의사를 DB
  플래그로 영속하고 실행 루프가 수 초 주기로 폴링해 *수렴적으로* 멈춘다.
  - ⚠️ **2026-08-04 — 결정은 유효하되 착수 전제가 미충족이다.** 이 전파가 *필요한지 자체* 를
    다른 워크스트림으로 밀려난 **세션/연결 affinity 결정**이 정한다 —
    워크플로우가 한 인스턴스에 고정되면 취소는 인스턴스를 건널 일이 없어 폴링이 통째로 불필요해진다.
    게다가 현재 인메모리 취소는 단일 인스턴스에서 **정확하고 즉시**라, 지금 폴링으로 바꾸면 오늘보다
    느려진다. **라우팅 결정 전에 구현하지 말 것.**

### Class 2 — `@Version` 채택의 위험과 게이트 (Phase B)

`@Version` 은 옳은 해법이되 *공짜가 아니다*: 동시 갱신 충돌 시 silent last-write-wins 를
**`OptimisticLockException`** 으로 바꾼다. 이 전환이 hot path 에서 위험하다 —

- `Workflow`/`Node`/`Session` 은 한 turn 동안 단일 인스턴스가 소유하므로 *cross-instance* lost-update
  노출 자체는 낮다(Class 2 의 실익이 작다). 그런데
- hot 한 chat/NL2SQL 경로는 같은 entity(노드 상태기계 등)를 **빠르게 연속 갱신**하므로, `@Version`
  을 붙이면 *같은 인스턴스 내* 빠른 갱신끼리도 타이밍이 엇갈리면 충돌해 **사용자 turn 자체가 깨질
  수 있다.** 즉 얻는 이득은 작고 새로 생기는 위험은 크다.

따라서 Class 2 의 `@Version` 부착은 **전이 사이트 전수 확인 + 충돌 시 retry/예외 처리 + behavior-level
refactor-safety 테스트로 잠근 뒤** 머지해야 한다 — **blind 머지 금지.** (이 절은 다음 구현자가
"Class 2 도 그냥 `@Version` 붙이면 되네" 하고 hot path 에 무차별 부착하는 함정을 막기 위한 것이다.)
ADR 은 결정·위험을 보유한다.

## 3. 근거 / Why

**왜 DB-native(A1).** air-gap·벤더중립이 외부 코디네이터 부등호를 뒤집는다 — Redis pub/sub 의
"즉시 전파" 우아함보다, *상시 인프라 의존 0 + DB 토폴로지 무관 작동* 이 이 납품 환경에서 더 무겁다.
Class 1·3·4 는 DB 가 UNIQUE 위반 거부·행 락·소유 컬럼 판별을 원자적으로 해주므로 외부 락이
**필요 없다** — DB 제약 자체가 조정 장치다. active/active·standby·RAC 세 환경 전부 동일하게 안전.

**왜 `@Version` 인데 게이트(Class 2).** lost-update 를 막는 정공법은 낙관적 락이지만, 그 본질이
"충돌을 예외로 드러냄"이라 *조용한 덮어쓰기*를 *시끄러운 실패*로 바꾼다. hot path 에서 이 시끄러움이
turn 을 깨므로, 부등호가 "지금 붙이자"가 아니라 "검증 후 붙이자"로 선다. 이 환경(빌드/테스트 실행
불가)에서 게이트를 통과시킬 수 없어 적용을 분리했다.

**왜 수렴적 일관성(A2)을 받아들이나.** 외부 pub/sub 를 못 쓰는 이상 "A 에서 바꾸면 B 가 *즉시*"는
포기하되, **정합성/보안 자체는 닫힌다** — stale 설정도 TTL 주기 내 수렴한다. 포기하는 건 *즉시성*
뿐이고, 그래서 남은 결정은 "닫느냐"가 아니라 **"지연을 얼마나 허용하느냐 = TTL 을 몇 초로 잡느냐"**
라는 튜닝이다. 보안 민감 캐시(RLS·노출-스코프)는 TTL 을 짧게(10s) 깔아 위험창을 최소화하고, 저빈도
조회라 짧은 TTL 의 DB 부하도 작다. 품질 캐시(MCP·retriever)는 stale 비용이 "옛 설정" 수준이라 5m
로 둔다.

⚠️ **바로 위 "DB 부하도 작다"가 이 결정의 오류 지점이다(2026-08-04).** 재적재 비용을 *DB 조회* 로만
셈했는데 노출-스코프 칸(5-C)의 비용은 engine 왕복이다 — 근거가 닿는 범위를 넘겨 적용됐다. 상세는
↑§2 A2 표 아래 주석.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — "cycle 동시성 1개" invariant(Q-008)가 인메모리 게이트 →
  **DB sentinel-row 락으로 강제 격상**. 다중 인스턴스에서도 invariant 가 메커니즘으로 보장됨을 절로
  정착하고, 결정 맥락은 이 ADR cross-ref. *(정착 완료. 원문은 `yaja_distribution_model.md` 를
  가리켰으나 그 spec 은 ADR 0079 가 2026-08-06 폐기·삭제했고, 이 invariant 는 원래부터 여기 있다.)*
- **`access_shaping.md`** — 다중 인스턴스 하에서 RLS 규칙 캐시는 **10s 이내 수렴**(in-place 편집 후 stale 창
  ≤10s)을 보장으로 정착.
- **`semantic_layer_retrieval.md` / `pipeline.md`** — 노출-스코프 캐시 10s, retriever/노드 설정 캐시
  5m 의 수렴 상한을 다중 인스턴스 보장 절로.
- **`auth_and_roles.md`** — 취소(Class 6)·세션 관련 다중 인스턴스 동작은 본 ADR cross-link
  (취소 = DB 플래그 폴링, *수렴적* 멈춤).
- **`nl2sql_runtime.md`** — Class 2 `@Version` 적용 보류 사실 + hot path turn-break 위험을 cross-ref
  (실제 부착은 후속 게이트 통과 시).
- **Liquibase** — Phase A 스키마 변경은 changeset `v2.1.6` 에 정착(`quvi_setting(user_id)` UNIQUE,
  `quvi_yaja_scheduler_lock` 테이블 + sentinel 시드, `quvi_yaja_pipeline_run.owner_instance` 컬럼).
  Class 2 `@Version` 컬럼·Class 6 취소 플래그 컬럼은 미발행(후속).

## 5. 의도된 비대칭 / 예외

- **scheduled tick 만 sentinel 락으로 직렬화하고 manual `runFull()` 은 직렬화하지 않는다.** per-day
  claim 을 공유 경로에 넣으면 manual 재실행이 같은 날 두 번 못 도는 회귀가 생기므로, scheduled 경로
  만 락으로 감쌌다. 코드만 보면 "한쪽만 락"이 inconsistent 해 보이나 의도된 차등이다.
- **Class 1·3·4 는 "강함"(invariant 보존)으로 닫히고 Class 5·6 은 "한 등급 낮춰"(수렴적) 닫힌다.**
  외부 코디네이터를 쓸 수 있었다면 5·6 도 즉시 전파로 깔끔했을 것 — air-gap 제약이 그 길을 막아
  *수렴*으로 받은 의도된 비대칭.
- **Class 2 만 결정-했으나-미적용 상태로 남는다.** 다른 부류는 결정=구현이 붙어 있는데 Class 2 는
  메커니즘만 박고 적용을 게이트 뒤로 미뤘다 — hot path turn-break 위험 + 이 환경의 테스트 불가가
  만든 의도된 분리.

## Appendix

### Changelog
- **2026-08-07 (2)** — **추가 부분 대체됨 by ADR 0081.** 2026-08-04 이 표시한 나머지 근거 붕괴
  (**A2 TTL 표**)가 닫혔다 — TTL 기각, epoch 폴링 채택, 착수는 active/active 도입과 묶임. 함께
  §4 의 spec 정착 지시가 갱신됐다: 죽은 좌표(`yaja_distribution_model.md` — ADR 0079 가 폐기·삭제)
  를 `yaja_and_predict_timeout.md` 로 정정했고, rls·semantic_layer_retrieval·pipeline 의 TTL 기반
  문구는 무효가 됐다. **이로써 이 ADR 에 남은 유효 결정은 A1 과 Class 1·3·4·6 이다.**
- **2026-08-07** — **부분 대체됨 by ADR 0080.** 2026-08-04 이 표시한 근거 붕괴 중 **Class 2 쪽이
  새 결정으로 닫혔다** — `@Version` 철회, 조건부 `UPDATE … WHERE …` 로 교체, 소급 없음. 함께
  §2 Class 1 의 catch-retry 가 **커밋 경계 조건**(create 가 자기 tx 를 가져야 loser 흡수가 성립)을
  얻었고, Class 1 인벤토리 3행이 재분류됐다(ColumnLabel = 의도된 열림, SqlNovelty =
  비-이슈, SlExportImport = 열림 유지·처방 교체). **A2 TTL 표의 근거 붕괴는 아직 안 닫혔다** —
  Class 5 는 여전히 재도출 대상이다.
- **2026-08-04** — **근거 붕괴 표시(결정 변경 아님 — 새 결정이 아직 없다).** 코드 재확인으로 두 하위
  결정의 *근거* 가 무너진 것을 기록한다: **Class 2** — `@Version` 을 부류 전체의
  메커니즘으로 세운 전제(카운터 유실)가 실물 없음으로 확인(`TestRun` 은 절대값 1회 기록) → 부류별
  수단 선택을 다시 봐야 한다. **A2 TTL 표** — ⓐ 무조건 적용이 단일 인스턴스에 순비용(Phase A 픽스와 달리
  불활성이 아님), ⓑ 5-C 의 비용 산정이 engine 왕복을 빠뜨림. **Class 6** 은 결정 유효하되
  착수 전제(affinity 결정)가 미충족. **A1·Class 1·3·4 는 영향 없음** — 오히려 Class 3·4 패턴은 EK
  assayer 로 확장돼 규약이 됐다(`EkSchedulerLock` + `owner_instance`, changeset `v2.2.1`).
  이 둘이 다시 결정되면 그때 이 ADR 을 *부분 대체* 하는 새 ADR 이 선다.
- **2026-06-25** — 신규 작성. A1(DB-native)·A2(수렴적 캐시 일관성) 결정화.
  Class 1·3·4 = Phase A 구현 결과 기록(changeset v2.1.6). Class 2 = `@Version` 메커니즘 + hot path
  turn-break 위험 + 적용 게이트(Phase B 보류). Class 5 = 보안 민감도별 4구간 TTL(RLS·노출-스코프 10s,
  MCP·retriever 5m). Class 6 = DB 취소 플래그 폴링.
