# 0067. EK digest 발견 = BM25 색인 + LIKE 병용 — FTS 를 1급 검색 축으로 승격 — Decision Record

> ⚠️ **Partially superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the catalog table and its score macro are retired; BM25 ranking with `LIKE` recovery joined by OR stands, now over
> names and descriptions inside `DOCUMENT_SEARCH`.

> ⚠️ **Partially superseded by ADR [`0107`](0107-ek-digest-search-metadata-axes-retired.md)** (2026-08-10) — §2 "기각한 것 — alias 폐지" 가 반전된다. 기각 근거였던 "recall 은 write-time 열거가 진다" 의 *메커니즘* 서술(BM25 도 토큰 매칭이라 줄임말·한영 변형은 색인이 못 만든다)은 지금도 옳지만, 그 열거가 실제로 일어나지 않는다는 운영 데이터가 전제를 무너뜨렸다. D1·D2·D3·D4·D5 는 전부 유효하며, 이제 발견의 하중은 전적으로 여기에 있다.
> Date: 2026-08-02
> 영향 도메인: knowledge (§4.1 검색 능력, Appendix Open questions), deployment(engine 이미지 fts 확장)
> 관계: ADR `0041-ek-document-digest-duckdb-catalog-and-sql-native-retrieval` 이 세워 둔 FTS 색인의 **소비자를 정한다**(그 ADR Q3 의 "forward-looking" 상태를 종료). 재색인 시점은 ADR `0064-ek-content-addressed-blob-and-derived-duckdb` D6(catalog 갱신)과 맞물린다. 확장 바이너리 반입은 ADR `0047-model-artifact-off-db-object-store-seaweedfs` 가 만든 배포 형상 위에 성립.

## 1. 맥락 / Context

ADR 0041 이 `ek_catalog` 를 세우면서 `materialize(fts=…)` 로 BM25 색인까지 만들어 두었다. 그런데
**그 색인의 소비자가 없다.**

- agent 의 발견은 프롬프트가 시키는 `SELECT … FROM ek_catalog WHERE …` 이고, 실제 조회는
  facet(`WHERE`) + `LIKE` 다.
- BM25 는 agent 가 **원리적으로** 못 부른다. DuckDB 의 FTS 는 `fts_main_<물리테이블>.match_bm25(…)`
  라는 스키마 한정 매크로로 노출되는데, 색인은 `ek_catalog_base` 에 걸려 있고 agent 가 아는 이름은
  세션 뷰 `ek_catalog` 뿐이다. 물리 이름을 프롬프트에 싣는 것은 I14(name-only projection) 위반이다.
- 그래서 recall 을 **전적으로 write-time alias 열거**가 진다 — Alchemist 가 저작 시점에 표기 변형을
  미리 나열해 두고 `LIKE` 가 그것을 잡는 구조.

즉 색인 비용은 내면서 이득은 0 이고, spec §4.1 은 "content BM25 full-text" 를 *현재 능력*으로 적고
있어 실제와 어긋나 있었다.

방아쇠는 **alias 열거의 천장**이다. 저작자가 미리 떠올린 표기만 잡히므로 digest 수와 표현 다양성이
늘수록 누락이 는다. 목표는 "retrieval 하나로 원하는 문서를 다 찾는 것" 이 아니다 — 그건 어느 RAG 도
못 한다. **read-time 랭킹 축을 하나 더 얹어, write-time 열거에만 걸려 있던 하중을 나누는 것**이다.

## 2. 결정 / Decision

### D1. BM25 를 EK 발견의 1급 축으로 승격한다

agent 가 `ek_catalog` 조회에서 BM25 점수를 쓸 수 있게 노출한다. **노출 방법은 구현 자유**다 — 제약은
하나, **내부 물리 테이블 이름을 프롬프트·agent SQL 에 싣지 않는다**(I14 유지). 별칭 매크로·뷰 확장·
전용 함수 무엇이든 그 제약만 지키면 된다.

> 구현(2026-08-10): 세션 TEMP MACRO `ek_score(name, query)` 가 `fts_main_<물리표>.match_bm25` 를
> 감싼다 — 세션 뷰와 같은 연결에 서고 물리 이름은 그 뒤에 남는다. **점수는 서브쿼리에서 먼저 계산해야
> 한다** — 이 매크로는 correlated subquery 로 확장되므로 바깥 `WHERE` 에 `ek_score(…) IS NOT NULL` 을
> 직접 쓰면 DuckDB 가 dependent join 으로 재작성해 **아무것도 걸러내지 않는다**(전 행 통과, 무증상).

### D2. LIKE 를 대체하지 않고 **병용**한다

BM25 가 `LIKE` 를 밀어내지 않는다. 발견 표면은 둘을 함께 쓴다. 하중이 둘이다 — (a) 한국어 recall(§3.1),
(b) 색인 지연 흡수(§3.2).

### D3. 재색인은 near-real-time 을 허용한다

모든 변경에 동기 재색인을 요구하지 않는다. DuckDB FTS 는 증분 삽입이 없어 `create_fts_index(overwrite=1)`
전량 재구축이 유일한 갱신 수단이므로, 재색인 시점을 운영 파라미터로 둔다.

> 구현(2026-08-10): 그 "운영 파라미터" 는 **on/off 스위치가 아니라 갱신이 조회 시점 lazy 라는 사실**
> 이다. digest 가 바뀌면 재색인은 예외 없이 함께 돌되, 도는 시점은 다음 조회이고 그 사이의 편집은
> 세대 대조 한 번에 합쳐져 재색인 1회가 된다. 승격 전에 있던 `quvi.ek.catalog.fts-reindex-on-change`
> 는 **제거했다** — 재색인의 유일한 다른 계기가 rebuild(cold start·404·손상)뿐이라 그 스위치의 off 는
> 지연이 아니라 "다음 장애까지 stale" 이었고, 낡은 코퍼스로 매긴 랭킹은 증상이 없다. D5 가 없애려는
> 조용한 퇴화를 노브 형태로 남겨 두는 셈이었다.
>
> 비용 실측(engine venv, DuckDB 1.1.3 / linux_amd64, 한영 혼용 합성 본문) — 편집 1건당 전량 재색인:
>
> | digest | body | 본문 총량 | 재색인 |
> |---|---|---|---|
> | 100 | 4KB | 0.4MB | 262ms |
> | 500 | 4KB | 2.0MB | 735ms |
> | 2,000 | 4KB | 7.8MB | 2.4s |
> | 2,000 | 16KB | 31MB | 8.9s |
>
> 이 지연은 **편집한 사람이 아니라 편집 이후 첫 조회자**가 문다(lazy). 현행 최대 연결이 81건이라
> 지금은 ~250ms 이고, 초 단위로 올라가는 구간은 본문 수십 MB 다. 거기 도달하면 답은 스위치가 아니라
> 비동기 재색인이거나 색인 대상 축소(예: `body` 제외)다 — 둘 다 별도 결정으로 온다.

### D4. 확장 바이너리 반입은 제약이 아니다

`fts` 는 pip 패키지의 일부가 아니라 별도 플러그인 바이너리이고 런타임 `INSTALL` 은 air-gap 에서
불가하다. 이미 `engine/Dockerfile` 이 빌드 시 설치해 이미지에 굽는다. 그리고 EK 는 공유 object
store(번들 SeaweedFS, ADR 0047)를 이미 고객사에 반입하는 배포 형상이다 — 플러그인 하나가 **새 부류의
요구를 만들지 않는다.** 배포 문서의 관심사이지 도메인 invariant 가 아니므로 spec 에 적지 않는다.

### D5. 승격 시점에 "조용한 퇴화" 세 곳에 신호를 붙인다

지금은 FTS 부재가 무해하지만(아무도 안 쓴다) 승격 후에는 검색 품질이 **말없이** 떨어지는 경로가 된다.
셋 다 실패해도 소리가 안 나는 종류다:

1. `engine/Dockerfile` 의 확장 설치가 `|| echo` best-effort 라 **빌드가 절대 안 깨진다** — 빌드 머신
   오프라인·CDN 미제공이면 fts 없는 이미지가 조용히 나간다. hard-fail 로 바꾼다.
2. 구워 둔 경로가 **버전·플랫폼 핀**(`~/.duckdb/extensions/v{ver}/{platform}/`)이라 duckdb 버전 상향이
   그것을 무효화하고 말없이 LIKE 로 떨어진다. 기동 시 `LOAD fts` 결과를 로그·헬스에 노출한다.
3. `engine/Dockerfile.compile`(nuitka 온프렘 빌드)에는 확장 반입이 **아예 없다.**

### 기각한 것

- **BM25 단독(LIKE 대체)** — 한국어 recall 이 지금보다 후퇴한다(§3.1). 미색인 행이 결과에서 아예
  사라지는 실패 모드도 따라온다(§3.2).
- **형태소 분석기(kiwi·mecab)** — 품질은 가장 좋다. 사전 번들 + 네이티브 의존성이 보수 deps 원칙과
  ADR 0027 §5 의 "파서가 전부 순수 Python(네이티브 면 작음)" 논거를 깬다. 필요가 실증되면 재검토.
- **n-gram(bigram) 파생 색인 컬럼** — 조사 문제를 색인 쪽에서 푸는 표준 우회. LIKE 병용이 같은 recall 을
  더 싸게 주므로 지금은 불필요하다. 나중에 필요해져도 catalog 스키마 변경 하나라 미루는 비용이 안 는다.
- **alias 폐지** — BM25 도 토큰 매칭이라 줄임말·한영 변형은 여전히 write-time 열거가 진다. 둘은 대체가
  아니라 보완이다.

## 3. 근거 / Why

### 3.1 한국어 조사 — BM25 단독은 지금 LIKE 보다 못 찾는다 (실측)

DuckDB FTS 토크나이저는 한국어를 공백으로만 자른다. 그래서 색인 term 이 조사가 붙은 어절 그대로다 —
`매출액은` · `매출액과는` · `휴가는` · `직원에게` · `부가세를`.

| 질의 | BM25 | LIKE |
|---|---|---|
| `연차` | 1건 (본문에 `연차 휴가` 로 어절이 떨어져 있어 우연히 일치) | 1건 |
| **`매출액`** | **0건** — 본문 두 곳에 있는데도 | 2건 |
| `annual leave` | 정상 | 정상 |

BM25 는 정확 토큰 매칭이라 `매출액` ≠ `매출액은` 이다. 영어는 문제가 없다. 도메인 지식의 주 언어가
한국어이므로 **BM25 로 LIKE 를 대체하면 recall 이 후퇴한다.** 두 방식의 실패 모드가 직교하므로
(BM25 = 어형 변화에 약함 / LIKE = 랭킹 없음·부분 문자열 오탐) 병용이 정합이다.

### 3.2 병용이 재색인 지연의 실패 모드를 낮춘다 — D2 와 D3 은 한 묶음이다

BM25 단독이면 `WHERE score IS NOT NULL` 이 **미색인 행을 결과에서 완전히 제거**한다. 방금 저작한
digest 가 "랭킹이 낮다" 가 아니라 **"존재하지 않는다"** 가 된다 — 전량 스캔인 지금의 LIKE 보다도
나쁘다. LIKE 를 병용하면 미색인 행이 LIKE 로 걸리므로, 지연의 대가가 "랭킹에 못 뜸" 으로 낮아진다.

**D3(지연 허용)이 안전한 것은 D2 때문이다.** 둘을 따로 채택할 수 없다.

색인 지연 자체는 결함이 아니다 — 색인이 원본과 시차를 갖는 것은 모든 retrieval 시스템의 정상 운영
조건이며, 그것을 이유로 색인을 포기하는 것이 거꾸로다.

### 3.3 확장 반입이 왜 제약이 아닌가

DuckDB 확장은 코어 엔진과 별개 바이너리이고 첫 `INSTALL` 에 `extensions.duckdb.org` 에서 받는다 —
"런타임에 인터넷에서 받아오는 플러그인" 이라는 *형태*가 air-gap 과 안 맞을 뿐, 희귀한 의존성이 아니다
(Postgres 확장과 같은 성격). 그리고 (a) 빌드 시 굽는 것으로 이미 닫혀 있고, (b) EK 는 번들 SeaweedFS
바이너리 반입을 이미 전제한다. 새 부류의 배포 요구가 아니다.

## 4. 함의 / Consequences

- **`knowledge.md`** — §4.1 "검색 능력" 이 *현재 실제*(facet + `LIKE`; BM25 색인은 만들어지되
  발견 표면에 노출되지 않음)로 정정된다. D1 구현 후 그 문장이 BM25 병용으로 갱신된다. Appendix Open
  questions 의 "BM25 를 쓰는가" 는 이 ADR 로 닫히고, relevance 튜닝(stemmer·id 유일성)과 vector 확장은
  열린 채 남는다. **invariant 는 바뀌지 않는다** — I14(내부 id 비노출)·I15(tool-call only)·I12(런타임
  우선)는 그대로이며 D1 이 그 안에서 이뤄진다.
- **`deployment.md`** — engine 이미지의 fts 확장 반입은 이미 사실이다. D5 의 신호(빌드 hard-fail·기동
  로그·`Dockerfile.compile` 반입)는 승격 구현과 함께 들어간다.

## 5. 의도된 비대칭 / 예외

- **런타임(세션 첨부) catalog 행은 FTS 색인 대상이 아니다.** agent 는 `WHERE is_runtime` 으로 그 행에
  직접 닿고 위치 우선권은 I12 가 별도 채널로 보장하므로 랭킹이 필요 없다. 넣으면 doc id(`name`)가
  동명 영구 행과 충돌한다.
- **BM25 와 LIKE 를 같은 질의에 함께 싣는 것은 중복이 아니다** — §3.1·§3.2 의 서로 다른 두 하중을
  각각 진다. 한쪽을 "정리" 하면 그 하중이 드러나지 않은 채 사라진다.

## Appendix

### 실측 (engine venv, DuckDB 1.1.3 / linux_amd64)

- **한국어 토크나이징**: `stemmer='none', stopwords='none'`(현행 호출)로 색인한 term 예 —
  `근속` `매출액과는` `매출액은` `부가세를` `연차` `연차규정` `직원에게` `휴가는`. 비ASCII 가 통째로
  버려질 것이라는 우려는 사실이 아니었다(한글 토큰은 정상 수록). 문제는 **조사 교착** 하나다.
- **확장 반입**: `fts` 는 Python 휠에 내장돼 있지 않다. 확장 디렉토리를 비우고
  `autoinstall_known_extensions=false` 로 두면 `LOAD fts` 가 실패한다. 다운로드 산출물 20MB, 경로는
  `~/.duckdb/extensions/v1.1.3/linux_amd64_gcc4/fts.duckdb_extension` — **버전·플랫폼 핀**이라 duckdb
  상향이 구워 둔 확장을 무효화한다(D5 ②의 근거).

### Changelog

- **2026-08-10** — 구현. D1 은 `ek_score` TEMP MACRO 로, D2 는 quvi keyword baseline·agent 프롬프트가
  두 항을 `OR` 로 잇는 형태로, D5 는 Dockerfile hard-fail·`/health` 의 `ek-bm25` feature·
  `Dockerfile.compile`+`nuitka.sh` 확장 반입으로 각각 착지했다. 구현 중 발견한 함정 하나를 D1 에 적어
  뒀다 — 매크로를 바깥 `WHERE` 에 직접 쓰면 필터가 무증상으로 무력화된다. 병용의 근거(§3.1 조사 교착)와
  이 함정은 `engine/tests/test_duckdb_catalog_bm25.py` 가 실제 DuckDB 위에서 잠근다. D3 은 재색인
  on/off 노브를 없애고 lazy 갱신 하나로 정리하면서 비용을 실측해 근거로 남겼다.
- **2026-08-02** — 신규 작성. ADR 0041 이 만들어 둔 FTS 색인에 소비자가 없다는 것(색인 비용은 내면서
  이득 0, spec §4.1 은 쓰는 것처럼 적혀 있음)을 발견해 승격을 결정. 한국어 조사 실측이 "BM25 단독"을
  기각하고 LIKE 병용(D2)을 강제했으며, 그 병용이 다시 재색인 지연 허용(D3)을 안전하게 만든다는 연쇄가
  이 ADR 의 축이다. 확장 바이너리 반입(D4)은 처음에 제약으로 의심했으나 이미 Dockerfile 이 처리 중이고
  SeaweedFS 반입 전제와 같은 부류라 제약이 아님을 확인했다.
