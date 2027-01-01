# 0012. getLog — capability 기반 read-only + transport 프로세스 로그 — Decision Record

> Date: 2026-05-29
> 영향 도메인: `quvibot.md`

## 0. 요약 / TL;DR

QuviBot 의 `getLog` 를 "명령+플래그 화이트리스트 / 파일 읽기" 에서 **transport 기반
프로세스 로그 + capability 강제 read-only** 로 재설계한다. 외부 셸/프로세스/파일/
docker.sock 을 일절 쓰지 않고, JVM 이 화이트리스트 명령만 해석한다("JVM 이 리눅스
역할"). 동시에 잉여가 된 `quvi_log` 영속화 경로를 제거한다.

## 1. 맥락 / Context

getLog 가 로그 조회에 외부 명령 화이트리스트 + 파일 읽기를 쓰던 모델. 컨테이너 서빙·
멀티호스트 전제에서 공유 파일시스템 가정이 깨지고, 명령 화이트리스트의 안전성이
의심됐다.

## 2. 결정 / Decision

1. **read-only 는 파싱이 아니라 capability 로 강제** — ExecuteSql 의 READ-ONLY 커넥션과
   동형.
2. **외부 프로세스를 아예 안 띄운다 — JVM 직접 처리**(가장 강한 샌드박스).
3. **공유 파일시스템 불가 → 네트워크 transport.** 방화벽 방향(quvi→web_quvi 차단,
   web_quvi→quvi·quvi→engine 열림)에 맞춘 source 별 transport 비대칭:
   - `SELF`(quvi 자기 로그) — in-process ring buffer, getLog 가 직접 read.
   - `PUSH`(web_quvi) — web_quvi 가 quvi 로 배치 `POST /internal/logs/ingest`(기존 API
     key 인증 + 시스템 user, 미설정 시 비활성). quvi 가 ring 에 보관.
   - `ENGINE_HTTP`(engine) — quvi 가 engine 의 로그 endpoint 를 pull.
4. **인터페이스**: agent 는 bash 처럼 `command`(예: `tail -n 200 | grep -i error`)를 쓰고,
   `LogCommandInterpreter`(JVM)가 화이트리스트(`cat/head/tail/grep/sed -n/wc -l` + 파이프)
   만 해석. 미허용 명령은 `command not allowed` tool error 로 거부.
5. **`quvi_log` 영속화 제거** — 라이브 grep getLog 로 대체되어 잉여. 영속 소비처(히스토리
   로그뷰·VoC 첨부)는 불필요로 확정 → 테이블·도구(`searchWorkflowLog`)·화면 제거.

## 3. 근거 / Why

- **"명령+플래그 화이트리스트" 는 blocklist 로 못 막는다**: turing-complete 바이너리
  (awk `system()`, sed `e`, sort `--compress-program`)·env 벡터(GZIP/LESSOPEN) 때문.
  read-only 를 *capability* 로 강제하는 것만이 안전하다.
- getLog 범위가 "알려진 로그 읽기" 뿐이라 외부 프로세스를 아예 안 띄우는 게 가장 강한
  샌드박스. 실제 셸/프로세스 미실행이라 임의 명령 실행 표면이 없다.
- agent 는 미허용 명령 거부를 "분류기 있는 bash" 로 인지하고 적응한다(tool description
  에는 구현 노출 없이 일반 shell 로 제시).

## 4. 함의 / Consequences

- **`quvibot.md`** — I7(path → transport, file system 미접근), §4(2) Log monitoring,
  §5 의도된 비대칭(로그 물리 위치 비노출 근거). 2-source(quvi_log vs 파일) 비대칭 삭제 —
  단일 source 계열(프로세스 로그)로.

## Appendix

### Changelog
- **2026-11-02** — 결정 4 의 연산 목록을 넓혔다(grep 문맥·`-c`·`-o`·`-E`·`-F`·`-w`·`-x`, sed 주소·`d`·`s`,
  `sort`·`uniq`·`cut`·`tac`, `wc -w`). 안전은 JVM 직접 해석(결정 2)에서 나오고 연산 목록에서 나오지 않으므로
  목록은 에이전트가 쓰는 만큼 넓히고, 없는 것은 있는 목록을 알리며 거절한다. 정규식 폭주는 한 번의 실행에 건
  시간 상한으로 끊는다.
- **2026-06-08** — `docs/spec/history/quvibot.md` sidecar(2026-05-29)에서 salvage. capability
  기반 read-only 보안 모델은 ExecuteSql·다른 도구 seam 에도 재사용되는 비복구 근거라
  별도 ADR 로 분리. [0011](0011-quvibot-orchestrator-hub-sl-manager-absorption.md) 의 형제.
