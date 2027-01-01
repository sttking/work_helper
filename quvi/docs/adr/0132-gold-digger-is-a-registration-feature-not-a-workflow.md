# 0132. Gold Digger 는 workflow 가 아니라 gold SQL 등록 기능이다 — 이름 회수 — Decision Record

> Date: 2026-09-03
> 영향 도메인: gold_digger (**도메인 개명** — 종전 gold_digging)
> 관계: ADR [0122](0122-gold-digger-retired-gold-comes-from-sql-agent-feedback.md) 가 Gold Digger 를
>   *workflow 로서* 폐기했고, ADR [0131](0131-duplicate-is-a-fingerprint-not-a-judgement.md) 이 그 이름을
>   `gold_digging` 형태로 이 도메인에 가져왔다. 이 ADR 은 **그 이름의 형태를 고치고 그것이 무엇을
>   가리키는지 다시 정의한다.** 0122·0131 의 결정 내용은 어느 것도 뒤집지 않는다.

## 1. 맥락 / Context

0122 는 Gold Digger 를 폐기했다. 폐기 대상은 **workflow 로서의 Gold Digger** 였다 — 운영자가 질문을
지어내고 raw DDL 위에서 별도 agent 가 후보를 파는 pipeline·세션·TUI mode 한 벌.

0131 은 `sql_novelty` 도메인을 gold 생산의 단일 소유자로 승격시키며 그 이름을 되살렸는데, **형태를
`gold_digging` 으로 바꿔서** 가져왔다. 행위자(digger)가 죽었으니 활동(digging)을 이름으로 쓴다는
판단이었다.

그 결과 `Gold Digging` 과 `Gold Digger` 가 코드와 문서에 나란히 남았다. 둘은 서로 다른 것을 가리키지만
읽는 사람에게는 한 물건의 두 표기로 보이고, 어느 쪽이 살아 있는지 이름만으로는 갈리지 않는다.

더 중요한 것은 0131 의 전제가 틀렸다는 점이다. **이 기능에 행위자가 없다고 본 것인데, 있다.** 캐는
주체가 사람에서 시스템으로 바뀌었을 뿐이다 — 실행 기록을 분류하고 평가해 gold 를 골라내는 것은
이 기능 자신이다.

## 2. 결정 / Decision

**도메인 이름을 `gold_digger` 로 한다.** 그리고 그 이름이 지금 가리키는 것을 못박는다:

> **Gold Digger 는 workflow 가 아니다. 실행된 SQL 의 분류·평가 기록을 통해 gold SQL 을 등록하는
> 기능이다.**

- **분류** — 실행 문장을 같은 Universe 의 gold 와 구조 지문으로 대조해 중복/후보로 가른다.
- **평가** — 후보에 부호 있는 피드백 신호가 원장으로 쌓이고, 그 신호가 검수 순서를 정한다.
- **등록** — 운영자 검수를 거쳐 gold SQL test 로 승격하거나 기각한다.

셋 다 사용자 답변이 나간 **뒤**의 기록 위에 선다. pipeline 노드도, agent 도, 세션도 아니다.

0122 의 폐기는 그대로 선다 — 실사용과 무관한 자리에서 정답을 지어내는 별도 발굴 도구는 두지 않는다.
이 ADR 은 그 도구를 되살리지 않고 **이름만 회수**한다.

**`GOLD_DIGGER` 문자열을 workflow·pipeline 종류 값으로 다시 정의하지는 않는다.** 그 값은 폐기된
workflow 의 것이고 과거 trace 행이 그것을 들고 있다. 이 결정은 그 값을 되살리는 것이 아니라, 그 *이름*이
이제 workflow 가 아닌 다른 것을 가리킨다는 선언이다.

## 3. 근거 / Why

**행위자 이름이 맞다.** `digging` 은 사람이 한 건씩 캐던 옛 도구의 *활동*이고, 그 활동은 0122 가
없앴다. 지금 남은 것은 캐는 *주체* 하나다. 이름이 그것을 가리켜야 다음 사람이 이 도메인을 "발굴
절차" 가 아니라 "gold 를 만들어 내는 기능" 으로 읽는다.

**이름이 둘이면 은퇴한 쪽이 살아 있어 보인다.** `Gold Digging`/`Gold Digger` 를 나란히 두면 독자가
매번 어느 쪽이 현재형인지 판별해야 한다. 그 비용은 파일을 열 때마다 든다.

**개명 비용이 낮은 시점이다.** 스키마에 `digging` 이 없다 — 테이블은 `quvi_gold_candidate` 이고
제약·색인 이름도 그 위에 선다. 순수 코드·문서 개명이라 changeset 이 붙지 않는다. 0131 의 저장 층
이행이 막 끝나 이름이 한 벌로 모여 있는 지금이 가장 싸다.

## 4. 함의 / Consequences

- **`gold_digger.md`** (종전 `gold_digging.md`) — 파일과 도메인 이름을 옮긴다. §1 목적에 **정체
  선언**(workflow 가 아니라 등록 기능, 분류·평가·등록 셋)을 넣는다. **invariant 는 하나도 바뀌지
  않는다** — 이 결정은 이름과 정체 서술만 건드린다.
- **`universe.md` · `voc.md` · `unstructured_eval.md` · `yaja_and_predict_timeout.md`** — 도메인
  이름 참조와 링크만 갱신.
- **코드** — `service/golddigger`, `dto/golddigger`, `GoldDigger*` 클래스, 라우트
  `/admin/gold-digger` · `/api/gold-digger`, 템플릿·JS·CSS `gold-digger`.
- **옛 ADR 본문은 고치지 않는다.** 결정 시점의 이름은 사실의 기록이다. 파일 개명으로 **죽는 링크만**
  새 경로로 고쳤다(0131 이 세운 선례와 같다).

## 5. 의도된 비대칭 / 예외

- **`PromotionBasis.RETIRED_GOLD_DIGGER` 와 `RetiredEnumStringsAreMigratedTest` 의 `"GOLD_DIGGER"`
  는 그대로 둔다.** 같은 단어가 한쪽에서는 현재 기능의 이름이고 다른 쪽에서는 은퇴 표식이다. 은퇴
  쪽은 **항상 `RETIRED_` 접두가 붙거나 문자열 리터럴로만** 나타나므로 식별자에서 섞이지 않는다.
- **v2.11.4 changeset 주석의 `gold_digging` 은 손대지 않는다.** 배포된 changeset 이고 checksum 이
  걸린다. 주석은 그 changeset 이 쓰인 시점의 이름을 말하는 것이라 틀리지도 않았다.
- **ADR 파일명 `0073-gold-digging-*` · `0076-gold-digger-*` 도 그대로다.** 순번과 파일명은 인용
  핸들이라 개명하면 바깥 인용이 깨진다.

## Appendix

### Changelog
- **2026-09-03** — 신규 작성. 0131 이 `gold_digging` 으로 가져온 이름을 `gold_digger` 로 고치고,
  그 이름이 workflow 가 아니라 분류·평가·등록 기능을 가리킨다고 정의.
