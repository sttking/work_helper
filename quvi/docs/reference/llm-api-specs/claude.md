# Anthropic Claude API Spec

> **이관됨 (langqv → quvi-data, ADR 0018):** 이 문서는 langqv 용해 전 `langqv/docs/api-specs/` 에서 quvi-data 로 이관됐다. 본문의 **"LangQV" 는 현재 quvi-data 의 `com.daquv.quvi.llm` 모듈**(facade `LlmClient`)을 가리킨다. 패키지 `com.daquv.langqv.*` → `com.daquv.quvi.llm.*`. **per-provider 클래스명(`ClaudeRequest`/`GptRequest`/`GeminiRequest`/`VLLMRequest` 등)은 흡수 과정에서 바뀌었을 수 있으니** 코드 매핑은 `com.daquv.quvi.llm.*` 에서 확인할 것. **임베딩 서브시스템은 흡수 후 死코드로 제거됨(ADR 0019)** — 임베딩 섹션은 wire-format 역사 참고용. 전체 출처·매핑: [README](./README.md).

> 이 문서는 LangQV가 **현재 구현하고 있는** Anthropic Claude API 스펙을 기록합니다.
> 최신 스펙과 비교가 필요하면 아래 공식 문서 링크를 참조하세요.

## 공식 문서 링크

- Messages API: https://docs.anthropic.com/en/api/messages
- Tool Use: https://docs.anthropic.com/en/docs/build-with-claude/tool-use/overview
- Extended Thinking: https://platform.claude.com/docs/en/build-with-claude/extended-thinking
- Adaptive Thinking (Opus 4.6): https://platform.claude.com/docs/en/build-with-claude/adaptive-thinking
- Models: https://docs.anthropic.com/en/docs/about-claude/models

---

## 1. LLM - Simple Call

> 구현: `ClaudeRequest.callClaudeApi()`
> 응답 DTO: `ClaudeResponseDto`

### Endpoint

```
POST https://api.anthropic.com/v1/messages
```

### Authentication

```
x-api-key: {API_KEY}
anthropic-version: 2023-06-01
```

### Request Body

```json
{
  "model": "claude-sonnet-4-5-20250929",
  "max_tokens": 1024,
  "messages": [
    {
      "role": "user",
      "content": "프롬프트 텍스트"
    }
  ]
}
```

| 필드 | 타입 | LlmConfig 매핑 | 설명 |
|------|------|----------------|------|
| `model` | string | `modelName` | 모델 이름 |
| `max_tokens` | int | `maxTokens` | 최대 출력 토큰 수 |
| `messages` | array | - | 메시지 배열 |

### Response Body

```json
{
  "id": "msg_xxx",
  "type": "message",
  "role": "assistant",
  "model": "claude-sonnet-4-5-20250929",
  "content": [
    {
      "type": "text",
      "text": "응답 텍스트"
    }
  ],
  "stop_reason": "end_turn",
  "stop_sequence": null,
  "usage": {
    "input_tokens": 100,
    "cache_creation_input_tokens": 0,
    "cache_read_input_tokens": 0,
    "output_tokens": 50,
    "service_tier": "standard"
  }
}
```

**성공 판정**: `error == null && content != null && !empty`
**텍스트 추출**: `content[].type == "text"` → `text`

---

## 2. LLM - Structured Call

> 구현: `ClaudeRequest.callClaudeApiStructured()`
> 응답 DTO: `ClaudeResponseDto`

### Endpoint

```
POST https://api.anthropic.com/v1/messages
```

### Authentication

```
x-api-key: {API_KEY}
anthropic-version: 2023-06-01
```

### Request Body

```json
{
  "model": "claude-sonnet-4-5-20250929",
  "max_tokens": 4096,
  "system": "시스템 프롬프트 (top-level 필드)",
  "messages": [
    {
      "role": "user",
      "content": "사용자 메시지"
    },
    {
      "role": "assistant",
      "content": [
        { "type": "text", "text": "텍스트 (optional)" },
        {
          "type": "tool_use",
          "id": "toolu_xxx",
          "name": "tool_name",
          "input": { "key": "value" }
        }
      ]
    },
    {
      "role": "user",
      "content": [
        {
          "type": "tool_result",
          "tool_use_id": "toolu_xxx",
          "content": "tool 실행 결과"
        }
      ]
    }
  ],
  "tools": [
    {
      "name": "tool_name",
      "description": "설명",
      "input_schema": { "type": "object", "properties": { ... } }
    }
  ],
  "tool_choice": { "type": "auto" }
}
```

### Claude 고유 스펙 (다른 프로바이더와 다른 점)

| 항목 | Claude 방식 | OpenAI/vLLM 방식 |
|------|------------|-----------------|
| system prompt | top-level `system` 필드 | `messages[].role == "system"` |
| tool 정의 스키마 키 | `input_schema` | `parameters` |
| tool 응답 role | `user` + `tool_result` content block | `tool` role |
| tool_use 응답 | content block `type: "tool_use"` | `tool_calls` 배열 |
| tool 인자 | `input` (이미 파싱된 object) | `arguments` (JSON string) |
| tool_choice | `{ "type": "auto" }` (object) | `"auto"` (string) |

### Response Body (tool_use 포함)

```json
{
  "id": "msg_xxx",
  "type": "message",
  "role": "assistant",
  "content": [
    {
      "type": "text",
      "text": "텍스트 응답 (optional)"
    },
    {
      "type": "tool_use",
      "id": "toolu_xxx",
      "name": "tool_name",
      "input": { "key": "value" }
    }
  ],
  "stop_reason": "tool_use",
  "usage": {
    "input_tokens": 100,
    "output_tokens": 50
  }
}
```

**tool_use 판정**: `content[].type == "tool_use"`
**인자 파싱**: `input` 필드가 이미 **파싱된 Map** (JSON string이 아님)

### Error Response

```json
{
  "error": {
    "type": "error",
    "error": {
      "type": "invalid_request_error",
      "message": "에러 메시지"
    }
  }
}
```

에러 구조가 **중첩**되어 있음: `error.error.message`

---

## Thinking (Extended Thinking)

### 현재 구현 상태: 구현 완료

LangQV는 Claude의 Extended Thinking 기능을 **구현하고 있습니다**.

### 지원 모델 (2026-05-06 기준)

| 모델 | ID | 비고 |
|------|-----|------|
| Claude Opus 4.7 | `claude-opus-4-7` | 최신, **adaptive thinking 전용** (manual `budget_tokens` 미지원) |
| Claude Sonnet 4.6 | `claude-sonnet-4-6` | extended + adaptive thinking 모두 지원 |
| Claude Haiku 4.5 | `claude-haiku-4-5-20251001` | extended thinking 지원 (adaptive 미지원) |
| Claude Opus 4.6 | `claude-opus-4-6` | legacy. **adaptive thinking 권장**, manual mode deprecated |
| Claude Opus 4.5 | `claude-opus-4-5-20251101` | legacy |
| Claude Opus 4.1 | `claude-opus-4-1-20250805` | legacy |
| Claude Opus 4 | `claude-opus-4-20250514` | **deprecated**, 2026-06-15 retire 예정 |
| Claude Sonnet 4.5 | `claude-sonnet-4-5-20250929` | legacy |
| Claude Sonnet 4 | `claude-sonnet-4-20250514` | **deprecated**, 2026-06-15 retire 예정 |
| Claude Sonnet 3.7 | `claude-3-7-sonnet-20250219` | deprecated, **full thinking 반환** (요약 아님) |

### 설정 방법

#### Manual mode (Claude 4 모델)

```json
{
  "model": "claude-sonnet-4-5",
  "max_tokens": 16000,
  "thinking": {
    "type": "enabled",
    "budget_tokens": 10000
  },
  "messages": [...]
}
```

| 필드 | 타입 | 설명 |
|------|------|------|
| `thinking.type` | string | `enabled` / `disabled` |
| `thinking.budget_tokens` | int | thinking에 할당할 최대 토큰 수 |

**`budget_tokens` 제약**:
- 최소값: **1,024**
- `max_tokens`보다 작아야 함 (단, interleaved thinking + tool use 시에는 초과 가능, 전체 context window까지)
- Opus 4.6에서는 **deprecated** (adaptive thinking 사용 권장)
- **Opus 4.7은 manual budget 자체를 미지원** — adaptive thinking만 사용 가능

#### Adaptive thinking (Opus 4.7 / 4.6, Sonnet 4.6 권장)

```json
{
  "model": "claude-opus-4-7",
  "max_tokens": 16000,
  "thinking": {
    "type": "adaptive"
  },
  "messages": [...]
}
```

`budget_tokens` 대신 별도 effort 파라미터로 thinking 깊이를 제어. Opus 4.7은 adaptive 전용이며, Sonnet 4.6은 adaptive와 manual extended thinking을 모두 허용.

### Thinking 설정 시 Output 변화

thinking이 활성화되면 응답의 `content[]`에 **thinking 블록**이 추가됩니다:

```json
{
  "content": [
    {
      "type": "thinking",
      "thinking": "추론 과정 요약 텍스트...",
      "signature": "WaUjzkypQ2mUEVM36O2Txu..."
    },
    {
      "type": "text",
      "text": "최종 응답"
    }
  ]
}
```

| 변화 항목 | 설명 |
|----------|------|
| `content[].type == "thinking"` | 추론 과정이 별도 content block으로 포함 |
| `thinking` 필드 | Claude 4 모델: **요약된** thinking. Sonnet 3.7만 full thinking 반환 |
| `signature` 필드 | thinking block 검증용 서명 (tool use 시 원본 그대로 전달 필수) |
| `content[].type == "redacted_thinking"` | 안전 시스템에 의해 암호화된 thinking (간헐적 발생) |

> **중요**: Claude 4 모델은 full thinking이 아닌 **요약**을 반환합니다. 과금은 원본 thinking 토큰 기준.

### LangQV 구현 상세

| 항목 | 상태 | 설명 |
|------|------|------|
| thinking config 전달 (manual) | **O** | `LlmConfig.thinkingBudget > 0` 이고 모델이 manual 지원 시 → `thinking.type: "enabled"`, `thinking.budget_tokens: N` |
| thinking config 전달 (adaptive) | **O** | 모델이 adaptive-only(현재 `claude-opus-4-7`, `claude-mythos-preview`)이고 thinkingBudget>0 또는 effortLevel 설정 시 → `thinking.type: "adaptive"`, `thinking.display: "summarized"`. `effortLevel` 있으면 `output_config.effort: <level>` 추가. manual `enabled` 강제 전송 방지로 400 reject 회피 |
| temperature 생략 | **O** | thinking 활성화 시 (manual/adaptive 모두) `temperature` 파라미터 생략 (Claude API 제약) |
| thinking content block 추출 | **O** | `content[].type == "thinking"` → `thinking` 필드 추출, `LlmResponse.thinking`에 저장 |
| `LlmResponse.thinking` 반환 | **O** | `ofText(content, thinking, rawResponse)`, `ofToolCalls(toolCalls, content, thinking, rawResponse)` 사용 |
| `LlmResponse.hasThinking()` | **O** | thinking 존재 여부 확인 메서드 |
| `ClaudeResponseDto.Content.thinking` 필드 | **O** | thinking 타입 content block의 사고 내용 파싱 |

### 제약 사항

| 항목 | 제약 |
|------|------|
| `temperature` | **변경 불가** (thinking 활성화 시) — LangQV에서 자동으로 생략 |
| `top_k` | **변경 불가** |
| `top_p` | 0.95~1.0 범위만 허용 |
| response prefill | **불가** |
| `tool_choice` | LangQV `ToolChoice` sealed type → Claude wire format 변환은 `ClaudeRequestBuilder` 내 `ToolChoiceMappers.toClaude()` 가 담당. `ToolChoice.AUTO` → `{type:"auto"}`, `ToolChoice.REQUIRED` → `{type:"any"}`, `ToolChoice.NONE` → `{type:"none"}`, `ToolChoice.specific(name)` → `{type:"tool", name}`. 추가로 `LlmRequest.parallelToolCalls=false` 박으면 `tool_choice.disable_parallel_tool_use=true` 자동 추가 |

### Tool Use와 Thinking

- thinking + tool use 시, **thinking block을 tool result와 함께 원본 그대로 다시 전달**해야 함
- thinking block의 순서나 내용을 변경하면 안 됨
- Interleaved thinking (Claude 4): tool result 수신 후 추가 thinking 가능 (beta header `interleaved-thinking-2025-05-14` 필요, Opus 4.6은 adaptive에서 자동)

### Streaming

streaming 시 `thinking_delta` 이벤트로 thinking 내용이 전달됩니다:

```json
{"type": "content_block_start", "content_block": {"type": "thinking", "thinking": ""}}
{"type": "content_block_delta", "delta": {"type": "thinking_delta", "thinking": "추론 과정..."}}
{"type": "content_block_delta", "delta": {"type": "signature_delta", "signature": "EqQBCgIYAh..."}}
{"type": "content_block_stop"}
```

### 구현 완료 사항

- `LlmConfig.thinkingBudget > 0` 시 request body에 `thinking: { type: "enabled", budget_tokens: N }` 추가
- thinking 활성화 시 `temperature` 파라미터 자동 생략 (Claude API 제약)
- `ClaudeResponseDto.Content`에 `thinking` 필드 추가 (`type == "thinking"` content block 파싱)
- `LlmResponse`에 `thinking` 필드 추가, `hasThinking()` 메서드 추가
- `LlmResponse.ofText(content, thinking, rawResponse)` 및 `LlmResponse.ofToolCalls(toolCalls, content, thinking, rawResponse)` 오버로드 사용

---

## 구현 참고사항

- `anthropic-version` 헤더가 **필수** (현재 `2023-06-01` 사용)
- `system` prompt는 messages 배열이 아닌 **top-level 필드**로 전달
- messages 내 `role == "system"` 메시지는 무시됨 (top-level system으로 처리)
- tool result는 `role: "user"` + `content: [{ type: "tool_result" }]` 형식
- Claude의 `input`은 이미 파싱된 object이므로 별도 JSON 파싱 불필요
- `response_format`은 Anthropic 공식 Structured Outputs 스펙대로 `output_config.format = { type: "json_schema", schema: {...} }` 형식으로 전달 (Opus 4.5+, Sonnet 4.5+, Haiku 4.5+에서 GA)

---

## Image input (multimodal)

`LlmMessage.userMultimodal(List<LlmContent>)`로 `TextPart` + `ImagePart` 조합을 전달하면 Claude content block 포맷으로 변환된다.

**Wire 포맷**
```json
{
  "role": "user",
  "content": [
    { "type": "text", "text": "describe this image" },
    {
      "type": "image",
      "source": {
        "type": "base64",
        "media_type": "image/png",
        "data": "<base64>"
      }
    }
  ]
}
```

- `ImagePart.getData()`의 raw bytes가 request build 시 base64로 인코딩된다 (`toBase64()`).
- `media_type`은 `image/png | image/jpeg | image/webp | image/gif` 지원 (Anthropic 공식).
- parts가 비어 있으면 기존 `content: String` 경로가 유지된다 (하위 호환).
