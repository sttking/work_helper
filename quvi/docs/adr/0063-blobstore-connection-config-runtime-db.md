# 0063. BlobStore 연결 정보 — 배포 env → 런타임 DB config (serving/connection 분리) — Decision Record

> ⚠️ **Partially superseded by ADR [`0116`](0116-ek-parsing-and-ingestion-move-into-quvi.md)** (2026-08-25) — engine 수신 축이 소멸했다. §2 의 push/동봉 서술은 기록으로만 읽는다.
> Date: 2026-07-30
> 영향 도메인: deployment, knowledge(참조), secret_at_rest(참조)
> 관계: ADR `0047-model-artifact-off-db-object-store-seaweedfs` §2 "배포별 config 는 packaging 이 주입한다" 를
> **부분 대체**. ADR `0037-ek-custody-textstore-floor-and-source-connections` 의 "원천 연결은 런타임 DB
> 데이터" 원칙을 custody 축으로 확장.

## 1. 맥락 / Context

ADR 0047 이 공유 object store 를 도입하면서 그 접속 정보를 배포 프로퍼티 한 벌
(`quvi.blob-store.*` ← `QUVI_BLOB_STORE_*`)로 두었다. 그 결과 오늘 quvi 의 연결 관리 표면이 갈려 있다:

| 대상 | 저장처 | 런타임 편집 |
|---|---|---|
| 분석 대상 DB (`DbConnection`) | DB | ✅ `/db` |
| MCP 서버 (`McpServer`) | DB | ✅ `/mcp` |
| EK 원천 — Google (`EkSourceConnection`) | DB | ✅ `/origin-conn` |
| EK 원천 — S3/FS (`EkFileSource`) | DB | ✅ `/origin-conn` |
| **BlobStore** | **env** | **❌ 재기동** |

BlobStore 만 예외다. `BlobCommand` 는 이 예외를 자백하며 편집 액션이 아예 없고
(`BlobStoreConnectivityTester` 도 "미저장 편집값 테스트" 가 없는 유일한 tester 다), `BlobStoreConfig`
는 `BlobStore` 를 기동 시 싱글턴으로 확정해 자격 하나를 갈아끼우는 것조차 재기동을 요구한다.

세 가지가 이 예외를 지탱할 수 없게 만들었다.

1. **이미 같은 판단을 반대로 내린 적이 있다.** ADR 0036 은 폐기 사유 3번으로 *"유효성 검증이 기동
   시점 — 저장처 설정을 바꾸려면 재기동이 필요"* 를 들었고, ADR 0037 은 §2 마지막 bullet 에서
   *"yml source props 은퇴 — 원천 연결은 이제 런타임 DB 데이터다"* 로 S3/FS 좌표를 통째로 DB 로 옮겼다.
   BlobStore 는 그 결론을 적용받지 않은 채 남았을 뿐이지, 다른 판단을 거친 적이 없다.

2. **엔터프라이즈 배포에서 자격은 회전한다.** 고객사 S3 의 accessKey/secretKey 교체는 정기 작업인데
   지금은 그때마다 앱 재기동을 요구한다. 그리고 **자격 회전에는 이 결정을 미루게 했던 위험이 없다** —
   endpoint/bucket 이 그대로면 이미 써 놓은 blob 은 한 개도 움직이지 않는다.

3. **serving 과 connection 이 섞여 있다.** `weed/s3_config.json`(SeaweedFS 가 인정하는 자격)과
   `QUVI_BLOB_STORE_S3_ACCESS_KEY/SECRET_KEY`(quvi 가 보내는 자격)가 손으로 맞춰진 **같은 값 두 벌**이다.
   전자는 weed 를 *어떻게 띄우나*(compose 생애주기)이고 후자는 *거기에 어떻게 붙나*(운영 데이터)인데,
   둘이 같은 `.env` 에 산다.

## 2. 결정 / Decision

**BlobStore 의 *연결* 정보를 런타임 DB config 로 옮긴다. *serving* 정보는 env/compose 에 남긴다.**

- **축을 둘로 가른다.**
  - *serving*(env/compose 유지) — `SEAWEEDFS_TAG`·`WEED_CONTAINER`·`QUVI_WEED_S3_CONFIG`·`weed-data`
    볼륨·`command` 플래그. weed 컨테이너를 어떻게 띄우는가. compose 생애주기에 묶이는 게 맞다.
  - *connection*(DB 로 이관) — `backend`·s3 `endpoint`/`region`/`bucket`/`prefix`/`pathStyle`/
    `accessKey`/`secretKey`·fs `baseDir`. 거기에 어떻게 붙는가. 운영 데이터다.

- **단일 행 config entity.** `BlobStoreConfig`(table `quvi_blob_store_config`) — **배포당 한 행**이다.
  `EkFileSource` 처럼 N 개 명명된 연결이 아니다. BlobStore 는 ADR 0047 이 확정한 배포-싱글턴이고,
  "이 배포가 blob 을 어디에 쓰는가" 는 하나뿐이다. secret 은 `DbSecretConverter` at-rest 암호화
  (ADR 0024, `EkFileSource.s3SecretKey`·`DbConnection.dbUserPw` 와 동형).

- **compose 에서 `QUVI_BLOB_STORE_*` 를 걷어낸다.** `/db` 가 그렇듯 앱이 관리하는 연결은 배포 파일에
  적지 않는다. 코드의 해석 순서(DB → env)는 남기지만 — 호스트에서 jar 를 직접 띄우는 형상은 프로세스
  env 를 쓴다 — **컨테이너 배포에는 env floor 가 없다**. 미설정 배포는 store 비활성(fail-soft)이고
  `/blob` 에서 1회 설정한다. `BlobStoreProperties` 는 남되 이제 *기본값*이지 *정본*이 아니다.

- **`BlobStore` 는 기동-시 확정에서 요청-시 해석으로 바꾼다.** `BlobStoreCoordinateResolver` 가
  (DB → env) 순으로 좌표를 해석하고, `ResolvingBlobStore` 가 좌표가 바뀔 때만 delegate 어댑터
  (`S3BlobStore`/`FsBlobStore`)를 다시 만든다. 좌표 동일 시 재생성하지 않는다.

- **engine 은 좌표를 요청에 동봉받는다 — engine→quvi 조회 seam 을 만들지 않는다.** engine 은 DB 를
  읽지 못하므로(드라이버 자체가 없다) 좌표를 스스로 알 길이 없다. store 를 만지는 4개 요청
  (`/duckdb/publish`·`pull`·`materialize`·`catalog_pull`)에 `blob_store` 를 실어 보내고, 라우터가
  맨 위에서 `set_override` 한 번을 호출한다 — 그 아래 `store_registry`·`ingest_service`·
  `catalog_service` 는 좌표를 모른 채 그대로 둔다. `/blob` 저장 시엔 `POST /blobstore/config` 로
  즉시 밀어 다음 store 요청까지 기다리지 않는다.
  - **동봉이 engine 재기동 문제를 구조적으로 없앤다.** engine 은 `supervisord` 의
    `autorestart=true` 로 quvi 와 독립적으로 재시작하는데(메모리 압박 시 `oom_score_adj=+1000` 으로
    **먼저 죽도록 설계**돼 있어 드문 경로가 아니다), push-only 였다면 그 뒤 재push 계기가 quvi 재기동과
    `/blob` 저장뿐이라 store 경로가 조용히 no-op 로 남는다. 동봉하면 재기동 직후 첫 요청이 좌표를
    다시 실어 온다 — 하트비트도 재push 스케줄러도 필요 없다.
  - **좌표는 `dataset_id`·`gen` 과 같은 취급이다.** engine 은 세대도 경로도 스스로 정하지 않고 전부
    호출자에게 받는다(`publish_dataset(dataset_id, db_connection_id, gen)`). 좌표만 "미리 말해준 걸
    기억" 하는 방식이었던 것이 예외였고, 이 결정은 그 예외를 없애 나머지 인자와 취급을 맞춘다.
  - **revision 으로 단조 채택한다.** 동봉 좌표는 순서가 보장되지 않아, `/blob` 저장 직후 그 전에
    출발한 in-flight 요청이 옛 좌표를 싣고 도착하면 방금 바꾼 값을 되돌린다. `revision`(DB
    `updated_at` epoch millis, env floor 는 0)이 더 낮으면 버린다.
  - **wire DTO 는 전 필드를 느슨한 타입으로 둔다.** 검증에 걸리면 FastAPI 422 의 `detail[].input` 에
    문제된 값이 실려 나가고 그 응답 body 가 quvi 예외에 담긴다 — secret 이 로그로 새는 유일한
    경로라 애초에 검증이 실패할 여지를 없앤다. (전송 자체는 loopback 전용이고, engine 미들웨어와
    `EngineHttpClient` 는 요청 body 를 로그에 남기지 않는다.)

- **좌표 재바인딩은 앱이 추적하지 않는다.** endpoint/bucket 을 바꾸면 이미 써 놓은 blob 은 새 좌표에
  없다. 이때 **저장 시점에 fail-loud 경고**만 띄우고, origin 별 "어느 store 인스턴스에 썼는가" 추적은
  **부활시키지 않는다**(ADR 0036 의 `storage_backend_id` 축). 좌표 변경 = "object store 를 이사했다"
  는 인프라 작업이고, 그때 버킷을 옮기는 것은 운영자의 일이다.

- **`/blob` 에 편집을 연다.** 다른 설정 커맨드와 동형 — 편집 + **미저장 편집값 연결 테스트**
  (`BlobStoreConnectivityTester` 의 유일한 비대칭 제거) + 저장. admin 게이트 유지.

**버린 접근**:
- **(a) 전부 env 유지 + 문서화.** 자격 회전이 재기동을 요구하는 문제가 그대로 남고, 이 repo 가 이미
  0037 에서 반대 결론을 낸 축과 계속 어긋난다.
- **(b) `EkFileSource` 에 weed 를 등록해 재사용.** 역할이 다르다 — `EkFileSource` 는 fetch-source
  (읽기)고 BlobStore 는 custody(PUT/DELETE 포함)다. quvi 가 자기가 쓴 origin body 를 자기가 외부
  원천으로 되읽는 루프가 되어 0037 의 EK-가-데이터레이크가-아님을 정면으로 위반한다. 재사용하는 것은
  **entity shape 과 at-rest 패턴**이지 행이 아니다.
- **(c) N 개 명명된 BlobStore 연결.** BlobStore 는 배포-싱글턴이라(0047) 다중 연결은 표현할 대상이
  없는 일반화다. ADR 0036 이 정확히 그 방향(per-DBConn destination)으로 갔다가 0037 에 폐기됐다.
- **(d) 자격만 DB, 좌표는 env 고정.** 고아 위험이 0 이라 안전하지만 serving/connection 분리를 절반만
  달성한다. 실배포가 아직 없어 마이그레이션 부담이 0 인 지금이 정공법의 비용이 가장 싼 시점이다.
- **(e) engine 이 quvi 에 좌표를 조회.** engine→quvi 호출 경로가 현재 **하나도 없다**(engine 은 순수
  서버). 그 방향을 새로 뚫는 비용이 동봉보다 크고, 부팅 순서 결합도 생긴다. 부속 모듈이 부모를
  호출해 자기 인자를 얻어오는 모양이라 §3 의 소유 관계와도 어긋난다.
- **(f) push 만 하고 재push 훅(하트비트)을 단다.** engine 재기동 창을 스케줄러로 메우는 방식인데,
  동봉이 같은 문제를 상태 없이 닫으므로 움직이는 부품만 늘린다.

## 3. 근거 / Why

- **부등호를 뒤집은 것은 "실배포 0" 이다.** 0047 이 packaging 주입을 고른 것은 store 를 처음 도입하며
  배포 형상을 단순하게 유지하려던 판단이었고, 그때는 옳았다. 지금 이 결정을 싸게 만드는 것은 **weed
  가 제대로 배포된 사이트도, 고객 s3 를 연결한 사이트도 아직 없다**는 사실이다 — 마이그레이션 대상이
  0 이라 "기존 blob 이 고아가 된다" 는 이 이관의 최대 비용이 지금은 존재하지 않는다. 배포가 붙은 뒤에
  같은 결정을 하려면 데이터 이관이 딸려온다.

- **"연결은 런타임 데이터" 는 이 repo 가 이미 고른 방향이다.** DbConnection·McpServer·
  EkSourceConnection·EkFileSource 넷이 전부 그쪽에 있다. BlobStore 만 env 인 것은 결정이 아니라 누락에
  가깝고, 그래서 이 ADR 은 새 방향을 여는 게 아니라 **적용 범위를 맞추는** 결정이다.

- **serving/connection 분리가 자격 중복을 없앤다.** 지금은 같은 자격 한 쌍이 `weed/s3_config.json`
  (서버측 identity)과 env(클라이언트측)에 두 벌 있고 손으로 동기화된다. 클라이언트측을 DB 로 빼면
  회전 시 만지는 곳이 "weed 의 identity 파일 + `/blob` 한 화면" 으로 정리된다 — 여전히 두 곳이지만
  한쪽은 인프라, 한쪽은 운영으로 **성격이 갈려서** 섞이지 않는다.

- **동봉이 push 보다 나은 것은 engine 이 부속 모듈이기 때문이다.** engine 은 독립 서비스가 아니라
  quvi 컨테이너 안의 Python 프로세스다(ADR 0049). 부속 모듈은 설정을 소유하지 않고 호출자에게 받는다 —
  engine 이 이미 `dataset_id`·`gen`·경로를 전부 그렇게 받고 있으므로, 좌표만 자기 상태로 들고 있던
  것이 어긋난 지점이었다. 동봉하면 "권위는 quvi" 가 기동 시 1회가 아니라 **요청마다** 성립하고,
  상태 동기화라는 문제 자체가 사라진다.
- **`replace_pool` 과 같은 부류로 보지 않는다.** 둘 다 quvi 가 engine 에 상태를 미는 모양이지만,
  pool 은 재전송 비용이 큰 **대량 데이터**이고 소실되면 판정 근거가 없어져 게이트가 조용히 열린다
  (안전 문제, spec Q-017·Q-025 계약 미결). 좌표는 **작은 설정값**이라 매 요청에 실어도 부담이 없고
  소실되면 store 가 fail-soft 로 강등될 뿐이다. 비용 구조가 다르므로 해법도 다르게 간다.

- **compose 에 좌표를 남기면 이 결정이 반만 선다.** 주석으로 "여기가 정본 아님" 을 붙여도 8줄의
  생김새가 반대로 말하고, 특히 `ACCESS_KEY`/`SECRET_KEY` 기본값은 §1-3 이 없애려던 자격 중복을
  그대로 남긴다. 기준은 `/db` 다 — 분석 대상 DB 좌표를 `.env` 에 두지 않듯 store 좌표도 두지 않는다.
  잃는 것은 `--profile with-blobstore` 직후 번들 weed 에 자동으로 붙던 dev 편의뿐이고, store 소비는
  fail-soft 라 미설정이 장애가 아니다.

- **재바인딩을 추적하지 않는 것이 0037 과 정합한다.** origin 별 store 인스턴스 추적은 ADR 0036 이
  만들고 0037 이 "운영 표면 과다" 로 지운 바로 그 기계다. 되살리면 백업 정합·migration·config 참조무결성이
  전부 따라 돌아온다. 좌표 변경의 빈도(배포당 사실상 0~1 회)와 그 표면의 상시 비용을 견주면 **경고 +
  운영 절차**가 맞는 지점이다.

## 4. 함의 / Consequences

- **`deployment.md`** — §다중 인스턴스 파일 상태의 *"store 좌표 선언은 `QUVI_BLOB_STORE_*` 한 벌뿐"*
  절을 개정한다: 좌표 정본은 **DB `quvi_blob_store_config` 단일 행**, `QUVI_BLOB_STORE_*` 는
  **부트스트랩 기본값**. weed serving 값(`QUVI_WEED_S3_CONFIG` 등)은 불변. 자격 회전 절차(`/blob` 편집
  + weed identity 파일)와 좌표 변경 시 blob 이관이 운영자 책임이라는 점을 명시.
- **`secret_at_rest.md`** — 보호 대상 비밀에 `quvi_blob_store_config.s3_secret_key` 추가.
  매체 tier 는 DB 라 `db_user_pw`·`EkFileSource.s3_secret_key` 와 동일 취급(§4 결정표).
- **`knowledge.md`** — invariant 변화 없음. custody substrate 는 여전히 공유 object store 고,
  *그 좌표를 어디서 읽는가* 만 바뀐다. I25/I26 불변.
- **ADR `0047`** — §2 "배포별 config 는 packaging 이 주입한다" **부분 대체**(연결 축 한정).
  store 자체의 존재·tenant·tier 판단은 전부 유효.
- **ADR `0037`** — 확장 관계. "원천 연결은 런타임 DB 데이터" 를 custody 축에도 적용. §2 의 fetch-source
  분리는 그대로 유지된다(BlobStore ≠ `EkFileSource`, 위 버린 접근 (b)).
- **Liquibase** — `v2.6.3/001-create-blob-store-config.xml`.
- **engine** — store 를 만지는 4개 요청(`/duckdb/publish`·`pull`·`materialize`·`catalog_pull`)에
  `blob_store` 필드 추가 + 라우터 진입에서 `set_override`. `POST /blobstore/config`(즉시 반영)·
  `GET`(진단) 신설. 레거시 `S3_*` fallback 은 그대로(맨 아래).

## 5. 의도된 비대칭 / 예외

- **BlobStore 만 단일 행 config 다.** 다른 연결 entity 는 전부 N 행 + 이름 + 스코프를 갖는다.
  BlobStore 는 배포-싱글턴이라 이름도 스코프도 표현할 대상이 없다 — "왜 얘만 `name` 이 없나" 는
  누락이 아니라 cardinality 차이다.
- **코드에는 env 해석 경로가 있는데 compose 는 아무것도 넘기지 않는다.** 죽은 코드가 아니라 호스트에서
  jar 를 직접 띄우는 형상의 경로다(`.env` 를 source 하는 `quvi/run.sh`). 컨테이너 배포에선 DB 가 유일하다.
- ~~**좌표만 매 요청에 실린다.**~~ **소멸(2026-08-25)** — 이 비대칭은 engine 이 store 를 읽었기
  때문에 있었다. EK 가 quvi 로 오면서(ADR 0116) engine 안에 store 독자가 0 이 됐고, 좌표를 실어
  보내는 축 자체가 없어졌다(ADR 0117).
- **좌표를 바꿔도 앱이 아무것도 옮겨주지 않는다.** 다른 config 편집은 저장하면 그걸로 끝인데 여기만
  운영자 후속 작업(버킷 이관)을 전제한다. 저장 시 경고가 그 비대칭의 유일한 표지다.

## Appendix

### Changelog
- **2026-07-30** — 신규 작성. BlobStore 연결 정보를 env → DB 단일 행 config 로 이관하고 env 를
  부트스트랩 floor 로 강등. serving/connection 축 분리. engine 은 push 로 좌표 수신.
- **2026-08-25** — **engine 수신 축 소멸.** `POST/GET /blobstore/config` 라우터·engine 쪽 store
  클라이언트·quvi `BlobStoreConfigEngineClient` 와 기동 push 를 삭제. 좌표를 읽는 프로세스가 quvi
  하나가 되면서 §2 의 "engine 은 push 로 좌표 수신" 과 §5 의 동봉 비대칭이 성립하지 않는다.
  **결정 자체(연결 정보는 런타임 DB 단일 행)는 그대로다** — 사라진 것은 그 좌표의 두 번째 독자다.
  근거: ADR 0116(EK 파싱·적재 quvi 이관) · ADR 0117(engine 폐지).
