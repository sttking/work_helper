# k8c3rt. 브라우저의 쓰기는 두 server 모두에서 가린다 — 사용자 화면은 CSRF token, quvi 는 출처 — Decision Record

> Date: 2026-10-16
> 영향 도메인: web_quvi(CSRF 방어 범위), auth_and_roles(session 쓰기의 출처)

## 1. 맥락 / Context

daquv-core/quvi#2016. KISA 시큐어코딩 기준 점검(1-11 크로스사이트 요청 위조, CWE-352)에서 두 자리가 걸렸다.

- **web_quvi 사용자 화면(chat)** — CSRF 방어가 admin 표면에만 걸려 있었다. chat JS 가 token 을 싣지 않아서, chat
  이 부르는 쓰기 창구를 하나씩 예외 목록에 넣었다(대화·설정·업로드·보고서·저장 SQL·DB 훑기·이력 삭제·자기
  custom context·자기 VOC·화면 언어·밝기). 목록은 화면이 403 으로 죽을 때마다 늘었다(2026-09-09, 2026-10-14).
  그 창구들의 방어는 session cookie 의 SameSite=Lax 하나다.
- **quvi** — CSRF 를 통째로 끈다. 호출자 대부분이 API key 를 든 system 이라 맞는 판단이지만, CORS 가 credential 을
  허용하므로 허용 출처의 브라우저 화면이 `/api/auth/login` 으로 quvi session 을 쥘 수 있다.

SameSite=Lax 가 막는 것은 *다른 사이트*의 POST 다. 같은 등록 domain 의 다른 host(형제 sub-domain)는 같은 사이트라
cookie 가 실린다. JSON body 창구는 CORS preflight 에 걸리지만, body 없는 `POST /{id}/delete` 는 preflight 없이 닿는다.

## 2. 결정 / Decision

- **web_quvi**: 사용자 화면도 CSRF token 을 요구한다. chat 화면이 token 을 메타 태그로 내보내고, chat 의 http
  client 가 모든 쓰기(POST)에 싣는다. 예외 목록에서 chat 창구를 전부 뺀다. 남는 예외는 브라우저가 아닌 호출자
  (MCP·A2A proxy, 서비스 key)와 token 을 실을 수 없는 sendBeacon(QuviBot 연결 끊기) 하나다.
- **quvi**: CSRF token 은 계속 쓰지 않는다. 대신 session cookie 로 인증된 쓰기 요청에 Origin header 가 있으면 CORS
  허용 목록(또는 자기 자신)과 맞을 때만 받는다. Origin 이 없는 호출(server 간·CLI)과 API key 호출은 판정하지 않는다.

## 3. 근거 / Why

- chat 의 예외 목록은 "두 영역이 한 session 에 살아 방어를 통째로 켜거나 끄는 수밖에 없다"는 전제에서 나왔다.
  실제로 막힌 것은 방어가 아니라 chat JS 가 token 을 싣는 일이었고, chat 의 쓰기는 http client 한 곳을 지난다 —
  싣는 일은 한 자리의 수정이다. 예외 목록은 늘 때마다 구멍이 늘고 그 회귀는 화면에 증상이 없다.
- quvi 에 token 을 요구하면 token 을 받아 둘 수 없는 API client 가 깨진다. 브라우저가 보내는 쓰기에는 언제나
  Origin 이 붙고 server 간 호출에는 없으므로, 출처 검사는 브라우저 session 쓰기만 정확히 가른다.

## 4. 함의 / Consequences

- **`web_quvi.md`** — "CSRF 방어는 admin 표면에만 건다 — chat 표면은 면제다" 를 "브라우저의 쓰기는 두 표면 모두
  CSRF token 을 요구한다" 로 바꾼다.
- **`auth_and_roles.md`** — session 쓰기의 출처 검사를 §5 에 더한다.
- chat 에 새 쓰기 창구를 낼 때 예외 목록을 손대지 않는다. http client 를 거치지 않고 직접 `fetch` 하는 쓰기는
  메타 태그의 token 을 직접 실어야 한다(업로드·사이드바가 그렇게 한다).

## Appendix

### Changelog
- **2026-10-16** — 신규 작성. #2016.
