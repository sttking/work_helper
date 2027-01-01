# 0057. yaja 유사도 = 비파라미터 확정(GPU 모델 미채택) → 모델 artifact 소멸, 공유 object store 는 EK 전용 — Decision Record

> §2 의 "둘 중 어느 쪽을 라이브로 올릴지는 정하지 않는다" 유보는 ADR `0078` 이 닫음 — `wlgraph` 승격·`patchcore` 미승격, 그리고 plan 축 폐기.
> Date: 2026-07-27
> 영향 도메인: yaja_and_predict_timeout.md, knowledge.md(간접 — 축소된 근거만), deployment.md
> 관계: ADR `0047-model-artifact-off-db-object-store-seaweedfs` 의 **§2 tenant 1(모델 아티팩트)·§3 tier 프레이밍("EK·모델·yaja")을 부분 supersede** — 나머지(EK origin custody·DuckDB·staging·`BlobStore` 어댑터·backend 목록)는 그대로 유효. ADR `0050-safe-sql-pool-similarity-blocking` §3 의 "모델이 커지는 대가는 이미 수용됐다(GB tier)" 전제를 **뒤집는다**. ADR `0056-similarity-backend-by-endpoint-and-remote-serving` §2(4) 의 "GPU tier 는 로드맵 neural GMN 이 올 때 재론" 유보를 **닫는다**(재론 없음).

## 1. 맥락 / Context

ADR 0047 은 공유 object store(번들 SeaweedFS) 도입의 forcing function 을 **"모델이 MB→GB 로 커진다"**(§1-1)에 두었다. 그 GB tier 전제는 ADR 0050 이 predict tree-ensemble 을 은퇴시키고 safe-pool 유사도로 전환하면서 "유사도 모델은 종전보다 훨씬 큰 artifact 가 된다"(0050 §3)로 승계됐고, spec 의 Q-017(모델 권위=공유 object store)·Q-026(quvi 는 모델을 힙에 안 올린다)이 그 위에 서 있었다. tier 프레이밍도 그래서 **"EK·모델·yaja 를 쓰는 배포는 blob store 를 갖는다"**(0047 §3)였다.

그 전제가 두 갈래로 무너졌다.

1. **실제로 구현된 두 후보 백엔드가 모두 비파라미터(training-free)다.** ADR 0056 이 확정한 엔드포인트-선택 구조 위에 선 `wlkernel`(sqlglot AST 의 WL subtree 커널)과 `patchcore`(EXPLAIN plan patch memory bank)는 **학습 산출물이 없다** — "인덱스"는 quvi 가 `replace_pool` 로 밀어넣은 safe pool 을 그 자리에서 전처리한 결과이고, 학습 단계(세 번째 clock)가 아예 존재하지 않는다. 저장할 artifact 가 없으니 pull 할 캐시도, 권위를 둘 store 도 없다. engine 은 기동 시 로드할 모델도 quvi 로부터 부트스트랩할 artifact 도 갖지 않는다.
2. **GPU 모델을 쓰지 않기로 결정했다.** GPU 급 모델 없이 yaja 문제를 풀 수 있다고 판단했다. 이로써 0056 이 "실제로 올 때 재론"으로 유보해 둔 GPU tier(로드맵 neural GMN — FuncEvalGMN 계열 Graph Matching Network)는 재론 대상에서 빠진다. GB tier 로 진입할 경로가 닫힌 것이다.

결과적으로 **BlobStore 를 실제로 호출하는 코드에 모델은 없다.** 남은 소비자는 EK origin body(`OriginBodyStore`)·EK file source·EK digest, 그리고 EK 첨부 staging뿐이며 — staging 은 그나마 기본이 VM-로컬 디스크이고 공유 store 는 다중 인스턴스용 opt-in 이다(ADR 0047 §3 이 이미 그렇게 정했다). engine 쪽 공유 store 소비자도 파싱된 EK DuckDB 하나다.

## 2. 결정 / Decision

- **yaja 유사도 판정은 비파라미터로 간다.** 후보는 `wlkernel`·`patchcore` 둘이고 **어느 쪽이 승격되든 학습된 모델 binary 는 생기지 않는다.** (둘 중 어느 쪽을 라이브로 올릴지는 이 결정이 정하지 않는다 — 벤치 비교 중이며, 승격 메커니즘은 0056 §2(2) 대로 engine 이 `/similarity` 에 무엇을 마운트하느냐의 문제다.)
- **GPU tier 는 열리지 않는다.** GPU 급 모델(neural GMN 포함)은 채택하지 않는다. 0056 §2(4) 의 "실제로 올 때 재론" 유보를 여기서 닫는다.
- **모델 artifact 라는 tenant 를 폐기한다.** 공유 object store 에 모델을 두는 설계(0047 §2 tenant 1, spec Q-017)는 지시 대상이 없어졌으므로 제거한다. 되살릴 조건을 남기지 않는다 — 조건부로 남기면 "언젠가 올 GB 모델"이 계속 배포 전제를 오염시킨다.
- **공유 object store(번들 SeaweedFS)의 용도는 EK 로 좁힌다.** tier 프레이밍 "EK·모델·yaja" → **"EK"**. 따라서 `with-blobstore` profile 활성 조건은 **EK 를 쓰는 배포**이고, **yaja 만 쓰는 배포는 weed 없이 배포된다**(종전 프레이밍에서는 띄워야 했다). 레거시(EK 미사용) 배포가 BlobStore 를 안 타는 것은 종전과 동일.
- **`BlobStore` 추상과 s3/fs 어댑터는 그대로 둔다.** EK 가 현역 소비자이므로 존치 이유가 "모델이 돌아올 수 있어서"가 아니라 "지금 쓰고 있어서"로 바뀔 뿐이다. 0047 의 `textstore` backend 부재 원칙도 불변.

**버린 접근**:
- **GPU tier 유보를 계속 열어두기** — "올 수도 있는 모델" 때문에 spec 의 판정-서빙 계약과 배포 전제가 둘로 갈린 채 유지된다. 실제로 오면 그때 새 ADR 로 여는 편이 싸다.
- **모델 tenant 를 "미사용이지만 예약"으로 남기기** — 코드에 소비자가 없는 저장 규약은 검증되지 않은 채 썩고, 배포 문서에는 살아남아 불필요한 인프라를 요구한다.
- **0047 을 통째로 되돌려 EK origin 을 text_store 로 복귀** — forcing function 이 사라졌다고 결론이 뒤집히지 않는다. EK 쪽 근거(HA canonical·stateless·base64 팽창 탈출·백업 정합)는 모델 크기와 **독립적으로** 0047 §3 에 서 있고, 그 논거만으로 공유 store 는 정당하다.

## 3. 근거 / Why

- **부등호를 뒤집은 것은 "모델이 없어졌다"는 사실 하나다.** 0047·0050 의 GB tier 논거는 모델이 파라미터를 갖는다는 가정 위에 있었다. 비파라미터 백엔드에서는 pool 이 곧 모델이고, pool 의 권위는 이미 quvi 관계형 테이블에 있다 — 같은 사실을 object store 에 한 벌 더 두는 것은 중복이지 canonical 이 아니다.
- **"모델 tenant 유지" 비용은 저장이 아니라 배포 전제다.** 실제 부담은 디스크가 아니라 *"yaja 를 쓰려면 weed 를 띄워야 한다"* 는 요구다. 고객 접점에서 컴포넌트가 하나 늘고, 에어갭 반출 목록·백업 정합 대상·운영 문서가 함께 늘어난다. 소비자 없는 tenant 때문에 그 값을 치를 이유가 없다.
- **GPU 유보를 닫는 것이 spec 을 단순하게 만든다.** GPU tier 가 열려 있는 한 판정 서빙 위치가 "engine in-process 이되 언젠가 다를 수 있음"으로 남고, Q-026 의 근거·0056 의 토폴로지 결정이 조건부가 된다. 닫으면 전부 단정형이 된다.
- **되살릴 문은 ADR 로 남는다.** 파라미터 모델이 필요해지면 그때 새 ADR 이 이 결정을 supersede 하면 되고, `BlobStore` 어댑터가 EK 때문에 살아 있으므로 복귀 비용도 어댑터 재도입이 아니라 호출자 추가다. 즉 지금 유보를 닫는 대가가 낮다.
- **0047 supersede 를 부분에 한정하는 이유.** 0047 은 모델·EK origin·DuckDB·staging 네 tenant 를 한 결정으로 묶었지만, 각 tenant 의 근거는 독립적이다. 모델 tenant 만 근거를 잃었으므로 그 부분만 걷어낸다 — 묶여 있었다는 이유로 나머지까지 재론하면 EK 가 base64-in-DB 로 되돌아가는, 0047 이 탈출한 바로 그 상태가 된다.

## 4. 함의 / Consequences

- **`yaja_and_predict_timeout.md`** — 정본. **Q-017(모델 캐시 권위·신선도) 폐기·대체**: 학습 모델 binary·pull 캐시·세대 비교가 지시 대상을 잃었다. 대신 **pool 권위·휘발성**을 정착시킨다 — safe pool 의 권위는 quvi 관계형 상태이고, 판정 측이 들고 있는 것은 `replace_pool` 로 밀어넣어진 **프로세스 메모리 상의 파생 캐시**이며 **재기동으로 소실된다**. ⚠️ 소실 상태에서 판정 측은 "받은 적 없음"과 "빈 pool 을 받음"을 구분해 알릴 수단이 없어 **Q-025 의 판정근거-없음=통과 경로로 흘러 게이트가 조용히 열린다** — 이 창을 닫는 계약(기동 시 전량 push 또는 워밍업 확인)은 **미결이며 open questions 로 승계**한다. **Q-012(artifact 보존)**: predict-timeout 모델이 은퇴(0050)하고 유사도 모델이 비파라미터로 확정되어 **분포 모델에만** 적용되도록 범위를 좁힌다. **Q-026(quvi 는 얇은 호출 경계)**: 결론은 불변이나 **근거를 교체** — "모델 artifact 가 커서 힙 회피"가 아니라 *판정 표현이 engine 의 Python 생태계(sqlglot·numpy)에 살고 quvi 는 판정 결과만 불투명하게 소비한다* 로. (근거를 갈지 않으면 "artifact 가 없는데 왜 힙에 안 올리나"로 무너진다.) 그리고 Q-026 말미의 **transformer/GPU 서빙 유보 문장 삭제**. Open questions 의 **"유사도 모델의 구조 미확정"은 남되 비파라미터·CPU 로 범위가 좁혀지고**, ADR 0056 closed-list 의 GPU tier 재론 조항은 닫힘으로 갱신된다.
- **ADR `0047`** — **부분 supersede**(§2 tenant 1 모델 아티팩트, §3 tier 프레이밍의 "모델·yaja"). EK origin custody·DuckDB·staging·어댑터·`textstore` backend 부재는 유효. 상단에 부분 Superseded-by 표기.
- **ADR `0050`** — §3 "모델이 커지는 대가는 이미 수용됐다(GB tier)" 는 **결과적으로 반대로 실현**됐다(모델이 커진 게 아니라 없어졌다). 결정 자체(safe-pool 유사도 전환)는 불변. 상단에 포인터 표기.
- **ADR `0056`** — §2(4) GPU tier 유보를 이 ADR 이 닫는다. 나머지(엔드포인트 선택·in-JVM stopgap 제거·remote 단일 impl)는 불변. 상단에 포인터 표기.
- **`deployment.md` · `architecture.md` · `docker-compose.yml`** — `with-blobstore` profile 활성 조건 서술을 **EK 기준**으로. weed companion 은 EK 배포에만 필요.
- **프로젝트 컨벤션(`CLAUDE.md`)** — "GB 급(predict/yaja 모델·파싱 EK DuckDB)은 engine 이 store 에서 직접 pull" 에서 **모델 절반 삭제**. engine 의 store 직접 pull 대상은 파싱 EK DuckDB 뿐.
- **코드 주석(`BlobStoreConfig` · `BlobStoreProperties`)** — "레거시(EK·모델·yaja 미사용) 배포는 BlobStore 를 안 탄다" → **EK 미사용 기준**.
- **`knowledge.md`** — 본문 invariant 변경 **없음**. 공유 store 의 유일한 tenant 가 EK 가 됐다는 사실만 이 ADR 이 기록한다(EK 쪽 근거는 자립).

## 5. 의도된 비대칭 / 예외

- **`BlobStore` 추상은 남지만 소비자는 한 도메인뿐이다.** 어댑터 계층(s3/fs)이 tenant 하나를 위해 존재하는 것처럼 보이지만, 고객 제공 s3·공유 fs 로 라우팅하는 것은 EK 단독으로도 필요한 요구다(0047 §2).
- **staging 은 EK 소비자이면서 기본이 로컬 디스크다.** BlobStore 경로가 opt-in 이라 "EK 를 쓰면 weed 가 필요"의 예외처럼 보이지만, staging 은 transient scratch 라 durable store 가 올바른 floor 가 아니라는 0047 §3 판단이 그대로 유효하다.
- **비파라미터인데도 판정을 quvi 밖에서 서빙한다.** artifact 크기가 이유였던 경계가 artifact 없이도 유지되는 것은 근거가 크기에서 **런타임 생태계(Python)** 로 옮겨갔기 때문이다(Q-026 개정).

## Appendix

### Changelog
- **2026-07-27** — 신규 작성. 구현된 두 유사도 백엔드가 모두 비파라미터임을 코드로 확인하고, GPU 모델 미채택 결정을 반영해 (a) 모델 artifact tenant 폐기, (b) 공유 object store 용도를 EK 로 축소, (c) 0056 의 GPU tier 유보 종결. 0047 부분 supersede.
