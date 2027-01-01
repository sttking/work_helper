# 0042. 외부 지식(EK) digest 이력·버전 — RDB-canonical event-log + commit checkpoint (sl_version 미편입) — Decision Record

> ⚠️ **Superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — there is no Note history and no commit-checkpoint revert any more; a Document Query stands off every version axis.

> ⚠️ **Partially superseded by ADR [`0064`](0064-ek-content-addressed-blob-and-derived-duckdb.md)** (2026-08-02) — commit checkpoint 의 저장 형태가 **"전 digest body 통째 복사(`EK_COMMIT_DIGEST_BODY`)" → "RDB 메타 스냅샷 + blob content-hash 매니페스트"** 로 바뀐다. 이로써 이 ADR 이 "후속 과제" 로 남긴 **append-delta 저장 최적화가 델타 로직 없이 달성**된다(안 바뀐 digest = 같은 hash). commit/diff/revert 의 **의미론(스냅샷 checkpoint · forward 복원)은 그대로 유효** — 바뀌는 것은 body 의 거처와 중복 제거 방식뿐. 비준 전이라 개정 비용이 낮다는 점이 0064 의 근거 중 하나다.
> ⚠️ **Partially superseded by ADR [`0107`](0107-ek-digest-search-metadata-axes-retired.md)** (2026-08-10) — §2 D4 의 metadata 목록이 대체된다: checkpoint 가 스냅샷하는 metadata 는 `name·kind·description` 이다. `category`·`entity`·`alias` 축이 폐기되면서 그 세 필드의 FieldChange 도 사라진다. diff = SL diff 엔진 재사용이라는 결정 자체는 유효.
> Date: 2026-07-05
> 영향 도메인: `knowledge.md` (I5 개정 + 신규 invariant — 아래 δ~η 는 I24·I29 로 정착), `sl_version.md` (참조 — diff 엔진 재사용·lifecycle 미편입 명시), `architecture.md`
> 관계: ADR `0041-ek-document-digest-duckdb-catalog-and-sql-native-retrieval`(Iβ regenerable 파생 cache 모델 **확장**), `0021-ek-scale-out-coherence`(세대 freshness 수렴 모델 **재사용**), `0025-multi-instance-vm-local-file-state`(canonical-in-shared-substrate — **준수**), `0028-ek-drift-maintenance-agent`(Assayer — approve=commit 트리거 + 중복실행 gap), `0037-ek-custody-textstore-floor`(custody floor **유지**), `0033-multi-instance-db-consistency-coordination`(sentinel-lock 패턴 재사용); `federation.md` I25.

## 1. 맥락 / Context

EK 는 지금 두 요구가 겹쳐 있다.

1. **변경 이력(diff) + 롤백 + audit.** `knowledge.md` I5 는 EK 를 version-free 로 두면서 **변경 이력 보존을 "별도 과제(audit log)" open question 으로 명시적으로 미뤄뒀다**(Appendix 924-926). Assayer 라는 무인 편집자가 digest 를 연속 수정하는데, 무엇이 언제 어떻게 바뀌었는지 보고 되돌릴 수단이 없다.
2. **text_store 저장 효율.** 문서형 digest body 는 긴 마크다운인데 vendor-neutral 제약상 `VARCHAR(4000) × seq` 분할 저장이고(`TextStoreService`), 문서 편집(`EditDigest`)이 매번 **body 전체를 DELETE→재INSERT**(write amplification)한다.

이 결정은 그 둘을 **기존 아키텍처를 뒤집지 않고** 충족한다. 결정 과정에서 코드/ADR 대조로 아래가 확정됐고, 이 ADR 은 그 위에 선다:

- **canonical 은 공유 DB, DuckDB 는 VM-local 재생성 cache** — 핵심 반전은 *이중화 = 공유 볼륨에 파일 올리기* 가 거꾸로라는 것이다. 권위는 공유 DB, VM-로컬은 재생성 cache. `federation.md` **I25**, ADR 0025(canonical-in-shared-substrate). `SERVER_SPEC_BASE.md` **결정 F**: 이 분류·메커니즘은 active/active·active/standby **모드 불변**이고, 차이는 config 게이트(`quvi.ek.freshness-check-enabled`, 이중화에서만 true) 하나다.
- **DuckDB 는 공유 authority 가 될 수 없다** — single-writer-per-file(다중 프로세스/호스트 동시 write 불가), 네트워크 FS 위 파일 락 불신뢰. 그래서 구조화 EK 는 이미 **공유 DB `quvi_ek_mutate_history`(append-only, id-정렬) + seed(text_store) → DuckDB seed⊕replay** 로 산다(ADR 0021). 동시 writer 는 **락이 아니라 append-only 로그 + 세대 freshness 재구체화** 로 결정적 수렴한다.
- **DuckDB 는 metadata-only 가 아니다** — `ek_catalog_base` 는 body 전문 사본 + metadata + `data_table` 포인터를 들고, 구조화 store A 는 쿼리 가능한 실 테이블을 든다. RDB 와 DuckDB 는 둘 다 content 를 갖고, 차이는 authority(정본 vs 파생)다(ADR 0041 §5).

## 2. 결정 / Decision

**채택한다.** EK digest 에 **RDB-canonical event-log 기반 버전 이력 + commit checkpoint** 를 도입한다. `sl_version`(`LayerVersion`)에는 **편입하지 않는다**.

- **D1. 문서 digest 편집을 구조화와 같은 seed⊕append-log 모델로 통일.** 현재 문서 `EditDigest` 는 text_store body 를 통째 덮어쓴다 → 이를 **seed(최초 authoring body, text_store) + append-only 편집 이벤트(delta)** 로 바꾼다. `EditDigest` 는 본디 `(oldString→newString)` replace 라 **delta 로그가 자연스럽다**. 현재 상태 body = **seed ⊕ replay(deltas)**. 구조화가 이미 쓰는 `quvi_ek_mutate_history` 패턴(ADR 0021)을 문서 digest 로 확장 — 별도 문서용 이벤트 로그(예: `quvi_ek_digest_edit`) 또는 mutate-history 통합.
- **D2. commit = 로그 위 named checkpoint 태그.** commit 은 **백업/durability 가 아니다** — seed+로그가 이미 연속 durable·수렴(공유 DB)이라 크래시로 잃을 게 없다. commit 은 diff 대상·롤백 지점이 되는 **db_connection 단위 이름표**일 뿐(로그 position + message + author 기록). 값싸다.
- **D3. commit 트리거 = 사람 명시 + Assayer approve.** (a) admin 명시 commit 버튼, (b) Assayer escalation 의 **approve = commit**(리뷰 승인이 checkpoint 를 찍음 — 사람이 이미 loop 에 있는 지점, ADR 0028).
- **D4. diff = SL diff *엔진* 재사용(lifecycle 아님).** `SlVersionDiffService`·`FieldSpec`·`LineDiffType`·`diff-modal.js` 컴포넌트를 **코드로 재사용**. granularity: checkpoint 범위 내 **digest 단위** — body 는 **LineDiff**, metadata(category/kind/entity/alias)는 **FieldChange**. `LayerVersion→FieldChange` shape 미러. **branch/merge/PR 장치는 미재사용**.
- **D5. UI = admin/ek "History" sub-tab.** `admin/versions`(=`version-panel.js`, Main History/Branches/PR)는 **SL 전용 유지**. EK 이력/diff/revert 는 admin/ek 콘솔의 신규 History sub-tab. 이는 admin/ek 콘솔의 여러 탭 중 *versioning* 탭이며, 나머지 read-surface(Documents/Structured 브라우저·Search Test)는 **ADR 0041(catalog 파생 read) 소관**이지 이 ADR 소관이 아니다 — 이 ADR 은 History/commit/diff/revert 만 정의한다.
- **D6. text_store = seed floor + 압축, 편집은 append-delta.** committed body seed 는 text_store(ADR 0037 floor 유지). **편집은 로그에 delta append → text_store body 전체 재기록 제거**(write-amplification 해소). seed 자체는 압축(deflate→base64, write-on-change). 주기 compaction(로그를 접어 새 seed baseline)은 후속.
- **D7. Assayer 중복실행 gap 동시 처리.** Assayer 스케줄러는 멀티인스턴스 리더 가드가 없어(pending-review TOCTOU 뿐, 락 없음) 두 인스턴스가 같은 digest 를 동시 maintenance → 중복 리뷰/racing edit 가능(ADR 0028·0033 미커버). 버전 작업이 같은 write 경로를 건드리므로 이때 **yaja 가 쓰는 sentinel-row `SELECT … FOR UPDATE` 패턴(ADR 0033 Class 3)을 Assayer 에 적용**한다.

**버린다.**

- **EK 를 `sl_version`(`LayerVersion`)에 편입.** category error — (1) EK 는 db_connection 귀속·**모든 SL 버전 공유**(`SlVersionDataCopyService:300` "복사할 메타 없다"), SL 실험 branch 마다 외부 지식 fork 는 무의미. (2) **Assayer** 무인 연속 편집이 "모든 변경 = 수동 branch 게이트" 전제를 깬다. (3) EK 는 opt-in tool-call(I15)이라 gold-SQL **test→promote 루프에 걸 데가 없다**. (= I5 의 version-free 근거.) diff 엔진만 빌리고 거버넌스는 안 빌린다.
- **DuckDB-as-authority / working-tree(초기 검토안).** DuckDB 를 live 정본으로 두고 text_store 를 commit-only 백업으로 강등하는 안. **멀티인스턴스에서 배제** — DuckDB 는 VM-local·공유 불가라, live 미커밋 상태를 VM-local 파일에 두면 인스턴스 간 divergence(ADR 0025 canonical-in-shared-substrate 위반 — "거꾸로 직관"). 단일 인스턴스 전용이라면 성립하나, 제품은 이중화를 지원하므로(모드 불변, 결정 F) 이는 **"EK 단일-인스턴스 전용" 이라는 별도 제품 결정 없이는 불가**. 그리고 얻는 실익이 없다(아래 §3).
- **audit-log-only(I5 종전 기본안).** append-only 평면 로그는 이력은 주나 diff·rollback·checkpoint·backup 통합을 못 준다. event-log + checkpoint 가 이를 포섭한다.

## 3. 근거 / Why

- **기존 수렴 모델의 무료 확장이다.** 구조화 EK 는 이미 "seed + append-only 로그 → seed⊕replay cache" 로 멀티인스턴스 수렴을 리더 없이 달성한다(ADR 0021). 문서 digest 만 이 밖(text_store 덮어쓰기 + 세대 freshness full-rebuild)에 있었다. 문서를 같은 event-log 로 끌어들이면 **버전 이력·diff·write-amplification 해소가 한꺼번에** 떨어지고, 멀티인스턴스 correctness 는 ADR 0021 모델을 그대로 상속한다(모드 불변). 새 패러다임이 아니라 이미 있는 것의 확장.
- **commit 이 백업이 아니라는 게 핵심이다.** "계속 동기화(로그)하면 commit 왜?" 의 답 — 백업/durability 는 seed+로그가 *항상* 준다(commit 무관). commit 은 오직 *버전 UX*(이름표·diff·rollback)다. 그래서 commit 은 값싼 태그이지 데이터 이동 이벤트가 아니고, 무인 Assayer 의 approve 로도 자연스럽게 찍힌다.
- **DuckDB-authority 는 배제될 뿐 아니라 실익도 없다.** DuckDB-중심 경험(admin·agent 가 DuckDB 에서 읽기, 구조화 테이블 브라우징, 검색)은 RDB-canonical 에서 **그대로 다 나온다**(ADR 0041). write-amplification 도 append-delta(D6)로 해소된다. 즉 authority 를 뒤집어 얻을 게 없고, 모드 불변 계약(HA 고객 대응)만 잃는다.
- **diff/commit ≠ sl_version 의 일.** `sl_version` 은 always-on context(SL/prompt/tool/RF)를 gate·promote 하는 단위다 — branch/merge 는 거버넌스 장치, diff/commit 은 부산물. EK 가 필요로 하는 건 promote 거버넌스가 아니라 history+checkpoint 다. 엔진(diff)만 빌리고 거버넌스는 안 빌리는 게 정확한 경계.
- **I5 는 부분 개정이지 폐기가 아니다.** I5 의 근거(작은 blast-radius·test-loop 부재·Assayer 무인)는 *"branch-게이트·promote 로 관리 말라"* 를 정당화한 것이지 *"이력을 갖지 말라"* 가 아니다. spec 이 이력을 open question 으로 남겨뒀고, 이 ADR 이 **branch 없는 선형 이력**으로 답한다 — promote-gate 금지 유지, 이력 공백 해소. gate 요구는 admin 권한(I10)이 충족.

## 4. 함의 / Consequences

- **`knowledge.md`** (아래 신규 invariant 는 **I24**(셀 편집 = 감사 기록)·**I29**(commit checkpoint)로 정착했다):
  - **I5 개정** — "EK 는 버전 관리 대상 아님" → "EK 는 SL Version(branch/merge/promote) **lifecycle** 대상이 아니다. 단 **RDB-canonical 선형 commit-이력**(branch 없음)을 갖는다." promote-gate 근거 유지, 이력 공백 해소, open question(924-926) resolved.
  - **신규 invariant** — (δ) 문서 digest 콘텐츠 = seed(text_store) ⊕ append-only 편집 로그; DuckDB 는 그 파생 cache(Iβ·I25). (ε) EK commit 은 db_connection 단위 로그 checkpoint 이며 백업/authority 가 아니라 버전 태그다; 트리거 = admin 명시 또는 Assayer approve. (ζ) EK 이력은 선형(branch/merge 없음); diff 는 digest 단위(body LineDiff + metadata FieldChange). (η) Assayer maintenance 는 인스턴스 간 sentinel-lock 으로 single-flight.
- **`sl_version.md`** — EK 는 `LayerVersion` chain·`SlVersionDataCopyService` clone 에 **계속 미참여**. `SlVersionDiffService`/`FieldSpec`/`LineDiffType`/`diff-modal.js` 는 **EK History 뷰가 재사용하는 공용 diff 엔진**임을 명시(lifecycle 결합 아님).
- **`architecture.md`** — EK 토폴로지에 문서 digest 의 seed⊕log 모델(구조화와 동형) + admin/ek History sub-tab 추가.
- **Liquibase** — 문서 digest 편집 로그 테이블(예: `quvi_ek_digest_edit`) + commit checkpoint 테이블(예: `quvi_ek_commit`, db_connection 단위 선형). FK NO ACTION + `context="with-fk"`, 부모 삭제 cascade app-owned. Assayer sentinel-lock row(ADR 0033 패턴). 버전 디렉토리는 changeset 작성 시 사용자 확인.
- **관계 ADR** — 0041(Iβ 확장: 문서 body 도 seed⊕log 파생), 0021(세대 freshness 수렴 재사용), 0025(canonical-in-shared-substrate 준수), 0037(custody floor 유지·append-delta 로 write-amp 완화), 0028(Assayer approve=commit + 중복실행 gap), 0033(sentinel-lock 패턴).

## 5. 의도된 비대칭 / 예외

- **SL 은 branch-git, EK 는 linear-commit.** 둘 다 "버전 관리" 지만 lifecycle 이 다르다(promote-gate vs history/checkpoint). diff 엔진 공유, 화면(admin/versions vs admin/ek History)·테이블(`LayerVersion` vs `quvi_ek_commit`) 분리 — 의도된 비대칭.
- **commit 이 백업 자리를 차지하지 않는다.** SL commit(merge)은 main 을 전진시키는 상태 전이지만, EK commit 은 늘-durable 한 로그 위에 이름표만 얹는다 — durability 는 commit 과 무관(seed+로그). "커밋해야 저장된다" 가 아니라 "커밋 안 해도 저장돼 있고, 커밋은 되돌아갈 지점만 표시".
- **commit 트리거가 사람/무인 양쪽.** SL 은 사람만 merge, EK 는 Assayer approve 도 checkpoint 를 찍는다 — 무인 편집자 수용의 의도된 차이.

## Appendix

### 결정 로그 (2026-07-05)

- **모델 선택** = RDB-canonical event-log(구조화 ADR 0021 확장) + commit checkpoint. **DuckDB-authority/working-tree 는 멀티인스턴스(DuckDB 공유 불가·canonical-in-shared-substrate)에서 배제** — 단일-인스턴스 전용 제품 결정이 없는 한 불가하며, 있어도 실익 없음(DuckDB-중심 경험은 RDB-canonical 에서 전부 나옴).
- **commit 의미** = 백업 아님(seed+로그가 연속 durable). 버전 태그(diff/rollback 지점)뿐. → "계속 동기화하면 commit 왜?" 의 답.
- **문서 편집 = append-delta** (통째 재기록 아님) → write-amplification 해소 + 이벤트가 곧 diff. seed 압축(deflate→base64, write-on-change). compaction 후속.
- **diff 재사용 경계** = 엔진(`SlVersionDiffService`/`FieldSpec`/`LineDiffType`/`diff-modal.js`) 재사용, lifecycle(`LayerVersion`/branch/merge/PR) 미재사용. commit granularity = catalog(db_connection), diff granularity = digest.
- **UI** = admin/ek History sub-tab. admin/versions 미편입(branch/PR 3섹션이 EK 에 2/3 부적용 + commit 진입점 Review approve 가 이미 admin/ek).
- **Assayer 중복실행** = 멀티인스턴스 리더 가드 부재(ADR 0028·0033 미커버) → sentinel-row `SELECT … FOR UPDATE`(ADR 0033 Class 3, yaja 선례) 적용.
- **모드 불변** = 단일/이중 같은 코드, `quvi.ek.freshness-check-enabled` 게이트 하나로 전환(`SERVER_SPEC_BASE.md` 결정 F). EK 를 모드별로 다르게 설계하지 않는다.

### Changelog
- **2026-07-05** — 신규 작성(제안). RDB-canonical event-log + commit checkpoint(백업 아닌 버전 태그) 도입, 문서 digest 편집을 구조화 seed⊕log 모델(ADR 0021)로 통일(write-amplification 해소), diff 는 SL diff 엔진 재사용·`sl_version` 미편입, I5 부분 개정(promote-gate 유지·이력 해소), admin/ek History sub-tab, Assayer approve=commit + sentinel-lock. DuckDB-authority/working-tree 배제(멀티인스턴스·모드 불변). (초판의 working-tree 프레이밍은 ADR 0021/0025·I25 대조로 폐기.)
