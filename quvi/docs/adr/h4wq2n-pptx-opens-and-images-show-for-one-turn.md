# h4wq2n. pptx 는 글로 열리고, 그림은 모델이 받을 때 그 turn 에만 보인다 — Decision Record

> Date: 2026-10-11
> 영향 도메인: quvibot
> 관계: ADR [k7f2ws](k7f2ws-attachments-live-in-the-session-workspace.md) 의 "남은 것" 중 pptx 추출과 그림 읽기.
>   발단: daquv-core/quvi#1722.

## 0. 요약 / TL;DR

QuviBot 의 `ReadFile` 이 pptx 를 슬라이드별 글로 열고, 그림은 node 의 모델이 그림을 받을 때 다음 메시지로 보인다.
그림은 그 turn 에만 보이고 저장소에 남지 않는다. hwpx·hwp 는 여전히 열지 않는다.

## 1. 맥락 / Context

- 첨부 작업 공간(k7f2ws)은 pptx·hwpx·hwp 를 "열 수 없다", 그림을 "볼 수 없다" 로 답했다. 김하정 님 결정: pptx 와
  그림은 읽게 하고 hwpx 는 필요 없다.
- pptx 를 읽는 모듈(POI XSLF)은 이미 quvi 에 들어 있다. 그림을 모델에 보내는 길(`ImagePart`)도 NL2SQL·보고서가 쓰고
  있다. 그 길은 provider 별로 막혀 있다(`LlmClient.supportsImageInput` — vLLM 은 받지 않는다).
- 우리 provider 직렬화는 tool 결과에 글만 싣는다. 대화 저장소(text_store)는 글만 담는다 — 바이너리를 base64 로
  넣지 않는다.

## 2. 결정 / Decision

- **D1. pptx 는 공용 문서 추출 모듈(`docextract`)이 연다.** 슬라이드마다 `[Slide n]` 머리 뒤에 글 상자·표·그룹 안의
  글과 발표자 노트를 담는다. "몇 번 슬라이드" 로 묻고 답하는 일이 흔해 경계를 남긴다. 글이 하나도 없는 덱은 빈 추출로
  판정된다. Note 의 첨부 게이트는 그대로라 Note 에는 pptx 가 들어오지 않는다 — 넓히는 것은 따로 정한다.
- **D2. 그림은 tool 결과 뒤의 user 메시지로 보인다.** `ReadFile` 은 그림을 state 에 맡기고, node 가 그 iteration 의
  tool 결과를 모두 붙인 뒤 그림 메시지를 잇는다 — 결과 사이에 끼우면 tool 호출과 결과의 짝이 끊긴다.
- **D3. 모델이 받을 때만.** turn 시작에 node 의 모델로 정한다. 받지 않으면 `ReadFile` 이 그렇게 답한다. 형식은
  png·jpg·gif·webp(provider 들이 받는 것), 한 장 5MB(받는 provider 중 가장 좁은 Anthropic 한도 — 넘으면 요청 전체가
  거절된다).
- **D4. 그림은 그 turn 에만 산다.** 그림 메시지의 글은 자리표시이고 그림은 멀티모달 칸에만 있어, 대화 저장소에는
  자리표시만 남는다. 다음 turn 의 seed 도 그림을 뺀다 — 두면 이후 모든 LLM 호출에 그림이 다시 실려 비용이 쌓인다.
  다시 보려면 agent 가 `ReadFile` 을 다시 부른다(tool 설명이 그렇게 말한다).

**버린 접근.**
- *첨부할 때 그림을 사람의 메시지에 바로 싣는다* — 그림을 볼 필요가 없는 turn 에도 실리고, 이후 모든 호출에 남는다.
  올린 파일은 목록만 알리고 agent 가 tool 로 연다는 k7f2ws 의 원칙과도 갈린다.
- *Anthropic 처럼 tool 결과에 그림을 싣는다* — provider 마다 되고 안 되고가 갈린다. user 메시지는 모두 받는다.

## 3. 결과 / Consequences

- vLLM 처럼 그림을 받지 않는 모델을 쓰는 배포에서는 그림이 계속 "볼 수 없다" 다.
- 그림을 본 turn 은 그 그림만큼 입력 토큰이 는다. 다음 turn 부터는 자리표시 한 줄이다.
- hwpx·hwp 는 이번에도 열지 않는다.
