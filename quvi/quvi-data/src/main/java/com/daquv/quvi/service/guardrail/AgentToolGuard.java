package com.daquv.quvi.service.guardrail;

import com.daquv.quvi.agent.common.tool.ToolCallGuard;
import com.daquv.quvi.service.tool.ToolResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Map;

/**
 * quvi 안의 agent 가 부르는 도구 호출을 MCP 표면의 호출과 같은 Guardrail 아래 둔다 — 도구 응답 문자열을 MCP 결과 모양에 실어
 * 검사하고, 거절은 도구 응답 봉투로 돌려준다.
 */
final class AgentToolGuard implements ToolCallGuard {

    private final GuardrailService guardrail;
    private final String surface;
    private final ObjectMapper mapper;

    AgentToolGuard(GuardrailService guardrail, String surface, ObjectMapper mapper) {
        this.guardrail = guardrail;
        this.surface = surface;
        this.mapper = mapper;
    }

    @Override
    public String guard(String actingUserId, String auditActor, String tool, Map<String, Object> arguments, Call call)
            throws Exception {
        boolean[] ran = {false};
        JsonNode result;
        try {
            result = guardrail.guard(surface, actingUserId, auditActor != null ? auditActor : actingUserId, tool,
                    arguments, sent -> {
                        ran[0] = true;
                        String response;
                        try {
                            response = call.run(sent);
                        } catch (RuntimeException e) {
                            throw e;
                        } catch (Exception e) {
                            throw new Escaped(e);
                        }
                        ObjectNode envelope = mapper.createObjectNode();
                        envelope.putArray("content").addObject().put("type", "text").put("text", response);
                        envelope.put("isError", false);
                        return envelope;
                    });
        } catch (Escaped e) {
            throw (Exception) e.getCause();
        }
        String text = result.path("content").path(0).path("text").asText();
        if (!result.path("isError").asBoolean()) return text;
        // 감싼 봉투는 늘 isError=false 다 — 참이면 Guardrail 이 지은 거절이다. 돌았는지로 인자 거절과 결과 거둠을 가른다.
        return ToolResponse.error(ran[0] ? ToolResponse.RESULT_WITHHELD : ToolResponse.NOT_PERMITTED, text);
    }

    // 도구의 checked 예외를 Guardrail 의 Function 너머로 옮긴다 — 감싸 두면 dispatcher 가 도구 실패를 알아보지 못한다.
    private static final class Escaped extends RuntimeException {
        Escaped(Exception cause) {
            super(cause);
        }
    }
}
