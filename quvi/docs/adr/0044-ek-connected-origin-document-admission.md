# 0044. 연결(외부 live-mirror) origin 이 문서(비정형)를 수용한다 — Decision Record

> Date: 2026-07-08
> 영향 도메인: knowledge.md (I27 확장, I16 명확화)

## 1. 맥락 / Context

EK 로 외부 원본을 들이는 네 경로 중 셋 — Google Sheet·S3·FS — 이 **연결(외부 live-mirror)** origin
이다. 원천이 quvi 밖에 살아 있고 quvi 는 파생 cache 만 들고 원천 변경을 lazy-pull 로 따라간다(I27,
reference-only, ADR 0037). Google Sheet 는 태생이 스프레드시트라 표(rows)지만, **S3·FS 는 임의 파일을
담을 수 있음에도 지금은 표(CSV)만 수용**한다:

- **발견(admission)**: `S3AdmissionProvider`·`FsAdmissionProvider` 가 `.csv` 가 아닌 객체를 후보에서
  제외한다 — 산문 문서(`.md`/`.pdf`/`.docx`)는 발견조차 안 된다.
- **읽기(fetch)**: `OriginSource.fetch()` 가 `FetchedTable`(rows)만 반환하고, S3/FS 어댑터는 무조건
  `CsvRows.parse` 로 표를 만든다.
- **등록(register)**: `LiveMirrorRegistrar` 가 rows→CSV 로 직렬화하고 이름에 `.csv` 를 강제해
  **무조건 구조화(I16 STRUCTURED) 갈래**로 라우팅한다.
- **재조회(inspectRegistered)**: "외부 origin 은 항상 구조화(DuckDB)" 라고 명시적으로 가정한다.

정작 정제 두뇌는 준비돼 있다 — `inspectDocument` 는 이미 외부 소스 origin 이면 body custody 를 건너뛰고
sourceRef 만 저장하는 reference-only 분기(`isExternalSource`)를 갖는다. **문서를 흘려보내기만 하면
처리되는데, 그 앞단 배관이 4겹으로 잘라둔 것**이다. I16 은 "확장자로 두 갈래 라우팅, 영구·런타임 모든
origin 에 동일 적용" 을 이미 규정하므로, 연결 경로가 문서를 못 받는 것은 invariant 위반에 가까운 배관
결손이다.

구동 use case 는 실재한다: 사내 제품 q-play 가 전처리한 산문 위키 문서를 S3 로 export 해 EK
를 대량-수집 dogfooding 고객으로 삼으려 한다. 위키 본문은 prose(DOCUMENT) 이므로 지금은 발견조차 안 된다.

이 결정은 연결 origin 무인 digest 라이프사이클의 **벽①(결정 B) — 문서를 나르도록 소스 seam 을 여는
순수 배관** 만 정착시킨다. 무인 자동 등록(벽②)·무인 저작(벽③)은 이 결정의 범위가 아니다(§5 참조).

## 2. 결정 / Decision

**연결(외부 live-mirror) origin 은 업로드 origin 과 동일한 확장자 집합을 수용하고, 비정형 origin 은
DOCUMENT 갈래로 라우팅되며, 그 라우팅은 live-mirror 재-fetch 에도 참여한다.** 구체적으로:

1. **수용 = 업로드와 동일.** S3/FS 발견은 `.csv` allowlist 를 버리고 업로드가 받는 확장자 전체를 후보로
   surface 한다. 정형/문서 구분은 새 판정을 두지 않고 **기존 확장자 라우팅(I16)을 그대로 재사용** 한다 —
   `.csv`/`.xlsx`/`.xls` = 구조화, 그 외 = 문서.

2. **fetch seam 이 문서를 나른다.** `OriginSource.fetch()` 의 반환은 표만 싣던 것에서 **표 | 문서 union**
   으로 넓힌다(표=rows, 문서=raw bytes+mime). 어댑터가 확장자로 자기 것을 실어 보내고, 등록·재조회·신선도
   훅이 variant 로 분기한다. (Google Sheet 는 표 전용 유지, 업로드는 seam 미경유 유지.)

3. **비정형 origin → DOCUMENT body → digest 경로.** 등록 시 문서 origin 은 rows→CSV 직렬화·`.csv` 강제
   없이 실제 확장자로 `inspectDocument` 에 흘러 KIND_DOCUMENT 로 들어간다 — 업로드 문서와 동일 파이프라인
   (추출 I18 + 토큰 게이트 I27). 외부 소스이므로 **body 는 내부에 복사하지 않고 checksum·sourceRef 만
   보유**(reference-only, I27·ADR 0037).

4. **문서도 live-mirror 재-fetch 에 참여한다.** 문서 origin 도 정기 배치(Assayer, I8)의 freshness 대상
   에 포함되고, `ensureFresh` 3-gate 가 문서 분기를 탄다 — GATE①(version)·GATE②(원문 바이트 checksum).
   **단 "재생성" 의 성격이 구조화와 다르다**: 구조화는 재-fetch 로 DuckDB 를 결정적 drop&recreate 하지만,
   문서는 물질화할 DuckDB 가 없다. 문서의 재-fetch 는 **변경을 감지해 checksum·version 을 갱신** 하고,
   그 drift 를 기존 정비 agent(Assayer)가 surgical `EditDigest` 로 교정하는 것으로 재생성이 닫힌다.
   문서엔 GATE③(컬럼) 이 없다.

**버린 접근:**
- **별도 문서 소스 계열(`DocumentOriginSource`) 신설** — registry·admission·refresh·registrar 를 표/문서
  두 갈래로 포크해 seam 을 이중화한다. 채택한 union(반환형 확장)은 source-agnostic 한 기존 배관을 그대로
  재사용한다(변경 국소성).
- **확장자 부분 수용(문서 텍스트만 우선)** — I16 이 이미 업로드 전체에 결정적 라우팅을 규정하므로,
  연결만 부분 집합을 받는 것은 근거 없는 비대칭이다.

## 3. 근거 / Why

- **invariant 결손의 교정이지 새 능력이 아니다.** I16 은 "확장자로 두 갈래, 모든 origin 에 동일"을 이미
  규정하고, `inspectDocument` 의 reference-only 분기도 이미 있다. 연결 경로만 `.csv` 로 좁혀둔 것은
  구조화 우선 편입의 잔재이며, 그 부등호(구조화 먼저)는 대량 산문 수집 use case 로 뒤집혔다.
- **union(반환형 확장)이 최소 산출물.** 편입·신선도·등록이 이미 source-agnostic 하게 `OriginSource` +
  `FetchedContent` 위에서 돈다 — 문서 variant 하나를 얹으면 새 원천도 어댑터 1개로 문서를 받는다.
  별도 계열은 그 seam 을 이중화해 유지비를 배로 만든다.
- **문서 신선도를 기존 Assayer 루프에 위임 = §5 불변.** 문서 변경 시 checksum-drift 를 올리면 이미 있는
  무인 정비 agent(surgical EditDigest, §5 capability gate)가 교정한다 — 통째 재작성 `WriteDigest` 를
  무인에 쥐어주지 않으므로 §5 의 사고반경 제한이 그대로 성립한다. 즉 이 결정은 §5 를 건드리지 않는다.
- **정형/문서 판정을 확장자로 유지.** I16 의 근거(결정적·비용 0·오분류 없음)를 연결 경로에서도 그대로
  받는다 — LLM 분류를 도입하지 않는다.

## 4. 함의 / Consequences

- **`knowledge.md`** — **I27 확장**: 외부 live-mirror origin 은 구조화(DuckDB 재생성 cache)뿐
  아니라 **문서(prose)** 도 편입한다. 문서 external origin 은 물질화할 DuckDB 가 없어 digest(LLM 저작
  prose)만 파생물이고, reference-only 는 그대로(checksum·sourceRef 만 보유, raw body 복사 없음).
  freshness 3-gate 는 문서 분기를 타되 GATE③(컬럼) 부재이고, 변경 반응이 결정적 reingest 가 아니라
  checksum-drift → Assayer EditDigest 다. **I16 명확화**: 확장자 라우팅이 연결 경로에도 실제로 적용됨을
  admission 이 보장(종전 `.csv` allowlist 제거). **§5·§4.6 불변**: 무인 진입점 도구셋(WriteDigest 제외)은
  변하지 않는다.
- **코드** — `OriginSource.fetch`
  반환형 union, S3/FS 어댑터 fetch 분기, admission 필터 broaden, `LiveMirrorRegistrar` 문서 분기,
  `inspectRegistered` 외부 문서 재fetch, `ensureFresh` 문서 분기. 비즈니스 로직 아닌 배관은 code 가 정본.
- **벽②(무인 등록 폴러)·벽③(무인 저작)** — 이 ADR 은 벽①(결정 B) 만 닫는다. 나머지 둘은 미해결로
  남아 후속 결정을 기다린다.

## 5. 의도된 비대칭 / 예외

- **구조화 vs 문서의 "재생성" 성격 차이.** 구조화 external origin 은 매 refresh 마다 원천 rows 로 DuckDB
  를 결정적으로 drop&recreate 한다(LLM 0). 문서 external origin 은 물질화할 DuckDB 가 없어 refresh 가
  **변경 감지 + checksum 갱신까지만** 하고, 실제 재생성(digest 교정)은 비동기로 기존 Assayer(LLM
  EditDigest)가 흡수한다. 즉 문서 신선도는 *감지는 싸고 화해는 비싸며 무인 EditDigest 로 지연 수렴* 한다.
- **최초 저작의 비대칭.** 구조화 external origin 은 등록 시 DuckDB 가 자동 물질화되지만(LLM 0), 문서
  external origin 의 첫 digest 는 여전히 대화형 Alchemist 저작이 필요하다(무인 첫 저작 = 벽③ bootstrap,
  범위 밖). 대폭 변경 시 통째 재합성(WriteDigest)도 무인이 아니라 review 큐 escalation 이다(§5 불변).

## Appendix

### Changelog
- **2026-07-08** — 신규 작성(제안). 벽①(결정 B) 정착 — 연결 origin 문서 수용. 세 설계 결정
  (fetch seam = 반환형 union / 문서 변경 반응 = checksum-drift → Assayer EditDigest / 확장자 = 업로드
  동일)은 2026-07-08 세션에서 확정.
