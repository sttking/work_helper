package com.daquv.quvi.service.mcp.server;

import java.util.Map;
import java.util.StringJoiner;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.tool.ReadAuditLogHandler;
import com.daquv.quvi.controller.AuditLogController;
import com.daquv.quvi.service.audit.AuditLogReadScope;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

import static com.daquv.quvi.service.mcp.server.McpAuditLogCatalog.TOOL_READ_AUDIT_LOG;

/**
 * 데이터 표면의 ReadAuditLog — operator tools 의 같은 도구를 그 handler 그대로 돌린다. Audit Log 화면이 읽는 것을 화면과 같은 컨트롤러로
 * 읽으므로 범위·거절이 화면과 같다({@link AuditLogReadScope}). Semantic Layer 를 읽지 않아 Branch 를 pin 하지 않는다.
 *
 * <p>목록에 서는 것도 호출도 Audit Log 을 읽는 역할이 있을 때뿐이다 — ExportAuditLog 와 같은 문이다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpAuditLogReadToolService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final ReadAuditLogHandler handler;
    private final ToolCallGate surfaceGate;
    private final AuditLogService auditLogService;

    public McpAuditLogReadToolService(AuditLogController auditLogController, ToolPolicyService toolPolicyService,
                                      AuditLogService auditLogService) {
        this.handler = new ReadAuditLogHandler(auditLogController);
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.auditLogService = auditLogService;
    }

    public boolean offers(String name) {
        return TOOL_READ_AUDIT_LOG.equals(name);
    }

    /** Audit Log 을 읽는 역할이 없거나 Tool Policy 가 닫았으면 목록에서 뺀다. 요청 thread 에서 부른다. */
    public JsonNode listTools(String userId) {
        ArrayNode tools = MAPPER.createArrayNode();
        if (AuditLogReadScope.isReader() && surfaceGate.check(userId, TOOL_READ_AUDIT_LOG).allowed()) {
            tools.add(McpAuditLogCatalog.readTool());
        }
        return MAPPER.createObjectNode().set("tools", tools);
    }

    /** Guardrail 안에서, 요청 thread 에서 부른다. 거절이든 성공이든 {@code auditActor} 의 줄을 한 줄 남긴다. */
    public JsonNode callTool(String userId, Map<String, Object> arguments, String auditActor) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        ToolCallGate.Decision decision = surfaceGate.check(userId, TOOL_READ_AUDIT_LOG);
        if (!decision.allowed()) {
            record(auditActor, args, false, decision.reason());
            return error(decision.message());
        }
        if (!AuditLogReadScope.isReader()) {
            record(auditActor, args, false, "not an Audit Log reader");
            return error("The Audit Log is read only by a System Admin, Access Admin, Auditor or Universe Admin; this "
                    + "person holds none of those roles.");
        }
        String response;
        try {
            // 상태는 쓰지 않는다 — 읽는 사람과 범위는 이 요청 thread 의 신원으로 컨트롤러가 정한다.
            response = handler.execute(null, TOOL_READ_AUDIT_LOG, args);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        boolean failed = ToolResponse.isError(response);
        record(auditActor, args, !failed, failed ? ToolResponse.errorReason(response) : null);
        return McpToolSupport.toolResult(MAPPER, response, failed);
    }

    private void record(String auditActor, Map<String, Object> args, boolean allowed, String reason) {
        StringJoiner summary = new StringJoiner(" ");
        args.forEach((argument, value) -> summary.add(argument + "=" + AuditLogService.maskArgument(argument, value)));
        auditLogService.recordAs(auditActor, "tool." + TOOL_READ_AUDIT_LOG, McpSurface.DATA.getServerName(), allowed,
                reason, summary.length() == 0 ? null : summary.toString());
    }

    private static JsonNode error(String text) {
        return McpToolSupport.toolResult(MAPPER, text, true);
    }
}
