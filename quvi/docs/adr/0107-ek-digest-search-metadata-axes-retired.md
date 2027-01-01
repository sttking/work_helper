# 0107. EK digest 검색 metadata 축 폐기 — category·entity·alias 3축 제거, recall 은 색인이 진다 — Decision Record

> ⚠️ **Partially superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the Note authoring part is retired; recall resting on a lexical index stands, and the description is now written by
> an LLM per document at indexing (the Document Indexer), not authored by a curator.

> Date: 2026-08-10
> 영향 도메인: knowledge.md (Iα 폐기 · Iβ·Iγ 개정 · §2 어휘 · §4.1 고정 스키마 · §4.4 저작 · §5), knowledge_assay.md (§4.1 검증 항목), knowledge_storage.md (커밋 메타 목록)
> 관계: ADR `0041-ek-document-digest-duckdb-catalog-and-sql-native-retrieval` 이 신설한 세 축(Iα)을 **폐기**한다. ADR `0067-ek-catalog-bm25-with-like-fallback` 의 D1·D2(BM25 승격 + LIKE 병용)는 **그대로 유지**하되, 그 §2 "기각한 것 — alias 폐지" 의 전제("recall 은 write-time 열거가 진다")를 **반전**한다. 소비자 없는 축을 예약으로 존치하지 않는다는 판단은 ADR `0079` §2 와 같은 논리.

## 1. 맥락 / Context

ADR 0041 이 `ek_catalog` 를 세우며 digest 에 검색용 metadata 3축을 신설했다 — coarse `category`(1개),
emergent `entity`(N개), recall 용 `alias`(N개). 설계 논거(Iα)는 "fixed taxonomy 는 새 도메인에 안 맞고
순수 free tag 는 수렴하지 않아 죽는다 → coarse-fixed + emergent-entity + alias-recall 의 혼합, 그리고
저작값에 대한 검증 루프가 그것을 성립시킨다" 였다.

**운영 데이터가 그 혼합이 성립하지 않았음을 보인다.** 사내 지식 연결(db_connection 15) digest 81건:

| 축 | 미저작 | 저작됨 |
|---|---|---|
| `category` | 34 (42%) | 47 — 라벨 23종, 그중 14종이 digest 1건 |
| `entity` | 33 | 47 (3개 이상) · 1~2개는 1건뿐 |
| `alias` | 34 | 46 (3개 이상) · 1~2개는 1건뿐 |

- **`entity` 와 `alias` 는 같은 것을 적고 있다.** 같은 digest 에서 두 테이블에 **문자열까지 동일한 값**이
  35건(`rls`·`pkce`·`에듀파인`·`map-reduce`·`구조화 출력`…). 분포도 한 코호트다 — 한쪽이 채워지면 다른
  쪽도 채워지고, 비면 같이 빈다(중간 구간이 각각 1건).
- **`entity` 는 facet 이 되지 못했다.** digest 2건 이상이 공유하는 값은 33종뿐이고 나머지는 전부 단일
  digest 다. 값 개수 ≈ 문서 개수면 그것은 분류축이 아니라 문서별 키워드 가방이며, `WHERE entity='pkce'`
  는 1행을 준다 — `name` 매칭보다 나을 게 없다.
- **`category` 는 수렴하지 못했다.** 저작본 47건에 라벨 23종이고 동의어 클러스터가 육안으로 보인다:
  `운영`/`사내운영`/`조직운영`/`운영도구` · `개발`/`개발 가이드`/`기술` · `제품`/`제품기능`/`제품설계` ·
  `도메인`/`도메인지식`/`사내지식`. 저작 프롬프트가 "같은 라벨을 재사용해 묶이게 하라"고 **명시**하는데도
  (`alchemist.system.prompt:61`) 이렇게 갈렸다.

코드 쪽 사실도 설계 의도와 어긋나 있었다:

- **검색 시점에 세 축은 구별되지 않는다.** FTS 사양이 `name·description·body·entity·alias·category` 를
  가중치 없는 동급 6컬럼으로 넘기고(`EkCatalogProjectionService.java:74`), keyword baseline 은 셋을 같은
  `LIKE` 로 OR 하며(`EkCatalogSearchService.java:127-129`), agent 프롬프트도 "category/entity/alias/
  description/body 에 걸리도록"이라고만 말한다(`sql_agent.system.prompt:20`). admin 표면도 통합 키워드
  박스 하나다(`ek.html:96`).
- **Iα 가 `entity` 에 부여한 차별화 축(cross-digest 정합 검사)은 구현이 없다** — 코드 전역에 그 판정이
  존재하지 않는다.
- **Assayer 의 검증 루프는 교정하지 않는다.** fidelity/coverage drift 를 발견해도 무인 수정 금지이고
  escalate 만 한다(`assayer.system.prompt:30`). Iα 가 "이 축을 성립시킨다"고 지목한 루프가 실제로는
  사람에게 넘기는 통보다.
- **`category` 의 유일한 비검색 용도**는 저작 시점 중복 경고다 — 같은 연결·같은 category point lookup
  (`EkDigestService.java:1379` → `WriteDigestHandler.java:65`). 이 dedup 이 category 품질에 의존하는데
  그 품질이 위 표다: 42% 는 후보 0, 나머지는 갈라진 라벨 탓에 진짜 중복을 놓친다.

한편 recall 의 거처는 이미 옮겨졌다. ADR 0067 이 BM25 를 1급 축으로 승격(D1)하고 LIKE 와 병용(D2)하기로
결정했으며, 한국어 조사 문제의 실측도 그 §3.1 에 있다. 0067 은 그 시점에 "alias 폐지"를 기각했는데,
근거는 **"recall 은 여전히 write-time 열거가 진다"** 였다 — 위 데이터는 그 열거가 42% 에서 아예
일어나지 않고, 일어난 곳에서도 같은 값을 두 테이블에 복제하고 있음을 보인다.

## 2. 결정 / Decision

### D1. 세 축을 전부 제거한다

`quvi_ek_digest_entity`·`quvi_ek_digest_alias` 테이블과 `quvi_ek_digest.category` 컬럼을 폐기한다.
digest 의 저작 metadata 는 `name`·`kind`·`description`·`body` 로 돌아간다.

### D2. `ek_catalog` 고정 스키마는 7컬럼이 된다

`name, kind, description, body, data_table, origin_names, is_runtime`. agent 는 이 스키마를 프롬프트
상수로 알므로 프롬프트도 같이 좁아진다. FTS 색인 대상 컬럼도 `name·description·body` 로 줄되 **색인
자체는 남는다**(0067 이 그 소비자를 정했다).

### D3. 저작 도구 시그니처를 좁힌다

`WriteDigest(name, body, originFilenames)` · `EditDigest(name, oldString, newString, replaceAll?,
originNames?)`. 분류 인자와 그 저작 지침(`alchemist.system.prompt` 의 "Search-catalog fields" 절)을
제거한다.

### D4. 저작 시점 dedup point-check 을 제거한다

`findMergeCandidates` 와 `mergeCandidate` 응답 필드를 걷는다. 중복 저작 방어는 저작 전 목록 조회
(`ListDigest`)와 이름 충돌로만 남는다. **대체 수단을 지금 만들지 않는다** — 이름/본문 유사도 기반 중복
경고는 필요가 실증되면 별도 결정으로 온다.

### D5. 검증 루프에서 해당 항목을 걷는다

Alchemist 저작-직후 self-check 의 (a) fidelity·(b) coverage·(c) 근접 중복 point-check, Assayer 정비
pass 의 "search-catalog metadata drift" 항목을 제거한다. 남는 것은 **body ↔ origin 대조**다.

### D6. commit 스냅샷도 새 검색 형상에 맞춘다

`quvi_ek_commit_entry` 의 `category`·`entity_csv`·`alias_csv` 를 drop 한다. 항목이 들고 있는 것은
복원 대상이 실재하는 값 — `name`·`content_hash`·`digest_kind`·`description`·`meta_json` — 이다.
과거 checkpoint 의 세 값은 되돌릴 대상이 사라지므로 보존이 자산이 아니라 dangling 이다.

### 기각한 것

- **`alias` 만 남기고 `keywords` 로 재정의 + 필수화** — "본문에 없는 표현만 적는 필드"로 성격을 바꾸고
  optional 을 떼는 안. 42% 미저작의 원인 진단(optional = LLM 에게 skip)까지는 맞지만, 필수화가 사는
  것은 *채워짐*이지 *유용함*이 아니다. 이미 채워진 46건이 entity 복제였다는 사실이 그 간극을 보여준다.
  필수 슬롯은 빈칸 대신 무의미한 값을 부른다.
- **`category` 만 존치(dedup 용)** — dedup 이 category 품질에 의존하고 그 품질이 없다. 도구가 재료보다
  나을 수 없다.
- **`entity` 만 제거하고 `alias` 유지** — 두 축이 같다는 근거가 대칭이라 한쪽만 지울 논거가 없다.
  남는 쪽이 recall 을 실제로 지는지는 측정 대상이었고, 그 측정을 기다리는 대신 recall 의 거처를 0067 로
  일원화하는 쪽을 골랐다.
- **미사용이지만 예약으로 존치** — ADR 0079 §2 가 이미 거부한 패턴. 소비자 없는 축은 검증되지 않은 채
  썩고, 운영자에게 "분류돼 있다"는 착시를 준다.
- **taxonomy 를 고정 enum 으로 바꿔 수렴시키기** — Iα 가 태어날 때 이미 기각한 방향이고(새 도메인에
  안 맞음), 지금 데이터도 그 반대를 지지하지 않는다. 문제는 자유도가 아니라 **읽는 소비자가 없다는 것**이다.

## 3. 근거 / Why

- **facet 은 스키마가 아니라 값 분포가 만든다.** 컬럼을 파도 값이 문서마다 하나면 분류축이 아니다.
  `entity` 는 33종만 공유되고 나머지가 전부 싱글턴이라, 설계가 약속한 "faceted 선별"이 성립한 적이 없다.
- **두 필드가 같은 것을 재는지는 저작물이 답한다.** 사람이 설계 문서에서 "정체성 vs 별칭"을 아무리
  가르더라도, 저작자(LLM)가 같은 문자열을 양쪽에 35번 넣었다면 그 구분은 저작 시점에 존재하지 않는다.
  구분을 지탱하던 유일한 장치(Assayer 의 fidelity/coverage 2문항)는 교정 권한이 없다.
- **결정을 뒤집은 것은 새 측정이 아니라 저작물 관찰이다.** ADR 0067 이 alias 존치의 근거로 삼은 문장은
  검색 *메커니즘*에 대해서는 지금도 옳다(BM25 도 토큰 매칭이라 줄임말·한영 변형은 색인이 못 만든다).
  틀린 것은 그 앞의 전제 — **그 열거가 실제로 일어나고 있다**는 것이다. 메커니즘이 옳아도 재료가 없으면
  축은 서지 않는다.
- **지우는 비용이 지금 가장 싸다.** 세 축은 catalog 컬럼·commit 스냅샷·differ 엔트리·프롬프트 절·admin
  표면까지 다섯 곳에 퍼져 있고, digest 수가 늘수록 이 표면이 비싸진다. 반대로 되살리는 비용은 스키마가
  아니라 *그것을 읽는 소비자*이며, 그 소비자가 오면 필요한 형상도 그때 정해진다.
- **하중이 하나로 모인다.** recall 의 책임이 "저작 시점 열거"와 "read-time 색인" 둘로 갈려 있으면 어느
  쪽이 부실해도 증상이 같아 진단이 안 된다. 0067 이 색인을 1급으로 올린 이상, 열거 축을 걷어내면 검색
  품질의 원인이 한 곳(색인·질의)으로 좁혀진다.
- **spec 이 없는 것을 있다고 말하지 않게 된다.** Iα 는 "Assayer 가 origin 대조로 검증한다"·"cross-digest
  정합 검사의 축" 을 현재형으로 적었지만 전자는 통보뿐이고 후자는 구현이 없다. 축을 걷어내면 그 두
  문장도 함께 사라진다.

## 4. 함의 / Consequences

- **`knowledge.md`** — 정본. (1) **Iα 폐기**. (2) §2 어휘에서 *category*·*entity*·*alias* 항목
  삭제, *ek_catalog* 항목의 컬럼 목록 갱신. (3) **Iβ** 의 canonical 정의에서 "digest 행 + category/entity/
  alias" → "digest 행". (4) **Iγ** 는 남되(DuckDB 관여 근거는 여전히 검색) 예시가 되는 "정형 metadata"
  목록을 `name·kind·description` 으로 좁힌다. (5) §4.1 고정 스키마 7컬럼·검색 능력 문장 갱신. (6) §4.4
  저작·self-check·catalog 반영 문장에서 세 축 제거. (7) §5 의 "정형 metadata 는 RDB canonical" 비대칭
  항목 개정. (8) Appendix 의 ADR 0041 설명에서 "category/entity/alias 저작" 제거 + 이 ADR 추가.
- **`knowledge_assay.md`** — §4.1 의 "category/alias 검증(Iα)" 항목 삭제. 무인 대조는 body ↔ origin 만.
- **`knowledge_storage.md`** — 커밋 메타 목록(`name·description·category·kind·entity·alias`)을
  `name·description·kind` 로 정정.
- **quvi 코드** — `EkDigestEntity`·`EkDigestAlias` 엔티티/리포지토리 삭제, `EkDigest.category` 와
  `updateCategory`·`normalizeCategory` 삭제, `EkDigestService` 의 `replaceEntities`·`replaceAliases`·
  `findMergeCandidates` 및 저작/편집 오버로드 정리, `WriteDigestArgs`/`EditDigestArgs` 인자 축소,
  `WriteDigestHandler` 의 mergeCandidate 응답 제거, `EkCatalogProjectionService` 의 COLUMNS·FTS 사양·
  row hash 갱신, `EkCommitService` 의 `entityCsv`/`aliasCsv` 결합 제거, `EkDigestDiffer` 의 세 필드
  변경 엔트리 제거, `EkCatalogSearchService` 의 projection·keyword WHERE 축소, `EkAssayerService:426`
  의 지시 문구 정정.
- **프롬프트(seed)** — `alchemist.system.prompt` 의 "Search-catalog fields" 절·도구 시그니처·self-check
  문장, `assayer.system.prompt:30` 의 metadata drift 항목, `sql_agent.system.prompt:18-20` 의 고정
  스키마·발견 예시, `tools.yaml` 의 WriteDigest/EditDigest 파라미터.
- **engine** — `catalog_service.py:42` 의 컬럼 allowlist 에서 3개 제거. FTS 생성 코드는 그대로(대상
  컬럼은 quvi 가 보낸다).
- **web_quvi** — `ek.html:96` 검색 placeholder 문구.
- **DB (v2.7.4)** — `quvi_ek_digest_entity`·`quvi_ek_digest_alias` 테이블·시퀀스 drop,
  `quvi_ek_digest.category` drop, `quvi_ek_commit_entry` 의 `category`·`entity_csv`·`alias_csv` drop.
  기존 배포의 저작값은 복구 불가하게 사라진다 — 이 ADR 이 그 값을 자산으로 보지 않는다는 결정이다.
- **catalog 재생성** — 컬럼 집합이 바뀌므로 배포 후 첫 조회에서 `ek_catalog` 는 rebuild 경로를 탄다.
  기존 파일은 스키마 불일치로 무효화되며, 이는 Iβ 가 이미 보장하는 self-healing 경로다(추가 배선 불요).

## 5. 의도된 비대칭 / 예외

- **`description` 은 남는다.** 이것도 저작물이지만 body 첫 줄에서 파생되므로 별도 저작 부담이 0 이고,
  목록 표시(1-line)라는 검색 외 소비자가 있다. "저작 metadata 를 다 걷는다"가 아니라 "읽는 소비자가
  없는 축을 걷는다"가 이 결정의 규칙이다.
- **FTS 색인은 남는다.** 색인 대상 컬럼만 줄고 색인 자체는 유지된다 — 소비자를 정한 것은 ADR 0067 이고
  이 ADR 은 그 결정을 건드리지 않는다. 이 ADR 이 없애는 것은 *색인의 재료를 사람이 손으로 넓히려던 축*
  이다.
- **`origin_names` 는 남는다.** 검색축처럼 보이지만 출처 표시(I3·I14)라는 다른 계약의 소유물이다.
- **`kind` 는 남는다.** category 와 달리 저작값이 아니라 확장자 기반 결정적 판정(I16)이고, `data_table`
  분기의 전제라 검색 외 소비자가 있다.

## Appendix

### Changelog
- **2026-08-10** — 신규 작성. entity/alias 의 역할 중복 의심에서 출발해 코드에서 "검색 시점 구별 없음"을
  확인하고, 운영 데이터(db_connection 15, digest 81건)에서 미저작 42%·entity↔alias 동일 문자열 35건·
  entity 싱글턴 지배·category 라벨 미수렴을 확인해 3축 전부를 폐기하기로 결정했다.
- **2026-08-23** — **번호 변경 0082 → 0107.** 같은 번호를 쓰는 ADR 이 둘이었다
  (`0082-durable-turn-resume-scope`, 2026-08-04). 번호는 인용 핸들이므로 충돌하면 파일명 없이 적힌
  *"ADR 0082"* 인용이 어느 결정을 가리키는지 갈린다 — 실제로 갈려 있었다. 늦게 난 이쪽에 새 번호를
  준다. **결정·근거·함의는 하나도 바뀌지 않았다.** 갱신한 인용:
  `knowledge.md`(§Iα 이유절 · Iβ 앞 문단 · Cross-reference 2곳), ADR `0041`·`0042`·`0067`
  Status 보충, ADR `0085` §3-2, 인덱스 행, 폐기 changeset 의 머리 주석(changeSet 밖 주석이라
  checksum 무관).
