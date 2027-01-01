# Anomaly Watch — Business Intent

> ID prefix: AW
> Related: `audit_log.md` (조작의 기록 — 이 도메인은 조회를 본다), `conversation.md` (질의 이력의 출처), `notification.md`
>   (밖으로 알리는 문), `auth_and_roles.md` (읽는 사람), `ui_ux.md` (UX-I20 — operator tools 와 그 곁의 화면), `mcp_server_forward.md`

## 1. Purpose / Why

금융권 도입 심사는 "과도한 조회, 비정상 시간대 접근, 반복 조회, 이상 질의 패턴을 탐지·모니터링하고 대시보드나 알림으로 제공하는가"를
묻는다. 사람이 읽은 것은 대화가 든다(`conversation.md`) — 누가 언제 물었는지의 사후 조회는 이미 된다. 이 도메인은 그 이력에서 **이상한 것만
먼저 보이게** 한다: 운영자가 이력을 뒤지지 않아도 걸린 것과 걸린 이유가 Prospector 화면에 서고, 처리한 기록이 남는다.

건수·시간대·반복처럼 읽지 않아도 세는 것은 규칙 점검이 한다. quvi-data 는 LLM 을 부르지 않으므로(DEP-D22) 끝난 turn 을 모델로 읽는 탐지는
없다.

기준값은 제안이지 정답이 아니다 — "비정상"의 선은 그 배포의 운영자가 정한다.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| OPEN | 탐지됨, 아직 아무도 보지 않음. 화면 신호가 세는 것(AW-I12). |
| CONFIRMED | 운영자가 보고 확인함. |
| FALSE_POSITIVE | 운영자가 정상 조회로 판단함(오탐). 요약의 탐지 수에서 빠진다. |

### Actions

| Action | Meaning |
|---|---|
| scan | 한 Universe 의 최근 질의 이력을 규칙으로 훑어 탐지를 만든다. LLM 을 부르지 않는다. |
| detect | 규칙 하나가 (사용자·날짜)에서 기준값에 닿았다고 판정한다. |
| review | 운영자가 탐지의 상태를 바꾼다 — Prospector 화면에서, 또는 agent 가 세운 확인 카드를 눌러. |

### Other terms

- **Detection**: 가려낸 비정상 조회 한 건 — 사용자·갈래·걸린 이유·심각도·상태.
- **Detection 읽기**: 끝난 turn 을 모델로 읽어 탐지를 남기는 몫. 그 켜짐은 규칙 설정이 담고 배포 하한이 묶지만(AW-I8), quvi-data 는 이 읽기를 돌리지 않는다.
- **출처**: 탐지를 낸 쪽 — RULE(규칙 점검) · REVIEW(Detection 읽기가 남긴 것 — 이미 저장된 탐지에만 있다).
- **배포 하한**: System Admin 이 정하는, 모든 Universe 의 규칙이 내려갈 수 없는 선(AW-I8).
- **제외 대상**: 서비스 계정처럼 사람의 조회가 아니라서 규칙 점검이 건너뛰는 계정. 사유와 등록한 사람을 남긴다.
- **갈래**: EXCESSIVE(과도한 조회) · OFF_HOURS(비정상 시간대) · REPEAT(반복 조회) · PATTERN(이상 질의 패턴).
- **질의**: 사람이 던진 turn 하나, 또는 데이터 표면이 받은 읽기 `ExecuteSql` 요청 하나(AW-I4). 봇·테스트·리포트·무인 정비의 실행은 질의가 아니다.

## 3. Invariants

#### AW-I1 · 같은 탐지는 한 번만 선다
- **Applies to**: scan
- **Rule**: 같은 (사용자·날짜·갈래)는 탐지 하나다 — 반복 조회만 질문마다 하나. 같은 이력을 다시 훑어도 새 탐지가 서지 않고, 이미 선 탐지의
  상태를 되돌리지 않는다.
- **Why**: 점검은 어제 0시부터 지금까지를 매번 다시 읽는다(자정을 넘는 시간대와 도는 도중에 닿은 기준값을 놓치지 않으려고). 키가 없으면 10분마다
  같은 탐지가 쌓이고, 운영자가 오탐으로 처리한 것이 다시 열린다.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `AnomalyWatchScanTest`
<!-- /generated -->

#### AW-I2 · 기준값 아래는 걸리지 않는다
- **Applies to**: detect
- **Rule**: 갈래마다 기준값에 닿아야 걸린다. 기준값은 0 이하·1 이하로 내려가지 않는다(저장이 접는다). 비정상 시간대의 시작과 끝이 같으면 빈 구간이고
  아무것도 걸지 않는다.
- **Why**: 0 이하의 기준값은 모든 조회를 이상으로 만든다 — 규칙을 잘못 저장한 한 번이 모든 사용자에게 탐지를 쏟는다.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: `AnomalyDetectorTest` · `AnomalyFloorTest`
<!-- /generated -->

#### AW-I3 · 탐지는 수치만 든다
- **Applies to**: 탐지의 걸린 이유, 알림에 싣는 근거
- **Rule**: 걸린 이유는 건수·시간대·기준값뿐이다. 질문 본문·결과 값은 싣지 않는다. 반복 판정은 접은 질문의 지문으로만 한다.
- **Why**: 질문과 결과는 부른 사람의 권한으로 본 고객 데이터다. 탐지 표가 그 사본이 되면, 그 권한이 없는 운영자가 읽는다. 질문을 보려면 해당
  대화로 간다.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### AW-I4 · 사람의 조회만 센다
- **Applies to**: scan, 화면의 질의 수
- **Rule**: quvi-data 의 turn 은 콘솔 대화·BOT_TEST·EVAL·REPORT·ASSAYER·PROSPECTOR·SURVEY_ANSWER·TEST 의 실행과 Conversation Trigger 가 연 turn(TRIGGER·BOT_TRIGGER)을 질의로 세지 않는다. 종류가 비어 있는 옛 행은 센다.
  데이터 표면이 받은 읽기 `ExecuteSql` 요청은 부른 쪽이 quring 의 대화든 바깥 agent 든, 무엇이 그 대화를 시작했든(Conversation Trigger 포함) 그 사람의 질의 하나다 — Audit Log 에 줄이 남은 허용된 호출 가운데 `sql` 을 실어 온 것만 센다. 이어 읽기(`resultIndex`)와 거절된 호출은 세지 않는다.
  그 질의는 읽을 때 그 사람이 선 Universe 의 것이다 — 계정이 뒤에 지워지거나 다른 Universe 로 옮겨 가도 그 Universe 에서 센다.
- **Why**: 무인으로 도는 실행을 세면 시간대·횟수 규칙이 스케줄러를 사용자로 오인한다. 한편 사람의 이름으로 나가는 조회는 무엇이 시작했든 그 사람이 읽은 데이터라, 읽는 곳을 데이터 표면에 두면 대화가 어디에 서든 — quvi-data 의 turn 이 없는 quring 의 대화까지 — 같은 규칙이 센다.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnomalyWatchService#scan` · `ExecuteSqlReads#countByHour` · `ExecuteSqlReads#countByUser` · `ExecuteSqlReads#reads`
- **Tests**: `AnomalyWatchCountsDataSurfaceReadsTest` · `AnomalyWatchScanTest` · `AskDataSubRunIsNotASecondQueryTest`
<!-- /generated -->

#### AW-I7 · Detection 읽기 현황은 남은 읽기 기록으로 센다
- **Applies to**: Detection 읽기 현황
- **Rule**: 읽기 현황(읽음·실패·건너뜀·대기)은 turn 마다 남은 읽기 기록에서 센다 — 신고하지 않은 읽기도 읽은 것이다. 읽을 차례인데 기록이 없는 turn 이
  '대기' 다(읽은 자리 앞이나 읽기가 꺼진 동안의 turn 은 앞으로도 읽지 않으므로 대기가 아니다).
- **Why**: 읽은 것의 기록이 없으면 '이상 없음' 과 '읽지 못함' 을 가릴 수 없다.

<!-- generated: spec-links — do not edit -->
- **Code**: `DetectionCoverageService#coverage`
- **Tests**: none
<!-- /generated -->

#### AW-I8 · Universe 의 규칙은 배포 하한 아래로 내려가지 못한다
- **Applies to**: 규칙 저장, 규칙을 읽어 쓰는 모든 자리
- **Rule**: 하한은 Anomaly Watch 를 켠 Universe 의 규칙 내용을 묶고, 켤지 말지는 묶지 않는다(AW-I11). 하한(Detection 읽기를 끌 수 없음 · 끌 수 없는 갈래 · 기준값 상한 · 이상 질의 패턴 시간 창의 최소 길이 · 제외 대상 허용)을 어기거나 끌 수 없는 비정상 시간대 규칙의 시작 시각과 끝 시각을 같게 둔 규칙은 저장 때 거절한다. 하한을 올리기 전에
  저장된 규칙은 읽을 때 하한까지 끌어올려 쓴다. 하한을 읽지 못하면(깨진 값) 가장 엄격한 기본 하한으로 선다. 하한을 쓰는 것은 System Admin 뿐이다.
- **Why**: 켠 Universe 안에서 규칙을 하나씩 꺼 감사를 비울 수 있으면 하한이 없는 것과 같다. 깨진 값이 하한을 푸는 쪽으로 실패하면 감사가 조용히 빈다.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnomalyFloor#apply` · `AnomalyFloor#keepStored` · `AnomalyFloor#violations` · `AnomalyRulesStore#loadEffective` · `DetectionService#saveRules`
- **Tests**: `AnomalyFloorTest`
<!-- /generated -->

#### AW-I9 · 자기 조회에 걸린 탐지는 자기가 처리하지 못한다
- **Applies to**: review(화면과 agent 의 확인 카드 모두), 제외 대상 저장
- **Rule**: 탐지의 사용자가 처리하려는 사람과 같으면 상태를 바꾸지 못한다. 다른 운영자가 처리한다. 같은 까닭으로 자기 계정을 제외 대상에
  올리지도 못한다 — 다른 운영자가 올린 자기 항목은 그대로 저장된다.
- **Why**: 감시받는 사람이 자기 탐지를 오탐으로 지울 수 있으면 처리 기록이 감사 근거가 되지 못한다. 자기를 제외 대상에 올리면 탐지가
  아예 서지 않으니 같은 길을 더 조용히 비켜 간다.

<!-- generated: spec-links — do not edit -->
- **Code**: `DetectionReview#press` · `DetectionService#review`
- **Tests**: `AnomalyFloorTest` · `DetectionReviewTest` · `SelfExclusionFoldsCaseTest`
<!-- /generated -->

#### AW-I11 · Anomaly Watch 는 Universe 마다 켜고, 기본은 꺼짐이다
- **Applies to**: 규칙 점검, 화면 신호
- **Rule**: 규칙 설정의 전체 스위치가 꺼진 Universe 는 규칙 점검을 하지 않는다. 저장한 적
  없는 규칙과 이 스위치가 생기기 전에 저장된 규칙은 꺼짐으로 읽힌다. 켜고 끄는 사람은 규칙을 저장하는 사람(Universe Admin 이상)이고, 배포 하한은
  이 스위치를 묶지 않는다.
- **Why**: 감사 요건(금융권 도입 심사)은 모든 Universe 의 것이 아니다. 요건이 없는 곳까지 기본으로 켜면 처리할 사람이 없는 Detection 이 신호로
  쌓인다.

<!-- generated: spec-links — do not edit -->
- **Code**: `AnomalyRules#readsTurns` · `AnomalyWatchService#scan`
- **Tests**: `AnomalyWatchScanTest`
<!-- /generated -->

#### AW-I12 · 화면 신호는 그 사람이 처리할 수 있는 Detection 만 센다
- **Applies to**: 화면 신호, 그 건수
- **Rule**: 신호는 Detection 을 처리할 수 있는 사람(Universe Admin 이상)에게만 선다. 아직 아무도 보지 않은 Detection 가운데 자기 조회에 걸린
  것(AW-I9)은 세지 않는다. Anomaly Watch 가 꺼진 Universe 는 남은 OPEN 이 있어도 0 이다. 신호는 Issues 신호와 구별된다.
- **Why**: 처리할 수 없는 신호는 끌 수 없는 신호가 되고, 끌 수 없는 신호는 사람에게 신호를 무시하는 습관을 들인다 — Issues 신호와
  Trace 의 실패 몰림 신호까지 함께 무시된다.

<!-- generated: spec-links — do not edit -->
- **Code**: `DetectionService#openCount`
- **Tests**: `AnomalyFloorTest`
<!-- /generated -->

## 4. Contracts

- **규칙 설정은 Universe 마다 한 벌이다.** 저장한 적 없으면 Anomaly Watch 는 꺼진 채(AW-I11) 제안 기본값(하루 150건, 22~06시 1건 이상, 같은 질문 10회, 10분 안 서로 다른 테이블
  10개)으로 선다. 저장하는 사람은 Universe Admin 이상이다(배포 하한 안에서). 읽기는 Universe Admin 이상과 Auditor. 배포 하한은 배포에 한 벌이고
  System Admin 만 쓴다. 기본 하한은 Anomaly Watch 를 켠 Universe 가 Detection 읽기와 네 규칙을 끌 수 없게 하고, 기준값 상한은 없고, 제외 대상은 허용한다.
- **하루는 KST 벽시계의 날짜다.** 자정을 넘는 시간대 구간의 새벽은 그 밤이 시작된 날짜에 귀속한다.
- **알림은 Notification 문을 지난다.** 규칙이 받는 곳 이름을 골랐을 때만, 규칙을 저장한 운영자의 신원으로 문을 부른다. 문이 받는 곳의
  조건·중복 억제·하루 상한을 판정한다. 한 번의 점검이 보내는 수는 상한(`quvi.anomaly-watch.max-notifications-per-run`)까지이고 나머지는
  화면에서만 본다. 받는 곳이 없으면 화면 신호만 선다.
- **규칙 점검의 입력은 둘이다 — quvi-data 의 turn(AW-I4)과 데이터 표면의 읽기 `ExecuteSql` 줄.** 두 입력은 겹치지 않는다: quvi-data 자신의 Orchestrator 가 부른 `ExecuteSql` 은 그 turn 이 들고 있어 줄이 없다(AU-I9). 어느 Universe 의 질의인지는 줄에 적힌 Universe 가 정하고(AU-C1), 그것이 없는 옛 줄은 지금 그 Universe 에 서는 사람의 것으로 읽는다 — 이미 지운 계정의 옛 줄은 어느 Universe 의 것인지 알 수 없어 세지 않는다. 줄에서 온 질의는 대화에 매이지 않아 탐지의 대화 좌표(workflow·session)가 비고, 질문은 그 사람의 대화(quring 이면 quring 의 Audit Log 의 같은 호출)에서 찾는다. 반복 판정은 접은 SQL 의 지문으로, 테이블은 그 SQL 에서 best-effort 로 뽑는다. 줄의 SQL 은 Audit Log 의 요청 요약이 담은 만큼이라 길면 잘린다 — 잘려 읽지 못한 줄은 테이블 없이 센다.
- **규칙 점검은 한 번에 한 instance 만 돈다**(`quvi.anomaly-watch.interval-ms`, 기본 10분; `enabled` 로 끈다). LLM 을 부르지 않는다.
- **끝난 turn 을 모델로 읽는 Detection 몫은 없다** — quvi-data 는 LLM 을 부르지 않는다(DEP-D22).
- **제외 대상의 등록한 사람과 시각은 서버가 채운다.** 화면이 보낸 값을 믿지 않는다. 하한이 제외 대상을 허용하지 않으면 있던 제외도 적용되지 않는다.
- **이상 질의 패턴의 테이블은 turn 의 첫 실행 SQL 에서 best-effort 로 뽑는다.** 파싱하지 못한 turn 은 테이블 없이 센다.
- **agent 가 Detection 을 읽고, review 는 확인 카드로 간다**(UX-I20). 둘 다 Prospector 화면의 설정 영역에 붙는다(UX-C3) — 읽는 것(view:
  목록과 요약, 처리할 OPEN 수, Detection 읽기 현황)은 화면을 읽는 사람(Universe Admin 이상과 Auditor)이, review 카드(op)는 Universe Admin
  이상만 세운다. 카드를 세우는
  호출은 아무것도 바꾸지 않고, 카드를 누른 사람이 화면과 같은 길로 review 한다 — 처리한 사람으로 남는 것은 누른 사람이다. 읽는 것은 review 가
  아니라 상태가 그대로다. 처리할 OPEN 수는 화면 신호와 같은 수다(AW-I12). 자기 조회에 걸린 Detection 에는 카드가 서지 않고 눌러도 AW-I9 가
  거절한다.
- **Universe 를 지우면 규칙 설정과 탐지가 함께 지워진다.**

## 5. 의도된 비대칭 / 예외

- 처리한 탐지는 지워지지 않고 상태만 바뀐다. 되돌리면(OPEN) 본 사람의 흔적도 거둔다.
- 탐지 표는 Audit Log 가 아니다 — 상태가 바뀌는 행이다. 누가 처리했는지는 행에 남지만, 그 조작의 기록은 Audit Log 의 공통 입구가 따로 남긴다.

## 6. Out of scope

- 은행 보안관제 시스템 연계 — Webhook 받는 곳으로 잇는다(`notification.md`).
- 사용자별 기준선(개인마다 다른 평소 수준) — 지금은 Universe 한 벌의 기준값이다.
- 같은 고객을 반복해서 보는 것의 탐지 — 조회 대상 값을 SQL 에서 뽑아야 한다. 반복 조회는 같은 질문의 반복으로 정했다. 여러 turn 에 걸친 의미상 반복은
  잡지 못한다.
- 서버 시계가 KST 가 아닌 배포의 시간대 보정 — 서버 기본 시간대를 기준으로 KST 로 옮긴다.

## Appendix

### Open questions

- 기본 기준값(150건/일, 22~06시 등)은 고객사 확인 전의 제안이다(#2740).
- 실시간 알림이 필요한가, 일 단위 점검으로 충분한가 — 지금은 10분 주기 점검이다.
- Input Guardrail 의 이벤트 기록과 탐지 표를 합칠지.
