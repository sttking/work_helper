# 0141. pipelineTypes 는 버전 축 밖에 산다 — Universe 에 하나, 이름이 키 — Decision Record

⚠️ **Superseded by ADR [9wrv2k](9wrv2k-wiring-is-a-version-value.md)** (2026-10-13) — prompt·response format 의 pipelineTypes 는 version 마다 한 벌인 배선이 되어 branch 에서 고치고 PR 로 main 에 오른다.

> Date: 2026-09-11
> 영향 도메인: sl_version, context, ui_ux, quvibot, pipeline
> 관계: ADR [`0096`](0096-overlay-model-retired-axis-a-flipped.md) 이 prompt·tool·response format 을
>   버전 축에 올린 결정은 그대로다 — 여기서 내리는 것은 그 행의 **한 필드**뿐이다.
> ⚠️ **tool 부분은 [hnd7rh](hnd7rh-tool-placement-is-per-node-not-per-pipeline.md) 가 되돌렸다** — tool 에는
>   pipelineTypes 가 없고 배치는 node 단위다. prompt·response format 부분은 그대로다.

## 1. 맥락 / Context

prompt·tool·response format 의 `pipelineTypes`("어느 파이프라인용 분류") 는 ADR 0096 이후 버전 행의
컬럼(조인 테이블)이었다. 그 행이 버전에 속하므로 이 필드도 diff·merge 에 실려야 했고, 실제로 빠져 있어
브랜치에서 고친 태그가 merge 에서 조용히 유실된 사고(2026-08-25)가 있었다 — `sl_version.md` I1 은 그
사고 뒤 "표시용 metadata 라는 이유로 빠질 근거가 되지 않는다" 고 못박았다.

그 뒤 다른 모양의 증상이 왔다. 콘솔 `/context` 에서 도구의 태그를 고치면 자동 브랜치에 떨어지는데,
설정 화면의 Pipeline 탭(노드 배선)은 그 Universe 의 main 만 읽는다. 태그를 고친 사람은 노드 편집기의
도구 선택지가 한참 안 바뀌는 것을 보고 캐시 문제로 읽었다. 캐시가 아니라 **값이 사는 축과 값을 쓰는
자리의 축이 다른 것**이었다:

- 이 값의 소비자는 둘뿐이다 — 노드 배선 편집기의 도구 선택지 필터와, fresh 배포의 기본 배선 시더.
  둘 다 Universe 단위(`NodeConfig.universeId`)이고 브랜치 없이 즉시 반영된다.
- 런타임은 이 값을 보지 않는다. 답의 품질을 바꾸는 것은 도구의 description·parameters 이지 태그가
  아니다.
- I1 이 이 값을 버전 축에 둔 근거는 "행이 버전에 속하면 편집 가능한 필드도 diff 에 실려야 한다" 는
  기계적 귀결이었지, 태그를 리뷰·롤백하겠다는 결정이 아니었다.

## 2. 결정 / Decision

1. **`pipelineTypes` 는 버전 행에서 뺀다.** Universe 에 하나이고 이름(tool name · prompt name · format
   name)이 키다. prompt 는 name 만 키라 같은 이름의 description 변형은 같은 태그를 받는다.
2. **저장은 `quvi_text_store` 의 Universe 단위 JSON 키**(`CONTEXT_SCOPE`, entityId = universeId,
   field = tools/prompts/formats). 새 테이블·changeset 없음. **옛 조인 테이블 세 개는 같은 릴리스에서
   드롭한다**(`v2.12.3`) — 아래 §5 참조.
3. **diff·merge·fork·revert·export 는 이 값을 모른다.** 행에 없으므로 실을 것이 없다. export 파일에는
   여전히 항목별 `pipelineTypes` 가 실리되 출처가 Universe 저장소이고, import 는 그 Universe 에 덮어쓴다.
4. **seed 는 같은 저장소에 insert-if-absent 로 심는다** — 이름이 적혀 있으면(빈 set 이어도) 손대지
   않는다. 버전 축 밖이라 커밋을 만들지 않는다. 부팅 1회 이행(`ContextScopeMigration`)이 옛 행의 태그를
   먼저 옮기고, 태그가 없던 행도 빈 set 으로 적어 seed 가 릴리스 기본값으로 덮지 못하게 한다.
5. **도구의 태그를 고치는 창구는 설정 화면의 Pipeline 탭**(각 파이프라인 머리의 "Tools") 이다. 콘솔의
   도구 토글과 `EditContext` 의 `pipelineTypes` 인자는 뺀다 — 인자가 오면 어디서 고치는지 답하며
   거절한다. prompt·response format 의 태그는 콘솔에 남되 브랜치를 타지 않는다.

**버린 접근 — 컬럼을 두고 같은 이름의 모든 버전 행에 미러링.** diff 에서만 빼고 쓰기를 main 과 살아
있는 브랜치 전부에 뿌리는 방식. 작아 보이지만 revert 가 옛 버전의 행을 통째로 복사하므로 revert 마다
옛 태그가 되살아나고, 그것을 막으려면 revert 뒤 재동기화가 붙는다. 저장소를 빼내는 쪽이 fork·merge·
revert·export 전부를 손대지 않는다.

**버린 접근 — 새 테이블.** 옳은 최종 모양일 수 있으나 changeset 버전 결정과 DBA 전달이 따라오고, 되돌리기
쉬운 형태(`docs/reversible_experiments.md`)가 지금 이득이다. 값이 굳으면 졸업은 별건이다.

## 3. 근거 / Why

- **자리는 소비자가 정한다.** 배선(NodeConfig)은 Universe 단위이고 브랜치 없이 즉시 저장된다. 그
  배선의 선택지를 정하는 태그만 merge 를 기다리는 것은 일관성이 없다. 태그가 브랜치 실험의 대상이
  아닌 것도 같은 이유다 — 배선 편집도 이미 그런 실험이 안 된다.
- **표면 배치 절차(`ui_ux.md` §4)를 타면 도구의 태그는 화면이다.** 사람이 책임지는 배선 조작이고(I6),
  배선과 한 일을 끝내는 데 함께 필요하며(I12), agent 도구 인자는 존재만으로 과금된다(I5). prompt·
  response format 의 같은 필드는 소비자가 콘솔 목록의 필터뿐이라 화면이 설 이유(I8)가 없다 — 같은
  이름의 값이 리소스에 따라 다른 자리로 가는 의도된 비대칭이다.
- **행에 반만 걸치지 않는다.** I1 의 침묵(diff 에 없는 편집 가능 필드)은 "행에 있는데 diff 에 없음"
  에서 온다. 행에서 아예 빼면 그 침묵이 생길 자리가 없다.

## 4. 함의 / Consequences

- **`sl_version.md`** — I1 의 pipelineTypes 문단이 반전된다: 행 밖, Universe 직속, diff 에 없음.
- **`context.md`** — I9 에 도구 태그가 "고치는 표면" 셈에서 빠진다는 단락. 콘솔·admin agent 는 읽기만.
- **`ui_ux.md`** — §5 에 리소스별로 자리가 갈리는 비대칭 한 줄.
- **`quvibot.md`** — name-contract 가 태그의 출처가 아니라는 문장의 거처 표기.
- **`docs/tool_authoring.md`** — 태그가 버전 행 밖이고 설정 화면에서 바뀐다는 한 줄.
- **seed `tools.yaml`** — `EditContext` 의 인자·설명에서 pipelineTypes 가 빠진다. seed 는 insert-if-absent
  라 **배포된 행은 옛 스키마를 계속 광고한다** — 핸들러가 그 인자를 거절하며 화면을 가리키고, 운영자는
  `/context` 로 EditContext 의 parameters 를 갱신한다.

## 5. 의도된 비대칭 / 예외

- 같은 `pipelineTypes` 필드가 도구는 설정 화면, prompt·response format 은 콘솔에서 바뀐다 (§3).
- `ToolUpdateRequestDto` 하나에 본문(버전 행)과 태그(Universe)가 함께 실린다 — 본문이 실려 올 때만
  브랜치 게이트를 건다. 태그만 온 요청은 main 위에서도 통과한다.
- ~~옛 조인 테이블 세 개(`quvi_*_pipeline_type`)가 스키마에 남는다. 아무도 읽지 않는 dead 행이며 드롭은
  별건이다.~~ **철회(2026-09-11).** 읽히지 않는 것과 무해한 것이 다르다: `v2.1.7` 이 이 표의 FK 를
  CASCADE 에서 NO ACTION 으로 바꿔 둔 탓에, 아무도 안 지우는 dead 행이 부모(`quvi_*_main`)의 삭제를
  막는다. 배포 당일 SL 버전 삭제가 `fk_quvi_prompt_pipeline_type_main` 으로 실패했다 — 이행이 지우는
  경로를 걷어낸 순간 그 표는 dead 가 아니라 잠금이 되었다. 드롭은 `v2.12.3` 에서 같은 릴리스에 한다.

## Appendix

### Changelog
- **2026-09-11** — 신규 작성.
- **2026-09-11** — §5 의 "옛 조인 테이블은 남아도 무해" 를 철회하고 §2.2 를 같은 릴리스 드롭으로
  고침 (`v2.12.3`). 근거는 §5.
- **2026-10-02** — tool 부분을 hnd7rh 가 되돌림(머리말 배너).
