# 0133. 권한 셰이핑이 상위 개념이고 RLS·CLS 는 그 종류다 — 이름 회수(rls → access_shaping) — Decision Record

> Date: 2026-09-07
> 영향 도메인: access_shaping (**도메인 개명** — 종전 rls) · sl_version · sql_eval · config_binding
> 관계: ADR [0023](0023-rls-cls-shaping-value-external-shape-in-quvi.md) 이 이 도메인을 세웠다.
>   이 ADR 은 0023 의 결정(값은 외부, 모양은 quvi) 을 어느 것도 뒤집지 않는다 — **이름의 범주만 고친다.**

## 1. 맥락 / Context

0023 은 처음부터 "RLS·CLS SQL 셰이핑" 을 한 결정으로 다뤘다. 그런데 코드는 그 상위 개념에 이름을
주지 않았다. 2026-06-18 최초 구현이 엔티티를 `SemanticRls`, 규칙 종류를 `RlsRuleType` 으로 지으면서
**첫 구성원(행 권한)의 이름이 상위 개념의 자리를 차지했고**, 그 enum 에는 그때 이미 권한이 아닌
`RELATION`(물리 주소)이 들어 있었다.

이슈 #1195(2026-08-26) 가 열 권한을 같은 저장 구조의 `type: column` 으로 넣기로 결정했고 PR #1219
가 그대로 구현했다. 구조 결정은 옳았다 — 행 권한의 정의("그 테이블에 내가 볼 수 있는 행만 존재한다")
를 열로 옮기면 같은 인라인 뷰의 다른 절이 되고, per-column 구조가 필요 없다(`access_shaping.md` I5).
그러나 그 결과 **"행 수준 보안 규칙의 종류" 라는 enum 에 "열" 이 값으로 들어갔다.** spec 파일명은
`rls.md` 인데 제목은 "행/열 권한 셰이핑" 이 됐고, 본문은 "RLS(행/열 권한)" 같은 자기모순 표기를 쓰게
됐다. 범주 오류가 눈에 띄게 된 것은 COLUMN 이지만, 틀어진 시점은 RELATION 이다.

## 2. 결정 / Decision

**도메인 이름을 `access_shaping`(권한 셰이핑) 으로 한다.** RLS 와 CLS 는 그 아래 두 종류(`where` ·
`column`)의 이름이고, `relation` 은 둘 다 아닌 물리 주소다.

- **구조는 쪼개지 않는다.** 규칙 1개 = 1행, 모델당 한 목록, 셋이 한 인라인 뷰에 겹치는 형태(I5·I7)
  는 그대로다. 이 ADR 은 이름을 고치는 것이지 I5 를 되무르는 것이 아니다.
- **코드·문서·내부 seam 은 새 이름으로 옮긴다.** 엔티티 `SemanticAccessRule`, 종류 `AccessRuleType`,
  적용 의무 `AccessRuleEnforcement`, 셰이핑 `AccessShaper`·`AccessShaping`·`AccessShapingService`·
  `AccessNotices`·`AccessDistortion`·`AccessApplicability`, DTO `SlAccessRuleDto`, 서비스
  `SemanticAccessRuleService`, web_quvi↔quvi 경로 `/models/{id}/access-rules`·`/access-rules-in-use`,
  manifest·export 키 `access_rules`, 도구 응답 등급 `access_rejected`·`access_column_denied`,
  프롬프트 변수 `{access_rules}`, 설정 키 `quvi.test.access-shape-timeout-ms`, 화면의 편집기·CSS.
- **바깥에 나갔거나 저장된 표현은 옛 이름을 유지하고 경계에서 번역한다.** 목록과 근거는
  `access_shaping.md` §5 "wire 에 남는 옛 이름" 이 소유한다.

## 3. 근거 / Why

**이름이 범주를 덮어야 다음 사람이 구조를 오독하지 않는다.** `RlsRuleType.COLUMN` 을 읽는 사람은
둘 중 하나로 읽는다 — "CLS 가 RLS 의 일종이다"(틀렸다) 또는 "누가 대충 끼웠다"(구조 결정을 의심하게
된다). 어느 쪽도 I5 가 근거를 들어 세운 "같은 자리의 다른 절" 을 전달하지 못한다.

**구조를 쪼개는 쪽은 아니다.** CLS 를 별도 엔티티·별도 셰이퍼로 떼면 이름은 맞아지지만 I5 의 근거
— 새 순회 로직 없이 이름 해소만으로 모든 절이 막힌다 — 를 잃고, 두 셰이퍼가 같은 자리를 두 번
편집하게 된다(I11 "한 번" 위반). 이름을 상위로 올리는 쪽이 구조를 지키면서 범주를 맞추는 유일한 길이다.

**wire 는 고치지 않는다.** 바깥 소비자(고객 게이트웨이·저장된 export·열려 있는 PR 의 선택 지문·
text_store 의 run 결과)는 그 이름을 범주로 읽지 않는다. 그쪽을 바꿔서 얻는 것은 없고 잃는 것은
조용한 실패다. DiffCategory 가 `strategy_rule` 을 wire 값으로 남긴 선례와 같은 판단이다.

**DB 테이블명도 남긴다.** 배포된 changeset 은 checksum 이 걸려 고칠 수 없고, rename changeset 은
모든 배포에 마이그레이션 위험을 얹으면서 얻는 것이 엔티티 클래스명과 테이블명의 일치뿐이다. 둘은
달라도 된다.

## 4. 함의 / Consequences

- **`access_shaping.md`** (종전 `rls.md`) — 파일과 도메인 이름을 옮긴다. §1 에 이름의 근거, §2 에
  상위 개념(access rule) 과 종류(RLS·CLS·relation) 의 관계, §5 에 wire 잔존 목록을 넣는다.
  **invariant 는 하나도 바뀌지 않는다.** I14 의 응답 등급 이름만 새 이름으로 적는다.
- **`sl_version.md` · `sql_eval.md` · `config_binding.md`** — 도메인·라벨·설정 키 참조만 갱신.
- **옛 ADR 본문은 고치지 않는다.** 파일 개명으로 죽는 링크만 새 경로로 고쳤다(0131·0132 선례).
  ADR 색인의 옛 행이 적은 도메인명 `rls` 도 그 시점의 기록이라 그대로다.

## 5. 의도된 비대칭 / 예외

- **`quvi_semantic_rls` 테이블·`rls_id`·`seq_quvi_semantic_rls` 와 v2.1.2 changeset 주석은 그대로다.**
  엔티티 `SemanticAccessRule` 이 `@Table(name = "quvi_semantic_rls")` 로 옛 이름을 가리킨다.
- **nl2sql 응답 필드 `rls`·`rlsNotices` 는 Java 필드명만 바뀌고 JSON 이름은 남는다.** 배포된 wire 다.
- **`DiffCategory.ACCESS_RULE("rls")` · `SqlRewrite.Kind.ACCESS_RULE`(옛 `RLS`·`INJECT` 를 읽어 준다)**
  — 저장된 지문·run 결과를 위한 호환.
- **ADR 파일명 `0023-rls-cls-*` 는 그대로다.** 순번과 파일명은 인용 핸들이다.

## Appendix

### Changelog
- **2026-09-07** — 신규 작성. `rls` 도메인을 `access_shaping` 으로 개명하고 RLS·CLS 를 그 종류로 정의.
