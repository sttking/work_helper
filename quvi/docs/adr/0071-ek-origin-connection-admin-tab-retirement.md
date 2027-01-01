# 0071. EK "Origin 연결" admin 탭 은퇴 — 연결 편집 창구를 슬래시 하나로 — Decision Record

> Date: 2026-08-04
> 영향 도메인: tui (§4 "Setting 의 channel" 목록 확장), knowledge (I27 관리 표면), deployment (연결 설정 창구)
> 관계: ADR [0037](0037-ek-custody-textstore-floor-and-source-connections.md) §2 "연결은 source-agnostic 하게 관리한다" **부분 대체**(web 탭 축만) · ADR [0062](0062-socket-tui-client-retirement.md) 가 "슬래시 = 브라우저" 를 확정해 이 결정의 전제를 만듦

## 0. 요약 / TL;DR

EK 외부 fetch-source 연결(`EkFileSource`)의 편집 창구가 **콘솔 `/origin-conn` 과 admin web
"Origin 연결" 탭 둘**이었다. `tui.md` §4 는 DB connection 을 비롯한 같은 부류의 연결·설정에 대해
**"슬래시가 canonical channel 이며 web 의 해당 탭은 두지 않는다"** 를 이미 정해뒀고, 그 근거로
*운영자가 어디서 바꿀지 매번 판단해야 하고 화면과 슬래시의 검증·기본값이 갈린다* 를 든다. EK 연결은
이 규칙의 예외로 선언된 적이 없는데도 탭이 있었고, **예고된 분기가 실제로 났다** — auto-ingest 토글이
슬래시에만 있어 web 에서 만든 연결은 폴러가 돌지 않는다. **web 탭을 제거하고 창구를 슬래시 하나로
고정한다.**

## 1. 맥락 / Context

ADR 0037(2026-07-01)은 custody warehouse 를 걷어내면서 옛 **"저장소"(storage backend) admin 화면**을
"Origin 연결"로 **전환**했다. 그 화면은 이미 web 에 있었고, 0037 은 한 줄로 두 표면을 함께 못박았다 —
"admin web 탭 **"Origin 연결"** 및 TUI **`/origin-conn`**(동일 서비스 계층)". 즉 *web 에도 둘까* 를
새로 판단한 것이 아니라 **있던 화면의 용도를 바꿔 끼운 결과**다. 0037 §5 에 예외로 적히지도 않았다.

그 사이 두 가지가 확정돼 있었다.

1. **채널 규칙은 이미 반대쪽이었다.** `tui.md` §4(2026-05-25 이관, 2026-07-27 재확인)는 DB connection
   (선택/생성/편집/삭제)·LLM 설정·Agent runtime 설정·prompt/tool/response-format/code-mapping 을
   슬래시 canonical 로 두고 **web 탭을 두지 않는다**고 명시한다. 유일한 예외는 Pipeline 이며 근거는
   "그래프의 시각 편집이 본질" 이다. EK 연결은 성격상 DB connection 과 같은 부류(정확 입력 + 저변화
   연결 설정)이고, 시각 편집이 본질인 축이 아니다.

2. **"셸을 못 쓰는 운영자" 반론이 사라졌다.** ADR 0062(2026-07-27)가 socket TUI client 를 은퇴시켜
   슬래시의 호스트를 **브라우저 콘솔**로 고정했다. 슬래시를 쓰는 데 터미널 접근이 필요 없다 — web 탭을
   정당화하던 접근성 논거가 성립하지 않는다.

그리고 §4 가 예고한 분기가 실제로 발생해 있었다.

- **auto-ingest 토글·recheck mode 는 슬래시에만 있다.** `EkAutoIngest` 는 별도 테이블이고 편집 필드는
  `/origin-conn` 에만 존재한다. **web 탭에서 만든 연결은 폴러가 돌지 않는데 화면상으로는 정상으로
  보인다** — 연결이 "생성됐다"와 "동작한다"가 갈리는데 갈린 사실이 화면에 없다.
- **표면 비용이 실측됐다.** 2026-08-03 연결 테스트를 붙일 때 진단 로직은 서비스 한 벌이었지만 표면은
  슬래시 핸들러 + web 4겹 위임(controller→service→apiClient→quvi REST) + 폼 + 결과 렌더로 두 벌을
  짜야 했다.
- 같은 탭이 프론트 PUT 잔류 사고의 현장이기도 했다(`HttpMethodPolicyTest` 의 incident 기록).

## 2. 결정 / Decision

- **web admin 의 "Origin 연결" 탭을 제거한다.** `/admin/ek?tab=sources` 축(탭 버튼·목록·생성/편집
  모달·`origin-sources.js`)을 삭제한다. EK 페이지는 **열람 표면**(Documents / Structured / Search Test /
  Review Queue / History)만 든다.
- **`/origin-conn` 이 유일한 편집 창구다.** list/add/edit/delete/연결테스트/auto-ingest 토글 전부.
- **위임 4겹을 함께 삭제한다.** web `EkFileSourceController`·`EkFileSourceAdminService`·
  `QuviEkFileSourceApiClient`·`EkFileSourceDtos`, 그리고 **소비자가 사라진 quvi REST
  `EkFileSourceController`(`/ek-file-sources`)**. 슬래시는 `EkFileSourceService` 를 in-process 로
  직접 부르므로 REST 는 web 탭 전용이었다.
- **도메인 계층은 건드리지 않는다.** `EkFileSource` 엔티티·`EkFileSourceService`·
  `EkOriginConnectivityTester`·`EkAutoIngest` 는 그대로다 — 이 결정은 *창구* 에 대한 것이지 기능에
  대한 것이 아니다.

**버린 접근**: (a) 탭을 유지하고 web 에 auto-ingest·recheck 를 추가해 동등하게 맞추기 — 분기를 한 번
메우는 것일 뿐 창구가 둘이라는 원인이 남아 다음 필드에서 같은 일이 반복된다. 그리고 §4 의 예외를 EK
연결에 새로 열어주는 셈이라, 같은 논거로 DB connection 탭도 되살릴 수 있게 된다. (b) 그대로 두고 분기
사실만 문서화 — 화면이 "정상으로 보이는데 폴러가 안 도는" 상태를 남기는 것이라 문서로 닫히지 않는다.

## 3. 근거 / Why

- **창구가 둘이면 갈린다 — 가정이 아니라 관측이다.** `tui.md` §4 의 근거는 예측이었는데 EK 연결에서
  실현됐다(auto-ingest 누락). 규칙을 세워둔 도메인에서 예외를 무기록으로 운영하면 규칙이 아니라
  관행이 된다.
- **"전환"은 결정이 아니다.** 0037 의 web 탭은 옛 custody 화면의 관성으로 남은 것이고, 그 ADR 은 탭의
  존재 자체를 논증하지 않았다(§5 예외 목록에도 없다). 논증 없이 상속된 표면은 규칙 쪽으로 정리하는 게
  맞다.
- **접근성 논거가 만료됐다.** web 탭의 유일한 실질 근거는 "터미널 없이도 고칠 수 있어야 한다"였는데,
  ADR 0062 이후 슬래시가 브라우저에서 돈다. 근거가 사라진 표면은 비용만 남는다.
- **정확 입력 + 저변화 설정은 picker/text-input 이 낫다.** endpoint·bucket·prefix·자격증명은 자유
  서술이 아니라 정확 입력이고 자주 바뀌지 않는다 — `tui.md` §4 가 이 부류를 슬래시로 보낸 바로 그
  기준이다.
- **삭제가 미러링보다 싸다.** 동등하게 맞추려면 web 에 auto-ingest·recheck·전역스코프 경고까지 옮겨야
  하고, 그 뒤로도 모든 신규 필드가 두 벌이다. 제거는 한 번이다.

## 4. 함의 / Consequences

- **`tui.md`** — 정본. §4 "Setting 의 channel — 슬래시 단일 창구" 목록에 **EK 외부 원천 연결
  (Origin 연결)** 을 추가한다. Pipeline 이 유일 예외라는 구조는 그대로.
- **`knowledge.md`** — I27 의 관리 표면 서술에서 "admin web 탭 「Origin 연결」 또는 TUI
  `/origin-conn`" 을 **슬래시 단일 창구**로 개정. 연결 entity·삭제 참조무결성·`connectionId` sourceRef
  는 불변.
- **`deployment.md`** — "EK 외부 원천 연결" 절의 창구 서술을 슬래시로 단일화. 운영자가 배포 후
  연결을 어디서 만드는지가 바뀌므로 이 문서가 실제 운영 영향을 받는 곳이다.
- **ADR 0037** — §2 "연결은 source-agnostic 하게 관리한다" 의 **web 탭 축만** 이 ADR 이 대체한다.
  나머지(레지스트리·`EkFileSource` 전환·app 소유 삭제 무결성·yml 은퇴)는 유효하다. 0037 헤더 Status 에
  부분 대체를 표기한다.
- **코드** — web 4겹 + quvi REST `/ek-file-sources` 삭제. 도메인 서비스는 불변이므로 슬래시 동작에
  변화 없다.

## 5. 의도된 비대칭 / 예외

- **열람은 web, 편집은 슬래시.** 같은 EK 도메인 안에서 digest 열람·검색·리뷰·이력은 web 이 들고
  연결 편집만 슬래시로 간다 — 표면을 도메인이 아니라 **행위의 성격**(탐색·비교 vs 정확 입력)으로
  가르기 때문이다. `tui.md` §4 의 Pipeline 예외(시각 편집이 본질)와 같은 축의 판정이다.
- **digest 본문 편집은 web 에 남는다.** 관리자 직접 편집(`editBody`)은 산문 편집이라 정확 입력 부류가
  아니다 — SL 어드민 편집과 동형으로 화면이 맞다.

## Appendix

### Changelog
- **2026-08-04** — 신규 작성. EK "Origin 연결" web 탭 은퇴, 편집 창구를 `/origin-conn` 하나로 고정.
  web 위임 4겹 + quvi REST `/ek-file-sources` 삭제(소비자 소멸). ADR 0037 §2 web 탭 축 부분 대체.
