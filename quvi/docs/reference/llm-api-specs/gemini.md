# Google Gemini API Spec

> **이관됨 (langqv → quvi-data, ADR 0018):** 이 문서는 langqv 용해 전 `langqv/docs/api-specs/` 에서 quvi-data 로 이관됐다. 본문의 **"LangQV" 는 현재 quvi-data 의 `com.daquv.quvi.llm` 모듈**(facade `LlmClient`)을 가리킨다. 패키지 `com.daquv.langqv.*` → `com.daquv.quvi.llm.*`. **per-provider 클래스명(`ClaudeRequest`/`GptRequest`/`GeminiRequest`/`VLLMRequest` 등)은 흡수 과정에서 바뀌었을 수 있으니** 코드 매핑은 `com.daquv.quvi.llm.*` 에서 확인할 것. **임베딩 서브시스템은 흡수 후 死코드로 제거됨(ADR 0019)** — 임베딩 섹션은 wire-format 역사 참고용. 전체 출처·매핑: [README](./README.md).

> 이 문서는 LangQV가 **현재 구현하고 있는** Google Gemini API 스펙을 기록합니다.
> 최신 스펙과 비교가 필요하면 아래 공식 문서 링크를 참조하세요.

## 공식 문서 링크

- Gemini API (API Key): https://ai.google.dev/gemini-api/docs
- Vertex AI (Service Account): https://cloud.google.com/vertex-ai/generative-ai/docs/reference/rest
- Google Gen AI SDK (Java): https://github.com/googleapis/java-genai
- Function Calling: https://ai.google.dev/gemini-api/docs/function-calling
- Thinking: https://ai.google.dev/gemini-api/docs/thinking
- Embedding: https://ai.google.dev/gemini-api/docs/embeddings
- Models: https://ai.google.dev/gemini-api/docs/models

---

## 모델 목록 (2026-03-26 기준)

### Gemini 3 Series

| 모델 ID | 설명 | 비고 |
|---------|------|------|
| `gemini-3.1-pro-preview` | 고급 추론, 에이전트, 코딩 | Preview |
| `gemini-3-flash-preview` | Frontier급 성능, 저비용 | Preview |
| `gemini-3.1-flash-lite-preview` | Frontier 성능, 효율 최적화 | Preview |

### Gemini 2.5 Series

| 모델 ID | 설명 | 비고 |
|---------|------|------|
| `gemini-2.5-pro` | 가장 고급, 복잡한 태스크 | Stable |
| `gemini-2.5-flash` | 가성비, 저지연 | Stable |
| `gemini-2.5-flash-lite` | 최고 속도, 최저 비용 | Stable |
| `gemini-2.5-flash-preview` | Flash preview 버전 | Preview |

### Gemini 2.0 Series (Deprecated)

| 모델 ID | 설명 |
|---------|------|
| `gemini-2.0-flash` | 1M 토큰 컨텍스트 |
| `gemini-2.0-flash-lite` | 비용 최적화 (function calling 미지원) |

---

## 인증 방식

LangQV는 Gemini에 대해 **두 가지 인증 방식**을 지원합니다.

| AuthType | 방식 | 사용 클래스/SDK |
|----------|------|----------------|
| `API_KEY` | header `x-goog-api-key` (URL 에 싣지 않는다 — 로그·proxy access log 에 남지 않게) | Java HttpClient (직접 HTTP) |
| `SERVICE_ACCOUNT` | JSON Key File → OAuth2 | Google Gen AI SDK (`com.google.genai.Client`) |

---

## 1. LLM - Simple Call (API Key 방식, HTTP 직접 호출)

> 구현: `GeminiRequest.tryApiKeyAuth()`
> 응답 DTO: `GeminiResponseDto`

### Endpoint

```
POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent
x-goog-api-key: {API_KEY}
```

### Request Body

```json
{
  "contents": [
    {
      "parts": [
        { "text": "프롬프트 텍스트" }
      ]
    }
  ],
  "generationConfig": {
    "temperature": 0.1,
    "maxOutputTokens": 1000,
    "thinkingConfig": {
      "thinkingBudget": 1000
    }
  }
}
```

### Thinking (상세)

> 공식 문서: https://ai.google.dev/gemini-api/docs/thinking

Gemini의 thinking은 모델 세대에 따라 설정 방식이 다릅니다. `thinkingLevel`과 `thinkingBudget`은 **상호 배타적**이며, 동시에 사용할 수 없습니다.

#### 지원 모델 및 설정 방식

| 모델 세대 | 설정 파라미터 | 비고 |
|-----------|-------------|------|
| **Gemini 3** (3.1 Pro, 3 Flash, 3.1 Flash-Lite) | `thinkingLevel` | level 기반 제어 |
| **Gemini 2.5** (Pro, Flash, Flash Preview, Flash Lite) | `thinkingBudget` | token budget 기반 제어 |

> **주의**: Gemini 3 모델에 `thinkingBudget`을 사용하면 하위 호환성 목적으로 수락되지만, 예상치 못한 성능 저하가 발생할 수 있습니다. Gemini 3에는 반드시 `thinkingLevel`을 사용하세요.

#### thinkingLevel (Gemini 3 전용)

| Level | Gemini 3.1 Pro | Gemini 3 Flash | Gemini 3.1 Flash-Lite | 설명 |
|-------|:---:|:---:|:---:|------|
| `MINIMAL` | X | O | O (기본값) | 지연 시간 최소화; 최소한의 thinking |
| `LOW` | O | O | O | 간단한 지시 수행에 적합 |
| `MEDIUM` | O | O | O | 균형 잡힌 추론 |
| `HIGH` | O (기본값, Dynamic) | O (기본값, Dynamic) | Dynamic | 추론 깊이 최대화 |

> **Gemini 3.1 Pro는 thinking을 비활성화할 수 없습니다** (LOW가 최소).
> **Gemini 3 Flash/Flash-Lite**: `MINIMAL` 설정은 thinking 가능성을 줄이지만 완전히 비활성화를 보장하지 않습니다.

#### thinkingBudget (Gemini 2.5 전용)

| 모델 | 범위 | 비활성화 |
|------|------|---------|
| Gemini 2.5 Pro | 128 ~ 32,768 | **불가** (최소 128) |
| Gemini 2.5 Flash | 0 ~ 24,576 | 가능 (`0`) |
| Gemini 2.5 Flash Preview | 0 ~ 24,576 | 가능 (`0`) |
| Gemini 2.5 Flash Lite | 512 ~ 24,576 | 가능 (`0`), 기본값: thinking 비활성 |

- `-1` 설정 시: 모델이 동적으로 budget을 결정
- 프롬프트에 따라 budget을 초과(overflow)하거나 미달(underflow)할 수 있음

#### includeThoughts 파라미터

| 파라미터 | 타입 | 설명 |
|---------|------|------|
| `includeThoughts` | boolean | thought **요약**을 응답에 포함할지 여부 |

> thought는 모델의 원본 사고 과정이 아닌 **요약(summary)** 입니다. Streaming 시에는 **rolling incremental summary**로 전달됩니다.

#### LangQV의 ThinkingConfig 구현

| 조건 | API_KEY HTTP 방식 전달값 | SDK 방식 | 설명 |
|------|------------------------|---------|------|
| `effortLevel` 설정됨 | `{ "includeThoughts": true, "thinking_level": "{LEVEL}" }` | `builder.includeThoughts(true).thinkingLevel("{LEVEL}")` | Gemini 3: thinking level 사용 |
| `thinkingBudget > 0` | `{ "thinkingBudget": N }` | `builder.thinkingBudget(N)` | Gemini 2.5: token budget 지정 |
| `thinkingBudget == 0` | `{ "thinkingBudget": 0 }` | `builder.thinkingBudget(0)` | thinking 비활성화 (2.5 Flash만) |
| `thinkingBudget < 0` (기본값) | `{ "thinkingBudget": -1 }` | `builder.thinkingBudget(-1)` | 동적 할당 |

> **참고**: simple/structured 모두 REST 공식 스펙에 맞춰 `thinkingLevel` (camelCase)로 전달합니다. 과거 simple 경로에서 snake_case로 전달하던 이슈는 수정됨.

### Thinking 설정 시 Output 변화

thinking이 활성화되면 응답의 `parts[]`에 **thought 파트**가 추가됩니다:

```json
{
  "candidates": [
    {
      "content": {
        "parts": [
          {
            "text": "모델의 내부 추론 과정 요약...",
            "thought": true
          },
          {
            "text": "최종 응답 텍스트"
          }
        ],
        "role": "model"
      }
    }
  ],
  "usageMetadata": {
    "promptTokenCount": 100,
    "candidatesTokenCount": 200,
    "totalTokenCount": 300,
    "thoughtsTokenCount": 150
  }
}
```

| 변화 항목 | 설명 |
|----------|------|
| `parts[].thought == true` | 해당 part가 thinking 내용임을 표시 |
| `parts[].text` (thought part) | 원본 사고가 아닌 **요약(summary)** |
| `usageMetadata.thoughtsTokenCount` | thinking에 사용된 토큰 수 (과금 대상) |

---

## Thinking + Function Calling (Thought Signature)

> **이 섹션은 multi-turn function calling의 정확성에 직접적으로 영향을 미칩니다.**

thinking과 function calling을 함께 사용할 때, 모델 응답에 포함된 **thought signature**를 반드시 보존하여 다음 turn에 전달해야 합니다.

### Thought Signature 규칙

| 항목 | Gemini 2.5 | Gemini 3 |
|------|-----------|----------|
| signature 반환 대상 | function declaration이 포함된 요청에만 | **모든 종류의 part**에 대해 반환 가능 |
| 보존 의무 | function calling 시 필수 | **항상 필수** |

### 보존 방법

1. 모델 응답의 **모든 part를 그대로** 다음 turn에 포함시킨다
2. signature가 포함된 part를 **연결(concatenate)하지 않는다**
3. signature가 있는 part와 없는 part를 **병합(merge)하지 않는다**
4. Google Gen AI SDK 사용 시 자동 처리됨; REST API 또는 대화 히스토리 수동 관리 시에만 주의 필요

### Function Call `id` (Gemini 3 신규)

Gemini 3 모델은 모든 function call에 **고유 `id`를 생성**합니다. function response를 돌려줄 때 이 `id`를 반드시 포함해야 합니다.

| 항목 | Gemini 2.5 이하 | Gemini 3 |
|------|----------------|----------|
| function call 식별 | name으로 식별 | **고유 `id` 필드** 생성 |
| function response 매칭 | name 기반 | **`id` 기반** (SDK 자동 처리) |
| 병렬 function call | name 기반 매칭 → 순서 중요 | id 기반 매칭 → **순서 무관** |

> **quvi-data 처리**: 받은 `functionCall.id` 를 ToolCall id 로 쓰고(없으면 함수 이름), tool 결과를 돌려줄 때 `functionResponse` 에 짝이 되는 호출의 `name` 과 같은 `id` 를 싣는다(HTTP·SDK·stream 모두). id 를 받지 않은 호출에는 wire 에 `id` 를 싣지 않는다.

---

### 현재 구현 상태

| 항목 | 상태 | 설명 |
|------|------|------|
| thinkingConfig 전달 (Simple, API_KEY) | **O** | `buildGeminiRequest()`에서 generationConfig에 포함 |
| thinkingConfig 전달 (Simple, SDK) | **O** | `tryJsonKeyAuth()`에서 ThinkingConfig 빌더 사용 |
| thinkingConfig 전달 (Structured, SDK) | **O** | `callGeminiApiStructuredWithSdk()`에서 `buildThinkingConfig()` 사용 |
| thinkingConfig 전달 (Structured, API_KEY) | **O** | `buildGeminiStructuredRequest()`의 generationConfig에 thinkingConfig 포함 |
| toolConfig 전달 (Structured, API_KEY) | **O** | `buildGeminiStructuredRequest()`에서 toolConfig/functionCallingConfig 포함 |
| thought 파트 구분 (HTTP) | **O** | `parts[].thought == true` 파트를 thinking으로 분리, 나머지를 텍스트로 추출 |
| thought 파트 구분 (SDK) | **O** | `part.thought().orElse(false)` 로 thought 파트 구분, thinking 내용 추출 |
| `GeminiResponseDto.Part.thought` 필드 | **O** | `Boolean thought` 필드 구현, `getAnswerText()`가 thought 아닌 text 파트 전부를 이어 붙임 |
| `LlmResponse.thinking` 반환 | **O** | HTTP/SDK 모두 `ofText(content, thinking, rawResponse)`, `ofToolCalls(toolCalls, content, thinking, rawResponse)` 사용 |
| thought signature 보존 (SDK) | **O** | 응답 `Content` 를 다음 turn 에 그대로 재전송 (`functionCalls()` 실패 시 raw JSON fallback 도 동일) |
| thought signature 보존 (HTTP) | **O** | 응답 content Map(비스트림) / part 별 signature 를 담은 Map(스트림)을 다음 turn 에 그대로 재전송 |
| function call `id` 매칭 (Gemini 3) | **O** | ToolCall id = `functionCall.id`(없으면 name), `functionResponse` 에 같은 `id` |

### Response Body

```json
{
  "candidates": [
    {
      "content": {
        "parts": [
          { "text": "응답 텍스트" }
        ],
        "role": "model"
      },
      "finishReason": "STOP"
    }
  ],
  "usageMetadata": {
    "promptTokenCount": 100,
    "candidatesTokenCount": 50,
    "totalTokenCount": 150,
    "thoughtsTokenCount": 0
  },
  "modelVersion": "gemini-2.5-flash-preview-05-20"
}
```

**성공 판정**: `error == null && candidates != null && candidates[0].content != null`
**텍스트 추출**: `candidates[0].content.parts[0].text`

---

## 2. LLM - Simple Call (Service Account 방식, Gen AI SDK)

> 구현: `GeminiRequest.tryJsonKeyAuth()`
> SDK: `com.google.genai.Client` (google-genai 1.28.0)

SDK를 통해 호출하므로 HTTP request를 직접 구성하지 않음.

```java
// SDK 초기화
Client client = Client.builder()
    .project(projectId)
    .vertexAI(true)
    .credentials(credentials)
    .build();

// 호출
GenerateContentConfig config = GenerateContentConfig.builder()
    .temperature(0.1f)
    .maxOutputTokens(1000)
    .thinkingConfig(thinkingConfig)
    .build();

GenerateContentResponse response = client.models
    .generateContent(modelName, prompt, config);

String text = response.text();
```

---

## 3. LLM - Structured Call (API Key 방식, HTTP 직접 호출)

> 구현: `GeminiRequest.callGeminiApiStructured()` (API_KEY 분기)
> 응답 DTO: `GeminiResponseDto`

### Endpoint

```
POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent
x-goog-api-key: {API_KEY}
```

### Request Body

```json
{
  "system_instruction": {
    "parts": [
      { "text": "시스템 프롬프트" }
    ]
  },
  "contents": [
    {
      "role": "user",
      "parts": [{ "text": "사용자 메시지" }]
    },
    {
      "role": "model",
      "parts": [
        { "text": "텍스트 (optional)" },
        {
          "functionCall": {
            "name": "tool_name",
            "id": "unique_id",
            "args": { "key": "value" }
          }
        }
      ]
    },
    {
      "role": "user",
      "parts": [
        {
          "functionResponse": {
            "name": "tool_name",
            "id": "unique_id",
            "response": { "result": "tool 실행 결과" }
          }
        }
      ]
    }
  ],
  "tools": [
    {
      "functionDeclarations": [
        {
          "name": "tool_name",
          "description": "설명",
          "parameters": { "type": "object", "properties": { ... } }
        }
      ]
    }
  ],
  "toolConfig": {
    "functionCallingConfig": {
      "mode": "AUTO"
    }
  },
  "generationConfig": {
    "temperature": 0.1,
    "maxOutputTokens": 1000,
    "thinkingConfig": {
      "thinkingBudget": 1000
    },
    "responseMimeType": "application/json",
    "responseSchema": { ... }
  }
}
```

### Gemini 고유 스펙 (다른 프로바이더와 다른 점)

| 항목 | Gemini 방식 | OpenAI/vLLM 방식 |
|------|------------|-----------------|
| system prompt | `system_instruction.parts[].text` | `messages[].role == "system"` |
| assistant role | `"model"` | `"assistant"` |
| tool 정의 wrapper | `tools[].functionDeclarations[]` | `tools[].function` |
| tool call 응답 | `parts[].functionCall` | `message.tool_calls[]` |
| tool call ID | Gemini 3: `id` 필드 존재 / Gemini 2.5 이하: 없음 (name 식별) | `id` 필드 존재 |
| tool result | `parts[].functionResponse` | `role: "tool"` |
| tool result wrapper | `{ "name": "...", "id": "...", "response": { "result": "..." } }` | `{ "content": "...", "tool_call_id": "..." }` |
| structured output | `generationConfig.responseMimeType` + `responseSchema` | `response_format.json_schema` |

### functionCallingConfig 모드

| 모드 | 설명 | 비고 |
|------|------|------|
| `AUTO` (기본값) | 모델이 function call 여부를 자율 결정 | |
| `ANY` | 항상 function call 생성 강제 | `allowedFunctionNames`로 제한 가능 |
| `NONE` | function call 완전 금지 | |
| `VALIDATED` (Preview) | 스키마 준수를 보장하며 function call | `allowedFunctionNames` 지원 |

### Temperature 권장값 (Gemini 3)

> Gemini 3 모델에서는 function calling 시 **`temperature`를 기본값 `1.0`으로 유지**하는 것을 강력히 권장합니다. 낮은 temperature는 예상치 못한 동작을 유발할 수 있습니다.

### Response Body (functionCall 포함)

```json
{
  "candidates": [
    {
      "content": {
        "parts": [
          { "text": "텍스트 (optional)" },
          {
            "functionCall": {
              "name": "tool_name",
              "id": "unique_id",
              "args": { "key": "value" }
            }
          }
        ],
        "role": "model"
      },
      "finishReason": "STOP"
    }
  ]
}
```

**functionCall 판정**: raw JSON에서 `parts[].functionCall` 존재 여부로 판단
**인자 파싱**: `args`가 이미 **파싱된 object** (JSON string이 아님)
**tool ID**: Gemini 3은 고유 `id` 포함 / Gemini 2.5 이하는 **name을 ID로 사용**

### 병렬 Function Calling

Gemini 3은 한 turn에 **여러 function call을 동시에 발행**할 수 있습니다. 결과를 돌려줄 때 순서는 무관하며, `id`로 매칭합니다.

```json
{
  "role": "model",
  "parts": [
    { "functionCall": { "name": "getWeather", "id": "fc_1", "args": { "city": "Seoul" } } },
    { "functionCall": { "name": "getTime", "id": "fc_2", "args": { "timezone": "KST" } } }
  ]
}
```

### Multimodal Function Response (Gemini 3)

Gemini 3는 function response에 **멀티모달 컨텐츠** (이미지, PDF, 텍스트)를 포함할 수 있습니다.

---

## 4. LLM - Structured Call (Service Account 방식, Gen AI SDK)

> 구현: `GeminiRequest.callGeminiApiStructuredWithSdk()`
> SDK: `com.google.genai.Client`

```java
// Messages → SDK Content 변환
List<Content> contents = convertMessagesToSdkContents(messages);

GenerateContentConfig config = GenerateContentConfig.builder()
    .temperature(0.1f)
    .maxOutputTokens(1000)
    .systemInstruction(Content.fromParts(Part.fromText(systemPrompt)))
    .thinkingConfig(thinkingConfig)
    .responseMimeType("application/json")       // structured output
    .responseJsonSchema(schema)                  // structured output
    .tools(sdkTools)                             // function calling
    .toolConfig(ToolConfig.builder()
        .functionCallingConfig(FunctionCallingConfig.builder()
            .mode(FunctionCallingConfigMode.Known.AUTO)
            .build())
        .build())
    .build();

GenerateContentResponse response = client.models
    .generateContent(modelName, contents, config);
```

### SDK에서의 role 매핑

| LlmMessage role | SDK Content role | 비고 |
|----------------|-----------------|------|
| `user` | `user` | `Part.fromText()` |
| `assistant` | `model` | `Part.fromText()` + `Part.fromFunctionCall()` |
| `tool` | `user` | `FunctionResponse`(짝이 되는 호출의 `name`, 받은 `id`, responseMap) |

### SDK FunctionCallingConfigMode 매핑

`GeminiSdkDelegate.buildSdkToolConfig()` 가 `ToolChoice` 를 SDK type 으로 변환:

| `ToolChoice` | SDK Mode | allowedFunctionNames |
|---|---|---|
| `Auto` (null 도 동일) | (미설정 — SDK 기본값) | — |
| `Required` | `ANY` | — |
| `None` | `NONE` | — |
| `Specific(name)` | `ANY` | `[name]` |

---

## 5. Embedding API

> ⚠️ **흡수 후 제거됨 (ADR 0019):** 아래 임베딩 클래스/경로는 quvi-data 흡수 시 死코드로 제거됐다(호출처 0). 이 섹션은 provider wire-format 의 역사 기록일 뿐, quvi-data 에 해당 코드는 없다.

> 구현: `GeminiEmbeddingRequest`
> 배치 제한: **100개**

### 5-1. API Key 방식 (batchEmbedContents)

#### Endpoint

```
POST {configured_url}?key={API_KEY}
```

#### Request Body

```json
{
  "requests": [
    {
      "model": "models/gemini-embedding-001",
      "content": {
        "parts": [{ "text": "텍스트1" }]
      },
      "output_dimensionality": 768
    },
    {
      "model": "models/gemini-embedding-001",
      "content": {
        "parts": [{ "text": "텍스트2" }]
      },
      "output_dimensionality": 768
    }
  ]
}
```

`output_dimensionality`는 `EmbeddingConfig.outputDimensionality`가 설정된 경우에만 포함.

#### Response Body

```json
{
  "embeddings": [
    { "values": [0.1, 0.2, ...] },
    { "values": [0.3, 0.4, ...] }
  ]
}
```

### 5-2. Service Account 방식 (Vertex AI predict)

#### Endpoint

```
POST https://{location}-aiplatform.googleapis.com/v1/projects/{project}/locations/{location}/publishers/google/models/{model}:predict
```

#### Authentication

```
Authorization: Bearer {ACCESS_TOKEN}
```

Access Token은 Service Account credentials에서 `refreshIfExpired()` 후 획득.

#### Request Body

```json
{
  "instances": [
    { "content": "텍스트1" },
    { "content": "텍스트2" }
  ],
  "parameters": {
    "outputDimensionality": 768
  }
}
```

`parameters`는 `outputDimensionality`가 설정된 경우에만 포함.

#### Response Body

```json
{
  "predictions": [
    {
      "embeddings": {
        "values": [0.1, 0.2, ...]
      }
    }
  ]
}
```

**배치 처리**: 100개 초과 시 자동으로 청크 분할 후 병렬 요청.
**fallback**: Service Account 인증 실패 시 API Key 방식으로 자동 fallback.

---

## 6. Vertex AI OpenAI-compatible endpoint & Model Garden

Vertex AI는 native Gemini API(`generateContent`, §2/§4에서 LangQV가 SDK로 호출) 외에, **OpenAI Chat Completions 와이어 포맷을 그대로 받는** 호환 엔드포인트를 별도로 제공한다. 같은 엔드포인트로 (a) Gemini 모델, (b) Model Garden의 MaaS open 모델, (c) Vertex endpoint에 self-deploy한 모델을 모두 호출할 수 있다. 즉 동일 Vertex 프로젝트/인증 위에 **두 와이어 포맷**(native Gemini · OpenAI 호환)이 공존한다.

> **구현 상태 (LangQV 1.9.0~)**: 이 OpenAI-compatible 경로는 **`modelType=vertex`** 로 구현됨 (`llm/vertex/VertexClient`). native Gemini 풀 기능(thinking/thought signature 등)이 필요하면 기존 **`modelType=gemini`** (§2/§4 SDK)를 그대로 쓴다 — `vertex` 는 그 대체가 아니라 **Model Garden/MaaS open 모델 접근 + OpenAI 와이어 호환**이 주목적이다. 매핑은 아래 [구현 현황](#구현-현황-langqv-190) 참고.

### 공식 문서 링크

- OpenAI 라이브러리로 Vertex 호출: https://cloud.google.com/vertex-ai/generative-ai/docs/migrate/openai/overview
- 인증/credentials: https://cloud.google.com/vertex-ai/generative-ai/docs/migrate/openai/auth-and-credentials
- `chat.completions` REST 레퍼런스: https://cloud.google.com/vertex-ai/generative-ai/docs/reference/rest/v1/projects.locations.endpoints.chat/completions
- MaaS open 모델 호출: https://cloud.google.com/vertex-ai/generative-ai/docs/maas/call-open-model-apis
- Model Garden 모델 사용: https://cloud.google.com/vertex-ai/generative-ai/docs/model-garden/use-models

### Endpoint

타입에 따라 path가 달라지며, 공통으로 끝에 `/chat/completions`(또는 `/completions`, `/embeddings`)를 붙인다.

```
# (a) Gemini + (b) MaaS open 모델 — 공용 "openapi" 엔드포인트
POST https://{location}-aiplatform.googleapis.com/v1/projects/{project}/locations/{location}/endpoints/openapi/chat/completions

# global 엔드포인트 (location = global)
POST https://aiplatform.googleapis.com/v1/projects/{project}/locations/global/endpoints/openapi/chat/completions

# (c) self-deployed Model Garden / HuggingFace 모델 — 숫자 ENDPOINT_ID 사용
POST https://{location}-aiplatform.googleapis.com/v1/projects/{project}/locations/{location}/endpoints/{ENDPOINT_ID}/chat/completions
```

OpenAI SDK 사용 시 `base_url`은 `/chat/completions` 직전까지 (`.../endpoints/openapi`)로 설정하고, SDK가 suffix를 붙인다.

### Authentication

native Vertex와 **동일하게 OAuth2 Bearer 토큰**(short-lived, 기본 1시간). API Key 방식은 없다.

```
Authorization: Bearer {ACCESS_TOKEN}
```

- 토큰 획득: Service Account credentials → `cloud-platform` scope로 refresh. CLI로는 `gcloud auth print-access-token`.
- OpenAI SDK에서는 이 access token을 `api_key` 자리에 그대로 넣는다 (만료 시 직접 refresh 필요).

이는 §5-2 embedding predict가 쓰는 Bearer 토큰 메커니즘과 동일 — 즉 LangQV의 기존 Service Account credentials를 재사용 가능.

### `model` 필드 포맷

| 대상 | `model` 값 예시 | 비고 |
|------|----------------|------|
| Gemini (openapi) | `google/gemini-2.5-flash` | `publisher/model` 형식 |
| MaaS open 모델 (openapi) | `openai/gpt-oss-120b-maas` | `publisher/model-version-maas` 형식 |
| self-deployed (ENDPOINT_ID) | 배포 시 지정한 모델명 | 모델 식별은 URL의 `ENDPOINT_ID`가 담당 |

### Request / Response Body

순수 OpenAI Chat Completions 스펙과 동일 (§openai-gpt.md / §vllm.md의 Chat Completions 포맷 그대로).

```bash
curl -X POST \
  -H "Authorization: Bearer $(gcloud auth print-access-token)" \
  -H "Content-Type: application/json; charset=utf-8" \
  "https://us-central1-aiplatform.googleapis.com/v1/projects/PROJECT/locations/us-central1/endpoints/openapi/chat/completions" \
  -d '{
    "model": "google/gemini-2.5-flash",
    "messages": [{"role": "user", "content": "hello"}],
    "max_tokens": 256,
    "stream": false
  }'
```

- 첫 메시지는 `user` role, 이후 `user`/`assistant` 교대.
- `stream: true` 시 SSE delta — LangQV의 `OpenAiStreamAccumulator`로 그대로 누적 가능한 포맷.
- Gemini 고유 기능(thinking 등)은 OpenAI 스키마에 없으므로 `extra_body`로 전달하거나 무시됨.
- 예외: Gemini 3 의 thought signature 는 `tool_calls[].extra_content.google.thought_signature` 로 온다(stream·비stream 모두). quvi-data 는 이를 `ToolCall.extraContent` 로 보존해 다음 요청의 같은 tool call 에 그대로 되돌린다 — 빠지면 tool loop 둘째 step 이 400.

### 구현 현황 (LangQV 1.9.0~)

OpenAI-compat Vertex 는 **두 modelType 이 같은 `VertexClient`(`llm/vertex/VertexClient`)를 공유**한다 — 와이어(OpenAI)·인증(SA Bearer)은 동일하고 **endpoint 주소 결정만 다르다.** `VllmClient` 를 상속해 request 빌더·response 파서·`OpenAiStreamAccumulator`(스트리밍)를 재사용하고, 다음 2가지만 오버라이드:

- `buildRequestUrl()` — modelType 으로 분기:
  - **`vertex`** (managed): `vertexLocation` + SA json 의 project ID 로 `.../v1/.../endpoints/openapi/chat/completions` 조립. `url` 은 무시. `location=global` 이면 host 에 리전 prefix 생략.
  - **`vertex-endpoint`** (self-deployed): `url`(operator 가 준 dedicated endpoint base URL)에 `/chat/completions` 만 부착. dedicated DNS 는 project number·DNS 라벨이 박혀 조립 불가하므로 명시 필수.
- `buildHeaders()` — `super` 헤더에 `Authorization: Bearer {SA access token}` 부착. 토큰은 `VertexCredentialsProvider` 가 SA json 을 lazy 로드 후 `refreshIfExpired()` 로 갱신 (만료 자동 처리).
- 요청 바디는 순수 OpenAI 포맷이라 `wrapRequestBody()` 오버라이드 없음.

> **왜 두 modelType 인가**: managed(Gemini·MaaS) 는 `url` 없이 location 으로 조립, self-deployed 는 `url` 통째로 필요 — operator 입력이 근본적으로 다르다. 과거엔 단일 `vertex` 안에서 URL 문자열을 sniffing 해 분기했으나(휴리스틱·fragile), modelType 으로 나눠 **추측 없이 명시적**으로 구분한다. Gemini ↔ MaaS 는 둘 다 `vertex` 안에서 동일 설정(모델명만 차이)으로 유지.

**설정 매핑** (`LlmConfig` / `LangQvBuilder` / quvi-data 는 `quvi_llm_key.json` + `setting.llmUrl`):

| 설정 | `vertex` (managed) | `vertex-endpoint` (self-deployed) |
|------|--------------------|-----------------------------------|
| `modelName` (OpenAI `model`) | `google/gemini-2.5-flash`, `openai/gpt-oss-120b-maas` | 배포한 모델명 (예: `google/gemma-4-E4B-it`) |
| `vertexLocation` | `us-central1` / `global` 등 (필수) | 미사용 |
| `url` | **무시** | self-deployed endpoint base URL (필수) |
| `jsonKeyFile` | SA json (필수, project ID 도출) | SA json (필수, Bearer 용) |

```java
// managed (Gemini · MaaS)
LangQv.builder().llm()
    .modelType("vertex").modelName("openai/gpt-oss-120b-maas")
    .vertexLocation("global").jsonKeyFile("/path/to/sa.json")
    .build().build();

// self-deployed (dedicated endpoint)
LangQv.builder().llm()
    .modelType("vertex-endpoint").modelName("google/gemma-4-E4B-it")
    .url("https://mg-endpoint-xxx....prediction.vertexai.goog/v1beta1/projects/.../endpoints/{id}")
    .jsonKeyFile("/path/to/sa.json")
    .build().build();
```

> SA Bearer 토큰 로직은 §5-2 `GeminiEmbeddingRequest.tryVertexAiAuth()` / `GeminiSdkDelegate` 와 중복된다. `VertexCredentialsProvider` 로 일원화했으나 기존 embedding 경로는 아직 자체 사본을 사용 — 추후 통합 여지(follow-up).

---

## 구현 참고사항

- API Key 방식과 Service Account 방식은 요청/응답 형식이 다름
- Service Account 방식은 Google Gen AI SDK를 사용하므로 HTTP 요청을 직접 구성하지 않음 (embedding은 예외)
- Gemini 3: function call에 고유 `id` 포함. SDK 사용 시 자동 처리
- Gemini 2.5 이하: tool call에 별도 ID가 없어서 **function name을 ID로 사용**
- `functionCall` 응답의 `args`는 이미 파싱된 object
- `GeminiResponseDto`의 `Part.inlineData`로는 functionCall을 파싱할 수 없어서 **raw JSON 파싱**으로 처리
- `GeminiRequest`는 `AutoCloseable` 구현 (Gen AI Client 리소스 정리)
- Gemini 3 function calling 시 **temperature 1.0 권장** (기본값 유지)
- Thinking + Function Calling 동시 사용 시 **thought signature 보존 필수**

---

## Image input (multimodal)

REST (`GeminiHttpDelegate`)와 SDK (`GeminiSdkDelegate`) 두 경로 모두 multimodal을 지원한다.

**REST wire 포맷**
```json
{
  "contents": [
    {
      "role": "user",
      "parts": [
        { "text": "describe" },
        { "inlineData": { "mimeType": "image/png", "data": "<base64>" } }
      ]
    }
  ]
}
```

**SDK 경로**: `Part.fromBytes(byte[], mimeType)`로 변환 (base64 인코딩을 SDK 내부에서 처리).

- 지원 mime-type: `image/png | image/jpeg | image/webp | image/heic | image/heif` (Gemini 공식).
- parts가 비어 있으면 기존 text-only 경로 유지.
