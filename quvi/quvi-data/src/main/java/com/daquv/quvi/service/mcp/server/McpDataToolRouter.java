package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolDispatcher;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.guardrail.GuardrailService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 데이터 평면의 tool 을 셋(질문·SQL 도구, 저장 질의 도구, 알림 도구)에 나눠 준다 — 목록을 잇고, 이름으로 호출을 보내고, 그 호출의
 * Audit Log 행위자를 정한다. JSON-RPC envelope 은 모른다 — 호출자가 싼다.
 */
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpDataToolRouter {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final McpDataPlaneService dataPlaneService;
    private final McpDataEndpointToolService dataEndpointService;
    private final McpNotificationToolService notificationService;
    private final McpVocToolService vocService;
    private final GuardrailService guardrailService;
    private final AuditLogService auditLogService;
    private final SettingService settingService;
    private final McpDataToolMetadata metadata = new McpDataToolMetadata();
    // MCP 서버를 켠 배포에 늘 있다 — 없으면(손으로 만든 test) 이 도구를 모른다.
    private McpStarterQuestionToolService starterQuestionService;

    @Autowired(required = false)
    void setStarterQuestionService(McpStarterQuestionToolService starterQuestionService) {
        this.starterQuestionService = starterQuestionService;
    }

    // MCP 서버를 켠 배포에 늘 있다 — 없으면(손으로 만든 test) 이 도구를 모른다. 목록에 서는 것은 Audit Log 을 읽는 사람에게만이다.
    private McpAuditLogExportToolService auditLogExport;
    private McpAuditLogReadToolService auditLogRead;

    @Autowired(required = false)
    void setAuditLogRead(McpAuditLogReadToolService auditLogRead) {
        this.auditLogRead = auditLogRead;
    }

    @Autowired(required = false)
    void setAuditLogExport(McpAuditLogExportToolService auditLogExport) {
        this.auditLogExport = auditLogExport;
    }

    // 어느 client 에게나 같은 목록이다: 앱 전용 표시를 보고 모델에서 빼는 것은 그 목록을 모델에 옮기는 host 의 몫이다(MCP Apps).
    // 손으로 조립한 test 처럼 없으면 아래 화면 도구 갈래는 돌지 않는다.
    private McpScreenToolService screenTools;

    @Autowired(required = false)
    void setScreenTools(McpScreenToolService screenTools) {
        this.screenTools = screenTools;
    }

    /**
     * 데이터 도구 목록 뒤에 저장 질의 도구(이 사람이 도구로 세운 endpoint 포함)와 알림 도구를 잇는다 — 모두 이 사람이 부를 수 있는
     * 것만 들어 있다.
     */
    public JsonNode listTools(McpSession session, String userId) {
        ArrayNode merged = MAPPER.createArrayNode();
        dataPlaneService.listTools(session, userId).path("tools").forEach(merged::add);
        dataEndpointService.listTools(userId).path("tools").forEach(merged::add);
        notificationService.listTools(userId).path("tools").forEach(merged::add);
        vocService.listTools(userId).path("tools").forEach(merged::add);
        if (starterQuestionService != null) {
            starterQuestionService.listTools(userId).path("tools").forEach(merged::add);
        }
        if (auditLogRead != null) {
            auditLogRead.listTools(userId).path("tools").forEach(merged::add);
        }
        if (auditLogExport != null) {
            auditLogExport.listTools(userId).path("tools").forEach(merged::add);
        }
        if (screenTools != null) {
            screenTools.listTools(userId).path("tools").forEach(merged::add);
        }
        ArrayNode listed = merged;
        if (session != null && session.getReadBranch() != null) {
            // Branch 를 읽는 연결은 그 Version 을 읽는 도구만 — 남는 것을 만드는 도구는 부르면 거절되니 목록에도 두지 않는다.
            listed = MAPPER.createArrayNode();
            for (JsonNode tool : merged) {
                if (McpDataPlaneService.readsTheBranch(tool.path("name").asText(null))) {
                    listed.add(tool);
                }
            }
        }
        ObjectNode result = MAPPER.createObjectNode();
        result.set("tools", listed);
        return metadata.describe(result);
    }

    // dispatch 가 고르는 순서 그대로 — 어느 쪽도 받지 않는 이름만 모르는 tool 이다. endpoint 도구는 그 사람의 것만 안다.
    public boolean offers(String name, String userId) {
        return McpDataEndpointCatalog.names().contains(name) || McpNotificationCatalog.names().contains(name)
                || McpVocCatalog.names().contains(name) || dataPlaneService.knows(name)
                || dataEndpointService.offersEndpointTool(userId, name)
                || starterQuestionService != null && starterQuestionService.offers(name)
                || auditLogRead != null && auditLogRead.offers(name)
                || auditLogExport != null && auditLogExport.offers(name)
                || screenTools != null && screenTools.offers(name);
    }

    /**
     * Guardrail 과 울타리({@link McpToolCalls#contained}) 안에서 부른다 — 예외도 {@code isError} 결과로 끝난다.
     *
     * @param operator   요청 스레드에서 읽은 값이어야 한다 — Agent 완료 스레드엔 SecurityContext 가 없다
     * @param firstParty quvi-data 자신의 token 이 실은 호출인가
     */
    public JsonNode call(McpSession session, String userId, boolean operator, boolean firstParty, String calledName,
                         Map<String, Object> arguments) {
        return call(session, userId, operator, firstParty, calledName, arguments, guarded -> { });
    }

    /** @param onGuarded Guardrail 을 지나 도구가 받을 인자 — 사람에게 묻는 물음이 이 인자에 묶인다 */
    public JsonNode call(McpSession session, String userId, boolean operator, boolean firstParty, String calledName,
                         Map<String, Object> arguments,
                         Consumer<Map<String, Object>> onGuarded) {
        // Guardrail 이 막은 줄과 울타리에 닿은 줄도 도구가 남기는 줄과 같은 철자로 — 부른 쪽의 철자는 갈래를 빗나간다.
        String name = McpDataPlaneService.canonicalName(calledName);
        String auditActor = userId;
        // quvi-data 자신의 Orchestrator 가 부른 것은 agent 의 도구 호출이다 — 이 요청은 그 turn 이 보낸 것이라 줄에 출처를 달지 않는다.
        try (AuditOrigin.Scope ignored = firstParty ? AuditOrigin.withoutRequest() : () -> { }) {
            return McpDataToolMetadata.attach(name, McpToolCalls.contained(MAPPER, name, userId,
                    () -> guardrailService.guard(McpSurface.DATA, userId, auditActor, name, arguments,
                            guarded -> {
                                onGuarded.accept(guarded);
                                return dispatch(session, userId, auditActor, operator, firstParty, name, guarded);
                            }),
                    error -> recordEscaped(auditActor, firstParty, name, arguments, error)));
        }
    }

    /**
     * 연결의 Branch 를 읽을 수 없어 {@link #call} 에 오지 못한 호출의 막힌 줄을 남긴다. 이 표면에 없는 이름은 도구 호출이 아니라 줄이
     * 없다.
     */
    public void recordBranchUnreadable(String userId, String calledName, Map<String, Object> arguments, String reason) {
        if (calledName == null || calledName.isBlank() || !offers(calledName, userId)) {
            return;
        }
        String name = McpDataPlaneService.canonicalName(calledName);
        // 줄에 인자가 실리므로 도구에 닿는 호출처럼 Guardrail 을 먼저 지난다 — Mask 규칙이 가릴 값이 그대로 남지 않는다.
        McpToolCalls.contained(MAPPER, name, userId,
                () -> guardrailService.guard(McpSurface.DATA, userId, name, arguments,
                        guarded -> {
                            recordRefused(userId, name, guarded, reason);
                            return McpToolSupport.toolResult(MAPPER, reason, true);
                        }),
                error -> recordRefused(userId, name, arguments, error));
    }

    /** 사람이 승인한 쓰기 — 그 사람이 다시 보낸 호출이라 그 사람이 행위자다. */
    public JsonNode runApprovedWrite(McpSession session, String userId, Map<String, Object> arguments) {
        return dataPlaneService.runApprovedWrite(session, userId, arguments);
    }

    /** 승인한 VOC 등록을 이 표면의 Tool Policy 로 다시 잰다 — 첫 호출 뒤 숨기거나 막은 도구는 첫 호출처럼 거절한다. 열려 있으면 null. */
    public JsonNode refusalByToolPolicy(String userId, Map<String, Object> arguments) {
        return vocService.refusalByToolPolicy(userId, arguments);
    }

    /** 사람에게 물은 뒤에만 쓰는 화면 도구인가 — 화면 도구를 끈 배포에는 그런 이름이 없다. */
    public boolean isScreenWrite(String name) {
        return screenTools != null && screenTools.writes(name);
    }

    /** 사람의 답을 실은 화면 도구 재시도를 이 표면의 Tool Policy 로 다시 잰다. 열려 있으면 null. */
    public JsonNode screenWriteRefusal(String userId, String name, Map<String, Object> arguments) {
        return screenTools == null ? null : screenTools.refusalByToolPolicy(userId, name, arguments);
    }

    private JsonNode dispatch(McpSession session, String userId, String auditActor, boolean operator,
                              boolean firstParty, String name, Map<String, Object> arguments) {
        McpBranchRead.Pin read = session == null ? null : session.getReadBranch();
        if (read != null && !McpDataPlaneService.readsTheBranch(name)) {
            String refusal = McpBranchRead.notOnThisConnection(read, name);
            recordRefused(auditActor, name, arguments, refusal);
            return McpToolSupport.toolResult(MAPPER, refusal, true);
        }
        if (screenTools != null && screenTools.offers(name)) {
            return screenTools.callTool(userId, name, arguments, auditActor);
        }
        if (auditLogRead != null && auditLogRead.offers(name)) {
            return auditLogRead.callTool(userId, arguments, auditActor);
        }
        if (auditLogExport != null && auditLogExport.offers(name)) {
            return auditLogExport.callTool(userId, arguments, auditActor);
        }
        // chat 의 Orchestrator 가 부른 조회는 그 chat 대화가 들고 있다 — 여기서도 남기면 같은 조회가 두 벌이 된다.
        if (McpDataEndpointCatalog.names().contains(name)) {
            return dataEndpointService.callTool(session, userId, name, arguments, !firstParty, auditActor);
        }
        if (McpNotificationCatalog.names().contains(name)) {
            return notificationService.callTool(userId, name, arguments, auditActor);
        }
        if (McpVocCatalog.names().contains(name)) {
            return vocService.callTool(userId, operator, arguments, auditActor);
        }
        if (McpStarterQuestionCatalog.names().contains(name) && starterQuestionService != null) {
            return starterQuestionService.callTool(userId, name, auditActor);
        }
        if (McpDataEndpointCatalog.isEndpointToolName(name) && !dataPlaneService.knows(name)) {
            return dataEndpointService.callEndpointTool(session, userId, name, arguments, !firstParty, auditActor);
        }
        return dataPlaneService.callTool(session, userId, name, arguments, !firstParty, auditActor);
    }

    // 울타리에 닿은 호출은 그 도구가 자기 줄을 남기지 못했다 — 조회는 chat 대화가 든 쪽이면 거기 있고, 조작은 늘 남긴다.
    private void recordEscaped(String auditActor, boolean firstParty, String name, Map<String, Object> arguments,
                               String error) {
        boolean read = McpDataEndpointCatalog.names().contains(name) ? McpDataEndpointCatalog.isRead(name)
                : !McpNotificationCatalog.names().contains(name) && !McpVocCatalog.names().contains(name)
                        && !McpScreenToolCatalog.writes().contains(name);
        if (!firstParty || !read) {
            recordRefused(auditActor, name, arguments, error);
        }
    }

    // 줄에는 파일의 이름만 남는다 — 요청 요약에 알림에 실은 파일의 내용이 들어가지 않게.
    private void recordRefused(String actor, String name, Map<String, Object> arguments, String reason) {
        ToolDispatcher.recordRefusedBeforeDispatch(auditLogService, actor, name,
                McpNotificationCatalog.names().contains(name) ? McpNotificationCatalog.withoutFileContent(arguments) : arguments,
                reason);
    }
}
