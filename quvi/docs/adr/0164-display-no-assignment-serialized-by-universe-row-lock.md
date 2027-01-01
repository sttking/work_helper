# 0164. display_no 순번 부여는 Universe 행 비관락으로 직렬화 — catch-retry 가 닿지 않는 Class 1 을 닫는 법 — Decision Record

> Date: 2026-09-03
> 영향 도메인: test_infrastructure — 신규 Liquibase changeset 없음
> 관계: ADR [`0033`](0033-multi-instance-db-consistency-coordination.md) Class 1 의 변형 사이트 1건 종결, ADR [`0080`](0080-multi-instance-class1-reclassification-and-version-retraction.md) D4 가 "열린 채로" 남긴 부류에 대한 대안 처방

## 1. 맥락 / Context

test 의 display_no 는 `max(display_no where universe_id=?)+1` 로 부여한다. 읽기와 저장 사이가
열려 있어 같은 Universe 에 동시 등록이 겹치면 두 트랜잭션이 같은 번호를 계산한다. 계약
(`test_infrastructure.md` §8.4)은 "unique 제약이 backstop (충돌 시 재시도)" 라고 적었고 코드 주석도
같은 말을 했으나, **재시도 장치는 어디에도 없었다** — repo 에 `spring-retry` 자체가 없다. 계약이
없는 동작을 있다고 적고 있었다.

동시 진입 경로는 셋이다: 관리 화면 등록·스프레드시트 반입(`TestExecutionController`), 신규성 검수
승인(`SqlNoveltyReviewService`), 그리고 **삭제 시 자동 dense 재배치(`renumberDense`, I19)**. 앞의
둘이 겹치면 unique 위반으로 요청 전체가 실패하고 — 반입 10건이 통째로 무산된다 — 셋째가 겹치면
예외 없이 번호에 빈 칸이 남는다(조용한 I19 위반).

## 2. 결정 / Decision

**D1. 부여와 재배치를 그 Universe 행의 비관적 쓰기 락으로 직렬화한다.**
`UniverseRepository.lockForDisplayNoAssignment`(`@Lock(PESSIMISTIC_WRITE)`)를 display_no 를 쓰는
*모든* 경로(신규 부여·renumberDense)의 첫 걸음으로 둔다. `(universe_id, display_no)` unique 제약은
**도달하지 않는 backstop** 이 되고, 재시도 장치는 두지 않는다.

**D2. catch-retry 는 채택하지 않는다 — 이 사이트에서 성립하지 않는다.**
ADR 0080 D4 의 세 전제(create 가 자기 물리 tx / `REQUIRES_NEW` 분리 / 재시도 지점이 tx 경계) 중
어느 것도 만족하지 못한다. `addSqlTestCases` 는 호출자 트랜잭션 안에서 케이스당 text_store 9키를
함께 쓰고, 검수 승인 경로는 "승인 표시 + gold 승격 등록" 을 한 단위로 묶는다. 등록만 떼면 *등록은
됐는데 승인은 롤백* 이 생긴다.

**D3. 새 Class 를 신설하지 않는다.** 이 사이트는 Class 1(TOCTOU)이며, 달라지는 것은 부류가 아니라
*처방*이다. ADR 0033 §2 Class 1 항목에 이 예외를 가리키는 포인터만 남긴다.

**D4. 락 순서는 universeId 오름차순으로 고정한다.**
`deleteSqlTestCases` 는 여러 Universe 를 순회하므로 순서가 비결정적이면 데드락이다.
`yaja_and_predict_timeout.md` Q-008 의 *단일·선취·동순서* 규율을 그대로 따른다.

## 3. 근거 / Why

**부등호를 뒤집은 것은 세 번째 racer 다.** 재시도·흡수 계열의 처방은 전부 *예외가 나야* 발동한다.
그런데 삭제→재배치 vs 등록 경합은 예외를 내지 않고 빈 칸을 남긴다 — 흡수 계열이 구조적으로 닿지
못하는 실패 모드다. 경합을 흡수하는 대신 없애면 셋이 한 번에 닫힌다.

**비용이 낮은 쪽이기도 하다.** 트랜잭션 구조를 건드리지 않고(호출자 tx 안에서 동작), 새 의존성이
없으며(JPA 표준), ADR 0033 A1 의 제약(air-gap·벤더중립)을 만족한다 —
Oracle/PostgreSQL/MySQL/H2 모두 `SELECT … FOR UPDATE` 로 매핑된다.

**계약을 동작에 맞추는 안(재시도 문구 삭제 + "충돌 시 실패" 명시)은 기각한다.** spec 한 줄로 끝나
가장 싸지만, 조용한 I19 위반이 남고 그것까지 정직하게 적으려면 "번호가 일시적으로 dense 하지 않을
수 있다" 를 계약에 들여야 한다 — I19 를 약화시키는 대가가 락 한 줄보다 비싸다.

## 4. 함의 / Consequences

- **`test_infrastructure.md`** — §8.4 신규 부여 계약이 "unique 제약 backstop + 재시도" 에서 "Universe
  행 락으로 직렬화, 제약은 도달하지 않는 backstop, 재시도 없음" 으로 개정. I17~I19 는 불변이며,
  I19 는 이제 동시 삭제·등록 구간에서도 예외 없이 성립한다.
- **`yaja_and_predict_timeout.md`** — Q-008 의 락 순서 규율이 yaja 밖 두 번째 적용처를 얻었다.
  yaja sentinel 과 이 Universe 락을 한 트랜잭션이 함께 잡는 경로는 없다.

## 5. 의도된 비대칭 / 예외

- **비관락이 lease/sentinel 밖에서 쓰인 첫 사례다.** 기존 두 사이트(yaja·EK)는 "이 작업은 한
  인스턴스만" 이라는 조정용이고, 이것은 순번 부여용이다. 같은 기법이 다른 목적에 쓰인 것이지
  조정 락이 늘어난 것이 아니다.
- **락은 Universe 단위라 읽기와 타 Universe 등록을 막지 않는다.** 대신 같은 Universe 로 들어오는
  반입은 직렬화된다 — 운영자 콘솔 트래픽이므로 받아들인다.

## Appendix

### Changelog
- **2026-09-03** — 신규 작성. 이슈 #1277(display_no 동시 부여 충돌에 재시도가 없다) 종결.
