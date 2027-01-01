package com.daquv.quviagent.runtime.tool.websearch;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.CustomHeaders;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.egress.EgressTls;
import com.daquv.quviagent.llm.gemini.GeminiClient;
import com.daquv.quviagent.relay.ToolGate;

/**
 * 배포가 고른 것 → 검색 백엔드. 서버와 키를 고르는 순서: 언어모델과 같은 공급자이거나 언어모델이 gateway(vllm)면 언어모델 연결로,
 * 다른 공급자면 화면에서 등록한 그 종류의 공급자(주소와 봉인한 자격)로. MCP 도구면 대화에 붙은 MCP 서버의 그 도구를 그 턴의 사람으로
 * 부른다.
 */
public final class WebSearchBackends {

    private static final Set<String> KINDS = Set.of("gemini", "claude", "openai");

    private WebSearchBackends() {
    }

    /**
     * @param choice    부를 때마다 읽는다 — 운영자가 바꾸면 다음 턴부터 그것이다
     * @param modelType 언어모델(배포의 기본 모델)의 공급자 — 부를 때마다 읽는다
     * @param registered (검색 공급자, 고른 모델 이름) → 그 종류로 등록한 공급자의 연결. 쓸 수 있는 것이 없으면 null — 부를 때마다 읽는다
     * @param llm       검색마다 부른다 — 등록이 바뀌면 언어모델 연결의 새 키로 검색한다
     */
    public static WebSearch deployment(Supplier<WebSearchChoice> choice, Supplier<String> modelType,
                                       BiFunction<String, String, LlmConfig> registered, Supplier<LlmClient> llm) {
        return new WebSearch() {
            @Override
            public boolean on() {
                return stands(choice.get(), modelType.get(), registered);
            }

            @Override
            public String mcpTool() {
                WebSearchChoice c = choice.get();
                return c.mcp() ? c.mcpTool() : null;
            }

            @Override
            public WebSearchBackend backend(ToolGate gate, String workflowId)
                    throws WebSearchBackend.WebSearchException {
                WebSearchChoice c = choice.get();
                if (!stands(c, modelType.get(), registered)) {
                    return null;
                }
                if (c.mcp()) {
                    return new McpWebSearchBackend(gate, workflowId, c.mcpTool());
                }
                LlmClient main;
                try {
                    main = llm.get();
                } catch (RuntimeException e) {
                    throw new WebSearchBackend.WebSearchException("the language model connection is not usable: "
                            + e.getMessage(), e);
                }
                return provider(c, registered, main);
            }
        };
    }

    /** 이 고른 것이 설 수 있는가 — 꺼짐·모르는 값·도구 없는 MCP·키 없는 다른 공급자는 서지 않는다(WS-I2). */
    static boolean stands(WebSearchChoice choice, String modelType, BiFunction<String, String, LlmConfig> registered) {
        String kind = choice.backend();
        if (kind == null) {
            return false;
        }
        if (choice.mcp()) {
            return choice.mcpTool() != null;
        }
        if (!KINDS.contains(kind)) {
            return false;
        }
        return borrowsLanguageModel(kind, modelType) || registered.apply(kind, choice.model()) != null;
    }

    static WebSearchBackend provider(WebSearchChoice choice, BiFunction<String, String, LlmConfig> registered,
                                     LlmClient llm) throws WebSearchBackend.WebSearchException {
        String kind = choice.backend();
        LlmConfig main = llm.getLlmConfig();
        LlmHttpTransport transport = llm.getTransport();
        LlmConfig search = borrowsLanguageModel(kind, main.getModelType()) ? main : registered.apply(kind, choice.model());
        if (search == null) {
            throw new WebSearchBackend.WebSearchException("no registered " + kind + " provider has an address and credentials");
        }
        String model = choice.model() != null ? choice.model() : search.getModelName();
        if ("gemini".equals(kind) && sameProvider(kind, search.getModelType()) && search.usesGoogleCloudCredentials()) {
            return serviceAccountGeminiSearch(search, transport, model);
        }
        WebSearchBackend.Connection connection = languageModelConnection(search, transport);
        return switch (kind) {
            case "gemini" -> new GeminiGoogleSearchBackend(connection, transport, model);
            case "claude" -> new ClaudeWebSearchBackend(connection, transport, model);
            default -> new OpenAiWebSearchBackend(connection, transport, model);
        };
    }

    // 서비스 계정 Gemini 연결엔 고정 키도 적힌 주소도 없다 — 언어모델 호출과 같은 SDK client 로, 그 서비스 계정을 싣고 그 연결이
    // 실제로 부르는 서버(Vertex AI)에서 검색한다.
    static WebSearchBackend serviceAccountGeminiSearch(LlmConfig main, LlmHttpTransport transport, String model) {
        GeminiClient gemini = new GeminiClient(main, transport);
        return new GeminiServiceAccountSearchBackend(gemini::googleSearchWithServiceAccount, model,
                main.getMaxTokens() == null ? 0 : main.getMaxTokens());
    }

    // 언어모델 연결 그대로 — 같은 공급자이거나, 공급자를 모르는 gateway(vllm)라 그 서버가 공급자 경로를 받는다고 본다. gateway 를 거쳐
    // 다른 공급자로 가는 길은 없다(quvi-data 와 같다).
    private static boolean borrowsLanguageModel(String kind, String modelType) {
        return sameProvider(kind, modelType) || "vllm".equalsIgnoreCase(modelType);
    }

    // 요청마다 만드는 인증(Entra ID 토큰·SigV4 서명)도 언어모델의 다른 요청처럼 싣는다 — 그 항목엔 고정 키가 없다. 검색 요청엔 대화가
    // 없어 cache 키가 없고, 키를 싣는 운영자 header 는 자리표시자 글자째 나가지 않게 CustomHeaders 가 뺀다.
    static WebSearchBackend.Connection languageModelConnection(LlmConfig main, LlmHttpTransport transport) {
        Map<String, String> headers = CustomHeaders.apply(new LinkedHashMap<>(), main);
        return new WebSearchBackend.Connection(main.getUrl(), main.getUrlSpec(), main.getApiKey(), headers,
                transport.signerFor(main), "vllm".equalsIgnoreCase(main.getModelType()) && EgressTls.insecureEnabled(),
                main.getMaxTokens() == null ? 0 : main.getMaxTokens());
    }

    /** 언어모델 연결의 modelType 이 그 검색 공급자인가 — gpt 와 openai 는 같은 공급자다. */
    static boolean sameProvider(String searchProvider, String modelType) {
        if (modelType == null) {
            return false;
        }
        String t = modelType.toLowerCase(Locale.ROOT);
        return switch (searchProvider) {
            case "gemini" -> t.equals("gemini");
            case "claude" -> t.equals("claude");
            case "openai" -> t.equals("gpt") || t.equals("openai");
            default -> false;
        };
    }
}
