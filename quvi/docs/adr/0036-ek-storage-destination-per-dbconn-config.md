# 0036. EK origin body 저장 destination 을 DBConn별 admin 관리 config 로 — Decision Record

> ⚠️ **Superseded by ADR [`0037`](0037-ek-custody-textstore-floor-and-source-connections.md)** (2026-07-01) — fs/s3 custody warehouse 와 DBConn별 custody config
> (`DbConnection.ek_storage_backend_id`·`EkStorageBackend` custody 역할) 자체가 EK-가-데이터레이크가-아님
> 철학에 따라 **제거**됐다. 업로드 origin body custody 는 text_store floor 하나뿐이 되고, 이 config entity 는
> custody destination 이 아니라 **외부 fetch-source 연결**(`EkFileSource`)로 repurpose 됐다. 아래 결정은
> historical.
> Date: 2026-07-01
> 영향 도메인: docs/spec/knowledge.md (I26), docs/deployment.md
> 관계: ADR `0034-ek-origin-body-blob-substrate` 의 backend-선택 메커니즘을 **대체·확장** (supersedes/extends);
> 업로드 origin 의 blob substrate mixed-state 결정 위에 얹힘.

## 1. 맥락 / Context

ADR 0034 는 EK 업로드 origin body 의 custody 를 `BlobStore` 추상화 + `textstore`/`fs`/`s3` binding 으로 열되,
**"어느 backend 에 두는가"를 배포 운영 축**으로 규정했다 — 배포 전역 yml 토글 `quvi.ek.blob-store.backend`
한 값이 *신규* origin 의 기본 저장처를 고르고, 옛 origin 은 self-describing 컬럼(`storage_backend`+`blob_key`)
으로 제자리에서 계속 읽히는 mixed-state 를 허용했다. framing 은 "한 배포가 backend
하나를 고른다".

이 축이 실제 운영에서 좁았다:

1. **한 배포에 저장 정책이 하나뿐.** 배포는 서로 다른 성격의 DBConnection 도메인을 여럿 가진다(부서별·
   테넌트별·용도별). 어떤 도메인은 사내 s3 를, 어떤 도메인은 공유 NAS fs 를, 어떤 도메인은 추가 인프라
   없는 floor 를 원할 수 있는데, 전역 토글은 그 선택을 배포 전체에 하나로 강제했다.
2. **전역 "active backend" 의 mixed-state 는 우발적이지 의도적이지 않았다.** 토글을 바꾸면 신규만 새
   backend 로 가고 옛것은 옛 backend 에 남는데(0034), 이 혼재는 *전환 중 과도기* 로만 의도됐지 "도메인마다
   다른 저장처"를 표현하는 축이 아니었다. destination 을 골라 쓰려면 도메인이 아니라 시간(언제 올렸나)에
   기대야 했다.
3. **유효성 검증이 기동 시점.** fs root 쓰기가능 / s3 필수 파라미터 검증이 앱 기동 때 fail-closed 였다 —
   저장처 설정을 바꾸려면 재기동이 필요하고, 잘못된 설정이 기동 자체를 막았다.

즉 "fs 냐 s3 냐"는 0034 가 옳게 봤듯 아키텍처가 아니라 운영 선택이지만, 그 운영 선택의 **granularity 가
배포 전역이 아니라 DBConn별**이어야 했다.

## 2. 결정 / Decision

origin body 저장 destination 선택을 **배포 전역 yml 토글에서 DBConn별 admin 관리 config 로** 옮긴다.

- **destination = 이름 붙은 config entity.** `quvi_ek_storage_backend`(`EkStorageBackend`)는 하나의 저장
  대상이다: `{name, backendType(textstore|fs|s3), fsRootDir, s3 endpoint/region/bucket/prefix/pathStyle/
  accessKey/secretKey}`. s3 자격증명(accessKey/secretKey)은 at-rest 로 `DbSecretConverter` 암호화(ADR 0024
  계열, DB-매체 tier).
- **DBConn 이 자기 destination 을 가리킨다.** `quvi_db_connections.ek_storage_backend_id`(nullable FK →
  config)가 그 DBConn 신규 origin 의 저장처를 고른다. **null = textstore floor** — zero-config 기본이고,
  미할당 DBConn 은 기존 동작(공유 DB 청킹)이 불변이다.
- **origin 이 자기 destination 을 self-describe(2축).** 각 origin 은 `storage_backend`(type 문자열:
  textstore/fs/s3, 0034 에서 승계) **+ 새 `storage_backend_id`(nullable FK → *어느* config 인스턴스; null =
  floor)** + `blob_key` 를 기록한다. read/delete/migration 은 `storage_backend_id` 로 destination config 를
  재해석해 바이트를 찾는다 — DBConn 의 현재 config 가 바뀌어도 옛 origin 은 자기가 기록한 config 로 계속
  읽힌다(silent stranding 불가, 0034 의 self-describing 원칙 계승·강화).
- **해석: config → BlobStore 인스턴스.** `BlobStoreFactory` 가 config 를 `FsBlobStore`/`S3BlobStore`
  인스턴스로 해석한다. textstore floor 는 singleton. **전역 "active backend" 개념은 없다** — 신규 origin 의
  destination 은 그 origin 을 낳는 DBConn 의 `ek_storage_backend_id` 로 국소 결정된다.
- **유효성 검증은 config 저장 시점.** fs root 쓰기가능 / s3 필수 파라미터 검증이 기동 시점(0034)에서
  **config-save 시점**으로 이동한다 — 잘못된 destination 은 저장에서 거부되고, 앱 기동은 저장처 설정과
  무관하게 성립한다.
- **CRUD.** TUI `/ek-origin-storage` + web admin(quvi `/ek-storage-backends` 로 위임, master 게이트).
  DBConn 바인딩은 `/db` 의 EK Storage 필드, 또는 `/ek-origin-storage` config detail 의 **"현재 DB에 연동"**
  액션(현재 활성 연결의 FK 만 바꾸는 `DBConnectionService.setEkStorageBackend` 전용 경로)으로 설정.
- **일괄 이전은 config id 를 target 으로.** `POST /external-knowledge/blob/migrate` 는 backend *이름*이 아니라
  **config id(`targetStorageBackendId`, null=floor)** 를 target 으로 받는다(복사→read-back 검증→per-origin
  repoint, 온라인·멱등·fail-soft — 0034 승계). `/blob/status` 는 더 이상 전역 `activeBackend` 를 보고하지
  않는다(그런 게 없으므로).
- **배포 전역 yml 제거.** `quvi.ek.blob-store.*`(및 `QUVI_EK_BLOB_STORE_*` env)를 **삭제**한다.
- **참조무결성은 app 소유.** 두 FK(`db_connections.ek_storage_backend_id`, `external_knowledge_origin.
  storage_backend_id`)는 `context="with-fk"`·NO ACTION(`CLAUDE.md`). config 삭제는 그것을 참조하는
  connection·origin 이 하나라도 있으면 **app 이 거부**한다 — DB `ON DELETE CASCADE`/JPA 그래프 cascade 에
  기대지 않는다. Liquibase v1.12.5.

**버린 접근**: (a) 전역 토글 유지 + 도메인 오버라이드만 추가 — 두 개의 진실 원천(전역 default vs 도메인
override)이라 "이 origin 은 왜 여기?"가 시점·전역상태 의존으로 흐려진다. config 를 1급으로 두고 DBConn 이
직접 가리키게 하면 origin 의 destination 이 그 origin 이 기록한 config id 하나로 결정론적이다.
(b) origin 이 type(`storage_backend`)만 self-describe(config id 없이) — mixed-config(같은 fs type 인데
서로 다른 root)일 때 어느 인스턴스인지 못 짚어 stranding. config id 를 함께 기록해야 재해석이 정확하다.

## 3. 근거 / Why

- **granularity 를 배포→DBConn 으로.** 0034 는 "fs/s3 는 운영 축이다"까지 옳게 봤지만 그 축의 *단위* 를
  배포 전역으로 뒀다. 실제 운영은 도메인마다 저장 정책이 갈린다(사내 s3 / 공유 NAS / floor). 부등호를
  뒤집은 요인은 "한 배포 = 한 저장 정책" 가정이 실제 멀티-도메인 배포에서 깨진 것.
- **floor 를 unassigned 기본으로 두어 0034 의 zero-config 성질 보존.** `ek_storage_backend_id=null` =
  textstore floor 라, 아무 config 없는 배포·미할당 DBConn 은 여전히 추가 인프라 0 으로 동작하고 기존 배포
  동작이 불변이다. 0034 의 "floor 가 air-gap·소규모를 보장"을 그대로 이어받는다.
- **self-describing 2축이 online·mixed-config 를 안전하게.** 0034 는 `storage_backend`(type) 하나로
  전역-토글 mixed-state 를 지탱했다. destination 이 이제 여러 config 인스턴스로 갈리므로(같은 type 도 여러
  개), origin 이 *어느 config* 인지(`storage_backend_id`)까지 기록해야 재해석이 정확하다. 이 한 컬럼이
  "config 를 바꿔도 옛 origin 안 깨짐"을 config-단위로 확장한다.
- **validation-at-save 가 기동을 저장처와 분리.** 저장처는 이제 런타임 admin 데이터라, 그 유효성은 데이터
  쓰기 시점에 검증하는 게 자연스럽다. 기동 fail-closed(0034)는 저장처를 배포 config 로 봤을 때의 산물이었다.
- **app-owned 참조무결성은 벤더중립·배포별 FK 토글 규약과 정합.** DB FK cascade 금지라 config↔
  connection/origin 관계도 app 이 정리·검증한다. no-fk 배포에서도 삭제 거부 로직이 app 에 있어 동작한다.

## 4. 함의 / Consequences

- **`knowledge.md` (I26)** — 정본. I26 을 "배포 운영 config 축"에서 "DBConn별 admin 관리 config"로
  개정: destination config table + 두 FK, textstore floor unassigned 기본, origin 의 `storage_backend` +
  `storage_backend_id` 2축 self-describe, validation-at-save, yml 제거, app-owned 참조무결성. HA·dual-write·
  백업 sub-invariant 은 config-단위로 재해석(0034 계약 승계).
- **`deployment.md`** — `quvi.ek.blob-store.*`·`QUVI_EK_BLOB_STORE_*` env 문서 제거; destination 은 TUI
  `/ek-origin-storage` · web admin 으로 설정. per-config backup/restore(fs → DB 덤프 + fs-root 스냅샷 동시점 /
  s3 → DB 덤프 + object store / floor → 단일 DB 덤프). **legacy-migration 주의**: 옛 yml 로 fs/s3 를 돌던
  배포는 destination 을 config 로 재생성하고 기존 origin 을 re-home(`POST /external-knowledge/blob/migrate`)
  해야 한다 — 안 그러면 그 origin(기록된 `storage_backend=fs/s3`, `storage_backend_id=null`)이 floor 로
  해석돼 바이트를 못 찾는다.
- **ADR `0034-ek-origin-body-blob-substrate`** — 이 ADR 이 0034 의 **backend-선택 메커니즘(배포 전역 yml
  토글 = "한 배포가 backend 하나")을 대체**한다. 0034 의 나머지(BlobStore 추상화, binding 3종, self-describing
  원칙, s3=stdlib SigV4·단일 egress, dual-write write-blob-then-commit, HA 공유 불변)는 유지·확장된다.
- **`federation.md` I25 · ADR `0021-ek-scale-out-coherence`** — HA 공유 불변은 이제 config 단위로 성립
  (각 fs/s3 config 가 공유 substrate 여야). blob substrate 가 재구체화 seed read-source 인 성질은 불변.

## 5. 의도된 비대칭 / 예외

- **origin 은 destination 을 2축(`storage_backend` type + `storage_backend_id` config)으로 기록하지만
  DBConnection 은 1축(`ek_storage_backend_id` config)만 기록한다.** DBConn 은 *신규* origin 의 저장처만
  가리키면 되고(현재 정책), origin 은 *이미 어디 사는가*(과거 config 포함, 그 사이 DBConn 이 config 를 바꿔도)
  를 스스로 정확히 알아야 하므로 config id 를 못 잃는다. type 문자열은 config id 없이도(floor/legacy) 어느
  binding 인지 빠르게 아는 안전판.
- **`storage_backend_id=null` 은 두 가지를 뜻하고 둘 다 floor 로 수렴한다** — (i) zero-config 기본(config
  미할당), (ii) legacy/back-compat(0034 시절 기록된 origin). 둘 다 textstore floor 로 해석된다. 다만 옛 yml
  fs/s3 배포에서 넘어온 origin 은 `storage_backend=fs/s3`인데 `storage_backend_id=null`이라 floor 로 오해석될
  수 있다 — 그래서 §4 의 re-home 주의가 필요하다(이건 의도된 비대칭이 아니라 migration 책임).

## Appendix

### Changelog
- **2026-07-01** — 신규 작성. ADR 0034 의 backend-선택 메커니즘(배포 전역 yml 토글)을 DBConn별 admin config
  로 대체·확장. config table(`quvi_ek_storage_backend`) + 두 FK, floor unassigned 기본, origin 2축
  self-describe, validation-at-save, yml 제거, app-owned 참조무결성(Liquibase v1.12.5).
