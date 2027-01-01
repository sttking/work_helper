# 0175. NL2SQL 결과는 첫 page 만 보관하고 나머지는 문장으로 다시 읽는다 — 행을 옮겨 적지 않는다 — Decision Record

⚠️ **Partially superseded by ADR [ivxzbl](ivxzbl-quvi-does-not-write-the-answer.md)** (2026-10-23) — §2 결정 1 의 괄호("WITH_RESPONSE 의 답변은 여전히 heap 의 full 결과로 센다 — I5 의 의도된 비대칭"): `WITH_RESPONSE` 와 답을 세는 heap 경로가 걷혀 어느 turn 이든 결과를 inline 임계까지만 heap 에 든다. 보관 창과 창 밖을 문장으로 다시 읽는 결정은 그대로 유효하다.

> Date: 2026-09-30
> 영향 도메인: nl2sql_runtime · conversation · test_infrastructure · chat_workspace · access_shaping · trace
> 관계: [0173](0173-nl2sql-response-lists-every-sql-and-has-no-representative.md) 결정 3 의 "행이 나온 SQL 은 **전부** 행을
> 남긴다" 에서 *남기는 양* 을 바꾼다(남기는 항목은 그대로 전부다). [0004](0004-vendor-neutral-db-portability.md) 의 text store
> 는 그대로 둔다. 발단: daquv-core/quvi#1561.

## 0. 요약 / TL;DR

결과 저장소는 SQL 항목마다 **첫 page(보관 창)** 까지만 행을 남긴다. column 과 전체 행 수는 전부 남긴다. 창 밖 행은
그 항목의 보관형 SQL(I16)을 **다시 실행해** 준다 — 행 경로 page·CSV 내려받기·agent-test 채점이 모두 그렇다. DB 에서
다시 돌릴 수 없는 항목(DB Source 없음)만 행을 전부 남긴다. node 상태 기록·agent-test 결과 같은 사본은 창을 넘는 행을
옮겨 적지 않는다. 한 turn 의 보관량이 결과 크기가 아니라 *창 × 항목 수* 로 묶인다. 결과를 자르지는 않는다 — 모든 행은
여전히 닿는다(I5).

## 1. 맥락 / Context

- **한 질문이 디스크를 채웠다.** SI 플랫폼 배포의 Agent Chat Test(`release/v3.0`)에서 계좌목록 질문 하나가 약 400만 행을 냈고,
  같은 질문을 되풀이할 때마다 전부 쌓여 결과 저장소(`NL2SQL_RESULT`)가 약 4,900만 행 · 17GB 가 됐다. text store 가
  든 DB 의 disk 가 차면 `could not extend file … No space left on device` 로 **그 DB 의 모든 쓰기** 가 멈춘다.
- **적재까지 lazy(I5)가 "전부 보관" 으로 굳었다.** I5 는 heap OOM 을 막으려고 큰 결과를 batch 로 text store 에 흘리게
  했다(streaming spill). 흘린 곳이 durable store 이고 수명이 무기한(§6)이라, 저장 행 수가 결과 크기에 비례해 영원히
  남는다. 조건 없는 목록 질의는 빠르게 끝나므로 실행 시간 상한(`predicted_timeout`)에도 걸리지 않는다.
- **저장된 행을 다시 읽는 곳을 전수 조사했다(main).** 결과 행은 모두 결과 저장소 service 하나를 거쳐 읽힌다.

  | 소비처 | 읽는 양 | 언제까지 필요한가 |
  |---|---|---|
  | 행 경로 page (REST `…/sqls/{index}/rows` · MCP `GetResultPage`) | 요청한 page | 사람이 결과를 보는 동안 |
  | `rows.csv` 내려받기 | 전부 | 사람이 결과를 보는 동안 |
  | 보고서의 첨부 표 dataset | 전부 | 보고서가 사는 동안 |
  | agent-test 채점 (spill 된 pred 복원) | 전부 | 채점이 끝날 때까지 |
  | 다음 turn 맥락 재생 (I12) | 앞 3행 | — |
  | trace 결과 미리보기 | 앞 10행 | — |
  | 발화 재작성 미리보기 | 앞 3행 | — |

  같은 turn 안의 답변(WITH_RESPONSE)은 저장본을 다시 읽지 않는다 — heap 결과를 쓴다. 웹 진입 계층은 행 경로와 CSV 를
  중계할 뿐이다. 오래 전부 필요한 것은 **첨부 표 dataset 하나** 이고, 그것은 DB 에서 다시 돌릴 수 없는 항목(대화 첨부만
  읽은 SQL)에만 선다. 일반 DB dataset 은 이미 bookmark 로 SQL 을 다시 실행한다(`custom_report.md` I2).
- **같은 행이 여러 자리에 옮겨 적힌다.**
  - node 상태 기록(`NODE`) — WITH_RESPONSE 에서 heap 결과의 행 전부를 node 가 끝날 때마다 싣는다. 이 기록의 쓰임은
    대기 turn 재개(수명 600s, `conversation.md`)인데, 일반 turn 의 기록은 거두지 않아 영구히 남는다.
  - agent-test 결과(`TEST_RUN_RESULT`) — gold·pred 결과를 행 전부 JSON 으로 남긴다. 화면이 그리는 것은
    `detail-max-rows`(기본 200)까지다(`test_infrastructure.md` I6b).
  - `release/v3.0` 의 SI 플랫폼 io_log — node 상태 기록을 한 번 더 옮긴다(main 에는 없다, ADR 0061).
- **정리 scheduler 가 결과 저장소를 빠뜨린다.** agent·test turn 은 7일 뒤 generation·node·workflow 와 그 text 를
  거두는데(`trace.md` §6), 같은 turn 의 결과 저장소 행은 거두지 않는다.
- **text store 에 저장하는 것 자체는 바꿀 대상이 아니다.** 어느 DBMS 에도 들어가야 해서 LOB 대신 VARCHAR 분할을 쓰는
  것(ADR 0004)이고, 한 table 에 몰리는 것은 오히려 수명·정리 대상이 한 곳이라는 뜻이다. 문제는 *얼마나*(행 수)와
  *몇 벌*(사본)이다.

## 2. 결정 / Decision

1. **보관 창.** 결과 저장소는 행이 나온 SQL 항목마다 **첫 page** 까지만 행을 남긴다. 창의 크기는 행 경로의
   `pageSize`(= inline 임계, 기본 1000)와 같다 — 첫 page 는 늘 저장본에서 나간다. column meta·전체 행 수(`rowCount`)는
   전부 남긴다. 실행은 ResultSet 을 **끝까지 읽어 행 수를 센다** — 창 밖 행은 세고 버린다. heap 도 disk 도 결과 크기와
   무관하게 묶인다. 이 규칙은 EXECUTE·WITH_RESPONSE 에 같다(WITH_RESPONSE 의 답변은 여전히 heap 의 full 결과로 센다 — I5
   의 의도된 비대칭).
2. **창 밖은 문장으로 다시 읽는다.** 행 경로 page 가 창 안에 다 들면 저장본을, 창을 조금이라도 넘으면 그 항목의
   **보관형 SQL(I16 — 전개 후 · Code Mapping 후 · shaping 전)** 을 저장된 질의 재실행과 같은 경로로 다시 실행해 그 구간을
   준다. shaping·Masking 은 **page 를 요청한 사람** 의 것으로 새로 건다(`access_shaping.md` I12 — Request Attribute 도 그
   요청의 것이다). 구간은 결과를 처음부터 흘려 `offset` 만큼 건너뛰어 얻는다 — dialect 마다 다른 page 문법을 SQL 에
   덧붙이지 않는다(ADR 0004). 다시 읽은 page 는 그렇다고 밝힌다(page 응답의 `requeriedAt`). 다시 읽은 행은 처음과 다를 수
   있다 — 그 사이 바뀐 행, `ORDER BY` 없는 문장의 순서. 받아들인다(§5).
3. **CSV 내려받기.** 행이 창 안에 다 든 항목과 다시 돌릴 수 없는 항목은 저장본을 준다. 창을 넘는 항목은 문장을 **한 번**
   다시 실행해 전부 흘려 준다 — page 를 이어 붙이지 않는다(한 시점의 행이어야 한다).
4. **다시 돌릴 수 없는 항목은 행을 전부 남긴다(예외).** DB Source 가 없는 항목 — Note catalog 조회 · structured Note ·
   첨부 조회 · federation assembly — 은 원천이 session·Query Scope 와 함께 사라져 문장이 가리킬 곳이 없다(`attachment_table.md`
   I22, `federation.md` I6). 이 항목의 크기는 자기 상한이 이미 묶는다 — 첨부 크기(`note.md` I13), Note catalog 읽기 예산,
   federation 적재 예산(`federation.md` I10, assembly 는 그 입력이 묶인다). 보고서의 첨부 표 dataset 은 이 예외 위에 선다.
5. **사본은 창을 넘는 행을 옮겨 적지 않는다.**
   - **node 상태 기록**은 결과 행을 창까지만 싣는다. 대기 turn 을 재개할 때 창을 넘는 항목은 문장을 다시 실행해
     채운다 — 다시 도는 것은 읽기뿐이다(`conversation.md` 의 끝난 turn 맥락 재생과 같은 근거).
   - **agent-test** 는 전량으로 채점한다(`sql_eval.md` I5). 창을 넘는 pred 는 ref 로 다시 읽어 비교한다 — gold 를 그 자리에서
     실행하는 것과 같은 시점이 된다. 결과 기록에 남기는 gold·pred 행은 화면 cap(`detail-max-rows`)까지와 전체 행 수다.
   - **agent·test turn 을 거두는 정리는 그 turn 의 결과 저장소도 거둔다.**
6. **보관 수명은 이 결정 밖이다.** 일반 turn 의 무기한 보관(`trace.md` §6)은 그대로 별건이다. 다만 turn 당 보관량이
   *창 × 항목 수* 로 묶이므로, 무기한 보관의 disk 는 이제 결과 크기가 아니라 turn 수에만 비례한다.
7. **옛 turn 의 창 밖 행은 읽히지 않는다.** 이 변경 전 turn 이 남긴 창 밖 행은 옮기지 않고 읽지도 않는다 — 창 밖 page 는
   옛 turn 에서도 다시 실행한다. 이미 쌓인 행을 거두는 것은 운영 절차이고 이 결정 밖이다.
8. **`release/v3.0` 은 같은 원칙을 제 구조에 맞춰 옮긴다 — 별도 작업이다.** v3.0 은 결과를 turn 당 대표 하나로 남기고,
   node 상태 기록이 모든 mode 에서 행 전부를 싣고, SI 플랫폼 io_log 가 그 기록을 다시 옮긴다. 이 ADR 은 main 의 spec 을 고친다.

### 버린 접근

- **(가) 결과에 `LIMIT` 을 걸어 자르기.** I5 가 금지하는 lossy 표면이다 — 잘린 행으로 센 합계·평균은 오답이고, 사용자는
  그것이 잘린 결과인지 모른다.
- **(나) 실행 전에 건수를 어림해 조건을 되묻기.** `EXPLAIN` 의 추정은 DBMS 마다 형식도 정확도도 다르고(ADR 0004),
  `COUNT` 를 먼저 돌리면 실행 비용이 두 배다. 되물어도 사용자가 "전부" 를 원하면 같은 저장이 생긴다 — 저장 문제의 해법이
  아니다. 질문 품질 개선으로는 별건으로 남는다.
- **(다) 보관 기간만 걸기.** 이번 사고는 한 질문이 기간 안에 disk 를 채운 모양이다. 기간은 누적을 끊을 뿐 한 turn 의 크기를
  묶지 못하고, 기간이 지나면 첨부 표 dataset 이 깨진다.
- **(라) 행의 저장 형식을 줄이기(압축·열 단위).** 상수배만 줄고 보관량은 여전히 결과 크기에 비례한다.
- **(마) 창 밖을 "보관되지 않음" 으로 끊기.** 창 밖 행에 닿을 길이 없으면 결국 첫 N 행만 주는 preview 다 — I5 가 금지한다.
- **(바) 창에서 읽기를 멈추고 행 수를 모른 채 두기.** `rowCount` 는 응답 contract 이고, 화면의 전체 건수이며, 다음 turn
  재생이 "직전이 몇 행이었다" 를 전하는 재료다(I12). 세는 비용은 전송뿐이고 heap·disk 는 들지 않는다.
- **(사) 화면에 보인 항목만 보관하기.** 어느 항목이 보이는지는 역할과 배포 설정(`sqlSteps`)이 정하고, MCP·A2A 호출자는
  모든 항목의 ref 를 받는다. 창이 항목마다 보관량을 묶으므로 고를 필요가 없다.
- **(아) 창 밖 page 에 저장본을 그대로 이어 쓰기(옛 turn 호환).** 한 규칙("창 밖은 다시 읽는다") 옆에 "저장본이 있으면
  저장본" 이 붙으면 같은 page 가 turn 의 나이에 따라 다른 시점의 행이 된다. 옛 turn 의 창 밖 행은 거둘 대상으로 둔다.

## 3. 근거 / Why

- **I5 가 지키는 것은 완전성이지 사본이 아니다.** I5 의 이유는 "잘린 data 로 틀린 합계를 보이지 않는다" 이다. 창 + 다시
  읽기는 모든 행에 닿는 길을 남기므로 완전성은 그대로다. 포기하는 것은 **창 밖 행의 시점 일관성** 하나이고, 그 행을 끝까지
  보는 사람은 드물다 — 사람은 첫 page 를 보고, 전부가 필요하면 CSV 로 받는다.
- **다시 실행하는 것은 이미 정본 방식이다.** 저장된 질의·보고서 dataset·공유 열람은 행이 아니라 문장을 들고 다시 실행한다
  (I16, `access_shaping.md` I12, `custom_report.md` I20). 권한도 그쪽이 맞다 — Access Rule 이 좁아진 뒤에도 저장본은 옛
  규칙으로 가린 행을 계속 내준다. 창 밖 page 가 재실행이 되면 그 창 밖에서는 이 어긋남도 사라진다.
- **보관량이 결과 크기와 끊긴다.** turn 당 보관량 ≤ 창(1000행) × 항목 수. 400만 행 질문은 1000행을 남긴다. 사본도 같은
  창을 따르므로 "몇 벌" 이 곱해져도 상수다.
- **소비처가 이 경계에 맞는다.** 조사한 7곳 중 창을 넘어 읽는 곳은 넷이고, 그중 셋(page·CSV·채점)은 다시 실행으로 충족되며
  나머지 하나(첨부 표 dataset)는 다시 돌릴 수 없는 항목에서만 서서 예외(결정 4)가 지킨다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — I17(보관 창과 다시 읽기) 신설. I5 의 적재 문장을 "끝까지 읽어 세되 창까지 남긴다" 로, I14 의
  "행이 나온 SQL 전부가 남는다" 에 남기는 양(I17)을, §4 행 경로·`rows.csv`·영속화 식별자를, §6 retention 을 고친다.
- **`conversation.md`** — node 상태 기록의 행은 창까지이고, 재개 시 창을 넘는 항목은 다시 실행해 채운다.
- **`test_infrastructure.md`** — I6b 의 "text store 영속 행은 full 유지" 를 걷는다: 비교는 전량, 영속은 화면 cap 까지.
- **`chat_workspace.md`** — "내보내기는 모든 항목에서 저장된 결과로 한다" 를 결정 3 으로.
- **`access_shaping.md`** — I12 의 재실행 대상에 창 밖 행 다시 읽기를 더한다.
- **`trace.md`** — §6 agent·test turn 정리에 결과 저장소를 더한다.
- **`custom_report.md`·`mcp_server_forward.md`** — 바꾸지 않는다. 첨부 표 dataset 은 결정 4 가 지키고, `GetResultPage` 는
  행 경로와 같은 조회라 결정 2 를 그대로 따른다.

## 5. 의도된 비대칭 / 예외

- **한 항목 안에서 page 마다 시점이 다를 수 있다.** 첫 page 는 turn 의 행이고 그 뒤 page 는 요청한 때의 행이다. 첫 page 는
  답과 같은 시점이어야 해서(사람이 답과 나란히 보는 행) 저장본으로 두고, 그 뒤는 완전성만 지킨다. 다시 읽은 page 는
  `requeriedAt` 으로 스스로 밝힌다.
- **다시 돌릴 수 없는 항목은 창이 없다.** 문장이 가리킬 원천이 없으니 행이 곧 유일한 사본이다(결정 4). 크기는 그 항목들의
  입력 상한이 묶는다.

## Appendix

### 조사 기준

main `394b630`(2026-09-30), `release/v3.0` `643d1ab`(2026-09-23).

### Changelog
- **2026-09-30** — 신규 작성.
