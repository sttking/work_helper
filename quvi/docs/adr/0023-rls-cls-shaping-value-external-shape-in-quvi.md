# 0023. RLS·CLS SQL 셰이핑 — 값은 외부, 모양은 quvi (in-engine 후처리 재도입) — Decision Record

> Date: 2026-06-18
> 영향 도메인: rls(신규), custom_api, semantic_layer, nl2sql_runtime, quvibot, test_infrastructure

## 1. 맥락 / Context

고객사에는 "누가 묻느냐에 따라 보이는 행/열이 달라야 한다"는 권한 규칙(RLS·CLS)이 있다. quvi 는
지금까지 그 집행을 전부 외부에 맡겨 왔다 — `custom_api.md` §6 은 SQL rewrite·인증·RLS·CLS·식별자
매핑을 모두 "외부 책임"으로 못박았고, quvi 는 SQL 문자열 + trace context 만 위임 transport 로 던진다.
이는 결함이 아니라 의도된 경계다: 구축형 고객은 권한 정책과 사용자 identity 를 이미 자기 시스템에
가지므로, 실행이 고객 환경에서 일어나면 identity 를 quvi 로 전파할 필요 자체가 없다.

현장에서 새 요구가 나왔다: "**quvi 가 SQL 을 고객이 권한 끼우기 좋은 모양으로 다듬어
달라**" — 권한 *값*을 끼우는 건 여전히 고객 몫이되, *끼우기 쉽게 자리를 다듬어* 내보내라는 것.
지금은 고객 gateway 가 quvi 의 SQL 에 권한을 끼우려면 SQL 을 처음부터 다시 파싱해 테이블 참조 위치·
별칭·WHERE 유무·서브쿼리 재등장을 재구성해야 하는데, 이는 전부 quvi 가 생성 시점에 이미 알았던
구조 정보다.

이 요구를 들어주려면 **in-engine 셰이핑 후처리**를 들여야 한다. 그런데 여기엔 무거운 과거가 있다:
초기 파이프라인의 smq2sql composer 가 변환 과정에서 **rule 기반 RLS 조건과 자동 join 을 에이전트
몰래 끼워 넣었다**. 기능은 작동했지만, 틀렸을 때 에이전트의 자기교정 루프도 자가 진단 admin
agent(QuviBot)도 *루프 바깥 숨은 레이어*의 실패 원인을 볼 수 없어 시스템이 자기 자신을 디버깅하지
못하게 됐다. 그래서 숨은 자동 rewrite 를 의도적으로 걷어냈고 — **오늘 quvi 에 in-engine RLS rewrite
가 없는 것은 그 사고의 직접 결과다.**

release/v3.0 에서 고객 긴급 요청으로 셰이핑 구현이 선행되었으나(PR #701 계열), 그것은 땜빵이며
dev(v3.1)가 표준을 세워야 한다.

## 2. 결정 / Decision

**in-engine 셰이핑 후처리를 재도입한다.** 단 과거 사고와 결정적으로 다른 두 제약을 건다:

1. **값 판정을 들이지 않는다** — quvi 는 identity-blind. 운영자가 등록한 권한 모양을 opaque
   fragment 로 verbatim splice 하고 placeholder 만 수집하며, 값의 의미·판정·바인딩은 외부 filler
   (위임 transport 의 고객 proxy, 직접 transport 의 literal)에 위임한다. 과거엔 *값 판정까지* 숨겼고,
   이번엔 *모양만* 다룬다.
2. **agent-visible 하다** — 셰이핑 결과를 관측할 수 있는 에이전트는 셰이핑 레이어가 존재한다는
   사실을 안다. 공개 깊이는 운영자 프롬프트 튜닝 영역이다.

세부 결정(전부 소유):

- 셰이핑은 **FROM 의 source 한 자리**에만 작용한다 — 권한값 필터는 그 source 를 술어가 적용된
  인라인 뷰로 치환해, 파라미터 객체 접근은 관계형 형태로 재작성해 표현한다. 쿼리 본문은 안 건드린다.
- 권한 테이블 연계는 WHERE 의 EXISTS semi-join 으로만 표현하고, 결과 카디널리티를 바꾸는 join 은
  합성하지 않는다.
- 각 권한 규칙은 enforcement level 을 가진다: mandatory 적용 불가 → 쿼리 거부(fail-closed),
  best-effort 적용 불가 → 건너뛰고 진행(fail-open). 모델의 관계형 형태(파라미터 함수의 물리 주소)는
  구조적으로 항상 mandatory 다.
- gold SQL 검증은 셰이핑 *적용본* 기준으로 비교한다.

**버린 접근**: (a) 에이전트 몰래 하는 결정적 rewrite(과거 사고의 형태), (b) 값 판정의 내부화(외부화
경계 붕괴), (c) 전역 fail 정책(mandatory/best-effort 공존 불가), (d) 카디널리티를 바꾸는 join 합성
(집계 오염), (e) RLS-free 검증(검증≠실행), (f) 쿼리 본문 WHERE 에 AND 결합 / 조인 ON 절 주입
(§3 "주입 자리").

## 3. 근거 / Why

**방향 전환의 부등호.** 과거에 in-engine rewrite 를 걷어낸 이유는 "에이전트가 볼 수 없는 자동
레이어가 자기교정·진단 루프를 끊는다"였다. 그 부등호를 뒤집은 것은 본 결정의 두 제약이다 —
*값 판정을 빼고*(1) *존재를 알리면*(2), "결과를 보는 자가 원인 레이어의 존재를 모른다"는 사고의
전제가 사라진다. 셰이핑이 틀려 SQL 이 실패해도 에이전트는 "권한 후처리 레이어가 있다"를 알기에
필터된 결과·주입된 객체 에러를 자기 SQL 탓으로 오인하지 않는다. 즉 과거 사고는 *값 판정 은닉*의
비용이었지 *모양 변환* 자체의 비용이 아니었고, 모양만 다루며 가시화하면 그 비용을 치르지 않는다.

**값 외부 유지(경계 정련, 번복 아님).** 값과 판정을 quvi 로 들이면 quvi 가 고객마다 다른 권한
정책·identity 를 알아야 하고, 그건 `custom_api.md` §6 의 비즈니스 로직 외부화를 무너뜨린다. 본
결정은 그 경계를 *허무는 게 아니라 정련*한다: 값·판정·rewrite 책임은 외부에 그대로 두고, "모양
협조"만 quvi 로 가져온다.

**enforcement level.** "정상 계좌만 조회" 같은 반드시 적용돼야 하는 규칙과, 적용되면 좋은 규칙이
공존한다. 전역 fail 정책으로는 둘을 동시에 만족할 수 없으므로 규칙별 속성으로 둔다. 이 모델은
"관계형 형태(함수 인자)는 항상 적용"이라는 별도 요구를 *구조적 mandatory* 라는 특수 케이스로
자연히 흡수한다.

**주입 자리 — 왜 쿼리 본문이 아니라 source 인가.** RLS 의 정의는 "그 테이블에 내가 볼 수 있는 행만
존재한다" 이지 "쿼리에 조건이 하나 더 붙는다" 가 아니다. 그 차이는 표기 취향이 아니라 결과로 나온다:
쿼리 WHERE 에 AND 결합하면 그 모델이 그 SELECT 에서 맡은 역할이 의미를 바꿔, LEFT JOIN 이 INNER JOIN
으로 붕괴하고(권한과 무관한 부모 행까지 소실) anti-join 관용구가 항상 0행을 낸다. 대안으로 제안된
조인 ON 절 주입은 fail-closed 를 fail-open 으로 뒤집는다 — FULL OUTER JOIN 은 양쪽을 보존하므로 ON
에서 탈락한 권한 밖 행이 NULL 패딩된 채 **자기 값과 함께** 출력된다. 게다가 ON 안은
LEFT/RIGHT/FULL/APPLY 마다 자리가 갈리고 FULL 에는 안전한 자리가 존재하지 않아, 새 조인 문법이
나올 때마다 다시 깨지는 분기 설계가 된다. source 를 인라인 뷰로 좁히면 그 이름이 등장하는 모든
문맥에서 권한이 동일하게 성립하므로 조인 역할 판별이 아예 필요 없다 — PostgreSQL(relation scan 의
securityQuals)·SQL Server·Snowflake·BigQuery 의 네이티브 RLS 가 모두 이 자리를 택한 이유다.

**gold-applied 검증.** 실제 실행되는 것은 셰이핑본이다. 셰이핑을 뺀 채 검증하면 검증 대상과 실행
대상이 갈라져, 검증 통과가 실행 정확성을 보증하지 못한다.

## 4. 함의 / Consequences

- **`access_shaping.md`** (신규) — 본 결정의 invariant(identity-blind, 단일 site, EXISTS-only, filler 게이트,
  규칙별 enforcement level, 관계형 형태=항상 mandatory, 셰이핑 가시성, gold-applied 검증)를 자기
  본문에 정착시키고 결정 맥락은 이 ADR 로 cross-reference 한다.
- **`custom_api.md`** — §6 외부화 경계의 *정련*. 값·판정·rewrite 외부 책임은 불변이며, "모양 협조"가
  quvi 측에 추가됨을 명시(번복 아님)한다.
- **`semantic_layer.md`** — 함수 import(table-valued function 을 모델로 인식)가 관계형 형태의 물리
  주소를 공급한다. 파라미터 뷰로만 접근되는 모델의 인자는 권한이 아니라 물리 주소다.
- **`nl2sql_runtime` / `quvibot` / `test_infrastructure`** — gold 검증이 셰이핑 적용본 기준이 되고,
  QuviBot 은 셰이핑 존재를 인지한 채 SL 을 고친다(과거 사고 재발 방지).

## 5. 의도된 비대칭 / 예외

- **transport 별 적용 게이트가 다르다** — 직접 실행은 모든 모드에서 literal 로, 위임은 hand-off 시에만
  placeholder 로 적용. 게이트는 "권한 중요도"가 아니라 "filler 가 존재하는가"를 인코딩한다.
- **관계형 형태는 권한 설정과 같은 입력 흐름에 있지만 권한이 아니다** — 항상 적용되는 물리 주소
  보정이며 strip 되지 않는다(구조적 mandatory).
- **release/v3.0 선행 구현은 본 표준과 다르다** — v3.0 은 (a) 전역 fail 정책(부분 적용 strip),
  (b) RLS-free 검증, (c) 관계형 형태를 권한 설정과 동일 저장에 둠. 이는 고객 긴급 요청 땜빵으로,
  production hand-off 경로에선 동작하나 비-적용 경로(검증/직접실행)에서 fragile 하다. dev(v3.1)가
  본 표준으로 수렴한다. (상세 invariant 는 `access_shaping.md`.)

## Appendix

### Changelog
- **2026-08-25** — 셰이핑 자리를 "두 site(WHERE 술어 / FROM 관계형 형태)" 에서 "FROM source 단일
  site" 로 정련. §3 에 "주입 자리" 근거 추가. 버린 접근에 (f) 추가.
- **2026-06-18** — 신규 작성. "행/열 권한 SQL 셰이핑" 결정의 ADR 절반. spec `access_shaping.md`
  와 동반 작성.
