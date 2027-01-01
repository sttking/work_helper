# 0157. Masking 은 "누가 보는가" 로 정한다 — 막지 않고 실행한 뒤 가린다 — Decision Record

> Date: 2026-09-21
> 영향 도메인: display_masking · semantic_layer · custom_report · ui_glossary

## 1. 맥락 / Context

고객 보안요건(은행권 구축 건의 "로그·기록 내 민감정보 보호")으로 컬럼 값을 화면과 기록에서 가려야 했다.
이슈 #1411 이 요구를 두 단계로 적었다 — 일반 사용자에게만 가리는 단계와, 사람 누구에게나 가리고 agent 만
원본을 보는 단계. 첫 구현(PR #1438)은 그중 "남는 기록에 평문을 두지 않는다" 만 만들었고, 설정은 컬럼마다
켜짐/꺼짐 한 칸이었으며, 사람이 보는 화면은 저장분을 복호화해 원본을 그대로 보여 줬다. 그 PR 은 main 보다
122커밋 뒤처져 있어 그대로 합칠 수도 없었다.

결정해야 했던 것:

1. 설정의 모양 — 켜짐/꺼짐인가, 단계인가. agent 에게도 가리는 단계를 둘 것인가.
2. 열람자를 무엇으로 가르나 — 화면인가, 역할인가.
3. Masking 이 걸린 컬럼을 짚은 저장 SQL·보고서를 실행할 때 — 막을 것인가, 실행하고 가릴 것인가.
4. 재개·채점처럼 원본을 되읽어야 하는 저장물과 사람 화면을 어떻게 양립시키나.
5. 비정형 지식(Note·Clip)에도 걸 것인가.

## 2. 결정 / Decision

1. **설정은 컬럼마다 "누구에게 가리는가" 한 칸이다** — 가리지 않음 / Hide from users / Hide from everyone.
   저장 값은 enum 이름(`MaskLevel`, 컬럼 `mask_level`)이라 단계가 늘어도 스키마가 바뀌지 않는다. **agent 에게도
   가리는 단계는 두지 않는다.**
2. **역할로 가른다.** 운영자(master·admin)에게는 Hide from everyone 컬럼만, 일반 사용자(customer)에게는
   Hide from users 컬럼까지 가린다. 역할을 모르는 자리는 일반 사용자로 본다.
3. **막지 않는다. 실행한 뒤 가리고, 보고서는 그 사실을 고지한다.**
4. **저장은 원본(Hide from everyone 이면 at-rest 암호화), 가리는 일은 사람에게 나가는 자리에서 한다.** 그 자리가
   쓸 판정(어느 결과 컬럼을, 어떤 값을)은 SQL 을 실행한 시점에 굳혀 저장물과 함께 남긴다. 판정은 역할별로
   두 벌이다.
5. **비정형 지식에는 걸지 않는다.**

버린 접근:

- *agent 에게도 가린 값을 준다* — 가려진 값으로는 합계도 해석도 후속 질문도 성립하지 않는다. 제품이
  하는 일이 그것이다.
- *화면 단위로 가른다(chat 만 가리고 운영자 화면은 연다)* — customer 가 닿는 운영자 화면이 있어 닫히지 않는다.
- *저장물을 가린 값으로 굳힌다* — agent-test 채점은 pred 결과 행을 gold 의 원본과 비교한다. `***` 끼리
  비교하면 어떤 답도 통과한다. turn 재개도 agent 의 실행 상태를 원본으로 되읽는다.
- *읽는 시점에 다시 판정한다* — 읽는 자리에는 그 turn 이 실행한 문장도 라인리지도 본 값도 없다. 보고서의
  pre-save draft 는 SQL 조차 들고 있지 않다.
- *Masking 이 걸린 컬럼을 짚은 저장 SQL 을 거부한다(column 규칙처럼)* — 아래 §3.

## 3. 근거 / Why

**막지 않는 이유.** column 규칙이 거부하는 것은 "그 값을 알면 안 된다" 를 보장하려는 것이다. Masking 은 그
보장을 하지 않는다 — agent 는 원본을 보고, 조건으로 범위를 좁히면 값을 뽑지 않고도 읽어낼 수 있다. 같은
문장이 대화에서는 실행되고 결과가 `***` 로 나오는데 저장 SQL 에서만 막으면 같은 SQL 이 채널에 따라 갈리고,
Masking 하나를 켜는 순간 그 컬럼을 짚던 보고서·저장 질의가 전부 깨진다. 막아야 하는 컬럼이면 그것은 Masking 이
아니라 column 규칙이다.

**역할별 판정을 한 벌로 합치지 않는 이유.** Hide from users 컬럼의 값이 남는 기록을 처리하는 재료에 섞이면
운영자가 봐야 할 trace 에서 그 값이 `***` 가 된다. 그래서 같은 판정 규칙(라인리지 · 되짚지 못하면 가린다)을
컬럼 사전만 바꿔 두 번 돌린다 — 규칙 자체를 단계마다 다르게 두면 같은 결과가 열람자에 따라 다른 이유로
새거나 가려진다.

**보고서 agent 에게는 가린 표본을 주는 이유.** "agent 는 원본을 본다" 의 예외다. 보고서 agent 가 하는 일은
데이터에 묶이는 템플릿을 쓰는 것이라 값의 원본이 필요 없고, 본 값은 문서에 리터럴로 굳어 그 문서를 여는
모든 사람에게 간다. 덤으로 그 agent 의 LLM 입출력 기록에도 원본이 실리지 않는다 — 보고서 경로는 대화 경로의
turn 별 Masking 기록(`MaskedValueRegistry`)을 쓰지 않으므로, 표본을 가리지 않았다면 그 기록은 평문으로 남았다.

**비정형 지식이 예외인 이유.** Access Rule 이 걸리지 않는 것과 같다(`unstructured_element.md` I2·I6). 지식
추출은 질의 표면 밖에서 담당자 권한으로 일어나 실행 직전의 관문을 지나지 않고, Document Query 는 Semantic
Layer 요소를 참조하지 않아 어느 값이 대상인지 짚을 근거도 없다.

**토큰 스트림을 끊는 이유.** 값이 토큰 경계에서 쪼개져 온다. 조각 단위로는 가릴 수 없어 Hide from everyone
컬럼에 닿은 뒤로는 스트림을 내보내지 않는다. 그 turn 은 진행 요약과 최종 응답으로만 보인다 — 체감이 나빠지는
대가를 치르고 새지 않는 쪽을 골랐다.

## 4. 함의 / Consequences

- **`display_masking.md`** — I2a(사람에게 나가는 자리)와 I3 의 보고서 표본 예외, §5 의 비정형 예외가 이
  결정의 정착이다.
- **`semantic_layer.md`** — 요소의 Masking · Masking Format 칸. 의미 축이라 import-from-db 가 건드리지 않고
  JSON export/import 와 버전 diff·merge 를 따라 움직인다.
- **`custom_report.md`** — 보고서의 데이터는 원본으로 저장되고 나갈 때 가려진다. 데이터는 조회한 시점의
  Masking 을 따르므로 설정을 바꾼 뒤에는 갱신해야 새 설정이 걸린다(Access Rule 과 같다).
- **`ui_glossary.md`** — `Masking` · `Masking Format` · `Hide from users` · `Hide from everyone`.

코드 좌표(이 문서가 들고 있는다 — spec 은 코드 이름을 담지 않는다):

| 자리 | 코드 |
|---|---|
| 판정 규칙(라인리지·되짚지 못하면 가린다), 문장 안의 값 가리기 | `SensitiveMasker` |
| turn 별 기록 — 남는 기록용 한 벌 + 일반 사용자용 한 벌(`forUsers()`) | `MaskedValueRegistry` |
| 컬럼 사전 두 벌(`sensitiveCatalog` / `userCatalog`) | `AccessShaper` |
| 대화 응답의 표시본, turn 종료 시 값 집합 영속 | `Nl2sqlResponse.forDisplay` · `Nl2sqlWorkflowRegistry` |
| 결과 저장분의 컬럼 판정과 가린 답변, 역할별 페이지 | `Nl2sqlResultStorageService` |
| 진행 이벤트(토큰 스트림 차단, 요약 가리기) | `WebSocketProgressCallback` |
| agent-test 채점 화면 | `TestComparisonService` · `TestRunService` · `MaskDisplay` |
| 테이블 미리보기·SQL 편집기·내려받기 | `DbBrowseService` |
| Trace 의 실행 상태 | `WorkflowTraceReader.nodeStateForDisplay` |
| 보고서 — 실행 시 판정, 저장, 나갈 때 가리기, agent 표본, 고지 | `FederationQueryExecutor` · `CustomReportDataStorageService` · `ReportDatasetMasker` · `CustomReportService` |
| at-rest 암호화, 키 없는 기동 거부 | `StoredValueCipher` · `SensitiveAtRestKeyGuard` |
| 스키마 | changeset `v2.13.1` (`mask_level`, `mask_format`) |

## 5. 의도된 비대칭 / 예외

- **보고서의 저장된 데이터는 at-rest 암호화하지 않는다.** 대화 결과 저장분과 다른 취급이다 — Hide from
  everyone 컬럼도 화면에서는 가려지지만 보고서 저장분은 평문이다. 같은 취급으로 맞추려면 보고서 저장소에
  같은 암호화를 걸어야 한다(미결).
- **Masking 을 켜기 전에 남은 기록은 그대로다.** 소급하려면 그 시점의 판정 재료(실행한 문장·라인리지)가
  필요한데 남아 있지 않다. 과거 기록은 가리는 문제가 아니라 보존기간·삭제의 문제로 다룬다.
- **Semantic Layer 에 등록되지 않은 물리 컬럼은 테이블 미리보기에서 가려지지 않는다.** 그런 컬럼에는
  Masking 을 둘 자리가 없다.

## Appendix

### Changelog
- **2026-09-21** — 신규 작성. PR #1438 을 main 으로 옮기며(3ad078531) 설정을 단계로 바꾸고, 이어지는 커밋들
  (9185789b5 · 075ca6bc2 · d9e3a5c3a · 13da2fb93 · 8f5a4ba70 · 87652dce6 · 259f1c7d2)로 사람에게 나가는
  자리를 닫았다. 이슈 #1411.
