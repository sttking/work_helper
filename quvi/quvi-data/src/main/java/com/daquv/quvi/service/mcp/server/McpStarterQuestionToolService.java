package com.daquv.quvi.service.mcp.server;

import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.dto.starterquestion.StarterQuestionChatDto;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.starterquestion.StarterQuestionChatViewService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

import static com.daquv.quvi.service.mcp.server.McpStarterQuestionCatalog.TOOL_LIST_STARTER_QUESTIONS;

/**
 * 데이터 표면의 ListStarterQuestions — 부른 사람의 Universe 의 시작 질문을 빈 채팅 화면이 그 사람에게 보이는 그대로 읽는다.
 *
 * <p>신원은 인자가 아니라 요청 스레드의 토큰이다: {@link StarterQuestionChatViewService}
 * 가 chat 화면과 같은 길로 그 사람의 Universe 를 푼다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpStarterQuestionToolService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private final StarterQuestionChatViewService view;
    private final AuditLogService auditLogService;
    private final ToolCallGate surfaceGate;

    public McpStarterQuestionToolService(StarterQuestionChatViewService view, AuditLogService auditLogService,
                                         ToolPolicyService toolPolicyService) {
        this.view = view;
        this.auditLogService = auditLogService;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
    }

    public boolean offers(String name) {
        return McpStarterQuestionCatalog.names().contains(name);
    }

    /** 이 사람이 부를 수 없으면(Tool Policy, 숨김 포함) 목록에서 뺀다. */
    public JsonNode listTools(String userId) {
        ArrayNode tools = MAPPER.createArrayNode();
        if (surfaceGate.check(userId, TOOL_LIST_STARTER_QUESTIONS).allowed()) {
            tools.add(McpStarterQuestionCatalog.tool());
        }
        return MAPPER.createObjectNode().set("tools", tools);
    }

    /**
     * @param userId     이번 호출의 토큰이 세운 신원 — 요청 스레드에서 부른다(Universe 는 그 스레드의 신원으로 풀린다)
     * @param auditActor 이 호출이 남기는 줄의 행위자 — 사람이 부른 것이면 {@code userId}
     */
    public JsonNode callTool(String userId, String toolName, String auditActor) {
        if (!offers(toolName)) {
            return error("tool '" + toolName + "' is not available on the " + McpSurface.DATA.getServerName() + " surface");
        }
        ToolCallGate.Decision decision = surfaceGate.check(userId, toolName);
        if (!decision.allowed()) {
            auditLogService.recordAs(auditActor, "tool." + toolName, target(), false, decision.reason(), null);
            return error(decision.message());
        }
        StarterQuestionChatDto list;
        try {
            list = view.forCaller();
        } catch (RuntimeException e) {
            // 목록은 화면의 장식이다(SQ-I3) — 못 읽으면 오류가 아니라 빈 목록이다.
            log.warn("ListStarterQuestions 를 읽지 못해 빈 목록으로 낸다 (userId={})", userId, e);
            list = new StarterQuestionChatDto(List.of(), false);
        }
        auditLogService.recordAs(auditActor, "tool." + toolName, target(), true, null, null);
        return McpToolSupport.toolResult(MAPPER, McpToolSupport.serialize(MAPPER, shape(list)), false);
    }

    private static ObjectNode shape(StarterQuestionChatDto list) {
        ObjectNode out = MAPPER.createObjectNode();
        ArrayNode questions = out.putArray("questions");
        list.questions().forEach(item -> questions.addObject().put("question", item.question()));
        out.put("redrawable", list.redrawable());
        return out;
    }

    private static String target() {
        return McpSurface.DATA.getServerName();
    }

    private static JsonNode error(String text) {
        return McpToolSupport.toolResult(MAPPER, text, true);
    }
}
