# 0022. 이미지 입력 capability 는 provider(modelType) 단위로 판정 — model 단위는 deferred — Decision Record

> ⚠️ **Partially superseded by ADR [p0z6jf](p0z6jf-image-input-is-decided-per-model-by-asking-it.md)** (2026-10-17) — §2 1·2, §3 (a)(b) 와 "왜 model 단위를 미뤘나", §5 가 대체된다: image 입력 판정은 provider 단위가 아니라 모델 단위이고, 그 모델에 image 1장을 보내 본 답으로 정한다. §2 3 과 §3 (c) — capability 지식은 LLM 모듈이 소유하고 report resolver 에 모델명 특례를 두지 않는다 — 는 여전히 유효하다.

> Date: 2026-06-15
> 영향 도메인: custom_report

## 1. 맥락 / Context

custom report 의 첨부 이미지를 LLM 멀티모달 경로에 연결하면서, "어떤 모델이 이미지를
받을 수 있는가(capability)"를 무엇을 기준으로 판정하나를 정해야 했다. capability 판정은 입력 가드의
첫 관문이다 — 미지원 모델이면 첨부 이미지를 전부 제외하고 텍스트로 진행한다(`ReportImageBudgetResolver`
step 1).

이 판정을 **provider(modelType) 단위**로 할지 **model(modelName) 단위**로 할지가 결정 지점이었다.
같은 provider 라도 모델마다 vision 지원이 갈릴 수 있기 때문이다 (예: `vllm` 로 띄운 Qwen-VL 은 이미지
입력이 되지만 일반 텍스트 전용 vllm 모델은 안 됨).

이 결정은 이미지 *예산* 가드(장수/바이트/overflow cliff, ADR 0021)와는 **직교한 축**이다 — 0021 은
"받을 수 있는 모델에게 *몇 장*을 보내나"이고, 본 결정은 "*어느 모델*이 받을 수 있나"다. 그래서 별도
결정으로 소유한다.

## 2. 결정 / Decision

1. **이미지 입력 capability 는 provider(modelType) 단위로 판정한다.** 판정 표면은 quvi LLM 모듈의
   `LlmClient.supportsImageInput()` 하나이며, 이는 `modelType` 기준 switch 다 (claude/gpt/gemini/
   openrouter = 가능, vllm/gateway = 불가). `ReportImageBudgetResolver` 는 이 메서드를 그대로
   호출하고, 그 위에 model-단위 특례를 두지 않는다.
2. **model 단위 판정(같은 provider 라도 vision 모델만 가능)은 지금 도입하지 않고 의도적으로
   deferred 한다.** 필요가 명시되면 후속 ADR 로 다룬다.
3. **버린 접근**: report resolver 에 modelName 별 capability 특례(예: "modelType=vllm 이라도
   modelName 이 Qwen-VL 이면 가능")를 박는 안.

## 3. 근거 / Why

**왜 provider-blanket 인가:**

- **(a) LLM 모듈이 노출하는 capability 표면 자체가 provider 단위다.** `LlmClient.supportsImageInput()`
  은 `modelName` 이 아니라 `modelType` 으로 switch 한다. report 가 provider-blanket 으로 판정하는 것은
  *선택*이 아니라 **LLM 모듈이 주는 유일한 capability 계약을 충실히 쓴 것**이다.
- **(b) 현재 support 맵이 provider 정렬로 깔끔하다.** claude/gpt/gemini/openrouter 는 전부 가능,
  vllm/gateway 는 전부 불가 — 이 fix 범위 안에서 "같은 provider 인데 model 마다 갈려서 provider 단위
  판정이 틀리는" binding 케이스가 없다.
- **(c) capability 지식의 소유권은 LLM 모듈(`com.daquv.quvi.llm`)에 있다.** report resolver 에
  modelName 특례를 박으면 capability 지식이 LLM 모듈 밖으로 fork 된다 — 같은 판정이 LLM 모듈과 report
  resolver 두 곳에 나뉘어 표류한다. capability 는 모델 호출 계층의 책임이므로 LLM 모듈 안에 머물러야 한다.

**왜 model 단위를 미뤘나:**

- model 단위로 가려면 LLM 모듈이 `modelName` 별 capability 를 푸는 **새 API**(또는 `supportsImageInput`
  의미 변경)가 필요하다. 이 capability 표면은 quvi 의 LLM 호출 계층 전반이 의존하는 공용 API 라, 그
  의미를 바꾸는 것은 cross-cutting 변경이다 — "report 이미지를 LLM 에 연결한다"는 원 작업의 범위를
  넘는다. 즉 **계약 위반이 아니라 계약 확장이 필요한 일**이라, 그 확장을 별도 결정으로 분리했다.

## 4. 함의 / Consequences

- **`custom_report.md` §3 I17 (capability)** — "이미지 전달 가능 여부는 현재 provider(modelType) 단위
  판정" invariant 가 본 ADR 을 결정 서사 거처로 cross-reference 한다 (spec 본문은 현재형 invariant 만
  보유).
- 예산 가드(장수/바이트/overflow cliff, `image-budget-ratio`)는 **ADR 0021** 이 소유한다 — 본 ADR 은
  capability gate 만, 0021 은 예산만. 두 ADR 은 I17 의 서로 다른 축을 나눠 소유한다.
- LLM 모듈이 model-단위 capability 를 노출하게 되면(API 확장), 그때 report 가 그것을 채택하는
  결정은 **별도 후속 ADR** 로 다룬다.

## 5. 의도된 비대칭 / 예외

- **vllm/gateway 로 띄운 vision 모델(Qwen-VL 등)도 현재는 이미지 입력 불가로 처리된다.**
  `LlmClient.supportsImageInput()` 이 modelType=vllm/gateway 를 blanket false 로 반환하기 때문이다
  (그 메서드 주석이 자인: "vllm/gateway: false (초기 범위. Qwen-VL 등 vision 모델 지원은 차기 과제)").
  코드만 보면 vision-capable vllm 모델을 놓치는 누락처럼 보이나, 이는 위 §3 (b)(c) 에 따른 의도된 현재
  범위다. 이 gap 의 해소 거처는 **LLM 모듈**(modelName 별 capability) 이지 quvi report resolver 가 아니다.

## Appendix

### Changelog
- **2026-06-15** — 신규 작성(채택). 이미지 capability 판정을 provider(modelType) 단위로
  소유. model-단위 판정은 LLM 모듈 capability API 확장이 필요한 일이라 deferred. spec `custom_report.md` I17 의
  "별도 ADR" forward-reference 를 본 ADR 로 해소. 예산 축(ADR 0021)과 분리.
