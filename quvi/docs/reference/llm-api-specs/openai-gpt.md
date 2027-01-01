# OpenAI GPT API Spec

> **이관됨 (langqv → quvi-data, ADR 0018):** 이 문서는 langqv 용해 전 `langqv/docs/api-specs/` 에서 quvi-data 로 이관됐다. 본문의 **"LangQV" 는 현재 quvi-data 의 `com.daquv.quvi.llm` 모듈**(facade `LlmClient`)을 가리킨다. 패키지 `com.daquv.langqv.*` → `com.daquv.quvi.llm.*`. **per-provider 클래스명(`ClaudeRequest`/`GptRequest`/`GeminiRequest`/`VLLMRequest` 등)은 흡수 과정에서 바뀌었을 수 있으니** 코드 매핑은 `com.daquv.quvi.llm.*` 에서 확인할 것. **임베딩 서브시스템은 흡수 후 死코드로 제거됨(ADR 0019)** — 임베딩 섹션은 wire-format 역사 참고용. 전체 출처·매핑: [README](./README.md).

> 이 문서는 LangQV가 **현재 구현하고 있는** OpenAI API 스펙을 기록합니다.
> 최신 스펙과 비교가 필요하면 아래 공식 문서 링크를 참조하세요.

## 공식 문서 링크

- Responses API create: https://developers.openai.com/api/reference/resources/responses/methods/create.md
- Responses streaming events: https://developers.openai.com/api/reference/resources/responses/streaming-events.md
- Reasoning guide (reasoning item 보존·summary·`phase`): https://developers.openai.com/api/docs/guides/reasoning.md
- Function calling guide (`strict` 기본값): https://developers.openai.com/api/docs/guides/function-calling.md
- Structured outputs guide: https://developers.openai.com/api/docs/guides/structured-outputs.md

---

## 1. LLM — Responses API

> 구현: `GptClient` · `GptRequestBuilder` · `GptResponseParser` · `GptStreamAccumulator` (`com.daquv.quvi.llm.gpt`)
> 계약(무엇을 언제 싣는가)은 `docs/spec/llm_provider.md` 가 정본이다. 이 절은 wire 예시다.

`modelType=gpt` 의 모든 호출(simple·structured·stream)이 이 wire 다. Chat Completions 만 말하는 OpenAI 호환
서버는 `modelType=vllm` 으로 붙인다 — [vllm.md](./vllm.md).

### Endpoint

```
POST {base}/v1/responses
```

운영자 URL(bare host / `…/v1` / `…/v1/chat/completions` / `…/v1/responses`)은 `OpenAiUrlNormalizer.responses` 가
`…/v1/responses` 로 수렴시킨다. 모델 목록은 같은 base 의 `GET …/v1/models`.

### Authentication

```
Authorization: Bearer {API_KEY}     (key 가 설정됐을 때만)
```

### Request Body (tool loop 둘째 요청)

```json
{
  "model": "gpt-6.1-sol",
  "instructions": "system prompt",
  "input": [
    { "type": "message", "role": "user", "content": [ { "type": "input_text", "text": "질문" } ] },
    { "type": "reasoning", "id": "rs_1", "summary": [], "encrypted_content": "gAAAA..." },
    { "type": "function_call", "call_id": "call_1", "name": "ExecuteSql", "arguments": "{\"sql\":\"SELECT 1\"}" },
    { "type": "function_call_output", "call_id": "call_1", "output": "rows" }
  ],
  "max_output_tokens": 32768,
  "store": false,
  "reasoning": { "effort": "high" },
  "tools": [
    { "type": "function", "name": "ExecuteSql", "description": "...", "parameters": { "type": "object" }, "strict": false }
  ],
  "tool_choice": "required",
  "parallel_tool_calls": false,
  "text": { "format": { "type": "json_schema", "name": "out", "schema": { "type": "object" }, "strict": true } }
}
```

- 앞 응답의 output item(reasoning·message·function_call)은 받은 순서 그대로 그 assistant turn 자리에 되돌아간다.
  reasoning item 은 `store:false` 응답에 `encrypted_content` 가 기본으로 실려 온다 — `include:["reasoning.encrypted_content"]`
  는 레거시 값이라 싣지 않는다.
- `temperature` 는 설정됐고 effort 가 없거나 `none` 일 때만 싣는다(그 밖에는 OpenAI 가 거부).
- `text.verbosity` 는 `LlmConfig.verbosity` 가 설정됐을 때만.
- image 는 `{ "type": "input_image", "image_url": "data:image/png;base64,...", "detail": "auto" }`.

### Response Body

```json
{
  "status": "completed",
  "output": [
    { "type": "reasoning", "id": "rs_2", "summary": [ { "type": "summary_text", "text": "..." } ], "encrypted_content": "gAAAA..." },
    { "type": "message", "id": "msg_1", "role": "assistant", "phase": "final_answer",
      "content": [ { "type": "output_text", "text": "답" } ] }
  ],
  "usage": {
    "input_tokens": 1200, "output_tokens": 300, "total_tokens": 1500,
    "input_tokens_details": { "cached_tokens": 1024, "cache_write_tokens": 0 },
    "output_tokens_details": { "reasoning_tokens": 120 }
  }
}
```

| wire | `LlmResponse` |
|------|---------------|
| `message.content[].output_text` | `content` |
| `message.content[].refusal` | `content` + `finishReason=CONTENT_FILTER` |
| `function_call` | `toolCalls` (id = `call_id`) |
| `reasoning.summary[].text` | `thinking` |
| `output` 전체 | `rawProviderContent` (`ResponsesOutputItems`) |
| `status:"incomplete"` + `incomplete_details.reason` | `max_output_tokens` → `LENGTH`, `content_filter` → `CONTENT_FILTER` |
| `status:"failed"` | 예외 (`context_length_exceeded` 면 `ContextOverflowException`) |
| `usage.input_tokens` / `output_tokens` / `cached_tokens` / `cache_write_tokens` / `reasoning_tokens` | `TokenUsage` 같은 이름 |

### Streaming (`"stream": true`)

| event | 처리 |
|-------|------|
| `response.output_text.delta`, `response.refusal.delta` | TEXT 조각 |
| `response.reasoning_summary_text.delta` | REASONING 조각 |
| `response.output_item.added` (function_call) / `response.function_call_arguments.delta` | TOOL_USE_PARTIAL 조각 |
| `response.output_item.done` | 완성 item 보관 (종료 event 의 `output` 이 비었을 때 사용) |
| `response.completed`, `response.incomplete` | 최종 `LlmResponse` — 비스트림과 같은 해석 |
| `response.failed`, `error` | 예외 |
| 종료 event 없이 끊김 | 예외 |

---

## 2. Embedding API

> ⚠️ **흡수 후 제거됨 (ADR 0019):** 아래 임베딩 클래스/경로는 quvi-data 흡수 시 死코드로 제거됐다(호출처 0). 이 섹션은 provider wire-format 의 역사 기록일 뿐, quvi-data 에 해당 코드는 없다.

> 구현: `OpenAIEmbeddingRequest`
> 배치 제한: **2048개**

### Endpoint

```
POST {configured_url}
```

### Authentication

```
Authorization: Bearer {API_KEY}
```

### Request Body

```json
{
  "input": ["텍스트1", "텍스트2", ...],
  "model": "text-embedding-3-small",
  "encoding_format": "float"
}
```

### Response Body

```json
{
  "data": [
    { "embedding": [0.1, 0.2, ...] },
    { "embedding": [0.3, 0.4, ...] }
  ]
}
```

**배치 처리**: 2048개 초과 시 자동으로 청크 분할 후 병렬 요청.

---

## 구현 참고사항

- `function_call.arguments` 는 **JSON string** 으로 오며, 파싱이 필요함. 파싱 실패는 `ToolCall.PARSE_ERROR_KEY` 로 표시.
- tool 은 `strict:false` 로 보낸다 — 생략하면 Responses 가 schema 를 strict 로 바꿔 보려 해 선택 인자가 null 로 채워져 온다.
- 출력 형식(`text.format`)은 항상 `strict:true`.
