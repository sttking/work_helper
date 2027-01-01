# 0029. Report 저작 루프 — context overflow=fatal 유지 + 이미지 입력은 윈도우 파생 예산 가드로 cliff 예방 — Decision Record

⚠️ **Partially superseded by ADR [83buhx](83buhx-unknown-node-names-are-skipped-on-read-and-the-built-in-report-agent-is-removed.md)** (2026-10-23) — 보고서 저작 loop 에 걸린 결정 전부(overflow 처리·압축·read 예산): 그 loop 가 걷혔다. 이미지 입력의 윈도우 파생 예산 guard 는 chat 첨부 이미지에 남는다.

> Date: 2026-06-15
> 영향 도메인: custom_report
> 2026-10-11 결정 변경: report 저작 loop 에도 QuviBot 과 같은 압축 3중 방어를 건다(fatal → recoverable). §3 (a) 의
> 전제 — 요약이 view spec 저작 맥락을 보존하기 어렵다 — 는 틀렸다: 산출물은 대화가 아니라 VFS 에 있고 대화는
> read·edit 의 기록이라 coding agent 와 같이 접을 수 있다. image 는 요약 머리에 그대로 옮겨 I17 수명을 유지한다.
> image 예산 guard 는 "fatal cliff 예방"이 아니라 "요약으로 줄지 않는 영구 입력이 작업 자리를 남기게" 로 뜻이
> 바뀌어 남는다. read 예산은 비율에서 입력 예산의 나머지로 바뀌었다. 현재형 규칙은 `custom_report.md` §5.
> 2026-10-13 결정 변경: 위 3중 방어 중 tool 결과를 붙이기 전 선압축을 뺀다 — 남는 것은 LLM 호출 전 실측 초과
> 압축과 overflow 복구다. 결과가 도착한 순간 이미 보낸 대화의 앞부분을 다시 쓰면 provider prompt cache 와 그
> 앞부분에 묶인 직전 추론이 무효가 된다. 현재형 규칙은 `quvibot.md` §5 · `custom_report.md` §5.

## 1. 맥락 / Context

custom report 의 첨부 이미지를 LLM 멀티모달 경로에 연결하면서, "LLM 으로 보낼 이미지
장수를 무엇으로 제한하나"를 정해야 했다. 초기 구현은 고정 4장 휴리스틱이었고, 이를 근거 있는 수치로
바꾸려 윈도우 파생 동적 예산(`maxImages = floor((window − maxTokens) × ratio / PER_IMAGE_TOKEN_ESTIMATE)`)
으로 옮기는 작업을 했다.

그 가드를 정하던 중 **report 저작 루프가 context overflow 에 대한 사전 방어선 없이 fatal 로 끝난다**는
사실이 표면화됐다:

- `AbstractToolCallingNode.executeWithTransientRetry` 는 overflow 를 in-node 재시도에서 명시적으로 제외하고
  상위 loop 로 전파한다 (재호출이 아니라 압축이 필요한 부류라서).
- quvibot/alchemist loop 는 `enableMidTurnCompaction` 으로 윈도우 임계에서 mid-turn 요약 압축으로 복구하지만,
  `ReportAgentExecutor.executeIteration` 의 `exceptionallyCompose` 는 overflow 를 특별 처리 없이
  `FatalAgentException` 으로 실패 확정한다 — report 에는 그 압축 안전망이 없다.

이 overflow 처리 여부(report 에 압축 안전망을 도입할 것인가)는 "이미지를 LLM 에 연결한다"는 원 작업의
범위를 벗어나는 별도 결정이라 이 ADR 이 소유한다.

## 2. 결정 / Decision

1. **report 저작 루프의 overflow 계약은 fatal 을 유지한다.** quvibot 식 mid-turn 압축 안전망을 report 에
   **도입하지 않는다.**
2. 그 대신 **입력(특히 이미지)을 윈도우 안의 소수 지분으로 묶어 fatal cliff 도달을 *예방*한다.** 이미지
   장수 상한은 고정 휴리스틱이 아니라 **모델 컨텍스트 윈도우 파생 동적값**이다
   (`ReportImageBudgetResolver`): `maxImages = floor((window − maxTokens) × image-budget-ratio /
   PER_IMAGE_TOKEN_ESTIMATE)`.
3. `image-budget-ratio`(기본 `0.2`)는 "더 근거 있는 숫자로 바꿔야 할 휴리스틱"이 아니라 **텍스트/이미지
   가용 입력 예산 배분 정책 노브**다 — 측정으로 "정답"이 나오는 값이 아니라 trade-off 선택이다. 근거는
   *형태*(윈도우 파생 + property 노출)에 있고 `0.2` 는 그 정책의 기본값이다. (반면
   `PER_IMAGE_TOKEN_ESTIMATE = 1600`, `max-image-bytes = 5MB` 는 provider worst-case 장당 토큰·전송/inline
   한도에서 *유래*한 grounded 상수다.)
4. **죽인 것**: 윈도우 무관 고정 4장 휴리스틱 — backend·frontend 양쪽에서 제거한다. 장수 천장의 단일
   source 는 backend 윈도우 예산이며, frontend 는 그 값(`maxImages`)을 endpoint 로 받아 attach 시점에
   미러링한다 (별도 프론트 매직넘버를 두지 않는다).
5. **버린 접근**: report 에 압축 안전망을 도입(fatal → recoverable)하고 그에 기대 이미지 상한을 완화하는 안.

## 3. 근거 / Why

압축 안전망을 지금 도입하지 않는 이유:

- **(a) 산출물 보존이 어렵다.** report 의 산출물은 path-based VFS 위의 view spec 이고(ADR 0015 / I14),
  부분 편집 정합성에 의존한다. mid-turn 요약 압축은 대화 메시지를 요약해 날리는데, view spec 저작 맥락을
  요약으로 보존하기 어렵다.
- **(b) 실수요·빈도가 낮다.** report 저작은 대화형 agent(quvibot)보다 호출 빈도가 낮아, 압축 인프라를
  끌어오는 비용이 정당화되지 않는다.
- **(c) cross-cutting 비용이 크다.** 게다가 이미지를 보존하면서 압축하려면 공유 compactor /
  `AbstractToolCallingNode` 계약을 건드려야 한다(아래).

그리고 결정적으로 — **압축을 넣어도 이미지 예산 가드는 사라지지 않는다.** 이미지는 첫 user 메시지에 실려
매 iteration replay 되는데(I17 수명·지속), 압축은 "오래된 메시지를 요약"하는 메커니즘이라 그 첫 user
메시지의 이미지를 보존한다는 결정과 직접 충돌한다. 즉 압축 도입은 이미지 가드를 *대체*하지 못하고
별도의 "이미지 보존 압축" 메커니즘을 새로 요구한다. 가드와 압축은 독립 축이므로, 가드는 압축 도입 여부와
무관하게 그대로 필요하다. 이 사실이 "지금은 가드만, 압축은 후속"이라는 분리를 정당화한다.

## 4. 함의 / Consequences

- **`custom_report.md` §5** — "report 저작 루프는 overflow 시 fatal — 압축 안전망 없음" 비대칭이
  이 ADR 을 결정 서사 거처로 cross-reference 한다 (spec 본문은 현재형 invariant 만 보유).
- **`custom_report.md` §3 I17** — 입력 가드(capability·바이트·윈도우 파생 동적 장수)와 그 frontend 미러,
  `image-budget-ratio` 정책 노브 성격이 이 ADR 을 참조한다.
- 압축 안전망 도입(fatal → recoverable)과 그에 기댄 이미지 상한 완화는 **별도 후속 결정**으로 남는다 —
  필요가 명시되면 새 ADR 로 다룬다.

## 5. 의도된 비대칭 / 예외

- **report 만 overflow=fatal, quvibot/alchemist 는 recoverable.** 코드만 보면 report 가 압축 복구를 안
  하는 게 누락처럼 보이나, 이는 위 (a)~(c) 에 따른 의도된 비대칭이다. report 는 *예방*(입력 예산 가드)으로,
  대화형 agent 는 *복구*(mid-turn 압축)로 같은 overflow 문제를 다른 지점에서 다룬다.

## Appendix

### Changelog
- **2026-06-15** — 신규 작성(채택). 이미지 입력 가드를 정하던 중 표면화된 report
  overflow=fatal 계약을 소유. 압축 미도입 + 윈도우 파생 이미지 예산 가드 + 고정 4장 휴리스틱 제거 + 프론트
  maxImages 미러를 결정으로 박음.
