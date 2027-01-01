# 0025. 이중화(다중 인스턴스) VM-로컬 파일 상태 — canonical-in-shared-substrate + 부류별 대응 + 신규 저장소 판정 게이트 — Decision Record

> Date: 2026-06-25
> 영향 도메인: knowledge(I25), predict_timeout(yaja_and_predict_timeout), deployment, system/SERVER_SPEC_BASE

## 1. 맥락 / Context

quvi·engine 은 *프로세스가 하나*라는 전제 위에서 동작해 왔다. App VM ×2 이상으로 이중화하면,
DB 트랜잭션이 지켜주는 정합성과 별개로 **각 VM 의 로컬 디스크/볼륨에 사는 파일
상태**가 인스턴스 간 갈라진다(divergence).

이 ADR 은 그 파일 상태를 전수 조사한 결과와 결정을 소유한다. 조사 기준은
하나 — *"권위(authoritative) 가변 상태가 그 파일에만 있는가?"* 이 단일 축으로 VM-로컬 파일은 네
부류로 갈렸고, **(d) 권위-가변-상태가-VM로컬-파일에만 = 칸이 비어 있음**을 코드로 확인했다.

**(d) 칸 검증.** 후보는 둘이었고 둘 다 (d)가 아니다:
- **EK L1 직접 편집** — mutate 는 in-process `threading.Lock` 로 직렬화되나, 편집의 **권위 기록은
  공유 DB(`quvi_ek_mutate_history`)**에 쌓이고 VM-로컬 DuckDB 는 `seed ⊕ history replay` 캐시일
  뿐이다. stale 사본은 ADR 0021 세대 freshness 가 read 시 수렴 → **(b) 캐시로 강등**.
- **`quvi-workspaces`** — 영속 write 0건(`WorkspaceInitializer` 는 DB→메모리 eager-load 만) → vestigial.

∴ **(d) 칸은 비어 있다 — 그리고 *비워둬야 할 불변식*이다.** "현재 비어 있음"은 코드 사실이지만,
이후 어떤 저장소가 추가돼도 권위 상태가 VM-로컬 파일에만 놓이지 않도록 유지해야 한다(결정 D 의
판정 게이트가 이 유지를 강제한다). 모든 권위 상태는 이미 공유 substrate(현재 공유 DB)에 있고
VM-로컬 파일은 전부 (a) 읽기전용 설정 / (b) 외부 SoT 를 가진 재생성 캐시 / (c) per-인스턴스 임시·IPC
중 하나다.

## 2. 결정 / Decision

VM-로컬 파일을 아래 분류표로 확정하고, **권위 가변 상태를 VM-로컬 파일에 두지 않는다 — 권위는
*공유 substrate*(현재: 공유 DB, 향후 BlobStore = 공유 fs/s3 포함)에 한 벌 두고,
VM-로컬 파일은 거기서 재생성하는 캐시로만 취급한다(canonical-in-shared-substrate)**.

핵심 구분: *재생성 캐시*(DuckDB·모델)를 공유 볼륨에 올리지 않는 것과, *origin SoT* 를 공유 blob
backend(s3/공유NAS)에 두는 것은 모순이 아니다 — **금지 대상은 공유 backend 가 아니라 *VM-로컬
권위*다.** 공유 볼륨 단일본을 *캐시*에 쓰지 않는 이유는 (1) DuckDB single-writer 파일락이 두 VM
동시 write 에서 충돌 (2) SoT 가 이미 공유 substrate 라 중복 (3) air-gap 에 공유 FS 운영 부담.

| 항목 | SoT | 부류 | HA 대응 |
|---|---|---|---|
| engine-models | 공유 DB(`quvi_text_store`) | b 캐시 | VM별 캐시 + bounded staleness (결정 A) |
| engine-ek-duckdb | 공유 substrate (오늘 text_store seed+history; 0029 시 BlobStore) | b 캐시 | 세대 freshness (ADR 0021 재사용) — ⚠️ **2026-08-03 볼륨 소멸**: 부류 b 가 CAS 재설계로 확정되면서 named volume 을 제거했다. 파일은 컨테이너 로컬이고 부재 시 blob 에서 재구체화된다 (ADR [0064](0064-ek-content-addressed-blob-and-derived-duckdb.md)). 부류·HA 대응 자체는 불변 |
| ek-staging | 없음 | c 임시·IPC | sticky 요구 (POST↔WS) (결정 C) |
| quvi-tui | 없음 | c 임시·IPC | sticky 요구 (노드 고정) (결정 C) — ⚠️ **2026-07-27 소멸**: socket TUI 은퇴로 이 볼륨 자체가 없어졌다 (ADR [0062](0062-socket-tui-client-retirement.md)) |
| quvi-workspaces | 없음(미사용) | vestigial | 권위 저장소 아님 (결정 E) |
| domain-assets / keys / SSL | 설정 | a 읽기전용 | 복제 |

**결정 A — `engine-models` cross-VM staleness 를 bounded staleness 로 닫는다.**
모델 binary 의 권위는 공유 DB 에 있고 engine 디스크는 부팅 시 pull 하는 warm cache 다. predict 모델은
야간 재학습(`YajaScheduleDispatcher`)으로 매일 갱신되므로 무제한 staleness(매일 하루치 stale)를
**TTL 로 상한**한다: quvi 의 `@Scheduled`(이중화에서만 켜지는 config 게이트, 기본 10분)가 자기 VM 의
co-located engine 에게 refresh 를 지시하고, engine 은 latest group 의 단조 `group_id` 를 로드된 세대와
대조해 **뒤처졌을 때만** re-pull + `predictor.reload`. predict 는 fail-open 이라 이 지연은 정합성
위반이 아니라 *신선도 지연*이며 TTL 이 그 상한이다.
- **engine 은 자체 타이머를 두지 않는다** — "스케줄링은 quvi 가 주관"(`engine/src/main.py`) 원칙 유지.
- **air-gap floor 임을 명시한다**: 이 메커니즘은 공유 모델 substrate 가 *없을 때*의 바닥이다. 공유
  모델 substrate(s3 등)가 주어지면 모든 VM 이 한 벌을 읽어 staleness 자체가 사라지므로(결정 D 게이트
  Q2 의 whole-file-blob 경로) 본 pull-refresh 가 불필요해진다.
- **버린 접근**: 무제한 manual staleness, quvi→engine reload **fanout**(여러 engine 디스커버리 인프라
  + air-gap 부담), 캐시를 공유 볼륨(NFS)에 두기.

**결정 C — affinity 요구 경계.** `ek-staging`·`quvi-tui` 는 per-인스턴스 IPC 라 sticky 를 **요구**한다
(첨부 POST 와 후속 WS 실행이 같은 VM 에 닿아야 handle→경로 매핑이 풀린다). 구조화 EK 편집은 sticky 를
**요구하지 않는다**(ADR 0021 freshness 가 수렴 — 도메인 sticky 는 성능 최적화). SERVER_SPEC_BASE 의
user-sticky 와 정렬(domain-sticky ⊇ user-sticky).

> ⚠️ **2026-07-27 부분 소멸 — ADR [0062](0062-socket-tui-client-retirement.md).** 결정 C 의 두 항목 중
> `quvi-tui` 소켓이 socket TUI client 은퇴로 사라졌다. 경계 자체는 유효하지만 **sticky 를 요구하는
> 항목은 이제 `ek-staging` 하나뿐**이며, 이는 첨부 POST↔WS 라 user-sticky 로 이미 덮인다 — 즉 결정 C 가
> 별도로 요구하는 *노드 고정*은 더 이상 없다.

**결정 D — 신규 저장소 판정 게이트 (forward invariant).**
본 ADR 의 원칙은 *저장 매체가 DB 라는 것*이 아니라 *권위가 공유 substrate 에 있고 VM-로컬이 아니라는
것*이다. 따라서 분류표는 *예제*이며, **새 저장소(fs/s3, 외부 원본 등)는
ADR 을 고치지 않고 아래 게이트로 자가 분류**한다. 이 게이트가 (d) 공집합을 *유지*한다:

1. **권위 판정** — 이 저장소가 권위 가변 상태(잃으면 손실 + 재생성 불가)를 드나?
   - 아니오 → 읽기전용 설정 = (a) 복제 / 공유 SoT 에서 재생성 가능 = (b) VM-로컬 캐시+rebuild
     (staleness 있으면 freshness/pull = ADR 0021·결정 A 패턴) / ephemeral·IPC = (c) sticky+purge.
   - 예 → **VM-로컬 금지, 반드시 공유 substrate 에.** ↓ 2.
2. **접근 패턴 적합성** — 공유해야 할 때 파일 성격이:
   - *whole-file blob*(불투명·read-mostly: origin 바이트, 모델 binary) → 공유 DB / S3 / 공유NAS 모두 OK.
   - *라이브 single-writer DB 파일*(DuckDB류) → S3·공유볼륨 **불가**(파일락 없음). 권위를 *분리*: seed 는
     공유 blob/DB 에, 파일은 VM-로컬 캐시+rebuild (= engine-ek-duckdb 가 하는 방식).
   - *IPC / 메모리 결합 handle* → 바이트만 공유로는 안 풀림. 결합(registry)을 DB 로 빼거나 sticky 요구.
3. **air-gap floor** — 새 공유처(S3 등)가 air-gap 에서 없을 수 있으면, 공유 DB / 공유NAS 로 떨어지는
   fallback 이 있어야 한다("textstore floor, fs/s3 optional" 패턴).
4. **0021 seed 보존** — 그 저장소가 EK origin/seed 면, ADR 0021 재구체화가 seed 를 읽으므로 HA 에서
   *공유*되어야 한다(0021-seed coupling). `fs`-direct-to-local-dir 은
   **단일 VM 전용이며 HA 금지** — 채택 시 origin SoT 를 VM-로컬 권위 파일로 만들어 *새 (d) 부류를
   신설*하고 0021 seed read 를 깬다.

origin substrate 결정도 같은 HA invariant 를 이미 기록했고, 본 ADR 의 게이트와 상호 일치한다.
캐시가 있는 외부 원본의 편입에서 *복제가 일어나는 경우*에 그 사본은 동일 게이트(공유-in-HA
+ 명시 refresh/TTL)를 상속한다.

**결정 E — `quvi-workspaces` 볼륨은 권위 저장소가 아니다(vestigial).** 영속 write 0건. 볼륨 마운트의
물리적 제거는 본 ADR 범위 밖(별도 변경) — 본 ADR 은 "권위 저장소 아님" 판정까지만 소유.

**결정 F — 분류는 active/active·active/standby 두 모드에 불변.** SoT·부류 분류는 배포 모드와 무관
(권위가 공유 substrate 라는 사실이 모드에 안 기댐). 모드가 바꾸는 건 *divergence 가 언제 드러나는가*
이며, 각 메커니즘(freshness/bounded-staleness/sticky)이 두 모드를 모두 덮는다. "두 모드
모두 지원" 제약 충족.

## 3. 근거 / Why

canonical-in-shared-substrate 가 정당한 이유: 공유 substrate 가 이미 모든 권위 상태의 SoT 이므로
VM-로컬 파일을 캐시로 재생성하는 비용 < 공유 FS 의 운영·락 비용이고, air-gap 은 상시 공유 인프라
추가를 더 무겁게 만든다. (d) 칸이 비어 있다는 사실 자체가 이 원칙이 이미 시스템에 박혀 있었음을
보인다 — 본 ADR 은 그것을 *명문화*하고(척추 = `knowledge.md` I25), 게이트로 *미래에도 유지*한다.

원칙을 "DB"가 아니라 "공유 substrate"로 둔 이유: origin 을 BlobStore(fs/s3)로 빼면 SoT 가
DB 밖으로 이동한다. "in-DB"로 못박으면 그 순간 틀린 말이 되고, BlobStore=공유 fs/s3 라는 합법 옵션을
미리 부정한다. 진짜 불변식은 매체가 아니라 *공유 vs VM-로컬*이다.

접근 패턴 축(게이트 Q2)을 둔 이유: "권위는 공유로"만 적으면 누군가 라이브 `.duckdb` 파일을 S3 에 올려
파일락 부재로 깨뜨린다. *통짜 blob 은 어디든 공유 가능, 라이브 DB 파일은 분해(seed 공유+파일 로컬)*
라는 구분이 그 오용을 차단한다.

결정 A 가 bounded staleness 인 이유는 갱신 빈도의 양면성이다: 매일 재학습이라 무제한 staleness 는
기각되나, 하루 1회 cadence 라 매분 push(fanout 인프라)·공유볼륨은 과하다 — 같은 pull 채널 위 세대
비교 10분 poll 이 최소 비용의 중간점이다(EK freshness 와 동형, predict 가 hot-path 라 serve-time 대신
스케줄러 poll).

## 4. 함의 / Consequences

각 spec 은 자기 invariant 를 자기 본문에 정착시키고 여기서는 cross-reference 로 묶는다(실제 본문 반영은
후속 변경).
- **`knowledge.md` I25 / ADR 0021** — 구조화 EK 세대 freshness, 그리고 "canonical 은 공유,
  VM-로컬은 cache" 척추. 본 ADR 의 등뼈이며, 게이트는 이 invariant 의 VM-로컬-파일 적용이다. 재논증
  없이 재사용.
- **`knowledge.md`(origin substrate)** — origin substrate 가 *pluggable·self-describing* 이어도
  HA invariant(공유-in-HA, fs-direct-local 금지)는 유지.
  **HA invariant 는 본 ADR 게이트에 단일 정의하고, origin substrate·외부 원천 편입을 결정하는 ADR 은
  이를 *참조*한다(재유도 금지)**.
- **`yaja_and_predict_timeout.md`** — 모델 캐시 정합 invariant(권위=공유 substrate, engine=warm cache,
  bounded staleness via version-aware re-bootstrap, air-gap floor). 결정 A 의 spec home.
- **`system/SERVER_SPEC_BASE.md`** — class c(ek-staging/tui) sticky 요구를 기존 affinity 노트에 정렬.

결정 A 구현(engine version-aware re-bootstrap, quvi refresh 스케줄러+config)은 별도 구현 변경에서
수행한다(ADR = 결정, 구현 = 코드/PR).

## 5. 의도된 비대칭 / 예외

yaja **메타데이터**는 디스크가 아니라 engine 메모리에만 적재된다(`predictor.set_metadata`) — 볼륨조차
없이 VM 마다 재pull. 코드만 보면 "왜 모델은 디스크, 메타는 메모리?"가 비대칭으로 보이나, 둘 다 공유
substrate 가 SoT 인 재생성 캐시라는 점에서 동일하다. (d) 칸이 비어 있는 것 자체가 의도된 산물이다.

## Appendix

### Changelog
- **2026-08-03** — 볼륨 표의 `engine-ek-duckdb` 행에 소멸 표시(ADR 0064). 결정 A·D·E 는 불변 —
  오히려 "VM-로컬 권위 금지 / 파일은 캐시" 원칙이 볼륨 제거로 실물에서 관철된 사례다.
- **2026-06-24** — 신규 작성. VM-로컬 파일 상태 전수 조사의 결정 기록. 결정 A·C·E·F. EK freshness 는 ADR 0021 재사용.
- **2026-06-25** — 미래 저장소 대응 보강: 원칙을 canonical-in-DB →
  **canonical-in-shared-substrate** 로 일반화, "공유볼륨 금지"를 **VM-로컬 권위 금지**로 교정(캐시 vs
  SoT 분리), **결정 D 신규**(신규 저장소 판정 게이트 — 권위→접근패턴→air-gap floor→0021 seed), (d)
  공집합을 *유지 불변식*으로 reframe. engine-ek-duckdb SoT 셀을 공유 substrate 로 일반화. 결정 A 에
  air-gap floor 명시. 척추 좌표를 `knowledge.md` I25 로 정정(직전 stale 인용 교정).
