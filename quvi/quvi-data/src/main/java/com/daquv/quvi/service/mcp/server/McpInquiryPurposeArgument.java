package com.daquv.quvi.service.mcp.server;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.dto.inquirypurpose.InquiryPurposeOption;
import com.daquv.quvi.dto.inquirypurpose.InquiryPurposePolicy;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeService;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 데이터 표면 도구의 {@code inquiryPurpose} 인자 — 표준 MCP client 는 token 에 속성을 못 실으니(질문마다 바뀌는 값은 더욱), 조회 목적은
 * 호출의 인자로 온다. 인자·거절 안내는 조회 목적을 받는 Universe 에만 있고, 받지 않는 Universe 의 도구 목록·응답은 달라지지 않는다.
 *
 * <p>인자는 Request Attribute 로 바뀌어 입구({@code InquiryPurposeGate})가 그대로 판정한다 — 요청이 이미 같은 이름의 속성을 실어
 * 왔으면 그 값이 이긴다(IP-I4 1행).
 */
final class McpInquiryPurposeArgument {

    static final String ARG = "inquiryPurpose";
    static final String FIELD_CODE = "code";
    static final String FIELD_REASON = "reason";

    /** 목적을 받는 조회 입구 — 이 도구들의 호출만 인자를 읽는다. */
    static final Set<String> TOOLS = McpToolSupport.caseInsensitiveNames(ToolName.EXECUTE_SQL.wire(),
            McpExportTools.ANSWER_ITEM);

    private McpInquiryPurposeArgument() {}

    // 내려받기를 조회로 세지 않는 Universe 의 내려받기는 목적을 받지 않는다 — 인자를 밝히면 조회마다 고르는 사람의 한 번짜리 목적을
    // 들고 있는 client 가 그것을 내려받기에 써 버린다.
    private static boolean takes(InquiryPurposePolicy policy, String tool) {
        return policy.enabled() && TOOLS.contains(tool)
                && (policy.countOutputs() || !McpExportTools.ANSWER_ITEM.equalsIgnoreCase(tool));
    }

    /** 목적을 받는 Universe 면 인자로 온 목적을 실은 속성, 아니면 {@code current} 그대로. */
    static RequestAttributes carry(InquiryPurposePolicy policy, RequestAttributes current, String tool,
                                   Map<String, Object> args) {
        if (!takes(policy, tool) || !(args.get(ARG) instanceof Map<?, ?> given)) {
            return current;
        }
        if (current.has(policy.attributeName())) {
            return current;
        }
        RequestAttributes out = current;
        if (given.get(FIELD_CODE) instanceof String code && !code.isBlank()) {
            out = out.with(policy.attributeName(), List.of(code));
            if (given.get(FIELD_REASON) instanceof String reason && !reason.isBlank()) {
                out = out.with(policy.reasonAttributeName(), List.of(reason));
            }
        }
        return out;
    }

    /** {@code inputSchema} 에 더하는 인자 — 고를 수 있는 목적을 담는다. */
    static void declare(ObjectMapper mapper, ObjectNode tool, InquiryPurposePolicy policy) {
        if (!takes(policy, tool.path("name").asText())
                || !(tool.path("inputSchema").path("properties") instanceof ObjectNode properties)) {
            return;
        }
        ObjectNode argument = properties.putObject(ARG);
        argument.put("type", "object");
        argument.put("description", "Why the person is looking at this data. This Universe takes inquiry "
                + "purposes: ask the person which purpose applies, then pass it here, as `code` of one of: "
                + describe(policy) + ". The person's own choice only — never pick one for them.");
        ObjectNode fields = argument.putObject("properties");
        ObjectNode code = fields.putObject(FIELD_CODE).put("type", "string");
        ArrayNode codes = code.putArray("enum");
        policy.options().forEach(o -> codes.add(o.code()));
        fields.putObject(FIELD_REASON).put("type", "string").put("maxLength", InquiryPurposeService.MAX_REASON_LENGTH)
                .put("description", "The person's reason, for a purpose that asks for one.");
        argument.putArray("required").add(FIELD_CODE);
    }

    /** 거절에 싣는 안내 — 무엇을 어떻게 실어 다시 부르는지. */
    static ObjectNode refusalHint(ObjectMapper mapper, InquiryPurposePolicy policy) {
        ObjectNode hint = mapper.createObjectNode();
        hint.put("argument", ARG);
        hint.put("timing", policy.timing().name());
        ArrayNode options = hint.putArray("options");
        for (InquiryPurposeOption option : policy.options()) {
            options.addObject().put(FIELD_CODE, option.code()).put("name", option.name())
                    .put("reason", option.reasonOrDefault().name());
        }
        return hint;
    }

    static String refusalSentence(InquiryPurposePolicy policy) {
        return " Ask the person which purpose applies (" + describe(policy) + "), then call again with `" + ARG
                + "`: {\"code\": ..., \"reason\": ...}. Do not choose one for them.";
    }

    private static String describe(InquiryPurposePolicy policy) {
        StringBuilder out = new StringBuilder();
        for (InquiryPurposeOption option : policy.options()) {
            if (!out.isEmpty()) {
                out.append("; ");
            }
            out.append('`').append(option.code()).append("` (").append(option.name());
            if (option.reasonOrDefault() == InquiryPurposeOption.Reason.REQUIRED) {
                out.append(", needs a reason");
            }
            out.append(')');
        }
        return out.toString();
    }
}
