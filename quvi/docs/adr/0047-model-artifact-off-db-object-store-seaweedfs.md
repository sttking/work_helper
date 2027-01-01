# 0047. 대형 아티팩트·교차서버 상태를 off-DB 공유 object store 로 — 번들 default SeaweedFS + S3 어댑터, text_store floor/ per-VM 방침 재편 (ADR 0037 custody 부분 supersede) — Decision Record

> ⚠️ **Partially superseded by ADR [`0064`](0064-ek-content-addressed-blob-and-derived-duckdb.md)** (2026-08-01) — **"공유 store = DuckDB materialize-once 버전 레지스트리"(§6)** 와 **"프로즈(digest body)는 text_store 에 남긴다"** 두 방침이 뒤집혔다. store 에 담는 것은 **불변 소스(parquet·md·raw)** 뿐이고 **DuckDB 파일은 store 에서 빠져 노드 로컬 파생 캐시로 복귀**한다(ADR 0021 per-VM 재구체화를 불변 입력 위에서 복원). 뒤집힌 이유는 "공유 스토리지를 쓴다" 가 아니라 **"무엇을 공유하는가"** 하나다 — 파생 DuckDB 를 공유 대상으로 고른 대가(세대 파일 무한 축적·GC 부재·전체 파일 전송·**증분 갱신 불가**)가 Alchemist 무인 상시 편집 워크로드에서 드러났다. **§3 근거(HA canonical·stateless·base64 팽창 탈출·백업 정합)는 0064 가 그대로 지지한다** — 반전된 것은 그 근거의 적용 대상이지 근거 자체가 아니다. `BlobStore`/`S3BlobStore` 어댑터·staging·EK origin custody 이전(0037 부분 supersede)도 유효.
> ⚠️ **Partially superseded by ADR [`0057`](0057-yaja-similarity-nonparametric-no-gpu-blobstore-ek-only.md)** (2026-07-27) — 유사도 판정을 **비파라미터**로 확정하고 **GPU 급 모델 미채택**을 결정하면서, 이 결정의 **forcing function 이었던 "모델이 MB→GB 로 커진다"(§1-1)가 실현되지 않았다** — 모델 tenant 는 소멸했고 공유 object store 의 용도는 **EK 전용**으로 좁혀졌다(`with-blobstore` 활성 조건 = EK 사용, yaja 만 쓰는 배포는 weed 불요). **나머지는 전부 유효** — EK origin custody 이전(0037 부분 supersede)·DuckDB materialize-once·staging·`BlobStore`/`S3BlobStore` 어댑터·`textstore` backend 부재 원칙은 모델 크기와 독립적인 §3 근거(HA canonical·stateless·base64 팽창 탈출·백업 정합) 위에 서 있다.
> Date: 2026-07-16
> 영향 도메인: docs/spec/knowledge.md (I26 custody · I25 canonical/cache), docs/deployment.md (companion·백업 정합·HA 토폴로지)
> 관계: ADR `0037-ek-custody-textstore-floor-and-source-connections` 의 **"custody = text_store floor"(§2 첫 bullet)를 부분 supersede** — EK 업로드 origin body 를 공유 object store 로 이전(0037 의 reference-only 외부 연결·`EkFileSource` fetch-source 는 유효). ADR `0034-ek-origin-body-blob-substrate` 의 `BlobStore`/`S3BlobStore` 어댑터를 부활(모델·EK·DuckDB·staging 공통 substrate). ADR `0021-ek-scale-out-coherence` 의 per-VM DuckDB 재생성 메커니즘을 개정(공유 materialize-once + **store 버전 레지스트리** + 읽기전용 배포, per-VM freshness 폐기).
>
> **연혁 주의**: 이 ADR 은 2026-07-16 *모델 아티팩트 전용(additive, 0037 불변)* 으로 신규 작성됐다가, **같은 날 설계 세션에서 범위가 확대**됐다 — 공유 object store 도입이 "air-gap 엔 공유 스토리지 없음" 전제를 무너뜨려, EK 업로드 origin·파싱 DuckDB·첨부 staging 까지 같은 store 로 통일하고 0037 custody 를 부분 supersede 하는 형태로. (파일 slug `model-artifact` 는 그 초안 잔재 — 후속 정리.)

## 1. 맥락 / Context

HA(이중화)에서 각 App VM 의 로컬 파일 상태가 서버 간 갈린다(`0032`). 종전 방침은 **"canonical=공유 DB, VM-로컬=cache, 공유 *볼륨*은 회피"**(`knowledge.md` I25, 0032 초기 lean)였고, 그 밑바탕 전제는 **"air-gap 배포엔 마땅한 공유 스토리지가 없다"** 였다. 그래서 상태가 이렇게 흩어졌다:
- **모델 아티팩트** → 공유 DB `quvi_text_store` 에 base64 청킹(`PredictTimeoutModelArtifactService`).
- **EK 업로드 origin body** → text_store floor(ADR 0037 — custody = text_store 하나뿐, 업로드 전용).
- **파싱된 EK DuckDB** → VM-로컬 named volume, staleness 시 각 VM 재생성(ADR 0021).
- **첨부 staging** → 서버-로컬 in-memory registry(handle→경로), sticky 전제.

두 가지가 그 전제를 뒤집었다:
1. **모델이 MB→GB 로 커진다.** base64-in-text_store 가 네 축에서 깨진다 — 저장 팽창(base64 +33% + Oracle `VARCHAR2(4000)` 8KB 블록당 1행 → 원본 대비 최대 ~2×+; 인덱스는 원인 아님)·buffer-pool 오염(bootstrap 대량 read 가 공유 DB 인스턴스에서 타 tenant/앱 hot page 축출)·write 경합(WAL flood + HA standby 복제 + lock/latch)·**HA canonical 불가**(GB 공유 SoT 를 text_store 에 못 둠). → off-DB substrate 가 사실상 필요.
2. **그 substrate(번들 SeaweedFS)를 들이는 순간 "air-gap 엔 공유 스토리지 없음" 전제 자체가 사라진다.** 그러면 EK 업로드 origin·DuckDB·staging 을 text_store/per-VM 로 흩어둘 이유가 없다 — 하나의 공유 store 로 통일하는 편이 HA 를 단순화한다(백업·정합·stateless). 특히 **고객 LB 를 우리가 설정 못 하는 배포가 대부분이라 sticky 를 기댈 수 없는데**, 서버-로컬 상태(staging)를 공유 store 로 빼면 sticky 없이 stateless 서버가 된다.

## 2. 결정 / Decision

HA 교차서버 파일 상태를 **하나의 공유 object store** 로 통일한다. 서버는 로컬에 *권위(canonical)* 상태를 두지 않는(stateless) 것을 목표로 하고, 로컬 파일은 전부 *읽기 캐시* 로만 남긴다.

- **substrate = S3 호환 object store.** quvi 는 `S3BlobStore` 어댑터(ADR 0034 부활)로 접근. 번들 default = **SeaweedFS**(single-node collapsed `weed server -s3`), 고객이 fs/s3 제공 시 어댑터가 그쪽. **engine companion 패턴** — `weed` 는 버전 핀된 릴리스 바이너리/이미지로 vendor(air-gap 체크섬), 배포가 기동, quvi 는 프로세스 관리 없이 S3 커넥션만.
- **이 store 의 tenant = 교차서버 상태 전부**:
  - **모델 아티팩트** — text_store → 공유 store(GB size regime 강제). engine 은 pull 해 로컬 읽기 캐시로 로드.
  - **EK 업로드 origin body** — text_store floor → 공유 store(**ADR 0037 custody 부분 supersede**). EK 가 *담는 범위* 는 불변(정제 seed 로서의 업로드 origin body 뿐 — "EK 는 데이터레이크 아님" 유지), 옮기는 건 substrate 뿐.
  - **파싱된 EK DuckDB** — per-VM 재생성 → **공유 materialize-once + 읽기전용 배포**. 한 서버/잡이 만들어 공유 store 에 버전(`{dbConnectionId}/…/{gen}`)으로 올리고 나머지는 읽기전용 pull. 동시 write 불가 제약 때문에 이 shape 만 가능. **ADR 0021 §6 개정**(세대대조·per-VM freshness → **store 버전 레지스트리**; DB 는 카탈로그·편집로그만, 새 버전 포인터 없음).
  - **첨부 staging** — 서버-로컬 in-memory registry → 공유 store(handle→object). 어느 서버나 handle 해소 → sticky 불요.
- **모델 재적재 = nightly-cron 정렬(0032 결정 A).** yaja 학습이 nightly cron 이므로, 각 engine 이 그 학습창 직후로 예약된 자기 cron 으로 공유 store 에서 최신 모델을 pull 한다 — 서버 discovery 인프라 불요(각자 self-schedule), per-request 비용 0, staleness 창이 "학습완료~예약시각" 으로 결정적.
- **sticky 미의존(0032 결정 C).** 고객 LB 통제 불가 배포가 대부분 → 교차서버 상태를 공유 store 로 빼 stateless 로.
- **substrate 는 tier 로 갈린다 — 단, `textstore` backend 는 없다.** BlobStore backend = `s3`(번들 SeaweedFS 기본 / 고객 s3)·`fs`(고객 공유 fs) 뿐. **text_store 를 blob backend 로 두지 않는다** — 큰 파일을 관계형 DB 에 base64 로 되넣는 건 이 결정이 off-DB 로 탈출하려던 바로 그 대상이라 자기모순이다. "레거시 floor" 의 실제 뜻은 *"레거시(은행 등) 배포는 EK·모델·yaja 를 안 써서 BlobStore 를 아예 안 탄다"* — text_store 는 base 제품 텍스트 저장(prompt/digest/log)과 EK origin 의 *이관 전* 위치로 남을 뿐 backend 로 선택되지 않는다. EK·모델·yaja 를 쓰는 배포는 번들 SeaweedFS(default companion)를 갖는다(그 기능을 원하는 고객 = 새 인프라를 꺼리지 않는 고객, §3).

**버린 접근**: text_store 유지(GB 팽창·EK 도 base64 부풀림)·전용 DB 인스턴스(externality 만 격리, 팽창 그대로)·공유 *볼륨*(NFS — DuckDB 파일락 충돌·air-gap FS 부담·0037 이미 기각)·sticky 요구(고객 LB 통제 불가)·MinIO/Garage(AGPL — procurement blocker)·Zenko(Node 런타임 — Java/WAS 만 깔린 서버에 부재)·Ozone/Ceph(클러스터 과중 — 고객 기존 인프라를 어댑터로 흡수하는 대상이지 번들 아님).

## 3. 근거 / Why

- **shared store 도입이 전제를 뒤집었다.** text_store/per-VM 방침의 근거는 "air-gap 엔 공유 스토리지 없음" 이었다. GB 모델이 off-DB store 를 강제하고 그 store 를 번들하는 순간 그 근거가 사라진다 — 그러면 EK origin·DuckDB·staging 을 흩어둘 이유가 없고, 하나의 공유 substrate 로 통일하는 게 HA 를 단순화한다.
- **시장이 tier 로 갈려서 "모든 걸 datasource 로" 가 정답이 아니다 (핵심 근거).** "guaranteed-deployable 자원은 JDBC datasource 뿐 → 전부 text_store floor 로 떨어뜨린다" 는 초기 프레이밍은 레거시 제약을 과대평가한다. 실제 배포는 둘로 갈린다: **(A) 레거시(은행 등)** — EK·ML model·yaja 를 거의 안 쓰고 새 인프라 도입을 꺼린다; **text_store 는 이 고객을 위해 만들어진 floor** 다. **(B) 기능 채택 고객** — EK·모델·yaja 를 쓰고 싶어 하고, 그래서 **SeaweedFS 같은 새 인프라 도입을 꺼리지 않는다.** 결정적 상관관계: *무거운 blob(GB 모델·EK body·파싱 DuckDB)을 만들어내는 고객 = 정확히 blob store 를 받아들이는 고객*이다. 두 걱정("text_store 가 GB 에서 깨진다" + "배포가능성 위해 text_store 로 degrade 해야 한다")이 실무에선 **충돌하지 않는다** — GB 를 만드는 (B) 는 blob store 를 갖고, floor 로 degrade 하는 (A) 는 GB 를 안 만든다. 그래서 text_store 를 GB 로 스케일하도록 억지 엔지니어링할 필요가 없고, blob store 는 기능 tier 의 **soft 전제**(있으면 켜짐)이지 보편 floor 위의 선택적 업그레이드가 아니다. **datasource 가 보편 substrate 라는 가정을 버린다.**
- **0037 supersede 는 철학 반전이 아니라 substrate 이전이다.** 0037 의 핵심은 "EK 를 범용 파일 저장소로 만들지 마라(데이터레이크 아님)" + "custody = text_store floor". 이 결정은 EK 가 *담는 것* 을 늘리지 않는다(여전히 업로드 origin seed 만) — custody 의 *substrate* 만 옮긴다. 0037 이 그때 text_store 를 고른 건 공유 store 가 없었기 때문이고, 이제 있으니 부등호가 뒤집힌다. 잃는 것: 백업이 DB 덤프 1 개로 안 닫힘(DB+store 정합 스냅샷) — 이 대가는 통일·stateless·EK base64 탈출로 상쇄.
- **sticky 를 못 쓰는 현실이 stateless 를 강제한다.** 고객 LB 설정 불가 → 서버-로컬 메모리 의존 기능(staging)이 HA 에서 깨진다 → 공유 store 로 빼는 게 유일하게 배포-무관하게 도는 길.
- **nightly-cron 정렬이 A 의 트랩을 피한다.** 학습이 이미 예약 잡이므로 재적재도 예약으로 맞추면, fanout(discovery 인프라·air-gap 부담) 없이·per-request TTL 비용 없이·결정적 창으로 수렴.
- **배포 가능성 불변식**(engine companion·self-contained 네이티브 바이너리·Apache-2.0 → SeaweedFS)은 이전과 동일. 분산은 opt-in(single-node 로 접어 씀), HA 용 복제는 같은 바이너리에 잠재.

## 4. 함의 / Consequences

- **`knowledge.md` (I26 custody · I25 canonical/cache)** — 정본. **I26**: custody 개정 — 업로드 origin body 가 text_store floor → 공유 object store(reference-only 외부 live-mirror origin·`EkFileSource` fetch-source 는 불변, 0037 그대로). **I25**: "canonical=공유 DB, VM-로컬=cache" 를 "canonical=공유 DB(관계형 카탈로그·편집로그)+공유 object store(blob 데이터), VM-로컬=읽기 캐시" 로 확장 + DuckDB 메커니즘을 materialize-once + **store 버전 레지스트리**(per-VM freshness 폐기)로 개정(ADR 0021 §6 연동). ⚠️ canonical/cache 원칙의 spec 정본은 **federation.md 가 아니라 `knowledge.md` I25**(federation.md 엔 I25 가 없음, I15.4 까지) — 코퍼스 전반의 `federation.md I25` 오인용은 이 ADR 에서 바로잡았고, 역사 문서(0034·0036·0042·0029)엔 잔존(후속 sweep 대상).
- **ADR `0037`** — **부분 supersede**(custody substrate). 상단에 Superseded-by 표기. reference-only 연결·fetch-source 부분은 유효.
- **ADR `0021`** — DuckDB coherence 메커니즘 개정(§6): per-VM 재생성+세대대조 → **store 버전 레지스트리**(materialize-once·`dbConnectionId`-keyed) + 읽기전용 pull, per-VM freshness 폐기. DB 는 카탈로그·편집로그만(새 버전 포인터 없음).
- **ADR `0034`** — `BlobStore`/`S3BlobStore` 어댑터 전면 부활(모델·EK·DuckDB·staging 공통).
- **다중 인스턴스 파일 볼륨 공유** — 이 ADR 이 닫는 방향: A(nightly-cron reload)·B(공유 store substrate)·C(stateless·sticky 불요)·D(공유 store 가 HA canonical)·F(active/active — 공유 store 라 모드 무관). **E(`quvi-workspaces` 볼륨 처분)만 별도 코드 확인**. "안 바꿈" 이 아니라 공유-store 중심 재설계다.
- **`deployment.md`** — weed companion 패키징(버전 핀 vendoring), **백업 정합**(DB + object store 동시점 스냅샷), HA 토폴로지(공유 store 는 shared·자체-HA, VM 마다 아님).
- **프로젝트 컨벤션(신설 — `CLAUDE.md` "파일/바이너리 저장" 규약 반영)**: *파일/바이너리 저장이 필요하면 `BlobStore`(SeaweedFS)를 쓴다 — `quvi_text_store` 에 base64 로 넣지 않는다.* 전 코드베이스 감사(2026-07-17) 결과 **base64-파일-in-DB 위반은 둘뿐** — EK origin body(`OriginBodyStore` → text_store `EXTERNAL_KNOWLEDGE_ORIGIN`)·모델 아티팩트(`PredictTimeoutModelArtifactService`), 둘 다 이관 대상. 서버-로컬 파일(HA 미공유)은 **EK 파싱 DuckDB**(engine named volume)·**첨부 staging**(`QuviBotAttachmentStagingService` — 디스크 `/app/ek-staging` + in-memory registry) → 같은 store 로. text_store 에 남는 base64 는 전부 텍스트(EK digest body·custom report data)이거나 전송/암호(LLM 이미지 wire·thinking-signature·SigV4/PKCE/JWT/OAuth·`SecretCipher` ciphertext·quvi↔engine `content_base64`)라 위반 아님(그대로 둠). `OriginBodyStore`·staging 은 이미 facade 라 이관 seam 이 깔끔하다.
- **이행 방식 = greenfield 코드 컷오버 (마이그레이션 툴링 없음).** 실사용 중인 live EK 데이터가 없어(아키텍트 확인 2026-07-17) — backfill·dual-read 전환·stale `text_store` 행 정리가 **전부 불필요**하다. 모델도 nightly 재학습이 store 를 채우므로 이관 없음. 스키마도 **결정적 object key**(`{dbConnectionId}/…`)로 변경 0(모델 `file_size` 유지·`group.status` 재사용) → **Liquibase 데이터/스키마 changeset 불필요.** 새 write 가 store 로 가도록 *코드 경로만* 바꾼다.
- **validation pending** — SeaweedFS single-node sizing smoke test(대표 모델 수 GB RSS/디스크).

## 5. 의도된 비대칭 / 예외

- **공유 store 는 engine 처럼 companion 이지만 per-VM 이 아니다.** engine 은 per-VM 읽기 캐시(모델 regenerable, VM-local 허용)라 VM 마다 하나지만, canonical 을 담는 공유 store 는 DB 처럼 *공유·자체-HA* 여야 한다(배치가 다름).
- **EK 는 여전히 데이터레이크가 아니다.** substrate 만 옮겼지 담는 범위(업로드 origin seed)는 안 늘었다 — 0037 의 철학은 유지, custody *위치* 만 바뀜.
- **로컬 파일은 남지만 전부 읽기 캐시.** 모델 로드용 로컬 copy·DuckDB 읽기전용 pull. 권위는 전부 공유 store/DB.
- **text_store 는 blob backend 가 아니라 base 제품 텍스트 저장으로 남는다.** BlobStore backend 는 s3/fs 뿐(`textstore` 없음). 레거시(EK·모델·yaja 미사용) 배포는 BlobStore 를 아예 안 타므로 "floor 로 degrade" 가 발생할 일이 없다 — 그들은 큰 blob 을 만들지 않는다. text_store 는 prompt/digest/log 등 기존 용도 + EK origin 의 이관 전 위치로만 유지된다(EK origin 은 blob store 로 이관).

## Appendix

### Changelog
- **2026-07-16 (초안)** — 모델 아티팩트 저장을 text_store floor → off-DB object store(번들 SeaweedFS + `S3BlobStore` 어댑터). 모델 tenant 전용·0037 불변(additive)로 작성.
- **2026-07-16 (확대)** — 같은 날 설계 세션에서 범위 확대. 공유 store 도입이 "air-gap 엔 공유 스토리지 없음" 전제를 무너뜨려, **EK 업로드 origin·파싱 DuckDB·첨부 staging 까지 공유 store 로 통일**하고 **ADR 0037 custody 를 부분 supersede**. 모델 재적재 = nightly-cron 정렬. sticky 미의존(고객 LB 통제 불가) → staging 공유화. 0032 를 공유-store 중심 재설계로 닫는 방향. 0021 메커니즘 개정 동반. Sizing 실측 = validation pending.
- **2026-07-16 (tier 프레이밍)** — 아키텍트 입력으로 §3 에 **시장 segmentation** 을 load-bearing 근거로 추가: text_store = 레거시(은행) floor, blob store = 기능 tier(EK·모델·yaja) 기본. "무거운 blob 만드는 고객 = blob store 받아들이는 고객" 상관관계로 "GB 팽창"과 "floor degrade" 걱정이 실무상 비충돌 → datasource-보편-substrate 가정 폐기, text_store 는 스케일 투자 없는 floor 로 유지. §2 tier-분기 bullet · §5 비대칭 동반.
