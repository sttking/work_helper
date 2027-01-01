# 0024. 비밀 at-rest 취급 — 저장 매체별 차등 (host = trust boundary) — Decision Record

> ⚠️ **Partially superseded by ADR [`q3k8vd`](q3k8vd-post-quantum-readiness-without-a-jdk-upgrade.md)** (2026-12-06) — the envelope is `QVS2:` with a key id, and a master key rotates by keeping old keys readable (`QUVI_AT_REST_PREVIOUS_KEYS`). §4's "한번 암호화한 뒤엔 같은 키 유지 필수" no longer holds. Everything else stands.
> Date: 2026-06-22
> 영향 도메인: secret_at_rest.md, auth_and_roles.md

## 1. 맥락 / Context

quvi 가 저장하는 비밀(고객 DB 비번, LLM API key, MCP OAuth 시크릿, BigQuery SA 키)의 at-rest 보호
수준이 **의도된 결정이 아니라 모듈 출생 시기**로 갈려 있었다 — MCP 만 `SecretCipher`(AES-256-GCM)로
암호화(ADR 0007 §2-(8)), `db_user_pw` 는 DB 평문, LLM key·BQ SA 는 호스트 파일 평문. 누가 "DB 비번은
평문이어도 된다"고 *결정한* 적이 없다. 고객 보안심사는 "한 군데만 암호화"를 *security theater* 로
읽어 오히려 감점한다. 요구는 "다 암호화하든 아무것도 안 하든 **기준**이 있어야 한다"였다.

핵심 제약: **air-gap.** 외부 KMS/Secret Manager 가 runtime 도달 불가라 at-rest 마스터 키를 데이터와
다른 곳(off-host)에 둘 수 없다. at-rest 암호화는 *키가 데이터와 분리될 때만* 호스트 침해를 막는데,
그 분리가 불가능하다.

## 2. 결정 / Decision

**옵션 C — 원칙적 차등(principled tiered).** 비밀별로 다르게 다루되, 그 차등이 *저장 매체 → 막을
위협*의 명시 기준에 1:1 매핑될 때만 허용한다. 채택/기각:

- **채택**: **저장 매체가 통제를 결정한다.**
  - **DB-거주 비밀**(MCP, `db_user_pw`) → **app-level 암호화**(`SecretCipher`). T1(DB 덤프)·T3(DBA)·
    T4(백업)를 막는다. `db_user_pw` 는 JPA `@Convert`(converter)로 소비처 무수정 투명 적용. 암호화
    대상은 *레코드 전체가 아니라 자격증명 컬럼*에 한정 — `quvi_db_connections` 에서 `db_user_pw`
    한 컬럼(유일한 비밀)만 암호화하고 `host`·`port`·`db_user_id`·`database_name` 등 연결 메타데이터는
    평문으로 둔다(근거 §5).
  - **호스트-파일 비밀**(LLM key, BQ SA) → **디스크 암호화 + 파일 권한(`0400`/`chown <APP_UID>`)
    + 호스트=신뢰경계 명시 수용.** app-level 암호화는 *하지 않는다*.
- **기각**:
  - **옵션 A(균일 암호화)**: 호스트-파일까지 SecretCipher 확장 — 키 동거라 theater, LLM key 를
    "보안화처럼" 보이게만 함.
  - **옵션 B(균일 평문)**: 동작 중인 MCP 암호화를 내리는 회귀 + ADR 0007 동결 결정 개정 필요.
  - **외부 KMS baseline**: air-gap 불가. (bootstrap credential 이 호스트에 남아 T2b 도 안 닫힘.)
- **막을 위협 in-scope = T1·T3·T4. 수용 잔여 = T2(호스트 침해, live-root 포함).**
- **호스트 = 신뢰경계 = "root 를 쥔 자를 신뢰"** — 경계선은 root. 사람별 키 read 식별은 하지 않고
  사람 접근은 `sudo`(=root)로 단일화(통제는 `/etc/sudoers`).

균일한 것은 메커니즘이 아니라 **기준**이다.

## 3. 근거 / Why

at-rest 암호화의 값은 *키가 데이터와 다른 곳에 있을 때*만 호스트 침해를 막는다. air-gap 에서 그
분리가 불가능하므로 **T2 는 누구도 못 막는다** — 이미 암호화된 MCP 조차. 따라서 T2 를 수용하고
호스트를 신뢰경계로 선언하는 것이 정직하다.

그런데 T2 수용이 "아무것도 안 함"을 뜻하진 않는다. **저장 매체가 위협 표면을 가른다**:
- DB-거주 비밀은 *DB 만 본 공격자*(T1·T3·T4)에게 노출되는데, 그들에겐 키가 호스트 env 에 있어
  닿지 않는다 → app-level 암호화가 *실효*. 디스크 암호화/TDE 는 값이 읽힐 때 자동 복호되어 live
  DBA SELECT·SQLi-read 를 못 막으므로 **app-level 이어야** 한다.
- 호스트-파일 비밀은 위협이 *호스트/컨테이너 침해* 자체라, 키가 같은 호스트에 동거하는 app-암호화로는
  정확히 그 위협을 못 막는다 → 암호화는 theater. 대신 offline 도난(T2a)은 디스크 암호화로, 비-root
  측면 read 는 파일 권한으로 막고, live-root(T2b)는 수용한다.

사람별 키 read 차등을 *안* 하는 이유: root 가 owner/group/sudoers 를 갈아엎으므로 파일 ACL 은 root
앞에서 붕괴하고(=호스트=신뢰경계로 회귀), 특정인 grant 는 read 표면 확장 + sudo 감사 우회 +
회수 매핑 부담으로 *약화*다. OS 는 이미 자기 비밀(`/etc/shadow`·`/etc/sudoers`)을 root 에 고정해
출고하므로, 우리는 우리 비밀을 그 *같은 자세*로 끌어올리기만 하면 된다(재귀는 root 에서 종료).

## 4. 함의 / Consequences

- **`secret_at_rest.md`** — 비밀 인벤토리 + 위협 모델(T1–T4) + 비밀별 결정표 + UID/권한 모델을
  invariant(I1–I7)로 정착. 이 ADR 은 그 "왜"를 보유.
- **`auth_and_roles.md`** — 비밀 저장은 인증 채널과 인접 — secret_at_rest.md 를 cross-link.
- **코드** — `db_user_pw` 가 `DbSecretConverter`(SecretCipher)로 at-rest 암호화. Liquibase 로 컬럼
  폭 확장(VARCHAR 255→1000). 기존 평문 행은 read tolerance(점진 전환) + 운영자 admin UI 재저장으로
  전환한다(앱 자동 backfill 없음 — 1회용 runner 는 회전 후 old-key 암호문을 평문 오판하므로 제거).
- **at-rest 봉투 marker 버전닝** — `SecretCipher` 출력에 `QVS1:` marker 를 붙여 값을 self-identifying
  하게 만든다. converter 가 'marker 있는데 복호 실패 = 회전/손상'을 fail-loud 로 던지므로, 마스터 키를
  re-encrypt 없이 회전했을 때의 silent 손상·암호문 누출을 막는다(I6). decrypt 는 marker 없는 legacy
  암호문도 복호 — back-compat.
- **at-rest 암호화 = 옵션(키로 켜는 기능)** — `QUVI_AT_REST_KEY` 주입 시 암호화, 미주입 시 평문 저장 +
  정상 기동(경고 로그, I7). 공개 소스 fallback 키 암호화(theater)는 *기본값 아님* — 키 없을 때 기본은
  정직한 평문이고, fallback 은 `quvi.security.allow-insecure-fallback-key=true`(비-prod·테스트/데모)로만
  명시 opt-in. 배포 환경 `.env` 의 키 주입은 *권장*(prod)이되 필수가 아니다(`.env.example` 항목 참고).
  ⚠️ 한번 암호화한 뒤엔 같은 키 유지 필수 — marker(`QVS1:`) 있는 값은 키 없이 읽히면 fail-loud(I6).
- **배포** — `docs/deployment.md` 가 호스트 키 파일 권한(`0400`/`chown`)·UID 모델을
  체크리스트로 보유.
- **마스터 키 거처(`.env`)도 호스트-파일 regime.** `QUVI_AT_REST_KEY` 가 사는 `.env` 자체가
  호스트-파일 비밀(마스터 키+`DB_PASSWORD`+`QUVI_API_KEY`)이므로 키 파일과 동일하게 파일 권한
  (`chmod 0600`)으로 비-root read 를 막는다(§3 의 T2a+비-root 차단 regime 을 `.env` 로 확장). 단
  owner 는 *배포 실행 계정*(호스트 `docker compose` 가 read) — 키 파일의 서비스 UID 1000(컨테이너
  read)과 갈린다. 마스터 키 *값* 의 컨테이너 env var 노출(`/proc`)은 T2 수용 잔여.
- **ADR 0007(MCP)** — 결정 변경 없음. MCP 암호화는 이미 이 기준에 부합 — 사후에 기준이 정의됐을 뿐.
  marker 는 신규 MCP 암호문에도 붙지만 decrypt back-compat 라 기존 암호문·동작 불변(MCP 는 이미 fail-loud).

## 5. 의도된 비대칭 / 예외

- LLM key·BQ SA 만 암호화되지 않는다 — 저장 매체(호스트 파일)가 동거-키 암호화를 theater 로
  만들기 때문. 코드만 보면 "MCP·db_user_pw 는 암호화, LLM key 는 평문"이 inconsistent 해 보이나
  의도된 차등이다.
- 마스터 키 env 가 한때 `QUVI_MCP_SECRET_KEY`(MCP 전용처럼 보임) 였으나 2026-06-22 `QUVI_AT_REST_KEY`
  로 리네임(app-wide at-rest 키 반영). 구 이름으로 값이 채워진 채 배포된 적이 한 번도 없어 2026-06-23
  back-compat fallback 을 제거(changelog) — 단일 이름만 남는다.
- `db_user_pw` 만 'marker 없는 값 tolerance'(legacy 평문 허용)를 가진다 — 평문 과거가 있기 때문.
  MCP 는 태어날 때부터 암호문이라 tolerance 가 없다. 단 *키 회전* 위험-케이스에선 marker 로 양쪽 다
  fail-loud — 동작이 수렴한다(I6).
- **`quvi_db_connections` 에서 `db_user_pw` 한 컬럼만 암호화한다.** 이 테이블에서 유출 시 제3자
  접속·사칭이 가능한 *비밀*(secret_at_rest.md §2 정의)은 `db_user_pw` 하나뿐 — DB 비번 / CustomApi
  auth 토큰 / BQ 키 파일 *경로*. `host`·`port`·`database_name`·`db_user_id`(유저명) 등은 **연결
  메타데이터**라 단독 유출로는 접속 불가(비번 없이는 무용) → 암호화해도 막는 위협(T1·T3·T4)이 0.
  반면 비용은 있다: (a) `SecretCipher` 는 GCM+랜덤 IV 라 같은 값도 매번 다른 암호문 → equality
  검색·인덱스·조인 불가인데 이 컬럼들은 admin 목록·id resolve·yaja 수집이 *조회*한다, (b) 운영
  투명성 손실. 업계 관례와 동형(Airflow Connection 은 `password`·`extra` 만 암호화, `host`·`login`·
  `schema`·`port` 평문). `db_user_id`(유저명)가 '자격증명의 반쪽'이라 유일한 경계선 후보지만,
  host·dbname 이 평문인 이상 암호화 마진이 낮고 admin 표시에 필요해 평문 유지(모든 user 테이블이
  username 평문 + password 만 보호하는 것과 동형). → 범위 = 'A면 `db_user_pw`' 그대로.
- **발급 api_key(`quvi_api_key.api_key`)는 DB-거주 비밀이지만 `SecretCipher` 암호화가 아니라 *해시*로
  다룬다(구현됨 — 전문은 저장하지 않는다).** `findByApiKeyAndStatus` 가 equality 조회라
  GCM+랜덤 IV 암호화는 행을 못 찾고(§5 db-conn 메타데이터와 동일 제약), 평문 복구도 불요(발급=오프라인
  서명, 표시=prefix, 검증=들어온 토큰 서명)라 가역 암호화가 무가치 — 단방향 해시(SHA-256)가 viable +
  keyless 라 더 안전(DB 새도 재생 불가). Ed25519 서명은 *위조* 방어지 *도난+재생* 방어가 아니다(공급자
  trust boundary ⊥ at-rest 기밀성). 해시는 검증 쿼리·`sign_api_key.py` 발급을 바꿔 ADR 0013(동결
  모델) 소관이라 거기서 구현. 서명 *개인*키=off-host(Daquv 내부, 미배포), *공개*키=비밀 아님.

## Appendix

### Changelog
- **2026-06-22** — 신규 작성. 옵션 C 채택. 레퍼런스: `secret-at-rest-reference-research.md`.
- **2026-06-22** — 키 회전 안전(봉투 marker + converter fail-loud, I6)·fail-closed 마스터 키(I7) 추가.
  1회용 backfill runner 제거(점진 전환 + 운영자 재저장). `.env.example` 에 키 항목 추가.
- **2026-06-22** — 마스터 키 env 리네임 `QUVI_MCP_SECRET_KEY` → `QUVI_AT_REST_KEY`(property
  `quvi.mcp.*` → `quvi.security.*`). 구 이름은 SecretCipher 의 back-compat fallback(신 키 blank 시
  채택) + compose 가 비-prod 우회 플래그 `QUVI_ALLOW_INSECURE_FALLBACK_KEY` 를 forward(종전 Docker
  에서 우회 불가였던 버그 해소). 이전 "리네임 유지(I4)" 결정은 break 전제가 empirically 무효(키 미주입
  fleet)로 뒤집힘.
- **2026-06-22** — 마스터 키 거처 `.env` 를 호스트-파일 권한 regime 에 편입(secret_at_rest.md §4 결정표
  마스터 키 행 + I5 owner 비대칭 + deployment §2 `.env` 블록). owner=배포 계정(≠컨테이너 UID 1000),
  env-var 값은 `/proc` 잔여로 수용.
- **2026-06-23** — `quvi_db_connections` 컬럼 암호화 범위 명시: `db_user_pw`(유일한 자격증명) 한
  컬럼만 — 메타데이터(host·db_user_id·database_name 등)는 평문(위협 차단 0 + GCM 검색 불가). §2·§5.
- **2026-06-23** — 발급 api_key(`quvi_api_key.api_key`) 인벤토리 편입: DB-거주 비밀이나 통제는 해시
  (SecretCipher 아님 — equality 조회 + 복구 불요 + 서명은 위조방어≠도난방어), 현재 평문 gap, 구현은
  ADR 0013 후속. 서명 개인키=off-host, 공개키=비밀 아님. §4 결정표 3행 + §5.
- **2026-06-23** — at-rest 암호화를 *필수→옵션*으로 변경(I7 개정, fail-closed 철회). 키 미주입 시 기동
  거부 대신 암호화 비활성(평문 저장)+정상 기동+경고 로그. `SecretCipher` 는 키 없으면 passthrough
  (encrypt=평문, decrypt=marker 있으면 fail-loud·없으면 통과). I1 도 "암호화한다"→"단일 암호화 경로를
  공유하고 키 주입으로 켠다"로 개정. 근거: 암호화 강제 이득보다 키 관리·분실 리스크를 배포가 *선택*하게
  하는 편이 낫다는 판단(분실 시 marker 암호문 복호 불가 — 복구 plan A = 키 백업). 저장 매체별 차등
  (옵션 C)·marker·호스트-파일 regime 등 나머지 결정은 불변.
- **2026-06-23** — 구 마스터 키 env 이름 `QUVI_MCP_SECRET_KEY` back-compat fallback 제거
  (`quvi.security.at-rest-key-legacy` property·`SecretCipher.legacyKeyB64`·compose forward·해당 테스트
  삭제). 근거: 그 이름으로 값이 채워진 채 배포된 환경이 한 번도 없어(소유자 확인) 보호할 continuity 가
  없다 → 리네임은 단일 이름 `QUVI_AT_REST_KEY` 만 남긴다. (구 *암호문 포맷* back-compat = marker 없는
  복호는 별개로 유지.)
- **2026-11-05** — 발급 api_key 해시 저장 구현(`key_hash`·`key_prefix`, 옛 평문 행은 기동 때 이전). 결정은 그대로.
