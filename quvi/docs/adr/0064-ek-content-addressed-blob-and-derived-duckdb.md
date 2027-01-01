# 0064. EK 저장·버전 재편 — content-addressed blob(불변 소스) + 노드 로컬 파생 DuckDB (ADR 0047 §6 반전, 0042 개정) — Decision Record

> ⚠️ **Partially superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — the content-addressed body store and its garbage collection are retired (quvi keeps no body); the derived search
> file survives only as a projection over names and descriptions, rebuilt from RDB rows.

> Date: 2026-08-01
> 영향 도메인: knowledge (I5·I17·I25·I26 계열 개정), deployment, federation(참조), system/SERVER_SPEC_BASE(참조)
> 관계: ADR `0047-model-artifact-off-db-object-store-seaweedfs` 의 **§6(공유 store = DuckDB 버전 레지스트리)과 "프로즈는 text_store 에 남긴다" 를 반전**. ADR `0042-ek-digest-history-and-commit-versioning`(제안) 을 **개정**(스냅샷 통째 복사 → hash 매니페스트). ADR `0021-ek-scale-out-coherence` 의 per-VM 재구체화를 **되살리되 재료를 blob 에 둔다**. ADR `0041`(catalog = 파생 projection, RDB canonical)·`0037`(reference-only 외부 origin)·`0063`(BlobStore 연결 설정)은 **그대로 유효**.

## 1. 맥락 / Context

EK 의 저장 구조가 세 결정을 거치며 층이 쌓였다.

- ADR `0021` — 이중화에서 구조화 EK 의 DuckDB 를 **per-VM 재구체화 + 세대 대조**로 맞췄다.
- ADR `0041` — 문서형 digest 를 `ek_catalog` DuckDB projection 으로 옮겨 agent 가 `ExecuteSql` 하나로
  조회하게 했다. 이때 **DuckDB 를 SoR 로 승격하는 안은 명시적으로 기각**했다(단일 파일·포맷 버전
  breaking·backup/HA 부재·민감 데이터 이중 사본).
- ADR `0047` — 번들 SeaweedFS 로 공유 object store 가 생기자 "air-gap 엔 공유 스토리지가 없다" 는
  전제가 무너졌고, **파싱 DuckDB 파일 자체를 store 에 publish**하는 쪽으로 갔다(materialize-once,
  store = 버전 레지스트리, per-VM freshness 폐기). 반면 **프로즈(digest body)는 text_store 에 남겼다.**

그 결과 세 가지가 어긋난다.

**(1) 파생물이 버전 저장소에 들어가 있다.** `ek_catalog` 은 0041 이 "재생성 가능한 파생 projection" 이라
선언한 것인데, 0047 이 그 **파일**을 공유 store 의 버전 레지스트리로 승격했다. 그래서 digest 한 줄만
고쳐도 DuckDB 전체가 PUT 되고(`ek/{db}/catalog/{token}.duckdb`), `store_registry.py` 에 `client.delete`
호출이 0건이라 **세대 파일이 무한 축적**된다 — `pull_catalog_if_gen` 이 exact-gen-match 라 편집 100번
뒤에는 파일 100개 중 1개만 유효하다.

**(2) 증분 갱신이 구조적으로 불가능하다.** 세대 서명이 `currentGeneration = count:maxUpdatedAt` 이라
**스칼라**다. 노드는 "안 맞는다" 는 알아도 "무엇이 바뀌었나" 를 모르므로 전량 재생성 말고 선택지가
없다. engine 에 증분 primitive(`catalog_upsert`)가 있는데도 quvi 는 런타임 미러에만 쓰고 **영구 digest
편집 경로는 전량 materialize** 를 탄다.

**(3) 버전 축이 셋인데 서로 모른다.** `EkCommit`(RDB 스냅샷, blob 을 아예 안 탄다) · `EkMutateHistory`
(셀 편집 로그) · store 세대 파일(커밋과 무관하게 쌓임). 어느 것도 "이 시점의 EK 전체" 를 말하지 못한다.
그리고 `EkCommitService` 는 커밋마다 전 digest body 를 `EK_COMMIT_DIGEST_BODY` 로 통째 복사하며
javadoc 이 스스로 "append-delta 저장 최적화는 후속 과제" 라고 인정한다.

**forcing function**: Alchemist·auto-alchemist(ADR `0028`·`0045`)가 digest 를 **무인 상시 편집**하도록
설계돼 있다. 편집 1건마다 전량 materialize + 전체 파일 PUT 은 그 워크로드에서 성립하지 않는다.

동시에 원래 의도와도 어긋나 있었다 — 공유 object store 를 들인 목적이 "**RDB 에 있으면 안 되는 것을
RDB 밖으로 빼되 노드마다 흩어지지 않게**" 인데, 정작 digest 본문은 여전히 RDB(`text_store`)에 있다.

## 2. 결정 / Decision

**blob 에는 불변 소스만 둔다. DuckDB 는 blob 에서 뺀다.**

### D1. blob = content-addressed 불변 객체 전용

키는 내용의 sha256 하나다 — `ek/blob/{sha256}`. kind 세그먼트도 `dbConnectionId` prefix 도 두지 않는다
(격리는 RDB 참조가 하고 blob 은 순수 CAS 다). 담는 것은 셋:

| | 무엇 | 읽기 경로 |
|---|---|---|
| `md` | digest body (프로즈) | ✅ |
| `parquet` | 구조화 EK 테이블의 **현재 상태** | ✅ |
| `raw` | origin 원본 파일 (xlsx/pdf/…) | ❌ 감사·재파싱용 |

**DuckDB 파일은 blob 에 올리지 않는다.** `store_registry` 의 publish/pull 계열과 세대 키 레이아웃
2종(`ek/{db}/duckdb/{dataset}/{gen}.duckdb`·`ek/{db}/catalog/{token}.duckdb`)은 폐기한다.

### D2. digest body → blob (text_store 탈출)

`TextStoreEntityType.EK_DIGEST_BODY`·`EK_COMMIT_DIGEST_BODY` 를 폐기하고 `quvi_ek_digest.body_hash` 로
대체한다. ADR 0047 의 "프로즈는 text_store 에 남긴다" 를 반전한다.

### D3. 구조화 EK 의 현재 상태 = parquet

원본(xlsx/csv)이 아니라 **파싱된 현재 상태**를 parquet 으로 blob 에 둔다. 셀이 수정되면 새 parquet =
새 hash 다. parquet export/import 는 DuckDB 코어라 air-gap 에서 확장이 필요 없다.

### D4. RDB = 정본 메타 + 유일한 직렬화 지점

```
quvi_ek_generation(db_connection_id PK, seq BIGINT, updated_at)   -- 단조 증가, 모든 EK 변경 tx 에서 +1
quvi_ek_origin(…, raw_hash)                    ✖ duckdb_ref ✖ storage_backend ✖ blob_key ✖ content_checksum
quvi_ek_digest(…, body_hash)
quvi_ek_origin(…, extract_hash, extract_version)                 -- 추출본 포인터 + stale 판정
quvi_ek_structured_table(id, db_connection_id, digest_id, table_name, sheet_name, row_count, column_json, origin_id, …)
quvi_ek_structured_table_part(id, table_id, part_seq, content_hash, row_count, byte_size)
quvi_ek_commit(id, db_connection_id, message, author, entry_count, seq, created_at)
quvi_ek_commit_entry(id, commit_id, kind, logical_id, name, content_hash,
                     digest_kind, category, entity_csv, alias_csv, description, meta_json)
quvi_ek_blob_event(id, hash, db_connection_id, kind, actor, action, byte_size, created_at)
```

**이름은 기존 테이블을 유지한다** — `quvi_ek_structured_table` 을 `quvi_ek_table` 로 바꾸지 않는다.
rename 은 벤더 편차가 있는 changeset + 엔티티·리포지토리·소비자 개명을 사는데 얻는 게 이름뿐이고,
`digest_id` 를 더하고 `origin_id` 를 강등하는 것으로 의미 이동은 이미 완결된다.

**`extract_hash`/`extract_version` 이 필요한 이유**: 예전엔 추출본이 결정적 key 2개
(`…/extract`, `…/extract.meta`)로 굴러 DB 포인터 없이도 발견됐고 그래서 dangling 이 구조적으로
불가능했다. 키가 **내용**에서 나오는 순간 그 성질이 사라진다 — 해시를 기록하지 않으면 방금 쓴
추출본을 다시 찾을 방법이 아예 없다. `extract.meta` 가 담던 `(추출기 버전, 원본 checksum)` 중
버전은 컬럼이, 원본 checksum 은 `raw_hash` 자신이 맡는다.

**`commit_entry` 의 메타를 `meta_json` 한 컬럼으로 뭉치지 않는다.** `entity_csv`·`alias_csv`·
`description` 이 각각 라이브 테이블과 같은 4000 상한이라 뭉치면 셋의 합이 상한을 넘겨 **커밋이
실패한다**. `meta_json` 은 kind 별로 다른 소수 값(표의 `rowCount` 등)만 담는다.

**`commit.seq` 는 화면이 요구한다.** `현재 seq − 마지막 커밋 seq` = 미커밋 변경 건수 — 세대가
스칼라였을 땐 셀 방법 자체가 없어서, 운영자는 커밋 버튼을 언제 눌러야 하는지 알 수 없었다.

**`content_hash` 는 자식 테이블이지 구분자 문자열이 아니다.** GC 가 "이 해시가 어디서든 참조되나" 를
`LIKE '%hash%'` 로 물으면 전체 스캔이고 부분 문자열 오탐이 난다 — GC 는 blob 을 삭제하므로 **오탐이
곧 데이터 손실**이다.

**RDB 에 남는 것과 blob 으로 가는 것을 가르는 기준은 크기가 아니라 질의 여부다** — WHERE/JOIN/ORDER BY
에 쓰이면 RDB, 통째로 읽기만 하면 blob. 그래서 `description`(4000자 프로즈)은 검색 표면이라 RDB 에
남고, `body` 는 길이와 무관하게 blob 으로 간다.

**세대는 명시 컬럼(`seq`)이다.** 집계 서명(`count:maxUpdatedAt`)은 같은 초에 삭제 1 + 추가 1 이 나면
충돌하고, 조회마다 집계 쿼리가 돌며, 무엇보다 "무엇이 바뀌었나" 를 못 말한다.

**`quvi_ek_table` 은 origin 이 아니라 digest 에 귀속한다.** `origin_id` 는 비-정본 감사 컬럼으로만
남긴다(조회 경로에서 뺀다). agent 가 보는 1급 단위는 digest 이고, `duckdb_ref` 소멸로 기존
`테이블명 → structured_table → origin → duckdbRef` 3단 사슬은 존재 이유가 사라진다.

### D5. 커밋 = RDB 메타 스냅샷 + blob hash 매니페스트. **blob write 는 편집 시점에 한다**

| 시점 | 하는 일 | 성질 |
|---|---|---|
| **편집** | 내용을 hash 키로 blob PUT (있으면 no-op) + RDB 포인터 갱신 + `seq`+1 | 멱등·불변 |
| **커밋** | 그 시점 메타 + hash 목록을 `commit_entry` 에 기록 | **순수 RDB 트랜잭션** |

**커밋 시점 blob write 는 기각한다.** blob write 는 RDB 트랜잭션에 합류할 수 없어 부분 실패를 되돌릴 수
없고, 현행 `EkCommitService` 의 "Assayer approve 와 원자적" 성질이 깨진다. 편집 시점에 미리 쓰면 커밋
실패의 최악은 blob 의 고아 객체 하나이고 그것은 GC 대상이지 정합성 문제가 아니다.

revert(forward 복원) · diff 의 의미는 현행 유지다.

### D6. 노드 갱신 = `seq` 대조 + hash diff 증분. 전량 materialize 는 복구 전용

```
조회 → RDB seq 읽기 → 로컬 _ek_meta.seq 와 같으면 그대로 쿼리
                    → 다르면 RDB 메타만 읽어 hash diff → 바뀐 hash 만 pull → 그 행/테이블만 교체
```

전량 materialize 는 cold start · 파일 부재(404) · 손상 복구에서만 돈다. 편집한 노드는 자기 로컬에
write-through 하므로 편집자는 즉시 반영된 상태를 본다.

**별도 배치 반영 트리거는 두지 않는다** — 조회가 트리거다(pull 방식). 스케줄러·재시도·관측 가능한
stale 창이 생기지 않고, 꺼져 있던 노드는 깨어나서 seq diff 만큼만 당기면 된다.

### D7. 로컬 DuckDB = db_connection 당 1파일

`ek-{dbConnectionId}.duckdb` 안에 `ek_catalog` + 구조화 테이블 전부 + `_ek_meta`(반영한 seq·hash 목록).
현행의 dataset 파편화(catalog / origin별 / 세션별)를 없애고, 그 결과 `EkQueryRouter` 의 다중 dataset
REJECT 분기와 catalog short-circuit 분기가 사라진다 — `ek_catalog ⋈ data_table` 과 `EK ⋈ EK` 조인이
그냥 된다.

**ATTACH 다중 파일은 기각한다.** 실측상 ATTACH 로도 cross-file 조인이 되고 보안 자세도 유지되지만(§3),
정상 편집 비용이 단일 파일과 **동일**하므로 상시 복잡도(ATTACH→차단 순서라는 보안 계약, 파일 관리
N벌)를 살 이유가 없다. **초판이 남긴 재검토 신호("재적재가 digest upsert 를 블록하면")는 2026-08-02
실측으로 철회했다** — 그 블록은 파일을 나눠서가 아니라 staging 교체로 풀린다(4,205ms → 4.5ms, §3.5).
파일을 나눠도 그 표의 적재 시간은 같다.

**⚠️ 파일을 합치면 연결 설정을 섞을 수 없다(구현 중 발견, 2026-08-02).** DuckDB 는 한 프로세스 안에서
같은 파일의 인스턴스를 재사용하는데, `read_only` 가 다른 연결을 겹쳐 열면 *"Can't open a connection to
same database file with a different configuration"* 로 **죽는다**. 파일이 dataset 마다 달랐을 땐 겹칠
일이 드물어 드러나지 않았지만(catalog 파일에는 이미 있던 잠재 결함이다), 한 파일에 모으면 상시
상황이다. 그리고 두 설정을 하나로 합칠 수도 없다 — agent SQL 은 `enable_external_access=false` 인
read-only 연결에서만 돌아야 파일시스템 탈출이 막히는데, parquet 입출력은 바로 그 external access 를
필요로 한다. 그래서 **파일마다 readers–writer 락**을 두어 읽기 연결과 쓰기 연결이 절대 공존하지 않게
한다(읽기끼리는 설정이 같아 얼마든지 겹친다).

**교체는 파일이 아니라 테이블 단위다.** 예전 재적재는 `{dataset}.duckdb.tmp` 에 다 쓰고 `os.replace`
했는데, 파일을 공유하면 그 교체가 같은 파일의 다른 표와 catalog 를 **통째로 날린다**. staging 테이블
적재 후 한 트랜잭션 안에서 `DROP`+`RENAME` 으로 바꾼다 — DuckDB 는 DDL 이 트랜잭셔널이라 실패해도
반쪽 테이블이 남지 않는다.

**세션 표의 소멸과 이름 충돌 불가는 더 이상 공짜가 아니다.** 파일이 갈려 있을 땐 `rt-*.duckdb` 파일을
glob 해 지우면 됐고, 세션 시트명이 영구 표와 같아도 다른 파일이라 안전했다. 한 파일에서는 ⓐ 세션
적재를 `__rt_{sessionId}__` 이름 공간에 넣고, ⓑ 스윕을 파일 glob 이 아니라 **테이블 DROP** 으로
재작성하며(생성 시각도 파일 mtime 대신 우리가 적어 둔다), ⓒ 영구 표 등록 시 그 prefix 를 거부한다.
### D8. 세션 런타임 업로드(chat 첨부)는 blob 에 올리지 않는다

`SERVER_SPEC_BASE` 가 첨부 staging 에 **user-sticky 를 필수**로 못박고 있어(첨부 POST 와 후속 WS 실행이
같은 VM 에 닿아야 handle 이 풀린다) 세션 스코프 자료는 노드 로컬로 충분하다. blob 에 안 올리므로
세션 행의 store 유출 경로가 **구조적으로 없다**(정책 불변식이 아니다). promote 시점에 비로소 PUT 한다.

### D9. GC 는 v1 필수 구성요소

편집마다 이전 hash 가 garbage 가 되므로(커밋 사이 100번 고치면 99개) 미루면 blob 이 샌다. 판정 기준은
"어느 `commit_entry` 에도, 현재 상태에도 참조되지 않는 hash" 이고 그 판정은 **전 db_connection 전역**
이다(CAS dedup 이 도메인 격리를 가로지르는 유일한 지점 — spec I26). **방식은 전량 스캔 + 나이 가드**이며
refcount 는 기각한다(§5-1). 존재 목록은 store LIST 가 아니라 append-only 저장소 이벤트 로그
`quvi_ek_blob_event` 에서 얻고, 그 로그는 GC 밖에서 **도메인별 용량 회계**(D1 이 키에서 도메인 prefix 를
뺀 대가)도 받는다.

## 3. 근거 / Why

### 3.1 ADR 0047 §6 의 부등호가 뒤집힌 지점

0047 은 옳은 문제를 풀었다 — 공유 스토리지가 생겼으니 VM-로컬 파일 상태를 공유하자. 그 판단의 §3 근거
(HA canonical·stateless·base64 팽창 탈출·백업 정합)는 **지금도 전부 유효하고 이 결정이 지지한다.**

뒤집힌 것은 **"무엇을 공유하는가"** 하나다. 0047 은 공유 대상으로 **파생 DuckDB 파일**을 골랐는데, 그
선택이 세 대가를 물고 왔고 당시엔 그 크기가 보이지 않았다:

- 세대마다 전체 파일 전송 + GC 부재 → 무한 축적
- DuckDB 포맷 버전이 깨지면 store 의 전 세대가 한 번에 무효 (0041 이 SoR 승격을 기각한 바로 그 논거가
  파일을 store 에 두는 순간 부분적으로 되돌아온다)
- **증분 갱신 불가** — 세대가 스칼라라 델타를 표현할 수 없다

**불변 입력(parquet/md)을 공유하면 셋이 동시에 사라진다.** 재생성 비용은 없어지지 않지만 **싸진다** —
content-addressed 라 로컬 캐시가 저절로 성립하고, digest 하나 고치면 md 하나만 받는다.

| | 무엇을 공유 | 노드 비용 |
|---|---|---|
| ADR 0021 §2 (레거시 floor) | 아무것도 (RDB 만) | 전량 재파싱 — 비쌈 |
| ADR 0047 §6 (현행) | 파생 DuckDB 파일 | pull only — 싸지만 통째 전송 + GC 부재 + 증분 불가 |
| **본 결정** | **불변 입력** | **증분** — 바뀐 hash 만 |

### 3.2 content hash 는 버전 관리만을 위한 것이 아니다

hash 를 도입한 1차 목적은 "커밋 = 불변 객체 집합" 이지만, **부수 효과가 더 크다**:

- **증분 갱신을 가능하게 한다** — 오늘 불가능한 것을 가능하게 만든다(§1-(2))
- **body 중복이 사라진다** — 안 바뀐 digest 는 같은 hash. `EK_COMMIT_DIGEST_BODY` 전량 복사가
  불필요해져 0042 의 "append-delta 저장 최적화" 를 **델타 로직 없이** 달성한다
- **GC 기준이 생긴다** — 지금은 무엇이 살아있는지 물을 방법이 없다
- **promote 가 재업로드를 요구하지 않는다**

### 3.3 왜 RDB 를 정본 메타로 남기나 (전부 blob 으로 가지 않는 이유)

**blob 에 CAS 가 없다.** SeaweedFS 3.71 은 conditional write 헤더를 무시한다(실측). 따라서 RDB
트랜잭션이 **유일한 직렬화 지점**이고, 이름 중복 검사·참조 무결성·"커밋과 approve 의 원자성" 이 전부
거기 걸린다. 그리고 메타는 질의 대상이라(WHERE/JOIN) 키로만 가져오는 blob 에 둘 수 없다.

이 구조는 content-addressed 쓰기의 **멱등성에 의존한다** — 같은 내용을 두 번 써도 결과가 같으므로 CAS
없이 안전하다. 명시해 둔다.

### 3.4 편집 비용 — 두 축이고 둘 다 감당된다

| | 행위자 | 빈도 | 객체 ↔ 편집 단위 | 판정 |
|---|---|---|---|---|
| digest body | **Alchemist (무인 상시)** | 높음 | KB md **1:1** | D6 증분으로 닫힘 |
| 구조화 셀 | **사람 — chat 결과표 값 수정** | 낮음 | parquet **1:수만** | 행당 1회 재작성으로 충분 |

셀 편집을 "agent 가 쓰는 기능" 으로 읽으면 무인 연속 편집을 가정하게 되는데 **사실이 아니다** —
`ExecuteSqlHandler` 에 mutate 호출이 0건이고 sqlAgent 는 EK 에 대해 읽기 전용이다. 진입점은
`POST /dataset/mutate`(chat 결과표 편집, 주 경로)와 `POST /{id}/dataset/{idx}/rows/mutate`(리포트
dataset) 둘 다 **사람이 화면에서 행 하나를 고치는** UI 경로다. 따라서 비동기 물질화·delete-vector·
파일 분할 전부 불요하다. **Alchemist 가 장차 셀도 고치게 되면 이 판단은 무효**가 된다.

### 3.5 실측 근거 (engine venv, DuckDB 1.1.3 / SeaweedFS 3.71)

| 시험 | 결과 | 무엇을 결정했나 |
|---|---|---|
| 두 파일 `ATTACH` 후 cross-file JOIN | ✅ 동작 | "조인하려면 파일을 합쳐야 한다" 는 거짓 → D7 의 근거를 조인이 아닌 단순성으로 재정립 |
| `enable_external_access=false` **이후** ATTACH | ❌ Permission Error | ATTACH→차단 **순서**가 보안 계약이 된다 |
| 그 설정 되돌리기 | ❌ 불가(일방향) | agent SQL 이 되돌릴 수 없다 |
| 135MB DuckDB 에서 행 1건 upsert+CHECKPOINT | **~15ms**, 파일 135.0→135.3MB | DuckDB 는 페이지 단위 **in-place** — 큰 테이블 동거가 작은 갱신 비용에 영향 없음 → D7 단일 파일 |
| SeaweedFS conditional write 헤더 | 무시됨 | blob CAS 없음 → §3.3 |
| **(2026-08-02)** 130MB 표 DROP+CREATE 10회 | 130↔260MB 진동, VACUUM 1ms no-op | bloat 없음 · 피크 디스크 2배 |
| **(2026-08-02)** 락 안 DROP+CREATE ↔ staging 후 RENAME | **4,205ms ↔ 4.5ms** | ATTACH 재검토 신호 철회 (Appendix 2) |
| **(2026-08-02)** parquet export/import (3M행) | 460ms / 806ms, 231MB (DuckDB 130MB 의 1.8배) | 증분 이득은 포맷 크기가 아니라 *바뀐 것만 받기*에서 온다 |

## 4. 함의 / Consequences

- **`knowledge.md`** — custody invariant 재작성. digest body 의 거처가 text_store → blob
  (I26 계열), 구조화 EK 의 canonical 이 "edit log + 재생성" 에서 "parquet + RDB 메타" 로 이동(I17 계열),
  DuckDB 의 지위가 "공유 materialize-once" 에서 "노드 로컬 파생 캐시" 로 복귀(I25 계열), 커밋의 정의가
  스냅샷 복사 → 메타 스냅샷 + hash 매니페스트(I5 계열, ADR 0042 개정분). `ek_table` 의 귀속이
  origin → digest 로 이동.
- **`deployment.md`** — blob 이 EK 의 **정본 데이터** 저장소가 되므로 백업 정합의 무게가 달라진다.
  이전에는 store 를 잃어도 RDB 에서 재생성 가능했으나, 이제 **store 손실 = digest 본문·구조화 데이터
  손실**이다. RDB 백업과 blob 백업의 시점 정합이 요구된다.
- **`federation.md`** (참조) — EK⋈EK 다중 dataset REJECT 가 사라져 v1 범위 제약이 완화된다.
- **`system/SERVER_SPEC_BASE.md`** (참조) — 구조화 EK 편집의 sticky 불요는 유지. 첨부 staging 의
  sticky 필수 전제 위에 D8 이 선다.
- **Liquibase** — 신규 테이블(`quvi_ek_generation`·`quvi_ek_table_part`·`quvi_ek_commit_entry` 개편) +
  컬럼 drop/add. **버전 디렉토리 번호는 착수 시 사용자 확인 필요.**
- **engine** — `store_registry` 의 publish/pull 계열과 라우터 `/publish`·`/pull`·`/catalog_pull` 제거,
  parquet export/import 신설. `catalog_upsert` 는 **영구 digest 경로에서도 호출자를 얻는다**(신설은
  quvi 쪽 hash diff 계산뿐).
- **도메인별 용량 회계가 store 에서 RDB 로 넘어온다** — D1 이 키에서 `dbConnectionId` prefix 를 빼(dedup 을 위해) **저장소 prefix 로 "이 고객이 얼마나 쓰나" 를 셀 수 없게 된다.** 격리를 RDB 참조에 맡긴 결정의 딸린 결과이고, 회계도 같은 곳이 받아야 한다 → 저장소 이벤트 로그(Appendix 1). dedup 때문에 도메인별 합은 실제 용량과 일치하지 않는다("대략" 지표이지 과금 근거가 아니다).
- **하위호환** — EK 실사용 고객이 없어 마이그레이션 대상 데이터가 없다. 이 결정이 지금 가능한 이유이며,
  같은 재편을 나중에 하려면 비용이 전혀 다르다.

## 5. 의도된 비대칭 / 예외

- **`description`(4000자 프로즈)은 RDB, `body` 는 blob.** 크기 기준이면 뒤집혀 보이지만 기준은
  **질의 여부**다 — `description` 은 검색·필터·정렬 표면이고 `body` 는 통째로만 읽힌다.
- **커밋이 hash 목록만은 아니다.** RDB 에 저작 메타가 남으므로 `commit_entry` 는 `content_hash` 와
  `meta_json` 을 **함께** 든다. 순수 포인터 저장소였다면 hash 하나로 끝났을 자리다.
- **세션 업로드만 blob 을 안 탄다**(D8). 다른 모든 EK 내용은 blob 이 정본인데 여기만 노드 로컬이다 —
  근거는 sticky 이고, EK 가 고른 것이 아니라 첨부 handle 이 요구하는 축이다.
- **외부 연결 origin 은 `raw_hash` 가 null 인데 parquet 은 있다.** reference-only(ADR 0037) 를 유지하되
  재료가 raw 가 아니라 parquet 이므로 **원본 보관과 재생성 가능성이 분리**된다 — 원천은 *갱신*에만
  필요하고 *복구*에는 필요 없다. (현행은 이 둘이 엉켜 있어 원천이 죽으면 재생성이 막히는 창이 있다.)
- **`quvi_ek_table.origin_id` 는 남지만 조회에 안 쓴다** — 감사용 비-정본 컬럼이다. 한 origin 의 여러
  시트가 여러 digest 로 갈릴 때 출처 관계를 잃지 않기 위한 것.
- **`EkMutateHistory` 는 버전 축에서 빠지지만 삭제하지 않는다** — 버전은 parquet hash 가 표현하고,
  이 로그는 "누가 언제 어느 셀을" 의 감사 기록으로만 남는다.

## Appendix

### 미결 (구현 중 결정)

1. ~~**GC 방식**~~ — **해소 (2026-08-02): 전량 스캔 + 나이 가드.** 살아있는 해시 집합을 포인터 컬럼
   5개(`digest.body_hash`·`origin.raw_hash`·`origin.extract_hash`·`table_part.content_hash`·
   `commit_entry.content_hash`)에서 매번 새로 만들고, 그 집합에 없는 객체를 회수한다. **refcount 는
   기각한다** — 증감 코드가 쓰기 경로마다 흩어져 앞으로 경로가 늘 때마다 재발하고, **누락 1건이
   오삭제(=정본 소실)** 로 직결된다. 스캔은 같은 실수가 "훑을 컬럼 목록" 한 곳에서만 가능해 리뷰로
   잡힌다. **나이 가드는 스캔의 대안이 아니라 필수 동반 장치다** — 집합을 뜬 뒤 스윕 전에 만들어진
   객체가 미참조로 오인되는 창을 막는다(N시간 미만 객체는 건드리지 않는다).
   - **판정은 전 db_connection 전역이다** — CAS 네임스페이스가 도메인을 가로질러 dedup 되므로 도메인
     단위 회수는 살아있는 정본을 지운다. spec I26 에 불변식으로 못박았다.
   - 앞선 판의 "노드가 몇 시간 뒤 깨어나 pull 하려는 해시를 GC 가 지운다" 는 **과장이었다** — 노드는
     깨어나 *현재* RDB 를 읽고 현재 해시는 정의상 참조 중이라 회수 대상이 아니다. 실제 창은 "RDB 읽음
     ~ blob 받음" 사이뿐이고 그 실패는 재시도 가능하다(손실 아님).
   - **존재 목록은 `quvi_ek_blob_event` 에서 얻는다**(store LIST 아님) — CAS 진입점에서 append-only 로
     `{hash, db_connection_id, kind, actor, action(WRITE|DEDUP_HIT|COLLECT), byte_size, created_at}` 를
     남긴다. GC 가 SQL 차집합으로 끝나고 나이 가드가 정확해지며, **GC 밖의 값이 더 크다** — 위 §4 의
     도메인별 회계, "이 파일 왜 생겼나"(논리 로그와 저장소를 잇는 유일한 다리), dedup 적중률.
     **감소가 없어 refcount 가 아니다** — 누락은 **누수**로 실패하지 오삭제가 아니다. 무한 증가는
     `COLLECT` 된 hash 의 오래된 행을 잘라내 막고, 행 누락이 만드는 영구 누수는 드문 LIST 재조정으로
     잡는다. 계획 §7-3.
2. ~~**파일 bloat / 락 경합**~~ — **해소 (2026-08-02, 실측).** ⓐ **bloat 은 없다** — 130MB 표를 10회
   DROP+CREATE 해도 파일이 130↔260MB 진동만 하고 단조 증가하지 않으며 VACUUM 은 1ms no-op 이다(초판의
   "주기적 VACUUM 필요" 는 거짓). 대신 교체 순간 **피크 디스크가 2배**라는 다른 제약이 드러났다.
   ⓑ **락 경합은 실재하나 ATTACH 로 푸는 게 아니다** — DROP+CREATE 를 락 안에서 하면 3M행에 4,205ms,
   staging 적재 후 DROP+RENAME 만 락 안에서 하면 **4.5ms**(934배). 파일을 나눠도 그 표의 적재 시간은
   같으므로 **ATTACH 재검토 신호를 철회**한다. D7 단일 파일의 근거가 오히려 하나 늘었다.
3. **parquet 포맷 버전 호환** — `requirements-ek.txt` 가 `duckdb==1.1.3` 을 핀 고정해 **현재 단일 버전,
   위험 0**. 남는 건 DuckDB 업그레이드 시점의 검증이고, 깨져도 `raw` 에서 재파싱 가능하다(그것이 raw 를
   계속 보관하는 이유다).
4. ~~**hash 노출**~~ — **해소 (2026-08-02, 코드 확인).** `blobKey`·`contentChecksum` 이 quvi·web_quvi
   **어느 DTO 에도 없어** 서버 밖으로 나가지 않고, 새 설계도 관리 화면에 hash 를 노출하지 않는다.
   나중에 운영 API 가 노출하면 그때 다시 연다.
5. ~~**reference-only 의 성실성**~~ — **해소 (2026-08-02).** ADR 0037 을 다시 읽으니 금지한 것은 **raw
   body 사본**이고, 같은 ADR 이 *"quvi 는 **파생 cache(DuckDB)만 들고** canonical 은 언제나 원천"* 이라고
   명시한다. parquet 은 파싱된 행 — 오늘 DuckDB 테이블에 든 바로 그 내용이지 원본 xlsx/Sheet 가 아니다.
   그리고 ADR 0047 이 이미 그 DuckDB 를 공유 store 에 올리며 *"담는 범위 불변, substrate 만 이전"* 으로
   판정했다. 0037 이 이름 붙인 해악 넷과 대보면:
   - **운영 표면 확장**(custody warehouse·config CRUD·per-DBConn backend·migration·SigV4) — **안
     되살린다.** store 는 배포당 하나(0063), 키도 하나.
   - **구조 납작화** — 해당 없음. parquet 은 타입·컬럼을 보존하며, 현행 재구체화가 쓰는
     `SheetRowsCsvSerializer`(CSV)보다 **덜** 납작하다.
   - **이중 진실원천 → stale** — canonical 은 여전히 원천이고 `ensureFresh` 3-gate 가 그대로다. parquet
     이 원천에서 갱신되지 그 역이 아니다.
   - **ACL 누출** — 새로 생기지 않는다(아래 6).

   **정직하게 바뀌는 것 하나**: 외부 origin 데이터의 내부 보존이 **우연한 휘발성 → 명시적 내구성**이
   된다. 오늘도 DuckDB 캐시가 살아 있으면 죽은 원천의 데이터를 서빙하되 노드 재시작에 사라지는데, 그건
   설계가 아니라 우연이다. 그리고 그 우연은 오히려 retire 설계와 충돌한다 — `goneStreak`/`retiredAt` 가
   원천 소멸을 **propose-only** 로 admin 검수 큐에 올리므로(무인 삭제 금지, ADR 0026) 사람이 판단하는
   동안 데이터가 살아 있어야 그 설계가 성립한다. **내구성이 오히려 그 의도를 지킨다.**
6. **⛔ 본 ADR 범위 밖 — 403 을 404/timeout 과 같이 다루는 것이 맞나.** spec I27 의
   stale-while-revalidate 는 *"유효 materialization 이 하나라도 있으면 refresh 실패(**403**/404/timeout)가
   그 위의 쿼리를 죽이지 않는다"* 고 적는다. 403 은 권한 회수인데 서빙을 안 막는다 — 뒤의 둘이 "일시적
   장애" 인 것과 성격이 다르다. **이 결정이 만드는 문제가 아니라 이미 있던 정책**이고, 다만 파생물의
   내구성이 그 창을 길게 만든다. 별도 결정으로 열어 둔다.

### Changelog

- **2026-08-03 (15)** — **store 좌표 유무를 EK 가용 여부의 단일 판정으로 확정**했다(spec I26). 본 ADR 로
  digest 본문까지 store 로 옮겨간 뒤로 EK 는 좌표 없이 성립하지 않는데, 코드에는 그 판정이 없어 화면은
  멀쩡히 열리고 저장 시점에 endpoint 없는 URL 전송 실패가 났다 — 운영자가 "설정을 안 했다"를 알아볼 수
  없는 오류다. **별도 기능 토글은 두지 않는다**: 토글을 얹으면 "토글 켬 + 좌표 없음" 이라는 여전히 깨지는
  칸이 생겨 어차피 좌표 판정이 필요하다. 판정 대상은 *해석된* 좌표다(DB 행 → env floor) — "DB 행이 있나"
  로 좁히면 env floor 로만 설정된 배포(테스트 프로파일이 그렇다)를 미설정으로 오판한다. 비활성은 표면을
  숨기지 않고 잠근 뒤 사유를 보인다 — 숨기면 좌표를 잃은 배포에서 복구 진입점까지 사라진다. 같은 술어를
  어댑터 생성(모든 쓰기 경로가 여기로 모인다)과 EK 적재 진입(engine 왕복 *전에* 원인을 알린다) 양쪽이 쓴다.
  세션 런타임 첨부는 store 에 안 올리므로(D8) 게이트 대상이 아니다.

- **2026-08-03 (14)** — 로컬 DuckDB 의 named volume(`engine-ek-duckdb`)을 **제거**했다. 그 볼륨은
  2026-06-15 증발 인시던트의 처치인데, 당시엔 재구체화 코드가 아예 없어 파일 소실이 곧
  영구 소실이었다. 그 전제가 본 ADR 로 사라졌다 — D3(현재 상태 = parquet)·D6(전량 materialize 는 복구
  전용) 위에서 파일은 원본 재파싱 없이 blob 에서 복원되고, 부재(404)는 이미 `withRecovery` 가 복구 후
  재시도한다. **스케일아웃한 새 VM 은 어차피 빈 상태로 시작하므로 그 cold 경로는 이미 상시 경로**이고,
  볼륨은 재기동 케이스에서만 그걸 건너뛰게 해 줄 뿐이었다. 인메모리는 기각한다 — GB 급 tenant 를 heap
  에 안 올리려고 parquet 을 스트리밍으로 다루는 판단을 같은 컨테이너 안에서 정면으로 뒤집는다. 파일이되
  컨테이너 수명, 즉 임시 파일이 역할과 수명이 일치하는 지점이다.
  딸린 변화 둘: ⓐ 세션 런타임 표는 재기동 시 소실된다 — D8 이 이미 user-sticky 를 전제하므로 그
  세션은 어차피 그 VM 에 묶여 있었다. ⓑ **registry 에 없는 잔여 표(orphan)가 재기동마다 청소된다** —
  재구체화가 RDB registry 를 읽어 만들기 때문이다. 영속 볼륨이 그 잔해를 영구화하던 것이라, 남은
  누수는 "영구 누적" 에서 "uptime 동안 누적" 으로 격하됐다(증분 갱신의 drop 축은 여전히 필요하다).
- **2026-08-02 (13)** — 좌표 이동(D7)이 끊어 놓은 **live-mirror 신선도 축**을 다시 이었다. 세 갈래였다.
  ⓐ 읽기 경로 훅이 **죽어 있었다** — `duckdbRef` 를 origin id 로 파싱하는데 좌표가 `ek-{dbConnectionId}`
  가 되면서 항상 파싱 실패 → 조용히 return. 설정상으론 `trigger=EXECUTE_SQL` 이 켜져 있어 도는 것처럼
  보였고, 실제 갱신은 Assayer 배치 하나뿐이었다. 좌표가 origin 을 못 지목하므로 훅을 **질의가 실제로
  참조하는 테이블**로 다시 잡았다(도메인의 live-mirror 를 전부 probe 하지 않는다). ⓑ 추출본이 원본
  변경에 **무효화되지 않았다** — 유효 조건은 (원본 내용 + 추출기 버전)인데 읽기 판정은 버전밖에 못
  본다. 내용 축을 쓰기 쪽(`updateRawHash`)에서 끊었다. 안 끊으면 바뀐 pdf 를 올려도 이전 판 텍스트로
  Alchemist 가 저작하고 Assayer 가 대조한다. ⓒ GATE③(컬럼 변경 = fail-closed)이 **cold node 에서
  우회**됐다 — `DESCRIBE` 실패를 "컬럼 동일" 로 읽어 스키마 변경을 조용히 적용했다. 비교 기준을
  노드 로컬 DuckDB 에서 **RDB registry** 로 옮기고(D7 이후 DuckDB 는 노드 로컬이다), 확인 불가는
  갱신 보류로 바꿨다. ⓐ 때문에 ⓒ 는 유일한 live 경로였다.
- **2026-08-02 (12)** — (8)의 fail-closed 를 **적재 경로**까지 넓혔다. (8)은 셀 편집만 닫았고 적재는
  열려 있었다 — engine 이 staging swap 으로 물리 표를 이미 갈아치운 *뒤* quvi 가 자기 registry 로
  이름 충돌을 거르는 순서라, 충돌이면 **남의 지식의 표를 이 파일 내용으로 덮어쓴 채** 거절했다. RDB 는
  롤백돼 포인터 해시가 그대로이므로 증분 갱신(D6)도 차이를 못 보고 **영원히 안 고쳐졌다**. 이제 판정이
  swap 앞에 있다: quvi 가 "덮어도 되는 이름"(자기 origin 소유 + orphan + registry 에 없는 물리 잔여)을
  넘기고 engine 이 그 밖의 기존 표를 409 로 거부한다(default-deny). 물리 이름은 engine 의 sanitize 가
  정해 quvi 가 미리 알 수 없어 판정을 넘기는 형태가 됐다. ⚠️ **드문 경우가 아니었다** —
  `_sanitize_table_name` 이 비-ASCII 를 전부 지우므로 **한글 파일명은 전부 `table` 하나로 collapse**
  한다. 즉 한글 배포에서 두 번째 구조화 업로드가 첫 번째를 덮는 것이 기본 경로였다. engine 소유 이름
  (`ek_catalog_base`·`__ek_*`)은 허가와 무관하게 이름만으로 거부한다 — 존재 검사만으론 아직
  materialize 안 된 노드가 뚫리고, 나중에 materialize 가 그 데이터 표를 덮는다.
- **2026-08-02 (11)** — D4 의 "`structured_table` 자식(part) 정리는 app 이 명시 delete" 가 **5개 호출부
  중 2곳에서 빠져 있었다**(digest 삭제, orphan origin 회수). with-fk 배포에선 `fk_ek_str_table_part_table`
  이 부모 삭제를 막아 **구조화 digest 삭제가 통째로 실패**하고, FK 없는 배포에선 남은 part 의
  `content_hash` 를 D9 의 live 목록이 읽어 그 parquet 을 **영구히 회수 불가**로 만들었다. 5곳을 헬퍼
  하나로 모아 6번째 자리가 생겨도 틀릴 수 없게 했다.
- **2026-08-02 (10)** — `v2.6.4/008` 이 drop 한 `quvi_ek_commit.digest_count` 의 엔티티 매핑이 남아
  있었다. 운영은 `ddl-auto: validate` 라 **마이그레이션된 DB 에서 앱이 기동하지 않는** 상태였는데
  2464개 테스트가 전부 통과했다 — 테스트 프로파일이 `liquibase.enabled=false` + `ddl-auto=create-drop`
  이라 스키마를 엔티티에서 거꾸로 만들어 내기 때문이다. 즉 **엔티티↔changeset 어긋남은 이 repo 의
  테스트가 구조적으로 못 보는 부류**였다. 매핑을 지우고, changelog 를 H2 에 적용한 뒤 모든 매핑 컬럼의
  실재를 대조하는 게이트를 세웠다(`EntitySchemaCoherenceTest`). 타입은 보지 않는다 — H2 의 타입 매핑
  차이가 실패로 새면 테스트가 꺼지고 그러면 존재 검사까지 함께 잃는다.
- **2026-08-02 (9)** — D8(세션 업로드는 blob 에 안 올린다)의 **회수 쪽**을 배선했다. 세션 종료 회수는
  엔드포인트·quvi 래퍼가 다 있는데 **호출자가 0** 이었고, TTL 스윕은 `ingest()` 안에서 기회적으로만 돌아
  *그 db_connection 에 다음 업로드가 있을 때만* 청소됐다. 이제 WS 연결 종료가 그 세션의 자료를 즉시
  회수한다(`RuntimeEkSessionEvictor`). ⚠️ **증분 갱신(6)이 만든 회귀를 함께 닫았다** — 종전엔 전량
  rebuild 가 런타임 catalog 행을 *우연히* 쓸어가는 청소기 역할을 했는데, rebuild 가 복구 전용이 되면서
  그 부수효과가 사라져 런타임 행이 무한 축적됐다(행마다 추출 본문을 싣는다). TTL 스윕이 이제 물리 표와
  catalog 행을 한 쌍으로 걷는다. **스케줄러는 두지 않았다** — engine 은 DB 를 못 읽어 대화 활동을
  모르므로 idle 판정이 구조적으로 불가능하고(생성 시각만 안다), 자율 sweep 은 절대 상한만 판정할 수
  있다. 그래서 engine 쪽 기본 시한을 2h → 7d(spec I11 의 absolute)로 올렸다 — 짧은 idle 값을 그대로
  두면 **활성 세션의 자료를 지운다.** idle arm 은 quvi 쪽 세션 장부가 필요해 별건으로 남긴다.
- **2026-08-02 (8)** — D3(구조화 상태 = parquet)의 확정을 **fail-closed** 로 못박았다. 셀 편집과 영구
  구조화 적재가 둘 다 *로컬 DuckDB 에 먼저 보이게 하고 store 는 나중에, 실패는 삼키는* 순서였다 —
  그러면 편집이 그 노드에만 남고, RDB 포인터는 옛 해시 그대로라 다른 노드는 받을 것이 없으며, 로컬은
  "canonical 까지 반영함" 으로 기록돼 **divergence 가 관측 불가능하게 고착**된다(그리고 나중에 복구가
  돌면 조용히 사라진다). 이제 확정 실패는 실패로 답하고 로컬 표를 직전 canonical 로 되돌린다 —
  DuckDB 는 트랜잭션 밖 자원이라 RDB 롤백이 닿지 않으므로 보상 동작이 명시적으로 필요하다.
  `contentHash == null` 을 "레거시 floor 배포" 로 통과시키던 분기도 제거했다: 그 상태는 배포 형상이
  아니라 **store 좌표 미동봉·미설정이라는 런타임 사고**이고(ADR 0063 — engine 은 DB 를 못 읽어 좌표를
  매 요청에 받는다), 같은 상황에서 digest 본문 저장은 이미 예외를 던지고 있어 두 축의 자세가
  어긋나 있었다. 그리고 이 규칙은 호출부마다 붙일 것이 아니라 spec I17 의 invariant 한 줄이다 —
  세 번째 쓰기 경로가 생기면 같은 실수가 반복된다. ⚠️ 대상은 **canonical 이 store 인 쓰기**뿐이다:
  `ek_catalog`(canonical=RDB)와 세션 표(store 에 안 올림, I22)는 의도적으로 제외.
- **2026-08-02 (7)** — D9(GC)의 "존재 목록 = `WRITE − COLLECT`" 를 **"그 뒤로 회수되지 않은 `WRITE`"**
  로 정정했다. 회수 이력이 *있다는 것만으로* 배제하면, 같은 내용이 다시 저작된 객체(같은 본문으로
  되돌리기·같은 파일 재업로드 — 평범하다)가 실재하는데도 영영 후보에 못 올라 누수가 된다. 보존 기간
  정리도 짝으로 고쳤다 — 회수 뒤의 `WRITE` 까지 자르면 살아있는 객체의 존재 기록이 사라져 앞의 수정이
  무력화된다(`c.id >= e.id` 로 *닫힌* 구간만 자른다). 순서 기준은 `created_at` 이 아니라 `id` 다 —
  초 정밀도 벤더에서 같은 초의 `WRITE`·`COLLECT` 가 동률이면 판정이 뒤집힌다. 방향은 여전히 안전한
  쪽(오삭제가 아니라 누수)이라 아무도 아프지 않고, 그래서 회귀 테스트 없이는 드러나지 않는다.
  ⚠️ 이 수정은 **dedup 경합**(GC 가 지우는 중에 `put()` 이 `exists()=true` 를 보고 PUT 을 건너뛰는 창)
  과는 별개다 — 그쪽은 나이 가드가 "새로 만든 객체" 만 보고 "새로 *참조된* 옛 객체" 는 안 보는 문제로,
  아직 열려 있다.
- **2026-08-02 (6)** — D6 의 **catalog(행) 축이 빠진 채 배포될 뻔한 것**을 잡아 구현했다. 표(parquet)만
  hash diff 증분을 타고 catalog 는 여전히 세대가 어긋날 때마다 전량 materialize 를 탔다 — 즉 §1-(2) 가
  "고칠 문제" 로 지목한 바로 그 상태(`catalog_upsert` 가 런타임 미러에만 쓰임)가 그대로 남아 있었고,
  셀 편집 하나가 모든 노드의 catalog 전량 재생성(본문 blob 을 digest 수만큼 재수신)을 유발했다.
  이제 두 축이 한 세대·한 서비스(`EkIncrementalRefreshService`)에서 돈다. digest 행의 변경 판정은
  **본문을 읽지 않고** 되는데(행의 body 를 제외한 필드는 RDB 에 있고 body 는 `body_hash` 가 대표),
  그래서 "무엇이 바뀌었나" 를 blob 왕복 0 으로 정하고 바뀐 것만 본문을 받는다 — 이것이 증분의 실제
  이득이다. 사라진 digest 회수를 위해 engine 에 `catalog_delete_names`(영구 행만, 동명 런타임 행 보존)를
  더했고, 로컬 상태 키에 `kind:` 를 접두해 표명과 digest 명이 겹칠 때의 상호 오염을 닫았다. 곁가지로
  `read_local_state` 가 쓰기 연결을 잡던 것(EK 조회마다 배타 락 → 동시 조회 직렬화)을 읽기 연결로
  내렸다. FTS 재색인은 기본적으로 증분에서 돌지 않는다 — 근거·노브는 ADR `0067`.
- **2026-08-02 (5)** — `quvi_ek_mutate_history` 에 **결과 parquet 해시**를 더해 편집 이력을 버전 축에
  못박았다. 이력은 여전히 복구 재료가 아니지만(I24), diff 가 표 변경을 셀 단위로 펼 때 구간을 **시각
  범위가 아니라 해시 사슬**로 고른다 — 커밋 경계에 걸린 편집이 밀리는 창이 사라지고, 표가 셀 편집이
  아니라 재적재로 바뀐 경우가 "고를 편집이 없다" 로 드러난다. spec I24 에 sub-bullet 로 승격.
- **2026-08-02 (4)** — 구현하며 확정한 것을 본문에 반영. D4 의 논리 스키마를 물리 이름으로 못박고
  (`quvi_ek_structured_table` 유지, `extract_hash`/`extract_version`·`commit.seq`·`quvi_ek_blob_event`
  추가, `commit_entry` 메타를 개별 컬럼으로), D7 에 **구현 중 발견한 제약** 셋을 더했다: DuckDB 는 한
  프로세스에서 `read_only` 가 다른 연결을 겹쳐 열면 죽으므로 파일마다 readers–writer 락이 필요하고,
  교체는 파일이 아니라 staging 테이블 단위여야 하며, 세션 표의 소멸·이름 충돌 불가가 파일 분리로
  공짜였던 것이 이름 규약·테이블 DROP·등록 게이트로 넘어온다. 설계 draft `docs/spec/_drafts/ek_versioning.md`
  제거 — 그 δ~η 는 spec I24·I29 로 정착했다(ADR 0042 의 참조도 그쪽으로 옮김). ⚠️ 배포된 changeset
  `v2.2.1/001`·`003` 의 주석은 그 draft 를 가리킨 채 남는다 — Liquibase checksum 때문에 못 고친다.
- **2026-08-02 (3)** — Appendix 5(reference-only 성실성)를 ADR 0037 재독으로 해소. 0037 이 금지한 것은
  **raw body 사본**이고 파생 cache 보유는 같은 ADR 이 명시한 설계다 — parquet 은 후자다. 딸린 변화 하나만
  명시했다: 외부 데이터의 내부 보존이 **우연한 휘발성 → 명시적 내구성**(retire 의 propose-only 설계와는
  오히려 정합). ACL 은 새로 생기지 않으며, spec I27 의 403 취급은 **본 결정 범위 밖 논점**으로 Appendix 6
  에 분리했다.
- **2026-08-02 (2)** — Appendix 의 "관측 필요" 항목 넷 중 **셋을 그 자리에서 해소**했다. 2(bloat·락)는
  실측으로 — bloat 은 애초에 없었고 락은 ATTACH 가 아니라 staging 교체로 934배 줄었다(**ATTACH 재검토
  신호 철회**). 4(hash 노출)는 코드 확인으로 — 어느 DTO 에도 없다. 3(parquet 호환)은 핀 고정 확인으로
  범위가 "업그레이드 시점" 으로 좁아졌다. 남은 5(reference-only 성실성)는 **관측이 아니라 판단**이라
  성격이 다르다. §3.5 에 실측 3행 추가.
- **2026-08-02** — D9 의 미결(GC 방식)을 **전량 스캔 + 나이 가드 + 저장소 이벤트 로그**로 해소, refcount
  기각(Appendix 1). 그 로그가 §4 에 함의를 하나 더 만든다 — 키에서 도메인 prefix 를 뺀 대가로 **용량
  회계가 store 에서 RDB 로 넘어온다**. revert 가 프로즈와 표를 **함께** 되돌린다는 것은 spec I29 로
  승격(D5 의 "revert 의미 현행 유지" 를 범위 면에서 확장).
  회수 판정이 **전 db_connection 전역**이라는 것은 spec I26 에 불변식으로 승격 — CAS dedup 이 도메인
  격리를 가로지르는 유일한 지점이라 안 적으면 반대로 읽힌다.
- **2026-08-01** — 신규 작성. ADR 0047 §6(공유 store = DuckDB 버전 레지스트리) + "프로즈는 text_store"
  반전, ADR 0042(제안) 를 hash 매니페스트로 개정, ADR 0021 per-VM 재구체화를 불변 입력 위에서 복원.
