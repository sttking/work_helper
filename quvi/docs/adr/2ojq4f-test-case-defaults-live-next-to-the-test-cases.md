# 2ojq4f. Test Case 의 채점 기본값은 Test Case 옆에서 고친다 — Decision Record

> Date: 2026-10-11
> 영향 도메인: ui_ux · test_infrastructure · tui · web_quvi

> 이 ADR 은 ADR [0135](0135-operational-settings-move-to-screens.md) D2 의 "test 설정은 설정 페이지의 탭" 을 고쳐 쓴다.

## 1. 맥락 / Context

자기 값을 정하지 않은 Test Case 가 따르는 채점 설정 7항목(`agentTestGlobal*` — tolerance, 성능 임계값 셋, 결과 비교
boolean 셋)은 0135 D2 로 운영 설정 페이지의 Test tab 에 섰다. 그런데 그 값을 덮어쓰는 케이스별 값은 Agent Test 화면의
케이스 편집에서 고친다. 기본값과 그것을 덮어쓰는 값이 다른 화면에 있어, 어느 쪽이 지금 판정에 걸렸는지를 맞춰 보려면
두 화면을 오가야 했다.

## 2. 결정 / Decision

- **D1. 채점 기본값은 Agent Test 화면의 Global settings 버튼이 여는 모달에서 고친다.** 실행 방식 토글(Sequential·Final
  Answer) 옆에 선다. 값의 거처와 저장 경로는 그대로다 — 설정 영속 계층, 같은 REST.
- **D2. 운영 설정 페이지에서 Test tab 을 뺀다.** browser channel 의 쓰기 창구는 이 모달 하나다.

**버린 접근: 페이지 안에 칸을 펼쳐 두는 것.** Agent Test 는 목록 화면이라 칸 일곱이 설 자리가 목록을 민다. 자주 고치는
값도 아니다.

## 3. 근거 / Why

`ui_ux.md` I12 — 한 일을 끝내는 데 함께 쓰는 것끼리 묶는다. 채점 기본값을 고치는 일은 그 기본값을 따르는 케이스들을
보면서 하는 일이다. 0135 D2 가 이것을 설정 탭에 둔 근거("운영자는 설정 만지러 온다")는 LLM·agent 런타임처럼 어느 화면의
일에도 붙지 않는 값에는 맞지만, 이 값은 Test Case 라는 붙을 자리가 있다.

## 4. 함의 / Consequences

- **`test_infrastructure.md`** — I61·I62 가 "운영 설정 화면" 이라 부르던 전역 설정의 편집 자리가 Agent Test 화면의
  Global settings 가 된다. 그 화면도 I62 의 그리기 규칙(boolean 은 해소값, 안 바꾼 칸은 저장에 담지 않음, 기본값을 모르면 잠금)을
  그대로 따른다.
- **`tui.md`** — `/test` 가 run-modifier 만 고친다는 문단의 "운영 설정 화면의 Test tab" 이 Agent Test 화면의 Global settings 가
  된다.

## Appendix

### Changelog
- **2026-10-11** — 신규 작성.
