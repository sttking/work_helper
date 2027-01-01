# vLLM API Spec

> **이관됨 (langqv → quvi-data, ADR 0018):** 이 문서는 langqv 용해 전 `langqv/docs/api-specs/` 에서 quvi-data 로 이관됐다. 본문의 **"LangQV" 는 현재 quvi-data 의 `com.daquv.quvi.llm` 모듈**(facade `LlmClient`)을 가리킨다. 패키지 `com.daquv.langqv.*` → `com.daquv.quvi.llm.*`. **per-provider 클래스명(`ClaudeRequest`/`GptRequest`/`GeminiRequest`/`VLLMRequest` 등)은 흡수 과정에서 바뀌었을 수 있으니** 코드 매핑은 `com.daquv.quvi.llm.*` 에서 확인할 것. **임베딩 서브시스템은 흡수 후 死코드로 제거됨(ADR 0019)** — 임베딩 섹션은 wire-format 역사 참고용. 전체 출처·매핑: [README](./README.md).

> 이 문서는 LangQV가 **현재 구현하고 있는** vLLM API 스펙을 기록합니다.
> vLLM은 OpenAI Chat Completions API와 호환되는 형식을 사용합니다.

## 공식 문서 링크

- vLLM: https://docs.vllm.ai/en/latest/
- vLLM OpenAI Compatible Server: https://docs.vllm.ai/en/latest/serving/openai_compatible_server.html
- OpenAI Chat Completions API (호환 스펙): https://platform.openai.com/docs/api-reference/chat/create

---

## 1. LLM - Structured Call (단일 구현체)

> 구현: `VLLMRequest.callModelStructured()`
> 응답 DTO: `VllmResponseDto`
>
> Simple call(`callModel`)도 내부적으로 `LlmRequest.ofUser(prompt)`로 감싸서 이 메서드에 위임.

### Endpoint

```
POST {baseUrl}/v1/chat/completions
```

`baseUrl`은 `LlmConfig.url`에서 가져오며, `/v1/chat/completions`를 자동으로 붙임.

### Authentication

별도 인증 헤더 없음 (`AuthType.NONE`).
커스텀 헤더·body 조정은 `quvi_llm_key.json` 의 `credentials.vllm.headers`·`credentials.vllm.body` 로 설정 가능
(`docs/spec/llm_provider.md` I9·I10).

### Tool Calling 서버 기동 요구사항

vLLM 서버 측에 다음 두 플래그가 **모두** 있어야 `tool_choice` / `tools` 가 정상 동작한다. 누락되면 모델이 tool call 토큰을 뱉어도 vLLM 이 `tool_calls` 필드로 파싱하지 못하고 `content` 에 raw markup (`<tool_call>...</tool_call>` 등) 으로 흘려보낸다. LangQV 클라이언트는 정상 요청을 보내지만 응답이 `STOP + raw content` 로 떨어져 silent fail.

```
--enable-auto-tool-choice
--tool-call-parser <parser>   # 모델별로 다름: qwen3_coder, hermes, mistral, llama3_json, ...
```

`--tool-call-parser` 는 모델의 chat template 에 박힌 tool token 포맷과 **반드시 매칭**되어야 한다. Qwen3-Coder 에 `hermes` 같이 잘못된 parser 를 붙이면 silently fail. 진단법:

1. `GET {baseUrl}/v1/models` 로 모델 확인 (parser 설정은 노출 안 됨)
2. 임의 tool 정의 + `tool_choice: "required"` 로 실제 요청 — `tool_calls` 채워지면 OK, raw markup 나오면 parser 미설정

```
Content-Type: application/json; charset=UTF-8
Accept: application/json
User-Agent: Java-HttpClient/17
{custom headers from LlmConfig.customHeaders}
```

### Request Body

```json
{
  "model": "llama-3.1-70b",
  "messages": [
    { "role": "system", "content": "시스템 프롬프트" },
    { "role": "user", "content": "사용자 메시지" },
    {
      "role": "assistant",
      "content": "텍스트 (optional)",
      "tool_calls": [
        {
          "id": "call_xxx",
          "type": "function",
          "function": {
            "name": "tool_name",
            "arguments": "{\"key\": \"value\"}"
          }
        }
      ]
    },
    {
      "role": "tool",
      "content": "tool 실행 결과",
      "tool_call_id": "call_xxx"
    }
  ],
  "temperature": 0.1,
  "max_tokens": 1000,
  "tools": [
    {
      "type": "function",
      "function": {
        "name": "tool_name",
        "description": "설명",
        "parameters": { "type": "object", "properties": { ... } }
      }
    }
  ],
  "tool_choice": "auto",
  "chat_template_kwargs": {
    "enable_thinking": true
  },
  "response_format": {
    "type": "json_schema",
    "json_schema": {
      "name": "schema_name",
      "schema": { ... },
      "strict": true
    }
  }
}
```

| 필드 | 타입 | LlmConfig 매핑 | 설명 |
|------|------|----------------|------|
| `model` | string | `modelName` | 모델 이름 |
| `temperature` | double | `temperature` | 온도 |
| `max_tokens` | int | `maxTokens` | 최대 출력 토큰 수 |
| `messages` | array | - | OpenAI Chat Completions 형식 |
| `tools` | array | - | 함수 호출 도구 정의 |
| `tool_choice` | string | - | `auto` / `required` / `none` |
| `reasoning_effort` | string | `effortLevel` | 추론 강도 (`none` / `low` / `medium` / `high`). `effortLevel` 설정 시에만 포함. temperature 는 생략하지 않음 |
| `chat_template_kwargs` | object | `effortLevel`, `thinkingBudget` | thinking 제어. `effortLevel` 설정 시 `{ "enable_thinking": effort != none }` (thinkingBudget 무시). 미설정이면 `thinkingBudget > 0` → `{ "enable_thinking": true }`, `== 0` → `{ "enable_thinking": false }`, 음수면 생략 |
| `response_format` | object | - | Structured Output (JSON Schema) |

### Response Body

```json
{
  "choices": [
    {
      "message": {
        "role": "assistant",
        "content": "텍스트 응답",
        "reasoning_content": "모델의 내부 추론 과정 텍스트...",
        "tool_calls": [
          {
            "id": "call_xxx",
            "type": "function",
            "function": {
              "name": "tool_name",
              "arguments": "{\"key\": \"value\"}"
            }
          }
        ]
      },
      "finish_reason": "stop"
    }
  ],
  "usage": {
    "prompt_tokens": 100,
    "completion_tokens": 50,
    "total_tokens": 150
  }
}
```

**tool_calls 판정**: `message.tool_calls != null && !empty`
**arguments 파싱**: JSON string → `Map<String, Object>` (실패 시 `{ "_parseError": ..., "_rawArgs": "원본 문자열" }` — node 가 tool 을 실행하지 않고 ARGS_PARSE_ERROR 로 돌려준다)
**reasoning 추출**: `message.reasoning_content` → `LlmResponse.thinking`에 매핑

---

## Reasoning/Thinking

- 공식 문서: https://docs.vllm.ai/en/latest/features/reasoning_outputs/

vLLM은 `--reasoning-parser` 옵션으로 서버를 시작하면 reasoning output을 지원합니다.

### 지원 모델 (reasoning parser)

| 모델 | Parser | Structured Output | Tool Calling | 비고 |
|------|--------|-------------------|-------------|------|
| DeepSeek-R1 시리즈 | `deepseek_r1` | json, regex | X | |
| DeepSeek-V3.1 | `deepseek_v3` | json, regex | X (non-thinking 모드에서만) | thinking 기본 비활성 |
| ERNIE-4.5-VL 시리즈 | `ernie45` | json, regex | X | |
| ERNIE-4.5-21B-A3B-Thinking | `ernie45` | json, regex | O | |
| GLM-4.5 시리즈 | `glm45` | json, regex | O | |
| Holo2 시리즈 | `holo2` | json, regex | O | thinking 기본 활성 |
| Hunyuan A13B 시리즈 | `hunyuan_a13b` | json, regex | O | |
| IBM Granite 3.2 | `granite` | X | X | thinking 기본 비활성 |
| MiniMax-M2 | `minimax_m2_append_think` | json, regex | O | |
| Qwen3 시리즈 | `qwen3` | json, regex | O | thinking 기본 활성 |
| QwQ-32B | `deepseek_r1` | json, regex | O | |

### 서버 시작

```bash
vllm serve deepseek-ai/DeepSeek-R1-Distill-Qwen-1.5B --reasoning-parser deepseek_r1
```

### Thinking 활성화/비활성화 제어

모델마다 thinking 기본값과 **제어 파라미터 이름이 다릅니다**.

#### 모델별 thinking 파라미터

| 모델 | 파라미터 이름 | 기본값 | 활성화 | 비활성화 |
|------|-------------|-------|--------|---------|
| DeepSeek-R1 시리즈 | - | 활성 | (항상 활성) | (비활성 불가) |
| DeepSeek-V3.1 | `thinking` | **비활성** | `"thinking": true` | `"thinking": false` |
| IBM Granite 3.2 | `thinking` | **비활성** | `"thinking": true` | `"thinking": false` |
| Qwen3 시리즈 | `enable_thinking` | **활성** | `"enable_thinking": true` | `"enable_thinking": false` |
| Holo2 시리즈 | `thinking` | **활성** | `"thinking": true` | `"thinking": false` |
| K-EXAONE 등 | `enable_thinking` | 모델마다 다름 | `"enable_thinking": true` | `"enable_thinking": false` |

> **주의**: 파라미터 이름이 모델에 따라 `thinking` 또는 `enable_thinking`으로 다릅니다. 모델의 chat template에 의해 결정됩니다.

#### 서버 레벨 기본값 설정 (`--default-chat-template-kwargs`)

모든 요청에 대해 기본 thinking 모드를 설정할 수 있습니다:

```bash
# Qwen3: thinking 기본 비활성화
vllm serve Qwen/Qwen3-8B \
    --reasoning-parser qwen3 \
    --default-chat-template-kwargs '{"enable_thinking": false}'

# Granite: thinking 기본 활성화
vllm serve ibm-granite/granite-3.2-2b-instruct \
    --reasoning-parser granite \
    --default-chat-template-kwargs '{"thinking": true}'
```

#### 요청 레벨 override (`chat_template_kwargs`)

개별 요청에서 서버 기본값을 override할 수 있습니다. **요청 레벨이 항상 우선합니다.**

```json
{
  "model": "Qwen/Qwen3-8B",
  "messages": [
    { "role": "user", "content": "메시지" }
  ],
  "chat_template_kwargs": { "enable_thinking": true }
}
```

Python OpenAI client 사용 시:
```python
response = client.chat.completions.create(
    model=model,
    messages=messages,
    extra_body={"chat_template_kwargs": {"enable_thinking": True}}
)
```

#### 요청 레벨 추론 강도 (`reasoning_effort`)

chat/completions 는 top-level `reasoning_effort`(`none` / `minimal` / `low` / `medium` / `high` / `xhigh` / `max`)를 받아 chat template 변수로 넘긴다. v0.30.0 기준으로는 요청에 `enable_thinking` 이 없으면 `enable_thinking = (effort != "none")` 을 자동으로 채우고, 요청에 `enable_thinking` 이 있으면 그 값이 우선한다(`vllm/entrypoints/openai/chat_completion/protocol.py`). 이 자동 유도가 몇 버전부터인지는 확인되지 않았다.

- `reasoning_effort` 를 템플릿 변수로 읽는 모델(예: Upstage Solar Pro 4 — 생략하면 추론 꺼짐)은 이 필드로만 제어된다.
- `enable_thinking` 만 읽는 모델(Qwen 계열)은 자동 유도가 없는 버전에서 `reasoning_effort` 만으로는 제어되지 않는다 — 그래서 LangQV 는 effort 가 있으면 `enable_thinking` 을 함께 명시한다.

### Reasoning 설정 시 Response 변화

reasoning이 활성화되면 `message`에 **`reasoning` 필드**가 추가됩니다:

```json
{
  "choices": [
    {
      "message": {
        "role": "assistant",
        "content": "최종 응답 텍스트",
        "reasoning": "모델의 내부 추론 과정 텍스트..."
      },
      "finish_reason": "stop"
    }
  ]
}
```

| 변화 항목 | 설명 |
|----------|------|
| `message.reasoning` | 추론 과정 텍스트 (최신 vLLM) |
| `message.reasoning_content` | 구버전 필드명 (deprecated, 하위호환 유지) |
| `message.content` | 최종 결론만 포함 (reasoning 제외) |

> **주의**: `reasoning` 필드는 OpenAI 공식 API 확장이며, tool calling 시 function은 `content`에서만 파싱됩니다 (reasoning에서는 파싱하지 않음).

### Streaming 시

streaming에서도 `delta.reasoning` 필드로 reasoning content가 전달됩니다. OpenAI Python client에서는 공식 지원되지 않으므로 `hasattr()` 또는 `getattr()`로 확인 필요.

### 현재 구현 상태: 구현 완료

LangQV는 vLLM의 reasoning/thinking 기능을 구현하고 있습니다.

**구현 완료 사항**:

| 항목 | 상태 | 설명 |
|------|------|------|
| `reasoning_effort` 전달 | **O** | `LlmConfig.effortLevel` 설정 시 top-level `reasoning_effort` 로 전달 |
| `chat_template_kwargs` 전달 | **O** | `effortLevel` 설정 시 `{ "enable_thinking": effort != none }`. 미설정이면 `LlmConfig.thinkingBudget > 0` → `{ "enable_thinking": true }`, `== 0` → `{ "enable_thinking": false }` |
| `reasoning` / `reasoning_content` 파싱 | **O** | `VllmResponseDto.Message`에 `reasoning`(canonical, vLLM PR #27752) + `reasoning_content`(legacy) 필드 모두 매핑. `getThinking()` 헬퍼가 `reasoning` 우선, 비어있으면 `reasoning_content`로 fallback |
| streaming reasoning 누적 | **O** | `OpenAiStreamAccumulator`가 `delta.reasoning`을 우선 읽고, 없으면 `delta.reasoning_content`로 fallback |
| `LlmResponse.thinking` 반환 | **O** | `getThinking()` 결과 → `LlmResponse.thinking`에 매핑, `ofText(content, thinking, rawResponse)`, `ofToolCalls(toolCalls, content, thinking, rawResponse)` 사용 |
| `LlmResponse.hasThinking()` | **O** | thinking 존재 여부 확인 메서드 |

---

## OpenAI GPT와의 차이점

vLLM은 OpenAI Chat Completions API와 호환되므로 요청/응답 형식이 **거의 동일**합니다.

| 항목 | vLLM | OpenAI GPT |
|------|------|-----------|
| Endpoint | `{baseUrl}/v1/chat/completions` | `https://api.openai.com/v1/chat/completions` |
| 인증 | 커스텀 헤더 (또는 없음) | `Authorization: Bearer {key}` |
| Simple call | Chat Completions로 위임 | Responses API 사용 |
| `temperature` / `max_tokens` | request body에 포함 | request body에 포함 |
| 응답 DTO | `VllmResponseDto` | `VllmResponseDto` (동일) |

**GPT의 Structured call도 `VllmResponseDto`로 파싱**하므로 응답 처리 코드는 동일.

---

## 구현 참고사항

- `callModel()`은 단순 wrapper로, `LlmRequest.ofUser(prompt)`로 감싸서 `callModelStructured()`에 위임
- HTTP/1.1을 명시적으로 사용 (`HttpClient.Version.HTTP_1_1`)
- `tool_calls[].function.arguments`는 **JSON string**으로 오며, 파싱이 필요함
- `response_format`에서 `strict: true`가 항상 설정됨
- 요청/응답 상세 로깅이 포함되어 있음 (messages 요약, tools 목록, 응답 요약)

---

## Image input (multimodal)

`LlmMessage.userMultimodal(...)`의 이미지는 OpenAI 호환 `image_url` block(`data:<mediaType>;base64,...`)으로 실린다(openrouter 와 같은 공통 builder).

서빙 중인 모델이 이미지를 받는지는 `LlmClient.supportsImageInput()`이 그 모델에 작은 이미지 1장을 보내 본 답으로 정한다 — vision 모델(Qwen-VL 등)이면 받고, 글만 받는 모델은 vLLM 이 400 으로 거부해 받지 않는 것으로 기록된다. 판정 규칙은 `docs/spec/llm_provider.md` I11.
