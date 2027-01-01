# 0015. Report view-spec 저작 = path-based 가상 FS 위 tool-calling agent — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 저작 agent(VFS 위에서 view spec 을 쓰고 고치는 tool-calling agent)와 그 도구: 내장 report agent 는 걷혔고, 보고서는 Orchestrator 가 만들고 고친다. path-based VFS view spec 의 형식과 저장은 유효하다.

> Date: 2026-05-14
> 영향 도메인: `custom_report.md`

## 0. 요약 / TL;DR

보고서 view spec을 *단일 LLM 호출의 전체 재생성*에서 **가상 filesystem 위에서
부분 read/edit하는 tool-calling agent**로 교체한다. 초기 설계(v2 — 단일 HTML +
`data-rid` prefix)는 구현 중 **v3 — path-based VFS**(`index.html`/`styles.css`/
`data/*.js`/`ui/*.js` 디렉토리 트리)로 진화했다. **DB 스키마 무수정**(view spec =
text_store blob, JSON `{path: content}`).

## 1. 맥락 / Context

`CustomReportService.generate/refine`은 단일 LLM 호출에서 view spec 전체 HTML을
출력하는 구조였다. 작은 수정("색 바꿔", "차트 빼")에도 view spec 전체(수십 KB)를
매번 재생성한다:

- 출력 토큰 = latency × 비용의 본질. refine 분포 대부분이 작은 수정이면 출력의
  대부분이 "안 바뀐 부분 재타이핑"에 쓰인다.
- LLM이 무관 섹션을 건드려 멀쩡한 부분이 회귀(regression)할 위험이 상존.
- self-correction이 실제 렌더 결과·콘솔 에러 피드백 없이 "추측으로" 자기 코드를
  고치는 구조.

## 2. 결정 / Decision

- **view spec 저작 = tool-calling agent 루프** (quvibot/nl2sql 패턴 그대로). 1 turn
  = 1 LLM call, agent가 가상 FS를 부분 read/edit.
- **도구 = 파일 단위 Write/Read/List/Edit/Delete** (path-based VFS). (v2 plan의
  9개 `data-rid` 도구는 v3에서 파일 op 5개로 수렴.)
- **VFS 구조 + 영역 격리**: `index.html`(골격, script/style은 서버 inject) +
  `styles.css` + `data/*.js`(dataset 접근·비즈니스 로직·expose) + `ui/*.js`(DOM·
  event handler·expose 읽기만). data/ui 구조 격리.
- **generate/refine = 동일 메커니즘, 시작 상태만 차이** (빈 VFS vs 복원 VFS + 첫
  지시). 모드 분기 코드 없음 — agent가 cold/warm을 스스로 판단.
- **저작 산출물은 lint(외부 URL/script/xhr/동적 import 금지)를 통과해야 저장**.
- **DB 무수정**: view spec은 기존 `text_store` blob에 JSON `{path: content}`로
  저장. v2 단일 HTML은 `index.html`로 auto-wrap(legacy 호환).
- 버린 접근: 단일-call 전체 재생성(현행, 폐기), v2 단일 HTML + `data-rid`
  prefix(구현 중 v3로 대체).

## 3. 근거 / Why

부분 편집은 (a) "안 바뀐 부분 재타이핑" 출력 토큰을 없애고 (b) 무관 섹션 회귀를
*구조적으로* 차단한다. lint + 부분 편집이 추측 self-correction을 실제 검증으로
대체한다. **v2→v3 진화의 부등호**: 단일 HTML + rid prefix보다 실제 디렉토리 트리가
LLM에게 "코드베이스처럼" 보여 부분 편집·발견(list)·구조 격리(data↔ui)가 자연스럽다.
view spec은 빌드/컴파일 없는 텍스트 자산이라 파서 레이어만으로 안정 주소·random
read·국소 edit·발견을 모두 만들 수 있다.

## 4. 함의 / Consequences

- **`custom_report.md`** — I14(VFS 저작 + data/ui 격리)·I15(generate/refine 대칭)·
  I16(lint authoring 강제) 신설. view spec 정의(I1: 데이터 미포함)는 불변.

## 5. 의도된 비대칭 / 예외

- v2(`data-rid` 단일 HTML)는 폐기됐으나, legacy report는 `index.html`로 auto-wrap돼
  read 가능 — 코드에 v2 처리 경로가 남은 건 legacy 호환 의도(어색함이 아님).

## Appendix

### Changelog
- **2026-06-08** — `docs/coding_agent_for_chart.md`(2026-05-14 plan, v2 data-rid 모델)
  에서 salvage. 구현이 v3 path-based로 진화했으므로 ADR은 v3 기준으로 작성. plan
  문서는 구현 완료로 소멸(git 보존). [0016](0016-agent-state-domain-composition.md)
  (composition refactor)과 같은 arc.
