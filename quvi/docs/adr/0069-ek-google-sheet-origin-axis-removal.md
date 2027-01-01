# 0069. GOOGLE_SHEET origin 축 제거 — 표-API 원천 소멸에 따른 fetch 변이 단일화

> Date: 2026-08-03
> 영향 도메인: knowledge (I16·I27 개정 — fetch 변이 3→2, GATE③ 판정 위치 단일화), deployment(설정 키 이관). 관련: [[0026-external-origin-live-mirror-admission]](첫 어댑터 서술 대체), [[0035-google-oauth-token-broker]](→ 폐기), [[0037-ek-custody-textstore-floor-and-source-connections]](연결 레지스트리 서술 축소), [[0044-ek-connected-origin-document-admission]], [[0045-ek-unattended-lifecycle-poller-retire-audit]].

## 1. 맥락 / Context

`GOOGLE_SHEET` 는 [[0026-external-origin-live-mirror-admission]] 이 편입한 **첫 live-mirror 어댑터**였고,
그 뒤 S3·FS 가 같은 seam(`OriginSource` probe/fetch)으로 붙었다. 고객 요구로 만들었으나 그 요구가
다른 방향으로 해소돼 **실사용에 이르지 않았다** — 2026-08-03 시점 등록된 Google origin 이 0건이다.

문제는 미사용 코드가 남아 있다는 것이 아니라, **첫 어댑터가 seam 의 모양을 왜곡한 채로 굳었다**는 것이다:

- **신선도 엔진이 Google 이름을 달고 모든 소스를 돌렸다.** `GoogleSheetSyncService` 는 자기 주석이
  "모든 live-mirror 소스(GoogleSheet/S3/FS…)에 같은 판정을 적용한다"고 적을 만큼 source-agnostic 한데
  이름과 설정 키(`quvi.ek.google-sheet.refresh.*`)가 Google 이었다. S3 전용 배포에서 refresh 를 끄려면
  "google-sheet" 키를 꺼야 했다.
- **등록 경로가 둘이었다.** Google 만 `GoogleSheetSyncService.registerAndInspect` 로 rows→CSV→inspect
  전 과정을 복제했고, 별도인 유일한 이유는 connectionId 를 sourceRef 에 박는 단계 하나였다.
- **연결 저장소가 둘로 갈렸다.** `EkSourceConnection`(OAuth) ↔ `EkFileSource`(s3/fs). [[0037-ek-custody-textstore-floor-and-source-connections]]
  는 "단일 원천 연결 레지스트리"라고 적었지만 실제로는 테이블 2·서비스 2 를 화면에서만 병합했다.
- **그리고 rows 변이가 있었다.** 시트는 파일이 아니라 표 API 라 `OriginSource.fetch` 가
  `FetchedTable`(2D rows)을 실어야 했고, 그 변이의 checksum 좌표를 맞추려고 **S3/FS 의 `.csv` 도
  파싱→재직렬화**를 거쳤다(`CsvRows` + `SheetRowsCsvSerializer`). 즉 파일 원천이 표-API 원천의
  좌표계에 맞춰 우회하고 있었다.

## 2. 결정 / Decision

**`GOOGLE_SHEET` 를 origin 축에서 제거한다.** 시트가 필요하면 CSV/xlsx 로 내려 S3/FS 연결에 두는
워크플로로 대체한다 — 등록 이후 ingest 경로·좌표가 완전히 같으므로 등가다.

- **제거 범위**: `client/google/**`(broker·OAuth·Sheets API·auth 전략), `GoogleSheetSource`·
  `GoogleSheetRef`·`GoogleSheetAdmissionProvider`·`GoogleSheetConnectionService`·`EkConnectionStatusStore`,
  엔티티 `EkSourceConnection`·`EkOAuthState`(+리포지토리), quvi 컨트롤러 2개, web_quvi 컨트롤러 2개 +
  `QuviGoogleConnectionApiClient` + OAuth 콜백 permit 경로 + admin "Google 추가" 표면.
  스키마는 Liquibase `v2.6.6` 이 `quvi_ek_oauth_state`·`quvi_ek_source_connection`(+시퀀스)를 drop 한다.
- **그리고 rows 변이를 함께 소거한다(제거의 배당금).** 표-API 원천이 0이 되면 모든 원천이 파일이므로
  `FetchedTable`·`CsvRows`·`SheetRowsCsvSerializer` 가 존재 이유를 잃는다. `FetchedContent` 는
  **정형 파일 | 문서** 두 변이가 되고, **checksum 좌표는 언제나 원문 바이트** 하나가 된다.
- **따라서 GATE③(컬럼 변경 fail-closed)의 판정 위치가 engine 단일이 된다.** quvi 가 CSV 헤더를 직접
  구하던 경로가 사라져, 이미 xlsx 용으로 만들어둔 `X-Expected-Columns` 경로 하나로 수렴한다.
  quvi 의 `normalizeColumnsLikeEngine`(engine 정규화의 자바 미러)도 함께 사라진다.
- **연결 엔티티 병합은 하지 않는다** — 병합할 상대가 사라졌다. `EkFileSource` 하나가 남는다.
  `quvi_ek_auto_ingest.source_kind` 컬럼은 저장된 행의 좌표라 유지하되 값은 `FILE_SOURCE` 하나다.
- **설정 키는 `quvi.ek.live-mirror.refresh.*` 로 옮기되 옛 키를 중첩 fallback 으로 남긴다**
  (`${quvi.ek.live-mirror.refresh.enabled:${quvi.ek.google-sheet.refresh.enabled:true}}`).
  `quvi.ek.broker.*` 는 소비자가 Google 토큰 교환기뿐이라 함께 제거한다.

## 3. 근거 / Why

**(a) 특별취급의 실체가 "어댑터의 정상 자유도" 뿐이었다.** 코드에서 Google 이 갈리는 지점을 전부
훑으면 셋으로 나뉘는데, 원천 고유로 남아야 할 것(자격증명 획득 방식·gone 판정·변경 토큰 강도)은
전부 어댑터 *안*에 있었다. 밖으로 새어나온 것(엔진 이름·설정 키·등록 경로·연결 레지스트리)은
전부 첫 어댑터가 남긴 흔적이지 소스의 성질이 아니었다. `range`(A1 범위)조차 seam
(`RegisterRequest.range`)에서 이미 generic 했고 파일 소스가 안 쓸 뿐이었다.

**(b) 제거가 통합보다 싸고 결과가 더 깨끗하다.** 통합(이름 정리 + 연결 seam 추상화 + 폴러 확장)은
Google 을 살려두는 대가로 추상화를 한 겹 더 얹는다. 제거는 그 추상화가 감쌀 대상 자체를 없애고,
덤으로 rows 변이까지 걷어낸다 — **후자는 통합으로는 얻을 수 없다**(시트가 남는 한 표-API 변이가
필요하다).

**(c) 되돌리는 비용이 낮다.** seam 이 그대로 남으므로 Google 이 다시 필요해지면 `OriginSource` +
`OriginAdmissionProvider` 구현 1쌍으로 붙는다 — 그게 이 seam 의 설계 목적이다(I27 편입 표면).
단 그때 만드는 어댑터는 **파일 변이로** 붙어야 한다(Drive 파일 다운로드), 표-API 변이를 되살리는
형태가 아니라.

**(d) 데이터 위험이 0이었다.** 등록된 Google origin 이 없어 마이그레이션·retire 절차가 필요 없었다.
이 조건이 아니었다면 순서가 달랐을 것이다 — §5 참조.

## 4. 함의 / Consequences

- **`knowledge.md`** — I27 의 편입 표면에서 Google 서술을 걷고, fetch 변이를 2개로 줄인다.
  "변이가 갈리는 곳은 파싱 주체 하나"라는 절이 **"정형 파싱은 언제나 engine"** 으로 단순해지고,
  checksum 좌표가 변이별 2종에서 원문 바이트 1종이 된다. GATE③ 의 "판정 위치는 두 곳, 기준은 한 곳"
  절은 **engine 단일 판정**으로 대체된다. I16 의 "quvi 는 정형 원문을 파싱하지 않는다"는 이제
  예외 없는 전칭이 된다.
- **`deployment.md`** — "Google Sheet EK — OAuth 토큰 교환 broker" 절(broker 운영 전제·OAuth 등록 전제
  포함) 전체 삭제. `QUVI_EK_BROKER_URL`·`QUVI_EK_BROKER_CREDENTIAL` 은 소비자가 사라져
  `docker-compose.yml`·`.env.example` 에서도 제거. `QUVI_EK_GOOGLE_REFRESH_*` →
  `QUVI_EK_LIVE_MIRROR_REFRESH_*`(옛 키는 fallback 으로 계속 유효) — 신선도 노브 표를 신설해 정리했다.
  ⚠️ 같은 문서의 "제거된 config" 경고가 `quvi.ek.fs-source.*` 를 통째로 무시하라고 읽혔는데, 죽은 것은
  *원천 위치*(`roots`)뿐이고 동작 노브는 살아 있다 — 이름이 같아 함께 무시되지 않도록 명시했다.
- **[[0035-google-oauth-token-broker]] → Status `폐기`.** 브로커 경유 토큰 교환의 유일 소비자가
  사라졌다. [[0026-external-origin-live-mirror-admission]]·[[0037-ek-custody-textstore-floor-and-source-connections]]·
  [[0044-ek-connected-origin-document-admission]]·[[0045-ek-unattended-lifecycle-poller-retire-audit]]
  본문은 고치지 않는다(append-only 서사) — 이 ADR 이 대체 관계를 선언한다.
- **워크스페이스** — `~/src/CLAUDE.md` (1) 표의 "Google Sheets/Drive 연동 = dev 전용" 행이 무효가
  된다(dev↔v3.0 비대칭 하나 소멸).
- **함께 고친 engine 결함** — CSV 적재가 `pd.read_csv` 기본값이라 **데이터 행이 헤더보다 넓으면
  pandas 가 첫 열을 인덱스로 삼아** 첫 열 값이 사라지고 나머지가 한 칸씩 밀려 담겼다.
  `index_col=False` 로 그 휴리스틱을 끈다. 이 결함은 업로드 CSV 에도 있었고 — S3/FS 의 `.csv` 만
  quvi 측 재직렬화가 우연히 가려주고 있었다 — rows 변이를 걷으면 드러나므로 선행 조건으로 닫는다.

## 5. 의도된 비대칭 / 예외

- **설정 키 fallback 이 코드에 남는다.** 옛 `quvi.ek.google-sheet.refresh.*` 를 읽는 `@Value` 중첩이
  Google 제거 후에도 유지된다 — 배포 서버의 compose/env 는 repo 커밋값과 다를 수 있어(`CLAUDE.md`)
  키만 옮기면 운영에서 **조용히 기본값으로 되돌아간다**. 이름이 어긋나 보이는 것은 의도다.
- **`EkAutoIngest.source_kind` 가 값 하나짜리 축으로 남는다.** 컬럼과 상수를 지우지 않는 이유는
  저장된 행의 좌표이기 때문이다. 분기는 사라졌고 컬럼만 남았다.
- **어댑터 부재는 조용하다 — 다음 축 제거 때의 함정.** `ensureFresh`·`checkLiveness` 는
  `originSourceRegistry.get()` 이 null 이면 **로그 없이 return** 한다. 그래서 어댑터를 먼저 지우고
  origin 이 남아 있으면 그 origin 은 refresh 도 retire 도 안 되고 **얼어붙은 옛 DuckDB 를 영원히
  서빙**한다. 이번엔 origin 이 0건이라 무해했으나, 다른 축을 제거할 때는 **origin 정리가 코드 제거보다
  먼저**여야 한다.

## Appendix

### Changelog
- **2026-08-03** — 신규 작성. 결정·구현 동시(코드 제거 + rows 변이 소거 + Liquibase `v2.6.6` + engine
  `index_col=False`).
