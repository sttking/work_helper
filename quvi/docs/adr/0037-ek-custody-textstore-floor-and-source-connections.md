# 0037. EK origin custody 를 text_store floor 로 좁히고 storage backend 를 외부 fetch-source 연결로 전환 — Decision Record

> ⚠️ **Partially superseded by ADR [`0047`](0047-model-artifact-off-db-object-store-seaweedfs.md)** (2026-07-16) — §2 첫 bullet **"custody = text_store floor(업로드 origin 전용)"** 가 공유 object store 로 이전됨(EK 업로드 origin body substrate 변경). 나머지 — **reference-only 외부 live-mirror origin · source-agnostic fetch-source 연결(`EkFileSource`/`EkSourceConnection`) · app-owned 삭제 무결성 — 은 그대로 유효.** (전제 반전: 0037 은 "air-gap 에 공유 스토리지 없음" 을 전제로 text_store 를 골랐으나, 0047 이 번들 SeaweedFS 로 공유 store 를 들이며 그 전제가 사라짐. "EK 는 데이터레이크 아님" 철학은 0047 도 유지 — 담는 범위 불변, substrate 만 이전.)
> ⚠️ **Partially superseded by ADR [`0071`](0071-ek-origin-connection-admin-tab-retirement.md)** (2026-08-04) — §2 "연결은 source-agnostic 하게 관리한다" 의 **admin web 탭 "Origin 연결" 축만** 은퇴하고, 연결 편집 창구를 콘솔 `/origin-conn` 하나로 고정. 레지스트리·`EkFileSource` 전환·app-owned 삭제 무결성·yml 은퇴는 그대로 유효. (그 탭은 옛 custody 화면의 용도 전환으로 상속된 것이고, `tui.md` §4 "슬래시 단일 창구" 의 예외로 선언된 적이 없었다.)
> Date: 2026-07-01
> 영향 도메인: docs/spec/knowledge.md (I26·I27), docs/deployment.md
> 관계: ADR `0034-ek-origin-body-blob-substrate`(backend-선택 + fs/s3 custody bindings) 와
> ADR `0036-ek-storage-destination-per-dbconn-config`(per-DBConn custody config) 를 **supersede**.
> 업로드 origin homeless 문제·외부 원천 편입 결정 위에 얹힘.

## 1. 맥락 / Context

ADR 0034·0036 은 EK 업로드 origin body 의 custody 를 pluggable warehouse 로 열었다 — `BlobStore` 추상화 +
`textstore`/`fs`/`s3` binding, 그리고 0036 에서 그 destination 을 DBConn별 admin config(`EkStorageBackend` +
`DbConnection.ek_storage_backend_id`)로 고르게 했다. 두 가지가 이 방향과 충돌했다:

1. **custody warehouse 가 "EK 는 데이터 레이크가 아니다" 철학과 충돌.** EK 는 *정제 지식 카탈로그* 이지
   임의 파일 저장소가 아니다. origin body 를 fs/s3 warehouse 로 빼는 것은 EK 에 범용 blob 저장소를 심는
   셈이고, custody warehouse 는 백업 정합(DB 덤프 + destination 스냅샷 동시점)·HA 공유 계약·config CRUD·
   migration·SigV4 egress 등 운영 표면을 크게 늘렸다. 정작 origin body 는 정제·재구체화의 seed 로만 필요하고
   그 양은 관리 가능한데, base64 tier 하나를 여러 substrate 로 부풀린 셈이었다.

2. **외부 origin 이 몰래 내부로 복사되고 있었다.** 외부 live-mirror origin(Google Sheet·S3·FS)은 canonical
   이 외부 원천인데, `inspect` 경로가 그 body 를 잘못 `persistBody` 로 내부에 한 벌 복사하고
   있었다 — 이중 진실원천이라 stale·ACL 누출·구조 납작화를 부르는 정확히 그 안티패턴이다. 재구체화도 내부 raw 스냅샷 seed 를 읽어 origin 의 reference-only 성질을 깼다.

3. **옛 "storage backend" config 는 이름과 달리 fetch 를 못 했다.** 실제로 필요해진 축은 *body 를 어디에
   custody 할까* 가 아니라 *S3/FS 원천에서 어떻게 읽어올까*(연결·자격증명·위치) 였다. S3/FS 원천은 배포
   전역 yml 단일 config(`quvi.ek.s3-source.*`·`quvi.ek.fs-source.roots`)라 배포당 하나뿐이고 런타임 관리가
   안 됐다.

## 2. 결정 / Decision

custody warehouse 를 제거하고, custody 를 text_store floor 로 좁히며, 옛 storage-backend config 를 외부
fetch-source 연결로 repurpose(전환) 한다.

- **custody = text_store floor 하나뿐, UPLOAD origin 전용.** 업로드 origin 의 raw body 는 공유 DB
  `quvi_text_store`(entity type `EXTERNAL_KNOWLEDGE_ORIGIN`)에만 산다 — 바이너리는 base64 로 인코딩해
  `VARCHAR(4000)` × seq 로 분할(`TextStoreService`, `CLAUDE.md` Long text/binary 규약). fs/s3 custody
  warehouse, DBConn별 custody config, 전역 active backend 는 없다.
- **fs/s3 custody 기계 전면 제거.** `BlobStore`/`BlobStoreFactory`/`FsBlobStore`/`S3BlobStore`/
  `TextStoreBlobStore`, `ExternalKnowledgeBlobMigrationService` + `POST /external-knowledge/blob/{migrate,
  status}`, TUI `/ek-origin-storage`, custody 역할의 `EkStorageBackend`, `DbConnection.ek_storage_backend_id`
  FK, `ExternalKnowledgeOrigin.storage_backend_id` FK, 배포 전역 yml `quvi.ek.blob-store.*` 를 삭제한다.
- **외부 live-mirror origin 은 reference-only.** Google Sheet·S3·FS origin 은 body 를 내부에 복사하지
  않는다(종전 `inspect` 의 잘못된 `persistBody` 호출 제거). canonical 은 외부 원천이고, DuckDB 캐시
  재구체화는 내부 raw 스냅샷 seed 가 아니라 원천에서 **re-fetch(`OriginSource.fetch`)** 한다. 내부 custody
  (text_store floor)는 UPLOAD origin 에만.
- **옛 storage-backend config → 외부 fetch-source 연결로 전환.** S3/FS 원천을 배포 전역 yml
  (`quvi.ek.s3-source.*`·`quvi.ek.fs-source.roots`)에서 **DB 관리 연결 entity `EkFileSource`**
  (table `quvi_ek_file_source`: `{name, source_type(fs|s3), fs_root_dir, s3 endpoint/region/bucket/prefix/
  pathStyle/accessKey/secretKey, db_connection_id(nullable scope), status}`)로 옮긴다. s3 자격증명은 at-rest
  로 `DbSecretConverter` 암호화. Google 연결은 종전대로 `EkSourceConnection`(OAuth 뷰어).
- **연결은 source-agnostic 하게 관리한다.** Google·S3·FS 세 종류 연결 모두 `OriginAdmissionProvider.
  connections()` 레지스트리 + admin web 탭 **"Origin 연결"** 및 TUI **`/origin-conn`**(list + add + delete)로
  통합 관리한다(동일 서비스 계층 — web=REST 위임, TUI=in-process 직접 호출).
  origin sourceRef 는 자기 원천 연결을 가리키는 `connectionId` 를 실는다(예 `GoogleSheetRef.connectionId`).
- **연결 삭제는 app 소유 참조무결성.** 그 연결을 참조하는 origin 이 하나라도 있으면 app 이 삭제를 거부한다
  — DB `ON DELETE CASCADE`/JPA 그래프 cascade 에 기대지 않는다(`CLAUDE.md`).
- **yml source props 은퇴.** `quvi.ek.s3-source.*`·`quvi.ek.fs-source.roots`(및 대응 env)를 삭제한다 —
  원천 연결은 이제 런타임 DB 데이터다.

**버린 접근**: (a) custody warehouse 를 남기되 외부 origin persistBody 만 끄기 — warehouse 자체가
EK-not-a-data-lake 위반이라 운영 표면이 그대로 남는다. (b) S3/FS 원천을 yml 로 유지하고 Google 만 DB 연결로
— source-agnostic 관리 표면을 못 만들어 "연결" 개념이 원천마다 갈리고 배포당 하나 제약이 남는다.

## 3. 근거 / Why

- **EK 는 데이터 레이크가 아니다.** custody warehouse 는 EK 를 범용 blob 저장소로 확장했다. 업로드 origin
  body 는 재구체화 seed 로만 필요하고 관리 가능한 양이라, 벤더중립 text_store floor 하나로 통일하는 게 최소
  표면이다 — 백업이 DB 덤프 1개로 닫히고 HA 공유 계약이 자동 충족된다.
- **reference-only 가 외부 canonical 을 지킨다.** 외부 origin 을 내부에 복사하면 이중 진실원천이 되어
  stale·ACL 누출을 부른다. 재구체화를 원천 re-fetch 로 두면 quvi 는 파생 cache(DuckDB)만
  들고 canonical 은 언제나 원천이다.
- **필요한 축은 custody 가 아니라 fetch-source 연결이었다.** 옛 storage-backend config 의 필드
  (endpoint/region/bucket/자격증명 등)는 그대로 *어디서 읽어올지* 를 기술한다 — 이름만 custody destination
  이었을 뿐이다. entity 를 fetch-source 로 repurpose 하면 그 필드가 자연스럽게 제 역할을 한다.
- **source-agnostic 관리가 원천 확장을 어댑터 1개로.** 연결을 하나의 레지스트리·하나의 admin 탭으로 묶으면
  I27 의 `OriginSource` seam(probe/fetch)과 정합해 Notion·Jira 등 새 원천도 연결 타입 + 어댑터 추가로 받는다.
- **app-owned 참조무결성은 벤더중립·배포별 FK 토글 규약과 정합.** DB FK cascade 금지라 연결↔origin
  관계도 app 이 정리·검증한다. no-fk 배포에서도 삭제 거부 로직이 app 에 있어 동작한다.

## 4. 함의 / Consequences

- **`knowledge.md` (I26·I27)** — 정본. I26 을 "DBConn별 custody config"에서 "text_store floor 하나뿐,
  UPLOAD 전용"으로 개정(fs/s3 custody·per-DBConn config·`EkStorageBackend` custody 역·blob-migrate·yml 제거).
  I27 에 reference-only(내부 body 사본 없음)·재구체화 = 원천 re-fetch, 그리고 DB 관리 source-agnostic 연결
  (`EkSourceConnection`/`EkFileSource`, "Origin 연결" 탭, sourceRef `connectionId`, app-owned 삭제 무결성)을 추가.
- **`deployment.md`** — `/ek-origin-storage`·custody storage-backend·blob-migrate·`quvi.ek.blob-store.*`·
  `quvi.ek.s3-source.*`·`quvi.ek.fs-source.*` yml 문서 제거. 외부 원천 연결(Google/S3/FS)은 admin "Origin 연결"
  탭 또는 TUI `/origin-conn` 에서 설정; 업로드 origin body 는 공유 DB text_store floor 에 산다(단일 DB 덤프 백업,
  별도 blob 스냅샷 없음).
- **ADR `0034`·`0036`** — 이 ADR 이 두 ADR 을 **supersede** 한다. 0034 의 backend-선택 + fs/s3 custody
  bindings, 0036 의 per-DBConn custody config 는 모두 폐기된다. 두 ADR 상단에 Superseded 표기.
- **Liquibase** — custody FK(`db_connections.ek_storage_backend_id`·`external_knowledge_origin.
  storage_backend_id`) drop, custody-역 `EkStorageBackend` 정리, 신규 `quvi_ek_file_source` table + origin
  sourceRef `connectionId` 컬럼. (버전은 changeset 작성 시 사용자 확인.)

## 5. 의도된 비대칭 / 예외

- **custody 는 UPLOAD origin 에만, 외부 live-mirror origin 은 custody 없음.** UPLOAD 는 원천이 없어 quvi 가
  body 를 떠안을 수밖에 없지만(text_store floor), 외부 origin 은 canonical 이 원천이라 내부 사본을 두지
  않는다(reference-only) — 같은 origin domain 안에서 custody 유무가 갈리는 의도된 비대칭이다.
- **연결은 fetch-source 지 custody destination 이 아니다.** 옛 `EkStorageBackend` 는 body 를 *어디에 둘지*
  였고 `EkFileSource` 는 body 를 *어디서 읽을지* 다 — 필드 모양이 비슷해 코드만 보면 헷갈릴 수 있으나 역할이
  반대다(repurpose = 전환).

## Appendix

### Changelog
- **2026-07-01** — 신규 작성. fs/s3 custody warehouse 전면 제거(ADR 0034·0036 supersede), custody =
  text_store floor 하나뿐(UPLOAD 전용), 외부 live-mirror origin reference-only + 재구체화 = 원천 re-fetch,
  옛 storage-backend config 를 DB 관리 외부 fetch-source 연결(`EkFileSource`/`EkSourceConnection`)로 전환·
  source-agnostic admin "Origin 연결" 탭(list/add/delete, app-owned 삭제 무결성), yml source props 은퇴.
