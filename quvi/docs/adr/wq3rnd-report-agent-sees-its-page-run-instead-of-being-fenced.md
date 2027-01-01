# wq3rnd. 보고서 agent 는 자기 화면을 실제로 띄워 본다 — 금지 대신 실행 결과를 준다 — Decision Record

⚠️ **Superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 보고서 agent 가 걷혀 렌더 확인과 그 도구가 없어졌다.

> Date: 2026-10-11
> 영향 도메인: custom_report (I16·I16b), deployment (D5), mcp_server_forward (I-R4)
> 관계: ADR 0029 의 결정 변경(2026-10-11, 압축 3중 방어)에 이어, 같은 진단 — 보고서 agent 는 coding agent 다 — 의 둘째 걸음.

## 1. 맥락 / Context

보고서 agent 는 VFS 위에서 HTML·CSS·JS 를 쓰는 프론트 위주의 coding agent 다. 그런데 자기 코드를 실행해 볼 길이 없었고,
그 빈자리를 금지와 재촉이 채웠다.

- `data/` 는 Edit·Delete 금지 — 고치려면 Write 로 통째 다시 써야 했다. 회귀("데이터 없음")를 막으려던 것이 더 깨지기 쉬운
  전체 재작성으로 몰았다.
- 완성 판정이 파일 구조(`index.html` + `data/*` + `ui/*`)를 요구했다.
- prompt 가 "미세한 polish 를 위해 추가 도구를 호출하지 말고 STOP" 이라 적었다 — 검증 루프를 금지하는 문장이다.
- 구문 검사는 STOP 직전에만 돌았다. 쓴 직후에 판정해도 맞는 것을 미뤄, 그 사이의 변경이 깨진 파일 위에 쌓였다.
- 브라우저 런타임 오류는 사용자가 깨진 화면을 본 뒤에야 자동 복구(새 refine 한 번)로 agent 에게 갔다.

coding agent 에 대한 레퍼런스는 한 방향을 가리킨다 — 매 단계 환경에서 ground truth 를 받게 하고(Anthropic "Building
effective agents"), 웹 UI 는 브라우저로 사람처럼 직접 띄워 확인하게 하고("Effective harnesses for long-running agents"),
편집할 때마다 짧은 검사 결과를 돌려준다(SWE-agent 의 ACI).

## 2. 결정 / Decision

1. **렌더 확인 sidecar(`report-render/`)를 둔다.** headless Chromium + 한글 폰트, CDP 를 직접 쓰는 드라이버(Node, 의존성
   없음). quvi 가 사용자 화면과 같은 조립본과 agent 에게 가는 가린 dataset 을 보내면 띄워 결과를 돌려준다. 페이지의 모든
   요청은 드라이버가 가로채 문서·Chart.js·dataset 만 답하고 나머지는 막는다 — 바깥 네트워크가 없다.
2. **결과는 사실만 담는다.** 런타임 예외·콘솔 오류(조립본의 줄을 VFS 파일의 줄로 되짚어), 끝나지 않은 페이지, 없는
   dataset·바깥 요청, 화면 요약(제목·차트별 점 수·표·가로 넘침·보이는 글자·글자로 샌 버그 값). 깨짐으로 세는 것은 앞의
   넷뿐이고, 빈 차트·샌 값의 판정은 agent 에게 둔다.
3. **두 자리에서 돈다.** Render 도구(agent 가 원할 때)와 STOP 직전 확인(executor). STOP 직전 확인은 sidecar 가 없으면
   구문 검사로 떨어진다. 되묻기 상한은 구문 게이트의 것(두 번)을 그대로 잇는다.
4. **opt-in 이다.** `QUVI_REPORT_RENDER_URL` 이 비면 꺼지고 Render 도구는 도구 목록에서 빠진다. WAR 배포는 sidecar 를 둘
   수 없으므로 이 형상이 필요하다.
5. **금지를 걷는다.** `data/` 의 Edit·Delete 금지, 완성 판정의 파일 구조 요구, prompt 의 "다듬지 말고 STOP" 을 지운다.
   `index.html` 의 Delete 금지만 남긴다 — 모든 파일이 조립되는 자리다.
6. **write·edit 는 건드린 파일의 구문 오류를 바로 돌려준다.**

**버린 접근**

- **Playwright(Java)를 quvi 안에서.** 브라우저 바이너리를 설치 시점에 내려받는 구조라 air-gap 반출에 따로 실어야 하고,
  Chromium 이 JVM 과 같은 컨테이너에서 메모리를 나눠 쓴다.
- **Playwright MCP·Chrome DevTools MCP 를 agent 에게.** q-play #1157 이 같은 작업으로 재 보고 버렸다 — 도구 schema 가
  25–30개라 호출 수·입력 토큰이 두 배 가까이 들었다. 보고서 agent 에게 필요한 것은 클릭이 아니라 "띄워 보기" 하나다.
- **Chromium CLI(`--dump-dom`)를 매번 실행.** 드라이버가 없어 단순하지만 콘솔 오류를 깔끔하게 못 받고 quvi 이미지에
  Chromium 을 넣어야 한다.
- **사용자 브라우저에서 확인.** 자동 복구가 이미 그 길이다 — 사용자가 깨진 화면을 본 뒤에야 돈다.

## 3. 근거 / Why

금지는 실수를 막는 대신 길을 막는다. `data/` 금지가 막으려던 회귀(헬퍼 시그니처·컬럼명을 깨 "데이터 없음")는 띄워 보면
보이는 것이고, 띄워 볼 수 있으면 금지가 필요 없다. 거꾸로, 금지가 남아 있는 한 실행 결과가 생겨도 agent 는 그 결과를
고치는 가장 작은 편집을 못 한다.

## 4. 함의 / Consequences

- `custom_report.md` I16b 가 현재형 규칙을 진다. `deployment.md` D5 에 선택 sidecar 가 더해진다.
- 새 image `ghcr.io/daquv-core/report-render` 가 `deploy.yml` 로 빌드된다(이미지 안의 Chromium 으로 e2e 를 돌린 뒤 게시).
  에어갭 image tar 묶음(`release.yml`)에는 아직 들어가지 않는다 — 에어갭 배포에서 쓰려면 후속.
- 기존 배포의 report node 에는 Render 도구가 자동으로 붙지 않는다(새 범위만 seed 의 `defaultIn` 으로 붙는다). STOP 직전
  확인은 도구 배선과 무관하게 돌므로 sidecar 만 두면 그것은 바로 동작한다.

## 5. 의도된 비대칭 / 예외

- **빈 차트는 깨짐이 아니다.** dataset 이 비었으면 맞는 화면이라 executor 가 막지 않는다.
- **sidecar 가 답하지 않으면 "확인하지 못했다" 다.** 문제없다로 읽지 않고, STOP 직전 확인은 구문 검사로 떨어진다.
