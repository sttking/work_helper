package com.daquv.quviagent.adapter.nativeloop;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import com.daquv.quviagent.fixture.LinkedTools;
import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.common.LlmHttpTransport;
import com.daquv.quviagent.llm.config.LlmConfig;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;
import com.daquv.quviagent.llm.dto.TokenUsage;
import com.daquv.quviagent.llm.dto.ToolCall;

/**
 * 스크립트된 LLM 스텁 — 호출 순서대로 다음 단계가 응답을 만든다. 요청은 다 기록해 두어 테스트가 모델이 본 대화를 읽는다.
 * 요약 호출(압축)은 스크립트를 쓰지 않고 {@code summary} 로 답한다.
 */
public class ScriptedLlm extends LlmClient {

    final List<LlmRequest> requests = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedQueue<Function<LlmRequest, LlmResponse>> script = new ConcurrentLinkedQueue<>();
    volatile List<StreamChunk> streamChunks = List.of();
    private final List<Route> routes = new CopyOnWriteArrayList<>();

    /**
     * 조건에 맞는 요청만 받는 따로 된 스크립트 — 서로 다른 호출자(부모·자식들)가 한 LLM 을 나눠 쓸 때, 호출 도착 순서에
     * 기대지 않고 각자의 스크립트를 읽게 한다. 경로가 먼저 등록된 순서로 검사한다.
     */
    final class Route {
        private final Predicate<LlmRequest> match;
        private final ConcurrentLinkedQueue<Function<LlmRequest, LlmResponse>> steps = new ConcurrentLinkedQueue<>();
        private volatile Function<LlmRequest, LlmResponse> always;

        private Route(Predicate<LlmRequest> match) {
            this.match = match;
        }

        Route then(Function<LlmRequest, LlmResponse> step) {
            steps.add(step);
            return this;
        }

        Route thenText(String text) {
            return then(req -> LlmResponse.ofText(text, "raw"));
        }

        Route thenTool(String id, String name, Map<String, Object> args) {
            return then(req -> LlmResponse.ofToolCalls(List.of(call(id, name, args)), null, "raw"));
        }

        /** 소진되지 않는 단계 — 요청을 보고 매번 답을 정한다. */
        Route always(Function<LlmRequest, LlmResponse> policy) {
            this.always = policy;
            return this;
        }

        private Function<LlmRequest, LlmResponse> next() {
            return always != null ? always : steps.poll();
        }
    }

    Route when(Predicate<LlmRequest> match) {
        Route route = new Route(match);
        routes.add(route);
        return route;
    }

    static ToolCall call(String id, String name, Map<String, Object> args) {
        return ToolCall.builder().id(id).name(name).arguments(args).build();
    }

    ScriptedLlm thenTools(ToolCall... calls) {
        return then(req -> LlmResponse.ofToolCalls(List.of(calls), null, "raw"));
    }

    public ScriptedLlm(LlmConfig config) {
        super(config, new LlmHttpTransport());
    }

    public static LlmConfig config(boolean streaming, Integer contextWindow, int maxTokens) {
        return LlmConfig.builder().url("http://127.0.0.1:1").modelName("scripted").modelType("vllm")
                .temperature(0).maxTokens(maxTokens).streamingDefault(streaming)
                .contextWindowTokens(contextWindow).build();
    }

    public ScriptedLlm then(Function<LlmRequest, LlmResponse> step) {
        script.add(step);
        return this;
    }

    ScriptedLlm thenText(String text) {
        return then(req -> LlmResponse.ofText(text, "raw"));
    }

    public ScriptedLlm thenTool(String id, String name, Map<String, Object> args) {
        return then(req -> LlmResponse.ofToolCalls(
                List.of(ToolCall.builder().id(id).name(name).arguments(args).build()), null, "raw"));
    }

    /** 이름만 싣는 도구를 펼치라는 호출 — 펼치기 전에는 그 도구를 부를 수 없다. */
    ScriptedLlm thenLoad(String... names) {
        return thenTool("load-" + String.join("-", names), "LoadTools", Map.of("names", List.of(names)));
    }

    /** 정의째 실린 도구와 이름만 선 도구 — {@link LinkedTools}. */
    static List<String> linkedTools(LlmRequest request) {
        return LinkedTools.of(request);
    }

    /** 이 요청이 압축 요약 호출인가. */
    static boolean isSummary(LlmRequest request) {
        return request.getSystemPrompt() != null && request.getSystemPrompt().contains("summarization agent");
    }

    static String lastUserText(LlmRequest request) {
        List<LlmMessage> messages = request.getMessages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).getRole())) {
                return messages.get(i).getContent();
            }
        }
        return "";
    }

    public static List<String> toolResults(LlmRequest request) {
        List<String> out = new ArrayList<>();
        for (LlmMessage m : request.getMessages()) {
            if ("tool".equals(m.getRole())) {
                out.add(m.getContent());
            }
        }
        return out;
    }

    /** 이 요청이 실은 마지막 도구 결과 — 앞에 LoadTools 의 결과가 서 있어도 바로 앞 호출의 것이다. */
    static String lastToolResult(LlmRequest request) {
        List<String> results = toolResults(request);
        return results.get(results.size() - 1);
    }

    @Override
    public CompletableFuture<LlmResponse> callLLM(String nodeName, LlmRequest request, String generationId,
                                                  String workflowId) {
        // 요청은 호출 시점의 대화를 복사해 둔다 — 루프가 같은 리스트를 이어서 고친다.
        requests.add(LlmRequest.builder().systemPrompt(request.getSystemPrompt())
                .messages(new ArrayList<>(request.getMessages())).tools(request.getTools())
                .toolChoice(request.getToolChoice()).build());
        if (isSummary(request)) {
            return CompletableFuture.completedFuture(LlmResponse.ofText(
                    "{\"summary\":\"## Goal\\nfolded earlier work\"}", "raw"));
        }
        Function<LlmRequest, LlmResponse> step = null;
        boolean routed = false;
        for (Route route : routes) {
            if (route.match.test(request)) {
                routed = true;
                step = route.next();
                break;
            }
        }
        if (!routed) {
            step = script.poll();
        }
        if (step == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("script exhausted"));
        }
        try {
            return CompletableFuture.completedFuture(step.apply(request));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public CompletableFuture<LlmResponse> callLLMStream(String nodeName, LlmRequest request,
                                                        Consumer<StreamChunk> onChunk, String generationId,
                                                        String workflowId) {
        streamChunks.forEach(onChunk);
        return callLLM(nodeName, request, generationId, workflowId);
    }

    @Override
    public Optional<Integer> fetchContextWindow() {
        return Optional.empty();
    }

    static LlmResponse withUsage(LlmResponse response, int inputTokens) {
        response.setUsage(TokenUsage.builder().inputTokens(inputTokens).outputTokens(10)
                .totalTokens(inputTokens + 10).build());
        return response;
    }
}
