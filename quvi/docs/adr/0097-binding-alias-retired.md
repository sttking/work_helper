# 0097. binding alias 를 폐기한다 — 소스를 가리키는 값은 `universe_source_id` 하나다 — Decision Record

> Date: 2026-08-20
> 영향 도메인: semantic_layer(§ 소스 좌표), federation(의도된 비대칭 하나 소멸)
> 관계: ADR [0087](0087-tenancy-model-universe-over-sources.md) **D4**(*"alias 를 payload 로 갖는
>   1급 관계"*)와 **D10**(*"행의 존재는 불변, alias 는 가변이고 버전 대상"*)의 alias 절반을 걷는다.
>   binding 행 자체와 그 불변(존재 불변)은 그대로다.

## 1. 맥락 / Context

`quvi_universe_source.alias` 는 "이 Universe 가 그 소스를 부르는 이름"으로 설계됐다. 소스를 가르는
일에서 이 값이 실제로 맡은 몫을 세어 보면 다음과 같다.

| 하는 일 | 쓰는 값 |
|---|---|
| model 이 어느 소스인지 저장 | `quvi_semantic_model.universe_source_id` |
| 같은 테이블명 구분 | `uq_quvi_semantic_model_version_id_universe_source_id_table_name` |
| 문장이 나갈 물리 DB 결정 | `StatementTargetResolver.resolve(universeSourceId, …)` |
| import-tables 가 소스 지목 | `SlImportService` → `connectionId` |
| **alias** | **없음** |

alias 의 자리는 하나였다 — `SlModelDto.sourceAlias` 로 들어와 `resolveDbBinding` 이 binding id 로
바꾸는 **입력 형식**. 그런데 그 필드를 채우는 호출자가 하나도 없었다(admin JS·quvibot `TableEditHandler`·
seed 전부 안 넣는다). 즉 모든 호출이 "지목 없음" 분기로 들어가 유일 소스를 유도했고, alias 를 읽는
코드 경로는 실행된 적이 없다.

설계 문서가 약속한 나머지 둘도 서지 않았다. `UniverseSource.rename()` 은 호출자가 0 개였고(D10 의
*"alias 는 가변이고 버전 대상"* 이 구현된 적 없다), *"적재 테이블 이름의 접두"* 는 `federation.md` 가
**쓰지 않기로** 결론냈다 — 적재명에 소스 한정자를 넣으면 소스 구성이 agent 에게 드러나기 때문이다.

## 2. 결정 / Decision

**`quvi_universe_source.alias` 와 `uq_quvi_universe_source_universe_id_alias` 를 지운다**(`v2.9.12`).
`SlModelDto.sourceAlias` · `resolveDbBinding` · `dbBindingIdByAlias` · `dbSourceAliasesOf` ·
`freeAlias` · `UniverseSource.rename()` 도 함께 걷는다. model 생성은 이미 존재하던
`UniverseService.soleDbBindingIdForUniverse` 를 쓴다 — 소스가 하나면 유도하고 0 개·2 개 이상이면 던진다.

`UniverseNaming.alias()` 는 남긴다. `v2.9.0`·`v2.9.7` 의 백필이 컬럼이 살아 있던 시점에 돌기 때문이다 —
마이그레이션은 역사의 기록이라 뒤에서 바꾸지 않는다.

**D10 의 존재 불변은 유지한다.** 이 ADR 이 걷는 것은 binding 의 *이름*이지 *행*이 아니다.

## 3. 근거 / Why

1. **잃는 동작이 없다.** 저장·유일성·라우팅이 전부 id 로 돌고 alias 읽기 경로는 실행된 적이 없다.
   다중 소스 Universe 의 저작은 이 절단 *전에도* 막혀 있었다 — 지목 입력을 채우는 쪽이 없어서다.
2. **채워지지 않는 표면은 거짓말을 한다.** `sourceAlias` 가 DTO 에 있으면 "소스를 지목할 수 있다"로
   읽히고, 실제로는 못 한다. 표면이 있는 채로 두면 federation 을 붙일 때 *설계*가 아니라 *발굴*을 한다.
3. **이름이 둘이면 어느 것이 identity 인지 흐려진다.** `Universe.name`(사람이 읽는 라벨) 과 alias 가
   같은 문자열에서 유도되고 한쪽만 rename 되는 구조라, 운영자가 이름을 바꿔도 alias 는 그대로였다.

## 4. 버린 선택지

- **`sourceAlias` 를 살리고 채우는 쪽을 만든다.** 지목 표면을 지금 설계하는 것이다. 기각 이유:
  다중 소스 Universe 를 실제로 세워 본 적이 없어 무엇을 지목해야 편한지(alias / connectionId /
  binding id) 실물 근거가 없다. 근거 없이 고른 표면은 federation 이 서면 다시 갈린다.
- **alias 대신 `dbConnectionId` 로 지목한다.** `SlImportService` 와 키가 통일되는 이점이 있다.
  기각 이유는 위와 같다 — 지목이 필요한 상황 자체가 아직 없다. 필요해질 때 `SlImportService` 와
  묶어 한 번에 정한다.

## 5. 알려진 잔여

- **다중 소스 Universe 의 저작 표면이 없다.** `soleDbBindingIdForUniverse` 는 소스가 2 개 이상이면
  던진다. federation 이 설 때 이 자리에 지목 표면이 들어온다.
- **export 가 소스 좌표를 안 싣는다.** `SlExportImportService` 는 model 을
  `name/description/dbName/schemaName/tableName` 만 내보낸다. 배포를 넘는 이식에서 소스를 되짚을
  근거가 없다는 뜻이고, 지목 표면과 같은 라운드에 정해야 한다.
