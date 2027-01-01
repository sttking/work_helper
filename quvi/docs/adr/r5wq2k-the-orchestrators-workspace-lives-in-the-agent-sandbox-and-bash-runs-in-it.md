# r5wq2k. 샌드박스가 있는 배포에서 Orchestrator 의 작업 공간은 샌드박스 안에 있고, agent 는 그 안에서 `Bash` 로 일한다 — Decision Record

⚠️ **Superseded by ADR [x8k3vn](x8k3vn-the-agent-sandbox-is-removed-sql-and-system-functions-do-the-analysis.md)** (2026-11-01) — the sandbox and `Bash` are removed; the workspace stays quvi's own.

> Date: 2026-10-27
> 영향 도메인: nl2sql_runtime (I18) · deployment (D5) · agent_custom_context (제품 skill 「데이터 분석·예측」·「보고서·차트 만들기」)
> 관계: [n7pq4w](n7pq4w-python-analysis-runs-as-a-tool-in-the-agent-sandbox.md) 결정 1·3 과 버린 접근 "세션별 컨테이너", §5 의 "격리 경계는 컨테이너" 를 **대체한다**. 결정 2(sidecar 하나·이미지가 라이브러리를 정한다)·4(없으면 목록에 서지 않는다)·5 의 시간 한도·6·7·8 은 그대로다. [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md) 가 남겨 둔 "agent-sandbox 의 `/render` 와 Chromium" 을 정리한다. [q4w7rn](q4w7rn-orchestrator-is-a-work-agent-with-a-session-workspace.md) 의 "샌드박스가 없으면 고정 모듈" 은 그대로다.

## 0. 요약 / TL;DR

샌드박스는 agent 의 작업 공간이 사는 곳이다 — 도구 하나가 잠깐 빌려 쓰는 실행기가 아니다. 샌드박스를 띄우는 배포에서는 작업 공간 디렉토리가
quvi 와 sidecar 가 함께 마운트한 볼륨이고, Orchestrator 는 그 안에서 `Bash` 로 명령을 돌린다. python 분석·파일 변환·만든 화면을
Chromium 으로 띄워 보기가 모두 그 한 도구의 일이다. `RunPython` 은 없어진다. 샌드박스가 없는 배포는 지금처럼 정해진 도구만 쓴다.
격리는 컨테이너 하나 안에서 계정별 uid 와 파일 권한으로 한다.

## 1. 맥락 / Context

n7pq4w 는 샌드박스를 `RunPython` 이 부르는 실행기로 세웠다 — 호출마다 quvi 가 작업 공간의 파일을 보내고, sidecar 가 새 폴더에서
python 을 돌리고, 쓴 파일을 돌려받은 뒤 폴더를 지운다. 상태는 quvi 쪽 작업 공간이 졌고, 세션별 컨테이너는 "할당·회수·만료·파일
저장소가 전부 새 주체" 라며 버렸다.

샌드박스를 만든 뜻은 그 반대였다. 라이브러리를 넣어 둔 환경에서 agent 가 자기 작업 공간을 두고 자유롭게 일하게 하는 것이다. 실행기
모양은 그 뜻을 도구마다 쪼갰다.

- 코드가 python 하나로 묶였다 — 이미지에 있는 Chromium 으로 만든 화면을 띄워 보는 일은 따로 렌더 도구를 두어야 했고, 그 도구를 쓰던
  보고서 agent 를 83buhx 가 걷자 부르는 쪽 없는 `/render` 만 남았다.
- 호출마다 파일을 고르고(`files`), 마지막 조각 이름으로 복사하고(같은 이름이면 거절), 돌아온 파일을 다시 `outputs/` 로 옮겼다 — agent 는
  자기 작업 공간을 직접 보지 못했다.
- 계정을 나눌 일이 없었던 대신 사용자 사이 격리도 없었다(n7pq4w §5).

계정마다 컨테이너를 두는 것은 메모리가 감당하지 못한다(Chromium 과 pandas 를 든 이미지가 계정 수만큼). 현실적인 것은 컨테이너 하나 안에서
파일 시스템으로 격리하는 것이다.

## 2. 결정 / Decision

제품 책임자가 내린 결정이다.

### 작업 공간의 자리

1. **샌드박스를 띄우는 배포에서 작업 공간 디렉토리는 quvi 와 sidecar 가 함께 마운트한 볼륨이다.** compose 의 이름 있는 볼륨
   `agent-workspace` 를 quvi 는 작업 공간 거처(`/app/quvibot-workspace`)에, sidecar 는 `/workspace` 에 단다. 파일은 오가지 않는다 —
   명령이 읽는 것은 그 자리의 파일이고 쓴 것은 그 자리에 남는다. quvi 의 파일 도구·첨부·내려받기 칩·Canvas 는 같은 디렉토리를 그대로 쓴다.
2. **샌드박스가 없는 배포는 그대로다.** 작업 공간은 quvi 의 디렉토리이고 Orchestrator 는 정해진 도구(`WriteFile`·`PredictOutcome`·
   `BreakdownMeasure` …)만 쓴다. 코드를 돌리는 도구는 목록에 서지 않는다.

### 도구

3. **`RunPython` 대신 `Bash` 하나다.** session 폴더에서 bash 명령을 돌린다. python 분석, 파일 변환·합치기, 만든 HTML 을 headless
   Chromium 으로 띄워 스크린샷을 찍고 `ReadFile` 로 보기가 모두 이 도구의 일이다. 운영자가 node 에 걸어 둔 `RunPython` 은 기동이 `Bash` 로
   옮긴다(`formerNames`).
4. **샌드박스 밖과 잇는 도구는 남는다.** `SaveResultToFile`(데이터 표면의 가린 표를 작업 공간으로 — 샌드박스는 데이터 표면에 닿지 못한다)·
   `OpenInCanvas`·`LoadFromCanvas`(화면)·`UpdatePlan`·`Skill`. 파일 도구(`ListFiles`·`ReadFile`·`WriteFile`·`EditFile`·`MoveFile`·`DeleteFile`)도
   남는다 — 샌드박스 없는 배포의 길이고, 샌드박스 배포에서도 정확한 문자열 편집과 docx·pptx 쓰기는 shell 보다 깨지지 않는다.
5. **상태는 파일만 남는다.** 호출마다 새 bash 이고, 끝나면 그 계정 uid 의 프로세스를 뒤에 띄운 것까지 모두 죽인다. HOME·TMPDIR 은
   작업 공간 밖에 실행마다 새로 만들고 지운다.
6. **계정이 쓰는 자리는 `outputs/` 와 `work/` 뿐이다.** session 폴더 자체와 quvi 가 둔 것(올린 파일·풀린 zip·계획)은 quvi 소유이고 계정은
   읽기만 한다 — 올린 파일은 어떤 이름으로도 고치거나 지우지 못한다는 규칙이 shell 에서도 선다. `outputs/` 의 파일은 지금처럼 답 아래
   내려받기로 가고, `work/` 는 스크립트·스크린샷 같은 작업 파일의 자리다.

### 격리

7. **경계는 컨테이너 하나 안의 계정별 uid 다.** 계정(작업 공간의 사용자 폴더)마다 uid 를 하나 정해 그 폴더의 주인으로 두고(그룹은 quvi 의
   gid, 2770), 명령은 그 uid 로 돈다. 다른 계정의 폴더는 열 수 없다. 처음 보는 계정의 uid 는 sidecar 가 정하고 사용자 폴더의 주인이 곧
   그 기록이다 — 표·파일을 따로 두지 않는다.
8. **sidecar 서버는 root 로 돈다.** 명령마다 계정 uid 로 내려가야 해서다. Docker 기본 권한(SETUID·SETGID·CHOWN) 안의 일이라 고객사의
   docker 설정(privileged·seccomp)을 바꾸지 않는다. 명령 자신은 root 가 아니다.
9. **메모리는 컨테이너 한도 하나를 함께 쓴다.** rlimit 의 주소 공간 상한은 Chromium 을 깨뜨리고, 실사용(RSS) 상한은 cgroup 위임이 들어
   배포 부담이 된다. 대신 계정당 동시 실행 하나(겹치면 `SANDBOX_BUSY`), 시간 상한(기본 120초·최대 600초), 계정 uid 의 프로세스 수·파일
   크기 상한(`prlimit`)을 건다.
10. **sidecar 의 문은 컨테이너 안에서 오는 연결을 받지 않는다.** 명령도 같은 네트워크에 있어서, 막지 않으면 그 문에 다른 계정 이름을 넣어
    그 계정의 폴더를 연다. 출발 주소가 컨테이너 자신의 주소인 연결을 거절한다.
11. **링크는 따라가지 않는다.** quvi 는 같은 볼륨을 자기 컨테이너에서 연다 — 명령이 `outputs/x -> /app/keys/...` 를 남기면 quvi 의 파일이
    내려받기로 나간다. sidecar 는 명령 앞뒤로 링크·특수 파일을 지우고(사용자 폴더 바로 아래 포함 — session 폴더를 링크로 바꿔칠 수 있다),
    quvi 는 링크를 목록에 세우지도 열지도 않으며 실제 자리가 거처 밖이면 없는 것으로 본다.
12. **quvi 는 사용자 폴더를 남에게 닫아 만든다.** 계정 uid 를 받기 전의 사용자 폴더도 다른 계정이 열지 못하게 — sidecar 도 명령 앞에 모든
    사용자 폴더의 "다른 이" 권한을 걷는다.

### 정리

13. **`/render` 와 렌더 드라이버를 걷는다.** 부르는 쪽이 없다(83buhx). Chromium 과 한글 폰트는 `Bash` 가 쓰므로 이미지에 남는다.
    Chart.js 사본은 걷는다 — 보고서 skill 은 차트를 인라인 SVG 로 그린다.

### 버린 접근

- **계정별(세션별) 컨테이너.** 격리는 가장 강하지만 Chromium·pandas 를 든 이미지가 계정 수만큼 메모리를 먹는다. 할당·회수 주체도 새로 생긴다.
- **sidecar 가 파일을 소유하고 quvi 는 HTTP 로 파일을 다루기.** 권한은 깔끔하지만 작업 공간을 쓰는 quvi 의 모든 자리(파일 도구·첨부·칩·
  Canvas·QuviBot)를 원격 저장소로 바꿔야 한다. 같은 볼륨이면 quvi 쪽은 링크 방어와 사용자 폴더 권한만 바뀐다.
- **namespace 격리(bubblewrap·nsjail).** 다른 계정의 프로세스까지 숨길 수 있지만 Docker 기본 seccomp 가 막아 고객사 docker 설정을 바꿔야 한다.
- **`RunPython` 을 남기고 `Bash` 를 더하기.** 같은 자리에서 같은 python 을 도는 길이 둘이 된다.
- **POSIX ACL 로 quvi 와 계정이 함께 쓰기.** 볼륨 파일 시스템의 ACL 지원에 기대고, quvi(Java)는 ACL 을 다룰 표준 API 가 없다.

## 3. 근거 / Why

작업 공간이 샌드박스 안에 있으면 "agent 가 무엇을 할 수 있나" 가 도구 목록이 아니라 이미지가 정한다 — 렌더도, 파일 변환도, 새 분석
라이브러리도 Dockerfile 한 줄이다. 파일이 오가지 않으니 입력 이름 접기·출력 상한·되돌려 쓰기가 사라진다. 격리는 계정을 단위로 하면
uid 와 파일 권한이라는 커널의 기본 장치로 서고, 그 장치는 Docker 기본 권한 안에 있다. 샌드박스를 못 띄우는 배포는 이 결정의 영향을
받지 않는다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md` NR-I18** — 코드 실행 단락이 `Bash` 로 바뀐다: 작업 공간 안에서 돌고, 파일은 오가지 않으며, 계정이 쓰는 자리는
  `outputs/`·`work/` 다.
- **`deployment.md` DEP-D5** — sidecar 는 작업 공간 볼륨을 quvi 와 함께 마운트하고, 경계는 계정별 uid 다. root 로 도는 서버.
- **seed** — `RunPython` → `Bash`(`formerNames`), 묶음 `Python` → `Sandbox`. 제품 skill 「데이터 분석·예측」의 §4 와 「보고서·차트 만들기」의
  띄워 보기 단계.
- **compose** — 이름 있는 볼륨 `agent-workspace` 가 quvi 에 늘 붙는다(profile 로 가를 수 없다). 그래서 **샌드박스가 없는 compose 배포에서도
  작업 공간이 컨테이너를 다시 만들 때 남는다** — 지우는 것은 보존 기간(`retention-days`)이다.
- **quvi 이미지** — 볼륨이 appuser 소유로 서게 `/app/quvibot-workspace` 를 이미지에 둔다. `APP_UID` 를 바꿔 빌드한 배포는 sidecar 의
  `AGENT_SANDBOX_WORKSPACE_UID·GID` 를 같은 값으로 준다.

## 5. 의도된 비대칭 / 예외

- ⚠️ **다른 계정의 프로세스는 보인다.** `ps`·`/proc` 로 명령줄이 보인다 — 숨기려면 `hidepid` 마운트나 PID namespace 가 들고, 둘 다 기본
  권한 밖이다. 파일은 열 수 없다.
- ⚠️ **디스크는 상한이 없다.** 파일 하나의 크기(`prlimit --fsize`)와 시간만 막는다. 볼륨을 채우는 명령은 같은 배포의 다른 계정에도 닿는다.
- ⚠️ **명령은 내부망에서 quvi 에 닿는다.** n7pq4w 의 python 과 같다 — quvi 의 API 는 인증을 요구한다. sidecar 자신의 문만 막았다(결정 10).
- **같은 사용자의 두 대화는 한 uid 다.** 격리 단위는 계정이라, 한 사람의 두 대화는 서로의 작업 공간을 연다(같은 사람의 것이다). 그래서
  동시에 하나만 돈다.
- **계정 uid 는 다시 쓰일 수 있다.** 보존 기간이 지나 사용자 폴더가 지워진 계정의 번호를 새 계정이 받을 수 있다. 그 uid 의 파일은 지워진
  폴더에만 있었고 HOME 은 실행마다 새로 만들므로 넘어가는 것이 없다.
- **`ReadFile` 로 스크린샷을 보는 것은 이미지를 받는 모델에서만 된다.** 아니면 `--dump-dom` 으로 스크립트가 돈 뒤의 DOM 을 읽는다.

## Appendix

### Changelog
- **2026-10-27** — 신규 작성.
