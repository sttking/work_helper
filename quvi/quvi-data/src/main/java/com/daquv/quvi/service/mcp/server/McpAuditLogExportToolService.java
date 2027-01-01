package com.daquv.quvi.service.mcp.server;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditLogFile;
import com.daquv.quvi.service.audit.AuditLogReadScope;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_ACTION_KIND;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_ACTOR;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_ALLOWED;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_CHANNEL;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_FROM;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_TARGET;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_TO;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.ARG_VIEW;
import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.TOOL_EXPORT_AUDIT_LOG;

/**
 * 데이터 표면의 ExportAuditLog — Audit Log 의 줄을 파일로 내준다. 호출은 파일을 만들지 않고 MCP 의 {@code resource_link} 하나를 낸다:
 * 같은 사람이 같은 표면에서 {@code resources/read} 하면 {@link McpExportFiles} 가 그때 그 사람으로 {@link AuditLogFile} 을 돌린다.
 *
 * <p>읽는 사람과 범위는 Audit Log 화면과 같은 판정({@link AuditLogReadScope})이다 — 목록에 서는 것도, 호출도, 읽기도 그 역할이 있을
 * 때뿐이고, 범위는 읽을 때의 신원·배정으로 정한다. 주소에는 거르는 조건만 실리고 범위는 실리지 않는다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpAuditLogExportToolService implements McpExportTools.FileSource {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    // 주소 안에서 인자를 싣는 자리 — 읽을 때 호출과 같은 해석(conditionOf)을 다시 돈다.
    private static final String KEY_ARGUMENTS = "a";
    private static final String BASE_NAME = "audit_log";

    private final AuditLogFile files;
    private final McpStatelessHandles handles;
    private final ToolCallGate surfaceGate;
    private final AuditLogService auditLogService;

    public McpAuditLogExportToolService(AuditLogFile files, McpStatelessHandles handles,
                                        ToolPolicyService toolPolicyService, AuditLogService auditLogService) {
        this.files = files;
        this.handles = handles;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.auditLogService = auditLogService;
    }

    @Override
    public String name() {
        return TOOL_EXPORT_AUDIT_LOG;
    }

    @Override
    public boolean openTo(String userId) {
        return AuditLogReadScope.isReader();
    }

    public boolean offers(String name) {
        return TOOL_EXPORT_AUDIT_LOG.equals(name);
    }

    /** Audit Log 을 읽는 역할이 없거나 Tool Policy 가 닫았으면 목록에서 뺀다. 요청 thread 에서 부른다. */
    public JsonNode listTools(String userId) {
        ArrayNode tools = MAPPER.createArrayNode();
        if (AuditLogReadScope.isReader() && surfaceGate.check(userId, TOOL_EXPORT_AUDIT_LOG).allowed()) {
            tools.add(McpAuditLogCatalog.exportTool());
        }
        return MAPPER.createObjectNode().set("tools", tools);
    }

    /**
     * Guardrail 안에서, 요청 thread 에서 부른다. 거절이든 성공이든 {@code auditActor} 의 줄을 한 줄 남긴다.
     */
    public JsonNode callTool(String userId, Map<String, Object> arguments, String auditActor) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        ToolCallGate.Decision decision = surfaceGate.check(userId, TOOL_EXPORT_AUDIT_LOG);
        if (!decision.allowed()) {
            record(auditActor, args, false, decision.reason());
            return error(decision.message());
        }
        if (!AuditLogReadScope.isReader()) {
            record(auditActor, args, false, "not an Audit Log reader");
            return error("The Audit Log is read only by a System Admin, Access Admin, Auditor or Universe Admin; this "
                    + "person holds none of those roles.");
        }
        String unknown = args.keySet().stream()
                .filter(name -> !McpAuditLogCatalog.exportTool().path("inputSchema").path("properties").has(name))
                .findFirst().orElse(null);
        if (unknown != null) {
            String message = "'" + unknown + "' is not an argument of " + TOOL_EXPORT_AUDIT_LOG;
            record(auditActor, args, false, message);
            return error(message);
        }
        JsonNode data;
        try {
            // 인자는 지금 해석한다 — 틀린 인자로 주소를 내면 읽을 때에야 거절된다.
            conditionOf(args);
            String format = McpExportTools.format(args);
            ObjectNode link = MAPPER.createObjectNode();
            Map<String, Object> filters = new LinkedHashMap<>(args);
            filters.remove(McpExportTools.ARG_FORMAT);
            link.set(KEY_ARGUMENTS, MAPPER.valueToTree(filters));
            data = McpExportTools.link(handles, userId, TOOL_EXPORT_AUDIT_LOG, format, BASE_NAME, link);
        } catch (RuntimeException e) {
            if (!McpToolSupport.isRefusal(e)) {
                throw e;
            }
            String refusal = McpToolSupport.errorText(e);
            record(auditActor, args, false, refusal);
            return error(refusal);
        }
        record(auditActor, args, true, null);
        ObjectNode envelope = MAPPER.createObjectNode().put("success", true);
        envelope.set("data", data);
        return McpExportTools.linkResult(envelope);
    }

    @Override
    public McpExportTools.Produced produce(String userId, JsonNode link) {
        Map<String, Object> args = link.path(KEY_ARGUMENTS).isObject()
                ? MAPPER.convertValue(link.get(KEY_ARGUMENTS), MAPPER.getTypeFactory()
                        .constructMapType(LinkedHashMap.class, String.class, Object.class))
                : Map.of();
        AuditLogFile.Made file = files.make(conditionOf(args), link.path(McpExportTools.KEY_FORMAT).asText());
        return new McpExportTools.Produced(file.fileName(), file.contentType(), file.body());
    }

    // 모르는 값은 거절한다 — 오타 하나로 "막힌 줄만" 이 "전부" 가 되면 받는 쪽은 그것을 모른 채 파일을 믿는다.
    static AuditLogCondition conditionOf(Map<String, Object> args) {
        String view = text(args, ARG_VIEW);
        if (view != null && !McpAuditLogCatalog.VIEWS.contains(view)) {
            throw McpExportTools.invalid(oneOf(ARG_VIEW, view, McpAuditLogCatalog.VIEWS));
        }
        String kind = text(args, ARG_ACTION_KIND);
        if (kind != null && !McpAuditLogCatalog.KINDS.contains(kind)) {
            throw McpExportTools.invalid(oneOf(ARG_ACTION_KIND, kind, McpAuditLogCatalog.KINDS));
        }
        String channel = text(args, ARG_CHANNEL);
        if (channel != null && !AuditOrigin.CHANNELS.contains(channel)) {
            throw McpExportTools.invalid(oneOf(ARG_CHANNEL, channel, AuditOrigin.CHANNELS));
        }
        Object allowed = args.get(ARG_ALLOWED);
        if (allowed != null && !(allowed instanceof Boolean)) {
            throw McpExportTools.invalid("'" + ARG_ALLOWED + "' is true or false");
        }
        return new AuditLogCondition(text(args, ARG_ACTOR), kind == null ? null : AuditActionKind.valueOf(kind),
                text(args, ARG_TARGET), date(args, ARG_FROM), date(args, ARG_TO), (Boolean) allowed, null, channel,
                McpAuditLogCatalog.VIEW_CHANGES.equals(view), null);
    }

    private static String text(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value != null && !(value instanceof String)) {
            throw McpExportTools.invalid("'" + name + "' is a string");
        }
        return Strings.stripToNull((String) value);
    }

    private static LocalDate date(Map<String, Object> args, String name) {
        String value = text(args, name);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw McpExportTools.invalid("'" + name + "' `" + value + "` is not a date like 2026-09-15");
        }
    }

    private static String oneOf(String name, String value, List<String> allowed) {
        return "'" + name + "' `" + value + "` is not one of " + String.join(", ", allowed);
    }

    private void record(String auditActor, Map<String, Object> args, boolean allowed, String reason) {
        StringJoiner summary = new StringJoiner(" ");
        args.forEach((argument, value) -> summary.add(argument + "=" + AuditLogService.maskArgument(argument, value)));
        auditLogService.recordAs(auditActor, "tool." + TOOL_EXPORT_AUDIT_LOG, McpSurface.DATA.getServerName(), allowed,
                reason, summary.length() == 0 ? null : summary.toString());
    }

    private static JsonNode error(String text) {
        return McpToolSupport.toolResult(MAPPER, text, true);
    }
}
