# 0008. daqode — PoC inspiration 흡수 (runtime 이식이 아님) — Decision Record

> ⚠️ **Partially superseded by ADR [`0062`](0062-socket-tui-client-retirement.md)** (2026-07-27) — Phase B 의 native client UX 결정이 대체된다(socket TUI client 축 은퇴). 흡수된 UX 패턴 자체(picker·자동완성·confirm·mode 순환)는 브라우저 콘솔로 승계되어 유효하다 — 사라지는 것은 그 패턴의 *터미널 client 판본* 뿐이다.
> Date: 2026-05-23
> 영향 도메인: `tui.md` (TUI UX 패턴 + mode 시스템), `quvibot.md` (log monitoring 도구)

## 1. 맥락 / Context

daqode 는 quvi / web-quvi 의 **로그 모니터링 agent 의 PoC** 였다. quvi 가 고객사에 납품된
후 사내 인원이 현장에서 컨테이너·로그·소스를 한 흐름으로 디버깅하는 시나리오를 검증한
별도 프로젝트로, host filesystem 직접 접근 / multi-LLM 환경 fallback / BusyBox 호환 같은 PoC
환경 가정 위에 설계됐다. quvi 본체와 별 product 가 아니라 *quvi 내장 운영 기능의 prototype*
이었다.

흡수를 시작할 때의 직전 framing 은 **over-absorption** 이었다: "daqode 를 quvi 의 sub-mode 로
흡수, runtime Java 코드를 `com.daquv.quvi.daqode.*` 로 이식, daqode 의 PermissionMode 3 단계 +
BashSafeList 채택, `/mode daqode` 슬래시 도입." 이 framing 으로 진행하면 daqode 의 PoC 환경
가정 (임의 shell / file write / raw SQL / 자유 path 탐색) 이 quvi 의 도구 surface 로 그대로
끌려들어온다.

quvi 의 도메인 도구 spectrum 을 다시 보니 그 가정들이 quvi 에 맞지 않았다 — quvi 는 모든
admin write 를 자체 도메인 도구로 처리하는 **closed system** 이라, 임의 shell / file write /
raw SQL 이 들어갈 자리 자체가 없었다.

## 2. 결정 / Decision

흡수의 본질을 **inspiration** 으로 재정의한다 (2026-05-23 reframe):

- **UX 컴포넌트 패턴** 과 **log monitoring 도구의 의도** 만 차용하고, quvi 가 같은 의도를
  *자체 설계* 로 새로 작성한다. daqode 의 Java 클래스를 quvi sub-package 로 이식하지 않는다.
- 다음은 **명시 거부**한다:
  - daqode runtime 코드의 quvi sub-package 이식.
  - daqode 의 위험 tool 영역 (`BASH` / `POWERSHELL`, `EDIT_FILE` / `WRITE_FILE`,
    `SQL_CONNECT` / `SQL_SELECT`, `SEARCH_GLOB` / `READ_DIRECTORY` 자유 탐색).
  - PermissionMode 3 단계 (read-only / workspace-write / danger-full-access) model.
  - `/mode daqode` 같은 daqode 전용 mode.
  - PoC self-evolution 인프라 (benchmark / auto_evolve / Evolution Agent / 모델별 prompt
    디렉토리) 와 별 process·config (`daqode.env` / 자체 `application.yml` / 자체
    `docker-compose.yml`) — archive (reference 보존), runtime 흡수 0.

실행은 3 phase 로 완료됐다:
- **Phase A** (TUI UX): quvi tui client 에 ConfirmPrompter / ListPicker / SlashCompleter /
  SlashRegistry / StatusLine 를 *독립 작성*. wire protocol (Unix Socket + WebSocket) 로 daqode
  보다 발전.
- **Phase B** (log monitoring): config-bounded log source 패턴으로 log 도구 신규 설계 —
  file-system-walking 대신 사전 등록된 logical name + transport 모델.
- **Phase C** (2026-05-26): daqode submodule 제거 (`git rm daqode`, `.gitmodules` entry 삭제).

## 3. 근거 / Why

방향 전환의 부등호를 뒤집은 요인:

- **quvi 는 closed system.** 모든 admin write 가 자체 도메인 도구 (editPrompt / editToolSchema
  / mergeBranch / log 도구 등) 로 가능하다. 임의 shell / file write / raw SQL 이 들어가면 quvi
  의 invariant — branch 격리, service layer single owner, audit clarity — 가 약화된다. daqode 가
  위험 tool 을 가졌던 건 *납품 패키지를 분석* 하는 PoC 시나리오 때문이고, quvi 의 admin 운영
  시나리오는 자체 도메인 안에서 닫혀 있다.
- **보안 model 의 복잡도는 위험 영역의 spectrum 에 비례해야 한다.** quvi 의 위험 영역이 좁고
  명시적 (특정 op — mergeBranch 같은) 이라 op-level interactive confirm 으로 등가 안전.
  PermissionMode 3 단계는 위험 spectrum 이 존재할 때만 의미 — quvi 에선 over-engineering 이고
  매 도구 호출의 mode check overhead + 운영자 mode 인지 부담만 추가한다.
- **자유 file path 탐색은 quvi 에 부적합.** 잘못된 path 로 sensitive 파일 read 위험, 컨테이너
  /환경별 log path drift, agent 의 *path 발견* 반복으로 인한 context blowup — 사전 등록된 log
  source 의 logical name 호출이 안전·이식성·ergonomics 모두 우수 (`quvibot.md` I7 의 직접 결과).
- **inspiration absorption 의 정신** — design 의 가치는 가져오되 구현은 새 환경 (quvi 의
  deployment·도메인·보안 invariant) 에 맞게 재작성한다. wholesale 이식은 PoC 환경 가정을 product
  로 끌고 온다.

## 4. 함의 / Consequences

각 spec 은 자기 invariant 를 자기 본문에 정착시키고, 결정 맥락은 본 ADR 로 cross-reference 한다.

- **`tui.md`** — Phase A UX 패턴 (picker / prompt / progress callback / slash completion) 은
  daqode inspiration 의 자체 작성 결과로 §4 contract 에 정착. TUI 의 mode 시스템은 §3 **I7** 가
  소유한다 — TUI 는 도메인별 복수 mode (QuviBot / Gold Digger / Alchemist, Shift+Tab 순환) 를
  호스팅하며, *daqode 전용 mode 는 추가하지 않는다* (로그 분석 의도는 QuviBot 에 흡수).
- **`quvibot.md`** — Phase B log monitoring 도구는 §3 **I7** (log source 사전 등록 — 자유 file
  system 탐색 없음, transport `SELF`/`PUSH`/`ENGINE_HTTP`) 와 §4 Log source config 주입 contract
  가 소유한다. daqode 의 위험 tool 배제·PermissionMode 미도입도 quvibot.md 의 tool surface
  invariant 와 §4 Interactive confirm contract 로 정착.

> 본 ADR 은 폐기된 transition spec `daqode_in_quvi.md` (root) 와 그 sidecar
> `spec/history/daqode_in_quvi.md` 의 결정 서사를 흡수한 것이다. 흡수 완료로 그 invariant 들이
> 위 두 owner spec 으로 분산됐으므로 transition spec 은 root 에서 제거됐다 (intent review 가
> 더 이상 live 도메인으로 스캔하지 않도록).

## 5. 의도된 비대칭 / 예외

- **흡수 = inspiration / pattern 차용, runtime 이식이 아님.** daqode 의 Java 클래스를 import
  하지 않고 quvi 의 tui / service 패키지에 신규 작성. (이유: daqode 의 PoC 환경 가정이 quvi 로
  끌려오지 않도록.)
- **daqode 의 위험 tool 영역은 흡수 안 함 — quvi 도메인 도구로 같은 의도 처리.** (이유: quvi 의
  closed system invariant 유지.)
- **PermissionMode 3 단계 미도입 — op-specific interactive confirm 으로 충분.** (이유: 위험
  spectrum 이 없는 곳에 spectrum model 은 overhead·인지 부담만.)
- **daqode 의 로그 분석 의도는 별 mode 로 분리하지 않음 (daqode mode 미추가).** TUI 의 도메인별
  복수 mode 자체를 부정하는 게 아니라, admin 도메인 안에 흡수 가능한 의도를 별 mode 로 빼지
  않는다는 것 (`tui.md` I7). (이유: mode inflation 방지 + 운영자 mental model 단순화.)
- **PoC self-evolution 인프라 archive, runtime 흡수 0.** (이유: PoC 의 짐 — 무관 의존성 / 별
  compose / prompt drift / evolution loop 운영 부담 — 을 quvi 에 씌우지 않음. valuable 인사이트는
  git log + archive 로 reference.)
- **흡수 후 daqode 의 별 process / config 모두 폐기 — quvi 의 단일 mechanism 흡수.** `daqode.env`
  / 자체 `application.yml` / 자체 `docker-compose.yml` / 모델별 prompt 디렉토리는 quvi 의 user
  `Setting.llm*` / quvi DB / container working dir / 단일 `Prompt` entity 가 대체. (이유: 별
  process·config 는 sibling product 가정의 산물 — drift 위험 회피.)

## Appendix

### 미흡수 자산 — 아키텍처 참고

흡수하지 않았으나 설계 가치가 있어 reference 로 남긴 daqode 자산 (코드는 Phase C 에서 삭제,
패턴만 기록):

1. **다단계 컨텍스트 압축 파이프라인** — context budget 초과 시 단계적 압축 (도구 결과 요약 →
   오래된 턴 archive → aggressive compress) 으로 fallback.
2. **JSONL 대화 저장 + 세션 재개 (`/resume`)** — 대화를 JSONL 로 영속, 재접속 시 복원.
3. **도구 안전 목록 + 세션 학습 (BashSafeList 패턴)** — 위험 도구 영역이 있는 환경에서 세션
   단위로 안전 명령을 학습. (quvi 는 위험 영역이 없어 미흡수.)
4. **sub-agent invocation** (`EXPLORE` / `AGENT`) — deferred.
5. **타입별 렌더링.**

### Changelog
- **2026-05-23** — Reframe: "agent / runtime 흡수" → "PoC inspiration 흡수". 직전 over-absorption
  framing (sub-mode 흡수 / `com.daquv.quvi.daqode.*` 이식 / PermissionMode + BashSafeList /
  `/mode daqode`) 폐기. 같은 날 config 단일화 결정 (daqode PoC env → quvi user Setting / quvi DB
  / container) 도 본 reframe 의 직접 ancestor.
- **2026-05-26** — Phase C 완료. daqode submodule 제거. Phase A (TUI UX) / Phase B (log
  monitoring) 흡수 완료 확인. 미흡수 자산 5건 아키텍처 기록.
- **2026-06-05** — backfill: transition spec `daqode_in_quvi.md` 와 sidecar
  `spec/history/daqode_in_quvi.md` 의 결정 서사를 본 ADR 로 승격. invariant 가 `tui.md` (I7) /
  `quvibot.md` (I7) 로 분산 완료됨에 따라 transition spec 을 root 에서 제거. 이 과정에서 `tui.md`
  의 stale 단정 ("TUI 단일 agent · mode 시스템 없음", 2026-05-23 노트의 과잉 일반화) 을
  `tui.md` I7 로 정정 — 실제 TUI 는 도메인별 복수 mode 를 호스팅한다.
