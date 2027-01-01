# 0026. 외부 live-mirror origin 편입 — quvi 밖 원천을 read-only 파생 cache 로 받는다 — Decision Record

> Date: 2026-06-25
> 영향 도메인: knowledge.md (I27·§4.3), deployment.md, adr/0035-google-oauth-token-broker (인증≠ACL)

## 1. 맥락 / Context

External Knowledge(EK)는 운영자/사용자가 올린 외부 자료를 받아 그 raw 본문(origin)을 **quvi 내부에 복사 보관**
하는 것을 전제로 한다(구조화면 추가로 engine DuckDB 에 적재 — spec I17). 그런데 q-play 류 외부 원본
(Google Sheet 등)은 **Google 이 진실원천이고 계속 편집된다.** quvi 로 한 벌 복사하는 순간 — (a) 원천이
비동기로 바뀌면 사본이 조용히 stale, (b) native 구조·권한(ACL)이 텍스트로 납작화, (c) 권한 회수된 문서가
사본에 남아 누출. 그래서 이런 "살아있는 외부 자료"는 기존 EK form 에 못 들어와 별도 위키 에이전트로 quvi
밖에 쪼개져 있었다.

이 PR 은 수직 슬라이스(첫 어댑터 = Google Sheet)를 코드로 적용했다 — `OriginSource` seam,
3-gate lazy-pull `GoogleSheetSyncService`, 질의(ExecuteSql) + 정기 스케줄러(Assayer) 양쪽 트리거,
fail-closed 컬럼 가드, 연결 단위 자격증명, BlobStore 스냅샷. 본 ADR 은 그 위에서 결정
A·B·C·D 를 한 장으로 결정화한다.

## 2. 결정 / Decision

외부에 사는 원천을 EK origin 의 **새 종류(`sourceType`; read-only live-mirror)**로 받는다. 첫 어댑터가
Google Sheet(`GOOGLE_SHEET`)다.

- **편입 표면(결정 D)**: origin 은 `OriginSource`(probe=변경감지 / fetch=읽기) seam 으로 편입된다. 업로드
  origin 과 외부 live-mirror origin 이 같은 seam 을 통과 → 새 원천(Notion·Jira)은 **어댑터 1개 추가**로
  끝난다. 가져온 2D rows 는 기존 구조화 ingest 입구(CSV→DuckDB drop&recreate)로 흘러 **engine 은 무변경**.
- **저장 모델(결정 B)**: canonical = 외부 원천(live). quvi 는 *파생 재생성 cache*(DuckDB, I17 과 동형) +
  raw 스냅샷(I26 blob substrate, 재구체화 seed)만 보유. digest = 컬럼 카탈로그(I19). 결정 B 의
  *"raw 복사 + 명시 refresh(만료·갱신 cache)"* framing.
- **동기화(결정 B·C)**: `ensureFresh` 단일 훅의 3-gate lazy-pull — ① version(외부 revision; Google=Drive
  `files.version`) → ② content checksum → ③ schema(컬럼). **데이터 읽기 경로(ExecuteSql)와 정기 배치
  (Assayer, I8 의 주기 감지를 외부 원천까지 확장) 양쪽**에서 호출, TTL throttle. 컬럼 동일 → DuckDB
  drop&recreate + 스냅샷 재기록, **hot path 에 LLM 0**(Alchemist 는 등록 1회·escalation 해소 시에만).
  컬럼 변경 → **fail-closed**(옛 cache 유지 + escalation). **stale-while-revalidate**: refresh 실패가
  유효 cache 위 쿼리를 죽이지 않는다.
- **복사 경계(결정 A)**: 원천이 닿으면 live-mirror(=제자리·파생 cache)가 기본, **air-gap 등 미도달이면
  등록이 깔끔히 실패** → 운영상 *수동 업로드 origin* 으로 대체(deployment.md). 경계는 배포-조건부.
- **drill-down(결정 C)**: GetOrigin 은 **최신화된 캐시 스냅샷**을 반환한다(외부 핸들 아님). 신선도는
  ExecuteSql + 스케줄러가 유지하고, drill-down 자체는 refresh 를 트리거하지 않는다(이해용·중복).
- **인증 ≠ ACL**: 자격증명은 연결(별개 객체) 단위, origin ACL 은 dbConnection 도메인 격리를 그대로 따른다.

**버린 접근**: (a) federate-제자리읽기(매 질의 외부 fetch) — latency·air-gap 비호환 + hot path 에 외부 호출/
LLM 위험. (b) raw 무복사 파생-only + webhook CDC(changes.watch) — 실시간 push 는 범위 밖·복잡도, lazy-pull
+ 주기 배치로 충분. (c) drill-down 외부 핸들(Drive 링크/ID) 반환 — 식별 모델(I14) 확장 부담 + air-gap 비호환,
캐시 스냅샷이면 둘 다 회피. (d) live-mirror 사용자 직접 편집/promote(I24) — 외부-canonical 과 충돌(다음 갱신이
편집을 silent 하게 덮음). (e) write-back(EK 편집 → 원천 반영) — I7 의 non-goal, 쓰기 scope 가 readonly
보안 전제를 뒤집음.

## 3. 근거 / Why

- **hot path 에 LLM 0.** canonical 을 원천에 두고 quvi 는 파생 cache 만 갱신하므로, 질의 시 갱신되는 건
  데이터(DuckDB)뿐이고 digest(컬럼 설명)는 그대로다 — I17/I19 의 비용 모델(결정적 변환 + 카탈로그)을 그대로
  재사용한다. Alchemist(LLM)는 등록 1회·escalation 해소 시에만.
- **fail-closed 가 silent schema drift 를 차단.** 컬럼이 밀리거나 바뀌면 옛 digest 설명과 어긋나 agent SQL·
  저장 리포트가 깨진다. 그래서 데이터 변경은 흡수하되 schema 변경만 사람에게 올린다 — 기존 promoted-origin
  재적재 거부 가드의 트리거를 "schema 변경" 까지 넓힌 것.
- **정기 스케줄러가 "질의 없는 시트"의 변경도 잡는다.** 질의 경로(ExecuteSql)만으론 등록만 하고 한 번도
  질의 안 한 시트의 변경을 영영 못 잡는다(spec I8 의 주기 감지 보증이 live-mirror 에 깨짐). Assayer 가 외부
  version 을 주기적으로 probe 해 이 구멍을 막는다 — 같은 `ensureFresh` 훅을 재사용.
- **seam(probe/fetch)이 최소 산출물.** 추상화 1개가 이후 어떤 원천도 어댑터 1개로 받게 한다 — 기존 업로드
  origin 도 같은 seam 에 수용(UPLOAD: probe=없음, fetch=blob/text_store)해 전면 리팩터링을 피한다.

## 4. 함의 / Consequences

- **`knowledge.md`** — I27 신설(외부 live-mirror origin: canonical=원천 / DuckDB=파생 cache /
  OriginSource seam / 3-gate lazy-pull + 정기 스케줄러 / 컬럼변경 fail-closed / stale-while-revalidate /
  인증≠ACL / 편집·write-back 비대상). §4.3 GetOrigin 에 live-mirror drill-down=캐시 스냅샷 절. 이 spec 이 정본.
- **`deployment.md`** — 공유 OAuth 앱 운영 전제·air-gap 수동 업로드 경로는 이미 존재(이 PR 앞선 슬라이스).
- **`adr/0035-google-oauth-token-broker`** — 인증 토큰 교환 중앙화는 그 ADR 이 소유. 본 ADR 은 "인증 ≠ ACL"
  분리만 정착하고 토큰 획득 메커니즘은 다루지 않는다.

## 5. 의도된 비대칭 / 예외

- **외부 live-mirror origin 은 read-only(I7) + 사용자 직접 편집/promote(I24) 비대상.** 구조화 업로드 EK 는
  L1 편집 쓰기 도메인을 갖지만(I24), live-mirror 는 외부가 canonical 이라 편집을 받으면 다음 갱신이 덮어
  무의미·위험하다. 코드만 보면 "왜 같은 구조화 테이블인데 하나는 편집되고 하나는 안 되나" 로 보이지만 의도된
  분리다.
- **drill-down 이 같은 origin 인데 종류별로 신선도 모델이 다르다.** 업로드 origin 의 GetOrigin 은 정적 원문을,
  live-mirror 는 *주기·질의로 갱신되는 캐시 스냅샷* 을 반환한다 — 전자는 원천이 없어 quvi 가 canonical 을
  떠안고, 후자는 원천이 살아 있어 cache 이기 때문이다(I27).

## Appendix

### Changelog
- **2026-06-25** — 신규 작성. 결정 A·B·C·D 를 한 장으로 결정화. 코드(OriginSource seam·
  3-gate `GoogleSheetSyncService`·정기 스케줄러·fail-closed 가드·연결 단위 자격증명·BlobStore 스냅샷)는 이 PR
  의 앞선 슬라이스에서 이미 적용, 본 ADR 은 그 결정의 결정화·근거 기록.
