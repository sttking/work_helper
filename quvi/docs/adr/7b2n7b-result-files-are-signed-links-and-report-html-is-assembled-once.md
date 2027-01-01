# 7b2n7b. 결과 파일은 서명 링크로 닿는다 — 보고서 HTML 도 같은 링크로, 조립은 한 벌 — Decision Record

⚠️ **Partially superseded by ADR [cqq0mc](cqq0mc-result-file-links-need-a-sign-in-and-serve-the-openers-access.md)** (2026-11-06) — §2 결정 1·2 와 §3: 링크는 로그인한 사람에게만 열리고(7일), 행 파일은 그 답의 Universe 사람에게 여는 사람의 권한으로, 작업 공간 파일은 주인에게만 간다. 결정 3·4(보고서 HTML 조립 한 벌, key 경로, `downloads.html`)와 at-rest 키에서의 파생은 유효하다.

> Date: 2026-10-18
> 영향 도메인: nl2sql_runtime (§4 응답 contract), mcp_server_forward (§8.2 · I-R10 · Open questions), custom_report (HTML 내려받기), auth_and_roles (role floor 목록), secret_at_rest (key 의 쓰임)
> 관계: [28g2id](28g2id-result-files-reach-a-person-as-a-sign-in-link.md) 를 **대체한다** — `paths`(REST 경로)와 `AskData` 의 링크를 뺀 결정 전부(로그인 링크, 보고서 파일은 화면 url 로만, 서명 링크와 server 쪽 HTML 조립을 버린 것). 사용자 표면의 인증 전제는 [sy6j5m](sy6j5m-mcp-surface-auth-follows-who-uses-it.md) 그대로다.

## 0. 요약 / TL;DR

`result.downloads.links` 와 보고서의 `downloads.html` 은 quvi 가 서명한 단명 링크다 — 로그인도 key 도 없이 그 파일 하나만,
`DownloadLinkSigner.TTL`(1시간) 동안 열린다. 보고서 HTML 은 web_quvi 가 한 벌의 조립기로 만들고, 화면의 HTML 내려받기도 그
조립기를 쓴다. key 를 쥔 호출 시스템은 `/custom-report/{id}/report.html` 로 같은 파일을 받는다. PPT 를 server 가 만드는 길만
미결로 남는다.

## 1. 맥락 / Context

28g2id 는 사람이 여는 링크를 그 사람의 web 로그인으로 열었다. 그런데 사용자 표면의 사람은 quvi 가 아니라 앞단 시스템이
인증한다(sy6j5m) — quvi web 계정이 없거나 비밀번호를 모를 수 있다. 파일을 받는 순간에 quvi 로그인을 요구하면, 사용자 표면에서
뺀 password 를 다시 요구하는 것과 같다. 로그인 링크는 그 사람들에게 닿지 않았다.

보고서 HTML 은 화면 url 에서 받으면 된다고 두었는데, 같은 이유로 그 화면도 로그인이 필요하고, key 를 쥔 호출 시스템에게는
받을 경로가 아예 없었다. HTML 내려받기는 렌더링이 아니라 조립(Chart.js inline·dataset 응답 박기·CSP)이라 server 가 할 수
있다.

## 2. 결정 / Decision

1. **사람이 여는 결과 파일 링크는 서명 링크다.** quvi 가 at-rest 키에서 용도를 붙여 파생한 키로 대상(행 파일이면 workflow·
   항목·형식, 보고서면 보고서·받는 사람)과 만료 시각을 HMAC 서명한다. 링크는 그 대상 하나만 열고 1시간 뒤 닫힌다. 서명도 검증도
   quvi 만 한다 — 호출자가 만들 수 없다.
2. **링크로 선 신원은 그 대상의 사람이다.** 행 파일은 그 답을 물은 사람, 보고서는 링크를 받은 사람의 열람(권한·가림)으로 연다.
   미등록 id 는 API key 인증과 같은 자리(기본 Universe 의 가상 customer)에 선다.
3. **보고서 HTML 은 web_quvi 가 조립하고, 조립기는 한 벌이다.** quvi 는 재료(화면이 받는 문서와, 그 사람이 화면에서 받을 dataset
   응답 전부)를 내고 web_quvi 가 Chart.js·CSP·dataset 덮개·화면 폭 스타일을 붙여 파일 하나로 만든다. 받는 길은 셋이고 조립은
   같다 — 서명 링크(`/files/report/{token}`), key 경로(`/custom-report/{id}/report.html`), 화면의 HTML 내려받기. 화면은 지금
   보는 문서와 이미 받은 dataset 응답을 보낸다 — 사람이 바꿔 둔 기간·필터가 실린 숫자는 화면만 안다. 화면 폭 스타일은 화면과
   조립기가 같은 파일(`shared-css/report-dashboard.css`) 하나를 읽는다.
4. **report MCP 의 `SaveReport`·`ListReports` 는 `downloads.html`(서명 링크)을 싣는다.**

### 버린 접근

**(가) 로그인 링크(28g2id).** 사용자 표면의 사람에게 quvi 로그인을 요구한다 — 1절.

**(나) 링크에 key 를 싣는다.** key 를 사람에게 주지 않는다는 사용자 표면의 전제가 깨진다. key 는 모든 사람·모든 결과로 열리고
링크는 그 파일 하나로만 열린다.

**(다) 화면의 HTML 내려받기는 브라우저에 두고 server 에 한 벌을 더 둔다.** 같은 조립이 두 벌이면 하나만 고쳐져 화면과 링크의
파일이 갈린다.

**(라) 새 비밀(서명 전용 키)을 배포에 더한다.** at-rest 키에서 용도를 붙여 파생하면 배포가 관리할 비밀이 늘지 않는다.

## 3. 근거 / Why

링크의 위험은 새면 열린다는 것인데, 그 크기는 링크가 여는 범위와 수명으로 정해진다. 파일 하나·1시간이면, key 를 쥔 호출
시스템이 이미 가진 권한(그 사람의 모든 결과) 안에서 결과 하나를 사람에게 잠깐 넘기는 것이 된다. 권한이 넓어지지 않는다.

## 4. 함의 / Consequences

- **`nl2sql_runtime.md`** — `result.downloads.links` 가 서명 링크다.
- **`mcp_server_forward.md`** — §8.2 결과 파일 단락, I-R10(보고서 HTML 링크·key 경로), Open questions 에서 "web 계정이 없는
  사람" 을 지우고 PPT 의 server 생성을 남긴다(후보 엔진: 배포에 선택으로 띄우는 `report-render` sidecar).
- **`custom_report.md`** — HTML 내려받기는 server 조립이고 데이터는 화면이 보낸 것이다.
- **`auth_and_roles.md`** — 결과 파일 링크와 key 경로가 web_quvi 에서 열려 있고 quvi 가 검증한다.
- **`secret_at_rest.md`** — at-rest 키가 링크 서명 키의 근원이기도 하다. 키가 없는 배포는 기동마다 새 키라 재기동하면 낸 링크가
  닫히고, instance 가 여럿이면 낸 instance 에서만 열린다.
