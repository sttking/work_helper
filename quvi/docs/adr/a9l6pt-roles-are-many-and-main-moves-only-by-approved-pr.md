# a9l6pt. 역할은 여럿이고, main 은 승인된 PR 로만 바뀐다 — Decision Record

> Date: 2026-10-12
> 영향 도메인: auth_and_roles · sl_version · universe · audit_log · ui_glossary
> 관계: ADR 0118(권한은 등급×범위 2축)의 등급 축을 역할 집합으로 바꾼다. ADR 0165 §3 이 "등급을 안 옮긴다" 로 막은
> IdP → 권한 경로를 Universe 안의 역할에 한해 연다. ADR 0052 가 유보한 "PR 제안자와 승인자의 분리" 를 정한다.

## 1. 맥락 / Context

은행 평가 항목 넷(이력관리·권한분리·현업 오너십·승인 워크플로)이 같은 질문 하나에 걸렸다 — "Semantic Layer 를
누가 고치고, 누가 승인하고, 그 기록이 남는가". 답할 자리가 없었다.

- 권한은 master > admin > customer 세 등급뿐이었다. 품질조직·오너가 설 자리가 없고, Semantic Layer 의
  편집·PR·merge 를 역할별로 나눠 줄 수 없었다.
- 같은 Universe 의 admin 이면 누구나 — **PR 을 연 사람 본인도** — 바로 merge 했다. 제안자와 승인자가 갈리지 않았다.
- PR 을 거치지 않는 merge 표면(`/merge`·`/partial-merge`)이 화면에서 쓰이고 있었다(테이블 들여오기, branch diff 창).
- 사람 관리(계정·등급 부여)와 Universe·배포 운영이 master 한 사람에게 모여 있었다 — 역할을 주는 사람과 그 역할로
  일하는 사람이 같았다.
- IdP 연동은 신원과 속성(행 필터·Universe 배정)까지 왔지만, 은행 권한 시스템에서 권한을 빼도 quvi 쪽 권한은 그대로
  남았다. 회수가 운영자의 손에 달려 있었다.

경쟁 제품은 같은 문제를 "할 수 있는 것 묶음 × 대상" 으로 푼다(Looker 의 role = permission set × model set,
Snowflake·Databricks 의 객체 권한). 승인은 Palantir 의 보호 리소스 + 승인 정책(승인자 그룹·필요 승인 수·기여자
승인 허용 여부), GitHub 의 branch protection + CODEOWNERS 가 같은 모양이다. 관리 권한은 Snowflake 처럼 사용자·권한
관리와 객체 운영을 나눈다.

## 2. 결정 / Decision

**등급 셋을 역할 여섯으로 바꾼다. 한 사람이 여럿을 갖고, 역할 사이에 위아래가 없다.**

| 역할 | 하는 일 | 어디에 |
|---|---|---|
| System Admin | Universe 조립·해체, DB Source, API Key, 배포 설정 | 배포 전체 |
| Access Admin | 사람을 만들고 지우고, 역할을 주고 거둔다 | 배포 전체 |
| Universe Admin | 자기 Universe 의 운영 — 파이프라인·테스트·지식·배정·Signup Code | Universe |
| Semantic Layer Editor | branch 에서 고치고 PR 을 연다 | Universe |
| Semantic Layer Approver | 남이 연 PR 을 승인하고 merge·revert 한다 | Universe |
| Auditor | Semantic Layer 이력·diff·승인 기록, Audit Log 를 읽는다 | Universe |

- **옛 세 등급은 역할에서 유도한다.** master = System Admin, admin = Universe Admin(System Admin 포함),
  customer = 나머지. 등급 문자열로 판정하던 자리는 그 옛 뜻을 그대로 받는다. 사람 관리·Semantic Layer 편집·승인·
  감사 열람만 역할로 판정한다.
- **업그레이드는 묶음으로 옮긴다.** master → System Admin + Access Admin, admin → Universe Admin + Semantic Layer
  Editor + Semantic Layer Approver, customer → 역할 없음. master 에 Semantic Layer 역할이 없는 것이 의도다.
- **역할을 주는 것은 Access Admin 뿐이고, 자기에게는 더하지 못한다.** 거두는 것은 된다. Access Admin 은 0명이 되지
  않는다(마지막 한 명은 거두지도 지우지도 못한다) — 이것이 옛 "마지막 master" 보호의 자리다.
- **IdP 는 Universe 안의 역할만 준다.** 운영자가 "IdP 속성 이 값 → 이 역할" 매핑을 쓰고, 로그인(OIDC·앞단 인증)
  마다 그 사람의 IdP 역할을 갈아 끼운다. 값이 빠지면 다음 로그인에서 역할도 빠진다. System Admin·Access Admin 은
  매핑에 앉지 못한다. 매핑이 없으면 IdP 는 역할을 주지 않는다 — 연동을 켜는 것이 곧 매핑을 쓰는 것이다.

**main 은 승인된 PR 로만 바뀐다. 켜고 끄는 스위치는 없다 — 모든 Universe 에 같다.**

- PR merge 는 (1) Semantic Layer Approver 의 승인이 그 Universe 의 필요 수(기본 1, 1–10) 이상이고, (2) 남아 있는
  변경 요청이 없고, (3) 바뀌는 Model 에 Model Owner 가 있으면 그 오너 중 한 명의 승인이 있을 때만 선다.
- **제안자는 자기 PR 을 승인하지도 merge 하지도 못한다.** 제안자는 branch 를 만든 사람과 PR 을 연 사람이다.
  agent·MCP 가 고친 변경도 그것을 시킨 사람의 이름으로 branch 에 앉으므로 같은 규칙을 탄다.
- Model Owner 가 제안자이면 그 Model 에 대한 오너 동의는 이미 있는 것으로 본다 — 승인자 요건은 그대로 남는다.
- PR 을 취소했다 다시 열면 앞 열림의 판정은 세지 않는다(선택 집합이 바뀌었다).
- PR 을 거치지 않는 merge 표면은 거절로 남는다. revert 는 승인자만 한다. 설치 흐름의 첫 들여오기만 예외다 — 아직
  역할이 없는 사람이 자기 첫 Universe 를 세우는 자리이고, 그 범위에는 승인자가 아직 없다.
- 정의를 고치는 모든 경로(화면·MCP·agent tool·가져오기·auto-tune 적용)는 Semantic Layer Editor 를 요구한다.
  Universe Admin 이라도 이 역할이 없으면 정의를 못 고친다.

**버린 접근**

- **등급을 하나 더 끼우기(품질관리자 > admin).** 승인권과 편집권은 위아래가 아니다. 위계에 넣으면 승인자가 편집을
  겸하게 되고, 그러면 제안자와 승인자를 나눈 의미가 사라진다.
- **보호를 Universe 마다 켜고 끄기.** 꺼진 Universe 가 하나라도 있으면 "main 은 승인으로만 바뀐다" 를 배포 단위로
  말할 수 없고, 감사가 묻는 것은 그 문장이다.
- **관리자 우회(GitHub 기본값처럼 관리자가 보호를 건너뛰기).** 우회가 있으면 승인 체계가 증빙이 되지 못한다 —
  ADR 0118 이 Universe 축에서 master 우회를 두지 않은 것과 같은 이유다.
- **IdP 로 모든 역할 받기.** IdP 그룹을 고칠 수 있는 사람이 이 배포의 관리자를 늘린다(ADR 0165 의 우려). 그
  우려가 실제로 걸리는 배포 전체 역할 둘만 막는다.
- **IdP 를 안 열기.** 회수가 운영자의 손에 남는다 — 은행 권한 시스템에서 뺀 권한이 quvi 에 남아 있는 동안이 감사가
  가장 먼저 묻는 틈이다.

## 3. 근거 / Why

ADR 0118 의 두 축(등급×범위)은 그대로다 — 바뀐 것은 등급 축이 한 줄짜리 위계에서 묶음 여럿이 된 것이다. Universe
축(대상의 범위와 호출자의 범위가 같은가)에는 여전히 우회가 없다.

승인과 역할 분리를 **함께** 들이는 이유는 sl_version.md 의 열린 질문이 이미 적어 둔 그대로다 — 이력만 남기고 역할을
안 나누면 감사 가치가 없고, 역할만 나누고 이력이 없으면 추적이 안 된다. 이력의 정본은 Audit Log 다: 역할 부여·회수,
PR 열기·판정·merge 가 모두 그 표에 남는다(POST 공통 입구가 자동으로, IdP 연동은 행위자 "IdP" 로 직접).

ADR 0165 와의 관계. 0165 §3 은 "IdP claim 을 등급으로 옮기지 않는다" 를 지켰다 — 그때 등급 셋 중 아래 둘(admin·
customer)과 위 하나(master)를 가를 수 없었고, admin 을 열면 master 바로 아래가 열렸다. 등급을 역할로 쪼개고 나니
그 우려가 걸리는 자리가 배포 전체 역할 둘로 좁혀졌다. 나머지를 IdP 로 열어야 회수가 은행 시스템을 따라온다.

## 4. 함의 / Consequences

- **`auth_and_roles.md`** — §2 vocabulary 와 I1 의 등급 축을 역할 축으로. I6(태초의 master·마지막 master)을 Access
  Admin 으로. I8 에 IdP 역할 매핑. I10(Signup Code)의 발행 등급 규칙을 "역할 묶음은 Access Admin 만" 으로. I12 의
  등급 열은 역할 묶음이고, 같은 등급을 다시 실어 오면 역할을 건드리지 않는다.
- **`sl_version.md`** — 새 invariant "main 은 승인된 PR 로만 바뀐다". §5 의 "PR 이력은 감사 대상이 아니다" 를
  고친다. 열린 질문 "PR 제안자와 승인자의 분리" 를 닫는다.
- **`universe.md`** — Universe 마다 필요한 승인 수와 Model Owner 가 산다(해체와 함께 간다).
- **`audit_log.md`** — 직접 남기는 경로에 IdP 역할 연동이 더해진다.
- **`ui_glossary.md`** — 역할 여섯과 Model Owner. Master / Admin / Customer 는 유도된 등급으로 남는다.

## 5. 의도된 비대칭 / 예외

- **Column Label 은 승인을 타지 않는다.** version 축 밖이라(sl_version.md §5) PR 이 없고, 저장 즉시
  반영된다. Universe Admin 이 고친다. Column Label 까지 승인 아래 두려면 version 축에 올리는 별도 결정이 필요하다.
- **Model Owner 는 사람 단위다.** IdP 그룹을 오너로 두는 것은 하지 않았다 — 판정 시점의 그룹 소속은 요청이 실어
  오는 속성에만 있고(저장하지 않는다), 승인 화면에서 "누가 오너인가" 를 보여 줄 수 없다.
- **IdP 역할은 로그인 때 정해진다.** 로그인 사이에 은행 시스템에서 뺀 역할은 다음 로그인(세션 만료)까지 남는다.
- **같은 초 안에 취소하고 다시 연 PR 은 앞 열림의 판정을 이어받는다.** 열림을 초 단위로 가른다 — 시각 정밀도가
  DBMS 마다 달라 더 잘게 가를 수 없다. 사람이 그 사이에 선택을 다시 고를 수 없는 간격이다.

## Appendix

### Changelog
- **2026-10-12** — 신규 작성.
- **2026-10-13** — "제안자는 자기 PR 을 merge 하지 못한다(예외 없음)" 과 "필요한 승인 수는 Universe 마다 1–10" 은
  ADR [k3mw7q](k3mw7q-the-maintainer-merges-their-own-pr-and-one-approval-is-enough.md) 가 뒤집었다 — Semantic Layer
  Maintainer 가 자기 PR 을 들이고, 남의 PR 은 승인 하나로 고정이며, 옛 admin 은 Approver 가 아니라 Maintainer 로
  옮겨진다. 나머지는 그대로다.
