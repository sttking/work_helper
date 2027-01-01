# 0030. 구조화 EK 의 quvi↔engine 상태공유·복구 모델 — Decision Record

> Date: 2026-06-16
> 영향 도메인: knowledge

## 1. 맥락 / Context

구조화 EK(External Knowledge — Excel/CSV 업로드)는 engine 컨테이너의 **DuckDB 파일**에 적재되어
질의된다. #698(named volume)이 재배포 증발(availability)을, #700(writable EK: promote-on-first-write
+ `quvi_ek_mutate_history` append-only 편집 로그 + 행 단위 mutate)이 사용자 편집을 열었다. 그 결과 EK
DuckDB 는 "재생성 가능한 cache"에서 "사용자 편집이 유일본인 1차 저장소"처럼 보이게 됐다.

문제: #700 은 복구 *재료*(canonical seed in `quvi_text_store` + 편집 로그)는 durable 하게 확보했지만
그 재료로 DuckDB 를 되살리는 **실행기가 없었다**. engine 볼륨이 소실/증발하거나 engine 만 재기동하면
DuckDB 는 사라지고, quvi 메타·admin 은 "EK 있음"으로 남아 *있는데 없는 척* drift 가 난다. 누가 무엇을
소유하고 어떻게 복구·동기화하는지의 계약이 코드 관행으로만 존재했다.

제약: engine 은 quvi 의 **단일 클라이언트**이며 quvi-net 내부 HTTP 로만 통신한다. `quvi depends_on
engine`. DB 직접 접근 금지(상태 점검도 engine API 경유). 벤더중립·air-gap.

## 2. 결정 / Decision

**소유·복구 계약을 다음으로 못박는다:**

1. **소유**: **quvi 가 canonical 을 소유**한다 — origin seed(`quvi_text_store`) + 편집 로그
   (`quvi_ek_mutate_history`) + 메타데이터. **engine 은 materialized DuckDB 만** 가지며, 그것은 언제든
   evict 가능한 **파생 cache** 다.
2. **promote 의 의미 재정의**: promote-on-first-write 는 "DuckDB 가 canonical 이 된다"가 **아니다** —
   **편집 로그가 canonical 의 일부가 된다**는 뜻이다. 현재 상태 = `재적재(seed) ⊕ replay(history)`.
   DuckDB 는 promoted 후에도 파생물이며 derivation 입력이 `(seed)` → `(seed ⊕ history)` 로 늘 뿐이다.
3. **sync 방향**: 항상 **quvi → engine push**(ingest/mutate). engine 은 quvi 를 역호출하지 않는다.
4. **복구 트리거**: engine cache-miss(DuckDB 부재 = HTTP 404)가 곧 복구 신호다. quvi 가 그 자리에서
   **lazy 재구체화**(seed 재적재 + 편집 로그 replay) 후 재시도한다. 기동 push·주기 health-check 는 두지
   않는다.
5. **replay 결정성**: 편집 로그의 행 key 는 `__ek_rowid` 이고, ingest 는 그 키를 **원본 파일 행
   순서(ordinal)** 로 결정적으로 부여한다(ORDER BY 없는 `row_number()` 금지). 같은 seed 재적재가 동일
   `__ek_rowid↔row` 매핑을 재현해야 replay 가 올바른 행에 떨어진다.

**버린 접근:**
- **engine 기동 훅(engine→quvi pull)**: `quvi depends_on engine` 의존 방향을 뒤집고 단일 클라이언트
  경계를 깬다.
- **quvi 기동 시 push**: *engine 만 재기동* 케이스를 놓친다(quvi 는 그대로라 트리거가 안 옴
  §3(1) ⚠). lazy 가 모든 evict 원인을 한 트리거로 잡는다.
- **persistent volume 만으로 충분**: 가용성이지 복구가 아니다 — 볼륨이 한 번 날아가면 끝.

## 3. 근거 / Why

복구 주체를 quvi 에 두는 부등호의 결정 요인은 **의존 방향**이다. engine 이 복구를 주관하려면 보유
origin 목록·seed·history 를 quvi 에서 받아와야 하는데, 이는 단일 클라이언트(quvi)→서버(engine) 관계를
역전시킨다. quvi 가 이미 canonical(seed+history)을 소유하므로 복구 오케스트레이션도 quvi 가 갖는 것이
자연스럽다.

lazy-on-cache-miss 가 기동 push·health-check 를 이긴 이유: cache-miss 는 engine-only 재기동·볼륨
소실·호스트 이전을 **모두** 같은 신호(404)로 표면화한다. 자가치유라 "메타 있는데 데이터 없음" drift 가
구조적으로 발생 불가능해진다("drift 를 불가능하게"). 비용은 첫 쿼리 1회 지연뿐이고,
per-origin 락으로 동시 404 의 중복 재적재를 막는다.

promote 재해석(편집 로그 = canonical 의 일부)이 핵심이다 — 이 한 줄이 spec I17 의 표면적 모순("DuckDB
는 재생성 cache" vs "편집이 유일본")을 해소한다. DuckDB 는 깨진 게 아니라 derivation 입력이 한 항 늘었을
뿐이며, 그래서 promoted origin 도 여전히 재생성 가능한 cache 로 남는다.

## 4. 함의 / Consequences

- **`knowledge.md`** — **I17 개정**: canonical=quvi(seed+history)/engine DuckDB=evict 가능
  파생물, 재구체화 주체(quvi)·시점(cache-miss lazy), replay 결정성(`__ek_rowid` ordinal) 정착. 본 ADR
  이 상태공유 계약의 정본.
- **engine** — `ingest_service.ingest` 가 `__ek_rowid` 를 pandas 적재 순서로 부여(결정성). DuckDB 부재
  시 404(`FileNotFoundError`)는 영구 소실이 아니라 복구 가능한 cache-miss.
- **quvi** — `ExternalKnowledgeRematerializeService`(seed 재적재 + history replay + per-origin 락 +
  `withRecovery` 재시도)가 read(`ExecuteSqlHandler`)·write(`ExternalKnowledgeMutateService`) 경로를 감싼다.
  `DuckDbEngineClient` 는 engine 404 를 `EngineDatasetMissingException` 으로 표면화.

## 5. 의도된 비대칭 / 예외

- **runtime(rt-) 세션 dataset 은 복구 대상 아님**: seed/history 가 없는 세션 스코프 backing(spec I22)
  이므로 cache-miss 시 재구체화하지 않고 원 404 를 전파한다. 영구(numeric origin id) origin 만 복구한다.
- **C2 multi-replica 동시성**: per-origin 락은 engine 의 in-process single-writer 가정과 동일하게 단일
  프로세스 기준이다. **이중화(scale-out) coherence 는 ADR [[0021-ek-scale-out-coherence]] 에서 닫혔다**
  (도메인-sticky single-writer + 공유 DB 세대 freshness) — 본 0020 의 복구 고리 위에 그 트리거를
  `404 → 404 OR stale` 로 한 항 확장한 것. (작성 당시 "범위 밖"이었으나 2026-06-17 0021 로 후속 정착.)

## Appendix

### Changelog
- **2026-06-16** — 신규 작성. (A) 복구 고리·(E1) spec 모순의 정착. spec I17 개정과
  동반.
