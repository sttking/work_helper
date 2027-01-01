package com.daquv.quvi.service.mcp.server;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 화면 도구({@link McpScreenTool})를 모아 목록에 내고 이름으로 부른다.
 *
 * <p>어느 client 에게나 같은 목록이다 — 모델에서 빼는 것은 앱 전용 표시를 보는 host 의 몫이다. 여기는 이 사람이 부를 수 있는가(Tool
 * Policy)와 그 호출의 Audit Log 줄을 맡는다.
 *
 * <p>쓰는 도구의 첫 호출은 쓰지 않는다 — 물음을 결과로 내고 {@link McpPersonDecision} 이 그것을 form elicitation 으로 바꾼다. 사람이
 * 승인한 재시도만 {@link #runApproved} 로 쓴다. 물을 길이 form elicitation 이 아니면 묻지도 쓰지도 않는다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpScreenToolService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    static final String FIELD_CONFIRM_REQUIRED = "confirmRequired";
    static final String FIELD_SCREEN_WRITE = "screenWrite";
    static final String FIELD_QUESTION = "question";
    private static final String STAGE_ASKED = "asked";
    private static final String STAGE_APPROVED = "approved";
    private static final String STAGE_DECLINED = "declined";

    private final Map<String, McpScreenTool> tools = new LinkedHashMap<>();
    private final ToolCallGate surfaceGate;
    private final AuditLogService auditLogService;
    // 물음의 언어 — 없으면(Spring 밖 조립) 영어다.
    private PersonUiLanguage personUiLanguage;

    public McpScreenToolService(List<McpScreenTool> screenTools, ToolPolicyService toolPolicyService,
                                AuditLogService auditLogService) {
        for (McpScreenTool tool : screenTools) {
            if (tools.put(tool.name(), tool) != null) {
                throw new IllegalStateException("두 화면 도구가 같은 이름이다: " + tool.name());
            }
        }
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.auditLogService = auditLogService;
    }

    @Autowired(required = false)
    void setPersonUiLanguage(PersonUiLanguage personUiLanguage) {
        this.personUiLanguage = personUiLanguage;
    }

    public boolean offers(String name) {
        return name != null && tools.containsKey(name);
    }

    /** 사람에게 물은 뒤에만 쓰는 화면 도구인가. */
    public boolean writes(String name) {
        McpScreenTool tool = name == null ? null : tools.get(name);
        return tool != null && tool.writes();
    }

    /**
     * 이 사람의 Tool Policy 가 여는 도구만 — 숨기거나 막은 도구는 다른 데이터 도구처럼 목록에서 빠진다. 그 사람에게 화면이 서지
     * 않는 도구({@link McpScreenTool#openTo})도 빠진다.
     */
    public JsonNode listTools(String userId) {
        ArrayNode listed = MAPPER.createArrayNode();
        for (McpScreenTool tool : tools.values()) {
            if (!surfaceGate.check(userId, tool.name()).allowed() || !tool.openTo(userId)) {
                continue;
            }
            ObjectNode entry = MAPPER.createObjectNode();
            entry.put("name", tool.name());
            entry.put("description", tool.description());
            entry.set("inputSchema", tool.inputSchema(userId));
            // MCP Apps 의 보는 쪽 — 앱 전용이면 목록을 모델에 옮기는 쪽이 이 표시를 보고 뺀다.
            ObjectNode meta = entry.putObject("_meta");
            ObjectNode ui = meta.putObject("ui");
            if (tool.uiResourceUri() != null) {
                ui.put("resourceUri", tool.uiResourceUri());
            }
            ArrayNode visibility = ui.putArray("visibility");
            String role = tool.role() != null ? tool.role() : McpToolRoles.of(tool.name());
            if (role != null) {
                meta.put(McpScreenTool.META_ROLE, role);
            }
            if (McpScreenToolCatalog.forModel().contains(tool.name())) {
                visibility.add("model");
            }
            visibility.add("app");
            listed.add(entry);
        }
        return MAPPER.createObjectNode().set("tools", listed);
    }

    /**
     * Guardrail 안에서 부른다. 이 사람의 Tool Policy 를 다시 재고, 거절이든 성공이든 {@code auditActor} 의 줄을 한 줄 남긴다 —
     * 예상 못 한 실패는 던져 {@link McpToolCalls#contained} 울타리가 남긴다.
     */
    public JsonNode callTool(String userId, String name, Map<String, Object> arguments, String auditActor) {
        McpScreenTool tool = tools.get(name);
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        if (tool == null) {
            return error("tool '" + name + "' is not available");
        }
        ToolCallGate.Decision decision = surfaceGate.check(userId, name);
        if (!decision.allowed()) {
            record(auditActor, name, args, false, decision.reason());
            return error(decision.message());
        }
        if (!tool.openTo(userId)) {
            record(auditActor, name, args, false, "not open to this person");
            return error("'" + name + "' is not available to this person: the screen it serves is closed to them.");
        }
        String unknown = unknownArgument(tool, args);
        if (unknown != null) {
            String message = "'" + unknown + "' is not an argument of " + name;
            record(auditActor, name, args, false, message);
            return error(message);
        }
        if (tool.writes()) {
            return ask(userId, tool, args, auditActor);
        }
        JsonNode data;
        try {
            data = tool.call(userId, args);
        } catch (RuntimeException e) {
            if (!McpToolSupport.isRefusal(e)) {
                throw e;
            }
            String refusal = McpToolSupport.errorText(e);
            record(auditActor, name, args, false, refusal);
            return error(refusal);
        }
        record(auditActor, name, args, true, null);
        ObjectNode envelope = MAPPER.createObjectNode().put("success", true);
        envelope.set("data", data);
        if (tool instanceof McpExportTools.FileTool) {
            return McpExportTools.linkResult(envelope);
        }
        JsonNode summary = tool.summary(data);
        if (summary != null) {
            // 모델은 요약을, 이 도구의 화면은 structuredContent 의 전체를 본다.
            ObjectNode result = (ObjectNode) McpToolSupport.toolResult(MAPPER, McpToolSupport.serialize(MAPPER, summary), false);
            result.set("structuredContent", envelope);
            return result;
        }
        return McpToolSupport.toolResult(MAPPER, McpToolSupport.serialize(MAPPER, envelope), false);
    }

    // 물을 길이 form elicitation 일 때만 묻는다 — 길이 없는데 물었다고 남기면 Audit Log 가 거짓이 된다. chat 의 확인 카드는 화면 도구를
    // 모르므로(앱 전용이라 Orchestrator 의 모델에 서지 않는다) 그 길로도 묻지 않는다.
    private JsonNode ask(String userId, McpScreenTool tool, Map<String, Object> args, String auditActor) {
        String name = tool.name();
        if (McpPersonReach.current() != McpPersonReach.FORM) {
            record(auditActor, name, args, false, "no way to ask the person");
            return error("Nothing was written. " + name + " writes only after the person approves it, and this client "
                    + "cannot ask them: it does not declare form elicitation on a request of the 2026-07-28 revision "
                    + "(input_required).");
        }
        McpCard question;
        try {
            question = tool.question(userId, args, wordsOf(userId));
        } catch (RuntimeException e) {
            if (!McpToolSupport.isRefusal(e)) {
                throw e;
            }
            String refusal = McpToolSupport.errorText(e);
            record(auditActor, name, args, false, refusal);
            return error(refusal);
        }
        record(auditActor, name, args, true, null, STAGE_ASKED);
        ObjectNode data = MAPPER.createObjectNode().put(FIELD_CONFIRM_REQUIRED, true).put(FIELD_SCREEN_WRITE, true);
        data.set(FIELD_QUESTION, question.json());
        ObjectNode envelope = MAPPER.createObjectNode().put("success", true);
        envelope.set("data", data);
        return McpToolSupport.toolResult(MAPPER, McpToolSupport.serialize(MAPPER, envelope), false);
    }

    /**
     * 사람의 답을 실은 재시도를 이 사람의 Tool Policy 로 다시 잰다 — 물은 뒤 숨기거나 막은 도구는 첫 호출처럼 거절한다.
     *
     * @return 거절 결과. 열려 있으면 null
     */
    public JsonNode refusalByToolPolicy(String userId, String name, Map<String, Object> arguments) {
        ToolCallGate.Decision decision = surfaceGate.check(userId, name);
        if (decision.allowed()) {
            return null;
        }
        record(userId, name, arguments == null ? Map.of() : arguments, false, decision.reason());
        return error(decision.message());
    }

    /**
     * 사람이 승인한 쓰기 — 승인한 그 사람이 행위자다.
     *
     * @throws RuntimeException 도구의 거절도 예상 못 한 실패도 줄을 남기고 그대로 던진다 — 거절이면 답을 받은 쪽이 물음을 다시 답할 수 있게 둔다
     */
    JsonNode runApproved(String userId, String name, Map<String, Object> arguments) {
        McpScreenTool tool = tools.get(name);
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        if (tool == null || !tool.writes()) {
            return error("tool '" + name + "' is not available");
        }
        JsonNode data;
        try {
            data = tool.call(userId, args);
        } catch (RuntimeException e) {
            if (McpToolSupport.isRefusal(e)) {
                record(userId, name, args, false, McpToolSupport.errorText(e));
            } else {
                // 답을 실은 재시도의 울타리는 줄을 남기지 않는다. 어디까지 썼는지 모르는 실패라, 쓰지 않은 거절과 단계로 가른다.
                record(userId, name, args, false, McpToolSupport.errorText(e), STAGE_APPROVED);
            }
            throw e;
        }
        record(userId, name, args, true, null, STAGE_APPROVED);
        ObjectNode envelope = MAPPER.createObjectNode().put("success", true);
        envelope.set("data", data);
        return McpToolSupport.toolResult(MAPPER, McpToolSupport.serialize(MAPPER, envelope), false);
    }

    /** 사람이 쓰지 않기로 했다 — 시스템의 거절이 아니라 allowed 는 참이고, 어떻게 답했는지를 남긴다. */
    void declined(String userId, String name, Map<String, Object> arguments, String how) {
        record(userId, name, arguments == null ? Map.of() : arguments, true, null, STAGE_DECLINED + " (" + how + ")");
    }

    private McpPersonDecision.Words wordsOf(String userId) {
        return new McpPersonDecision.Words(CardWords.spoken().orElseGet(() -> personUiLanguage == null ? UiLanguage.EN
                : personUiLanguage.of(userId)));
    }

    private static String unknownArgument(McpScreenTool tool, Map<String, Object> args) {
        Set<String> declared = new HashSet<>();
        tool.inputSchema().path("properties").fieldNames().forEachRemaining(declared::add);
        // 조회 목적은 받지 않는 Universe 에서도 거절하지 않고 버린다 — 목록을 읽은 뒤 설정이 꺼진 호출이 막히지 않게.
        if (McpInquiryPurposeArgument.TOOLS.contains(tool.name())) {
            declared.add(McpInquiryPurposeArgument.ARG);
        }
        return args.keySet().stream().filter(argument -> !declared.contains(argument)).findFirst().orElse(null);
    }

    private void record(String auditActor, String name, Map<String, Object> args, boolean allowed, String reason) {
        record(auditActor, name, args, allowed, reason, null);
    }

    // 쓰는 도구의 줄은 물음·승인·거절 중 어느 단계인지를 앞에 단다 — 같은 이름의 줄이 셋이라 단계 없이는 쓰였는지 모른다.
    private void record(String auditActor, String name, Map<String, Object> args, boolean allowed, String reason,
                        String stage) {
        StringJoiner summary = new StringJoiner(" ");
        if (stage != null) {
            summary.add("stage=" + stage);
        }
        args.forEach((argument, value) -> summary.add(argument + "=" + AuditLogService.maskArgument(argument, value)));
        auditLogService.recordAs(auditActor, "tool." + name, McpSurface.DATA.getServerName(), allowed, reason,
                summary.length() == 0 ? null : summary.toString());
    }

    private static JsonNode error(String text) {
        return McpToolSupport.toolResult(MAPPER, text, true);
    }
}
