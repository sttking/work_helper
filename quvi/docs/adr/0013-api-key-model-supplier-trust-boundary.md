# 0013. API key 모델 단순화 + 공급자 trust boundary — Decision Record

> Date: 2026-05-23
> 영향 도메인: `auth_and_roles.md`

## 0. 요약 / TL;DR

API key 모델을 단순화한다: USER/SERVICE 분류 폐기 → 단일 "API key", `user_id`/`key_type`
칼럼 제거, REST 는 list+revoke 만(발급은 offline 서명 + DBA INSERT). 단, 초기 단순화
(batch 1)가 Ed25519 서명을 폐기하고 TUI 를 비밀번호 only 로 돌린 건 **서명의 본래
목적(공급자 발급 키의 DB 조작 차단)을 놓친 오판**이라 정정 — 서명은 유지·확장하고
TUI 는 channel(API key) + identity(password) two-layer 로 간다.

## 1. 맥락 / Context

API key 가 USER/SERVICE 로 분류되고 `user_id` 관계·`key_type` 을 갖던 모델. 단순화 시도
(batch 1)가 "TUI 가 API key 를 안 쓰니 서명 적용 자리가 없다"며 Ed25519 SignedKeyVerifier
를 폐기하고 TUI 를 비밀번호 only 로 전환했다 — 그러나 이는 서명의 본래 목적과 status
칼럼의 직교성을 빠뜨린 결정이었고, 같은 날 batch 2/3 에서 정정됐다.

## 2. 결정 / Decision

(batch 1→2→3 정정 후 최종)

1. **단일 API key** — USER/SERVICE 분류 폐기. `user_id` 칼럼·`ApiKey↔User` 관계·`key_type`
   제거. (Liquibase v1.9.0)
2. **Ed25519 SignedKeyVerifier 유지·확장** — 서명 목적은 *공급자(Daquv) 발급 키의 DB
   조작 차단*: V2 포맷의 `exp` 가 서명 페이로드에 포함돼 DBA 의 `expires_at` UPDATE 우회를
   막는다. 적용 자리를 TUI 한정에서 **REST + TUI channel layer 양쪽**으로 확장.
3. **TUI two-layer 인증** — channel layer(API key 검증 = 공급자 trust boundary) +
   identity layer(username/password = 고객사 trust boundary).
4. **REST 는 list(GET) + revoke(DELETE) 만, POST 없음** — 발급은 offline 서명 + DBA
   INSERT 단일 경로. (batch 2 의 master-한정 import POST 도 "UX 상 create 처럼 보여 spec
   drift 의 자리"라 batch 3 에서 철회.) `ApiKeyResponse.apiKeyPreview`(키 앞 N 글자) 추가 —
   전체 키 노출 회피 + 식별.
5. **예정 만료(V2 exp + 서명)와 사후 revoke(`status`)는 직교 dimension**(I4 신설).

## 3. 근거 / Why

- 단일 키로 단순화하되, **서명은 read 단순화가 아니라 공급자 trust boundary 를 지키는
  load-bearing 장치**라 제거 불가. batch 1 의 폐기는 trust boundary 자체를 TUI 에서
  들어내는 결과여서 잘못이었다.
- 두 trust boundary 를 서로 다른 자원·메커니즘으로 분리: 공급자 = API key + 서명,
  고객사 = User + password.
- POST 부재는 발급 경로를 offline 단일화해 UX 상 "create" drift 의 자리를 없앤다.

## 4. 함의 / Consequences

- **`auth_and_roles.md`** — I2(REST API key CRUD 부재), I3(두 trust boundary 의 자원·
  메커니즘 분리), I4(만료 ↔ revoke 직교), §5 비대칭(예정 만료=공급자 서명 / 사후
  revoke=고객사 status; TUI·REST 가 같은 API key 검증 공유, identity 결정 자리만 다름).
- legacy V1 서명 페이로드는 `SignedKeyVerifier` 내부 문자열 hardcode 로 sunset 2026-06-30
  까지 유지.
- **발급 api_key 의 at-rest 저장** — 키 전문을 저장하지 않고 단방향 해시(SHA-256, `key_hash`)와 식별용 앞부분
  (`key_prefix`)만 둔다(`secret_at_rest.md §4`·`ADR 0024 §5`). 검증은 들어온 token 의 서명 + 해시 동치 조회, 오프라인
  발급(`sign_api_key.py`)은 해시 INSERT 를 출력한다. 평문으로 남은 옛 행(`api_key`)은 기동 때·그 키의 첫 호출 때 해시로
  옮기고 비운다. 서명은 저장된 값으로 다시 검증할 수 없으므로 `DeploymentKeyGate` 는 서명 대신 ACTIVE·만료 표시값만 본다.
  (Ed25519 서명은 위조를 막지 도난+재생을 막지 않아 at-rest 평문 노출과 직교.)

## Appendix

### Changelog
- **2026-06-08** — `docs/spec/history/auth_and_roles.md` sidecar(2026-05-23 batch 1/2/3)에서
  salvage. self-correction saga(서명 폐기→유지)의 "왜" 가 git diff 로 복원 안 되는 비복구
  서사라 ADR 로 보존. history/ 폐지 backfill.
- **2026-06-23** — §4 함의에 발급 api_key at-rest 후속 과제 기록(현 평문 → 해시 결정, 구현 소관=
  이 ADR 도메인). 비밀 at-rest 표준(`secret_at_rest.md §4` / `ADR 0024`)의 인벤토리
  편입에 따른 라우팅 — 동결 결정 변경 아님, consequence 추가.
- **2026-11-05** — 발급 api_key at-rest 후속 과제 구현: 평문 → 해시 저장, 게이트의 서명 재검증 제거(consequence 갱신).
