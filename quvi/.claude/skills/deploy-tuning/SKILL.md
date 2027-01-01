---
name: deploy-tuning
description: >
  배포별 자원 배분·한도·운영 통제와 배포 후 확인 log — container 메모리 산식(heap·federation DuckDB·ingest),
  federation spill, DbSource pool, 첨부·문서 한도, egress TLS, 비밀 file 권한·디스크 암호화,
  다중 instance file 상태·instance 이름, GC log, 채점 비교 spill, vLLM 서빙 옵션. Use when: "메모리 산정", "OOM", "QUVI_MEMORY_LIMIT", "spill", "federation
  메모리", "pool 크기", "업로드 한도", "문서 한도", "egress TLS", "PKIX", "self-signed",
  "at-rest key", "이중화", "sticky", "QUVI_INSTANCE_ID", "instance id", "배포 후 확인", "채점 메모리", "Eval OOM", "reasoning-parser", "tool-call-parser", "vLLM 기동 옵션", "deploy tuning"
---

# Deploy Tuning — 배포별로 맞추는 값과 확인 log

구조 계약은 `docs/spec/deployment.md`. 여기 값들은 **quvi-data container 8G 기준**
산정이다 — container 크기를 바꾼 배포는 `.env` 로 비례 조정한다. 배포 server 의 `.env`/compose 는 repo 값과
다른 것이 정상이다.

- **compose file 상단 주석이 key 별 의미의 정본이다.** 거기 없는 key(`QUVI_ATTACHMENT_STAGING_DIR`·
  `QUVI_ATTACHMENT_INBOX_DIR`·`FEDERATION_DUCKDB_TEMP_DIR`·`QUVI_EVAL_SPILL_DIR`)는 compose 가 container 로
  넘기지 않는다 — Dockerfile `ENV` 가 소유한다.
- 포트·image tag 는 전부 env override(`QUVI_PORT`, `WEB_QUVI_PORT`, `IMAGE_TAG`).

## 1. container 메모리 배분 (8G)

```
quvi-data container RAM (QUVI_MEMORY_LIMIT, 기본 8G)
  − JVM heap              25%  (QUVI_MAX_RAM_PERCENTAGE → -XX:MaxRAMPercentage, ≈2G)
  − JVM/native/OS overhead ≈20% (≈1.6G)
  − headroom              ≈10% (≈0.8G)
  = federation DuckDB 총 budget ≈45% (≈3.6G)
  (Document Index 정합은 자기 몫의 한도가 없다 — 위를 뺀 잔여에 들어가야 한다)
```

- ⚠️ `QUVI_MAX_RAM_PERCENTAGE` 를 올리면 DuckDB budget 이 준 것이다 — `FEDERATION_DUCKDB_MEMORY_LIMIT` 를 같이 내린다.
  기본 25.0 은 JVM ergonomic 값과 같아 이 노브를 도입해도 heap 은 안 변했다(8G·4G·512M 실측). 노브는 올릴 자리를 준다.
- ⚠️ **`-Xmx = container 한도`로 두면 반드시 OOM-kill 된다.**
- ⚠️ `QUVI_CPU_LIMIT` 을 1 로 낮추지 않는다 — DuckDB threads auto 가 1 로 resolve 돼 동시 scope 가 직렬화되고, JVM 이
  server-class 판정에 미달해 SerialGC 를 고른다. 2 는 튜닝값이 아니라 하한이다.
- engine 폐지(ADR 0117) 뒤 한 process 라, ingest 폭주를 떼어 놓던 `oom_score_adj` 격리가 없다.

## 2. federation DuckDB spill (`app.federation.duckdb.*`)

1. **`FEDERATION_DUCKDB_TEMP_DIR` = spill ON 스위치.** 앱에는 기본 경로가 없다(미설정 = 앱이 spill 을 끈다 →
   `memory_limit` 을 넘는 scope 는 Out of Memory 오류). container 는 Dockerfile `ENV` 가 `/app/federation-spill` 을
   선언한다. jar·WAR 배포가 spill 을 원하면 이 값을 직접 세운다.
   - **디스크-backed 전용 디렉토리여야 한다.** `/tmp` 등 tmpfs 면 spill 이 RAM 으로 간다. 기동 sweep 이 `duckdb_temp_*`
     만 지우긴 하지만 남의 file 과 섞이지 않게 전용 디렉토리가 낫다.
   - read-only rootfs 하드닝이면 쓰기 가능 volume 으로 override 하고 마운트한다.
2. **`FEDERATION_DUCKDB_MEMORY_LIMIT` (기본 `1500MB`) — instance 당.** federation 은 workflow 마다 독립 DuckDB 라
   **peak = C × per-instance** (C = 동시 federation 수). per-instance ≈ DuckDB budget / C (C≈2 → 보수 1500MB).
   - ⚠️ **percent(`'20%'`) 표기 금지.** DuckDB 1.0.0 은 cgroup 메모리를 못 읽고 host RAM 의 80% 를 기준으로 잡는다
     (duckdb#15080) — 64G host 에서 12.8G 로 풀려 8G container 가 OOM. 절대값만.
3. **`FEDERATION_DUCKDB_MAX_TEMP_SIZE` (기본 `5GB`) — spill 디스크 가드레일.** peak 디스크 = C × 이 값.
   `per-instance ≤ 가용 디스크 / C`. 빈 값이면 무제한.
4. `FEDERATION_DUCKDB_THREADS` (기본 0 = auto) — cpus 제한에 맞춰 필요 시 명시.
5. **`FEDERATION_MAX_CONCURRENT_SCOPES` (기본 0 = 무제한) — C 를 실제로 막는 유일한 장치.** 상한에 닿으면 대기 없이
   거절한다(scope 가 수 분을 살아 기다리는 쪽이 어차피 타임아웃한다). 기본 무제한은 안전해서가 아니라 현
   `slice.max-rows=100000` 에서 곱이 도달 불가라서다. **`slice.max-rows` 를 올리는 배포는 이 값을 반드시 함께 세운다**:
   `max-concurrent-scopes ≈ DuckDB budget / MEMORY_LIMIT` (8G·1500MB → 2).
   - **C 는 "도는 질문 수 + 보관을 든 agent·MCP 세션 수"다.** 그 세션의 `ExecuteSql(load)` 보관도 scope 하나를 쓰고,
     마지막으로 쓴 뒤 `QUVI_AGENT_SQL_SCOPE_IDLE_MINUTES`(기본 30)분까지 산다. 상한을 낮게 세운 배포에서 보관한 채
     쉬는 세션이 질문의 자리를 막으면 이 값을 줄인다.

**비정상 종료 잔해**: 정상 close 는 temp 를 걷지만 SIGKILL(= OOM-kill)은 못 걷는다. `restart: unless-stopped` 는 같은
container 를 되살려 overlay 가 남고, `max_temp_directory_size` 는 instance 당이라 새 instance 가 옛 잔해를 세지 않는다.
그래서 **기동 시 sweep** 이 회수하고 log 를 남긴다 — 이 줄이 뜨면 직전 종료가 비정상이었다.

## 3. DbSource pool

DbSource 하나당 HikariCP pool 하나(cache 키 = DbSource id, 사용자 수와 무관). 수정·비활성화 때만 닫히고 유휴 회수는
없다 — 회수 대상이 자라지 않으므로 의도다. 이중화 배포에서 변경을 받지 않은 instance 는 다음 질의나
`app.db-pool.stale-sweep-interval-ms`(60초) 주기의 대조로 닫는다.

```
상시 점유 connection ≈ DbSource 수 × app.db-pool.minimum-idle (2)
동시 실행 상한       = DbSource 수 × app.db-pool.maximum-pool-size (10)
```

고객 DB session 수가 빠듯하면 `minimum-idle` 을 낮춘다(0 이면 다음 질의에 연결 수립 지연). `idle-timeout`·`max-lifetime`
은 pool 안 물리 connection 의 재활용 주기다.

## 4. 첨부·문서 한도

**업로드 byte 한도 M = 10MB** — `QUVI_ATTACHMENT_MAX_BYTES`(quvi-data·web_quvi 양쪽 — 옛 `QUVI_NOTE_MAX_UPLOAD_BYTES` 는 더 읽지 않는다)·`MULTIPART_MAX_FILE_SIZE`·FE quvibot
가드가 같이 움직이는 단일 값(단조 정합: FE ≤ 게이트 ≤ multipart). 제품 한도가 아니라 인프라 바닥이다.
- 진짜 천장은 파싱 메모리다. xlsx(POI SAX)·CSV(DuckDB `read_csv`)는 file 크기에 비례하지 않고, **`.xls` 하나만 워크북이
  통째로 heap 에 오른다.** ⚠️ 10MB 는 JVM 적재(ADR 0116) 뒤 재측정한 값이 아니다 — 올리기 전에 `.xls` worst-case 를 잰다.
- 첨부는 HTTP staging 으로 올라간다. staging dir 디스크 여유는 동시 업로드 × M.

**앱 저장소(quring-agent)** — 번들 하나(앱 파일 + 공유 `_kit/`)의 한도. 넘으면 그 앱만 건너뛰고(가져오기) 또는 400 으로 거절한다(API). 글 파일만 받는다(바이너리·base64 는 DB 에 두지 않는다).

| env | 기본 | 근거 |
|---|---|---|
| `QUVI_APPS_IMPORT_DIR` | (비움) | 시작할 때 이 디렉터리 아래의 `<앱>/manifest.json` + 정적 파일을 앱 저장소로 가져온다. 비우면 가져오지 않는다 |
| `QUVI_APPS_MAX_FILE_BYTES` | 10485760 | 업로드 byte 한도 M(위)·`quvi.agent.workspace.max-file-bytes` 와 같은 값 |
| `QUVI_APPS_MAX_BUNDLE_BYTES` | 10485760 | 한 번에 올리는 묶음 하나 = M |
| `QUVI_APPS_MAX_FILES` | 200 | 한 묶음으로 올린 zip 의 항목 상한 |

앱 개수에는 선례가 없어 상한을 두지 않는다. 파일은 바이트 기준 4000 으로 쪼개 행이 되므로 번들 10MB 는 최대 약 2,600 행이다.

**앱 번들의 web 쪽 메모리(quring-web)** — agent 의 앱 번들은 `quring-web` 이 해시로 가져와 메모리에 두고(주소가 내용이라 낡지 않는다), 이 byte 상한을 넘으면 가장 오래 안 쓴 번들부터 내보낸다. 제품 jar 의 앱은 상한 밖이다.

| env | 기본 | 근거 |
|---|---|---|
| `QUVI_APPS_AGENT_CACHE_MAX_BYTES` | 104857600 | 번들 하나 상한 M(10MB)의 10배 = web_quvi 의 사용자당 첨부 상한(`QUVI_ATTACHMENT_INBOX_MAX_BYTES_PER_USER`, 100MB). 실측한 값이 아니다 — 앱이 많고 큰 배포는 web 컨테이너 힙(`WEB_MEMORY_LIMIT` × 75%)에 맞춰 조정한다. 상한보다 큰 번들은 메모리에 두지 않고 요청마다 가져온다 |

**본문·읽기 예산** — 넘으면 자르지 않고 tool 오류로 거부한다.

| env | 기본 | 뜻 |
|---|---|---|
| `QUVI_DOCUMENT_READ_WINDOW_FRACTION` | 0.25 | `DOCUMENT_SEARCH`·`DOCUMENT_READ` 조회 1회 예산 = SQL_AGENT 모델 창 × 비율. 넘으면 결과 대신 줄여 읽는 길을 담은 오류를 돌려준다(읽는 글자 수는 이 예산의 8할) |
| `QUVI_READ_WINDOW_TOKENS` | 65536 | 읽는 도구(파일·문서·보고서·catalog·로그)가 한 번에 돌려줄 양의 바탕이 되는 창 — 배포가 정하는 하나의 값이다. 작게 잡아야 안전하다(실제 창이 더 크면 나눠 읽는 왕복이 늘 뿐, 더 작으면 읽은 것이 대화에 들지 않는다). 출시 모델들의 창을 따라 주기적으로 올리는 값. 옛 이름 `QUVI_LLM_FALLBACK_CONTEXT_WINDOW_TOKENS` 도 새 이름이 없을 때 읽는다 |

`QUVI_DOCUMENT_SQL_MEMORY_LIMIT`(256MB, 절대값만) 은 문서 함수 문장을 도는 in-memory DuckDB 의 문장당 메모리 상한이다 — DuckDB 1.0.0 은 cgroup 을 못 읽어 percent 표기를 host RAM 기준으로 푼다.

**Document Index 정합** (끄거나 낮출 이유가 있을 때만): `QUVI_DOCUMENT_INDEX_INTERVAL_MS`(1시간) · `_INITIAL_DELAY_MS`(10분) ·
`_LEASE_SECONDS`(1800, Document Query 하나를 덮는다). 정합은 Document 를 세우고 내릴 뿐 name·description 을 쓰지 않는다 —
quvi-data 는 LLM 을 부르지 않는다.

## 5. egress TLS

- `EGRESS_INSECURE_TLS=true` — outbound TLS 검증 skip(SQL Proxy·MCP 공통). 공인 CA 는 무관하게 검증.
  앱이 읽는 곳은 yml 키 `app.egress.insecure-tls` 하나이고 이 env 는 그 입구다. env 를 줄 수 없는 WAR 는
  외부 yml·`-Dapp.egress.insecure-tls=true`·`SPRING_APPLICATION_JSON` 으로 그 키를 직접 준다.
- hostname 검증까지 끄려면 JVM 인자 `-Djdk.internal.httpclient.disableHostnameVerification=true` 가 같이 필요하다.
  container 는 `quvi-data/entrypoint.sh` 와 `quvi-agent/Dockerfile` 의 기동 줄이 자동으로 붙이고, JAR/WAR 는 기동 인자에 직접 더한다.
- 권장 대안: 고객 CA 를 JVM `cacerts` 에 import — 검증을 유지한다.
- **바깥 승인 시스템**(Approval Request 를 고객의 승인 시스템으로 보내고 결정을 받는 배포)도 이 egress 의 고객 경계 호출이다 — 사내 망 주소가
  그대로 닿고, TLS 는 위 플래그가 정한다(같은 PKIX 증상·같은 처방). 키는 `QUVI_APPROVAL_EXTERNAL_URL`(있어야 켜진다 — 비우면 바깥 승인 방식이
  없다) · `_SECRET`(`whsec_` + base64 24~64 바이트, 본문 서명·되부름 확인용, **값 자체가 비밀** — `.env` 의 다른 비밀과 같이
  `chmod 600`, log·화면에 남지 않는다) · `_CALLBACK_BASE_URL`(바깥 시스템이 되부를 이 서비스의 바깥 주소 — 되부름 경로는
  `POST /approval-callback/{신청 번호}`) · `_STATUS_URL`(되부름 대신 quvi-data 가 묻는 주소, `{ref}` 자리에 참조) · `_TIMEOUT_MS`(10000) ·
  `_POLL_INTERVAL_MS`(60000, 재전송·묻기 간격) · `_PENDING_POLL_LEASE_SECONDS`(300, 다중 instance 에서 한 쪽만 하게 쥐는 lease).
  보내기가 실패해도 신청은 승인되지 않고 PENDING 으로 남아 간격을 늘리며 다시 보내고(최대 6번), 기다림 한도(`QUVI_APPROVAL_PENDING_DAYS`)에서
  끝난다. 되부름은 web-quvi 앞단(nginx)이 `/approval-callback/` 를 web-quvi 로 넘겨야 닿는다.
- 직결 DB 는 이 플래그와 별개다. MSSQL 직결은 암호화 + `cacerts` 검증이 기본이라 self-signed·사내 CA 인증서의 DB 는
  `PKIX path building failed` 로 붙지 않는다 — CA 를 import 하거나, 신뢰된 내부망이면
  `QUVI_DB_TRUST_SERVER_CERTIFICATE=true`(yml 키 `app.db-pool.trust-server-certificate`)로 검증만 넘긴다(암호화 유지).

## 6. 비밀 운영 통제

**`QUVI_AT_REST_KEY`** (base64 32B) — 주면 DB 에 사는 비밀 전부를 암호화, 비우면 평문(정상 기동 + 경고). 대상은 MCP 시크릿·
Webhook 비밀 header 값·DB Source 비밀번호(`db_user_pw`)·Notification 메일 비밀번호·MCP Event 구독 서명 비밀·2차 인증 비밀·
복구 코드 키다(목록의 기준은 spec 의 SEC-C1 표).
`openssl rand -base64 32`. 기준은 `docs/spec/secret_at_rest.md`.
- **켰다면 키를 잃지 않는다** — `.env` 와 분리해 별도 보관. 복구 plan A 는 키 복원이다. 잃거나 바꾸면 위 비밀이 모두
  복호되지 않는다 — DB Source 접속·MCP 연결·Webhook·Notification 메일 발송·2차 인증 로그인이 함께 깨진다.
  키를 바꿀 때는 아래 회전 절차를 따른다 — 환경 변수만 바꾸고 옛 키를 남기지 않으면 그렇게 된다.
- 실 키는 새 빌드 첫 기동 전에 넣는다. fallback 으로 먼저 띄웠다 바꾸면 그 사이 암호화된 행이 깨진다.
- **키 없이 돌던 quvi-data 에 키를 처음 넣으면 MCP OAuth 서명 키가 바뀐다**(MSF-IA7) — 바깥 MCP 클라이언트 전원의 토큰·등록(재연결 1회)과
  이미 나간 7일 링크(결과 파일·알림 응답)가 닫히고 옛 키로 여는 길은 없다. 사전 공지하고 넣는다. quring 전환과 함께 넣지 않는다 —
  quring-agent 는 키 없는 quvi-data 가 평문으로 둔 2차 인증 비밀·복구 코드 키를 그대로 읽는다(DEP-D24).
- **회전은 rolling 이다**(SEC-I6) — 새 키를 `QUVI_AT_REST_KEY` 에, 옛 키(쉼표로 여러 개)를 `QUVI_AT_REST_PREVIOUS_KEYS` 에 넣고
  재기동한다. 새로 쓰는 값은 새 키로 봉인되고 옛 키의 값은 그대로 읽힌다. 값은 다시 저장될 때 새 키로 옮겨 가며 앱이 한꺼번에
  다시 쓰지 않는다. 옛 키는 그 키 id 의 값이 하나도 남지 않을 때까지 둔다 — 대상은 위 비밀 전부와 `Hide from everyone` 열의 결과 값이다.
  옛 키만 있고 새 키가 없으면 기동이 거절된다.
- 끄려면 먼저 비밀들을 평문으로 재저장한 뒤 키를 뺀다.
- `QUVI_ALLOW_INSECURE_FALLBACK_KEY=true` 는 비-prod 전용.

**`QUVI_SEAL_KEY`** (`AGE-SECRET-KEY-1…`, `age-keygen` 이 만드는 개인키 한 줄) — 주면 봉인 도구가 age 로 봉인한 DB Source 비밀번호를 받는다(SEC-I10).
비우면 사람 입력만 받는다. QUVI 마다 키쌍 하나이고 at-rest 마스터 키와 별개다. 기동 로그의 `[seal]` 줄이 수신자 공개키(`age1…`)를 말한다 —
그것을 봉인 쪽 수신자 목록에 알린다. 개인키라 `.env` 와 같은 규율이다(SEC-I5).
- **교체**: 새 키를 `QUVI_SEAL_KEY` 에, 옛 키(쉼표로 여러 개)를 `QUVI_SEAL_PREVIOUS_KEYS` 에 넣고 재기동한 뒤 봉인 쪽 수신자를 새 공개키로 바꾼다.
  봉인 값은 저장되지 않고 풀려 쓰인다 — 옛 키는 봉인 쪽이 새 공개키로 다시 봉인할 때까지만 두면 된다.

**host file 권한** — bind-mount 의 `:ro` 는 write 만 막는다. 대상은 host 에 놓인 **모든** key file 이다 — BigQuery SA key,
Snowflake key file(`account`·`user`·`password`), Salesforce JWT bearer 개인 키(PKCS#8 PEM).
BigQuery·Snowflake key file 과 Salesforce 개인 키는 DB Source 키 폴더(`QUVI_DB_SOURCE_KEY_DIR`, 기본 `${KEYS_DIR}/db-source/`) 안의 것만 읽힌다 — DB 에는 그 폴더 기준 이름만 있다.
key file 의 owner 는 그 file 을 읽는 계정이다 — container 는 appuser(UID 1000), jar(`run-jar.sh`)는 jar 를 띄우는 host 계정,
servlet WAR 는 WAS 실행 계정. 아래 `1000:1000` 은 container 배포의 값이고, jar·WAR 배포는 그 자리에 자기 실행 계정을 넣는다.
```bash
find ${KEYS_DIR} -type f -exec chown 1000:1000 {} + -exec chmod 0400 {} +   # container UID — key file 전부(db-source/ 포함)
chmod 600 .env                                                              # owner = 배포 실행 계정
```
⚠️ container 배포에서 `.env` 에 `chown 1000` 금지 — `.env` 는 container 가 아니라 호스트의 compose 가 읽는다.
jar 배포는 `run-jar.sh` 가 `.env` 를 읽으니 jar 실행 계정이 그대로 owner 다.

**디스크 암호화** — 권한은 살아 있는 host 의 비-root 계정만 막는다. 디스크·snapshot·백업 매체를 들고 나간 경우(T2a)는
그 볼륨이 암호화돼 있어야만 막힌다. `${KEYS_DIR}`(db-source/ 포함), `.env` 가
놓인 볼륨을 디스크 암호화(LUKS·BitLocker·클라우드 디스크 암호화 등)된 볼륨에 둔다 — 그 볼륨의 snapshot·백업도 암호화된 채로
남아야 한다. 앱이 확인하지 않으니 배포가 확인한다: `lsblk -o NAME,TYPE,FSTYPE,MOUNTPOINT` 에서 그 경로의 마운트가 `crypt`
장치(또는 클라우드 콘솔의 디스크 암호화 설정) 위에 있어야 한다. 암호화 없이 운영하면 그 배포의 key file·`.env` 비밀은 T2a 가
막히지 않는다 — 고객 감사에 SEC-C1 표를 낼 때 그 칸을 그대로 내지 않는다.

## 7. 다중 instance(이중화) file 상태

| 자리 | 부류 | 대응 | 스위치 |
|---|---|---|---|
| Query Guard safe pool (in-memory) | DB 에서 재적재하는 cache | 첫 판정 전에 스스로 채운다 | — |
| attachment-inbox (chat, web_quvi) | VM-local 임시 | **sticky 필요** (in-memory registry) | `QUVI_ATTACHMENT_ENABLED` |
| `/app/quvibot-workspace` 의 알림 파일 링크 (`/files/notified`) | 보낸 사람의 작업 공간 파일, VM-local | 그 파일을 가진 instance 에서만 열린다 — 여는 사람이 다른 사람이라 sticky 로도 못 맞춘다. 다른 instance·failover 뒤에는 "바뀌었거나 지워졌다" 화면(`docs/spec/deployment.md` DEP-A5) | 받는 곳의 파일 싣기 |
| quring-agent `/app/workspace` 의 `+rooms`(사람끼리의 방에 보낸 파일)·`+branding`(로고·favicon) | DB 에 이름만 있고 바이트는 이 volume 에만 있다. 방의 파일은 말이 남는 동안(기본 무기한) 산다 | **DB 와 함께 volume 을 백업**한다 — DB dump 에 실리지 않는다. 같은 volume 을 마운트하지 않은 instance 는 열지 못하고 sticky 로도 못 맞춘다(`docs/spec/deployment.md` DEP-A7) | — |
| `/app/federation-spill` | Query Scope 임시, volume 없음 | 질문의 것은 요청 경계를 안 넘는다. agent·MCP 세션의 보관은 그 instance 에 남아 **세션 sticky 필요**(없으면 다른 instance 에 보관본이 없다). 잔해는 기동 sweep | `FEDERATION_DUCKDB_TEMP_DIR` |
| `/app/eval-spill` | 채점 케이스 하나의 임시, volume 없음 | 한 케이스 안에서 끝나 sticky 불요. 잔해는 기동 sweep | `QUVI_EVAL_SPILL_DIR` |
| `domain-assets`·`keys`·nginx SSL | 읽기전용 설정·비밀 | 각 VM 에 복제 | — |
| quring-agent 대화 스트림의 새 항목 | 항목 로그(DB)가 정본이고 스트림은 읽는다 | **인스턴스당 하나의 읽기**(`QUVI_AGENT_SESSION_STREAM_POLL_MS`, 기본 `1000`)가 붙은 스트림이 있는 대화 모두의 로그 끝을 질의 셋으로 한꺼번에 읽고, 앞선 대화만 사람마다 보이는 범위로 거른 항목을 받아 흘린다. 연결이 늘어도 질의 수는 같고, 붙은 스트림이 없으면 질의가 없다. 쓰는 인스턴스와 서빙하는 인스턴스가 달라도 새 항목은 이 간격 안에(읽기 실패·늦은 주기는 다음 읽기에) 흐른다. `0` 이하는 읽지 않는다 — 인스턴스가 하나인 배포에서만 | `QUVI_AGENT_SESSION_STREAM_POLL_MS` |
| `/app/file-db` (file 기반 DbSource) | 고객 제공 file | 전 instance 가 **같은 container 경로**로 봐야 한다 | `QUVI_FILE_DB_DIR` |
| 샌드박스 컨테이너 (`quvi.agent.sandbox.tier=container`) | 만든 인스턴스의 docker 에 사는 컨테이너·볼륨(볼륨은 그 인스턴스의 작업 공간 디렉토리). 행은 DB(`quring_sandbox`) | **sticky 필요** — 다른 인스턴스는 그 대화의 컨테이너를 쓰지도 지우지도 못하고 "다른 인스턴스에 있다" 로 거절한다. 인스턴스들이 같은 docker 와 같은 작업 공간 마운트를 보면 `QUVI_AGENT_SANDBOX_SHARED=true` | `QUVI_AGENT_SANDBOX_SHARED` |
| `/app/drivers` (외부 JDBC 드라이버 jar) | 고객 제공 file, 기동 시 classpath 적재 | 각 VM 에 같은 jar 복제. 교체는 재기동해야 먹는다 | `QUVI_JDBC_DRIVER_DIR` |

sticky 없는 L/B 는 첨부를 조용히 실패시킨다 — sticky 를 걸거나 `QUVI_ATTACHMENT_ENABLED=false`.

**web_quvi → quvi-data 를 L/B 없이 이중화** — `QUVI_API_BASE_URL`·`QUVI_API_WS_URL` 에 같은 zone 의 quvi-data 를 쉼표로 여럿 적는다
(적은 순서가 우선순위, 각 후보에 `/v3` 까지). 예: `http://10.0.0.1:8199/v3,http://10.0.0.2:8199/v3`. 하나만 적으면 기존과 같다.
- web_quvi 가 10초마다 각 후보의 `/v3/health/ready` 를 보고(200 만 정상, 2초 무응답은 오류), 연결 거부·502/503/504 를 받은
  후보는 빼고 보낸다. 서버에 닿지 못한 호출은 같은 호출 안에서 다음 후보로 다시 보낸다.
- 평소엔 살아 있는 첫 후보로만 보낸다(active/standby) — 나눠 보내지 않으니 sticky 가 따로 필요 없다. 넘어가는
  순간 진행 중이던 첨부 업로드는 옮기지 않는다.
- 확인: web_quvi log `quvi failover 후보 N개` / 판단이 바뀔 때 `failover 후보 제외|복귀 - host:port (점검 실패|…)`.

**`QUVI_INSTANCE_ID` — quvi-data 인스턴스마다 유일하고 재기동·컨테이너 재생성에도 바뀌지 않는 이름** (`docs/spec/deployment.md`
DEP-D15). 예: VM 마다 `quvi-vm1`·`quvi-vm2`, 한 호스트에 여럿이면 `quvi-vm1-a`·`quvi-vm1-b`. 컨테이너 id·IP·기동 시각처럼
바뀌는 값은 쓰지 않는다.
- 정하면 기동 때 그 이름이 owner 로 남긴 active 질의·RUNNING Eval Run 을 시간 기준 없이 바로 끝낸다 — 재기동 직후 Trace·
  Eval Run 목록에 진행 중으로 남는 것이 없다.
- ⚠️ **두 인스턴스에 같은 이름을 주면 한쪽이 기동할 때 다른 쪽의 살아 있는 질의·Eval Run 을 끝낸다.** 이미지 갱신으로 컨테이너를
  다시 만들 때도 같은 인스턴스에는 같은 이름을 다시 준다.
- 비우면(기본) HOSTNAME → 부팅마다 새 UUID 로 폴백하고 즉시 정리는 꺼진다. 시간 기준 점검만 돈다 — 죽은 질의는 약 10분
  (`app.workflow.agent-state-expiry-ms`), Eval Run 은 약 20분(`quvi.eval.case-hard-timeout-ms` × 2)이 지난 뒤 최대 5분
  간격(`quvi.orphan-sweep.interval-ms`)으로 정리된다.
- 확인: 기동 log `instance-id resolved: <값> (configured)` — `(fallback)` 이면 이름이 안 먹은 것이다.

## 8-1. 샌드박스 단계 (`quvi.agent.sandbox.*`, quring-agent)

`tier=none`(기본)은 이 절의 값을 하나도 읽지 않는다 — docker 도 이미지도 필요 없다. `tier=container` 는 대화마다 컨테이너 하나와 볼륨 하나를 **고객의 docker** 에 만든다(`docs/spec/sandbox.md`).

| 값 | env | 기본 | 뜻 |
|---|---|---|---|
| `tier` | `QUVI_AGENT_SANDBOX_TIER` | `none` | `none` \| `container`. 그 밖의 값(`pod` 포함)은 기동이 실패한다 |
| `docker` | `QUVI_AGENT_SANDBOX_DOCKER` | `docker` | docker 클라이언트 실행 파일. 데몬 주소는 아래 `docker-host` 가 없으면 agent 프로세스의 `DOCKER_HOST` 등을 따른다(그 밖의 환경은 클라이언트에 가지 않는다) |
| `docker-host` | `QUVI_AGENT_SANDBOX_DOCKER_HOST` | (비면 agent 프로세스의 `DOCKER_HOST`) | **다른 박스의 docker** — `ssh://user@box` 또는 `tcp://box:2376`(TLS). 같은 호스트 docker 도 같은 길로 돈다 |
| `docker-cert-path`·`docker-tls-verify` | `QUVI_AGENT_SANDBOX_DOCKER_CERT_PATH`·`_DOCKER_TLS_VERIFY` | (비움)·`false` | `tcp://` 의 인증서 디렉토리(`ca.pem`·`cert.pem`·`key.pem`)와 검증. 파일은 docker 클라이언트만 읽는다 — 내용·주소는 응답·로그·대화에 나오지 않는다. `ssh://` 는 agent 프로세스 사용자의 `~/.ssh`(키·known_hosts)를 쓴다 |
| `image` | `QUVI_AGENT_SANDBOX_IMAGE` | `ghcr.io/daquv-core/quvi-agent-sandbox:latest` | **버전 태그를 준다** — 대화의 컨테이너가 다른 이미지로 만들어졌으면 다음 호출에 컨테이너만 바뀌고 볼륨(작업 공간)은 그대로다. 에어갭은 미러한 주소 |
| `memory`·`cpus`·`pids-limit`·`tmp-size` | `QUVI_AGENT_SANDBOX_MEMORY`·`_CPUS`·`_PIDS_LIMIT`·`_TMP_SIZE` | (비움)·`1`·`0`·`64m` | 컨테이너 하나의 상한(`docker run --memory`·`--cpus`·`--pids-limit`, `/tmp` 크기). 비우거나 0 이면 그 상한 없음. 메모리와 프로세스·스레드 수의 상한은 기본이 없음이다 — agent·DB 와 한 서버를 쓰는 배포는 정해 둔다: 최악의 합계 ≈ 동시에 무거운 명령을 돌리는 대화 수 × `memory` |
| `idle-ttl-minutes` | `QUVI_AGENT_SANDBOX_IDLE_TTL_MINUTES` | `120` | 이만큼 안 쓰인 컨테이너는 멈춘다(볼륨 유지, 다음 호출이 다시 띄운다). 0 이면 멈추지 않는다 |
| `stopped-ttl-days` | `QUVI_AGENT_SANDBOX_STOPPED_TTL_DAYS` | `7` | 멈춘 지 이만큼 지난 컨테이너는 볼륨과 함께 지운다. 0 이면 지우지 않는다 |
| `reap-ms` | `QUVI_AGENT_SANDBOX_REAP_MS` | `300000` | 위 두 정리를 도는 주기. 인스턴스마다 자기 것을 돈다 |
| `user` | `QUVI_AGENT_SANDBOX_USER` | (비면 작업 공간 디렉토리의 소유자) | 컨테이너의 **숫자** `uid:gid`. 볼륨의 파일 소유자가 된다 |
| `shared` | `QUVI_AGENT_SANDBOX_SHARED` | `false` | 인스턴스들이 같은 docker 를 보는가. false 면 컨테이너는 만든 인스턴스의 것이다(§7) |

`QUVI_AGENT_SANDBOX_WORKSPACE_HOST_DIR` 은 없어졌다 — 작업 파일은 호스트 경로로 마운트하지 않고 tar 스트림으로 볼륨에 들고 나므로 docker 가 이 디렉토리를 볼 일이 없다. 남아 있어도 읽지 않는다.

운영 전제:
- **볼륨에는 크기 상한이 없다** — 컨테이너는 볼륨 안 어디든 쓸 수 있어 도구·빌드 산출물·의존성 캐시(홈 `/work/.orchestrator/home`)가 대화가 사는 동안 쌓인다. 정리는 쉼 시간·정지 보존 기간(`IDLE_TTL_MINUTES`·`STOPPED_TTL_DAYS`)이 하고, docker 박스의 디스크는 대화 수에 맞춰 키운다.
- agent 프로세스 사용자가 docker 를 부를 수 있어야 한다(소켓 권한, 또는 `docker-host` 의 ssh 키·TLS 인증서). **컨테이너에는 docker 소켓·호스트 경로를 주지 않는다** — 그 대화의 볼륨 하나만 마운트된다. 작업 공간 파일은 `docker run -i`(볼륨 쓰기 한 번짜리 컨테이너)·`docker exec` 의 tar 스트림으로 들고 나고, 그 한 번짜리 컨테이너도 네트워크 없이 읽기 전용 루트로 돈다(`sandbox.md` SBX-I12).
- **이미지는 docker 가 있는 박스에서 받을 수 있어야 한다**(`sh`·`tar`·`find`·`realpath` 가 든 이미지 — 샌드박스 이미지). 닿지 않으면 첫 호출이 오래 걸리다 "샌드박스를 쓸 수 없다" 로 끝난다.
- agent 박스의 임시 디렉토리(`java.io.tmpdir`)에 꺼내는 tar 가 잠깐 놓인다(한 번에 최대 512MB).
- 컨테이너는 **네트워크가 없다** — 이미지는 미리 받아 둔다(없으면 첫 호출이 내려받으려 한다). 하니스(Claude 등)의 사이드카를 컨테이너 안에서 돌리려면 릴레이·모델 제공자에 닿는 길이 필요한데 그 길은 아직 정해지지 않았다(`sandbox.md` 열린 질문).
- 이미지: `ghcr.io/daquv-core/quvi-agent-sandbox`(`quvi-agent/sandbox/`) — 셸·python3(표준 라이브러리)·poppler·LibreOffice(GUI 없음)·`doc2md`. 회사 내부 도구는 없다.

## 8. JVM GC log

`JAVA_GC_LOG_OPTS`(기본 `-Xlog:gc:stdout:time,uptime`; quvi-data `entrypoint.sh`, web-quvi Dockerfile `ENV`) — 기본 켜짐,
GC 당 한 줄이라 "느려진 그 시각에 JVM 이 멈춰 있었나" 에 답하는 상시 신호다. `gc*` 로 넓히지 않는다(부피 폭증).
끄려면 빈 값. WAS 배포는 그 WAS JVM 옵션에 직접 더한다. web-quvi heap 은 `JAVA_MAX_RAM_PERCENTAGE`(75.0; compose 는
`WEB_MAX_RAM_PERCENTAGE`). 나머지 slow 신호는 `docs/spec/observability.md`.

## 9. 배포 후 확인 log

| log | 뜻 |
|---|---|
| `[federation] DuckDB substrate PRAGMA 설정 - temp_directory=...` | 기동 때 한 줄. `temp_directory=(spill 끔)` 이면 in-memory. 연결마다의 적용 실패는 `PRAGMA 미적용` WARN |
| `[federation] DuckDB spill temp_directory 생성 실패` | 쓰기 가능 경로로 override |
| `[federation] 이전 기동의 spill 잔해 회수 ...` | 직전 종료가 비정상 — 반복되면 OOM-kill 의심, §1·§2 |
| `[federation] 동시 Query Scope 상한 - N` | C 바운드 활성(없으면 무제한) |
| `[eval] 채점 spill 경로 미설정 — gold·pred 결과를 힙에 둔다` | 채점 spill 꺼짐 — 큰 결과의 채점이 힙을 그만큼 쓴다(§11) |
| `[eval] 이전 기동의 채점 spill 잔해 회수 ...` | 직전 종료가 비정상 — 반복되면 OOM-kill 의심, §1·§10 |
| 기동 config surface 블록 | 설정 key 가 실제로 먹었는지(`docs/spec/config_binding.md`) |
| web-quvi `Rate limit 초과: ip=...` | 찍힌 ip 가 사람의 주소여야 한다. reverse proxy 주소가 찍히면 그 proxy 가 `WEB_QUVI_TRUSTED_PROXIES`(옛 이름 `WEB_QUVI_LOGIN_RATE_LIMIT_TRUSTED_PROXIES`) 밖이다 — 모두가 한 버킷을 써서 한 사람의 실패가 전원의 로그인을 막는다. proxy 가 기본(loopback·docker 망 172.16/12) 밖 주소로 붙으면 그 proxy 주소만 더한다. 사람이 붙는 대역(사내 LAN 등)은 목록에 넣지 않는다 — 그 대역의 사람이 `X-Forwarded-For` 맨 왼쪽에 공인 주소를 써서 한도와 Audit Log 의 접속 IP 를 직접 고른다 |

비밀 file: 비-root 유저로 `cat ${KEYS_DIR}/db-source/<key file>` → Permission denied 여야 한다. `${KEYS_DIR}`·`.env` 의 볼륨이
암호화돼 있어야 한다(§6 디스크 암호화).

## 10. 채점 비교 spill (`app.eval.compare.*`)

Eval 채점은 gold·pred 결과를 끝까지 대조한다 — 행 수 상한이 없다. 그 행을 힙에 다 두지 않게 하는 장치다.

1. **`QUVI_EVAL_SPILL_DIR` = 켜는 스위치.** 앱에는 기본 경로가 없다(미설정 = 종전처럼 힙). container 는
   Dockerfile `ENV` 가 `/app/eval-spill` 을 선언한다. 호스트·WAR 배포는 `.env`·JVM 옵션으로 넣는다.
   - **디스크-backed 전용 디렉토리.** `/tmp` 등 tmpfs 면 spill 이 RAM 으로 간다. 기동 sweep 은 `quvi-grading-*` 만 지운다.
   - spill 파일은 결과 행 원본(민감 컬럼 값 포함)을 채점마다 새로 만든 키로 암호화해 담는다. 키는 프로세스 메모리에만
     있어 OOM-kill 뒤 sweep 전까지 남은 잔해도 읽을 수 없다 — `QUVI_AT_REST_KEY` 와 무관하고 따로 줄 키가 없다.
2. **`QUVI_EVAL_IN_HEAP_CELLS` (기본 `250000`) — 채점 하나가 힙에 두는 값 칸(행 × 열).** 넘는 행은 디스크로 간다.
   칸 하나가 힙에서 수십 byte 라 기본값은 채점 하나에 수십 MB 다. 동시 채점(동시에 처리 중인 `SubmitEvalAnswer`
   요청 수 — 채점 전용 한도는 없다)마다 따로 쥐므로 **peak ≈ 동시 채점 × 이 값**이다. 정렬이 잠깐 이 값의 1/4 을 더 쓴다. 40000 보다 작게 주면 40000 이다.
3. **`QUVI_EVAL_MAX_SPILL_SIZE` (기본 `5GB`) — 채점 하나의 spill 디스크 상한.** 넘으면 그 케이스만 오류로 끝난다
   (사유: "채점 비교에 쓴 임시 디스크가 상한(…)을 넘어"). **peak 디스크 ≈ 동시 채점 × 이 값.** gold·pred 와 비교 중의
   정렬본이 함께 들어 결과 크기의 몇 배를 쓴다. 빈 값이면 무제한.

## 11. vLLM 서빙 옵션 (모델 쪽 서버 — quring-agent 가 부른다)

quring-agent 는 모델 계열에 맞춰 추론 필드를 싣지만(spec `llm_provider.md` LLM-A8), 생각과 답·도구 호출을 가르는 것은
vLLM 서버다. 서버 옵션이 모델과 어긋나면 요청으로는 고칠 수 없다.

- **`--reasoning-parser`·`--tool-call-parser`·`--enable-auto-tool-choice`** — 모델 카드나 recipes.vllm.ai 의 값.
  어긋나면 생각이 답으로 새거나(content 에 `<think>`), 답 전체가 생각으로 가거나("생각만 있고 content 가 비어 있음"), 도구 호출이 글로 나온다. 예: EXAONE 4.0 을 `deepseek_r1` parser 로 띄우면 추론을 끈 답이 전부
  생각으로 분류된다.
- **추론 모델 + 구조화 출력** — vLLM 은 `response_format` json_schema(tableSelector·label 등)와 `tool_choice`
  required·named(도구 쓰는 노드의 첫 호출 기본값)를 문법 강제 디코딩으로 만든다. `--reasoning-parser` 가 있으면
  생각이 끝난 뒤부터 강제하고, 없으면 첫 토큰부터 강제해 추론이 사라지거나 출력이 깨진다. 추론 모델이면 parser 가
  켜져 있어야 한다(`auto` 는 문법 강제를 쓰지 않는다).
- **`--served-model-name`** — quring-agent 는 이 이름으로 모델 계열을 고른다(spec LLM-A8). 계열을 감추는 이름(`llm` 등)이면
  목록 조회(`/v1/models`)의 `root` 로 한 번 더 보지만, 첫 조회 전 요청과 `root` 가 로컬 경로뿐인 경우는 기본 칸이
  된다. 원 모델 이름(`gpt-oss-120b` 등)을 넣는 것이 가장 확실하다.
- **`--generation-config auto`** (기본값) — 모델의 권장 샘플링을 쓴다. quring-agent 는 temperature 를 아무 층도 정하지 않았고
  모델이 추론하는 요청에서는 temperature 를 싣지 않아 이 값에 맡긴다.
- **`--reasoning-effort-map`** (v0.34+) — 템플릿이 모르는 effort 값을 서버에서 바꾼다. 이름으로 계열을 알 수 없는
  서빙 이름(`--served-model-name llm` 등)일 때 400 을 피하는 마지막 수단이다.
- **`--enable-prompt-tokens-details`** — 응답 usage 에 prefix cache 적중(`cached_tokens`)이 실린다. trace 의
  `cachedInputTokens` 로 멀티턴 캐시가 맞는지 본다.
- **`--max-model-len`** — 입력 + 출력 상한이 이 값을 넘으면 400 이다. 추론 모델은 출력 상한(생각 포함)을 넉넉히 둔다.
