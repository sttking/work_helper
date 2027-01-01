# 0079. yaja 판정은 구조 전용 — 메타데이터 수집·분포 모델 은퇴 — Decision Record

> Date: 2026-08-06
> 영향 도메인: yaja_and_predict_timeout.md, yaja_distribution_model.md(폐기), custom_api.md(I7 야간 수집 서술)
> 관계: ADR `0078-yaja-similarity-wlgraph-promotion-and-plan-axis-removal` 이 실행계획 축을 걷어낸 **같은 논리를 나머지 보조 신호에 적용**한다. 0078 이 "카디널리티 공백은 분포 신호가 메운다"고 적은 문장을 **뒤집는다** — 그 신호를 읽는 모델이 없다는 사실을 코드로 확인한 결과다.

## 1. 맥락 / Context

0078 로 plan 축을 걷어낸 뒤 남은 보조 신호는 둘이었다 — `table_stats`(야간 메타데이터의 행수·인덱스 수)와 `distribution`(행 샘플로 학습한 selectivity/joint/lift). spec 은 이 축(볼륨·카디널리티)을 *근방 정의의 필수 구성요소*(§1 가설 3·Q-011)로 요구하고 있었고, 0078 은 그 요구를 "재료는 있으나 아직 안 실린 미결"로 승계했다.

**그런데 그 재료를 읽는 소비자가 없다.** 확인된 사실:

- 라이브 게이트는 판정 호출에 신호를 싣지 않는다(0078 이후 물리 SQL 하나).
- 유일하게 신호를 읽던 백엔드는 `patchcore`(plan)였고 0078 이 제거했다. `table_stats` 의 실제 소비자도 그 백엔드의 plan feature 였다. `distribution` 은 **어느 백엔드도 읽은 적이 없다** — 생산자(벤치)만 있고 소비자가 붙은 적이 없다.
- 승격된 `wlgraph` 는 `signals` 자루를 열어보지 않는다.

따라서 "벤치로 값어치를 재본 뒤 결정한다"는 계획이 성립하지 않았다. 벤치에서 신호를 켜고 끄면 **점수가 bit-identical 하게 같다** — 재는 주체가 없기 때문이다. 화면은 "신호를 고르는 자리"처럼 보이지만 아무 모델도 그것을 읽지 않는 상태였다.

남은 것은 순수 비용이다: 매일 밤 고객 DB 에 붙어 테이블·컬럼 통계와 행 표본을 뜨고(컬럼별 `SELECT DISTINCT` 도메인 값 probe 포함), 그 결과를 관계형 2 테이블 + text_store 에 쌓고, 그것을 그리는 화면 하나를 유지하는 일.

## 2. 결정 / Decision

- **판정은 구조 전용으로 간다.** 유사도 판정의 입력은 물리 SQL 하나이며, 보조 신호 자루(`signals`)를 **wire 계약에서 제거**한다.
- **야간 메타데이터 수집을 은퇴시킨다.** dialect 별 수집기 4종·CUSTOM gateway 수집·도메인 값 probe·`quvi_yaja_metadata` 테이블·Metadata 탭 전부. 야간 cycle 의 `metadata` 단계가 사라진다.
- **분포 모델을 은퇴시킨다.** 행-샘플 probe·histogram 학습·`quvi_yaja_distribution_model`·분포 조회/평가 API·차트 UI 전부. `retrain` 단계는 하는 일 그대로 **`resync_pool`** 로 개명한다(분포 학습이 빠지고 safe pool 재동기만 남는다).
- **야간 cycle 은 5단계**가 된다: `revalidate → promote_candidate → tune_blocked → resync_pool → purge`.
- **spec 의 요구를 낮춘다.** "근방 정의에 볼륨·카디널리티가 들어가야 한다"는 **가설로 되돌리고**, 현재 판정이 구조만 본다는 사실과 그 눈멂(같은 구조·다른 리터럴)을 명시한다. 재도입은 **그 축을 읽는 모델과 함께** 온다.

**버린 접근**:

- **벤치로 한 번 재보고 결정** — 재는 주체(신호를 읽는 백엔드)가 없어 성립하지 않는다. 재려면 그 모델을 먼저 만들어야 하고, 모델이 생기면 수집 형태도 그 모델이 정한다.
- **수집은 두고 화면만 줄이기** — 비용의 본체가 화면이 아니라 **야간에 고객 DB 에 붙는 일**이다. 화면만 줄이면 비용은 그대로인데 그 비용이 보이지도 않게 된다.
- **"미사용이지만 예약"으로 존치** — ADR 0057 이 모델 artifact tenant 에서 이미 거부한 패턴이다. 소비자 없는 수집은 검증되지 않은 채 썩고, 운영자에게는 "재고 있다"는 착시를 준다.

## 3. 근거 / Why

- **결정을 뒤집은 것은 측정이 아니라 사실 확인이다.** 0078 은 "분포가 카디널리티 공백을 메운다"를 전제로 썼는데, 그 문장이 가리키는 통합 지점이 코드에 없었다. 하루 만에 뒤집는 대가보다, 없는 통합을 있는 것처럼 적어 둔 spec 을 그대로 두는 대가가 크다.
- **되살리기 비용의 비대칭이 예상과 반대였다.** "지우면 재도입이 비싸다"가 존치 논거였는데, 재도입에 필요한 것은 이 스키마가 아니라 *그 축을 읽는 모델*이다. 그 모델이 오면 필요한 통계의 형태(무엇을·어떤 해상도로)도 그 모델이 정하므로, 지금 형태를 얼려 두는 것이 미래 비용을 줄이지 않는다.
- **판정 입력이 배포마다 달라지지 않게 된다.** 신호가 있는 배포와 없는 배포가 갈리면 같은 SQL 이 배포마다 다르게 판정되고, 배포 전 검증(Q-027)이 검증한 것과 실제 도는 것이 어긋난다. 입력이 물리 SQL 하나면 그 축이 원천적으로 닫힌다.
- **고객 DB 접촉면이 줄어든다.** 야간에 고객 DB 로 나가는 것은 이제 **safe pool 재검증·candidate 실측** 뿐이다 — 전부 "이 SQL 이 지금도 빠른가"를 재는, 이 도메인의 1차 가치에 직결된 실행이다. 통계·표본 수집처럼 판정에 안 쓰이는 접촉이 사라진다.
- **눈멂을 숨기지 않는다.** 구조만 보는 판정은 `WHERE id=7` 과 `WHERE id=42` 를 구분하지 못한다. 이것은 Q-002 가 가장 비싸다고 한 통과 오류의 대표 형태이므로, spec 에 *지금 이렇게 눈이 멀어 있다*를 적어 두는 것이 조건을 지우는 것보다 안전하다 — 다음 사람이 그 문장을 읽고 축을 다시 세울 수 있다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — 정본. (1) §1 가설 3(볼륨·카디널리티) 을 **미충족 가설**로 되돌리고 현재 눈멂을 명시. (2) **Q-011 폐기** — 분포 통합 계약은 지시 대상이 없다. (3) Vocabulary 의 *분포 모델* 항목 삭제, 야간 cycle 정의에서 metadata·재학습 단계 제거(5단계). (4) Q-008 의 분포 read-only 규약 cross-ref 삭제. (5) Q-012(artifact 보존)는 **적용 대상이 사라져 폐기**. (6) §5·§6 의 CUSTOM 분포 결측·fail-open↔fail-safe 항목 정리. (7) closed-list 에 이 ADR 추가.
- **`yaja_distribution_model.md`** — **폐기**. 이 도메인이 통째로 사라졌으므로 파일을 삭제한다(내용의 역사적 근거는 이 ADR 과 git 이력).
- **`custom_api.md`** — I7 의 "야간 메타데이터 수집은 transport 무관 지원" 서술이 지시 대상을 잃는다. §4.A.3 `/schema` introspection 은 **semantic layer 쪽 소비자가 따로 있는지 확인이 필요**하며(이 ADR 은 yaja 쪽 소비자만 없앴다), 확인 전까지 계약은 손대지 않는다.
- **quvi 코드** — `service/yaja/collect/`·`service/yaja/distribution/` 삭제, `YajaMetadataController`·`YajaDistributionController` 삭제, `SimilaritySignals`·`BenchSignalProducer` 삭제, `YajaMetadata`·`YajaDistributionModel` 엔티티/리포지토리/DTO 삭제, `TextStoreEntityType` 에서 두 값 제거. **덤으로 죽은 것들**: `SqlPredicateEngineClient`(유일 소비자가 분포 feature 추출기였다)와 engine 의 `/sql/extract_predicates`, `DistributionSampleCollector` 의 도달 불가 샘플링 경로, 연결별 야간 창(`start_time`/`end_time` — 강제하던 유일한 지점이 metadata 단계였다).
- **engine** — `signals` 필드를 wire DTO·`PoolEntry`·`Query` 에서 제거. 항목에 남는 것은 `physical_sql` 과 `last_measured` 다.
- **web_quvi** — Metadata 탭 삭제(탭 3개: 풀·야간 Cycle·벤치), 벤치의 Signals 섹션·raw override 삭제, 야간 타임라인 5단계.
- **DB(v2.7.0)** — `quvi_yaja_metadata`·`quvi_yaja_distribution_model` 테이블·시퀀스 drop, 두 entity_type 의 text_store 행 delete, `quvi_yaja_connection_setting` 의 `start_time`·`end_time` drop.
- **Q-027 하니스** — 벤치는 남는다. 다만 재는 대상이 "신호 조합"이 아니라 **판정 모델 자체**로 좁혀진다. 화면도 3단계(고르기 → 실측·적재 → 테스트)가 된다.

## 5. 의도된 비대칭 / 예외

- **`last_measured` 는 wire 에 남는다.** 신호 자루를 걷어내면서도 이 named 필드는 유지한다 — "빠른 것과 닮았는가"를 판정하는 모델에게 각 안전 SQL 의 실제 속도는 pool 항목의 일부이지 부가 신호가 아니다. 현재 백엔드가 안 읽는다는 점은 같지만, 이것은 **pool 의 정의에 속한 값**이라 수집 비용이 0 이다(이미 실측하고 있다).
- ~~**벤치의 임의 URL 자유는 유지한다.**~~ → **번복 (2026-08-06, 같은 날)**: 0078 §5 와 함께 뒤집혔다. 근거는 그쪽에 적었다. 이 조항은 결정으로 논의된 적이 없는 초안이었고, "소비자 없는 것을 예약으로 존치하지 않는다"는 이 ADR 자신의 §2 와도 어긋났다.
- **spec 은 요구를 낮추되 눈멂은 남긴다.** "필수"를 지우면 다음 사람이 구조 전용을 완성된 설계로 읽는다. 가설로 되돌리고 현재 한계를 적는 편이 정직하다.
- **`tune_blocked` 단계는 남기고 그 기록 테이블만 걷는다.** 단계는 사이클의 자리이자 Phase 2 진입점이라 값이 있지만, `quvi_yaja_tuning_attempt` 는 **아직 정해지지 않은 설계를 미리 굳힌 것**이었다 — `outcome` 값 도메인(`SAFE_EQUIVALENT`|`SAFE_NOT_EQUIVALENT`|`STILL_SLOW`|`TRANSFORM_FAILED`)이 "SQL 을 재작성해 실행하고 등가를 이분법으로 판정한다"는 파이프라인 하나를 스키마에 박았다. 제안형 튜닝(인덱스·세션 파라미터·쿼리 분할·semantic layer)은 그 모양에 담기지 않고, 확률적·기호적 등가 판정은 저 4값에 들어가지 않으며, 방식 비교에 가장 필요한 provenance(모델·프롬프트 버전) 열이 없다. **"미래 대비"가 성립하려면 미래의 모양을 알아야 한다** — 모르는 채로 굳힌 형상은 자산이 아니라 다음 사람이 맞춰야 할 제약이다.

## Appendix

### Changelog
- **2026-08-06** — `quvi_yaja_tuning_attempt` 폐기(v2.7.0/003). 생산자가 한 번도 없던 테이블이고(유일한 후보인 `tune_blocked` 가 no-op), 그 형상이 튜닝 방식 하나를 전제하고 있어 "Phase 2 대비"로 성립하지 않았다 — 근거는 §5. 엔티티·리포지토리·등가 판정 seam(`tuning/`)·상세 모달 표까지 함께 걷고, 단계 자체는 진입점으로 남겼다.
- **2026-08-06** — 벤치 정리(같은 날). §5 의 "임의 URL 자유 유지" 조항을 번복해 Endpoint URL 입력·연결 테스트·`endpoint` wire 파라미터를 전 계층에서 제거했다(0078 §5 도 함께 번복). 같은 pass 에서 벤치의 신호 잔여 배선(`/bench/signals` 엔드포인트·`PHASE_SIGNALS`·안내 문구)과, 은퇴한 sql_pool 계보의 죽은 metrics record 2종도 걷었다.
- **2026-08-06** — 신규 작성 및 코드 반영. 0078 직후 "분포가 카디널리티를 메운다"는 전제를 코드로 검증하다 신호 소비자가 0 임을 확인하고, 메타데이터 수집·분포 모델·신호 자루를 통째로 은퇴시켰다.
