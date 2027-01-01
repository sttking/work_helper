# 0021. 이중화(scale-out)에서 구조화 EK 의 일관성 — 세대 freshness 단독(도메인-sticky 는 선택적 최적화) — Decision Record

> ⚠️ **Partially superseded by ADR [`0047`](0047-model-artifact-off-db-object-store-seaweedfs.md)** (2026-07-16~17) — 파싱 DuckDB 의 §2 "per-VM 재구체화 + 세대대조" 가 **기능 tier(blob store 채택 배포)** 에서 "**공유 store = 버전 레지스트리**(materialize-once·`dbConnectionId`-keyed) + pull-to-local, **per-VM freshness 폐기**" 로 대체됨(§6). §2 원본 메커니즘은 **레거시 floor(blob store 없는 배포)** 경로로 유효.
> ⚠️ **Partially superseded by ADR [`0064`](0064-ek-content-addressed-blob-and-derived-duckdb.md)** (2026-08-01) — 0047 이 대체했던 §2 **"per-VM 재구체화 + 세대 대조"** 가 **복원된다** — 단 재료가 RDB 가 아니라 **blob 의 불변 소스(parquet·md)** 이고, 세대 서명이 스칼라(`count:maxUpdatedAt`)가 아니라 **명시 `seq` + content-hash 목록**이라 대조가 "무엇이 바뀌었나" 까지 답한다(전량 재파싱 → **증분**). 즉 0047 이 이 메커니즘을 버린 이유(per-VM 재파싱이 비싸다)가 사라진 형태의 복원이다. "**store = 버전 레지스트리**" 는 폐기.
> Date: 2026-06-17
> 영향 도메인: knowledge, system(SERVER_SPEC_BASE)

## 1. 맥락 / Context

ADR [[0030-ek-state-sharing-and-recovery]] 는 **단일 프로세스** 가정 위에서 EK 복구 고리를 닫았다
(engine cache-miss=404 → quvi 가 `seed 재적재 ⊕ history replay` 로 lazy 자가치유). C2(multi-replica
동시성)는 그때 "범위 밖"으로 남겼다(0030 §5).

그런데 `system/SERVER_SPEC_BASE.md` 는 **이중화 구성을 정식으로 명시**한다 — App VM ×2 + DB(Primary+
Standby) + L/B, 그리고 대화상태(워크플로우 레지스트리)를 위한 **user-sticky session**. 이로써 C2 는
가설이 아니라 *약속된 배포 토폴로지의 문제*가 됐다.

핵심 비대칭: 한 App VM 안에 quvi+web_quvi+engine+Nginx 가 co-located 이고(SERVER_SPEC_BASE §1), EK
구조화 backing(DuckDB)은 메타 DB 처럼 공유 DB 서버가 아니라 **engine 에 박힌 embedded 파일(VM-local)**
이다. 따라서:
- **canonical**(seed `quvi_text_store` + 편집로그 `quvi_ek_mutate_history` + 메타) = 공유 DB 에 한 벌 → 일관.
- **materialized DuckDB** = VM 마다 별개 사본 → 같은 EK 를 두 VM 이 편집하면 **갈라진다(divergence)**.

복구 고리(0030)는 인계받는 VM 에 DuckDB 가 *아예 없을 때*(404)는 닫지만, **페일백 시 살아남은 구(舊)
DuckDB 사본이 있어 404 가 안 나는** 케이스는 못 닫는다(VM1 다운 중 VM2 가 편집 → 편집로그는 공유 DB 에
쌓임 → VM1 부활 시 named volume(#698)으로 살아남은 stale DuckDB 를 404 없이 그대로 서빙). divergence 는
lock 문제가 아니라 *어느 사본이 최신인가* 문제이며, in-process 락(`threading.Lock`/`ReentrantLock`)은 VM
경계를 못 넘어 무의미하다.

제약: air-gap·single-client(quvi→engine push only)·벤더중립·DB 직접접근 금지. DuckDB 를 공유 DB 서버로
바꾸는 건 air-gap·embedded·single-writer 설계와 충돌한다.

## 2. 결정 / Decision

**EK 쓰기의 이중화 coherence 를 세대 freshness 단독으로 닫는다. 도메인-sticky 는 정합성의 전제가 아니라
선택적 운영 최적화로 둔다.**

1. **세대 freshness (quvi 레벨, 코드 — 정합성의 단일 메커니즘).** "최신"의 기준점은 공유 DB 에 쌓인
   `generation = max(quvi_ek_mutate_history.id) per origin` 하나다. 각 quvi 인스턴스는 자기 engine DuckDB
   를 어느 세대까지 materialize 했는지(per-instance 메모) 들고, 서빙 전 canonical 세대와 대조한다. 뒤처졌
   으면(페일백 stale 사본, 또는 재기동으로 메모 소실 후 미확인) 그 자리에서 **강제 재구체화**(ADR 0030 의
   복구 고리 재사용 — 트리거가 `404` → `404 OR stale` 로 한 항 늘 뿐) 후 서빙한다.
   - **세대 메모는 전체 재구체화(seed ⊕ 전체 history replay) 직후에만 신뢰한다.** direct mutate 한 건은
     메모를 올리지 *않는다* — 한 건의 쓰기로는 "이 origin 의 더 낮은 id(다른 VM 이 한 편집)까지 모두
     보유"를 증명할 수 없기 때문(gap-safety). 그래서 한 origin 을 여러 VM 이 sticky 없이 편집해도, 편집
     후 다음 read 가 공유 DB 기준으로 재구체화해 수렴한다 → **freshness 단독으로 divergence 가 불가능**.
   - **gate**: `quvi.ek.freshness-check-enabled`(기본 **off**). 단일 VM 은 DuckDB 가 authoritative 라
     대조가 무의미하므로 끄고(현행 404-only 복구), 이중화에서만 켠다. 단일 VM 회귀 0.

2. **도메인-sticky single-writer (L/B 레벨 — 선택적 최적화).** 한 dbConnection 도메인의 EK 트래픽을 항상
   같은 App VM 으로 라우팅하면 그 도메인 DuckDB 의 writer 가 한 VM 으로 고정된다. 평시 단일-고객 on-prem
   배포는 자연히 단일 도메인·단일 writer 라 이 상태가 기본이다. sticky 가 *깨져도* 위 freshness 가 정합을
   지키므로, sticky 부재는 **틀림이 아니라 편집 후 첫 read 의 재구체화 비용**일 뿐이다. SERVER_SPEC_BASE 의
   user-sticky 와 결이 같고(domain-sticky ⊇ user-sticky) 대화상태 코히어런스도 함께 충족하지만, EK 정합성을
   위해 *요구*되지는 않는다. 코드 변경 0 — L/B 구성 권장 사항.

**구현 위치**: 전부 quvi-side(`ExternalKnowledgeRematerializeService.withRecovery` 단일 통로 + 전체 재구체화
직후에만 갱신되는 세대 메모 + `ExternalKnowledgeMutateHistoryRepository.findMaxIdByOriginId`). **engine 무변경,
DB 스키마 무변경**(세대는 기존 history id 에서 파생).

## 3. 근거 / Why

해법이 "공유 서버로 바꾸기"가 아니라 "읽는 쪽 검증"인 이유: DuckDB embedded VM-local 은 air-gap·
single-client·경량 설계의 귀결(knowledge I17 + SERVER_SPEC_BASE §1)이라 그대로 두고, divergence
를 **공유 DB 세대 대조(freshness)** 단독으로 무효화한다. 세대를 *공유 DB 의 max history id* 로 둔 게
척추다: 서버끼리 묻지 않고 모두 같은 공유 DB 한 곳을 기준점으로 보므로 server-to-server gossip 이 필요 없다.

**freshness 가 sticky 없이 단독으로 안전한 핵심은 "세대 메모를 전체 재구체화 직후에만 신뢰"한다는 규칙이다.**
종전 설계는 편집한 인스턴스가 자기 세대 메모를 *즉시 self-bump* 해 불필요 재빌드를 피했는데, 이는 **sticky
가정(한 origin=한 writer) 위에서만 안전**했다 — sticky 가 없으면 write-skew 가 난다: VM2 가 id=102 를 써서
메모=102=canonical 로 fresh 가 되지만, VM1 이 먼저 쓴 id=101 을 VM2 는 한 번도 적용한 적이 없어 그 편집을
영영 누락한다(메모는 high-water 한 숫자일 뿐 그 아래 *구멍*을 모른다). self-bump 를 제거하면 direct mutate
는 메모를 안 올리고, 메모는 전체 history 를 다시 읽는 재구체화 직후에만 올라가므로 "≤gen 모두 보유"가
항상 참이 된다. 그 대가는 편집 후 다음 read 가 한 번 재구체화하는 비용(EK 표는 작아 실무 허용)인데, sticky
가 있으면 그 한 writer 에 트래픽이 몰려 이 비용도 자연히 줄어든다 — 그래서 sticky 는 *정합성*이 아니라
*성능* 레버다.

freshness 를 quvi-memory 메모 + config gate 로 둔 이유: engine-side 영속 stamp 없이도 안전하다 — 메모가
소실(재기동)되면 "미확인"이라 보수적으로 한 번 재구체화하면 끝이다. 단일 VM 에 강제 재빌드 회귀를 주지
않으려 gate 를 기본 off 로 둔다(이중화는 시스템 전반에서 "운영 결정/Open question"으로 미뤄온 토글이므로 정합).

**EK 만 분산락을 다는 건 부정합**이라 명시 배제한다: Job 큐(`custom_api.md` Open question)·MCP registry
(인스턴스별 in-memory)·NL2SQL 세션 상태 등 다른 in-process 상태도 같은 단일-인스턴스 가정 위에
있다. EK 락만 분산화해도 이들이 그대로라 HA 가 닫히지 않으니, EK 혼자 비용 큰 분산락을 다는 건 의미가 없다.
도메인-sticky 는 EK 뿐 아니라 user-sticky 상태도 포함 고정하므로 결이 맞는다.

**버린 접근:**
- **writer self-bump 최적화(쓰면 자기 세대 메모를 즉시 갱신)**: 불필요 재빌드를 줄이지만 sticky 가정 위에서만
  안전하다 — sticky 없이는 위 write-skew 함정. freshness 토글(코드, 켜기 쉬움)과 sticky(L/B 설정, 따로 누락
  가능)가 어긋나면 *조용히* 데이터가 갈라지므로 제거했다. sticky 는 성능 레버로만 남기고 정합성은 freshness
  단독에 맡긴다.
- **분산락(Redis/DB advisory lock)으로 두 VM 의 DuckDB 쓰기 직렬화**: 위 부정합. 그리고 divergence 는 직렬화
  문제가 아니라 *사본이 둘*인 문제라 락으로 안 풀린다.
- **DuckDB 를 공유 DB 서버로 승격**: air-gap·embedded·single-writer 와 충돌. 별도 인프라 컴포넌트 증가.
- **engine-side 영속 세대 stamp(`__ek_meta`)**: 재기동 후 보수적 1회 재빌드마저 없애지만 engine 변경이
  필요하다. quvi-memory + sticky 로 충분하므로 **향후 hardening** 으로만 기록(지금 미구현).
- **켤 때 EK DuckDB 통째 비우기(ephemeral)**: stale 존재 자체를 없애지만 #698(named volume 영속)의 정반대라
  매 재기동 전량 재빌드 비용. 세대 freshness 가 "낡은 것만" 갱신해 더 싸다.
  - ⚠️ **2026-08-03 — 이 기각 사유는 유효하지 않다.** 근거였던 #698 볼륨이 제거됐고(ADR
    [0064](0064-ek-content-addressed-blob-and-derived-duckdb.md)), 파일은 이제 컨테이너 수명이다. 다만
    결론이 뒤집힌 것은 아니다 — 재기동 시 비용을 무는 것은 맞고, 그 비용이 **원본 재파싱이 아니라
    parquet pull** 로 내려갔으며 "낡은 것만" 갱신하는 증분 축은 그대로 살아 있다. 즉 이 대안은
    기각이 아니라 **부분 채택**됐다.

## 4. 함의 / Consequences

- **`knowledge.md`** — **I25 개정**(freshness 단독 정합 + sticky 는 선택적 최적화)이 본 ADR 의
  spec 면. I24(writable EK 도메인)와 함께 읽는다.
- **`system/SERVER_SPEC_BASE.md` §2** — sticky 단서에 "EK 정합성은 freshness 가 보장, sticky 는 EK 에 필수
  아님" 명시.
- **quvi** — `ExternalKnowledgeRematerializeService` 가 `withRecovery` 진입부에서 freshness 대조(gate on),
  stale/미확인이면 force 재빌드. 세대 메모(`materializedGen`)는 **전체 재구체화 직후에만** 갱신되고 direct
  mutate 는 메모를 올리지 않는다(write-skew 차단). config `quvi.ek.freshness-check-enabled`(기본 false).
- **ADR [[0030-ek-state-sharing-and-recovery]]** — §5 의 "C2 multi-replica 범위 밖" 예외가 본 ADR 로 닫힘.
- **운영** — 이중화 도입 시 EK 일관성의 **유일 전제는 `freshness-check-enabled=true`** 다. L/B 도메인-sticky
  는 EK 정합성에 필수 아님(편집 후 첫 read 재구체화 비용을 줄이는 성능 최적화 + 대화상태 코히어런스용).
  단일 VM 은 둘 다 불필요.

## 5. 의도된 비대칭 / 예외

- **단일 VM 은 freshness off**: DuckDB 가 그 VM 의 유일·authoritative 사본이라 세대가 항상 일치 — 대조는
  순수 비용이므로 끈다.
- **runtime(rt-) 세션 dataset 제외**: seed/history 가 없는 세션 스코프(I22)라 freshness·복구 대상이 아니다
  (0030 §5 와 동일).
- **direct mutate 는 세대 메모를 올리지 않는다**: 편집한 인스턴스조차 다음 read 에서 재구체화한다(편집은
  engine 에 직접 반영돼 즉시 보이지만, 메모는 전체 history 를 다시 읽은 재구체화에서만 신뢰). gap-safety 의
  대가이자 freshness 단독 안전성의 근거 — sticky 가 있으면 이 재구체화 빈도가 자연히 낮아진다.
- **engine in-process 단일 writer 가정**: sticky 가 켜진 배포에선 한 도메인 DuckDB 의 writer 가 한 VM·한
  프로세스로 고정돼 engine 의 `_dataset_lock`(in-process)으로 충분하다. sticky 가 없어 두 VM 이 같은 origin 을
  동시 편집해도, 각 VM 은 *자기 로컬 DuckDB* 에만 쓰고(파일 분리) 진실은 공유 history 의 id 순서라 — replay
  가 결정적으로 병합하므로 cross-VM 락 없이도 수렴한다(분산락 불요).

## 6. 개정 / Amendment — 공유 store = 버전 레지스트리 (2026-07-16~17, ADR 0047)

> 이 개정은 §2 의 "세대 freshness 단독 + per-VM 재구체화" 를 **기능 tier(blob store 채택 배포)** 에서
> 대체한다. §2 원본은 **레거시 floor(blob store 없는 배포)** 경로로 유효하게 남는다 — substrate tier 분기
> (text_store=레거시, blob store=기능 tier)는 ADR `0047-model-artifact-off-db-object-store-seaweedfs` §3.

ADR 0047 이 파싱된 EK DuckDB 를 VM-로컬 재생성에서 **공유 object store** 로 옮긴다. §2 는 각 VM 이 stale 을
감지하면 *자기가* seed⊕history 를 replay 해 재구체화했다(재빌드 N번). 개정 후엔 **한 서버/잡이 gen N 을 1회
materialize → 공유 store 에 immutable 아티팩트로 publish**, 나머지 VM 은 그 완성 파일을 **읽기전용 pull**
(재빌드 0, 다운로드 N번)한다.

**핵심 전환: store 가 곧 버전 레지스트리 — DB 에 버전 포인터를 새로 두지 않는다.** 종전 §2 는 materialized
DuckDB 가 *losable 한 VM-로컬 캐시* 라 "누가 최신인가" 를 공유 DB 세대(freshness)로 매번 검증해야 했다. 이제
materialized 파일이 **store 에 durable** 하므로 그 per-VM 세대추적·freshness 대조·config 게이트
(`freshness-check-enabled`)·gap-safety 세대 메모가 **통째로 dissolve** 한다 — 소비 VM 은 store 의 현재 버전을
pull 할 뿐이다. (초기엔 "atomic current-pointer in DB(Iceberg)" 로 적었으나, 아티팩트가 store 에 durable 해진
이상 DB 포인터·freshness 논거의 대부분이 무너져 **store 레지스트리 + DB 카탈로그** 로 정정 — 2026-07-17.)

- **버전 = store 레이아웃(백업 파일 = 버전 이력).** 공유 partition 키는 **`dbConnectionId`**(모델·EK 공통
  격리 단위 — origin/structured_table/digest/review 전부 `db_connection_id` scoped): `ek/{dbConnectionId}/duckdb/{table}/{gen}.duckdb`
  (+ `CURRENT` 마커 또는 최고 gen), seed(origin body)·모델도 동형(`models/{dbConnectionId}/…/{gen}`). blob
  자체가 버전이라 불변·경합 없음. "지금 current 가 뭐냐" 는 store 목록/마커로 답한다 — **DB 컬럼 아님**.
- **DB 에 남는 것 = 카탈로그(+구조화 EK 편집로그), 버전정보 아님.**
  - **카탈로그** — agent 가 질의하는 `ek_catalog`(digest name·category·alias·origin N:M·body)는 RDB
    canonical 이고 검색용 DuckDB projection(`ek_catalog_base`, body+FTS 포함, ADR 0041)으로 투영된다. 이
    projection 도 store 로 publish 되므로 **digest 는 이미 store 의 DuckDB 안에서 질의된다** — canonical 만
    RDB. 즉 *대용량(구조화 데이터 DuckDB·origin body 바이너리)은 store canonical, 작은 관계형 카탈로그·프로즈는
    RDB canonical* 분리.
  - **편집로그** — 구조화 EK 의 L1 편집은 `quvi_ek_mutate_history`(append-only)가 **canonical**(I17 —
    "DuckDB 가 canonical 이 되는 게 아니라 편집 로그가 canonical"). 이건 *새로 두는 버전 포인터가 아니라
    이미 존재하는 canonical 편집 기록* 이고, 그 max id 가 자연히 세대를 정의한다. 편집 후 materializer(편집
    서버 또는 잡)가 그 세대의 DuckDB 를 store 로 publish 한다 — "current published" 가 "latest edit" 를
    materialization 창만큼 지연할 수 있으나 결정적·bounded.
- **동시편집 원자성(EK 만).** 두 서버가 같은 EK 를 동시 편집 → 다음 버전 증가가 원자적이어야 한다. 편집로그
  append(DB 트랜잭션)가 순서를 공짜로 serialize 하거나 store CAS(put-if-absent `{gen+1}`)로 닫는다. 동시-같은
  테이블 편집은 드물고 domain-sticky 가 흔한 단일-writer 라 어느 쪽도 충분. **모델은 immutable(배치 학습,
  in-place 편집 없음)이라 이 문제 자체가 없다** — store dir 이 완전한 레지스트리(`group.status`/store CURRENT
  마커로 활성 선택).
- **실행은 pull-to-local, store 위 직접 쿼리 금지.** 각 engine 은 gen N 의 `.duckdb` 를 **로컬 디스크로 pull**
  한 뒤 `duckdb.connect(로컬경로, read_only=True)` 로 연다 — per-query 실행은 현행과 동일 속도. **DuckDB
  httpfs 로 S3 위 파일을 직접 열어 쿼리하는 것은 금지**(매 쿼리 네트워크 = 느림). stale-read 비용은 "seed
  재파싱(N번)" → "완성 파일 다운로드(빌드 1 + 다운로드 N)" 로 오히려 싸진다.
- **federation DuckDB 는 무관.** C1 조인용 in-JVM `FederationSubstrate` 는 매 쿼리 임시(temp
  테이블 Query Scope 종료 시 삭제, `federation.md` I6)라 이 개정 대상이 아니다 — 그대로.

> **이행**: live EK 실사용 데이터가 없어(아키텍트 확인 2026-07-17) backfill·stale 정리 불필요 — greenfield
> 코드 컷오버(ADR 0047 §4).

## Appendix

### Changelog
- **2026-08-03** — §7 기각 대안 "EK DuckDB ephemeral" 에 무효 표시. 기각 사유가 "#698 볼륨 영속의
  정반대" 였는데 그 볼륨이 없어졌다(ADR 0064). 결론은 유지하되 **부분 채택**으로 정정.
- **2026-06-17** — 신규 작성. 쓰기 가능·영속 EK 의 잔여 고민 중 C2 동시성/
  scale-out 가닥의 정착. ADR [[0030-ek-state-sharing-and-recovery]] §5 예외를 닫고, knowledge I25 와
  SERVER_SPEC_BASE §2 개정과 동반.
- **2026-06-17** — writer self-bump 제거(write-skew 함정 차단). 종전 "도메인-sticky + freshness 두 겹
  전제"를 "**freshness 단독 정합 + sticky 는 선택적 성능 최적화**"로 개정. 세대 메모는 전체 재구체화
  직후에만 신뢰하므로 sticky 없이도 divergence 불가. knowledge I25 · SERVER_SPEC_BASE §2 동반 개정.
- **2026-07-16** — §6 개정 신설(ADR 0047 동반). 기능 tier 에서 파싱 DuckDB 를 공유 object store 로 이전
  (materialize-once → 읽기전용 pull, store 위 직접 쿼리 금지). §2 세대 freshness 는 레거시 floor 경로로 유지.
- **2026-07-17** — §6 정정. 초안의 "atomic current-pointer in DB(Iceberg)" 를 **"store = 버전 레지스트리
  (`dbConnectionId`-keyed 백업 파일) + per-VM freshness 폐기"** 로 교체 — materialized 파일이 store 에
  durable 해진 이상 DB 포인터·freshness 논거가 무너짐. DB 에 남는 건 카탈로그(`ek_catalog` RDB canonical +
  store projection)·구조화 EK 편집로그(`mutate_history`, 기존 canonical)뿐, 새 버전정보 아님. 동시편집
  원자성만 편집로그 append 또는 store CAS. 모델은 immutable 이라 무관. greenfield 컷오버(live EK 없음).
