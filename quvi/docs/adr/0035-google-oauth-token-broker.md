# 0035. Google OAuth 토큰 교환을 daquv broker로 중앙화 — Decision Record

> ⚠️ **Superseded by ADR [`0069`](0069-ek-google-sheet-origin-axis-removal.md)** (2026-08-03) — 유일 소비자였던 `GOOGLE_SHEET` origin 축이 제거되며 broker 경유 토큰
> 교환기(`client/google`)와 `quvi.ek.broker.*` 설정이 함께 사라졌다([[0069-ek-google-sheet-origin-axis-removal]]).
> 아래는 그 시점까지의 결정 서사로 남긴다(append-only).
> Date: 2026-06-25 (구현 완료: 2026-06-26)
> 영향 도메인: docs/spec/knowledge.md, docs/deployment.md

## 1. 맥락 / Context

Google Sheet EK live-mirror origin 의 인증은 **daquv 가 OAuth 앱 1개를 소유**하고 그 `client_id/secret` 을
전 배포가 공유하는 모델이었다(deployment.md). 문제는 이 OAuth client 가 **confidential web
application** 타입이라 토큰 교환에 `client_secret` 이 필요하고, quvi 의 OAuth 흐름이 "브라우저 → 고객사
quvi 콜백 → 그 서버가 토큰 교환" 구조라 그 secret 을 **고객사(on-prem) 배포마다 env 로 복사**해 둬야 했다.

마스터 `client_secret` 이 daquv 통제 밖 N개 환경에 흩어지면: (a) 한 곳 누설 시 daquv 검증 앱을 사칭한
피싱이 가능하고, (b) 회전하면 전 배포를 동시에 갱신해야 하며, (c) 구글이 앱을 정지하면 전 고객이 동시에
끊긴다. (단 secret 단독으론 데이터 접근 0 — 연결별 refresh token 이 별도로 필요. 그래서 "데이터 유출"이
아니라 "브랜드 사칭 + 가용성·위생" 문제다.) PKCE 로 secret 의존을 없애는 길(전략 B)은 구글이 web-client
흐름에서 받아주지 않아 기각됐다.

## 2. 결정 / Decision

secret 이 필요한 **토큰 엔드포인트 호출만** daquv 가 호스팅하는 **broker** 로 옮긴다 (Option C). 처음 슬라이스는
quvi 측 attach point(seam+config)만 두었고(2026-06-25), broker 서버와 wire 계약이 확정된 뒤 채워 **구현 완료**했다
(2026-06-26).

- quvi 에 `GoogleTokenExchanger` seam 을 둔다. 구현은 `BrokerGoogleTokenExchanger` **하나뿐**이며, broker wire
  계약(`GET /v1/providers/google/config` 로 client_id·authorize_endpoint 공급, `POST /v1/providers/google/token`
  application/json 으로 grant_type 별 authorization_code·refresh_token 교환)대로 **구현됐다**. 모든 요청에
  `Authorization: Bearer {credential}`, 요청 바디에 `client_secret` 없음, PKCE `code_verifier` 통로 전달.
  생성자가 받는 단일 egress(`EgressHttpClient`, ADR 0019)와 `BrokerGoogleProperties`(base-url·배포별 credential)가 입력이다.
- **direct 모드는 제거했다.** 이전 슬라이스의 `DirectGoogleTokenExchanger`(yml `client-id/secret` 으로 구글에 직접
  토큰 교환)와 그 설정 키(`client-id`/`client-secret`/`token-endpoint`/`authorize-endpoint`)를 코드·yml·compose 에서
  전부 들어냈다 — 마스터 `client_secret` 을 고객 배포에 싣지 않기 위함. 따라서 broker(base-url/credential)가
  **미설정인 배포에선 OAuth 뷰어 등록이 비활성**이다(crash 아닌 안내). *(당초 서비스 계정 전략을
  broker-무관 fallback 으로 보존·dormant 로 남겼으나, 2026-07-01 전면 폐기됨 — Changelog 참조. 이제
  OAuth 뷰어가 유일 전략이라 broker 가 Google Sheet EK 연결 등록의 전제다.)*
- 미래 broker 의 역할(형식 확정 시): (1) 호출자 인증(배포별 Bearer credential allowlist), (2) 마스터 client_id+secret
  을 얹어 구글 token 엔드포인트로 포워딩, (3) 응답 passthrough. **PKCE 검증 코드는 broker 에 없다**(검증은 구글이
  하고 broker 는 `code_verifier` 통로일 뿐). 시트 **데이터**는 broker 를 거치지 않는다(quvi→구글 직접).
- broker 서버 자체는 daquv 가 **별도 레포 `daquv-labs/access_broker`** 로 호스팅한다(고객 배포 compose 밖). quvi
  측은 그 wire 계약대로 `BrokerGoogleTokenExchanger` 를 채워 `TODO(broker)` skeleton 을 해소했다(2026-06-26).

버린 접근: (A) 현행 공유 secret 유지 — blast radius 가 전 함대라 기각. (D) 고객사마다 별도 OAuth 앱 —
고객마다 구글 검증을 따로 받아야 해 기각. (B) PKCE-only — 구글 web-client 흐름 미수용으로 기각.

## 3. 근거 / Why

신뢰 앵커를 "N개 고객 환경에 복제된 공유 secret" → "daquv 금고(broker)에만 있는 secret + 배포별 회수 가능
credential" 로 교체하는 게 방향이다. 부등호를 결정한 요인: 마스터 secret 이 고객 통제 밖에 있는 것의 비용(사칭·
전 함대 회전·동시 정지)이, broker 하나를 운영·가용성 관리하는 비용보다 크다. broker 가 작다(엔드포인트 3개,
PKCE 0줄)는 점이 이 교환을 더 정당하게 만든다.

이번에 broker 서버 구현을 **보류**한 이유: broker 운영 주체·호스팅·quvi↔broker 형식이 아직 확정되지 않았다.
그 사이 direct fallback 으로 `client_secret` 을 고객 배포에 싣는 것은 위 문제의 정확한 재현이므로, fallback 을
두기보다 **OAuth 등록을 비활성**으로 두고(어디에도 secret 없음) attach point 만 남기는 쪽을 택했다.

받아들인 trade-off: broker 구현 전까지 Google Sheet OAuth 뷰어 등록 경로가 동작하지 않는다(이미 등록된 origin 의
질의·동기화는 토큰 교환 seam 과 독립이라 영향 없음). broker 구현 시 per-connection refresh/access token·
authorization code 가 broker 를 transit 한다(저장 없이 TLS 중계)는 점은 Option C 에 내재적이며 시트 데이터
자체는 거치지 않으므로 수용한다.

## 4. 함의 / Consequences

- **현재 런타임** — direct fallback 제거 → `client_secret` 이 코드·yml·compose 어디에도 없다(broker 만 보유).
  broker(base-url/credential)가 설정된 배포에선 OAuth 뷰어 등록이 동작하고, 미설정 배포에선 `/gsheet`·web
  "Google 연결" 이 원인별(미설정 / 연결 불가 / 서버 오류)로 안내 후 정지(crash 없음).
- **`knowledge.md`** — live-mirror origin 인증의 토큰 교환이 `GoogleTokenExchanger` seam 을 통과한다는
  것, broker 일시 장애는 `REAUTH_REQUIRED` 가 아니라 stale-while-revalidate 로 흡수되고 구글 `invalid_grant`
  일 때만 REAUTH 로 표시한다는 invariant 의 spec 본문 정착은 후속 spec 작업으로 남는다(현재 미정착).
- **`deployment.md`** — broker 운영 전제(GCP 잠금, 배포별 credential 발급·회수, 마스터 secret 회전은 broker
  한 곳, broker 가용성 모니터링)를 "Google Sheet EK" 섹션에 정착했다.
- **D-AUTH(연결 단위 자격증명)** — 유지. 본 ADR 은 그 위에서 "마스터 앱 secret 의 위치"를 broker
  로 옮기는 방향을 정한 것 — origin ACL(dbConnection 도메인 격리)·연결별 refresh token 모델은 불변.

## 5. 의도된 비대칭 / 예외

- MCP OAuth(`OAuthTokenClient` 직접 경로)는 broker 화하지 않는다 — MCP 서버 client 자격증명은 **고객이 자기
  서버용으로 직접 등록**하는 것이라 "daquv 공유 secret on customer soil" 문제가 없다. Google 전용 seam 만 broker 경유.
- broker 구현 시 캐시할 `client_id`/`authorize_endpoint` 는 프로세스 생애 1회 캐시(앱 회전 시 quvi 재기동으로
  갱신) 예정 — client_id 는 public 이라 stale 위험이 낮아 TTL 무효화를 두지 않는다.

## Appendix

### Changelog
- **2026-06-25** — 신규 작성. Option C(토큰 교환 broker) 채택. quvi `GoogleTokenExchanger` seam + `broker/` 모듈.
- **2026-06-25** — broker 서버 모듈(`broker/`, `docker-compose.broker.yml`)과 quvi↔broker wire contract 를 보류·
  제거하고, `BrokerGoogleTokenExchanger` 를 형식적 skeleton 으로 축소. direct fallback(`DirectGoogleTokenExchanger`
  + yml client-id/secret)도 제거 → broker 구현 전까지 OAuth 비활성. broker 는 방향으로 유지하되 attach point 만 남김.
- **2026-06-26** — broker 서버가 별도 레포 `daquv-labs/access_broker` 로 구현됨. quvi `BrokerGoogleTokenExchanger`
  를 그 wire 계약(`GET /v1/providers/google/config`, `POST /v1/providers/google/token`; `Authorization: Bearer
  {credential}`; 400 `invalid_grant` 만 REAUTH, 그 외 비2xx=SERVER_ERROR, 연결 실패=UNREACHABLE)대로 구현 완료.
  boundary 테스트(상태→Kind 분류 + client_secret 미전송) 추가. base-url/credential 설정 시 OAuth 뷰어 등록 활성화.
- **2026-06-30** — broker 접속 config 를 provider-agnostic 으로 분리. broker 는 한 대로 여러 OAuth provider 를
  커버하므로(wire 가 이미 `/v1/providers/{provider}/...`) 접속값(base-url·credential·timeout)은 provider 별이
  아니라 broker 단위임을 코드·설정에 반영: `BrokerGoogleProperties`→`BrokerProperties`(config 키
  `quvi.ek.google-sheet.oauth.broker.*`→`quvi.ek.broker.*`, env `QUVI_EK_GOOGLE_BROKER_*`→`QUVI_EK_BROKER_*`),
  wire 공통 메커니즘을 `AbstractBrokerTokenExchanger` base 로 추출하고 `BrokerGoogleTokenExchanger` 는
  `provider()="google"` 만 얹는 얇은 attach 로 축소(미래 provider = 같은 base 를 extend + bean 추가). 동작
  불변(rename+추출). **배포 env 키 rename 은 breaking** — broker 띄운 배포는 신키로 교체 필요(backward-compat 없음).
- **2026-07-01** — Google Sheet EK **서비스 계정(SERVICE_ACCOUNT) 전략 전면 폐기**. dev/운영에 broker 가
  존재해 SA fallback 이 불필요해졌다. `ServiceAccountAuthStrategy`·`registerServiceAccount`(quvi 서비스/REST +
  web_quvi 위임)·`RegisterSaRequest` DTO 제거, `EkSourceConnection.STRATEGY_SERVICE_ACCOUNT`·
  `serviceAccountKeyEnc` 필드 및 `service_account_key_enc` 컬럼 drop(Liquibase **v1.12.5**, forward-only).
  결과로 **OAuth 뷰어가 유일 전략**이 되고 **broker 설정이 Google Sheet EK 연결 등록의 전제**가 된다(broker
  미설정 배포는 Google 연결을 등록할 수 없음 — 명시 수용). `GoogleCredentialResolver` 디스패치 seam 과
  `auth_strategy` 컬럼은 유지(미래 per-user OAuth/DWD 전략 확장 여지). BigQuery/Vertex/Gemini LLM 의
  SERVICE_ACCOUNT(호스트 키 파일)는 별개 메커니즘이라 무관·불변.
