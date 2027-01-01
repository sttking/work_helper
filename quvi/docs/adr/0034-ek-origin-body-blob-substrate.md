# 0034. EK origin body custody 를 pluggable BlobStore substrate 로 — Decision Record

> ⚠️ **Superseded by ADR [`0037`](0037-ek-custody-textstore-floor-and-source-connections.md)** (2026-07-01) — EK-가-데이터레이크가-아님 철학에 따라 fs/s3 custody
> warehouse 와 그 위의 backend-선택·bindings(BlobStore/Fs/S3/TextStoreBlobStore, blob-migrate, s3 SigV4)를
> **전면 제거**했다. 업로드 origin body custody 는 이제 text_store floor 하나뿐이고, 이 config entity
> (`EkStorageBackend`)는 custody destination 이 아니라 **외부 fetch-source 연결**(`EkFileSource`)로 repurpose
> 됐다. 아래 결정은 historical.
> Date: 2026-06-25
> 영향 도메인: knowledge.md (I26), deployment.md, federation.md (I25 정합)

## 1. 맥락 / Context

External Knowledge(EK)의 업로드 origin raw body 를 둘 곳이 **공유 DB 의 분할 텍스트 저장소(`quvi_text_store`)
하나뿐**이었다. 바이너리(Excel 등)는 base64 텍스트로 변환돼 이 청킹에 들어간다(`VARCHAR(4000)` × seq) —
원본 1MB → ~1.4MB(+33%) 텍스트 약 350행. 결과 통증:

1. **+33% 팽창** — 바이너리를 굳이 텍스트로 부풀려 저장.
2. **백업 동반** — origin 이 공유 DB 에 살고 그 DB 가 백업 대상이라(spec I24), 모든 DB 덤프가 base64 바이너리
   덩어리를 통째로 끌고 다닌다. HA-안전을 주는 그 substrate(공유 DB)가 백업을 무겁게 만드는 역설.
3. **쿼리 무의미** — 관계형에 넣었지만 base64 조각은 인덱싱·검색·조인이 무의미. 관계형 이점 0, 비용만.

파일 업로드가 많은데 FS/S3 가 없어 곤란한 고객사가 이미 있었다. text_store 청킹 자체는 벤더중립(CLAUDE.md:
CLOB/BLOB 금지)의 *산물*이라 실수가 아니지만, 단일 substrate 가정이 위 통증을 강제했다.

이 PR 은 수직 슬라이스를 단계적으로 적용해 왔고(추상화 seam + `fs`/`textstore` binding + 일괄
이전 + 관리 UI), **마지막으로 `s3` binding 을 완성한다.**

## 2. 결정 / Decision

origin body custody 를 **단일 추상화 `BlobStore`(key→bytes 의 get/put/delete) + binding 집합**으로 연다.

- **binding 3개**: `textstore`(default floor — 공유 DB 청킹, 추가 인프라 0) / `fs`(파일시스템) /
  `s3`(S3 호환 object store). FS·S3 는 quvi 코드 입장에서 같은 연산 집합이라 **인터페이스 1개, binding 만 다름**.
- **선택은 배포 운영 config 축**: `quvi.ek.blob-store.backend` 한 값이 *신규* origin 의 기본 저장처를 고른다.
  파일 크기·종류로 갈리지 않는다(사용자 확인: "대용량 저용량 구분 없이 토글로").
- **self-describing**: 각 origin 이 `storage_backend`+`blob_key` 로 자기 위치를 기록한다 → backend 토글을 바꿔도
  옛 origin 은 자기 위치에서 계속 읽히고(silent stranding 불가), mixed-state 가 정상 동작한다.
- **일괄 이전은 별도**: `ExternalKnowledgeBlobMigrationService` + `POST /external-knowledge/blob/migrate`(master)
  가 복사→read-back 검증→per-origin repoint 를 **온라인·멱등·fail-soft** 로 하고, `deleteSource=true` 는 전수
  검증 후에만. 현황은 `/blob/status` + web_quvi master 전용 "저장소" 탭(active·가용 backend·분포).
- **s3 transport**: object store 는 요청마다 SigV4 서명이 필요한데, **AWS SDK 를 들이지 않고** stdlib(HMAC-SHA256·
  SHA-256; `AwsSigV4Signer`)로 서명하고 단일 egress(`EgressHttpClient.sendBytes`)로 보낸다 — ADR 0019(단일
  egress·단일 TLS) 유지. AWS 가 아니어도 SigV4 호환 object store(MinIO·Ceph RGW)면 동일하게 붙는다. path-style
  기본(on-prem 호환).

**버린 접근**: (a) DB native BLOB/CLOB — 벤더중립(CLAUDE.md) 위반, text_store 청킹이 애초에 그 금지의 산물.
(b) 전역 단일 backend(self-describing 없이) — backend 전환이 옛 origin 을 silent stranding. (c) AWS SDK 도입 —
2번째 HTTP 스택 = ADR 0019 위배 + 무거운 transitive deps + `EgressTls` 정책 우회.

## 3. 근거 / Why

- **운영 축이지 아키텍처 축이 아니다.** "fs 냐 s3 냐"는 air-gap·라이선스·ops 가 정하는 배포 선택이라, 코드가 박을
  게 아니라 config 토글이어야 한다. 그래서 결정 대상은 *추상화를 두는 것*이고 binding 선택은 배포가 한다.
- **floor 가 추가 인프라 0 을 보장.** `textstore` 를 바닥으로 두면 아무 인프라 없는 배포(air-gap·소규모)도 그대로
  동작하고 기존 배포 동작이 불변이다. fs/s3 는 운영자가 켜야만 활성.
- **self-describing 이 online 전환·mixed-state 를 가능케 함.** 컬럼 2개(`storage_backend`+`blob_key`)가 "전환 시
  전량 마이그레이션 강제"를 "신규만 새 backend, 옛것은 제자리, 이전은 선택"으로 바꾼다 — footgun(S3 하차 시 옛
  origin stranding)을 "복사→검증→삭제" 순서의 지원되는 ops 절차로 만든다.
- **egress 재사용이 단일 TLS 스택을 지킴.** 이 PR 의 Google 작업도 같은 선택(무거운 SDK 회피, egress + 경량
  서명)을 했다 — 일관성. SigV4 는 잘 정의된 알고리즘이라 stdlib 구현이 AWS 공개 test-vector 로 정확성 잠금 가능.

## 4. 함의 / Consequences

- **`knowledge.md`** — I26 신설(origin body custody substrate 는 pluggable·self-describing; scope·HA·
  dual-write·백업 정합 포함). 이 spec 이 정본.
- **`deployment.md`** — 지원 backend 표(textstore/fs/s3)·backend별 백업/복원(fs/s3 는 DB 덤프 + blob 스냅샷
  동시점)·전환 runbook(migrate→검증→옛 backend 하차)·s3 셋업(env·최소 권한 get/put/delete).
- **`federation.md` I25 · ADR `0021-ek-scale-out-coherence`** — HA 공유 불변 상속: 이중화에선 origin 이
  공유 substrate 에 있어야 하고, blob substrate 는 0021 재구체화 루프의 seed read-source 이므로 그 공유를 깨면
  freshness 복구가 깨진다. fs-direct-local 은 단일 VM 전용 escape.

## 5. 의도된 비대칭 / 예외

- **같은 origin 의 body 와 digest 가 custody 가 갈린다.** blob tier 는 *opaque bytes*(업로드 origin body)
  전용이고, digest 본문·csv·authored 텍스트는 text_store(공유 DB)에 남는다 — 작고 트랜잭션 친화적이며 agent 가
  저작·편집하는 텍스트라 관계형 쪽이 자연스럽다. 코드만 보면 "왜 body 는 fs/s3, digest 는 DB?" 로 보이지만 의도된
  분리다.
- **`s3` binding 은 active 가 아니어도 read backstop 으로 자기 config 를 호출 시점 검증**한다(일부 origin 이 s3 로
  기록됐는데 backend 가 s3 가 아닌 mixed-state). `OriginBodyStore.validateActiveBackend` 의 기동 검사와 별개 층.

## Appendix

### Changelog
- **2026-06-25** — 신규 작성. s3 binding 완성. 추상화(BlobStore)·fs binding·일괄 이전·관리
  UI 는 이 PR 의 앞선 슬라이스에서 이미 적용, 본 ADR 은 s3 완성 시점에 결정 A·B·C·D·E 를 한 장으로 결정화.
