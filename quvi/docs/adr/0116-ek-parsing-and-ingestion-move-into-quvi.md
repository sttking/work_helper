# 0116. EK 의 파싱과 적재를 quvi 가 소유한다 — substrate 는 이미 여기 있었다 — Decision Record

> Date: 2026-08-25
> 영향 도메인: knowledge_storage(I18 소유 주체 반전 · 격리 계약 재작성), knowledge(I16 하위
>   조항 폐기 · I17·I31 좌표 · §아키텍처), service_seam(`/document/extract`·`/duckdb/*` 소멸),
>   data_layer(EK 파일 상태의 소유 프로세스), deployment·deployment_channels(EK flavor 소멸)
> 관계: [[0031-document-extraction-deps]] 를 **대체한다**(선택 기준은 보존, 대상만 교체).
>   [[0027-untrusted-file-parsing-isolation]] 를 **개정한다**(결정 유지 — in-process 하드닝 ·
>   sandbox 보류. XXE 근거 반전 · 미구현 가드가 전제 조건으로 승격 · 프로세스 배치를 기밀성
>   보호로 읽던 해석 정정). [[0005-federation-execution-model]]
>   이 세운 in-JVM DuckDB 거처를 EK 로 연장한다. [[0025-multi-instance-vm-local-file-state]] I25 의
>   VM-로컬 파일 상태는 **유지되고 소유 프로세스만 바뀐다**.
>   [[0041-ek-document-digest-duckdb-catalog-and-sql-native-retrieval]] 의 agent SQL 표면
>   (`ExecuteSql(ek_catalog)` · `ek_score` 매크로)은 **불변** — §5.
>   [[0114-answer-template-evaluated-in-quvi]]
>   ·[[0115-sql-parsing-moves-in-jvm-dialects-become-ours]] 와 같은 방향이나 독립 —
>   셋이 합쳐지면 engine 에 남는 기능은 `similarity`·`blobstore` 뿐이다(0115 §4.1).
>   **engine 폐지 자체와 반입 형상은 본 ADR 이 소유하지 않는다** — §5.

## 1. 맥락 / Context

### 1.1 경계가 사는 이유는 파서가 아니라 substrate 였다

0031 §1 이 추출을 engine 에 둔 이유는 한 문장이다:

> 추출은 무거운 바이너리 파싱이라 구조화 EK(xlsx→DuckDB)와 **같은 범주로 engine 책임**이고,
> engine 은 nuitka 컴파일·보수적 의존성·air-gap 규율 아래 있다.

이 문장은 파서에 대해 아무것도 말하지 않는다. 앵커는 *"구조화 EK 가 engine 에 있다"* 이고,
구조화 EK 가 engine 에 있는 이유는 **DuckDB 가 Python 패키지였기 때문**이다. 즉 pypdf·docx2txt 는
자기 근거로 그 자리에 간 것이 아니라, 먼저 가 있던 duckdb 옆자리를 받았다.

### 1.2 그런데 substrate 는 이미 JVM 에 있다 — 그것도 더 먼저

| ADR | Date | 무엇 |
|---|---|---|
| **0005** | **2026-06-04** (채택 06-09) | 조인 substrate = **임베디드 DuckDB, quvi-JVM 거주** |
| 0031 | 2026-06-24 | 추출은 "구조화 EK 와 같은 범주라" engine |
| 0027 | 2026-06-29 | 격리 수준 = engine 프로세스 안 in-process 하드닝 |

0031 이 기대고 있는 앵커는 0031 이 쓰이기 20 일 전에 이미 흔들렸다. 오늘 `duckdb_jdbc` 는
`quvi/pom.xml` 에 있고 `FederationSubstrate` 가 workflow 당 DuckDB 연결을 JVM 안에서 연다.
**같은 엔진이 두 프로세스에 산다** — federation 은 JVM 에, EK 는 Python 에.

### 1.3 전수 확인 — 옮길 능력 열둘 중 일곱이 이미 JVM 에 있다

§1.2 는 substrate 하나의 얘기다. 나머지도 전부 재보면 이 결정의 실제 크기가 드러난다.

| engine EK 가 하는 일 | JVM 기보유 | 근거 |
|---|---|---|
| EK 오케스트레이션 전반 | ✅ | `service/ek/` **8,849줄**(digest·commit·assayer·origin·GC…) |
| 카탈로그 스키마·행 조립·FTS 사양·세대·해시 diff | ✅ | `EkCatalogProjectionService`(346줄)가 `COLUMNS`·`FTS`·`rows` 를 만들어 `duck.materialize()` 로 넘긴다 — **engine 은 SQL 실행만 한다** |
| 임베디드 DuckDB | ✅ | `duckdb_jdbc` 1.0.0 (`FederationSubstrate`) |
| xlsx·docx 파싱 | ✅ | `poi-ooxml` 5.4.0 (`TableExportWriter` 의 SXSSF 경로) |
| BM25 랭킹 | ✅ | `BM25Scorer`(164줄, **외부 의존 0**) + 자동튜닝·held-out 하네스 |
| parquet 입출력 | ✅ | duckdb_jdbc 에 `parquet` **`STATICALLY_LINKED`**(실측) |
| read-only + egress 차단 샌드박스 | ✅ | 실측 — 아래 |
| **PDF 파싱** | ❌ | PDFBox 신규 반입 |
| **CSV 인코딩 판정(cp949 폴백)** | ❌ | quvi 에 charset 검출·CSV 파서 없음 |
| **헤더 정규화·dedup·`__ek_rowid`** | ❌ | `ingest_service` 의 실질 |
| **파일 락·staging swap·세션 TTL sweep** | ❌ | federation 은 휘발 in-memory 라 해당 자산이 없다 |
| **FTS 확장 바이너리** | ❌ | v1.0.0 용 재반입 |

`file_store.read_conn` 이 거는 격리가 JDBC 에서 그대로 재현되는지 실측했다(duckdb_jdbc 1.0.0):

```
OK  read_only 연결 · SET enable_external_access = false
OK  파일 탈출 차단 → Permission Error: Scanning read_csv files is disabled through configuration
OK  쓰기 차단     → Invalid Input Error: Cannot execute statement of type "CREATE" ...
```

**버전 skew 는 문제가 아니다**(실측). Python duckdb 1.1.3 이 쓴 파일을 duckdb_jdbc 1.0.0 이
연다 — 기본 SELECT 도, `create_fts_index` 가 만든 `fts_main_*` 스키마 인식도, `match_bm25()`
조회도 통과한다. 강제 재생성이 필요 없으므로 `pom.xml` 의 1.0.0 pin(RHEL7/CentOS7 glibc 바닥)은
그대로 유지되고, 이 결정은 그 축과 무관하다.

**다만 `fts` 확장은 반입해야 한다.** duckdb_jdbc 에 `icu`·`json`·`parquet` 은 정적 링크돼 있으나
`fts` 는 `install_mode=REPOSITORY` 다. 에어갭을 흉내낸 실측(빈 확장 디렉토리 +
`autoinstall/autoload=false`)에서 BM25 조회가 `Scalar Function with name "stem" is not in the
catalog` 로 실패한다 — 즉 확장은 색인 생성뿐 아니라 **조회에도** 필요하다. 이는 새 부담이 아니라
같은 작업의 버전 교체다: engine 도 이미 `INSTALL` 없이 이미지에 구워 온 것만 쓰고
(`file_store.py:127`), v1.0.0·v1.1.3 둘 다 상류에 있다(각 7.6MB).

### 1.4 트래픽 실측 — 절반은 0, 절반은 핫패스

유일한 EK 소비자는 q-play 이고, q-play 는 **자기 쪽에서 이미 추출을 마친 `.md` 만 올린다**
(PyMuPDF·Gemini vision OCR·python-docx·openpyxl → `s3://ek-docs` 의 `*.md`). `ek-docs` 로 쓰는
호출자 셋이 전부 `put_if_changed(bucket, key, text: str)` 라 바이너리가 들어갈 구멍이 타입 레벨에
없다. origin 1,761 건이 전부 평문이고, 평문은 추출 없이 직행한다.

| 표면 | 라이브 트래픽 |
|---|---|
| `/document/extract` | **0** |
| `/duckdb/ingest` · `mutate` · `load_parquet` · `export_parquet` | **0** |
| `/duckdb/materialize` · `catalog_upsert` · `catalog_delete_*` · `catalog_query` · `query`(+stream) | **모든 EK 조회** — ADR 0041 이 agent 의 발견·열람을 `ExecuteSql(ek_catalog)` 로 옮겼다 |
| `/duckdb/local_state` · `write_local_state` · `evict_session` | 파일 상태 관리 |

**이 0 을 죽은 기능으로 읽지 않는다.** 배포처가 하나뿐이고 그 하나가 전용 ETL 을 따로 만든
사내 특수 케이스일 뿐이다 — 고객사는 PDF·엑셀을 그대로 올리며, 그것이 EK 의 판매 시나리오다.
0 이 말해 주는 것은 "지울 수 있다" 가 아니라 **"이 절반은 회귀시킬 동작이 없다"** 이다.

### 1.5 물량 — 실질 이식보다 소멸이 크다

| engine 모듈 | 줄 | 운명 |
|---|---|---|
| `routers/duckdb_router.py` | 393 | **소멸** (HTTP 껍데기) |
| `routers/extract_router.py` | 103 | **소멸** |
| `service/duckdb/catalog_service.py` | 311 | 기계적 — 사양은 이미 quvi 소유 |
| `service/duckdb/parquet_store.py` | 114 | 기계적 — DuckDB SQL |
| `service/document/extract_service.py` | 90 | 기계적 — 라이브러리가 다 한다 |
| **`service/duckdb/ingest_service.py`** | **776** | **실질 이식** |
| **`service/duckdb/file_store.py`** | **370** | **실질 이식** |

여기에 quvi 쪽 `DuckDbEngineClient`(866) + `DocumentEngineClient`(114) = **980줄이 함께 소멸**한다.

**실질 신규 작성 ≈ 1,146줄 · 소멸 ≈ 1,476줄 · 기계적 이식 ≈ 515줄.** 0115 가 sqlglot 을
약 35,000줄로 잡은 것과 자릿수가 다르다.

### 1.6 이 경계를 유지하는 비용

1. **파싱이 아닌 것이 파싱의 경계를 따라간다.** EK 카탈로그와 파일 상태는 quvi 가 소유하는
   개념인데(ADR 0025 I25 · 0030 · 0033), 그 상태를 읽고 쓰는 코드가 HTTP 건너편에 있다.
   `local_state`/`write_local_state` 라는 엔드포인트 이름 자체가 그 어긋남의 증상이다.
2. **quvi 는 자기가 이미 여는 substrate 를 원격으로 한 번 더 연다.** federation 은 JDBC 로,
   EK 는 866 줄 HTTP 클라이언트로. 두 경로가 같은 DuckDB 버전·같은 타입 매핑·같은 확장
   디렉토리 규약을 각자 지켜야 한다.
3. **flavor 축이 이 둘 때문에만 존재한다.** `main.py` 의 `INCLUDE_EK` 게이트가 감싸는 것은
   `duckdb_router` 와 `extract_router` **정확히 둘**이고, `requirements-ek.txt` 는 그 둘의
   의존(duckdb·openpyxl·pypdf·docx2txt) **넷**이다.

## 2. 결정 / Decision

**EK 의 포맷 파싱과 구조화 적재를 quvi 안으로 옮기고, engine `routers/extract_router.py` ·
`routers/duckdb_router.py` · `service/document/` · `service/duckdb/` 와 그 클라이언트를
폐지한다.** 네 가지를 함께 소유한다.

1. **정형·비정형 EK 입구의 단일 소유자는 quvi 다.** engine 은 이 경로에서 빠진다.
   `requirements-ek.txt` 는 삭제되고 EK flavor 축이 소멸한다.
2. **파서는 순수 JVM 구현으로 간다** — pdf → **PDFBox**(신규 반입), docx·xlsx → **POI**(반입 완료),
   substrate → **duckdb_jdbc**(반입 완료). 네이티브 의존을 새로 들이지 않는다. 반입 변경은
   **둘뿐이다**: PDFBox 신규 1건, `fts.duckdb_extension` 을 v1.1.3 → **v1.0.0 으로 교체** 1건.
3. **XXE off 와 압축폭탄 상한은 이 이관의 전제 조건이다** — 선택 항목이 아니다. XXE 는 0027 이
   "현 의존성에선 추가 설정 불요(코드 변경이 아니라 확인)" 로 둔 항목이 **명시 설정 + 테스트로
   승격**되고(§3(4)), 압축폭탄 상한은 0027 이 "후속 PR" 로 미뤄 둔 뒤 아직 열려 있는 부채가
   여기서 닫힌다(§3(3)).
4. **격리 판정을 바로잡는다.** 오늘의 프로세스 경계는 기밀성을 보호하지 않는다 — 파서가 root 로,
   자격증명이 appuser 로 돌아 **방향이 거꾸로**다(§3(2)). 이관은 그 축에서 **권한 강등**이고,
   실제 후퇴는 가용성 축 하나다(§3(3)). 0027 의 결정(in-process 하드닝 · sandbox 보류)은 유지된다.

**옮기지 않는 것** — `similarity`(0115 §4.3 이 소유) · `blobstore` · `sql`(0115) · `fstring`(0114).
**engine 폐지 자체와 반입 형상 결정도 본 ADR 밖이다**(§5).

**버린 접근:**

- **비정형(추출)만 옮기고 정형(duckdb)은 engine 에 둔다** — `extract_router` 하나 때문에 EK
  flavor·`requirements-ek.txt`·`INCLUDE_EK` 게이트가 전부 남는다. 표면 넷 중 하나를 줄이려고
  축 하나를 통째로 유지하는 거래다.
- **정형만 옮기고 추출은 engine 에 둔다** — 더 나쁘다. `knowledge.md` I16 이 이미
  경고한 형태다: *"확장자별로 quvi 쪽 파서를 늘리면 engine 의 정규화 좌표계 — 헤더 정규화·dedup·
  행 ordinal — 를 따라 그리는 복제본이 생기고, 그 복제본이 어긋나는 순간 컬럼 게이트가 오탐으로
  고착된다."* 좌표계를 둘로 가르는 것이 정확히 이 갈래다.
- **폴백 사다리**(Java 가 먼저, 실패 시 engine) — 0114 §3(4) 와 같은 이유. 경계가 살아 있는 한
  삭제는 다음 분기로 미뤄지고 두 파서의 산출물이 조용히 갈라진다.
- **이 참에 sandbox 도입**(0027 이 보류한 것) — §3(3). 그 결정의 부등호는 이 이관으로 뒤집히지
  않는다. `SecurityManager` 는 제거 예정으로 폐기됐고(JEP 411, Java 17) 이후 기본 비활성이라
  in-JVM 격리 장치는 실질적 선택지가 아니다 — sandbox 는 여전히 별도 프로세스·컨테이너를 뜻하고,
  0027 이 그 비용(빌드·배포 토폴로지·IPC·air-gap)을 기각한 근거는 그대로다.
- **이 참에 BM25 를 `BM25Scorer` 로 통합**(fts 확장 반입 제거) — §5. 매력적이고 언젠가 맞을 수
  있으나 agent 의 SQL 표면(ADR 0041 결정 3)을 건드린다. 거처만 바꾸고 계약은 그대로 두는 편이
  검증이 단순하다.
- **docx 를 zip+StAX 로 직접 구현**(docx2txt 가 stdlib 200 줄이므로 가능하다) — poi-ooxml 이 이미
  반입돼 있어 새 코드가 더 비싸다. 라이브러리를 아끼는 것이 아니라 **반입물을 아끼는 것**이
  0031 이 세운 기준이고, 여기서는 이미 있는 반입물을 쓰는 쪽이 그 기준을 만족한다.

## 3. 근거 / Why

**(1) 부등호를 결정한 것은 substrate 의 거처이고, §1.3 이 그 실증이다.** 파서 이식 난이도가
아니다. 옮길 능력 열둘 중 일곱이 이미 JVM 에 있고, 그중 둘은 특히 결정적이다 — 카탈로그의
*사양*(컬럼·FTS·세대·해시 diff)은 이미 `EkCatalogProjectionService` 가 소유하고 engine 은 그것을
SQL 로 실행할 뿐이며, BM25 는 SL 검색·novelty 가 쓰는 튜닝된 Java 구현이 이미 있다. 0031 의
"구조화 EK 와 같은 범주" 라는 근거는 유효하다 — 다만 그 범주가 이제 JVM 쪽에 있다.

**(2) 기밀성 축에서 이관은 후퇴가 아니라 권한 강등이다 — 오늘의 경계는 방향이 거꾸로다.**
`quvi/supervisord.conf` 와 `quvi/Dockerfile` 의 실제 형상:

| 프로세스 | 실행 권한 |
|---|---|
| **engine** — 비신뢰 업로드 바이트를 파싱하는 쪽 | **root** (supervisord `user=root` · `[program:engine]` 에 `user=` 없음 · Dockerfile 에 `USER` 없음) |
| **quvi** — 소스 자격증명·메타DB 커넥션 풀을 쥔 쪽 | **appuser (uid 1000)** (`entrypoint.sh` 의 `runuser -u appuser`) |

둘은 같은 컨테이너에 산다(ADR 0049). 즉 오늘 악성 문서가 파서를 장악하면 공격자는 **root** 를
얻고, 비특권 유저로 도는 quvi 의 `/proc/<pid>/mem` 도 `/app` 의 설정도 그대로 읽는다 — 비특권
프로세스는 root 를 막을 수단이 없다. **프로세스 경계가 자격증명을 보호하는 것이 아니라, 자격증명을
쥔 쪽이 덜 특권적이다.**

"engine 에는 DB 드라이버가 없다"(`requirements-core.txt` 에 psycopg·sqlalchemy 부재)는 사실이지만
**통제가 아니다.** 파서 장악은 임의 코드 실행이고, 드라이버 없이도 stdlib 소켓으로 프로토콜을
직접 말할 수 있다. 드라이버 부재는 공격자의 불편이지 벽이 아니다.

이관하면 그 파싱은 **appuser 권한**으로 내려온다. 그리고 root 로 도는 engine 은 사용자 업로드
바이너리를 더 이상 만지지 않는다 — 남는 입력은 SQL 텍스트와 내부 좌표다. **비신뢰 입력과 최고
권한이 만나던 자리가 사라진다.**

**(3) 대신 가용성 축은 실제로 후퇴하고, 그것이 하드닝을 필수 조건으로 만든다.** `[program:engine]`
은 `oom_score_adj=1000` 으로 자기를 먼저 죽게 만들어 8G JVM 을 보호한다(ADR 0049 가 병합 cgroup
OOM 오귀속을 회수한 장치다). 압축폭탄이 JVM 안에서 터지면 **그 보호막이 없다** — 죽는 것이 싼
engine 이 아니라 비싼 quvi 다. 그래서 §2(3) 의 하드닝은 "이참에 같이 하면 좋은 것" 이 아니라
**이 이관의 전제 조건**이다(POI `ZipSecureFile` 압축비·엔트리 상한 + 기존 행수 캡). 이 가드 없이
옮기면 0027 §5 ③ 의 live known-exposure 가 가용성 축에서 더 비싼 자리로 이동할 뿐이다.

sandbox 는 여전히 도입하지 않는다. 0027 §5 의 재검토 트리거 (b) "네이티브 파서 의존성 추가" 는
**발화하지 않는다** — pypdf·docx2txt·openpyxl(순수 Python)과 PDFBox·POI(순수 Java)는 메모리 안전
런타임 위라는 점에서 동급이고, 0027 이 sandbox 비용을 기각한 근거도 그대로다.

**(4) XXE 는 우연에서 계약이 된다 — 이건 이득이다.** 0027 §3 의 XXE-off 근거는
*"lxml 부재로 stdlib `xml.etree`(expat)가 현재도 기본 안전 — 확인 기반"* 이고, 0027 §5 ③ 은 그
문장을 *"XXE 만은 현재도 사실상 안전"* 이라는 정직성 앵커로 쓴다. 그런데 이 안전은 **의존성 트리의
우연**이다 — I18 스스로 *"lxml 이 트리에 들어오면 이 가정 재확인"* 이라고 단서를 달아 뒀다.
JVM 쪽 XML 파서는 반대로 기본이 열려 있어 `disallow-doctype-decl` 을 **명시적으로 꺼야** 한다.
비용처럼 보이지만 방향은 반대다 — 우연은 잠글 수 없고 명시 설정은 잠글 수 있다. 이관 후
XXE-off 는 property 테스트가 지키는 계약이 되고, "의존성이 바뀌면 재확인" 이라는 상시 부채가
사라진다.

**(5) 이 이관에는 회귀시킬 산출물이 없다 — 잠글 것과 잠글 수 없는 것이 트래픽 경계와 겹친다.**
추출 경로와 정형 적재 경로의 라이브 트래픽이 0 이므로(§1.4) "engine 과 같은 텍스트가 나오는가" 를
물을 대상 자체가 없다 — 비교할 옛 추출본도, 재추출을 요할 옛 digest 도 존재하지 않는다. 설령
있었더라도 텍스트 추출에는 정답지가 없다(PDF 에는 문단도 단어도 없고 좌표에 찍힌 glyph 만 있다).
반면 **catalog 경로는 계약이 정의되어 있고**(컬럼·행·해시·세대) 라이브 핫패스이므로 그쪽은 엄격
동치로 잠근다.

## 4. 함의 / Consequences

### 4.1 spec 영향

- **`knowledge_storage.md` I18 — 소유 주체가 반전되고 격리 계약 본문이 다시 쓰인다.** 현재 본문은
  *"포맷 추출(parsing)은 **engine 의** 결정적 책임 … quvi 는 … **파싱하지 않는다** …
  `POST /document/extract` … pdf→pypdf, docx→docx2txt"* 다. 넷이 함께 바뀐다: 소유 주체 ·
  엔드포인트 소멸 · 라이브러리 · **XXE 항목의 근거**("현 의존성에선 추가 설정 불요(코드 변경이
  아니라 확인)" → 명시 설정 + 테스트). residual ③ 의 *"XXE 만은 현재도 사실상 안전"* 도 함께
  재서술한다. 잠그는 계약(XXE off · egress 차단 · 압축폭탄 상한 · 실패 시 신호)은 **불변**이다.
- **`knowledge.md` I16 — 하위 조항 *"quvi 는 정형 원문을 파싱하지 않는다 — 예외 없다"*
  가 폐기된다.** 다만 그 조항의 **이유는 그대로 유효하다** — 금지 대상은 *거처(quvi)* 가 아니라
  *복제(좌표계가 둘로 갈리는 것)* 였다. 0115 §4.2 가 `yaja_and_predict_timeout` §5 를 다룬 것과
  같은 형태의 재정착이다. 재정착 문장: **"정형 원문의 파싱과 정규화 좌표계(헤더 정규화·dedup·
  행 ordinal·인코딩 판정)는 단일 소유다 — 확장자별 파서를 두 자리에 두지 않는다."**
  결정 §2 의 "비정형만/정형만 옮기기 기각" 이 이 문장을 지킨다.
- **`knowledge.md` I17·I31 · §아키텍처** — *"engine 이 DuckDB 테이블로 결정적 변환"* ·
  *"quvi 세션 진입 계층이 engine 추출 후 게이트한다"* · engine 역할 서술의 좌표가 바뀐다.
  계약(결정적 변환 · runtime 첨부에도 추출 적용 · mojibake 제거)은 불변, 주체만.
  `__ek_rowid` 가 파일 행 ordinal 로 결정적이라는 계약도 그대로 옮겨진다.
- **`service_seam.md`** — quvi↔engine seam 에서 엔드포인트 16 개가 사라진다. 0115 의
  `/sql/*` 소멸과 합치면 seam 표면이 `similarity`·`blobstore` 만 남는다.
- **`data_layer.md`** — EK DuckDB 파일 상태(`DUCKDB_DATA_DIR`)의 **소유 프로세스**가 engine →
  quvi 로 바뀐다. ADR 0025 I25 의 결정(canonical-in-shared-substrate + VM-로컬 부류별 대응)은
  **유지된다** — 파일이 어디 사는가는 그대로고, 그 파일을 여는 프로세스만 바뀐다.
- **`deployment.md` · `deployment_channels.md`** — `requirements-ek.txt` 삭제, `INCLUDE_EK`
  try/except 삭제, nuitka `--nofollow-import-to=routers.duckdb_router/extract_router` 삭제,
  `GET /health` feature 목록에서 EK 소멸. **`ENGINE_FLAVOR` 의 ek/full 축이 없어진다** —
  0115 §4.2 가 "`lite` 는 'SQL 엔진만' 이었는데 그 SQL 엔진이 나가면 남는 정의가 없다" 고 한 것과
  합쳐지면, flavor 라는 축 자체가 소멸한다. 반입 목록은 **PDFBox 신규 + `fts` 확장 v1.0.0 교체**
  두 줄이 전부다.

### 4.2 코드 영향

- **폐지(engine, 2,157줄)** — `routers/extract_router.py`(103) · `routers/duckdb_router.py`(393) ·
  `service/document/`(90) · `service/duckdb/`(file_store 370 · ingest 776 · catalog 311 ·
  parquet 114).
- **폐지(quvi, 980줄)** — `DuckDbEngineClient`(866) · `DocumentEngineClient`(114).
  그 980 줄에는 로직이 아니라 직렬화·에러 매핑만 들어 있다.
- **실질 이식은 1,146줄** — `ingest_service`(776: 인코딩 판정·헤더 정규화·dedup·`__ek_rowid`·
  행수 캡) + `file_store`(370: writer 우선 RW 락 · staging swap · 세션 TTL sweep · 연결 수명).
  나머지 515줄(catalog·parquet·extract_service)은 기계적이다 — 사양이 이미 quvi 에 있거나
  라이브러리·SQL 이 대신한다.
- **반입 변경 2건** — `pdfbox`(+`fontbox`, Apache-2.0. 컴파일 의존은 `pdfbox-io`·`fontbox`·
  `commons-logging` 뿐이고 BouncyCastle 은 `optional=true` 라 암호 PDF 를 열 때만 필요하다.
  번들 리소스는 Liberation 폰트(SIL OFL 1.1)·Adobe AFM/CMap/Glyphlist·Unicode 데이터·CC0 ICC 로
  전부 permissive) · `fts.duckdb_extension` **v1.1.3 → v1.0.0 교체**.
  `poi-ooxml` 5.4.0 과 `duckdb_jdbc` 1.0.0 은 이미 있다.
  ⚠️ PDFBox 의 `commons-logging` 은 **exclude 한다** — Spring Boot 는 `spring-jcl` 을 쓰고,
  `quvi/pom.xml` 이 google-cloud-bigquery 에 같은 exclusion 을 이미 걸어 둔 전례가 있다.
- **substrate 는 합치지 않는다** — §5.
- **XXE 하드닝은 신규 코드다** — POI 의 OOXML 경로와 직접 여는 XML 리더 모두에서
  `disallow-doctype-decl` · external entity 차단을 명시하고, 그것이 꺼지지 않았음을 잠그는
  테스트를 둔다(purpose: `invariant`). 압축폭탄 상한은 POI `ZipSecureFile` 로 닫는다 —
  0027 §5 ③ live known-exposure 의 일부 해소.

### 4.3 테스트

- `@Tag("engine-ek")` 격리 실행이 필요 없어진다. engine 컨테이너로 EK boundary 를 잠그던 통합
  테스트는 대상이 사라지고, 그 테스트가 기술하던 동작(시트별 테이블 생성 · `__ek_rowid` 결정성 ·
  text 컬럼 VARCHAR 고정 · 추출 약함 신호 · 행수 캡)은 in-process 테스트로 옮겨 같은 주장을 계속
  잠근다.
- **잠그는 대상은 트래픽 경계를 따라 갈린다**(§3(5)). catalog 경로는 계약이 정의되어 있고 라이브
  핫패스이므로 **엄격 동치**로 잠근다(컬럼 순서 · 행 해시 · 세대 · BM25 랭킹 순서). 추출·정형적재
  경로는 비교 대상이 없으므로 자기 계약만 잠근다(`extracted:false` 신호 · `__ek_rowid` 결정성 ·
  시트→테이블 매핑).

## 5. 의도된 비대칭 / 예외

- **파서를 자격증명 옆으로 옮기는데 기밀성이 나아진다.** 직관에 반해 보이지만 §3(2) 의 권한
  배치 때문이다 — 오늘 파서는 root 이고 자격증명 보유자가 appuser 다. 문장으로 적으면
  "가까워지지만 약해진다" 이고, 두 축(거리·권한) 중 실제로 벽인 것은 권한 쪽이다.
- **engine 은 남지만 비신뢰 사용자 바이트는 더 이상 만지지 않는다.** engine 이 root 로 도는
  것 자체는 이 ADR 이 고치지 않는다(별건 — 부록 B). 다만 이관 후 그 root 프로세스의 입력은
  SQL 텍스트와 내부 좌표뿐이고, 사용자가 올린 임의 바이너리는 appuser 쪽에서만 파싱된다.
- **가용성 축만 후퇴하고, 그 후퇴가 하드닝을 필수로 만든다.** 기밀성 개선과 가용성 후퇴가 한
  결정에서 반대 방향으로 움직인다 — 코드만 보면 "보안 때문에 옮겼다는데 왜 OOM 가드가 새로
  필요한가" 로 읽히나, `oom_score_adj` 보호막을 잃는 것이 정확히 그 대가다(§3(3)).
- **BM25 구현이 둘로 남는다.** SL 검색·SQL novelty 는 JVM 의 `BM25Scorer`(k1/b 를 held-out 으로
  자동 튜닝하는 하네스까지 있다)를 쓰고, EK 카탈로그는 DuckDB `fts` 확장의 `match_bm25` 를 쓴다.
  코드만 보면 하나가 실수처럼 보이지만 의도다 — ADR 0041 결정 3 이 **agent 가 직접
  `ExecuteSql(SELECT … FROM ek_catalog …)` 를 쓰게** 했고 BM25 는 `ek_score(doc, query)` 라는 SQL
  매크로로 노출돼 있다. Java 스코러로 바꾸면 SQL 안에서 랭킹을 부를 수 없어 **agent 계약이
  바뀐다**. 합치는 것은 0041 의 영토이므로 별건이며, 그때의 근거는 "구현이 둘이라 지저분하다" 가
  아니라 **"engine 이 `stemmer='none', stopwords='none'` 으로 끄고 쓰므로 확장이 주는 것이
  사실상 BM25 점수 + 역색인뿐"** 이라는 관찰이어야 한다. 중간 형태(JDBC 스칼라 UDF 로 `ek_score`
  자리에 `BM25Scorer` 를 꽂아 SQL 표면을 보존)는 미검증이다.
- **substrate 는 둘로 남는다.** federation 은 workflow 당 **휘발 in-memory** DuckDB(0005),
  EK 는 세션 TTL 을 가진 **영속 파일** DuckDB(0025 I25)다. 같은 드라이버를 쓰지만 수명·거처·
  동시성 모델이 다르므로 하나의 연결 관리자로 합치지 않는다. 코드만 보면 "왜 DuckDB 를 여는 자리가
  둘인가" 로 보이나, 합치면 EK 의 파일 수명이 워크플로 수명에 끌려간다.
- **라이브 트래픽 0 인 경로를 옮긴다.** 추출·정형적재는 오늘 아무도 부르지 않는다(§1.4). 이는
  지워도 된다는 뜻이 아니다 — 배포처가 하나뿐이고 그 하나가 전용 ETL 로 미리 추출하는 사내 특수
  케이스일 뿐, 고객사는 파일을 그대로 올린다. 0 을 죽음으로 읽으면 제품 능력을 지우게 된다.
- **engine 이 없어지는 것이 아니다.** 이 결정이 없애는 것은 EK 경계이지 engine 이 아니다.
  0115 §4.1 이 *"남는 진짜 이유는 EK 하나로 좁혀진다"* 고 적었으므로 이 결정 이후 engine 은
  **논거 없이 남은 상태**가 된다 — 그러나 그 상태를 정리하는 것(subtree(0003)·co-packaging(0049)
  해체 · `main.bin` · 반입 형상)은 별도 ADR 이다. 여기서 함께 결정하면 0115 §4.1 이 경계한
  오독("A 이식 = B 제거")을 이번엔 우리가 만든다.
- **`pdfbox` 만 반입되고 나머지는 이미 있다.** 세 라이브러리를 옮기는데 반입은 하나뿐인 이 비대칭은
  우연이 아니라 §1.2·§1.3 의 결과다 — DuckDB 와 POI 는 각각 federation 과 xlsx export 를 위해
  **다른 이유로 먼저 들어와 있었다.**

## Appendix

### 부록 A. 닫는 법 — 견적이 아니라 측정으로

본 ADR 을 쓰는 동안 **추측 셋이 실측에서 뒤집혔다** — 격리 방향(파서가 root 였다) · DuckDB 버전
skew(1.0.0 이 1.1.3 파일을 읽는다) · BM25 부재(`BM25Scorer` 가 이미 있었다). 공통 원인은 하나다:
*"quvi 에 없을 것"* 이라고 가정한 것이 대체로 이미 있었다. 그래서 순서를 이렇게 둔다.

1. **§1.3 의 전수표를 구현 착수 전에 한 번 더 돌린다.** 이 repo 는 병렬로 움직이고 있어
   (0114 구현 진행 중, `wlgraph/labels.py` 신규) 표가 하루 만에 바뀐다.
2. **비정형(추출) 먼저.** 표면이 엔드포인트 1 개·90 줄이고 라이브 트래픽이 0 이라 회귀 위험이
   없다. 이식 패턴(POI/PDFBox 붙이기 · XXE 하드닝 · 약함 신호 계약)을 여기서 확정한다.
3. **정형 적재 다음.** 역시 트래픽 0. `ingest_service` 776 줄이 실질 이식의 큰 쪽이므로 여기서
   인코딩 판정·헤더 정규화·`__ek_rowid` 결정성을 잠근다.
4. **catalog 마지막.** 유일한 라이브 핫패스다. 착수 전에 `fts` v1.0.0 확장을 반입하고,
   컬럼·행 해시·세대·BM25 랭킹 순서의 엄격 동치 하네스를 먼저 세운다.

### 부록 B. 이 결정과 무관하게 지금 처리할 것

- **engine 이 root 로 돈다**(`supervisord.conf` `[program:engine]` 에 `user=` 없음 · Dockerfile 에
  `USER` 없음). 이 이관은 그 프로세스에서 *비신뢰 사용자 바이트*를 빼낼 뿐 권한 자체를 고치지
  않는다. `user=appuser` 부여는 이 ADR 과 무관하게 값싸고, `oom_score_adj` 자기 상향이
  CAP_SYS_RESOURCE 불요라는 기존 주석대로 비특권에서도 동작한다. 이관 일정과 독립적으로 처리한다.
- **`EkCatalogProjectionService.java` 에 원시 NUL 바이트 4 개가 있다.** 해시 입력의 필드
  구분자를 이스케이프가 아니라 실제 제어문자로 넣어서, `file` 이 이 파일을 "data" 로 판정하고
  `grep` 이 `-a` 없이 건너뛴다. 동작에는 문제가 없으나, 제어문자를 정규화하는 도구가 한 번
  지나가면 **해시가 조용히 바뀌어 카탈로그 diff 가 전량 재적재로 돌아선다.** 유니코드 이스케이프
  표기로 바꾸면 같은 값에 안전해진다.
- `knowledge_storage.md` I18 의 XXE 항목에 달린 *"lxml 이 트리에 들어오면 이 가정 재확인"* 단서는
  이관 전까지 유효하다 — engine 의존성 변경 시 그대로 적용된다.

### Changelog
- **2026-08-25** — 신규 작성(제안). EK 파싱·적재 소유권을 engine → quvi 로 이관하고
  `/document/extract`·`/duckdb/*` 폐지, EK flavor 축 소멸. 부등호는 파서 이식 난이도가 아니라
  **substrate 의 거처**(ADR 0005 가 0031·0027 보다 먼저 DuckDB 를 JVM 에 들였다). 0031 대체
  (선택 기준 보존, 대상 교체) · 0027 개정(결정 유지, XXE 근거 반전).
- **2026-08-25** — §2(3)(4)·§3(2)(3)·§5 개정(같은 날, 비준 전). 초안은 이관을 *격리 후퇴*로 적고
  "engine 에는 DB 드라이버가 없다"를 그 근거로 삼았다 — **틀렸다.** 실제 형상은 파서가 **root**,
  자격증명 보유자가 **appuser** 로 방향이 거꾸로이며(`supervisord.conf`·`Dockerfile`), 드라이버
  부재는 임의 코드 실행 앞에서 통제가 아니다. 기밀성 축은 **권한 강등 = 개선**으로 정정하고,
  실제 후퇴를 가용성 축 하나(`oom_score_adj` 보호막 상실)로 좁혔다. 그 결과 하드닝이 "이참에
  같이" 에서 **전제 조건**으로 승격됐고, 0027 재검토 트리거 (d) 신설은 근거가 사라져 철회했다.
- **2026-08-25** — §1.3~§1.5 신설 · parity·재추출·사전측정·버전skew 조항 삭제 · §5 에 BM25
  비대칭 신설(같은 날, 비준 전). 실측 셋이 초안을 뒤집었다. **(a) 전수표** — 옮길 능력 열둘 중
  일곱이 이미 JVM 에 있다(오케스트레이션 8,849줄 · 카탈로그 *사양* · duckdb_jdbc · POI ·
  `BM25Scorer` · 정적 링크 parquet · 샌드박스 실측). **(b) 트래픽** — 유일 소비자 q-play 가
  `.md` 만 올려(타입 레벨로 바이너리 불가) 추출·정형적재는 라이브 0, catalog 만 핫패스. 이에
  따라 parity·재추출·사전측정 조항은 전제(비교 대상)가 없어 삭제. **(c) 버전 skew 는 없다** —
  duckdb_jdbc 1.0.0 이 1.1.3 파일을 FTS 인덱스까지 정상 판독(실측). 강제 재생성 조항 삭제, 1.0.0
  pin·RHEL7 축과 무관 확정. 남은 반입 변경은 PDFBox 신규 + `fts` v1.0.0 교체 둘뿐. 물량도
  확정(실질 1,146 / 소멸 1,476 / 기계적 515). 부록 A 를 "측정 우선" 으로 교체.
- **2026-08-25** — **비정형 추출(§2 결정 1·2 의 문서 몫) 랜딩.** `com.daquv.quvi.docextract`
  (PDFBox·POI XWPF) 가 `POST /document/extract` 를 대체하고 engine 의 `service/document/` ·
  `routers/extract_router.py` · pypdf · docx2txt 가 사라졌다. 정형(DuckDB) 몫은 미착수다.
  구현이 결정을 세 자리에서 정정했다:
  - **§2 결정 3(하드닝)의 XXE 대상이 좁아졌다.** 이 경로에서 XML 을 파싱하는 것은 POI 이지
    우리 코드가 아니다. 그래서 잠그는 자리를 팩토리 설정이 아니라 **추출 산출물**에 두었다 —
    악성 docx 를 실제로 태워 "업로드 하나로 로컬 파일이 추출 텍스트에 실려 나가지 않는다" 를
    본다. 하드닝 팩토리(`SafeXml`)는 만들어 두되 첫 소비자는 정형 몫의 xlsx SAX 경로다.
    압축폭탄 상한은 docx 가 zip 이라 이번에 걸렸다(비율 100:1 + 엔트리 크기).
  - **§5 "docx 를 직접 구현" 을 버린 근거가 더 강했다.** 초안은 POI 가 docx2txt 보다 좁게
    (본문+표) 긁는다고 적었는데 실측은 **다섯 자리를 다 긁는다** — 머리말·본문·표·꼬리말·
    텍스트 박스. 좁아지는 축이 없다.
  - **추출본 캐시 무효화가 결정의 일부였다.** 추출기를 갈아 끼우면 이전 추출기가 만들어 둔
    영속 추출본이 새 추출기 결과인 척 계속 서빙된다. `EXTRACT_TIER_VERSION` 이 정확히 그
    상황을 위한 노브이고, 1→2 로 올려 무효화했다.
  - 덧붙여 **`.xls` 는 지금 동작하지 않는다**(pandas 2.x 가 요구하는 xlrd 가 트리에 없다).
    `knowledge.md` I16 은 `.xls` 를 열거하고 있으므로 spec 과 코드가 갈려 있다 —
    정형 몫이 어느 쪽으로 닫을지 정한다. POI HSSF 가 받으므로 반입 순증은 0 이다.
- **2026-08-25** — **정형 적재·catalog·조회 랜딩.** `service/duckdb/` 넷과 `duckdb_router.py` 가
  사라지고 `service/ek/duck/` 이 그 자리를 받았다. 구현이 결정을 네 자리에서 정정·보강했다:
  - **⛔ 이관은 쪼갤 수 없었다(실측).** duckdb_jdbc 1.0.0 으로 두 프로세스가 한 파일을 열면
    `read-only + read-only` 만 공존하고 **쓰기 연결 하나가 프로세스 밖의 모든 연결을 막는다** —
    읽기까지 하드 에러다. 그래서 "적재는 quvi · catalog 는 engine" 같은 중간 배치에 유효한 지점이
    없고, 넷이 한 덩이로 움직여야 했다. (같은 실측이 §2 결정 4 를 보강한다: **같은 JVM 안에서도**
    `read_only` 가 다른 연결을 겹쳐 열면 죽는다 — 그래서 engine 의 writer-우선 RW 락은 이식 대상이
    아니라 **필수**였다.)
  - **`fts` 확장의 플랫폼 이름이 틀렸다.** §2 결정 2 는 `linux_amd64` 를 적었는데 duckdb_jdbc 1.0.0 은
    자기를 `linux_amd64_gcc4` 로 부른다(1.0.0 pin 이 RHEL7 glibc 바닥을 노린 것과 같은 이유의 구 ABI
    빌드). 틀린 판을 구우면 `LOAD fts` 가 실패하고 **BM25 가 조용히 LIKE 로 강등된다** — 에러가 아니라
    발견 품질의 저하라 배포에서 안 보인다. 굽는 자리도 옮겼다: `/root/.duckdb` 는 appuser 인 quvi 가
    못 읽는다.
  - **반입이 하나 더 있었다 — 다만 우리 코드다.** parquet 을 `byte[]` 로 다루면 §1 이 피하려던 OOM 이
    그대로 돌아온다(`BlobStore` javadoc 이 *"GB 급은 engine 이 스트리밍한다"* 를 근거로 삼고 있었고,
    engine 이 사라지면 그 근거도 사라진다). `putFile`/`getToFile` 을 추가했고, 그 과정에서
    `AwsSigV4Signer` 가 canonical payload 해시와 `x-amz-content-sha256` 헤더를 따로 받아 **어긋난
    조합이 표현 가능**했던 것을 고쳤다.
  - **`.xls` 는 이관이 아니라 신규 기능이었다.** pandas 2.x 가 요구하는 xlrd 가 트리에 없어 engine
    에서는 실패하고 있었다(`knowledge.md` I16 은 열거하고 있었다 — spec 과 코드가 갈려
    있었다). POI HSSF 가 받으므로 반입 순증은 0 이고, 이제 실제로 된다.

  §5 의 "구조화 원문 파싱 좌표계" 도 여기서 정착했다 — 세 포맷(csv·xls·xlsx)이 각자 <b>행 단위로</b>
  읽혀 임시 CSV 한 벌로 모이고, `__ek_rowid` 는 그 쓰기 시점에 박힌다. 결정성이 구성으로 보장되므로
  "`row_number() OVER ()` 가 병렬 스캔에서 결정적인가" 를 물을 필요가 없어졌고, 부수적으로 **컬럼
  타입을 정하는 sniffer 도 하나가 됐다**(전에는 xlsx 만 DuckDB, csv/xls 는 pandas).
- **2026-08-25** — **기동 신호 하나를 떨어뜨렸다가 되살렸다.** engine 은 기동 시
  `probe_fts()` 를 돌려 확장 로드 여부를 `/health` 의 `ek-bm25` feature 와 WARN 으로 드러냈는데,
  이식본은 그 <i>함수</i>만 옮기고 그것을 <b>부르던 자리</b>를 안 옮겼다 — 확장 경로가 틀려도 기동이
  조용하고, 첫 조회에서 WARN 한 번 난 뒤로는 랭킹만 죽는 상태가 됐다. §2 결정 2 가 경계하던 바로 그
  고장 모양이다. `EkBm25StartupProbe` 로 복원했다.
  **교훈은 이식 일반에 걸린다: 옮길 목록에 함수는 있지만 <i>신호</i>는 없다.** 기능은 안 옮기면
  컴파일이 깨지거나 테스트가 죽지만, 관측 지점은 안 옮겨도 아무 일이 일어나지 않는다.
  ⚠️ 덧붙여, engine `GET /health` 의 `features` 는 이제 **정적 리터럴**이라 배포 확인 수단이 아니다 —
  거기서 `ek` 가 사라진 것은 소스의 사실이지 배포의 사실이 아니다.
