# LLM Provider API Specs Reference (quvi-data `com.daquv.quvi.llm`)

각 LLM 프로바이더의 wire-level API 스펙(요청/응답 형식·인증·tool calling·thinking)과 **프로바이더간 고유 차이**를 기록한다. quvi-data 의 통합 LLM 접근 모듈 `com.daquv.quvi.llm`(facade `LlmClient`)이 이 스펙들을 구현/변환한다.

## 출처 · 이관 노트

이 디렉토리는 langqv 가 quvi-data 로 용해되기 전(ADR [0018](../../adr/0018-langqv-dissolution-into-quvi.md)) **공유 langqv repo 의 `docs/api-specs/`** 에 살던 자산을, langqv 클론이 폐기되기 전 quvi-data 본체로 이관한 것이다(2026-06-18). 읽을 때 다음을 적용한다:

- **"LangQV" = 현재 quvi-data 의 `com.daquv.quvi.llm` 모듈**. 공개 진입은 langqv 의 `LangQv.builder()` 가 아니라 quvi-data 의 **`LlmClient` facade**(provider별 client). 패키지는 `com.daquv.langqv.*` → `com.daquv.quvi.llm.*`.
- **검증된 생존 클래스(동명)**: `ToolChoiceMappers`(`…llm.common`), `VertexClient`(`…llm.vertex`), `VllmClient`(`…llm.vllm`), `OpenAiStreamAccumulator`(`…llm.common`). FQN 은 이관 시 재앵커됨.
- **이름이 바뀌었을 수 있는 참조**: per-provider 요청 클래스 `ClaudeRequest`/`GptRequest`/`GeminiRequest`/`VLLMRequest` 등은 흡수 과정에서 재구성돼 동명 클래스가 없다. **본문의 그 클래스명은 indicative** — 정확한 코드 위치는 `quvi-data/src/main/java/com/daquv/quvi/llm/` 에서 확인한다.
- **임베딩 서브시스템은 흡수 후 死코드로 제거됨**(ADR [0019](../../adr/0019-single-egress-transport.md) §4: 호출처 0, `google-cloud-vertexai` 의존도 드롭). `OpenAIEmbeddingRequest`·`GeminiEmbeddingRequest`·`EmbeddingConfig` 및 각 문서의 *Embedding API* 섹션은 **quvi-data 에 코드 없음 — wire-format 역사 기록일 뿐**이다.
- **벤더 wire-format 자체(provider 차이)는 우리 코드와 무관한 provider 진실**이라 그대로 유효하다 — 이 디렉토리의 핵심 가치.

## 프로바이더별 문서

| 문서 | 구현(quvi-data `com.daquv.quvi.llm`) | 기능 |
|------|-----------|------|
| [openai-gpt.md](./openai-gpt.md) | gpt client (구 `GptRequest`); ~~`OpenAIEmbeddingRequest`~~(제거·ADR 0019) | LLM (Responses API); ~~Embedding~~(제거) |
| [claude.md](./claude.md) | claude client (구 `ClaudeRequest`) | LLM (Messages API) |
| [gemini.md](./gemini.md) | gemini client (구 `GeminiRequest`), `VertexClient`(`…llm.vertex`); ~~`GeminiEmbeddingRequest`~~(제거·ADR 0019) | LLM (API Key + Vertex AI native), Vertex OpenAI-compat/Model Garden (`modelType=vertex`, §6); ~~Embedding~~(제거) |
| [vllm.md](./vllm.md) | `VllmClient`(`…llm.vllm`, 구 `VLLMRequest`) | LLM (OpenAI-compatible Chat Completions) |

## 프로바이더간 주요 차이 요약

| 항목 | OpenAI/vLLM | Claude | Gemini |
|------|-------------|--------|--------|
| system prompt | `role: "system"` msg | top-level `system` 필드 | `system_instruction` |
| assistant role | `"assistant"` | `"assistant"` | `"model"` |
| tool 정의 키 | `function.parameters` | `input_schema` | `functionDeclarations[].parameters` |
| tool call 응답 | `message.tool_calls[]` | `content[].type: "tool_use"` | `parts[].functionCall` |
| tool 인자 형식 | JSON string (`arguments`) | 파싱된 object (`input`) | 파싱된 object (`args`) |
| tool result role | `"tool"` | `"user"` + `tool_result` block | `"user"` + `functionResponse` |
| tool ID | 있음 (`call_xxx`) | 있음 (`toolu_xxx`) | 없음 (name 사용) |
| tool_choice 형식 | string (`"auto"`/`"required"`/`"none"`) | object (`{type:"auto"|"any"|"tool"|"none"}`) | `toolConfig.functionCallingConfig.mode` (`AUTO`/`ANY`/`NONE`/`VALIDATED`) |
| 인증 | `Authorization: Bearer` | `x-api-key` + `anthropic-version` | API Key (query param) 또는 Service Account |

## tool_choice 매핑 현황

LangQV 1.8.0 부터 `LlmRequest.toolChoice` 는 sealed type `ToolChoice` (`Auto` / `Required` / `None` / `Specific(name)`). 각 provider 의 wire format 변환은 `com.daquv.quvi.llm.common.ToolChoiceMappers` 가 담당.

| `ToolChoice` | GPT / vLLM / OpenRouter | Claude | Gemini |
|---|---|---|---|
| `AUTO` | `"auto"` | `{type:"auto"}` | `mode:"AUTO"` |
| `REQUIRED` | `"required"` | `{type:"any"}` | `mode:"ANY"` |
| `NONE` | `"none"` | `{type:"none"}` | `mode:"NONE"` |
| `specific("X")` | `{type:"function", function:{name:"X"}}` | `{type:"tool", name:"X"}` | `mode:"ANY", allowedFunctionNames:["X"]` |

**호출 패턴**:
```java
LlmRequest.builder()
    .tools(...)
    .toolChoice(ToolChoice.REQUIRED)
    .build();

// 또는 특정 함수 강제
.toolChoice(ToolChoice.specific("get_weather"))
```

**Backward-compat**: 레거시 String 입력 (`request.setToolChoice("auto")`) 도 지원 (`@Deprecated`). 내부적으로 `ToolChoice.fromString()` 으로 매핑 — `"auto"` / `"required"` / `"any"` / `"none"` 만 인식. 특정 tool 강제는 String 으로 표현 불가하므로 `ToolChoice.specific(name)` 사용.

**`parallel_tool_calls` 토글**: `LlmRequest.parallelToolCalls` (Boolean) — GPT/vLLM/OpenRouter 는 `parallel_tool_calls` 필드로 그대로 전달, Claude 는 `tool_choice.disable_parallel_tool_use` (반대 의미) 로 변환, Gemini 는 native 대응 없어서 무시.

## Thinking/Reasoning 지원 현황

| 프로바이더 | 설정 방법 | LlmConfig 매핑 | Output 변화 | 구현 상태 |
|-----------|----------|---------------|------------|----------|
| **GPT** | Simple: `reasoning.effort` (effortLevel 설정 시에만), Structured: `reasoning_effort` (effortLevel 설정 시에만) | `effortLevel` | `output[].type: "reasoning"` 항목 추가, `reasoning_tokens` | 설정 전달 **O** (Simple + Structured 모두), `temperature`/`max_tokens`/`reasoning_effort` Structured에 전달 **O** |
| **Claude** | `thinking.type: "enabled"`, `thinking.budget_tokens` | `thinkingBudget` | `content[].type: "thinking"` 블록 추가 | 설정 전달 **O** (`thinkingBudget > 0` 시 활성화), thinking content block 추출 **O**, temperature 자동 생략 **O** |
| **Gemini** | Gemini 3: `thinkingConfig.thinkingLevel` (LOW~HIGH), Gemini 2.5: `thinkingConfig.thinkingBudget` (상호 배타적) | `thinkingBudget`, `effortLevel` | `parts[].thought: true` 파트 추가 (요약), `thoughtsTokenCount` | 설정 전달 **O** (Simple/Structured/SDK 모두 포함, API_KEY structured 포함), thought 파트 구분 **O** (HTTP + SDK), toolConfig 전달 **O** |
| **vLLM** | 서버: `--reasoning-parser` + `--default-chat-template-kwargs`, 요청: `reasoning_effort` (top-level) · `chat_template_kwargs` (`enable_thinking` 또는 `thinking`, 모델마다 다름) | `effortLevel`, `thinkingBudget` | `message.reasoning` (구버전 `reasoning_content`) 필드 추가 | `effortLevel` 설정 시 `reasoning_effort` + `enable_thinking`(none 이면 false) 전달 **O**, 없으면 `thinkingBudget`으로 `enable_thinking` 제어 **O**, temperature 항상 전달, `reasoning`/`reasoning_content` 파싱 **O** |

---

## 이전 Known Gaps (1.8.0 에서 해결)

다음 항목들은 LangQV 1.7.3 시점에 존재했던 cross-provider 추상화 leak 으로, **1.8.0 에서 모두 해결됨**. 마이그레이션 가이드 + 코드 위치 기록 차원에서 보존.

| ID | 내용 | 1.8.0 fix |
|---|---|---|
| **G1** | Claude builder 에 tool_choice 정규화 없어 `"required"` 가 Anthropic 400 reject | `ClaudeRequestBuilder` 가 `ToolChoiceMappers.toClaude()` 호출. `Required` → `{type:"any"}` 매핑 |
| **G2** | `LlmRequest.toolChoice` 가 String 타입이라 특정 tool 강제 (`{type:"function", function:{name}}`) 표현 불가 | `ToolChoice` sealed type (`Auto`/`Required`/`None`/`Specific(name)`) 도입. 레거시 `setToolChoice(String)` 은 `@Deprecated` 로 보존 |
| **G3** | `parallel_tool_calls: false` 토글 미지원 | `LlmRequest.parallelToolCalls: Boolean` 필드 추가. OpenAI 계열은 `parallel_tool_calls`, Claude 는 `tool_choice.disable_parallel_tool_use` (반대 의미) 로 자동 변환 |
| **G4** | Gemini `allowedFunctionNames` 미노출 → G2 의 Gemini 측 우회 경로 막힘 | G2 의 `Specific(name)` 이 Gemini 측에서 `mode:"ANY", allowedFunctionNames:[name]` 로 자연 매핑 (`ToolChoiceMappers.toGeminiFunctionCallingConfig`, `GeminiSdkDelegate.buildSdkToolConfig`) |
| **G5** | vLLM 서버에 `--enable-auto-tool-choice`/`--tool-call-parser` 누락 시 silent fail (response 에 raw markup 흘림) | `VllmResponseParser` 가 content 내 `<tool_call>` / `<\|tool_call\|>` / `[TOOL_CALLS]` / `<function_call>` / `<function=` 패턴 감지 시 `log.warn` 출력. 운영자가 즉시 인지 가능. vllm.md §Tool Calling 서버 기동 요구사항 에 진단법 문서화 |

### 마이그레이션 노트 (1.7.3 → 1.8.0)

- **builder 호출 측**: `.toolChoice("auto")` → `.toolChoice(ToolChoice.AUTO)`. builder 는 String overload 미제공 — 컴파일 에러 발생 시 명시적 마이그레이션 필요
- **setter 호출 측**: `request.setToolChoice("auto")` 는 그대로 동작 (deprecated). 새 코드는 `request.setToolChoice(ToolChoice.AUTO)` 또는 `ToolChoice.specific("name")`
- **`getToolChoice()` 반환 타입**: `String` → `ToolChoice`. `toString()` 은 canonical 문자열 (`"auto"`/`"required"`/`"none"`/`"specific(name)"`) 반환하므로 `sb.append(toolChoice)` 같은 코드는 surface 호환

---

## 유지보수 가이드

이 문서들은 **코드가 변경될 때 함께 업데이트**해야 합니다:

1. 새 API 필드를 지원하면 → 해당 프로바이더 문서의 Request/Response Body 업데이트
2. 인증 방식이 변경되면 → Authentication 섹션 업데이트
3. 새 프로바이더를 추가하면 → 새 문서 생성 + 이 README 테이블 업데이트
4. 공식 API 버전이 변경되면 → 공식 문서 링크 확인 후 차이점 반영
