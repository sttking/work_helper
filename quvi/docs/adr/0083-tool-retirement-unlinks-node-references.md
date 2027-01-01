# 0083. 도구 은퇴가 노드 참조를 함께 뗀다 — 되살려도 운영자 링크는 복귀하지 않는다 — Decision Record

> Date: 2026-08-12
> 영향 도메인: pipeline, mcp_client, sl_version

## 1. 맥락 / Context

노드가 어떤 도구를 쓸지는 `quvi_node_config.tool_names` 가 정한다. 연결 테이블이 아니라
VARCHAR(4000) 안의 JSON 이름 배열이다(v1.9.2 에서 연결 테이블을 접고 배열로 옮겼다). **DB 는 이
참조를 지켜주지 못한다.**

도구 은퇴는 soft delete 다 — `ToolManagementService.deleteTool` 이 branch overlay 를 지우고
`ToolMain.status` 를 DEACTIVE 로 내린다. 그런데 **그 도구를 참조하던 노드 설정은 아무도 손대지
않는다.** `ToolMain.deactivate()` 의 호출자는 이 메서드 하나뿐이라, 은퇴 경로 전체가 이 한 자리로
모이는데도 그렇다.

남은 이름은 실행 때마다 `NodeConfigResolver.resolveToolDefinition` 이 조용히 버리고 WARN 한 줄만
남긴다. 발견은 `InspectGoogleSheet`·`RegisterOrigin` 두 이름이었고 그것도 한참 뒤 전혀 다른 조사를
하다가 우연이었는데, 조사 과정에서 **같은 상태의 도구가 다섯**으로 늘었다(부록 참조).

지금 당장은 로그 잡음이지만, **이름을 재사용하면 조용히 틀린다.** `tool_name` 에 unique 제약이
걸려 있어 동명 도구를 다시 만들면 DEACTIVE 행을 되살리는 경로가 둘이다 — 운영자 생성
(`createTool`)과 버전 diff 적용(`applyDiff` ADDED). 그 순간 노드에 박혀 있던 죽은 이름이 살아나
**아무도 부여한 적 없는 도구가 그 노드에 붙는다.** 이름만 같으면 의미가 달라도 붙고, 이때는
경고조차 나지 않는다.

기존 안내는 사실과 다르다. system-managed 보정(`ensureSystemManagedToolConfig`)의 주석은 *"특정
tool 을 원치 않으면 전역 DEACTIVE 하면 union 대상에서 빠진다 — per-node 토글이 아니라 전역 활성
상태가 올바른 레버다"* 라고 적혀 있는데, union 루프는 `current` 로 시작해 추가만 하고 아무것도
빼지 않는다. **그 레버는 한 방향으로만 작동한다** — 아직 안 들어간 이름은 막지만 이미 들어간
이름은 DEACTIVE 로도 삭제로도 빠지지 않는다.

## 2. 결정 / Decision

1. **은퇴 경로가 참조를 뗀다.** `deleteTool` 이 상태를 내리는 **같은 트랜잭션**에서 모든
   `quvi_node_config.tool_names` 에서 그 이름을 제거한다. 참조무결성은 app 이 단일 소유한다는
   기존 규약을 문자 그대로 적용한 것이다.
2. **운영자 저작 노드에서는 되살려도 자동 복귀하지 않는다.** 재활용 경로(`createTool`·`applyDiff`
   ADDED)가 도구 *정의*를 되살려도 노드 *링크*는 복원하지 않는다. 다시 붙이려면 운영자가 명시적으로
   다시 켠다. **system-managed 노드(ALCHEMIST·GOLD_DIGGER)는 여기서 제외한다** — 그 노드의 tool 셋은
   운영자가 아니라 카탈로그가 정하므로, 같은 이름이 ACTIVE 로 돌아오면 다음 resolve 의 union 이 다시
   붙이는 것이 그 노드의 계약이다. 이를 막는 예외 분기를 두지 않는다.
3. **읽기 경로는 그대로 둔다.** 해석 실패는 지금처럼 그 항목만 버리고 파이프라인은 진행한다.
   실행 중 자동 정리(self-heal)를 넣지 않는다.
4. **MCP 도구는 이 경로를 타지 않는다.** `deleteTool` 의 대상은 `quvi_tool` 행뿐이고 MCP 도구는
   거기 살지 않는다(원격 서버가 정본). 별도 예외 분기를 두지 않는다 — 구조가 이미 갈라 놨다.
5. **캐시를 비운다.** `PipelineConfigChanged` 를 publish 해 `NodeConfigResolver.resolveCache` 를
   evict 한다. 참조를 실제로 뗐는지와 무관하게 **무조건** — 도구 정의 자체가 캐시된
   `PipelineStepConfig` 안에 값으로 박혀 있어서, 은퇴만으로도 캐시는 이미 stale 이다.
6. **거짓 안내를 고친다.** `ensureSystemManagedToolConfig` 주석의 "전역 활성 상태가 올바른 레버다"
   를 실제 동작(union 은 추가 전용, 제거는 은퇴 경로 소관)으로 바꾼다.
7. **이미 남은 것은 소급 changeset 이 아니라 수동 은퇴로 걷고, 재발은 기동 경고로 잡는다.**
   `RetiredToolRowDetector` 가 "ACTIVE 인데 처리할 핸들러도 seed 정의도 없는 행" 을 매 기동 1회
   경고한다. **부팅은 깨지 않고 자동 은퇴도 하지 않는다** — 운영자가 만든 도구도 같은 형상이라
   단정할 수 없고, 은퇴는 참조까지 떼는 행위라 오판의 대가가 크다. seed 토글에 걸지 않는다:
   묻는 것이 "seed 가 심었나" 가 아니라 "지금 DB 에 있는 행을 처리할 코드가 있나" 라서, seed 를 끄고
   덤프로 채우는 배포에서 오히려 더 필요하다.

버린 것: 해석 시점 자동 정리 · 참조를 남긴 채 관측만 · 연결 테이블 복귀 · 재활성 시 링크 복원 ·
정리 changeset · 자동 은퇴.

## 3. 근거 / Why

**이름 재사용이 이 문제의 유일한 "조용히 틀리는" 지점이고, 은퇴 경로 정리만이 그걸 없앤다.** 나머지 증상
(WARN 잡음, 화면에 안 보임)은 시끄럽거나 안 보일 뿐 결과를 바꾸지 않는다. 반면 이름 재사용은
운영자가 부여한 적 없는 도구를 LLM 에 노출시키고 아무 신호도 남기지 않는다. 관측을 아무리 늘려도
이 경로는 관측 대상 자체가 생기지 않는다.

**해석 시점 정리를 버린 이유는 오탐의 대가가 비대칭이라서다.** 읽기 경로에서 쓰기가 발생하는
것도 문제지만, 결정적인 건 **일시적 장애와 은퇴를 구별할 수 없다**는 점이다. 외부 서버가 잠깐
죽거나 네트워크가 끊겨 해석에 실패한 도구까지 노드에서 영구 삭제해 버린다. 잘못 지우면 운영자가
다시 켜기 전까지 복구되지 않는데, 잘못 남겨두는 쪽의 대가는 WARN 한 줄이다. 은퇴 경로는 "사람이
은퇴시켰다"는 사실을 이미 알고 있으므로 이 구별 문제가 애초에 없다.

**연결 테이블 복귀를 버린 이유는 층위 문제다.** 참조를 지우는 코드 한 자리로 풀리는 문제를 스키마
변경으로 키울 이유가 없다. v1.9.2 마이그레이션을 되감는 비용, 두 형태 병존 기간, 배포별 FK 토글
대응이 전부 딸려 오는데 얻는 건 같은 보장이다.

**자동 복귀를 기능으로 보지 않는 이유.** "되살리면 원래 붙어 있던 노드로 돌아온다" 는 은퇴를
되돌리는 사람에게는 편의지만, 이름이 재사용될 때는 그대로 "아무도 부여한 적 없는 도구가 붙는" 사고가
된다. 그리고 **둘을 시스템이 구별할
수단이 없다** — 같은 이름으로 도구를 만드는 행위가 "복원" 인지 "새 도구" 인지는 사람의 의도에만
있다. 구별 못 하는 두 의미 중 하나를 자동으로 고르는 대신, 값싸고 명시적인 쪽(운영자가 다시 켠다)을
고정한다.

**그 논리가 system-managed 노드에는 적용되지 않는 이유.** 위 문단은 "운영자가 부여한 링크" 라는 것이
존재할 때만 성립한다. ALCHEMIST·GOLD_DIGGER 의 tool 셋은 운영자가 고른 적이 없고 코드가 카탈로그에서
파생시킨다 — 그래서 **완전히 새 이름**의 scope 매칭 도구를 만들어도 다음 resolve 에 자동으로 붙는다.
재사용된 이름만 골라 막는 예외를 넣으면 "카탈로그가 정한다" 는 노드 계약과 충돌하고, 그 노드에서만
이름의 과거 이력에 따라 결과가 갈리는 숨은 상태가 생긴다. 은퇴 시점의 unlink 는 그 노드에서도 유효하다
(`defaultToolNames` 가 ACTIVE 만 보므로 DEACTIVE 인 동안은 다시 붙지 않는다) — 유효기간이 "그 이름이
은퇴해 있는 동안" 으로 다를 뿐이다.

**MCP 를 예외 코드로 다루지 않는 이유.** "카탈로그에 없다" 가 "은퇴했다" 를 뜻하지 않는 유일한
집합이 MCP 도구인데, 은퇴 경로는 `quvi_tool` 행 삭제에서만 출발하므로 MCP 이름은 인자로 들어올
길이 없다. 이미 TUI 저장 로직이 같은 취지의 예외를 한 벌 들고 있어, 여기에 두 번째 벌을 만들면
드리프트한다.

## 4. 함의 / Consequences

- **`pipeline.md`** — 노드 tool 참조의 수명이 도구 수명에 종속된다: 은퇴하면 참조가 사라진다.
  운영자 저작 노드는 재등록해도 돌아오지 않고, system-managed 노드는 카탈로그에서 파생되므로 다시
  붙는다(§2-2). `tool_names` 에서 이름이 *빠지는* 경로가 처음으로 명시적 경로(`deleteTool`)를 얻는다 —
  그 전까지 유일한 제거는 TUI 저장의 부수효과였다.
- **`mcp_client.md`** — MCP 도구 이름은 노드 설정에 남는다. 서버가 안 뜬 동안 해석 실패하는 것은
  **정상 형상**이고, 이 결정은 그 상태를 건드리지 않는다.
- **`sl_version.md`** — `deleteTool` 은 main scope 전용(`VersionWriteGuard.rejectIfBranch`)이라
  참조 제거도 배포 스코프 1회다. 브랜치별 노드 설정은 존재하지 않으므로 버전 축과 교차하지 않는다.

## 5. 의도된 비대칭 / 예외

- **TUI 는 system-managed 노드에서도 tool 편집을 연다** — 게이트가 `isToolCalling()` 뿐이고 그 술어에
  ALCHEMIST·GOLD_DIGGER 가 들어 있다. 그래서 운영자가 살아 있는 도구를 끄면 저장·성공 메시지까지 나간
  뒤 다음 resolve 의 union 이 되돌린다(저장 직후 `evictCache` 때문에 그 다음 요청에서 확정적으로).
  **picker 로 손 청소가 먹는 것은 이미 DEACTIVE 인 이름에 한한다** — 그 이름은 명시적으로 끄면
  빠지고, union 도 ACTIVE 만 보므로 다시 안 붙는다(ADR 0084 이후로는 그냥 저장만 해서는 안 빠진다 —
  꺼야 빠진다). 반대로 **ACTIVE 인 도구는 몇 번을 꺼도 되돌아온다.** ⚠️ 부록의 정리 대상 5건이 정확히
  후자다 — seed yaml 에서만 빠졌고 `quvi_tool_main` 에서는 ACTIVE 라, 노드를 돌며 손으로 끄는 방식으로는
  절대 정리되지 않는다. **도구 자체를 은퇴시켜야(`deleteTool`) 정리된다.** 이 결정은 이 UI 동작을 바꾸지
  않는다 — 화면 표시 쪽은 ADR 0084 소관이다.
- **은퇴 후 재등록의 결과가 노드 타입마다 다르다.** 운영자 저작 노드(SQL_AGENT·QUVI_BOT·
  CUSTOM_REPORT_*)는 링크가 영영 안 돌아오고, system-managed 노드(ALCHEMIST·GOLD_DIGGER)는 다음
  resolve 에 도로 붙는다. 같은 `deleteTool` 을 눌렀는데 결과가 갈리는 것처럼 보이지만, 후자는 애초에
  운영자가 링크를 고르는 노드가 아니다. **scope 를 비워 둔(universal) 도구는 이 재부착이 tool-calling
  노드 전체로 넓어진다** — 사고를 낸 다섯 중 셋(origin 계열)이 정확히 그 형상이었다.
- **경합 하나를 남긴다.** resolve 가 `current` 를 읽은 뒤 `deleteTool` 이 커밋하고 그 resolve 가
  `merged` 를 저장하면, 방금 뗀 이름이 되살아나 **영구히** 남는다(union 은 제거를 안 하므로 이후
  resolve 가 지워주지 않는다). **창은 좁지 않다** — `doResolve` 는 트랜잭션이 아니고(런타임 호출자도
  아니다), 노드 설정을 읽은 뒤 저장하기까지 사이에 `defaultToolNames` 의 카탈로그 조회가 노드 타입마다
  한 벌씩 든다(EAGER `@ElementCollection` 이라 tool 수만큼 fetch 가 더 붙는다). 두 번째로 처리되는
  GOLD_DIGGER 쪽이 더 넓다. 막으려면 낙관적 락이나 저장 직전 재확인이 필요해 이 결정의 범위 밖으로
  두되, "드물어서 무시한다" 가 아니라 **알면서 남기는 창**이다.
- **prompt·response_format 의 `context_name` 참조는 이번에 안 고친다.** 구조가 같은 부패
  (`PromptManagementService`·`ResponseFormatManagementService` 도 deactivate 만 하고 노드 설정을
  안 건드린다)인데 도구만 정리하므로, 코드만 보면 일관성이 없어 보인다. 실제로 사고가 난 축이
  도구고, `context_name` 은 단일 값이라 해석 실패가 프롬프트 없음으로 즉시 드러난다 — 배열 안에
  섞여 조용히 탈락하는 도구와 발견 난이도가 다르다.
- **이미 남아 있는 참조는 정리 changeset 이 아니라 수동 은퇴로 걷는다.** 대상 5건은 seed yaml 제거가
  insert-if-absent 라 `quvi_tool_main` 에 ACTIVE 로 남아 있고, 운영자가 **도구 관리에서 삭제(은퇴)** 하는
  순간 이 경로가 참조까지 그 자리에서 정리한다. 노드별 tool picker 를 도는 것은 이 경우 해법이
  아니다(위 첫 항목 참고). 대상·사유·배포별 진행은 부록에 시점을 못 박아 적었다.

## Appendix

### 어느 노드였고 어떻게 들어갔나 (2026-08-13 조사)

브리프 0066 은 이 항목을 미확인으로 남기며 v1.9.2 마이그레이션을 유력 경로로 지목했다. **틀렸다.**

남은 이름이 있던 곳은 **모든 setting 의 `ALCHEMIST`(11행)·`GOLD_DIGGER`(10행) = 21행**이고, 여기에
`SQL_AGENT` 6행이 더 붙는다(EK 도구 2종). 마이그레이션이 아닌 이유는 셋이다 — 마이그레이션의
`TOOL_CALLING_NODES` 에 이 두 노드 타입이 없고, 애초에 v1.9.2 시점에 그 노드 타입이 존재하지 않았으며,
문제의 행들은 `created_at` 이 2026-07-19~23 이다.

실제 유입 경로는 **정상 경로**였다 — `NodeConfigResolver.ensureSystemManagedToolConfig` 가
system-managed 노드를 자동 생성·보정하며 `defaultToolNames` 를 그대로 넣었다. 브리프는 *"기본 도구 시드와
picker 는 둘 다 용도(scope)로 거르므로 정상 경로로는 들어갈 수 없다"* 고 판단했지만, **문제의 도구들은
`quvi_tool_pipeline_type` 행이 0개 = universal** 이라 그 필터가 통과 조건이 된다
(`pipelineTypes.isEmpty() || !disjoint(...)`). scope 를 비워 둔 도구에게 scope 필터는 no-op 이다.

### 정리 대상과 진행 (2026-08-13 시점 관측 — 이후 갱신하지 않음)

`quvi_tool_main` 에서 ACTIVE 인데 `ToolName` name-contract 에도 `seed/tools.yaml` 에도 없는 도구:

| 도구 | 은퇴 커밋 | 사유 | 참조 |
|---|---|---|---|
| `InspectGoogleSheet` | `8daaaa2` (08-03) | Google Sheet 를 origin 소스에서 제거 | ALCHEMIST 11 · GOLD_DIGGER 10 |
| `InspectOrigin` | `e858328` (08-05) | origin 읽기 도구 단일화, `GetOrigin` 이 이름을 물려받음 (ADR 0075 §2-2·2-3) | ALCHEMIST 11 · GOLD_DIGGER 10 |
| `RegisterOrigin` | `a18c521` (08-05) | 유일한 인자 출처(후보 열거)가 사라져 호출 불가, 콘솔 액션이 대체 (ADR 0074 §2-7) | ALCHEMIST 11 · GOLD_DIGGER 10 |
| `GetExternalKnowledge` | `267c2d8` (08-05) | EK 발견·문서 읽기를 `ExecuteSql`(ek_catalog) SQL-native 로 전환, 핸들러·DTO 삭제 | SQL_AGENT 6 |
| `ListExternalKnowledge` | `267c2d8` (08-05) | 위와 같음 | SQL_AGENT 6 |

**고유 27행 · 참조 75건.** 삭제 후 tool 0개가 되는 노드는 없다.

**진행 상태 (2026-08-13):**
- **프리뷰(myb-9f29a2)** — 5건 은퇴 완료. `deleteTool` 이 75건을 정리했고(`nodeConfigsUnlinked` 합계 75),
  노드 설정 전체의 해석 실패 참조가 0이 됐다. `ALCHEMIST 7/7`, `GOLD_DIGGER 9/9`.
- **dev·prod** — **미시행.** 이 시점 기준 5건 모두 ACTIVE 이고 참조 75건이 그대로다. master 권한으로
  `POST /v3/semantic-layer/tools/{id}/delete`(`/v3` 는 배포 context-path) 또는 TUI `/context` 의
  delete 를 사람이 태워야 한다
  (§5 의 경고대로 DB 직접 DEACTIVE 는 참조를 남긴다).

**이 사고가 "깜빡함" 이 아닌 이유.** ADR 0075 는 배포 노트에 *"`InspectOrigin` 행 비활성 … 이 배포별
후속 작업이다"* 라고 이미 적어 뒀다. 즉 필요한 조치는 문서화돼 있었고 실행만 안 됐다 — ADR 에 적는
것으로는 강제되지 않는다는 뜻이라, 기동 시 경고(`RetiredToolRowDetector`)를 둔다.

### Changelog
- **2026-08-12** — 신규 작성. 브리프 0066 의 A 축(참조 부패)을 A-1 로 닫는다. B 축(무엇이 걸려
  있는지 보이게 하기)과 C(기존 잔재 소급)는 열려 있다.
- **2026-08-13** — B 축이 ADR 0084(B-1·B-2)로 닫혔다. 그에 맞춰 §5 의 picker 손 청소 설명을 고쳤다
  (그냥 저장으로는 안 빠지고 명시적으로 꺼야 빠진다). B-3(로그 집계)는 기각.
- **2026-08-13** — C 방향 확정: 수동 은퇴 + 기동 시 drift 경고(`RetiredToolRowDetector`), 정리
  changeset 은 채택하지 않음. 유입 경로와 정리 대상 5건을 부록에 확정 기록. 남은 것은 dev·prod 시행뿐이다.
