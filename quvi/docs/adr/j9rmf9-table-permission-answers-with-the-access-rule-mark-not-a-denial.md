# j9rmf9. 권한 table 로만 있는 table 권한은 거부가 아니라 Access Rule 적용으로 답한다 — Decision Record

> Date: 2026-10-12
> 영향 도메인: access_shaping

## 1. 맥락 / Context

사용자별 table 권한이 고객 DB 의 **권한 table** 로만 있는 배포가 있다 — DB 의 GRANT catalog 처럼, 계정마다
조회할 수 있는 table 이 행으로 적힌 table 이다. quvi 가 사람별 권한으로 판단하는 길은 셋인데(Execute as
subject · PROXY · Request Attribute 로 판정하는 `deny`), 이 배포에는 셋 다 없을 수 있다. 그러면 남는 길이 그 권한
table 에 `EXISTS` 로 잇는 `where` 규칙이고, 권한 밖의 table 은 거부가 아니라 0행이 된다.

ADR 0162 는 바로 이 근사를 버린 접근 (d) 로 적었다 — "0행과 권한 없음이 구분되지 않는다." 그 뒤 답변 표면의
분석 근거에 Access Rule 이 적용된 결과라는 표시와, 적용된 규칙의 이름표(Model 이름 · 종류 · 운영자가 쓴 설명)가
붙었다(#1835). quvi#1824 는 이 배포에서 quvi 가 권한 table 을 읽어 table 접근을 거부하도록 판정 경계
(`access_shaping.md` I1)를 바꿀지를 물었다.

## 2. 결정 / Decision

**권한 table 로만 있는 table 권한은 `where` 규칙의 `EXISTS` 로 답하고, 권한 밖이면 0행에 Access Rule 적용
표시를 붙여 알린다. quvi 가 권한 table 을 읽어 table 을 거부하는 길은 만들지 않는다.** I1(판정하지 않는다)은
그대로다. `deny` 는 그대로 Request Attribute 로만 판정한다.

**버린 접근**: quvi 가 권한 table 을 읽어 `deny` 의 판정 재료로 쓰는 것 — table 거부는 SQL 을 쓰기 전에 답이
나와야 하므로(I15) 권한 table 조회가 생성 앞으로 들어오고, 그 순간 quvi 가 판정표를 든다.

## 3. 근거 / Why

**ADR 0162 의 (d) 가 기댄 전제가 바뀌었다.** 그때는 0행을 받은 사람이 "데이터가 없다" 와 "권한 범위 밖이다" 를
가를 길이 없었다. 지금은 그 결과에 Access Rule 이 걸렸다는 표시와, 어느 Model 이 어떤 기준으로 걸렸는지가
분석 근거에 함께 보인다. 0행이 권한의 결과라는 것을 사람이 알 수 있으면, 근사가 남기는 것은 "조용한 오답" 이
아니라 "표시가 붙은 빈 결과" 다.

**남는 차이는 판정 경계를 넘을 만큼 크지 않다.** `deny` 와 비교하면 근사는 거부 문장 대신 0행으로 답하고,
agent 가 보는 어휘에서 그 model 을 빼지 않는다. 이 차이를 메우려면 권한 table 조회를 생성 앞의 판정으로 끌어와야
하고, 그것은 고객사 권한과 quvi 의 판정표가 두 벌이 되는 길이다(I1 이 막는 것). 권한 table 이 데이터와 같은 DB
에 있으면 근사는 그 DB 가 가진 권한을 그대로 쓰는 길이기도 하다.

## 4. 함의 / Consequences

- **`access_shaping.md`** — §5 에 "권한 table 로만 권한이 있는 배포의 table 권한은 거부가 아니라 Access Rule 적용으로
  답한다" 항을 둔다. I9 의 고지는 화면 표기 그대로 "Access Rule 이 적용된 결과" 라고 부른다.
- ADR 0162 는 고치지 않는다 — 그 시점의 기록이고, (d) 의 전제가 바뀐 것은 이 ADR 이 적는다. `deny` 의 결정은
  그대로다.
- 권한 table 이 데이터와 다른 DB Source 에 있는 경우는 ADR 990twr 이 같은 규칙으로 읽을 길을 연다.

## 5. 의도된 비대칭 / 예외

- **두 table 권한이 다르게 답한다.** Request Attribute 로 판정되는 `deny` 는 거부 문장으로 답하고 agent 어휘에서
  그 model 을 뺀다(I15·I17). 권한 table 로 근사한 table 권한은 0행과 Access Rule 적용 표시로 답하고 어휘에 남는다.
  권한이 어디에 있느냐에 따른 의도된 차이다.

## Appendix

### Changelog
- **2026-10-13** — 신규 작성. 결정은 2026-10-12.
