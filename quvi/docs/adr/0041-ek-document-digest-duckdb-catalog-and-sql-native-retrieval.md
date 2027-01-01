# 0041. 문서형 EK digest의 DuckDB catalog projection + SQL-native 조회 — Decision Record

> ⚠️ **Partially superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the Note catalog table, the digest/Note authoring and the SQL-native read of Note bodies are retired; what stands is
> that the agent finds prose through SQL, now by two functions on the Document Index (`DOCUMENT_SEARCH`,
> `DOCUMENT_READ`).

> ⚠️ **Partially superseded by ADR [`0107`](0107-ek-digest-search-metadata-axes-retired.md)** (2026-08-10) — §2 D2 의 category·entity·alias 3축과 그것이 정착시킨 Iα 가 폐기된다. catalog projection 자체(Iβ·Iγ·SQL-native 조회)는 그대로 유효하며, 폐기된 것은 저작자가 손으로 분류·별칭을 열거하던 축뿐이다.
> ⚠️ **Partially superseded by ADR [`0139`](0139-note-catalog-is-a-listed-table-not-a-prompt-constant.md)** (2026-09-10) — §5 의 "`ek_catalog` 는 고정 프롬프트 상수" 가 대체된다: 카탈로그는 검색 가능한 노트가 있는 도메인에서 테이블 목록과 스키마 조회에 고정 스키마로 오른다. SQL-native 조회·발견 단일 표면·regenerable 파생은 그대로 유효하다.
> Date: 2026-07-04
> 영향 도메인: `knowledge.md` (I1·I2·I12·§4.1·§4.7 개정 + 신규 invariant), `federation.md` (참조)

## 1. 맥락 / Context

현재 EK 조회 모델(knowledge.md):

- agent 는 `List`(인자 없는 전체 나열, §4.1) → `Get`(digest body) 로 카탈로그를 발견/열람한다(I1·I2).
- 문서형(DOCUMENT) digest 의 body 는 RDB `quvi_text_store`(custody floor, I26)에 산다. DuckDB backing 은 **구조화(STRUCTURED) origin 에만** 붙는다(I17·I20).

세 가지 문제가 겹친다.

1. **scale — 발견이 dump 다.** `List` 는 인자 없이 카탈로그 전체를 나열한다(§4.1). digest 가 수천으로 늘면 전체 description dump 가 context 를 폭증시킨다. 좁혀서 찾는 수단이 없다.
2. **search — RDB 로는 원리적으로 불가능하다.** 문서형 body 는 RDB 에만 있어 content 검색(FTS·유사도·semi-structured)이 안 된다. 그리고 이건 구현을 안 한 게 아니라 **vendor-neutral RDB 로는 portable 하게 구현할 수 없는 종류의 일**이다(ANSI SQL 에 portable FTS/vector 없음 — `CLAUDE.md` DB 호환 제약). text_store 는 durable *저장* 은 주지만 *검색* 은 못 준다.
3. **structure — 선별을 도울 categorization 이 없다.** 문서형 digest 는 name+description+body 2-tier 뿐이라(§2), "무엇에 관한 것인지" 로 좁혀 고를 축이 없다.

## 2. 결정 / Decision

**채택한다.**

1. **문서형 digest 에 파생 검색 projection 을 추가한다 — DuckDB `ek_catalog`(db_connection 별 1개).** RDB `quvi_text_store` 는 canonical/custody floor 로 **유지**한다(SoR 불변). `ek_catalog` 는 RDB SoR 에서 **regenerable 한 파생 cache** 다 — I17 의 "canonical=quvi, DuckDB=evict 가능 파생물" 모델을 구조화에서 문서형으로 확장한 것.
2. **digest 에 categorization metadata(category·entity·alias)를 Alchemist 가 저작 시 함께 쓴다.** coarse `kind`(기존) + emergent **entity**(정체성) + **alias** 열거(skill trigger 방식 = recall). fixed fine taxonomy 는 두지 않는다.
3. **sqlAgent 의 EK 조회를 SQL-native 로 전환한다.** 문서형 `List`/`Get` 을 sqlAgent 도구 표면에서 은퇴시키고 → `ExecuteSql(SELECT ... FROM ek_catalog WHERE ...)` **하나가 "발견 + 문서 읽기" 를 대체**한다. 구조화 데이터는 catalog 가 `data_table` 을 주고 `GetTableSchema`+`ExecuteSql`(기존 경로, I20). `GetOrigin` 은 유지. **전체 나열은 agent 도구에서 Assayer/admin 의 내부 SQL 로 이관**한다. 검색은 **DuckDB `fts`(BM25 full-text lexical) + faceted(category/entity/alias)** 로 하고, vector/semantic 은 committed 아님(후속) — retrieval 은 후보를 좁히는 단계이고 최종 선택은 LLM 이 하므로 lexical recall 로 충분하다(§3).
4. **Assayer 가 category/alias 도 검증한다.** (a) origin↔category fidelity + (b) alias coverage 는 §4.6 checksum pre-filter 통과분에 얹는다. (c) cross-digest dedup(중복 category/entity 병합)은 **authoring-time point-check(§4.4)** 로만 한다 — 전수 background sweep 은 두지 않는다(ADR 0028 §3 phantom-drift 거부 준수).

**버린다.**

- **`List`/`Get` 을 유지하고 projection 을 그 밑에 까는 안(Option A).** invariant 를 안 건드리는 장점이 있으나 표현력과 "단일 SQL 멘탈모델" 을 잃는다. `ExecuteSql` 라우터가 이미 table-name 기반이라 SQL-native 가 더 자연스럽다(§3).
- **DuckDB 를 SoR 로 승격.** 단일 파일·포맷 버전 breaking·backup/HA 부재·민감 데이터 이중 사본(governance). RDB canonical 유지가 우월(I17·ADR 0037 custody floor).
- **"metadata 를 DuckDB 에 체계적으로 저장" 이라는 근거.** 정형 metadata(category/entity/alias)는 RDB 가 native·vendor-neutral 하게 저장한다. DuckDB 의 하중 이유는 *검색* 하나뿐이다(D5).

## 3. 근거 / Why

- **검색 ⊥ vendor-neutrality 가 부등호를 결정한다(D5).** content FTS/유사도/semi-structured 는 ANSI-portable 하게 구현 불가 → 반드시 우리가 고른 엔진(DuckDB)에 있어야 한다. 이건 I26/ADR 0037 의 "EK 는 데이터 레이크가 아니다 / 관계형 이점 0 인 tier 를 부풀리지 않는다" 와 **같은 논리를 검색 축에 적용**한 것 — metadata 는 RDB, 검색만 DuckDB. 그래서 새 store 를 만드는 게 아니라 기존 파생-cache 원리(I17)를 확장한다.
- **SQL-native 가 자연스러운 이유.** `ExecuteSqlHandler`/`ExternalKnowledgeQueryRouter` 는 이미 **참조 테이블 이름을 registry 에서 lookup 해 backend 를 판정**한다(구조화 EK→DuckDB, I20). `ek_catalog` 를 DuckDB 테이블로 두면 기존 라우터로 자동 라우팅되고, agent 는 이미 능숙한 SQL 루프를 재사용하며, 별도 List/Get 도구 표면이 줄어든다.
- **categorization 이 부등호를 결정한다(D2).** 검색 이득의 1차는 eval/drift scaffold(scale 무관 — §4c coherence·drift 가 이미 요구), 2차는 scale 넘는 faceted retrieval. authoring 이 이미 아는 구조(entity/alias)를 prose 에 녹이면 downstream 이 재추론해야 한다 — queryable 하게 persist 하는 게 자연스럽고, flat-prose-only 가 오히려 낭비다.
- **(방향 전환) 초기엔 Option A(List 유지)가 invariant 보존이라 권장했다.** 그러나 라우터가 table-name 기반이고 catalog 스키마를 **name-only 로 설계**하면 I14 는 만족되며, I12(런타임 우선)는 `is_runtime` 컬럼+강제 정렬로 재표현 가능함이 코드 확인(`ExternalKnowledgeQueryRouter` 는 이미 런타임 우선 선례 보유)으로 드러났다. 즉 "invariant 를 깬다" 가 아니라 "List 가 강제하던 보장을 다른 곳에서 **재표현**한다" 였다. 그 비용은 코드 대조 결과 당초 표현("설계 2")보다 크다 — spec 개정 + read/write engine 엔드포인트 + catalog 404 복구 dispatch + 런타임-문서 인메모리→DuckDB 이관 + freshness 세대원 신설. 그럼에도 **라우터·SQL 루프 재사용 + 도구 표면 축소** 이득이 우세해 부등호는 유지된다(SQL-native 채택).

- **검색은 BM25(lexical)로 충분하다 — retrieve-narrow → LLM-select (Q3 근거).** EK retrieval 은 quvi 의 SL model/expression retrieval 과 **같은 구조**다 — `ExpressionRetrievalApplier` 는 BM25 로 top-K 후보만 좁히고(K 이하면 전량 후보) 최종 선택은 LLM 이 한다. 즉 retrieval 이 담당하는 건 *recall*(관련 digest 를 후보에 넣기)이고 *precision*(최종 픽)은 LLM 몫이다. lexical 의 약점(공유 토큰 0 인 순수 의미 paraphrase)은 EK 에서 좁다 — **작은 per-dbConnection corpus**(전량 후보 가능) + **alias 열거**(수동 synonym expansion) + **faceted exact-match** 가 recall 을 덮는다. LLM 은 후보 안에서만 고르므로 recall miss 는 못 메우지만, 그 잔여는 **fallback-to-origin 율**로 관측되고 그때 vector(DuckDB 내부 `vss`/`FLOAT[]`+`array_cosine_similarity`, **별도 store 아님**, 임베딩 모델만 추가)를 검토한다. **quvi BM25 재사용은 기각** — SL retriever 는 `versionId` 키 JVM 메모리 캐시(자체 `invertedIndex`+`BM25Scorer`)라 version-free EK(I5)와 안 맞고, 별도 JVM 인덱스/corpus 로딩을 지며, 발견을 Java 경로로 갈라 SQL-native(D4)를 깬다. DuckDB `fts` 는 역인덱스를 projection 데이터 옆(같은 파일)에 두고 인덱싱을 DuckDB 가 관리한다.

## 4. 함의 / Consequences

- **`knowledge.md`** (2026-07-05 정착 완료 — 아래 개정/신규가 본문에 반영됨; 설계 draft `_drafts/ek_catalog_projection.md` 는 제거):
  - **I1 개정** — 문서형 발견/읽기 도구가 `List`/`Get` → `ExecuteSql(ek_catalog)`. "digest 단위로 본다" 는 유지되나, sqlAgent 표면에서 발견은 catalog SQL 이다.
  - **I2 개정** — 카탈로그 제시가 `List` → `ek_catalog` SELECT. origin 은 여전히 digest 경유 `GetOrigin`(I3 불변).
  - **I12 재표현 (within-scope)** — 런타임 우선이 `List` 응답 무조건 상단 → `ek_catalog.is_runtime` + 프롬프트 mandated `ORDER BY is_runtime DESC` + 결과 page runtime-first 재정렬. 단 agent 자신의 `WHERE`/`LIMIT` 이 배제한 런타임 행은 범위 밖 = **within-query-scope 우선**(List 의 무조건 주입과 의도된 차이 — SQL-native 는 비침투적 rewrite 없이 무조건 주입 불가). 런타임 행은 같은 catalog 파일에 `session_id` 로 적재되고 engine 이 연결-로컬 TEMP VIEW 로 세션 스코핑한다(ATTACH 불가 대응, I1 uniformity 보존).
  - **I14 준수** — `ek_catalog` 의 agent-visible 스키마는 name-only(내부 id 비노출).
  - **§4.1 대체** — `List` 도구(인자 없는 전체 나열) → `ek_catalog` 조회. 전수 나열은 내부(Assayer/admin) SQL 로 이관.
  - **§4.7 개정** — 구조화 발견이 `ListExternalKnowledge → GetExternalKnowledge` → `ek_catalog` SELECT(→ `data_table`). 질의(I20)·federation(I21) 는 불변.
  - **신규 invariant** — (α) category/entity/alias 는 Alchemist 저작물이며 Assayer 가 검증한다; (β) `ek_catalog` 는 문서형 digest 의 db_connection 별 regenerable 파생 검색 projection 이고 canonical 은 RDB 다; (γ) DuckDB 가 digest 에 관여하는 근거는 vendor-neutral RDB 가 못 하는 *검색* 이다.
- **`federation.md`** — 메인 ⋈ EK 라우팅(I21) 불변. `ek_catalog` 는 라우터가 인지하는 새 DuckDB 테이블(system-owned, origin-backed 아님).
- **관계된 ADR (대체 아님, 확장)** — 0017(off-WS 첨부 staging)·0021(scale-out coherence — catalog freshness 가 이 세대-대조 모델 준수)·0028(assayer/digester — category 검증 확장, 전수 sweep 금지 준수)·0030(state-sharing/recovery — catalog 는 regenerable, rt- 는 recovery 제외)·0034(origin-body blob)·0036(storage-destination-per-dbconn)·0037(textstore custody floor — SoR 유지).

## 5. 의도된 비대칭 / 예외

- **구조화 EK**: DuckDB 에 *데이터 테이블* + catalog 에 *포인터*(`data_table`). **문서형 EK**: DuckDB 에 *content 사본* + catalog 에 *body/metadata*. 둘 다 `ek_catalog` 로 **발견은 단일**, 데이터 질의만 갈린다.
- `ek_catalog` 는 DuckDB 에 있으나 **SoR 가 아니다**(RDB canonical). "DuckDB 에 있는데 왜 SoR 아님?" 은 regenerable 파생이라는 의도된 비대칭 — I17 과 동형.
- `GetTableSchema`: 메인 테이블은 SL-enriched, EK 데이터 테이블은 raw DuckDB 스키마, `ek_catalog` 는 고정 프롬프트 상수 — 셋 다 다른 shape 이며 의도된 것.

## Appendix

### 결정 로그 (2026-07-04)
- **ek_catalog scope** = db_connection 별 1개 (`structured_table` 격리 패턴 준수).
- **projection 수명** = 영구 digest → 영구 catalog(regenerable, `ek-catalog-{dbConnectionId}`), 런타임 digest → 같은 파일에 `session_id` 로 적재·세션 종료/TTL evict(recovery 제외, ADR 0030 §5; 세션 격리 = engine TEMP VIEW).
- **런타임-문서 경로 이관(코드 대조)** = 현재 런타임 문서는 인메모리 `RuntimeKnowledge`(DuckDB 미접촉, 은퇴 예정 `List` 가 메모리에서 노출)다. catalog 전환 시 **인메모리 → `catalog_upsert`(session_id) + 세션 evict 로 이관** — I1 uniformity(단일 `ek_catalog`)의 대가. 대안(런타임만 인메모리 유지 + 별도 read 표면)은 uniformity 훼손이라 기각. upload→upsert / session-end→evict 훅 신설, evict best-effort + 주기 청소 백스톱.
- **catalog freshness 세대원(코드 대조)** = `quvi_ek_mutate_history`(=`origin_id`+`structured_table_id` 스코프 구조화 L1 로그, 문서 저작에 안 틱함) **재사용 불가**. dbConnection-키 `max(updated)`/버전 over digest+entity+alias 를 세대원으로 신설. scale-out 대조는 I25·ADR 0021 모델 준수하되 게이트는 구조화 `ensureFresh`(originId 키) 재사용이 아니라 별도.
- **catalog 404 복구(코드 대조)** = `RematerializeService.withRecovery` 는 `parseOriginId` 가 `ek-catalog-` 를 비숫자로 보고 rethrow + STRUCTURED-전용이라 재사용 불가 → catalog 분기 전용 복구 wrapper(`rebuild(dbConnectionId)`). cold-start 도 이 경로로 자가 생성.
- **문서 List/Get 은퇴 시 자동 보존 안 되는 3분기(코드 대조)** = capability 는 catalog SQL 로 보존되나 아래 3개는 명시 조치로 재현한다. (1) **name-shadow**(`List:71` 동명 runtime 이 permanent 가림) → engine TEMP VIEW 에 `name` 별 `is_runtime DESC` dedup(runtime-wins). (2) **런타임 문서 거주지**(`Get:55`/`GetOrigin:54` in-memory `RuntimeKnowledge` read) → move 아니라 **dual residence(memory 유지 + catalog mirror)**, GetOrigin 무변경. (3) **Get→originNames→GetOrigin drill-down**(`Get:76` `Body.originNames()`) → catalog **`origin_names` 컬럼**(origin *이름* 이라 I14 위반 아님)로 대체, GetOrigin 인자 규약 무변경. 이 3건이 "문서 경로도 전 분기 보존" 을 성립시키는 잔여 조건이었다.
- **잔여 재표현 2개** = I12(`is_runtime` 강제 정렬)·I14(name-only 스키마).
- **vocabulary** = 새 축은 "category/entity/alias" — I16 의 "구조화 판정(classification)" 과 다른 개념이라 용어 재사용 금지. digest store 를 "정본" 이라 부르지 않음(정본 = origin, I3).
- **검색 mechanism(Q3 확정)** = baseline DuckDB `fts`(BM25 lexical) + faceted. vector 는 defer(recall miss = fallback 율 관측 시, DuckDB 내부 `vss`/array — 별도 store 없음, 임베딩 모델만 추가). 근거 §3(retrieve-narrow→LLM-select). quvi BM25 재사용 기각(I5 version-free 불일치·별도 JVM 인덱스·SQL-native 훼손).
- **engine 제약이 규정한 설계** = engine write 연결은 `ATTACH`/`COPY`/`read_csv`/`INSTALL` 차단(fs-escape). 그래서 (1) runtime overlay 는 별도 파일 ATTACH·UNION 이 아니라 **같은 catalog 파일 + `session_id` + engine 연결-로컬 TEMP VIEW** 로 스코핑(I1 uniformity 보존), (2) `fts` 는 런타임 INSTALL 대신 **engine 이미지 번들**(air-gap), (3) RDB-행→DuckDB 는 신규 엔드포인트 family — write `/duckdb/materialize`·`catalog_upsert`·`catalog_delete_session` **+ read `/duckdb/catalog_query`**(세션 TEMP VIEW 를 한 연결에서 만들고 그 위에 agent SQL 실행) — 로 한다. 기존 `ingest`(파일)·`mutate`(행)로 catalog 생성이 불가하고, 기존 `/duckdb/query` 는 **session_id 미수용 + `include_rowid` L1 편집 read 경로**라 세션-스코핑 catalog 조회에 재사용 불가.

### Changelog
- **2026-07-04** — 신규 작성. 9-turn 설계 심화 + 기존 EK ADR(0020~0037)·spec invariant 대조 reconcile 결과. Option A→B 방향 전환 근거 §3 포함.
- **2026-07-05** — 전 Phase(0~6) 구현 완료 + `knowledge.md` 정착(I1·I2·I12 본문 교체, Iα·Iβ·Iγ 신설, §4.1·§4.2·§4.7 개정, §4.4·§4.6·§2·§5·§6·Glossary·Cross-reference 동기화). Status 제안→채택, 설계 draft `_drafts/ek_catalog_projection.md` 제거. **구현 편차 2건(spec 은 as-built 반영)**: (a) 저작 후 *증분 upsert* 대신 **조회-시점 세대-게이트 + 404 rebuild** 로 통일(freshness self-healing, 배선 1곳) — 위 결정 로그의 upload→upsert 훅은 미채택. (b) 런타임 문서 미러는 **조회-시점 idempotent 재미러**(upload 훅 아님)이고 **session-end evict 훅·주기 sweep 은 미배선** — Iβ(런타임 세션 종료/TTL evict) 대비 gap 은 후속으로 분리(출처 finding `intent_external_knowledge_001`, spec-leads-code).
