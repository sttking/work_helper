# p3aeqk. Masking 을 "누구에게"·"어디까지" 두 칸으로 묻고 Hide on screens 를 더한다 — Decision Record

> Date: 2026-10-23
> 영향 도메인: display_masking(Vocabulary·I2a), semantic_layer(§3.2 Masking), ui_glossary
> 관계: `0157-masking-is-decided-by-who-looks.md` 는 "누구에게" 한 칸으로 단계를 정했다 — 여기서 "어디까지" 를 따로 묻고
>   그 사이의 빈 조합 하나를 단계로 더한다. 역할로 가른다는 결정과 agent 가 원본을 본다는 결정은 그대로다.

## 1. 맥락 / Context

은행권 구축 건에서 컬럼 마스킹을 정하는 자리에 "화면(SQL 실행 결과)에서만 가릴지, 로그까지 가릴지" 가 질문으로 나왔다
(2026-10-23). 고객 쪽 의견은 "로그는 안 가려도 될 것 같다" 였다(확정 아님). 단계는 둘뿐이었다 — `Hide from users`(일반
사용자 화면만) 와 `Hide from everyone`(운영자 화면 + 남는 기록). 운영자 화면에서도 가리되 기록은 원본으로 두는 길이 없었고,
운영자 화면을 가리려면 기록까지 가려야 해서 at-rest key 가 필요했다. release/v3.0 라인은 그 단계의 저장을 막아 두었다.

코드에서는 운영자 화면의 판정과 남는 기록의 판정이 한 사전(`catalog`)·한 기록(`MaskedValueRegistry` 본체)이었다. 운영자 화면
판정은 "결과가 at-rest 암호화됐을 때" 만 섰다.

## 2. 결정 / Decision

1. **편집 화면은 두 칸으로 묻는다** — 누구에게(customer 계정에게만 / 모든 계정에게 — master·admin 포함), 어디까지(화면에서만 / 기록·로그까지).
   저장은 지금처럼 `mask_level` 한 칸이다.
2. **`Hide on screens` 를 더한다** — 사람 누구에게나 화면에서만 가린다. 남는 기록(저장된 결과·trace·LLM 입출력·로그)은 원본이고
   at-rest key 가 필요 없다.
3. **"일반 사용자에게만 · 기록까지" 는 두지 않는다.** 기록을 가리면 운영자도 Trace 에서 못 보게 되어 "일반 사용자에게만" 이
   성립하지 않는다. 화면은 그 조합을 고를 수 없게 한다.
4. **Trace 는 화면이 아니라 기록 쪽이다.** `Hide on screens` column 은 운영자 Trace(실행 상태·LLM 입출력·저장된 오류 문구)에서
   원본으로 보인다 — 운영자가 진단하는 자리다.
5. **운영자 화면 판정을 기록 판정에서 떼어 세 번째 판정으로 둔다** — 일반 사용자용 판정과 같은 장치(`operatorCatalog`,
   `MaskedValueRegistry.forOperators`, 저장분의 `maskPlanOperators`·`finalAnswerDisplayOperators`·`sealedOperators`, 체크포인트의
   `operatorMaskedValues`·`operatorMaskJudgements`). 기록 판정(at-rest 암호화·trace 치환)은 `Hide from everyone` 만 본다.

버린 접근:

- *네 단계를 한 칸에 늘어놓는다* — 이름만으로는 어느 것이 기록까지 가리는지 읽히지 않는다.
- *운영자 화면을 일반 사용자 판정으로 가린다* — 일반 사용자 판정에는 `Hide from users` column 이 섞여 운영자가 봐야 할 값이 가려진다.
- *Trace 도 화면으로 보고 읽을 때 가린다* — 기록이 원본이라 Trace 읽기 경로마다 가리는 처리를 더해야 하고, 운영자의 진단 자리를
  막는다.

## 3. 근거 / Why

"어디까지" 는 at-rest key 와 운영자 진단에 걸린 축이고 "누구에게" 는 역할에 걸린 축이라, 한 칸에 섞으면 운영자가 선택의 결과를
예측하지 못한다. 새 단계는 key 가 없는 배포·release/v3.0 라인에서도 운영자 화면까지 가릴 수 있게 한다.

세 번째 판정을 일반 사용자용과 같은 모양으로 둔 것은 이미 검증된 장치(fail-closed 봉인 표시, 재개 체크포인트)를 그대로 쓰기
위해서다. 운영자 화면 판정은 기록 판정을 포함하므로(`Hide from everyone` ⊂ 운영자 화면 사전), 운영자 화면용으로 봉인된 turn 은
판정을 못 읽어도 기록 판정으로 내려가지 않고 전부 가린다.

## 4. 함의 / Consequences

- **`display_masking.md`** — Vocabulary 에 `Hide on screens` 와 "화면" 의 범위(Trace 제외), I2a 의 운영자 가림 대상.
- **`semantic_layer.md`** — §3.2 Masking 칸.
- **`ui_glossary.md`** — Masking·세 선택지.

## 5. 의도된 비대칭 / 예외

- **이 결정 전에 저장된 보고서 스냅샷·agent-test 결과·Ask Data 응답** 에는 운영자 화면용 판정이 없다 — 그 자리에서 `Hide on screens`
  column 은 운영자에게 원본으로 보인다. 보고서는 갱신, 테스트는 재실행하면 새 판정이 선다(보고서 data 가 조회 시점의 Masking 을
  따르는 것과 같다).
- **옛 바이너리로 되돌리기 전에 새 값을 정리해야 한다.** 옛 코드는 `mask_level` 을 enum 이름으로 읽어, `HIDE_ON_SCREENS` 가 든
  element 를 읽는 조회가 예외로 실패한다 — "모르면 더 가린다" 는 import·SL JSON 을 읽는 길에만 있다. 옛 기동 가드는
  `HIDE_FROM_EVERYONE` 행만 세므로 이 값을 잡지 못하고, 앱은 뜬 뒤 그 element 를 읽을 때 실패한다. 행이 version 마다 있어
  화면에서 바꾸면 옛 version·다른 branch 의 행이 남으므로, DB 에서 모든 행의 `mask_level = 'HIDE_ON_SCREENS'` 를
  `HIDE_FROM_EVERYONE`(at-rest key 필요) 으로 바꾼다. key 가 없으면 `HIDE_FROM_USERS` 뿐이고, 그 column 은 운영자 화면에 다시
  원본으로 보인다. Masking Format 도 같이 정리한다(ADR `lzle9m` §5).

## Appendix

### Changelog
- **2026-10-23** — 신규 작성.
- **2026-10-26** — §5 되돌리기 항목을 고침 — 옛 코드는 모르는 값을 더 가리지 않고 조회가 실패하며 기동 가드도 잡지 않는다, 되돌리기 전 DB 정리 절차로 (#2348 리뷰).
