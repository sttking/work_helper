package com.daquv.quviagent.relay;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpListFailure;
import com.daquv.quviagent.mcp.McpPcUnreached;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.runtime.loop.TurnFailures;
import com.daquv.quviagent.runtime.tool.SearchWebTool;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 오케스트레이터가 붙는 MCP 면(JSON-RPC) — 요청의 턴 토큰으로 (사람, 대화, 턴)을 찾아 그 턴의 {@link ToolGate} 로 넘긴다.
 *
 * <p>계약: 토큰이 없거나 모르면 401 이고 아무것도 전달하지 않는다. 턴 사이의 토큰은 503 이고 역시 전달하지 않는다. 응답은 사람의 quvi 토큰을 싣지 않는다.
 */
@Slf4j
public final class RelayFace {

    public static final String PATH = "/mcp-relay";

    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int INTERNAL_ERROR = -32603;

    /** @param body 응답 본문. 알림이면 null */
    public record Reply(int status, JsonNode body) {
    }

    private final Relay relay;

    private final UnaryOperator<String> languageOf;

    public RelayFace(Relay relay) {
        this(relay, person -> null);
    }

    /** @param languageOf the screen language of a person */
    public RelayFace(Relay relay, UnaryOperator<String> languageOf) {
        this.relay = relay;
        this.languageOf = languageOf;
    }

    public Reply handle(String authorization, JsonNode request) {
        WorkflowTokens.Resolution resolution = relay.resolve(bearer(authorization));
        if (resolution instanceof WorkflowTokens.Resolution.Unknown) {
            // 오케스트레이터는 이 턴 내내 도구를 잃을 수 있다 — 값은 적지 않는다.
            log.warn("[relay] {} refused: the token is missing or not known", methodOf(request));
            ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("error", "unauthorized");
            return new Reply(401, body);
        }
        if (resolution instanceof WorkflowTokens.Resolution.Resting) {
            // 401 이면 Claude Code 는 설정의 토큰이 틀렸다고 보고 모델에게 그렇게 말한다 — 토큰은 맞고 도는 턴이 없을 뿐이다.
            log.info("[relay] {} refused: no turn is running", methodOf(request));
            ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("error", "no_turn_running");
            return new Reply(503, body);
        }
        if (resolution instanceof WorkflowTokens.Resolution.Elsewhere) {
            // 토큰은 유효하다 — 그 턴을 연 인스턴스가 따로 있고 지금 닿지 않는다(RelayForwardFilter 가 넘기지 못했다). 다시 보내면 닿을 수 있어 401 이 아니다.
            ObjectNode body = JsonMappers.DEFAULT.createObjectNode().put("error", "workflow_on_another_instance");
            return new Reply(503, body);
        }
        WorkflowBinding local = ((WorkflowTokens.Resolution.Local) resolution).binding();
        try (Words.Scope spoken = Words.speak(() -> languageOf.apply(local.owner()))) {
            return answer(local, request);
        }
    }

    private Reply answer(WorkflowBinding local, JsonNode request) {
        Optional<WorkflowBinding> binding = Optional.of(local);
        JsonNode id = request == null ? null : request.get("id");
        if (id == null || id.isNull()) {
            return new Reply(202, null);
        }
        String method = request.path("method").asText("");
        JsonNode params = request.path("params");
        return switch (method) {
            case "initialize" -> ok(id, initialized(binding.get()));
            case "ping" -> ok(id, Map.of());
            case "tools/list" -> list(id, binding.get());
            case "tools/call" -> call(id, params, binding.get());
            default -> error(id, METHOD_NOT_FOUND, "Method not found");
        };
    }

    // 요청이 준 글이라 아는 이름만 적는다.
    private static String methodOf(JsonNode request) {
        String method = request == null ? "" : request.path("method").asText("");
        return Set.of("initialize", "ping", "tools/list", "tools/call").contains(method) ? method : "a request";
    }

    // 오케스트레이터가 지시 자리로 받지 못하는 턴에만 있다 — MCP 클라이언트가 길이에서 자르는 자리다.
    private static Map<String, Object> initialized(WorkflowBinding binding) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", PROTOCOL_VERSION);
        result.put("capabilities", Map.of("tools", Map.of()));
        result.put("serverInfo", Map.of("name", "quring-agent-relay", "version", "0"));
        String instructions = binding.builtins().instructions();
        if (!instructions.isBlank()) {
            result.put("instructions", instructions);
        }
        return result;
    }

    private Reply list(JsonNode id, WorkflowBinding binding) {
        List<Map<String, Object>> tools;
        List<McpToolSpec> own = binding.builtins().specs();
        List<McpToolSpec> served = List.of();
        try {
            // 화면만 쓰는 도구는 서버가 밝힌 대로 문(listTools)이 이미 뺐다.
            served = binding.gate().listTools();
            // 일부 서버에 동의가 없으면 나머지로 가고, 그 사람이 동의를 시작할 주소는 경고로 남는다 — 자체 루프와 같다.
            for (McpConsentRequired pending : binding.gate().consentToTell()) {
                binding.workflow().emit(new OrchestratorEvent.Notice(binding.workflow().workflowId(), "warn",
                        pending.getMessage()));
            }
            // 목록을 못 낸 서버는 그 도구 없이(또는 지난 목록으로) 간다 — 어느 서버인지 사람에게 남긴다. 자체 루프와 같은 줄이다.
            for (McpListFailure missing : binding.gate().listFailures()) {
                binding.workflow().emit(new OrchestratorEvent.EntryCompleted(binding.workflow().workflowId(),
                        TurnFailures.mcp(missing.server(), missing.cause())));
            }
            for (McpPcUnreached away : binding.gate().pcUnreached()) {
                if (away.tellsPerson()) {
                    binding.workflow().emit(new OrchestratorEvent.Notice(binding.workflow().workflowId(), "warn", away.notice()));
                }
            }
        } catch (McpConsentRequired e) {
            // 동의한 서버가 하나도 없다 — quring 에만 있는 도구로 답을 짓지 않고 동의 안내를 답으로 턴을 끝낸다. 자체 루프와 같다.
            binding.workflow().needsConsent(e.getMessage());
            if (own.isEmpty()) {
                return error(id, INTERNAL_ERROR, e.getMessage());
            }
        }
        Set<String> ownNames = own.stream().map(McpToolSpec::name).collect(Collectors.toSet());
        List<McpToolSpec> offered = new ArrayList<>(own);
        // 같은 이름이면 quring 의 것이 앞선다 — 자체 루프와 같다.
        served.stream().filter(t -> !ownNames.contains(t.name()) && !binding.builtins().hides(t.name())).forEach(offered::add);
        tools = offered.stream().map(RelayFace::toolOf).toList();
        return ok(id, Map.of("tools", tools));
    }

    private static Map<String, Object> toolOf(McpToolSpec spec) {
        return Map.of("name", spec.name(), "description", spec.description(), "inputSchema", spec.inputSchema());
    }

    @SuppressWarnings("unchecked")
    private Reply call(JsonNode id, JsonNode params, WorkflowBinding binding) {
        String name = params.path("name").asText(null);
        if (name == null || name.isBlank()) {
            return error(id, INVALID_PARAMS, "name is required");
        }
        // quring 에만 있는 도구는 서버로 가지 않는다 — 그 도구의 실행기가 이 턴의 사람과 대화로 돈다.
        if (binding.builtins().offers(name)) {
            Map<String, Object> own = params.path("arguments").isObject()
                    ? JsonMappers.DEFAULT.convertValue(params.get("arguments"), Map.class) : Map.of();
            String call = "relay-" + UUID.randomUUID();
            String said = binding.builtins().call(call, name, own);
            if (SearchWebTool.NAME.equals(name) && ToolResponse.USER_ACTION_REQUIRED.equals(ToolResponse.errorCode(said))) {
                binding.workflow().needsAccountLink(ToolResponse.errorMessage(said));
            }
            return result(id, said, binding.builtins().takeImages(call));
        }
        // 목록에 낸 이름만 부른다 — 화면만 쓰는 도구와 지어낸 이름은 서버에 닿지 않는다.
        boolean offered;
        try {
            offered = !binding.builtins().hides(name) && binding.gate().offers(name);
        } catch (ToolGate.ListUnavailable e) {
            return result(id, ToolResponse.error(ToolResponse.MCP_UNAVAILABLE, e.getMessage()));
        } catch (McpConsentRequired e) {
            return endsForConsent(id, binding, e.getMessage());
        }
        if (!offered) {
            return error(id, INVALID_PARAMS, "Unknown tool: " + name);
        }
        Map<String, Object> args = params.path("arguments").isObject()
                ? JsonMappers.DEFAULT.convertValue(params.get("arguments"), Map.class) : Map.of();
        ToolGate.Called called = binding.gate().callStructured(binding.workflow(), "relay-" + UUID.randomUUID(), name, args);
        if (ToolResponse.USER_ACTION_REQUIRED.equals(ToolResponse.errorCode(called.text()))) {
            return endsForConsent(id, binding, ToolResponse.errorMessage(called.text()));
        }
        if (called.images().isEmpty()) {
            return result(id, called.text());
        }
        if (!binding.builtins().showsImages()) {
            return result(id, called.text() + "\n" + ResultImages.NOT_SHOWN);
        }
        return result(id, called.text(), called.images());
    }

    // 주소는 답으로만 간다 — 도구 결과에 실으면 모델이 그 주소를 쥐고 답을 짓는다.
    private static Reply endsForConsent(JsonNode id, WorkflowBinding binding, String notice) {
        binding.workflow().needsConsent(notice);
        return result(id, ToolResponse.error(ToolResponse.USER_ACTION_REQUIRED,
                "The person has not connected this MCP server. The turn ends here, with the link to connect it as its answer."));
    }

    private static Reply result(JsonNode id, String text) {
        return result(id, text, List.of());
    }

    private static Reply result(JsonNode id, String text, List<McpCallResult.Image> images) {
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(Map.of("type", "text", "text", text));
        for (McpCallResult.Image image : images) {
            content.add(Map.of("type", "image", "mimeType", image.mimeType(),
                    "data", Base64.getEncoder().encodeToString(image.data())));
        }
        return ok(id, Map.of("content", content, "isError", ToolResponse.isError(text)));
    }

    private static Reply ok(JsonNode id, Object result) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("jsonrpc", "2.0");
        body.set("id", id);
        body.set("result", JsonMappers.DEFAULT.valueToTree(result));
        return new Reply(200, body);
    }

    private static Reply error(JsonNode id, int code, String message) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("jsonrpc", "2.0");
        body.set("id", id);
        body.putObject("error").put("code", code).put("message", message);
        return new Reply(200, body);
    }

    static String bearer(String authorization) {
        if (authorization == null) {
            return null;
        }
        String trimmed = authorization.strip();
        return trimmed.regionMatches(true, 0, "Bearer ", 0, 7) ? trimmed.substring(7).strip() : null;
    }
}
