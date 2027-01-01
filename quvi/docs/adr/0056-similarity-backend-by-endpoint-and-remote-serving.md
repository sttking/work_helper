# 0056. similarity 백엔드 = 엔드포인트로 선택, in-JVM stopgap 제거 — Decision Record

> §2(4) GPU tier 유보는 ADR `0057` 이 닫음. 후보 둘의 공존은 ADR `0078` 이 종료 — `wlgraph` 단일 승격이며, 엔드포인트로 백엔드를 고르는 구조 자체는 불변.
> Date: 2026-07-26
> 영향 도메인: yaja_and_predict_timeout.md
> 관계: ADR `0057-yaja-similarity-nonparametric-no-gpu-blobstore-ek-only` 가 §2(4) 의 **"GPU tier 는 GPU급 모델(로드맵 neural GMN 등)이 실제로 올 때 재론"** 유보를 **닫는다**(GPU 모델 미채택 확정 — 재론 없음). 나머지(엔드포인트 선택·in-JVM stopgap 제거·remote 단일 impl)는 불변.

## 1. 맥락 / Context

ADR 0050 이 safe-SQL-pool 유사도 blocking 으로 전환하며 판정을 `SimilarityModel` seam 뒤로 뺐고,
연구 모델이 오기 전까지 그 자리는 **임시 in-JVM 토큰 baseline**(`SafePoolSimilarityRetriever`)이
채웠다. 판정이 *어디서* 서빙되나(engine in-process / 별도 GPU tier)는 spec Open question 으로 열려
있었다.

이후 연구소가 후보 모델 **둘**을 engine 안에 유사도 계약 형태로 구현해 넘겼다 — `wlkernel`
(SQL AST, sqlglot only)·`patchcore`(EXPLAIN plan, numpy only). 둘 다 training-free·CPU·소형이다.
engine 은 처음엔 프로세스-전역 env(`YAJA_SIMILARITY_BACKEND`)로 백엔드를 하나만 골라 서빙했고
런타임 스위치는 막았다.

필요가 두 가지 생겼다: (a) 후보 모델을 **바꿔가며 비교**하는 검증 벤치(Q-027), (b) quvi 라이브
게이트가 stopgap 대신 실제 원격 impl 을 호출하는 연결부.

## 2. 결정 / Decision

1. **engine 은 두 백엔드를 동시에, 엔드포인트(route tree)로 구분해 서빙한다.** env 선택 제거.
   `/similarity` = wlkernel(기본), `/similarity/patchcore` = patchcore. pool store 는
   `(backend.version, connection)` 로 네임스페이스 분리.
2. **quvi 는 engine 유사도 계약을 HTTP 로 호출한다** — `RemoteEngineSimilarity`(유일한
   `SimilarityModel` impl). **라이브 엔드포인트는 ``/similarity` 고정**이며 설정 키가
   아니다: 백엔드가 둘인 것은 비교 중이라서고, 승격은 engine 이 `/similarity` 에 무엇을 마운트하는지의
   문제라 quvi 는 안 바뀐다. 후보 비교는 **벤치 화면이 URL 을 직접 받는 테스트 경로**로만 한다
   (`YajaSimilarityBenchService` — 라이브 게이트와 무관).
3. **in-JVM stopgap(`SafePoolSimilarityRetriever`) 제거.** local fallback 모드 없음 — remote 가 단일 impl.
4. **서빙 토폴로지 결정(현재 모델 기준)**: engine in-process HTTP 경계, CPU(sqlglot/numpy), GPU tier
   없음. GPU tier 는 GPU급 모델(로드맵 neural GMN 등)이 실제로 올 때 재론.
5. **prose wire-contract 문서(`docs/others/yaja_similarity_serving_contract.md`) 폐기.** wire shape 은
   이제 DTO(engine `dto/similarity_dto.py`, quvi `…gate.similarity` records)가 정본이고, durable
   intent(Rules)는 spec 으로 흡수.

버린 접근:
- **env-per-process 백엔드 선택**: 한 번에 하나만 서빙 → 벤치가 재배포 없이 URL 로 모델을 못 바꾼다.
  또 "프로세스당 스케일 하나"를 engine 에 못박는데, 그 불변식은 사실 quvi 것이다(threshold 는
  `model_version` 에 묶인다).
- **토큰 baseline 을 fallback 으로 존치**: engine-down 은 이미 fail-closed(BLOCK)가 처리한다.
  더 나쁜 모델로 조용히 fallback 하면 *검증 안 된 다른 스케일*로 판정하게 돼 차단보다 나쁘다.
  baseline 은 처음부터 임시로 선언됐다(seam Javadoc: "구현 도착 시 이 파일 삭제").
- **prose 계약 문서 유지**: 코드와 이중 정본이라 손 동기화 부채. 양쪽 다 in-repo 이므로 DTO 가 계약.

## 3. 근거 / Why

- 후보 둘 다 CPU·소형 → engine in-process 가 자명한 저비용 서빙. Open question 의 GPU-tier 가지는
  현재 모델엔 안 걸린다.
- 백엔드-by-엔드포인트가 Q-027 벤치를 가능케 한다: `{URL}`(+signals)만 바꿔 같은 자로 모델 비교,
  재배포 불필요.
- 점수 스케일은 model-bound(`model_version` 이 실어 나른다) → "한 연결의 threshold 는 하나의
  `model_version` 에 묶인다"는 불변식은 quvi 소유다. 그래서 engine 이 프로세스당 백엔드를 못박을
  필요가 없고, 둘 동시 서빙이 안전하다 — 각 연결은 한 엔드포인트만 가리킨다.
- stopgap 제거: 연구 impl 도착이 곧 삭제 트리거였다(seam 계약). 빈자리는 remote 가 채우고,
  engine-down 은 fail-closed 가 덮는다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — 서빙 토폴로지 Open question 이 이 ADR 로 닫힌다(engine
  in-process·CPU·백엔드-by-엔드포인트). Q-026(quvi 얇은 호출 경계)은 `RemoteEngineSimilarity` 로
  실현. Q-027 하니스는 백엔드를 URL 로 바꿔 비교한다. 백엔드 교체 = 점수 스케일 교체이므로 그
  연결의 차단 threshold 값을 함께 recalibrate 해야 한다(로직·pool·UI 불변).

## 5. 의도된 비대칭 / 예외

- **engine 이 스케일이 서로 다른 두 모델을 동시에 서빙한다** — 코드만 보면 "두 스케일 한 threshold"
  위험처럼 보이나, threshold↔`model_version` 결속이 quvi 에 있고 각 연결이 한 엔드포인트만
  가리키므로 안전하다. 벤치는 *다른* 엔드포인트를 라이브와 분리된 작동점 아래에서 일부러 쓴다.
- **signals 채움 정책이 정반대다**: 벤치는 dump-all(수집분 전량 던지고 엔진이 픽), 라이브 게이트는
  물린 모델이 실제 쓰는 최소만 담는다 — 같은 필드, 반대 정책. 수집 비용(EXPLAIN=고객 DB 왕복 등)이
  라이브 차단 경로에만 실리기 때문.
- **벤치가 라이브와 *같은* 엔드포인트+연결을 겨눌 수 있어 pool 격리가 필요하다**: engine pool 저장
  키에 `scope`(`live`/`bench`)를 더해 `(backend.version, conn_id, scope)` 로 갈랐다(기본 `live`,
  게이트 무변경). 엔트리 *wire 형태는 두 scope 가 동일*(한 `PoolEntry`, 백엔드가 취사) — 가르는 건
  이 키뿐. 벤치는 로드마다 `bench` scope 를 전량 교체하고 `bench` scope 만 검색하므로, 라이브
  게이트의 bank 를 절대 건드리지 않는다. `scope` 는 모델 입력이 아니라 네임스페이스 선택자라
  `signals` 에 넣지 않고 named 필드로 뒀다(DTO 계약 변경).

## Appendix

### Changelog
- **2026-07-26** — 신규 작성. env→엔드포인트 백엔드 선택, RemoteEngineSimilarity 단일화, in-JVM
  stopgap 제거, 서빙 토폴로지 결정, prose 계약 문서 폐기.
- **2026-07-26** — 결정 2 정정: 라이브 엔드포인트를 고정으로 내리고
  `quvi.yaja.similarity.engine-endpoint`(env `QUVI_YAJA_SIMILARITY_ENDPOINT`)를 제거
- **2026-07-26** — pool 저장 키에 `scope`(`live`/`bench`) 추가 — 벤치가 라이브와 같은 엔드포인트+연결을
  겨눠도 라이브 bank 를 덮지 않도록 격리(SearchRequest·ReplacePoolRequest 에 `scope` named 필드, 기본 `live`).
