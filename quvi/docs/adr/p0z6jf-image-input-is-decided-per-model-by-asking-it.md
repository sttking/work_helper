# p0z6jf. 모델이 image 를 받는지는 그 모델에 image 1장을 보내 본 답으로 정한다 — Decision Record

> Date: 2026-10-17
> 영향 도메인: llm_provider, custom_report
> 관계: ADR [0022](0022-image-input-capability-provider-granularity.md) 가 미뤄 둔 "모델 단위 판정" 을 연다 —
>   0022 의 provider 단위 판정을 대체한다. 발단: daquv-core/quvi#1981.

## 1. 맥락 / Context

ADR 0022 는 image 입력 가능 여부를 provider(`modelType`) 단위로 정했다 — claude·gpt·gemini·openrouter 는 받고,
vllm·vertex 는 받지 않는다. 모델 단위 판정은 "필요가 명시되면" 후속 ADR 로 미뤘다.

그 필요가 나왔다. vLLM·Vertex AI 에 image 를 받는 모델(Qwen-VL 계열, Vertex 의 Gemini)을 붙인 배포에서 QuviBot
이 첨부 image 를 읽지 못했다. 같은 판정을 보고서 agent 의 참조 image 와 첨부 표 속 그림 읽기도 쓰고 있어 셋 다
막혔다. 0022 §3 (b) 의 전제 — "같은 provider 인데 모델마다 갈리는 binding 케이스가 없다" — 가 깨졌다.

보내는 형식은 이미 있었다. vLLM·Vertex 는 OpenAI Chat Completions wire 를 쓰고, image block(`image_url` + data
URL)은 같은 공통 builder 로 openrouter 가 싣고 있었다. vLLM 쪽은 builder 의 거부 문구 하나가 막고 있었을 뿐이다.

## 2. 결정 / Decision

1. **판정 단위를 provider 에서 모델(`modelType|url|modelName`)로 옮긴다.** 판정 표면은 여전히
   `LlmClient.supportsImageInput()` 하나다.
2. **근거는 provider 의 답이다.** 그 모델에 작은 image 1장을 실은 요청을 보내 성공하면 받는 모델, image 를 실은
   요청이 거부되면(400·404·413·415·422) 받지 않는 모델이다. image 와 무관한 실패(timeout·5xx·인증·rate limit)로는
   받지 않는다고 정하지 않는다 — 기록하지 않고 다음 image 때 다시 묻는다.
3. **모델마다 처음 image 를 보일 때 한 번 묻고, 답은 process 안에만 둔다.** LLM 연결 테스트는 할 때마다 다시 묻고
   결과를 메시지에 보인다 — 같은 이름 그대로 다른 모델을 올린 경우의 갱신 길이다.
4. **OpenAI 호환 무리에서 image 는 flavor 축이 아니다.** vllm·vertex·openrouter 모두 같은 `image_url` block 으로
   싣는다.
5. **버린 접근**
   - **provider 단위 switch**(0022) — 위 맥락으로 깨졌다. 받는 모델을 받지 않는다고 답한다.
   - **모델명 표**(주요 공개 모델의 image 지원 여부를 표로 들고 있기) — vLLM 은 `--served-model-name` 으로 이름을
     마음대로 붙여 이름으로 모델을 알아볼 수 없고, 표에 없는 새 모델이 나올 때마다 같은 증상이 다시 난다.
   - **모델 목록 API 의 입력 형식** — 입력 형식을 실어 주는 provider 가 openrouter 뿐이다. 실제 호출 확인 하나가
     모든 provider 를 같은 규칙으로 덮으므로 두 번째 길을 두지 않았다.

## 3. 근거 / Why

- **provider 종류는 모델의 성질을 말하지 않는다.** vLLM·Vertex 는 모델을 올리는 자리라, 같은 provider 에 image 를
  받는 모델과 글만 받는 모델이 함께 있다. 0022 가 provider 단위를 고른 이유 (a)(b) 는 "지금 support 맵이 provider
  정렬로 깔끔하다" 는 관찰이었고, 그 관찰이 틀리게 됐다.
- **모델을 아는 것은 그 모델을 서빙하는 쪽이다.** quvi 가 이름으로 추측하면 틀릴 때 고칠 길이 코드 수정뿐이다.
  provider 에 직접 물으면 운영자가 모델을 바꿔도 연결 테스트 한 번으로 따라온다.
- **비용은 모델당 호출 1회다.** image 를 보이는 자리에서만 묻기 때문에 image 가 없는 대화는 이 호출을 하지 않는다.
- 0022 §3 (c) — capability 지식은 LLM 모듈이 소유하고 보고서 쪽이 모델명 특례를 두지 않는다 — 는 그대로다.
  판정은 `LlmClient` 안에서 끝나고, 세 소비처는 그 답만 읽는다.

## 4. 함의 / Consequences

- **`llm_provider.md`** — I11 이 판정 규칙을 소유한다. I4 의 flavor 축에서 image 가 빠져 4축이 된다.
- **`custom_report.md`** — I17 의 capability 항목이 모델 단위 판정으로 바뀐다.
- 재기동 뒤 모델마다 첫 image 에서 호출 1회를 기다린다. 판정을 영속하지 않았기 때문이다.

## 5. 의도된 비대칭 / 예외

- **판정이 막연한 실패면 "받는다" 로 둔다.** 그 실패는 image 와 무관해서 본 호출도 같은 이유로 실패하기 쉽고,
  "받지 않는다" 고 답하면 image 를 받는 모델에서 사용자에게 틀린 안내가 간다.
- **image 1장당 토큰 추정(보고서 예산의 장당 1,600)은 바꾸지 않았다.** 이 결정은 "어느 모델이 받나" 이고, "몇 장을
  보내나" 는 ADR 0021 의 축이다.

## Appendix

### Changelog
- **2026-10-17** — 신규 작성.
