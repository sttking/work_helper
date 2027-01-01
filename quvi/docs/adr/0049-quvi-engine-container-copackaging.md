# 0049. quvi·engine 런타임 단일 컨테이너 co-packaging — Decision Record

> Date: 2026-07-17
> 영향 도메인: system(SERVER_SPEC_BASE), deployment, architecture. 인접: ADR 0003(소스 축)·0047/0021(SeaweedFS — 무영향 확인).

## 1. 맥락 / Context

"quvi(JVM)와 engine(Python)을 한 *런타임* 컨테이너로 합칠지"가 열린 질문이었다. 당시 분석 lean 은
**별개 유지**였다 — 근거는 (a) 공유 cgroup 의 OOM-kill 오귀속(engine 메모리 스파이크가 커널 oom_score 최대인
8G JVM 을 죽인다), (b) 복구 granularity(싼 engine 크래시가 비싼 quvi cold start 를 강제), (c) "격리 때문에
생긴 복잡성"의 오귀속. 단 그 lean 은 "아키텍트 확정이 아니라 분석 잠정판단, 공격 환영"으로 열려 있었다.

이후 두 입력이 부등호를 뒤집었다:

- **운영 맥락.** 컨테이너를 받아 **고객사가 스스로 배포**하는 경우가 많고, quvi·engine 은 늘 같이 서빙·같이
  버전 관리된다. 고객이 "왜 컨테이너가 2개냐"를 물었다 — 자가배포 주체가 런타임에서 babysit 할 **유닛 수**가
  실 pain 이다(아티팩트 skew 가 아니라 *런타임 운영 표면*).
- **결정적 사실.** **engine 은 자기 버전이 없다** — quvi pom 버전을 따라간다(ADR 0003 subtree, 단일 commit
  lockstep). 즉 이 배포 seam 을 사이에 두고 *독립적으로 변할 수 있는 게 하나도 없다*.

## 2. 결정 / Decision

**quvi 와 engine 을 한 런타임 컨테이너로 co-package 한다** — supervisor(supervisord/s6)로 Spring Boot(quvi)
+ uvicorn(engine) 두 프로세스를 동거시킨다. 소스는 이미 한 이미지 빌드에 inline(ADR 0003 subtree)이므로
*런타임 유닛만* 합친다.

**합치지 않는 것(의도된 경계):**
- **weed(SeaweedFS)는 별도 싱글턴 컨테이너 유지.** durable store 라 cardinality 가 다르다(전 VM 공유 ×1 vs
  per-VM). §5·ADR [[0047-model-artifact-off-db-object-store-seaweedfs]].
- **web_quvi 는 별도 컨테이너 유지.** 독립 변화 축이 살아있다(§3 표).

**버린 접근:**
- A(현행 유지, 별개 컨테이너) — 당시 lean 이었으나 §3 에서 부등호가 뒤집혔다.
- B(digest 핀 + 단일 tarball, *안 합치고* skew·air-gap 이득만 회수) — merge 가 그 이득(버전 skew 구조적 불가,
  air-gap `docker save` 단일 tarball)을 **직접 포함**하므로 흡수된다. 별도 조치 불요.

## 3. 근거 / Why

**원리: 배포 경계는 두 측이 *독립적으로 변할 수 있는 축*이 하나라도 있을 때만 정당하다.** 컴포넌트를 따로
배포 가능한 유닛으로 두는 canonical 한 이유가 독립 릴리즈·버전·스케일·소비자다. 이 렌즈로 engine 과 (반례로)
web_quvi 를 재면:

| 독립 변화 축 | engine | web_quvi |
|---|---|---|
| **버전** | ❌ quvi pom 종속(자기 버전 없음) | ❌ co-versioned |
| **소비자** | ❌ quvi 단독 client | ✅ 브라우저 · 고객 포털 |
| **스케일** | ❌ per-VM, 싸서 복제 | ✅ web/세션·WS tier 독립 |
| **optionality/토폴로지** | ❌ 없으면 quvi 무용, 임베드 불가 | ✅ 단독 앱 / 플러그인 임베드 / 생략 |
| **판정** | **0축 → 경계 incidental** | **3축 생존 → 경계 정당** |

engine 은 4축 전부 붕괴한다 → 그 배포 seam 은 *유용한 구성을 못 만들고 mismatch(deploy skew)만 만들 수 있다*
("engine-vX + quvi-vY"는 engine 에 vX 라는 게 없어 존재 불가). 즉 그것은 배포 경계가 아니라 **자가배포 고객에게
노출된 구현 디테일(polyglot)**이다. 그 seam 이 사주는 유일한 실익은 cgroup 격리 하나뿐이고, 그건 in-process 로
회수 가능하다(아래).

**부등호가 뒤집힌 지점.** 당시 lean(별개)은 seam 이 격리 말고도 아키텍처적 값어치가 있다는 *암묵 가정*에
기댔다. engine 의 독립 변화 축이 0 임이 확정되자 남는 계산은 "격리 하나 vs 자가배포 고객이 지는 incidental
운영 표면"으로 좁혀지고, 격리가 회수 가능한 이상 부등호가 merge 로 넘어간다. 운영 비용을 지는 주체(고객)의
단일-유닛 선호는 이 near-neutral 판정을 tip 하는 **정당한 무게**다 — authority 가 아니라 corroboration 으로.

**격리 회수(비용 정직).** 합쳐서 잃는 건 cgroup 격리 하나. 완화:
- JVM 에 **`oom_score_adj` 음수** → 메모리 압력 시 커널이 engine 을 먼저 죽인다(범인이 죽고 JVM 생존).
  engine 은 stateless 라 싸게 부활.
- **supervisord per-program autorestart** → engine 크래시는 engine 만 재시작, quvi cold start 를 강제하지
  않는다(복구 granularity 회수 — 우려 (b) 무력화).
- **잔여(수용):** 단일 VM baseline 은 L/B 가 없어 container-level 사망(배포·PID1/supervisor 사망·노드)이
  outage 창이다. 이중화는 L/B 가 흡수한다(§5 비대칭).

**web_quvi 반례를 명시 처리하는 이유.** "같은 co-versioning 인데 왜 engine 은 합치고 web_quvi 는 안 합치나"는
미래 리뷰어의 필연적 질문이다. 답: **co-versioning 은 4축 중 1축일 뿐, merge 는 전 축 붕괴를 요구한다**(위 표).
web_quvi 는 소비자·스케일·optionality 3축이 살아있어 경계가 정당하다. 더 깊게는 의존 방향·역할이 정반대다 —
**web_quvi = quvi 의 *upstream 선택적 client***(`web_quvi → quvi` via QuviApiClient; 고객이 임베드/교체/생략),
**engine = quvi 의 *downstream 사설 subprocess***(`quvi → engine`; 내부·필수). client 는 정의상 교체·임베드·
생략·독립 스케일 가능하고 subprocess 는 아니다.

**cardinality — weed 가 분리인 이유(engine 과 다른 근거).** weed 는 durable store 라 전 VM 이 공유하는 **싱글턴
(×1)**이고 engine 은 **per-VM(×N)**이다. 개수가 다른 둘은 한 컨테이너에 못 든다(HA 에서 weed 를 VM 마다 두면
store 가 갈려 divergence 부활). engine 을 weed 처럼 싱글턴화하면 전 quvi 의 SPOF 가 된다 — engine 은 stateless
라 복제(per-VM)가 곧 가용성인데 그 복제성을 버리는 것. 그래서 **싸게 복제 가능한 것은 복제(engine per-VM),
반드시 권위적인 것만 중앙화(weed 싱글턴)** — 상세 ADR 0047·0021.

**소스 축 vs 런타임 축(ADR 0003 과의 구분).** ADR 0003(subtree)은 *소스* lockstep 을 닫으며 engine 을 "quvi
Docker 이미지 빌드의 일부"로 적었고, 이 문구가 co-packaging 물음을 반복 유발해왔다(이 ADR 의 발단). 본 ADR 은
*런타임* 축을 닫는다. 두 축은 별개다 — 소스는 subtree 로 한 commit, 런타임은 이제 한 컨테이너. **polyglot 이라
same-process 는 여전히 불가**하므로 co-packaging 의 최대치는 "2 프로세스 over localhost HTTP"이고, quvi↔engine
HTTP 계약·`@Tag("engine")` boundary test 는 병합 후에도 그대로 남는다(제거 대상 아님).

## 4. 함의 / Consequences

- **`system/SERVER_SPEC_BASE.md` §1** — App VM 안에서 quvi·engine 이 *같은 런타임 컨테이너*(supervisor
  2-process)로 실행됨을 명시(반영 완료). per-VM cardinality·HA 추론·메모리 산정 공식은 **불변**(VM 총량 동일,
  cgroup 만 병합).
- **ADR [[0003-engine-subtree]]** — 소스-vs-런타임 축 구분 note 추가(그 문구가 반복 유발원이므로): 소스=subtree
  (0003), 런타임=단일 컨테이너(본 ADR). (반영 완료.)
- **`deployment.md`** — 런타임 토폴로지(engine 별도 이미지 → quvi 이미지에 co-package) + supervisor·
  `oom_score_adj`·기동순서 운영 note. **후속 구현 PR 에서 갱신.**
- **`architecture.md`** — 토폴로지 표(engine `ghcr.io/daquv-core/engine` 별도 컨테이너 → quvi 이미지 내
  supervised 프로세스) + 컴포넌트 지도 갱신. **후속 구현 PR.**
- **ADR [[0047-model-artifact-off-db-object-store-seaweedfs]]·[[0021-ek-scale-out-coherence]]** — **무영향.**
  engine 은 병합돼도 per-VM 이라 EK freshness·store 레지스트리·모델 pull 논리 불변. 공유 store(SeaweedFS)의
  weed 싱글턴을 **별도 서비스로 두는 배포 토폴로지도 그대로**(0047) — 전 VM 공유 store 라 engine co-package
  대상이 아니다.
- **구현(컨테이너 패키징 — 2026-07-17 반영)** — 단일 `quvi/Dockerfile`(Python 3.12 베이스 + temurin
  17-jre 복사 + engine 의존성 + supervisor), `quvi/supervisord.conf`(2-process: engine priority 먼저 +
  per-program autorestart + SIGTERM 전파), `docker-compose.yml` 에서 `engine` 서비스 제거(quvi 컨테이너가
  두 프로세스, engine env/volume 흡수, 합산 limit 9G/3cpu). **engine 연결 loopback 화는 코드 URL 변경이
  아니라 `extra_hosts: "engine:127.0.0.1"`** 로 — quvi 코드·DB 의 `quvi_engine_url='http://engine:8099'`
  (per-user fail-loud 경로 포함)을 **무변경으로 재사용**해 기존 배포 호환(코드 default 를 바꾸면 DB 저장값이
  fail-loud 로 깨져 전 배포 갱신 필요). **`oom_score_adj` 는 JVM 음수(CAP_SYS_RESOURCE 필요) 대신 engine
  프로세스에 +1000**(자기 상향은 cap 불요) — 효과는 "engine 이 먼저 죽는다"로 동일. engine 단독
  이미지(`engine/Dockerfile`)는 `@Tag("engine")` engine-it 테스트용으로 유지. `PREDICT_MODELS_DIR`·
  `DUCKDB_DATA_DIR` 는 engine src 격리(`/app/engine/`) 때문에 절대경로로 pin. **잔여 후속**: `deployment.md`·
  `architecture.md` 토폴로지 갱신, build.sh 최종 검증.

## 5. 의도된 비대칭 / 예외

- **engine 합침 vs web_quvi·weed 분리** — 셋 다 quvi 와 co-versioned(또는 밀접)이지만 결론이 갈린다. 기준은
  co-versioning 이 아니라 **독립 변화 축 전 붕괴 여부**(§3): engine 0축(합침), web_quvi 3축 생존(분리), weed
  cardinality 상이(분리). 코드/토폴로지만 보면 비일관해 보이지만 원리 하나로 갈린다.
- **소스=한 commit, 런타임=한 컨테이너지만 프로세스는 둘** — polyglot 이라 same-process 불가. HTTP seam·
  boundary test 는 병합 후에도 잔존.
- **단일 VM 은 격리 잔여 리스크 수용** — L/B 가 없어 container 사망 = outage 창. 이중화는 L/B 가 흡수하므로
  격리 손실이 (a) OOM 방향으로 좁아진다(그마저 `oom_score_adj` 가 완화).

## Appendix

### Changelog
- **2026-07-17** — 신규. merge 방향 채택(당시 lean 반전). 원리(배포 경계=독립 변화 축)·
  비용 정직(격리→`oom_score_adj`+supervisord)·web_quvi 반례 명시·weed cardinality·소스vs런타임 축 정착.
