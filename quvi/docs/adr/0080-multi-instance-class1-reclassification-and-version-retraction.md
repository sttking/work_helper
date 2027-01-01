# 0080. 다중 인스턴스 Class 1 잔여 재분류 + Class 2 `@Version` 철회 — catch-retry 의 트랜잭션 전제 — Decision Record

> ADR [`0033`](0033-multi-instance-db-consistency-coordination.md) §2 Class 2 결정 **철회**, Class 1 인벤토리 **3행 재분류**
> Date: 2026-08-07
> 영향 도메인: nl2sql_runtime(Class 2 cross-ref), sl_version(import 경쟁), semantic_layer(column label 큐) — 신규 Liquibase changeset 없음

## 1. 맥락 / Context

ADR 0033 은 다중 인스턴스 DB 정합성을 여섯 부류로 나눠 A1(DB-native 조정)·A2(수렴적 캐시)를
결정하고 Class 1·3·4 를 Phase A 로 구현했다. 그 뒤 2026-08-04 재확인이 **Class 2 의 근거 붕괴**를
기록했으나(카운터 유실 사례가 실물 없음) *새 결정을 세우지는 않아서*, `@Version` 이 "철회되지도
유효하지도 않은" 상태로 남았다. 그사이 Class 1 인벤토리는 "열린 사이트 셋 + 반만
닫힌 것 하나"를 남겨 뒀다.

2026-08-07 그 넷을 사이트별로 다시 읽었다. **인벤토리 자체가 셋 틀렸다** — 둘은 애초에 닫을
대상이 아니었고, 하나는 처방(catch-retry)이 그 자리에서 작동하지 않는다. 이 ADR 은 그 재분류와
Class 2 철회를 결정으로 고정한다.

## 2. 결정 / Decision

**D1. `ColumnLabelService` 의 dedup 은 DB UNIQUE 로 닫지 않는다 — "의도된 열림".**
`quvi_column_label` 에 UNIQUE 를 두지 않는다. 유일성은 서비스 경로가 best-effort 로 보장하고,
경쟁에서 밀린 결과(동일 PENDING 제안 2행)는 승인 큐가 흡수한다.

**D2. `SqlNoveltyDriver` 의 `existsByWorkflowId` → insert 는 비-이슈다.**
`quvi_sql_novelty.workflow_id` 가 이미 PK 이므로 중복 행이 물리적으로 불가능하다. 남는 노출은
"양쪽이 LLM 평가를 돌리고 진 쪽이 저장에서 튕김" 뿐이고, 이 노드는 이미 non-fatal 로 감싸여
`markNodeError` 로 떨어진다 — 받아들인다. `SessionService` 행과 같은 부류로 내린다.

**D3. Class 2 의 `@Version` 은 철회한다.**
낙관적 락을 이 부류 *전체* 의 메커니즘으로 세운 ADR 0033 §2 결정을 취소한다. 대체 수단은
**조건부·원자적 `UPDATE … WHERE …`** 이며(선례: `EkGenerationRepository.bumpSeq`), **기존 사이트에
일괄 소급하지 않는다.** 소급 대상은 A4 분류에서 `both`(active/standby failover 겹침에서도 깨짐)로
판정되는 사이트로 한정한다. 그 전까지 Class 2 는 "새 상태 전이를 쓰는 사람이 따르는 관용구"로만
존재한다.

**D4. `GetOrCreate` 는 create 가 자기 트랜잭션을 가질 때만 쓴다.**
loser 흡수는 *예외를 잡는 것* 만으로 성립하지 않는다. 상위 트랜잭션 안에서 flush 가 UNIQUE 를
위반하면 JPA 가 그 트랜잭션을 rollback-only 로 마킹하므로, winner 재조회가 성공해도 **상위 커밋이
`UnexpectedRollbackException` 으로 깨진다** — 실패의 종류만 바뀌고 호출자는 여전히 죽는다.
따라서 이 헬퍼(및 같은 모양의 인라인 catch-retry)는 다음 중 하나일 때만 적용한다:

- create 가 트랜잭션 밖에서 자기 물리 tx 로 커밋되거나,
- create 를 `REQUIRES_NEW` 로 분리했거나,
- 재시도 지점이 **트랜잭션 경계 자체**(상위 메서드 통째 재실행)일 때.

`SlExportImportService` 의 branch find-or-create 3곳(prompt·tool·response_format)은 단일 대형
`@Transactional mergeImport` 안이라 **이 조건을 만족하지 않는다.** 그러므로 그 자리에 `GetOrCreate`
를 붙이지 않는다 — 이 사이트는 *열린 채로* 남기고, tx 경계 재시도를 도입할지는
별도 결정으로 미룬다(import 재실행 멱등성이 선행 판단이라 이 ADR 이 소유하지 않는다).

## 3. 근거 / Why

**D1 — 이 repo 는 이미 같은 결정을 내렸고, 처방은 invariant 를 못 잡는다.**
`ColumnLabelService.findOrCreateCandidate` 의 javadoc 이 명시한다: *"유일성은 이 경로가 보장하며 DB
unique 는 두지 않는다 (nullable domain 의 vendor 편차 회피 — quvi_column_label 동일)"*. 즉 UK 부재는
누락이 아니라 결정이었고 인벤토리가 그걸 "열림"으로 잘못 읽었다. 그 결정 자체도 옳다 — ANSI SQL
에서 NULL 은 UNIQUE 중복으로 걸리지 않아, `domain_name` 이 nullable 인 채로 UK 를 걸면 "도메인 없는
라벨" 경로는 무방비로 남는다(코드가 `…DomainNameIsNull…` 분기를 20곳에 복제한 이유). 벤더별
우회(부분 인덱스·함수 인덱스)는 ADR 0004 가 금지한다.

더해서 앞서 제안됐던 `UK(column_name, label, display_type, domain, status)` 는 **코드의 dedup 키가
아니다.** ACTIVE 가드도 PENDING 갱신도 `(column_name, domain_name, status)` 로 조회하고 `label` 은
오히려 *덮어쓰는 값* 이다. 그 UK 를 걸어도 label 이 다르면 통과하므로 "컬럼+도메인당 PENDING 1개"
를 강제하지 못한다. 잡지 못하는 invariant를 위해 벤더중립을 깨는 부등호는 서지 않는다.

마지막으로 실패 비용이 낮다. 이건 승인 큐다 — 지면 admin 화면에 같은 제안이 두 줄 뜨고, 사람이
어차피 검수한다. 데이터 손상도 보안 노출도 사용자 turn 파손도 아니다.

**D2 — PK 가 이미 조정 장치다.** ADR 0033 §3 이 A1 을 정당화한 논리("DB 제약 자체가 조정 장치다")가
그대로 적용된다. 인벤토리의 "UK 없음" 은 사실이지만 무의미하다 — PK 가 그 컬럼이다.

**D3 — 실익이 작다고 인정된 부류에 새 실패 모드를 들이는 건 부등호가 안 선다.** ADR 0033 이 스스로
적었다: *"cross-instance lost-update 노출 자체는 낮다(Class 2 의 실익이 작다)"*, 그리고 `@Version` 은
*"silent last-write-wins 를 `OptimisticLockException` 으로 바꾼다"*. 얻는 것이 작다고 판정된 자리에
hot path turn-break 위험을 들이는 교환이므로, 게이트를 붙여 미루는 게 아니라 수단을 바꾸는 게 맞다.
조건부 UPDATE 는 충돌 시 0행을 반환할 뿐 새 예외를 만들지 않는다 — 같은 문제를 새 실패 모드 없이
닫는다.

**D4 — Phase A 의 catch-retry 는 "예외를 잡으면 흡수된다"를 전제했는데 그 전제가 tx 안에서 깨진다.**
JPA 는 flush 실패 시 트랜잭션을 rollback-only 로 마킹한다. 그래서 catch-retry 의 유효 범위는
*예외를 잡는 코드* 가 아니라 *커밋 경계* 가 정한다. 이건 사이트마다 다르므로 헬퍼 자신은 알 수 없고,
호출 조건으로 명문화하는 수밖에 없다. (`GetOrCreate` javadoc 은 "create 가 flush 를 강제해야 한다"
까지만 적어 두어, 정작 더 중요한 *커밋 경계* 조건이 빠져 있었다.)

⚠️ **이 절의 메커니즘은 JPA 규약에서 도출했고 이 환경에서 실행 검증하지 못했다**(ADR 0033 이
Class 2 게이트를 미룬 것과 같은 제약 — 빌드/테스트 실행 불가). 검증 가능한 사이클에서
`SettingService.loadSetting`·`YajaSqlLifecycleService.findOrCreate` 를 포함해 실측할 것.

## 4. 함의 / Consequences

- **Class 1 인벤토리** — 3행이 재분류된다(ColumnLabel = 의도된 열림, SqlNovelty = 비-이슈,
  SlExportImport = 열림 유지·처방 교체). Class 1 의 *진짜* 잔여는 **EK origin 하나**로 줄어든다.
- **`nl2sql_runtime.md`** — ADR 0033 이 cross-ref 하라고 지시한 "Class 2 `@Version` 적용 보류"는
  *보류* 가 아니라 *철회* 다. 상태 전이의 다중 인스턴스 수단은 조건부 UPDATE.
- **`sl_version.md`** — 동시 SL import 경쟁에서 진 쪽이 실패하는 것은 **현재 계약**이다(수렴·재시도
  보장 없음). 인스턴스가 하나여도 성립한다.
- **Liquibase** — 이 결정으로 발행되는 changeset은 **없다**. 예고됐던 UK 셋 중 둘이
  불필요해졌고(D1·D2), 남은 하나(EK origin)는 이 ADR 범위 밖이다.
- **A2(Class 5)·Class 6·A4·A6 은 이 ADR 이 건드리지 않는다** — 여전히 다중 인스턴스 워크스트림 소관.

## 5. 의도된 비대칭 / 예외

- **Class 1 안에서 사이트마다 닫는 등급이 다르다.** Setting·AnalyticRef 는 UNIQUE 로 강하게 닫혔고,
  ColumnLabel 은 열어 두며, SqlNovelty 는 "중복 행은 불가하되 중복 *작업* 은 허용"으로 닫는다.
  코드만 보면 일관성 없어 보이나, 판정 기준은 하나다 — **경쟁에서 졌을 때 실제로 무엇을 잃는가.**
  잃는 게 큐의 중복 제안 한 줄이면 벤더중립을 깨면서까지 닫지 않는다.
- **`GetOrCreate` 는 남지만 신규 적용은 조건부다.** 헬퍼가 존재한다는 사실이 "여기 쓰면 된다"의
  근거가 아니다(D4). 기존 두 사용처도 커밋 경계 관점의 실측 대상으로 남는다.
- **ADR 0033 의 Class 2 는 "게이트 뒤 보류"에서 "철회"로 바뀌는데, 그 게이트를 통과해서가 아니라
  게이트가 지키던 대상의 가치가 없어져서다.** 미검증인 채로 결정이 뒤집히는 모양이라 이상해
  보이지만, 미룬 이유(위험)와 취소한 이유(실익 없음)는 서로 다른 축이다.

## Appendix

### Changelog
- **2026-08-07 (2)** — **D4 의 예시가 바뀌었다(규칙은 불변).** D4 가 "이 조건을 만족하지 않는 자리"로
  든 `SlExportImportService` 의 branch find-or-create 3곳은, 호출 경로를 따라가 보니 **애초에 경쟁이
  없다** — `mergeImport` 의 프로덕션 진입점이 `/import-branch` → `importAsNewBranch` 하나뿐이고 그게
  매 요청 새 branch 를 만들어, 동시 import 둘의 `versionId` 가 다르다. **"GetOrCreate 를 붙이지
  않는다"는 결론은 그대로**이나 이유가 "경계가 안 맞아서"에서 "닫을 것이 없어서"로 바뀐다.
  반대로 D4 의 조건 (c)를 만족하는 실제 사례가 생겼다 — `EkDigestService.upsertOriginTx`(작고 명시적인
  `tx().execute` 경계에서 1회 재시도). 그 자리에서 **재시도가 보상 정리의 `originPreExisted` 판정을
  뒤집는 함정**도 드러나, 재시도 헬퍼가 `lostRace` 를 반환하도록 했다.
- **2026-08-07** — 신규 작성. Class 1 잔여의 사이트별 재확인 결과를 결정으로 고정:
  ColumnLabel = 의도된 열림(D1), SqlNovelty = 비-이슈(D2), Class 2 `@Version` 철회(D3),
  `GetOrCreate` 의 커밋 경계 조건 명문화 + SlExportImport 적용 보류(D4). ADR 0033 §2 Class 2 를
  대체하고, 같은 ADR 의 Class 1·3·4·A1 은 그대로 유효하다.
