package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.chat.service.ChatVocService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static com.daquv.quvi.service.mcp.server.McpToolSupport.stringArg;
import static com.daquv.quvi.service.mcp.server.McpVocCatalog.ARG_CONTENT;
import static com.daquv.quvi.service.mcp.server.McpVocCatalog.ARG_WORKFLOW_ID;
import static com.daquv.quvi.service.mcp.server.McpVocCatalog.TOOL_REGISTER_VOC;

/**
 * 데이터 표면의 RegisterVoc — 호출자 자신의 AskData 답에 신고(VOC)를 올린다. 도구 호출은 쓰지 않는다: 신고할 답을 확인해
 * 사람에게 보일 것(agent 가 쓴 글·답 요약)을 돌려주고, 사람이 승인창에서 글을 확인한 답이 {@link #register} 로 온다.
 *
 * <p>사유 목록은 쓰지 않는다 — 내용이 agent 가 쓴 풍부한 서술이고 사람이 확인한다. 등록은 챗 화면과 같은 {@link ChatVocService#create} 를 지난다 — 신고자는 토큰의 사람이고 본인이 볼 수 없는 turn 에는 달 수 없다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpVocToolService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    // 승인창에 싣는 답 글의 상한 — 승인창은 client 가 그리므로 긴 답이 물음을 가리지 않게 한다.
    private static final int SUMMARY_CHARS = 600;

    private final AskDataStore askDataStore;
    private final ObjectProvider<ChatVocService> vocs;
    private final WorkflowTraceReader traceReader;
    private final SettingService settingService;
    private final PersonUiLanguage personUiLanguage;
    private final ToolCallGate surfaceGate;
    // 권유(첫 호출)와 결과(등록·거절)를 같은 이름의 줄로 남긴다 — 권유 대비 등록률을 Audit Log 에서 센다. 없으면(손으로 만든 test) 남기지 않는다.
    private AuditLogService auditLog;

    @Autowired(required = false)
    void setAuditLog(AuditLogService auditLog) {
        this.auditLog = auditLog;
    }

    /** 이 도구의 한 단계를 남긴다 — {@code stage} 는 offered·registered·declined. 판단 근거가 되는 답 id 만 싣는다. */
    void audit(String actor, String workflowId, String stage, String reason) {
        if (auditLog != null) {
            // 거절 줄이 아니다 — 사람이 승인창을 거절한 것은 시스템의 거절이 아니라 allowed 를 거짓으로 두지 않는다.
            auditLog.recordAs(actor, "tool." + TOOL_REGISTER_VOC, "answer " + workflowId, true, null,
                    "stage=" + stage + (reason == null ? "" : " (" + reason + ")"));
        }
    }

    // chat 의 신고 자리(vocSubmit) — 닫힌 사람에게는 이 도구도 내지 않는다. 없으면(chat 을 끈 배포) 신고 화면도 없다.
    private ChatUiPolicyService uiPolicy;

    @Autowired(required = false)
    void setUiPolicy(ChatUiPolicyService uiPolicy) {
        this.uiPolicy = uiPolicy;
    }

    public McpVocToolService(AskDataStore askDataStore, ObjectProvider<ChatVocService> vocs,
                             WorkflowTraceReader traceReader, SettingService settingService,
                             PersonUiLanguage personUiLanguage, ToolPolicyService toolPolicyService) {
        this.askDataStore = askDataStore;
        this.vocs = vocs;
        this.traceReader = traceReader;
        this.settingService = settingService;
        this.personUiLanguage = personUiLanguage;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.DATA.getServerName());
    }

    /** 신고 화면이 없는 배포(chat 끔)나 이 사람이 부를 수 없을 때는 목록에서 뺀다. */
    public JsonNode listTools(String userId) {
        ArrayNode tools = MAPPER.createArrayNode();
        if (vocs.getIfAvailable() != null && submitOpenTo(userId)
                && surfaceGate.check(userId, TOOL_REGISTER_VOC).allowed()) {
            tools.add(McpVocCatalog.tool());
        }
        return MAPPER.createObjectNode().set("tools", tools);
    }

    private boolean submitOpenTo(String userId) {
        return uiPolicy == null
                || Boolean.TRUE.equals(uiPolicy.policyFor(userId, AuthContext.getCurrentRoles()).get("vocSubmit"));
    }

    // 승인창의 답을 다시 잰다 — 그 답은 승인창에 답한 사람이 다시 보낸 호출이라 그 사람이 거절 줄의 행위자다.
    JsonNode refusalByToolPolicy(String userId, Map<String, Object> arguments) {
        return refusalByToolPolicy(userId, arguments, userId);
    }

    private JsonNode refusalByToolPolicy(String userId, Map<String, Object> arguments, String auditActor) {
        ToolCallGate.Decision decision = surfaceGate.check(userId, TOOL_REGISTER_VOC);
        if (decision.allowed()) {
            return null;
        }
        if (auditLog != null) {
            String workflowId = Strings.blankToNull(stringArg(arguments, ARG_WORKFLOW_ID));
            auditLog.recordAs(auditActor, "tool." + TOOL_REGISTER_VOC,
                    workflowId == null ? null : "answer " + workflowId, false, decision.reason(), null);
        }
        return error(decision.message());
    }

    /**
     * 승인창을 여는 첫 호출 — 아무것도 쓰지 않는다.
     *
     * @param auditActor 권유 줄과 Tool Policy 거절 줄의 행위자 — 사람이 부른 것이면 {@code userId}. 등록·거절 줄은 승인창에 답한
     *                   사람이 남긴다
     */
    public JsonNode callTool(String userId, boolean operator, Map<String, Object> arguments, String auditActor) {
        JsonNode refused = refusalByToolPolicy(userId, arguments, auditActor);
        if (refused != null) {
            return refused;
        }
        if (vocs.getIfAvailable() == null || !submitOpenTo(userId)) {
            return error("VOC registration is not available to this person. Nothing was written.");
        }
        String workflowId = Strings.blankToNull(stringArg(arguments, ARG_WORKFLOW_ID));
        if (workflowId == null) {
            return error("'" + ARG_WORKFLOW_ID + "' is required");
        }
        JsonNode answer = askDataStore.finishedAnswerOf(userId, operator, workflowId);
        if (answer == null) {
            return error("'" + ARG_WORKFLOW_ID + "' is not a finished answer of your own AskData calls. "
                    + "Nothing was written.");
        }
        String draft = Strings.blankToNull(stringArg(arguments, ARG_CONTENT));
        if (draft == null) {
            return error("'" + ARG_CONTENT + "' is required: write the VOC text for the user to review. "
                    + "Nothing was written.");
        }
        boolean korean = languageOf(userId) == UiLanguage.KO;
        ObjectNode data = MAPPER.createObjectNode();
        data.put("vocRequired", true);
        data.put("workflowId", workflowId);
        data.put("summary", summaryOf(workflowId, korean));
        data.put("draft", draft);
        data.put("message", "The user is shown your text to edit and confirm. Nothing is stored until they confirm.");
        audit(auditActor, workflowId, "offered", null);
        return McpToolSupport.toolResult(MAPPER, success(data), false);
    }

    /**
     * 사람이 승인창에서 확인한 답으로 등록한다 — 거절({@link BusinessException})은 쓰기 전에 나므로 같은 물음에 다시 답할 수 있다.
     *
     * @param content 사람이 승인창에서 확인한 글 — 첫 줄이 Issue 제목이 된다. 사유 줄은 없다(알림에도 사유가 실리지 않는다)
     */
    ChatVocDto register(String userId, boolean operator, String workflowId, String content) {
        ChatVocService service = vocs.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "VOC registration is not available here");
        }
        boolean korean = languageOf(userId) == UiLanguage.KO;
        String text = Strings.blankToNull(content);
        if (text == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "the content is empty — write what was wrong, then answer again");
        }
        if (text.length() > McpVocCatalog.CONTENT_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "the content is longer than " + McpVocCatalog.CONTENT_MAX + " characters — shorten it, then answer again");
        }
        JsonNode answer = askDataStore.finishedAnswerOf(userId, operator, workflowId);
        if (answer == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "the answer to report cannot be read any more");
        }
        String sessionId = Strings.blankToNull(answer.path("sessionId").asText(null));
        return service.create(new ChatVocCreateRequest(userId, settingService.universeIdOf(userId), workflowId,
                sessionId, utteranceOf(workflowId, answer, korean),
                text.strip()));
    }

    private String utteranceOf(String workflowId, JsonNode answer, boolean korean) {
        List<String> parts = new ArrayList<>();
        parts.add("[" + (korean ? "질문" : "Question") + "] " + questionOf(workflowId));
        parts.add("[" + (korean ? "답변" : "Answer") + "] " + answer.path("text").asText(""));
        List<String> sqls = new ArrayList<>();
        for (JsonNode item : answer.path("sqls")) {
            if (item.hasNonNull("sql")) {
                sqls.add(item.get("sql").asText());
            }
        }
        if (!sqls.isEmpty()) {
            parts.add("[SQL Query]\n" + String.join("\n\n", sqls));
        }
        return String.join("\n\n", parts);
    }

    // 승인창은 client 가 일반 글로 그리고 줄바꿈도 버린다 — 답의 마크다운(표·굵게)은 기호째 한 덩어리로 보인다. 그래서 무엇에 대한
    // VOC 인지 알 만큼 질문 한 줄만 싣는다. 질문·답·SQL 은 등록할 때 서버가 붙인다.
    private String summaryOf(String workflowId, boolean korean) {
        String question = questionOf(workflowId).replaceAll("\\s+", " ").strip();
        return question.isEmpty() ? "" : (korean ? "질문: " : "Question: ") + capped(question);
    }

    private String questionOf(String workflowId) {
        String question = traceReader.workflowText(workflowId, WorkflowService.INPUT_QUESTION_FIELD);
        return question == null ? "" : question;
    }

    private static String capped(String text) {
        return text.length() <= SUMMARY_CHARS ? text : text.substring(0, SUMMARY_CHARS) + "…";
    }

    private UiLanguage languageOf(String userId) {
        return CardWords.spoken().orElseGet(() -> personUiLanguage == null ? UiLanguage.EN
                : personUiLanguage.of(userId));
    }

    private static String success(JsonNode data) {
        ObjectNode raw = MAPPER.createObjectNode().put("success", true);
        raw.set("data", data);
        try {
            return MAPPER.writeValueAsString(raw);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode error(String text) {
        return McpToolSupport.toolResult(MAPPER, text, true);
    }
}
