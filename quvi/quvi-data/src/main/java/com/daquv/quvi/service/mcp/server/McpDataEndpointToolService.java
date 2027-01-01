package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.report.ReportWorkflowTracker;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workflow.NodeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.ARG_ENDPOINT_ID;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.ARG_PARAMS;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.TOOL_DELETE_ENDPOINT;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.TOOL_LIST_ENDPOINTS;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.TOOL_CALL_ENDPOINT;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.TOOL_READ_ENDPOINT;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.TOOL_CREATE_ENDPOINT;
import static com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog.TOOL_UPDATE_ENDPOINT;
import static com.daquv.quvi.service.mcp.server.McpToolSupport.stringArg;

/**
 * 데이터 표면(DATA)이 함께 내는 Data Endpoint 도구 — 보고서 화면 코드는 밖의 agent 가 자기 쪽에서 쓰고, quvi-data 는 그 화면이 부를
 * 데이터 길(Data Endpoint)만 낸다. 도구 정의는 {@link McpDataEndpointCatalog}, endpoint 는 {@link McpDataEndpointService} 가
 * 맡고 여기는 분기와 trace 다.
 *
 * <p>CreateDataEndpoint·UpdateDataEndpoint·CallDataEndpoint·ReadDataEndpoint 는 호출마다 REPORT workflow 한 행이 되어
 * 운영자 trace 에 뜬다 — 대화가 없는 이 표면의 호출은 이 자리가 아니면 어디에도 안 남는다. 신원은 매 호출의 헤더가 정하고
 * session 은 신원을 담지 않는다 — 한 session 으로 여러 사람이 부른다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpDataEndpointToolService {

    private final McpDataEndpointService endpointService;
    private final ObjectMapper objectMapper;
    private final ReportWorkflowTracker workflowTracker;
    private final NodeService nodeService;
    private final AuditLogService auditLogService;
    /** 이 표면의 관문 — {@code quvi-data:<tool>} 정책이 있으면 그것, 없으면 tool 이름의 정책. */
    private final ToolCallGate surfaceGate;
    /** 표면을 거치지 않는 같은 능력의 관문 — 그 표면 정책의 숨김은 보지 않는다. */
    private final ToolCallGate callerGate;

    public McpDataEndpointToolService(McpDataEndpointService endpointService, ObjectMapper objectMapper,
                            AuditLogService auditLogService, ToolPolicyService toolPolicyService,
                            ReportWorkflowTracker workflowTracker, NodeService nodeService) {
        this.endpointService = endpointService;
        this.objectMapper = objectMapper;
        this.workflowTracker = workflowTracker;
        this.nodeService = nodeService;
        this.auditLogService = auditLogService;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
        this.callerGate = toolPolicyService.forSurfaceCallers(McpSurface.DATA.getServerName());
    }

    /**
     * 이 사람이 부를 수 없는 도구는 목록에서 뺀다 — ReadDataEndpoint 는 CallDataEndpoint 의 정책으로 잰다. 그 뒤에 이 사람이
     * 도구로 세운 endpoint 를 잇는다 — CallDataEndpoint 와 같은 일이라 그 정책으로 잰다.
     */
    public JsonNode listTools(String userId) {
        JsonNode all = McpDataEndpointCatalog.listTools();
        ArrayNode kept = objectMapper.createArrayNode();
        for (JsonNode tool : all.path("tools")) {
            if (surfaceGate.check(userId, McpDataEndpointCatalog.policyToolOf(tool.path("name").asText())).allowed()) {
                kept.add(tool);
            }
        }
        if (userId != null && surfaceGate.check(userId, TOOL_CALL_ENDPOINT).allowed()) {
            // endpoint 하나를 읽지 못했다고 이 사람의 도구 목록 전체가 서지 않으면 대화가 멈춘다 — 그 도구들만 빠진다.
            try {
                endpointService.toolsOf(userId).forEach(kept::add);
            } catch (RuntimeException e) {
                log.warn("Data Endpoint 도구 목록을 읽지 못해 빼고 낸다 (userId={})", userId, e);
            }
        }
        ObjectNode result = objectMapper.createObjectNode();
        result.set("tools", kept);
        return result;
    }

    /** 이 사람의 tools/list 에 선 endpoint 이름인가 — 그 목록에 없는 이름은 없는 이름이다. */
    public boolean offersEndpointTool(String userId, String toolName) {
        return McpDataEndpointCatalog.isEndpointToolName(toolName)
                && endpointService.endpointOfTool(userId, toolName) != null;
    }

    /**
     * 도구로 세운 endpoint 의 호출 — CallDataEndpoint 로 바꿔 부른다. Tool Policy·Audit Log·trace 가 모두 그 도구의 것이다.
     * 그 사이 도구에서 내려 이름이 없으면 오류다.
     */
    public JsonNode callEndpointTool(McpSession session, String userId, String toolName, Map<String, Object> arguments,
                                     boolean recordReads, String auditActor) {
        String endpointId = endpointService.endpointOfTool(userId, toolName);
        if (endpointId == null) {
            return toolResult("tool '" + toolName + "' is no longer one of the Data Endpoints you can call — list "
                    + "them with ListDataEndpoints", true);
        }
        return callTool(session, userId, TOOL_CALL_ENDPOINT,
                McpDataEndpointService.callArgumentsOf(endpointId, arguments == null ? Map.of() : arguments),
                recordReads, auditActor);
    }

    /**
     * @param userId      이번 호출의 헤더가 세운 신원
     * @param recordReads 조회(목록·호출)를 Audit Log 에 남기는가 — 부른 쪽이 밖의 agent 면 참, 조회를 chat 대화가 들고 있는
     *                    quvi-data 자신의 Orchestrator 면 거짓. 등록·갱신·삭제와 Tool Policy 거절은 어느 쪽이든 남는다
     * @param auditActor  이 호출이 남기는 줄의 행위자 — 사람이 부른 것이면 {@code userId}
     */
    public JsonNode callTool(McpSession session, String userId, String toolName, Map<String, Object> arguments,
                             boolean recordReads, String auditActor) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        ToolCallGate.Decision decision = surfaceGate.check(userId, McpDataEndpointCatalog.policyToolOf(toolName));
        if (!decision.allowed()) {
            auditLogService.recordAs(auditActor, "tool." + toolName, targetOf(args), false, decision.reason(), null);
            return toolResult(decision.message(), true);
        }
        // 기록에 보이는 인자 — 남의 endpoint 를 부르면 그 소유자를 단다. 실행은 받은 인자 그대로다.
        Map<String, Object> shown = args;
        try {
            shown = sharedOwnerShown(userId, toolName, args);
            JsonNode result = switch (toolName) {
                case TOOL_CREATE_ENDPOINT -> tracked(userId, TOOL_CREATE_ENDPOINT, args, stringArg(args, "question"),
                        workflowId -> endpointService.save(userId, args, workflowId));
                case TOOL_UPDATE_ENDPOINT -> tracked(userId, TOOL_UPDATE_ENDPOINT, args, "endpointId=" + args.get(ARG_ENDPOINT_ID),
                        workflowId -> endpointService.update(userId, args, workflowId));
                case TOOL_CALL_ENDPOINT, TOOL_READ_ENDPOINT -> {
                    // 남의 endpoint 를 부른 turn 은 그 소유자도 적는다 — trace 를 따라가면 그 사람의 것이 아닌 문장에 닿는다.
                    Map<String, Object> traced = shown;
                    Object owner = traced.get(ARG_ENDPOINT_OWNER);
                    boolean readsOnly = TOOL_READ_ENDPOINT.equals(toolName);
                    yield tracked(userId, toolName, traced, "endpointId=" + args.get(ARG_ENDPOINT_ID)
                                    + (owner == null ? "" : " owner=" + owner),
                            workflowId -> readsOnly ? endpointService.read(userId, args, workflowId)
                                    : endpointService.run(userId, args, workflowId));
                }
                case TOOL_LIST_ENDPOINTS -> endpointService.list(userId);
                case TOOL_DELETE_ENDPOINT -> endpointService.delete(userId, args);
                default -> toolResult("tool '" + toolName + "' is not available on the "
                        + McpSurface.DATA.getServerName() + " surface", true);
            };
            return recordReads || !McpDataEndpointCatalog.isRead(toolName) ? recorded(auditActor, toolName, shown, result)
                    : result;
        } catch (RuntimeException e) {
            log.warn("MCP Data Endpoint tools/call 실패 (tool={}, userId={})", toolName, userId, e);
            String error = McpToolSupport.errorText(e);
            if (recordReads || !McpDataEndpointCatalog.isRead(toolName)) {
                auditLogService.recordAs(auditActor, "tool." + toolName, targetOf(shown), false, error, null);
            }
            return toolResult(error, true);
        }
    }

    // ── 사람이 정한 쓰기 저장 — MCP 의 답(form elicitation). 첫 호출 뒤 막은 도구는 첫 호출처럼 거절한다. ──

    Map<String, Object> approveCreate(String userId, String tool, String endpointId, long pendingSince) {
        requireOpen(userId, tool);
        return endpointService.approveCreate(userId, endpointId, pendingSince, WriteTrail.VIA_FORM);
    }

    void declineCreate(String userId, String tool, String endpointId, long pendingSince, String reason) {
        endpointService.declineCreate(userId, endpointId, pendingSince, reason, WriteTrail.VIA_FORM);
    }

    /**
     * 보고서 화면의 쓰기 호출 — 길이 달라도 CallDataEndpoint 의 Tool Policy 를 받는다. 닫혔으면 던진다. 데이터 표면에서 숨긴 것은
     * 그 표면만 묶으므로 여기서는 보지 않는다.
     */
    public void requireCallOpen(String userId) {
        requireOpen(callerGate, userId, TOOL_CALL_ENDPOINT);
    }

    void requireOpen(String userId, String tool) {
        requireOpen(surfaceGate, userId, tool);
    }

    // endpoint 도구와 ReadDataEndpoint 의 정책은 CallDataEndpoint 의 것이다 — 같은 능력이다.
    private void requireOpen(ToolCallGate gate, String userId, String tool) {
        String policyTool = McpDataEndpointCatalog.policyToolOf(tool);
        ToolCallGate.Decision decision = gate.check(userId, policyTool);
        if (!decision.allowed()) {
            auditLogService.recordAs(userId, "tool." + policyTool, McpSurface.DATA.getServerName(), false,
                    decision.reason(), null);
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, decision.message());
        }
    }

    /**
     * 한 호출을 REPORT workflow 한 행으로 — 도구가 isError 로 끝나거나 던지면 그 행도 실패로 닫는다. node state 에 그 호출의
     * 인자와 결과를 둔다: LLM 이 없어 generation 이 서지 않으므로 trace 가 in/out 을 보일 곳이 여기뿐이다.
     *
     * @param work 이 호출의 workflowId 를 받는다
     */
    private JsonNode tracked(String userId, String toolName, Map<String, Object> args, String label,
                             Function<String, JsonNode> work) {
        String workflowId = UUID.randomUUID().toString();
        String question = label == null || label.isBlank() ? toolName : toolName + " " + label;
        String[] nodeId = new String[1];
        try {
            return workflowTracker.runSync(workflowId, userId,
                    question.length() > 200 ? question.substring(0, 200) : question, toolName,
                    id -> {
                        nodeId[0] = id;
                        JsonNode result = work.apply(workflowId);
                        if (result.path("isError").asBoolean(false)) {
                            throw new ToolFailed(result);
                        }
                        return result;
                    },
                    result -> callState(toolName, args, result));
        } catch (ToolFailed e) {
            replaceFailedState(nodeId[0], callState(toolName, args, e.result));
            return e.result;
        } catch (RuntimeException e) {
            // 던진 실패도 in/out 으로 — 실패 닫기가 적은 원문은 "error" 로 남긴다.
            Map<String, Object> state = callState(toolName, args, toolResult(McpToolSupport.errorText(e), true));
            state.put("error", e.toString());
            replaceFailedState(nodeId[0], state);
            throw e;
        }
    }

    // 실패 닫기가 적은 {"error"} 를 in/out 으로 바꾼다 — 상태·종료 시각은 그대로 둔다. node 가 서기 전에 던졌으면 바꿀 것이 없다.
    private void replaceFailedState(String nodeId, Map<String, Object> state) {
        if (nodeId == null) {
            return;
        }
        try {
            nodeService.replaceNodeState(nodeId, state);
        } catch (RuntimeException ex) {
            log.warn("Data Endpoint 실패 호출의 node state 기록 실패 (nodeId={})", nodeId, ex);
        }
    }

    private static Map<String, Object> callState(String toolName, Map<String, Object> args, JsonNode result) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("tool", toolName);
        state.put("arguments", args);
        state.put("result", result.path("content").path(0).path("text").asText(""));
        state.put("isError", result.path("isError").asBoolean(false));
        return state;
    }

    /** 도구 실패를 workflow 실패로 닫기 위한 운반체 — 응답은 그대로 돌려준다. */
    private static final class ToolFailed extends RuntimeException {
        private final transient JsonNode result;

        ToolFailed(JsonNode result) {
            super(result.path("content").path(0).path("text").asText(), null, false, false);
            this.result = result;
        }
    }

    private JsonNode recorded(String auditActor, String toolName, Map<String, Object> args, JsonNode result) {
        boolean failed = result.path("isError").asBoolean(false);
        auditLogService.recordAs(auditActor, "tool." + toolName, targetOf(args), !failed,
                failed ? result.path("content").path(0).path("text").asText("tool error") : null, null);
        return result;
    }

    /** 이 호출이 가리킨 endpoint(남의 것이면 그 소유자까지) — 없으면 표면 자체. */
    private static String targetOf(Map<String, Object> args) {
        if (args.get(ARG_ENDPOINT_ID) == null) {
            return McpSurface.DATA.getServerName();
        }
        Object owner = args.get(ARG_ENDPOINT_OWNER);
        return "endpoint " + args.get(ARG_ENDPOINT_ID) + (owner == null ? "" : " of " + owner);
    }

    // 서버가 단 표시다 — 도구 인자가 아니라 trace 의 node state 와 Audit Log 대상에만 쓰인다. 실행에는 넘기지 않는다.
    private static final String ARG_ENDPOINT_OWNER = "endpointOwner";

    private Map<String, Object> sharedOwnerShown(String userId, String toolName, Map<String, Object> args) {
        if (!TOOL_CALL_ENDPOINT.equals(toolName) && !TOOL_READ_ENDPOINT.equals(toolName)) {
            return args;
        }
        String owner = endpointService.sharedOwnerOf(userId, stringArg(args, ARG_ENDPOINT_ID));
        if (owner == null) {
            return args;
        }
        Map<String, Object> out = new LinkedHashMap<>(args);
        out.put(ARG_ENDPOINT_OWNER, owner);
        return out;
    }

    private JsonNode toolResult(String text, boolean isError) {
        return McpToolSupport.toolResult(objectMapper, text, isError);
    }
}
