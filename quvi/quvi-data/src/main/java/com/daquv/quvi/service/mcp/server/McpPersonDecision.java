package com.daquv.quvi.service.mcp.server;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.agent.tool.EditUniversesHandler;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.issue.IssueCardPressRequest;
import com.daquv.quvi.dto.issue.IssueCloseRequest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueLinkRequest;
import com.daquv.quvi.dto.issue.IssueUpdateRequest;
import com.daquv.quvi.dto.sl.DeclinePullRequestRequest;
import com.daquv.quvi.dto.sl.DiscardChangesRequest;
import com.daquv.quvi.dto.sl.OpenPullRequestRequest;
import com.daquv.quvi.dto.sl.PartialMergeRequest;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.SlReviewRequest;
import com.daquv.quvi.dto.sl.UpdateBranchRequest;
import com.daquv.quvi.dto.suggestion.SuggestionApplyRequest;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.PersonUiLanguage;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.sql.write.WriteTrail;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * MCP 운영자 표면에서 사람이 정하는 것 — 콘솔이 카드로 묻는 자리를 Multi Round-Trip Requests(MCP 2026-07-28)의
 * {@code input_required} 로 묻는다. 도구가 카드를 세우는 결과를 내면 그 카드를 elicitation 하나로 바꿔 돌려주고, client 가 사람의 답과
 * {@code requestState} 를 실어 같은 호출을 다시 보내면 카드의 [적용]과 같은 길로 그 사람으로 실행한다. 연결을 열어 두지 않으므로
 * 스트림을 막는 프록시 뒤에서도, 인스턴스가 여럿이어도 돈다.
 *
 * <p>계약: {@code requestState} 는 client 를 지나므로 공격자가 고칠 수 있는 입력이다 — 서명하고, 누구에게·어느 도구의 어느 인자에
 * 낸 것인지와 만료를 담아 다른 사람·다른 호출·지난 것을 거절한다. 받아들인 답 하나로 소진되어 같은 state 를 되풀이해 보내도
 * 한 번만 실행한다 — 그 기록은 DB 에 있어 인스턴스가 여럿이어도 한 번이다. 사람의 답은 elicitation 을 사람에게 보인 client 가 전한 것이다.
 * 부르는 쪽은 두 호출 모두 Guardrail 을 지나 도구가 받은 인자를 넘긴다 — 날것을 넘기면 Mask 된 물음을 가려지지 않은 값으로 쓴다.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpPersonDecision {

    static final String RESULT_TYPE = "input_required";
    static final String INPUT_KEY = "decision";
    static final String CHOICE = "choice";
    static final String TEXT = "text";
    static final String PICK = "pick_";
    static final String DETAIL = "detail";
    static final long TTL_MS = 30 * 60_000L;
    // 판정 입력은 행마다 붙는다 — 20행이 다 길면 client 가 물음을 그리지 못한다.
    private static final int INPUT_CHARS = 600;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    // [적용]이 돌려주는 IssueDto 등은 LocalDate·LocalDateTime 을 싣는다 — DEFAULT 는 java.time 을 쓰지 못해 던진다.
    private static final ObjectMapper DATED = JsonMappers.DATE_AS_STRING;
    private static final String STATE_PREFIX = "qd1.";
    private static final Set<ToolName> SUGGEST_TOOLS = Set.of(ToolName.SUGGEST_ADD_EVAL_CASE,
            ToolName.SUGGEST_EDIT_EVAL_CASE, ToolName.SUGGEST_DELETE_EVAL_CASE);

    enum Kind {
        CONFIRM, SUGGESTION, SUGGESTION_CONFIRM, PULL_REQUEST, BRANCH, ISSUE_CREATE, ISSUE_EDIT, WRITE, SECRET, VOC,
        /** 읽기 전용이 아닌 문장을 Data Endpoint 로 둘지 — 승인은 저장만 하고 아무것도 돌리지 않는다. */
        WRITE_ENDPOINT_CREATE,
        /** 화면 도구의 쓰기 — 화면의 클릭은 확인이 아니라, 그 도구가 쓰기 전에 사람에게 묻는다. */
        SCREEN_WRITE,
        /** 큐에 남기지 않은 Eval Case 제안 — 받아들이면 콘솔 카드의 [Apply] 처럼 대화의 Branch 에 쓴다. */
        EVAL_CASE
    }

    static final String APPROVE = "approve";
    static final String DECLINE = "decline";

    /**
     * 사람이 읽는 물음의 글을 그 사람의 화면 언어로 고른다 — 한 문구의 두 언어판을 부르는 자리에 나란히 둔다. 제품 어휘는 번역하지
     * 않으므로 두 판 모두 같은 철자다. agent 가 읽는 도구 결과의 글은 여기 오지 않는다(영어 전용).
     */
    record Words(UiLanguage language) {

        String of(String ko, String en) {
            return language == UiLanguage.KO ? ko : en;
        }
    }

    /** 사람에게 물을 것 — 보일 글, 고를 것, 적을 칸, 답을 받은 뒤 실행할 재료. */
    record Ask(Kind kind, McpCard card, List<String> choices, String textTitle, String textDefault,
               ObjectNode carry) {

        // input_required 에는 content 가 없다 — pin 이 main 으로 옮겨졌다는 알림은 물음에 실어야 사람과 agent 가 읽는다.
        // 서명한 state 에 들어가야 답 없이 다시 물을 때도 남는다.
        Ask withNotice(String notice) {
            if (notice != null) {
                card.say(McpGonePin.said(notice).in(card.language()));
                carry.put("notice", notice);
            }
            return this;
        }

        String message() {
            return card.message();
        }
    }

    /**
     * 데이터 표면에서 승인한 쓰기를 그 표면의 길로 돈다 — 그 표면의 Tool Policy 가 다시 잰다. 돌기 전에 거절하면
     * {@link BusinessException}(4xx)을 던져 {@code requestState} 를 남기고, 돈 결과는 {@code CallToolResult} 로 돌려준다.
     */
    @FunctionalInterface
    public interface DataSurfaceWrite {
        JsonNode run(Map<String, Object> arguments);
    }

    /** Version 에 쓰는 결정이 쓸 Branch — {@link #get} 을 부를 때 잡는다(main pin 이면 이때 fork). */
    public interface DecisionBranch extends Supplier<Long> {

        /** {@link #get} 이 사라진 pin 을 지금 main 으로 옮겼으면 그 알림 — 옮기지 않았거나 아직 부르지 않았으면 null. */
        default String notice() {
            return null;
        }

        /**
         * 이 연결의 Branch 를 그 Version 으로 옮기고 결과에 실을 문장을 돌려준다. 옮길 수 없으면 {@link BusinessException}(4xx)이고
         * 아무것도 옮기지 않는다. Branch 를 쥔 연결이 없는 길은 옮기지 않는다.
         */
        default String switchTo(long versionId) {
            throw notAppliedHere("switch");
        }
    }

    private static BusinessException notAppliedHere(String act) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "`" + act + "` is not applied on this surface — nothing written");
    }

    private final McpSignedEnvelope envelope;
    private final McpOAuthGrantStore uses;
    private final ConfirmCardApplyService confirmCards;
    private final SuggestionApplyService suggestions;
    private final SlVersionController versions;
    private final IssueController issues;
    private final SettingService settingService;
    private final AuditLogService auditLogService;
    private final AuditTargetNamer targetNamer;
    private final Clock clock;
    // 비밀이 걸린 카드를 링크로 여는 것 — 없으면 그 카드는 사람에게 묻지 못한다고 말한다.
    private McpSecretCard secretCards;
    private McpVocToolService vocs;
    private McpDataEndpointToolService endpointTools;
    private PersonUiLanguage personUiLanguage;
    private McpScreenToolService screenTools;

    @Autowired
    public McpPersonDecision(McpOAuthSigningKey signingKey, McpOAuthGrantStore uses,
                             ConfirmCardApplyService confirmCards, SuggestionApplyService suggestions,
                             SlVersionController versions, IssueController issues, SettingService settingService,
                             AuditLogService auditLogService, AuditTargetNamer targetNamer) {
        this(signingKey, uses, confirmCards, suggestions, versions, issues, settingService, auditLogService,
                targetNamer, Clock.systemUTC());
    }

    McpPersonDecision(McpOAuthSigningKey signingKey, McpOAuthGrantStore uses, ConfirmCardApplyService confirmCards,
                      SuggestionApplyService suggestions, SlVersionController versions, IssueController issues,
                      SettingService settingService, AuditLogService auditLogService, AuditTargetNamer targetNamer,
                      Clock clock) {
        this.envelope = new McpSignedEnvelope(signingKey, "quvi-mcp-request-state-v1", McpSignedEnvelope.FULL_TAG);
        this.uses = uses;
        this.confirmCards = confirmCards;
        this.suggestions = suggestions;
        this.versions = versions;
        this.issues = issues;
        this.settingService = settingService;
        this.auditLogService = auditLogService;
        this.targetNamer = targetNamer;
        this.clock = clock;
    }

    @Autowired
    void setSecretCards(McpSecretCard secretCards) {
        this.secretCards = secretCards;
    }

    // 데이터 표면의 VOC 등록 — 없으면(Spring 밖 조립) 그 물음의 답은 등록하지 못한다고 말한다.
    @Autowired(required = false)
    void setVocs(McpVocToolService vocs) {
        this.vocs = vocs;
    }

    // 데이터 표면의 Data Endpoint — 없으면(Spring 밖 조립) 저장한 쓰기의 답은 쓰지 못한다고 말한다.
    @Autowired(required = false)
    void setEndpointTools(McpDataEndpointToolService endpointTools) {
        this.endpointTools = endpointTools;
    }

    // MCP 서버를 켠 배포에 늘 있다 — 손으로 조립한 test 처럼 없으면 화면 도구의 물음은 생기지 않고, 그 답은 쓰지 못한다고 말한다.
    @Autowired(required = false)
    void setScreenTools(McpScreenToolService screenTools) {
        this.screenTools = screenTools;
    }

    // 없으면(Spring 밖 조립) 물음의 글은 영어다 — 사람의 언어를 읽을 길이 없다.
    @Autowired(required = false)
    void setPersonUiLanguage(PersonUiLanguage personUiLanguage) {
        this.personUiLanguage = personUiLanguage;
    }

    private Words wordsOf(String userId) {
        // 카드를 보는 화면이 제 언어를 밝혔으면 그 언어다 — 계정에 고른 언어와 다를 수 있다.
        return CardWords.spoken().map(Words::new).orElseGet(() -> accountWords(userId));
    }

    private Words accountWords(String userId) {
        return new Words(personUiLanguage == null ? UiLanguage.EN : personUiLanguage.of(userId));
    }

    // ── 첫 호출 ──────────────────────────────────────────────────────────────

    /**
     * 도구의 결과가 사람에게 정해 달라는 것이면 — {@code input_required} 를 쓸 수 있는 요청(2026-07-28 revision)이고 client 가
     * elicitation 을 밝혔으면 그 물음으로, 아니면 아무것도 쓰지 않았다는 말을 붙여 돌려준다. 그 밖의 결과는 그대로다.
     *
     * @param inputRequiredAllowed 이 요청의 revision 이 {@code input_required} 를 아는가
     */
    public JsonNode afterCall(JsonNode request, boolean inputRequiredAllowed, String userId, String tool,
                              Map<String, Object> arguments, Long versionId, JsonNode result) {
        Ask ask = askOf(wordsOf(userId), tool, versionId, arguments, result);
        if (ask == null) {
            return result;
        }
        if (ask.kind() == Kind.SUGGESTION && !suggestions.mayJudge(userId)) {
            return cannotJudge(ask, result);
        }
        if (ask.kind() == Kind.SECRET) {
            return askSecretCard(request, inputRequiredAllowed, ask, userId, tool, arguments, result);
        }
        if (!inputRequiredAllowed || !canElicit(request)) {
            return cannotAsk(ask, result);
        }
        // 답을 기다리는 사이 pin 은 이미 옮겨져 다음 호출 어디에도 알림이 다시 실리지 않는다.
        return inputRequired(ask.withNotice(McpGonePin.noticeOf(result)), newUse(), userId, tool, arguments);
    }

    // 비밀이 걸린 카드는 form 으로 묻지 않는다 — form 의 답은 client 가 나르므로, 그 카드는 사람만 보는 quvi-data 의 페이지로 연다.
    private JsonNode askSecretCard(JsonNode request, boolean inputRequiredAllowed, Ask ask, String userId, String tool,
                                   Map<String, Object> arguments, JsonNode result) {
        if (!inputRequiredAllowed || !canOpenLink(request) || secretCards == null) {
            return cannotOpenLink(ask, result, "it does not declare URL-mode elicitation on a request of the "
                    + "2026-07-28 revision (input_required)");
        }
        String use = newUse();
        String url = secretCards.link(use, userId, rawOf(result).path("data"), clock.millis() + TTL_MS);
        if (url == null) {
            return cannotOpenLink(ask, result, "this card is too large to open as a link");
        }
        ask.carry().put("url", url);
        return inputRequired(ask.withNotice(McpGonePin.noticeOf(result)), use, userId, tool, arguments);
    }

    /** client 가 사람에게 링크를 열어 줄 수 있다고 밝혔는가 — elicitation capability 의 {@code url}. */
    static boolean canOpenLink(JsonNode request) {
        return request.path("params").path("_meta").path(McpServer.META_CLIENT_CAPABILITIES).path("elicitation")
                .has("url");
    }

    static JsonNode cannotOpenLink(Ask ask, JsonNode callToolResult, String why) {
        ObjectNode copy = withoutAgentMessage(ask, callToolResult);
        copy.withArray("content").addObject().put("type", "text").put("text", "Nothing was written. This card takes "
                + "a secret from the person (typed into it, or issued by it and shown to them once), which never "
                + "passes through the client: this server opens it as a page the client shows the person, and " + why
                + ". Tell the user; the person does it on the console conversation screen. Do not say it was done.");
        return copy;
    }

    /** client 가 elicitation 을 받는다고 밝혔는가 — 이 revision 은 요청마다 {@code _meta} 에 싣는다. 빈 객체는 form 이다. */
    public static boolean canElicit(JsonNode request) {
        JsonNode elicitation = request.path("params").path("_meta").path(McpServer.META_CLIENT_CAPABILITIES)
                .path("elicitation");
        return elicitation.isObject() && (elicitation.isEmpty() || elicitation.has("form"));
    }

    /**
     * 도구의 결과가 사람에게 정해 달라는 것이면 그 물음. 아니면 null. 물음의 글은 카드가 보이는 것으로 쓴다 — 결과의
     * {@code message} 는 agent 에게 하는 말이라 사람에게 싣지 않는다.
     */
    static Ask askOf(Words w, String tool, Long versionId, Map<String, Object> arguments, JsonNode callToolResult) {
        JsonNode raw = rawOf(callToolResult);
        if (raw == null || !raw.path("success").asBoolean(false)) {
            return null;
        }
        JsonNode data = raw.path("data");
        if (McpDataEndpointCatalog.mayAskForWrite(tool) && data.path("confirmRequired").asBoolean(false)) {
            String which = data.path(McpDataEndpointService.FIELD_ENDPOINT_WRITE).asText("");
            ObjectNode carry = MAPPER.createObjectNode();
            carry.put("endpointId", data.path(McpDataEndpointCatalog.ARG_ENDPOINT_ID).asText());
            String reason = w.of("사유 (거절할 때)", "Reason (if you decline)");
            if (McpDataEndpointService.WRITE_CREATE.equals(which)) {
                carry.put(McpDataEndpointService.FIELD_PENDING_SINCE,
                        data.path(McpDataEndpointService.FIELD_PENDING_SINCE).asLong());
                return new Ask(Kind.WRITE_ENDPOINT_CREATE, endpointCreateCard(w, data), List.of(APPROVE, DECLINE),
                        reason, null, carry);
            }
        }
        if (ToolName.EXECUTE_SQL.matches(tool) && data.path("confirmRequired").asBoolean(false)
                && data.path("writeBreakdown").isObject()) {
            ObjectNode carry = MAPPER.createObjectNode();
            if (versionId != null) {
                carry.put("versionId", versionId);
            }
            return new Ask(Kind.WRITE, writeCard(w, arguments, data), List.of(APPROVE, DECLINE),
                    w.of("사유 (거절할 때)", "Reason (if you decline)"), null, carry);
        }
        // 물음의 글은 도구가 그 사람의 언어로 썼다 — 무엇을 쓰는지는 도구만 안다.
        if (McpScreenToolCatalog.writes().contains(tool)
                && data.path(McpScreenToolService.FIELD_SCREEN_WRITE).asBoolean(false)) {
            return new Ask(Kind.SCREEN_WRITE, McpCard.read(w.language(), data.path(McpScreenToolService.FIELD_QUESTION)),
                    List.of(APPROVE, DECLINE), w.of("사유 (거절할 때)", "Reason (if you decline)"), null,
                    MAPPER.createObjectNode());
        }
        if (McpVocCatalog.TOOL_REGISTER_VOC.equals(tool) && data.path("vocRequired").asBoolean(false)) {
            return vocAsk(w, data);
        }
        if (McpSecretCard.needsSecretCard(data)) {
            // 링크 주소는 afterCall 이 붙인다 — 다시 물을 때 같은 페이지를 열도록 서명한 state 에 실린다.
            ObjectNode carry = MAPPER.createObjectNode();
            if (data.path("issues").isArray() && !data.path("issues").isEmpty()) {
                carry.put("issues", true);
            }
            return new Ask(Kind.SECRET, confirmCard(w, tool, data).say(w.of("본인만 보는 이 서버의 페이지에서 확인합니다. 비밀 "
                    + "값은 그 페이지에서 입력하거나 보여 주며, 이 앱을 지나지 않습니다.", "You confirm it on a page of this server that "
                    + "only you see: a secret is typed there or shown there, and never passes through this app.")),
                    List.of(), null, null, carry);
        }
        if (data.path("confirmRequired").asBoolean(false)) {
            ObjectNode carry = MAPPER.createObjectNode();
            if (versionId != null) {
                carry.put("versionId", versionId);
            }
            if (data.path("picks").isObject()) {
                carry.set("picks", pickFields(data.path("picks")));
            }
            McpCard card = confirmCard(w, tool, data);
            // 열 하나의 Column Label 카드는 보인 행의 id 를 싣는다 — 처음 호출의 인자에는 없어 승인할 때 붙인다.
            JsonNode shownIds = data.path("card").path("arguments").path("shownIds");
            if (ToolName.EDIT_COLUMN_LABEL.matches(tool) && shownIds.isArray()) {
                carry.set("shownIds", shownIds.deepCopy());
            }
            // 일괄 카드의 ids 는 바뀔 행만이다 — 처음 호출의 ids 로 쓰면 답을 기다리는 사이 상태가 바뀐, 보이지 않은 행까지 바뀐다.
            JsonNode bulkIds = data.path("card").path("arguments").path("ids");
            if (ToolName.EDIT_COLUMN_LABEL.matches(tool) && bulkIds.isArray()) {
                carry.set("ids", bulkIds.deepCopy());
                card.list(w.of("바꾸지 않는 id — 이 작업이 받지 않는 상태이거나 이 Universe 의 Column Label 이 아닙니다",
                        "Ids left alone — not in a state this action takes, or not a Column Label of this Universe"),
                        idsNotIn(arguments, bulkIds));
            }
            // 영역 카드는 plan 이 보인 것(정의 revision 등)을 values._card 에 싣는다 — 처음 호출의 인자에는 없어 승인할 때 붙인다.
            JsonNode shown = data.path("card").path("arguments").path("values").path(SettingEdit.CARD);
            if (shown.isObject()) {
                carry.set(SettingEdit.CARD, shown.deepCopy());
            }
            // 해체는 확인하는 사람이 Universe 이름을 다시 친다 — agent 가 준 이름은 기본값으로도 싣지 않는다
            return new Ask(Kind.CONFIRM, card, List.of("apply", "cancel"), dissolves(tool, arguments)
                    ? w.of("Universe 이름 — 해체하려면 다시 입력하세요", "Universe name — type it again to dissolve")
                    : null, null, carry);
        }
        if (ToolName.of(tool).map(SUGGEST_TOOLS::contains).orElse(false) && data.has("id")) {
            // 이 표면의 Suggest 는 큐에 남긴다 — 그 자리에서 사람이 반영하거나 버리게 묻는다
            ObjectNode carry = MAPPER.createObjectNode().put("suggestionId", data.path("id").asText())
                    .put("queued", true);
            return new Ask(Kind.SUGGESTION, suggestedCard(w, tool, 1, arguments),
                    List.of("apply", "dismiss", "keep in the queue"),
                    w.of("메모 (버리는 이유)", "Note (why it is dismissed)"), null, carry);
        }
        if (ToolName.of(tool).map(SUGGEST_TOOLS::contains).orElse(false) && data.path("ids").isArray()) {
            // 여러 케이스의 지우기는 케이스마다 하나씩 큐에 남는다 — 한 물음으로 모두를 정한다
            ObjectNode carry = MAPPER.createObjectNode().put("queued", true);
            carry.set("suggestionIds", data.path("ids").deepCopy());
            return new Ask(Kind.SUGGESTION, suggestedCard(w, tool, data.path("ids").size(), arguments),
                    List.of("apply", "dismiss", "keep in the queue"),
                    w.of("메모 (버리는 이유)", "Note (why it is dismissed)"), null, carry);
        }
        JsonNode card = data.path("suggestion");
        if (!card.isObject()) {
            return null;
        }
        String kind = card.path("kind").asText("");
        if ("pull-request".equals(kind)) {
            ObjectNode carry = card.deepCopy();
            String act = card.path("act").asText();
            String text = switch (act) {
                case "review" -> card.path("comment").asText(null);
                case "decline" -> card.path("reason").asText(null);
                default -> null;
            };
            return new Ask(Kind.PULL_REQUEST, pullRequestCard(w, card), List.of(act, "cancel"),
                    "review".equals(act) ? w.of("코멘트", "Comment") : "decline".equals(act) ? w.of("사유", "Reason")
                            : null, text, carry);
        }
        if ("branch".equals(kind)) {
            String act = card.path("act").asText();
            // 화면이 고치게 두는 칸 가운데 하나만 묻는다 — 물음에는 글 칸이 하나다.
            String textTitle = switch (act) {
                case "open-pr" -> w.of("제목", "Title");
                case "edit" -> w.of("Branch 이름", "Branch name");
                case "create-version" -> w.of("메시지", "Message");
                default -> null;
            };
            String textDefault = switch (act) {
                case "open-pr" -> card.path("title").asText(null);
                case "edit" -> card.path("newBranchName").asText(null);
                case "create-version" -> card.path("message").asText(null);
                default -> null;
            };
            return new Ask(Kind.BRANCH, branchCard(w, card), List.of(act, "cancel"), textTitle, textDefault,
                    card.deepCopy());
        }
        if ("issue".equals(kind)) {
            McpCard c = McpCard.of(w, w.of("agent 가 쓴 초안으로 Issue 를 만듭니다.",
                            "Creates an Issue from the draft the agent wrote."))
                    .change("title", null, card.path("title").asText())
                    .change("kind", null, CardValue.code("kind", card.path("issueKind").asText(null)));
            for (String field : List.of("assigneeId", "dueDate")) {
                if (card.hasNonNull(field)) {
                    c.change(field, null, card.path(field).asText());
                }
            }
            c.list(w.of("링크", "Links"), linkLines(card.path("links")))
                    .text(w.of("본문", "Body"), card.path("body").asText(null));
            return new Ask(Kind.ISSUE_CREATE, c, List.of("create", "cancel"),
                    w.of("제목", "Title"), card.path("title").asText(null), card.deepCopy());
        }
        if ("issue-edit".equals(kind)) {
            String id = card.path("issueId").asText();
            McpCard c = changes(McpCard.of(w, w.of("Issue #" + id + " 를 아래처럼 바꿉니다.",
                    "Changes Issue #" + id + " as below.")), w, card.path("changes"));
            if (card.hasNonNull("closeReason")) {
                c.change("closeReason", null, CardValue.code("closeReason", card.path("closeReason").asText()));
            }
            c.list(w.of("추가할 링크", "Links added"), linkLines(card.path("links")))
                    .list(w.of("뺄 링크", "Links removed"), linkLines(card.path("unlinks")));
            return new Ask(Kind.ISSUE_EDIT, c, List.of("apply", "cancel"), null, null, card.deepCopy());
        }
        if (card.has("suggestionId")) {
            McpCard c = McpCard.of(w, w.of("큐에 남은 Suggestion 을 지금 반영하거나 버리거나, 큐에 계속 남깁니다.",
                            "Applies or dismisses a queued Suggestion now, or keeps it in the queue."))
                    .say(w.of("반영하면 Branch 에 쓰입니다. 모두의 답은 그 Branch 가 main 에 합쳐진 뒤에 바뀝니다.",
                            "Applying writes to a Branch. Everyone's answers change once that Branch is merged into main."))
                    .line(w.of("이유", "Why"), card.path("reason").asText(null))
                    .line("Eval Case", card.path("question").asText(null))
                    .line(w.of("메모", "Note"), card.path("note").asText(null));
            return new Ask(Kind.SUGGESTION, changes(c, w, card.path("changes")),
                    List.of("apply", "dismiss", "keep in the queue"),
                    w.of("메모 (버리는 이유)", "Note (why it is dismissed)"), card.path("dismissReason").asText(null),
                    card.deepCopy());
        }
        // 큐에 남기지 않은 Eval Case 카드 — 배포가 켰고 물을 수 있고 반영할 수 있는 사람의 호출에만 도구가 세운다
        if (ToolName.of(tool).map(SUGGEST_TOOLS::contains).orElse(false)) {
            return new Ask(Kind.EVAL_CASE, evalCaseCard(w, card), List.of("apply", "cancel"), null, null,
                    card.deepCopy());
        }
        return null;
    }

    private static McpCard suggestedCard(Words w, String tool, int count, Map<String, Object> arguments) {
        String many = count > 1 ? w.of(count + "개", count + " Suggestions") : null;
        boolean add = ToolName.SUGGEST_ADD_EVAL_CASE.matches(tool);
        McpCard card = McpCard.of(w, add ? w.of("agent 가 제안한 새 Eval Case 를 지금 반영하거나 버리거나, Suggestion 큐에 남깁니다.",
                "Applies or dismisses the new Eval Case the agent suggests, or keeps it in the Suggestion queue.")
                : ToolName.SUGGEST_DELETE_EVAL_CASE.matches(tool)
                ? w.of("agent 가 제안한 Eval Case 삭제" + (many == null ? "를" : " " + many + "를") + " 지금 반영하거나 버리거나, "
                        + "Suggestion 큐에 남깁니다.", "Applies or dismisses the Eval Case deletion the agent suggests"
                        + (many == null ? "" : " (" + many + ")") + ", or keeps it in the Suggestion queue.")
                : w.of("agent 가 제안한 Eval Case 변경을 지금 반영하거나 버리거나, Suggestion 큐에 남깁니다.",
                        "Applies or dismisses the Eval Case change the agent suggests, or keeps it in the Suggestion "
                                + "queue."));
        if (arguments == null) {
            return card;
        }
        arguments.forEach((name, v) -> {
            if (v == null) {
                return;
            }
            Object value = v instanceof String || v instanceof Boolean || v instanceof Number ? v
                    : MAPPER.valueToTree(v);
            Object shown = value instanceof JsonNode node ? String.join(", ", texts(node)) : value;
            if (add) {
                card.change(nameOf(name), null, CardValue.code(name, shown));
            } else {
                card.line(nameOf(name).in(w.language()), shown instanceof Boolean on
                        ? Said.of(on ? "value.on" : "value.off").in(w.language()) : String.valueOf(shown));
            }
        });
        return card;
    }

    // 문구가 없는 칸은 저장된 이름 그대로 선다 — 모르는 칸을 숨기지 않는다.
    private static Said nameOf(String field) {
        String key = "item." + field;
        return CardWords.has(key) ? Said.of(key) : Said.data(field);
    }

    private static McpCard evalCaseCard(Words w, JsonNode card) {
        String kind = card.path("kind").asText();
        List<String> numbers = new ArrayList<>();
        card.path("evalCaseIds").forEach(n -> numbers.add("#" + n.asText()));
        if (numbers.isEmpty() && card.hasNonNull("evalCaseId")) {
            numbers.add("#" + card.path("evalCaseId").asText());
        }
        String no = String.join(", ", numbers);
        McpCard out = McpCard.of(w, switch (kind) {
            case "add" -> w.of("agent 가 제안한 새 Eval Case 를 이 대화의 Branch 에 등록합니다.",
                    "Adds the new Eval Case the agent suggests to this conversation's Branch.");
            case "delete" -> w.of("Eval Case " + no + " 를 이 대화의 Branch 에서 지웁니다.",
                    "Deletes Eval Case " + no + " from this conversation's Branch.");
            default -> w.of("Eval Case " + no + " 를 이 대화의 Branch 에서 아래처럼 바꿉니다.",
                    "Changes Eval Case " + no + " on this conversation's Branch as below.");
        });
        if ("delete".equals(kind)) {
            numbers.forEach(n -> out.change(Said.data("Eval Case " + n), CardValue.word("value.exists"),
                    CardValue.word("value.deleted")));
        }
        if (!"add".equals(kind)) {
            out.line("Eval Case", card.path("question").asText(null));
        }
        return changes(out, w, card.path("changes")).line(w.of("이유", "Why"), card.path("reason").asText(null))
                .line(w.of("사용자의 말", "The user's words"), card.path("said").asText(null));
    }

    // 고를 것은 없다 — agent 가 쓴 글을 사람이 고쳐 확인한다. 거절은 승인창 자체의 decline·cancel 이 한다.
    // 승인창의 글 칸은 한 줄로 그려지고 규격에 여러 줄 칸이 없다 — 초안을 한 칸에 두면 첫 줄만 보인다. 그래서 첫 줄(Issue 제목)과
    // 나머지(상세, 줄을 이어 한 줄로)를 두 칸에 나눠 둘 다 끝까지 읽고 고치게 한다.
    private static Ask vocAsk(Words w, JsonNode data) {
        McpCard card = McpCard.of(w, w.of("이 답변에 대한 VOC 를 운영자에게 남깁니다.",
                        "Leaves a VOC for the operators about this answer."))
                .say(w.of("아래 제목과 상세가 맞지 않으면 고쳐 주세요. 운영자가 읽고 웹 화면에서 답합니다. 확인하기 전에는 아무것도 저장하지 "
                        + "않습니다.", "Edit the title and details below if they are not right; operators read it and answer "
                        + "you on the web screen. Nothing is stored unless you confirm."))
                .say(data.path("summary").asText(""));
        List<String> lines = (data.path("draft").asText("")).lines().map(String::strip)
                .filter(l -> !l.isEmpty()).toList();
        String title = lines.isEmpty() ? null : lines.get(0);
        String detail = lines.size() < 2 ? null : String.join(" ", lines.subList(1, lines.size()));
        ObjectNode carry = MAPPER.createObjectNode().put("workflowId", data.path("workflowId").asText())
                .put("detailTitle", w.of("상세", "Details"));
        if (detail != null) {
            carry.put("detailDefault", detail);
        }
        return new Ask(Kind.VOC, card, List.of(), w.of("제목", "Title"), title, carry);
    }

    // 답 고르기 카드의 행마다 고르는 칸 — 콘솔 카드의 select 와 같은 선택지다(답을 지우는 것은 지금 답이 있을 때만).
    private static ArrayNode pickFields(JsonNode picks) {
        ArrayNode fields = MAPPER.createArrayNode();
        // 한 turn 의 카드는 후보 모두에 답한다 — 지울 수 없고, 고르지 않은 후보는 둘째 선택지로 연다
        boolean turn = !picks.path("turn").asText("").isBlank();
        JsonNode meanings = picks.path("choices");
        for (JsonNode row : picks.path("rows")) {
            ObjectNode field = fields.addObject().put("id", row.path("id").asText());
            String name = row.path("itemName").asText("");
            field.put("title", "#" + row.path("id").asText() + (name.isBlank() ? "" : " " + name));
            ArrayNode choices = field.putArray("choices");
            meanings.forEach(choices::add);
            if (!turn && !row.path("current").asText("").isBlank()) {
                choices.add("none");
            }
            String preset = !row.path("proposed").asText("").isBlank() ? row.path("proposed").asText()
                    : turn && !row.path("current").asText("").isBlank() ? row.path("current").asText()
                    : turn ? meanings.path(1).asText() : null;
            if (preset != null) {
                field.put("default", preset);
            }
        }
        return fields;
    }

    /** 물음을 {@code input_required} 결과로 — 서명한 {@code requestState} 가 무엇에 낸 물음인지 들고 간다. */
    ObjectNode inputRequired(Ask ask, String use, String userId, String tool, Map<String, Object> arguments) {
        return inputRequired(ask, use, wordsOf(userId), userId, tool, arguments);
    }

    // 글은 처음 물은 언어로 고정된다 — 다시 묻는 길은 서명한 state 에 실린 언어를 넘긴다.
    private ObjectNode inputRequired(Ask ask, String use, Words w, String userId, String tool,
                                     Map<String, Object> arguments) {
        if (ask.kind() == Kind.SECRET) {
            ObjectNode result = MAPPER.createObjectNode();
            result.put("resultType", RESULT_TYPE);
            ObjectNode request = result.putObject("inputRequests").putObject(INPUT_KEY);
            request.put("method", "elicitation/create");
            ObjectNode params = request.putObject("params");
            params.put("mode", "url");
            params.put("message", ask.message());
            params.putObject("_meta").set(McpCard.META, ask.card().json());
            params.put("url", ask.carry().path("url").asText());
            params.put("elicitationId", use);
            result.put("requestState", seal(ask, w, use, userId, tool, arguments));
            return result;
        }
        ObjectNode schema = MAPPER.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        // 고를 것이 없는 물음(글만 확인하는 VOC)은 선택 칸이 없다 — 수락이 곧 결정이다.
        if (!ask.choices().isEmpty()) {
            ObjectNode choice = properties.putObject(CHOICE).put("type", "string")
                    .put("title", w.of("결정", "Decision"));
            ArrayNode values = choice.putArray("enum");
            ask.choices().forEach(values::add);
            choice.set("enumNames", choiceNames(w, ask.choices()));
            choice.put("default", ask.choices().get(ask.choices().size() - 1));
        }
        if (ask.textTitle() != null) {
            ObjectNode text = properties.putObject(TEXT).put("type", "string").put("title", ask.textTitle());
            if (ask.textDefault() != null) {
                text.put("default", ask.textDefault());
            }
        }
        if (ask.carry().hasNonNull("detailTitle")) {
            ObjectNode detail = properties.putObject(DETAIL).put("type", "string")
                    .put("title", ask.carry().path("detailTitle").asText());
            if (ask.carry().hasNonNull("detailDefault")) {
                detail.put("default", ask.carry().path("detailDefault").asText());
            }
        }
        // 고르지 않은 행은 바꾸지 않으므로 행의 칸은 required 가 아니다
        for (JsonNode pick : ask.carry().path("picks")) {
            ObjectNode field = properties.putObject(PICK + pick.path("id").asText()).put("type", "string")
                    .put("title", pick.path("title").asText());
            field.set("enum", pick.path("choices").deepCopy());
            field.set("enumNames", choiceNames(w, readChoices(pick.path("choices"))));
            if (pick.has("default")) {
                field.put("default", pick.path("default").asText());
            }
        }
        if (!ask.choices().isEmpty()) {
            schema.putArray("required").add(CHOICE);
        }

        ObjectNode result = MAPPER.createObjectNode();
        result.put("resultType", RESULT_TYPE);
        ObjectNode request = result.putObject("inputRequests").putObject(INPUT_KEY);
        request.put("method", "elicitation/create");
        ObjectNode params = request.putObject("params");
        params.put("mode", "form");
        params.put("message", ask.message());
        params.putObject("_meta").set(McpCard.META, ask.card().json());
        params.set("requestedSchema", schema);
        result.put("requestState", seal(ask, w, use, userId, tool, arguments));
        return result;
    }

    // 돌아오는 답은 고른 값 그대로고, 사람은 그 뜻을 읽는다. 답 고르기의 선택지는 판정의 코드라 문구가 없으면 그대로다.
    private static ArrayNode choiceNames(Words w, List<String> choices) {
        ArrayNode names = MAPPER.createArrayNode();
        choices.forEach(c -> {
            String key = "choice." + c.replace(' ', '-');
            names.add(CardWords.has(key) ? Said.of(key).in(w.language()) : c);
        });
        return names;
    }

    /**
     * 사람에게 물을 길이 없는 client — 아무것도 쓰지 않았다고 결과 끝에 붙인다. 큐에 남긴 Suggestion 은 남았다고 말한다.
     * 카드를 두고 쓴 도구의 {@code message}("the operator presses the card …")는 이 client 에서는 거짓이라 뺀다.
     */
    static JsonNode cannotAsk(Ask ask, JsonNode callToolResult) {
        boolean queued = ask.carry().path("queued").asBoolean(false);
        ObjectNode copy = withoutAgentMessage(ask, callToolResult);
        String why = "this MCP client cannot ask one: it does not declare elicitation on a request of the 2026-07-28 "
                + "revision (input_required).";
        copy.withArray("content").addObject().put("type", "text").put("text", queued
                ? "Not applied here. Deciding the Suggestion needs a person, and " + why + " It stays in the "
                        + "Suggestion queue for a person to apply or dismiss. Tell the user; do not say it was applied."
                : "Nothing was written. This needs a person's decision, and " + why
                        + " Tell the user; do not say it was done.");
        return copy;
    }

    /**
     * 판정하지 못하는 사람(Auditor)에게는 고를 수 없는 [반영]·[버림]을 묻지 않는다. Suggest 도구는 큐에 남기는 일을 했으니 성공이고,
     * 판정만 청한 호출은 한 일이 없으니 실패다 — 성공으로 돌려주면 그 사람에게 결정을 물은 client 가 결정된 줄 안다.
     */
    static JsonNode cannotJudge(Ask ask, JsonNode callToolResult) {
        String refused = "Nothing was written. Applying or dismissing a Suggestion is for a System Admin, Universe Admin "
                + "or Semantic Layer Editor, and this person is none of them. It stays in the Suggestion queue for one of "
                + "them to decide.";
        if (!ask.carry().path("queued").asBoolean(false)) {
            String notice = McpGonePin.noticeOf(callToolResult);
            return McpToolSupport.toolResult(MAPPER, notice == null ? refused : notice + "\n\n" + refused, true);
        }
        ObjectNode copy = withoutAgentMessage(ask, callToolResult);
        copy.withArray("content").addObject().put("type", "text").put("text", refused
                + " Tell the user; do not say it was applied or dismissed.");
        return copy;
    }

    private static ObjectNode withoutAgentMessage(Ask ask, JsonNode callToolResult) {
        ObjectNode copy = callToolResult.deepCopy();
        ArrayNode content = copy.withArray("content");
        if (!ask.carry().path("queued").asBoolean(false)) {
            for (JsonNode item : content) {
                JsonNode raw = parsedRaw(item);
                if (raw != null && raw.path("data") instanceof ObjectNode data && data.has("message")) {
                    data.remove("message");
                    // 답 고르기 카드의 판정 입력은 사람에게 묻는 글에만 싣는다 — agent 는 청할 때만 읽는다
                    for (JsonNode row : data.path("picks").path("rows")) {
                        if (row instanceof ObjectNode r) {
                            r.remove("input");
                        }
                    }
                    ((ObjectNode) item).put("text",
                            McpToolSupport.withEnvelope(MAPPER, item.path("text").asText(), raw));
                }
            }
        }
        return copy;
    }

    // ── 다시 보낸 호출 ────────────────────────────────────────────────────────

    /** 이 호출이 앞서 낸 물음의 답을 실었는가. */
    public static boolean isRetry(JsonNode params) {
        // 값을 보지 않는다 — 고쳐져 prefix 를 잃은 값도 재시도로 받아 open 에서 실패시킨다. 첫 호출로 치면 도구를 다시 돌려 또 묻는다.
        return params.hasNonNull("requestState");
    }

    /**
     * 사람의 답으로 카드의 [적용]을 실행한 결과({@code CallToolResult}). 답이 빠졌으면 다시 묻는다.
     *
     * @return {@code input_required} 또는 {@code CallToolResult}
     */
    public JsonNode resume(JsonNode params, String userId, String tool, Map<String, Object> arguments,
                           DecisionBranch branch) {
        return resume(params, userId, tool, arguments, branch, null);
    }

    /**
     * @param dataWrite 데이터 표면의 재시도면 그 표면이 승인한 쓰기를 도는 길 — 운영자 표면이면 null 이고 카드의 [적용]이 돈다
     */
    public JsonNode resume(JsonNode params, String userId, String tool, Map<String, Object> arguments,
                           DecisionBranch branch, DataSurfaceWrite dataWrite) {
        ObjectNode state;
        try {
            state = open(params.path("requestState").asText(), userId, tool, arguments);
        } catch (InvalidState e) {
            return McpToolSupport.toolResult(MAPPER, e.getMessage(), true);
        }
        Ask ask = new Ask(Kind.valueOf(state.path("k").asText()),
                McpCard.read(askedIn(state, userId).language(), state.path("m")),
                readChoices(state.path("o")), state.path("tt").asText(null), state.path("td").asText(null),
                (ObjectNode) state.path("c"));
        String use = state.path("j").asText();
        JsonNode answer = params.path("inputResponses").path(INPUT_KEY);
        if (answer.isMissingNode()) {
            // 같은 물음을 다시 묻는 것이라 표식을 잇는다 — 새 표식을 주면 옛 state 와 새 state 가 한 번씩, 두 번 실행된다
            return inputRequired(ask, use, askedIn(state, userId), userId, tool, arguments);
        }
        if (ask.kind() == Kind.SECRET) {
            return resumeSecretCard(ask, use, state.path("x").asLong(), answer, userId, tool, arguments);
        }
        String action = answer.path("action").asText("");
        JsonNode content = answer.path("content");
        String picked = content.path(CHOICE).asText("");
        if (!"accept".equals(action) || (!ask.choices().isEmpty() && !ask.choices().contains(picked))) {
            if (ask.kind() == Kind.VOC && vocs != null) {
                vocs.audit(userId, ask.carry().path("workflowId").asText(), "declined",
                        action.isEmpty() ? "no answer" : action);
            }
            if (ask.kind() == Kind.SCREEN_WRITE && screenTools != null) {
                screenTools.declined(userId, tool, arguments, action.isEmpty() ? "no answer" : action);
            }
            return McpToolSupport.toolResult(MAPPER, "The person did not decide (" + (action.isEmpty() ? "no answer"
                    : action) + "). Nothing was written.", false);
        }
        // 모든 검사를 지난 뒤, 실행 직전에 소진한다 — 같은 state 가 함께 와도 DB 의 기본키 하나가 이긴 쪽 하나를 가른다
        if (!uses.claimRequestState(use, state.path("x").asLong() / 1000, clock.millis() / 1000)) {
            log.info("MCP 사람 결정 거절 — 이미 답한 requestState (tool={}, userId={})", tool, userId);
            return McpToolSupport.toolResult(MAPPER, "This requestState was already answered — call the tool again "
                    + "to ask the person again.", true);
        }
        try {
            if (ask.kind() == Kind.WRITE) {
                return write(picked, content, userId, tool, arguments, ask.carry(), branch, dataWrite);
            }
            if (ask.kind() == Kind.WRITE_ENDPOINT_CREATE) {
                return endpointWrite(picked, content, userId, tool, ask.carry());
            }
            if (ask.kind() == Kind.SCREEN_WRITE) {
                return screenWrite(picked, content, userId, tool, arguments);
            }
            Object done = apply(ask, picked, content, userId, tool, arguments, branch);
            if (done instanceof Ask again) {
                // 다시 묻기 전에 Branch 를 잡았다 — 그때 pin 이 main 으로 옮겨졌으면 다음 호출은 새 Branch 에 서서 알릴 길이 없다
                return inputRequired(again.withNotice(branch.notice()), newUse(), userId, tool, arguments);
            }
            return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(done), false);
        } catch (BusinessException e) {
            // 거절(4xx)은 사람이 고칠 문장이라 그대로 낸다. 서버 실패(5xx)의 message 에는 원문이 이어 붙어 있어 일반 문장과
            // 오류 ID 만 내고, 원문은 그 ID 를 단 ERROR 줄에만 남긴다.
            if (McpToolSupport.isRefusal(e)) {
                // 거절은 쓰기 전에 난다 — 사람이 답을 고쳐 같은 state 로 다시 보낼 수 있게 소진을 거둔다.
                // 서버 실패는 어디까지 썼는지 모르므로 소진된 채 둔다(다시 하려면 도구를 다시 부른다).
                uses.releaseRequestState(use, e);
                log.info("MCP 사람 결정 거절 (tool={}, userId={}, decision={}): {}", tool, userId, picked, e.getMessage());
            } else {
                log.error("MCP 사람 결정 실패 [오류 ID: {}] (tool={}, userId={}, decision={})",
                        AgentExceptions.currentReferenceId(), tool, userId, picked, e);
            }
            return McpToolSupport.toolResult(MAPPER, "Not applied: " + McpToolSupport.errorText(e), true);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // 비밀 카드의 쓰기는 페이지가 그 요청 안에서 했다 — 재시도는 그 결과만 읽는다. 링크를 열지 않겠다는 답은 페이지를 닫아, 나중에
    // 페이지에서 눌러도 쓰이지 않는다.
    private JsonNode resumeSecretCard(Ask ask, String use, long exp, JsonNode answer, String userId, String tool,
                                      Map<String, Object> arguments) {
        if (secretCards == null) {
            return McpToolSupport.toolResult(MAPPER, "This card cannot be opened in this deployment. Nothing was "
                    + "written.", true);
        }
        String action = answer.path("action").asText("");
        McpSecretCard.Outcome outcome = secretCards.outcome(use);
        if (outcome == McpSecretCard.Outcome.OPEN && !"accept".equals(action)) {
            if (secretCards.close(use, exp)) {
                return McpToolSupport.toolResult(MAPPER, "The person did not open the card page (" + (action.isEmpty()
                        ? "no answer" : action) + "). Nothing was written.", false);
            }
            outcome = secretCards.outcome(use);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decidedBy", userId);
        String said = switch (outcome) {
            case APPLIED -> {
                out.put("decision", "apply");
                yield "Applied by the person on the card page. No secret value is in this result"
                        + (ask.carry().path("issues").asBoolean(false) ? ": what it issued was shown once, to the "
                                + "person there, and cannot be shown again" : "")
                        + ". Read the setting again to see the saved row.";
            }
            case CANCELLED -> {
                out.put("decision", "cancel");
                yield "The person cancelled on the card page. Nothing was written.";
            }
            case RUNNING_OR_FAILED -> "The person pressed Apply on the card page, and it has not finished or it "
                    + "failed on the server. Read the setting again before saying whether it was done.";
            // 아직 페이지에서 정하지 않았다 — 같은 페이지를 다시 연다(같은 표식이라 두 번 쓰이지 않는다).
            case OPEN -> null;
        };
        if (said == null) {
            return inputRequired(ask, use, userId, tool, arguments);
        }
        out.put("result", said);
        try {
            return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(out), false);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // 승인은 보낸 그 문장을 그 사람으로 돈다 — 운영자 표면은 카드의 [적용], 데이터 표면은 그 표면의 길. 거절은 아무것도 돌지 않고
    // 그 까닭과 함께 한 줄이 남는다.
    private JsonNode write(String picked, JsonNode content, String userId, String tool, Map<String, Object> arguments,
                           ObjectNode carry, Supplier<Long> branch, DataSurfaceWrite dataWrite)
            throws JsonProcessingException {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decidedBy", userId);
        out.put("decision", picked);
        if (!APPROVE.equals(picked)) {
            confirmCards.decline(tool, arguments, blankToNull(content.path(TEXT).asText(null)), userId,
                    WriteTrail.VIA_FORM);
            out.put("result", "Nothing was written — the person declined.");
            return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(out), false);
        }
        if (dataWrite != null) {
            return dataWrite.run(arguments);
        }
        Long versionId = carry.path("versionId").isNumber() ? carry.path("versionId").asLong() : branch.get();
        out.put("result", confirmCards.apply(versionId, tool, arguments, userId));
        return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(out), false);
    }

    // 화면 도구의 쓰기 — 승인은 그 도구를 그 사람으로 한 번 돌리고, 거절은 아무것도 쓰지 않고 그 까닭과 함께 한 줄을 남긴다.
    private JsonNode screenWrite(String picked, JsonNode content, String userId, String tool,
                                 Map<String, Object> arguments) throws JsonProcessingException {
        if (screenTools == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "screen tools are not available here — nothing was written");
        }
        if (!APPROVE.equals(picked)) {
            String reason = blankToNull(content.path(TEXT).asText(null));
            screenTools.declined(userId, tool, arguments, reason == null ? DECLINE : DECLINE + ": " + reason);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("decidedBy", userId);
            out.put("decision", picked);
            out.put("result", "Nothing was written — the person declined.");
            return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(out), false);
        }
        return screenTools.runApproved(userId, tool, arguments);
    }

    // 쓰기 저장의 답 — 승인은 저장만 하고 아무것도 돌리지 않는다. 거절은 그 endpoint 를 지운다.
    private JsonNode endpointWrite(String picked, JsonNode content, String userId, String tool, ObjectNode carry)
            throws JsonProcessingException {
        if (endpointTools == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Data Endpoints are not available here — nothing was written");
        }
        String endpointId = carry.path(McpDataEndpointCatalog.ARG_ENDPOINT_ID).asText();
        String reason = blankToNull(content.path(TEXT).asText(null));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decidedBy", userId);
        out.put("decision", picked);
        long since = carry.path(McpDataEndpointService.FIELD_PENDING_SINCE).asLong();
        if (!APPROVE.equals(picked)) {
            endpointTools.declineCreate(userId, tool, endpointId, since, reason);
            out.put("result", "Not saved — the person declined, and the pending endpoint was removed.");
            return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(out), false);
        }
        out.putAll(endpointTools.approveCreate(userId, tool, endpointId, since));
        return McpToolSupport.toolResult(MAPPER, DATED.writeValueAsString(out), false);
    }

    private Object apply(Ask ask, String picked, JsonNode content, String userId, String tool,
                         Map<String, Object> arguments, DecisionBranch branch) {
        ObjectNode c = ask.carry();
        String text = content.path(TEXT).asText(null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decidedBy", userId);
        out.put("decision", picked);
        if (c.hasNonNull("notice")) {
            out.put("notice", c.path("notice").asText());
        }
        switch (ask.kind()) {
            case CONFIRM -> {
                if (!"apply".equals(picked)) {
                    return cancelled(out);
                }
                Map<String, Object> args = c.has("picks") ? withPicks(arguments, c.path("picks"), content) : arguments;
                if (dissolves(tool, args)) {
                    args = withTypedName(args, text);
                }
                if (c.has("shownIds")) {
                    args = new LinkedHashMap<>(args);
                    args.put("shownIds", MAPPER.convertValue(c.path("shownIds"), List.class));
                }
                if (c.has("ids")) {
                    args = new LinkedHashMap<>(args);
                    args.put("ids", MAPPER.convertValue(c.path("ids"), List.class));
                }
                if (c.has(SettingEdit.CARD)) {
                    args = withCard(args, c.path(SettingEdit.CARD));
                }
                Long versionId = ConfirmCardApplyService.writesVersion(tool, args) ? branch.get()
                        : c.path("versionId").isNumber() ? c.path("versionId").asLong() : branch.get();
                out.put("result", confirmCards.apply(versionId, tool, args, userId));
            }
            case SUGGESTION -> {
                Long universeId = settingService.universeIdOf(userId);
                if (c.path("suggestionIds").isArray()) {
                    return decideEach(c, picked, blankToNull(text), universeId, branch, userId, out);
                }
                String id = c.path("suggestionId").asText();
                if ("dismiss".equals(picked)) {
                    String note = blankToNull(text);
                    out.put("result", recorded(userId, "/suggestions/{id}/dismiss", "/suggestions/" + id + "/dismiss",
                            note == null ? null : Map.of("note", note),
                            () -> suggestions.dismiss(universeId, id, note, userId)));
                } else if ("apply".equals(picked)) {
                    // 사람이 고른 것은 이 Suggestion 의 반영이다 — 함께 바뀌는 것은 확인 없이 보내 편집 도구가 재게 한다
                    return applySuggestion(c, universeId, branch.get(), false, userId, out);
                } else {
                    out.put("result", "The Suggestion stays in the queue.");
                }
            }
            case SUGGESTION_CONFIRM -> {
                if (!"apply".equals(picked)) {
                    out.put("result", "Nothing was written. The Suggestion stays in the queue.");
                    return out;
                }
                Long versionId = branch.get();
                // 사람이 본 목록은 그 Branch 에서 잰 것이다 — 그새 다른 Branch 에 서 있으면 확인 없이 다시 재어 묻는다
                boolean sameBranch = c.path("versionId").isNumber() && versionId != null
                        && c.path("versionId").asLong() == versionId;
                return applySuggestion(c, settingService.universeIdOf(userId), versionId, sameBranch, userId, out);
            }
            case EVAL_CASE -> {
                if (!"apply".equals(picked)) {
                    return cancelled(out);
                }
                out.put("result", applyEvalCase(c, settingService.universeIdOf(userId), branch.get(), userId));
            }
            case PULL_REQUEST -> {
                if ("cancel".equals(picked)) {
                    return cancelled(out);
                }
                Long id = c.path("versionId").asLong();
                String version = "/semantic-layer/versions/";
                Object body = switch (picked) {
                    case "review" -> {
                        SlReviewVerdict verdict = SlReviewVerdict.valueOf(c.path("verdict").asText());
                        // 지운 코멘트는 카드의 코멘트로 되돌아가지 않는다 — 화면도 이유 없는 변경 요청은 보내지 않는다.
                        String comment = blankToNull(text != null ? text : c.path("comment").asText(null));
                        if (verdict == SlReviewVerdict.CHANGES_REQUESTED && comment == null) {
                            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                                    "comment is required with CHANGES_REQUESTED — nothing written");
                        }
                        SlReviewRequest review = new SlReviewRequest(verdict, comment);
                        yield recorded(userId, version + "{id}/reviews", version + id + "/reviews", review,
                                () -> dataOf(versions.review(id, review)));
                    }
                    case "decline" -> {
                        DeclinePullRequestRequest decline = new DeclinePullRequestRequest(
                                text != null ? text : c.path("reason").asText(null));
                        yield recorded(userId, version + "{id}/pr/decline", version + id + "/pr/decline", decline,
                                () -> dataOf(versions.declinePullRequest(id, decline)));
                    }
                    default -> {
                        List<String> entries = new ArrayList<>();
                        c.path("entries").forEach(e -> entries.add(e.asText()));
                        if (entries.isEmpty()) {
                            yield recorded(userId, version + "{id}/pr/merge", version + id + "/pr/merge", null,
                                    () -> dataOf(versions.mergePullRequest(id)));
                        }
                        PartialMergeRequest partial = new PartialMergeRequest();
                        partial.setSelectedEntries(entries);
                        yield recorded(userId, version + "{id}/pr/partial-merge", version + id + "/pr/partial-merge",
                                partial, () -> dataOf(versions.partialMergePullRequest(id, partial)));
                    }
                };
                out.put("result", body);
            }
            case BRANCH -> {
                if ("cancel".equals(picked)) {
                    return cancelled(out);
                }
                out.put("result", applyBranch(c, picked, text, userId, branch));
            }
            case ISSUE_CREATE -> {
                if (!"create".equals(picked)) {
                    return cancelled(out);
                }
                List<IssueLinkRequest> links = MAPPER.convertValue(c.path("links"),
                        MAPPER.getTypeFactory().constructCollectionType(List.class, IssueLinkRequest.class));
                String title = blankToNull(text) != null ? text.strip() : c.path("title").asText();
                IssueCreateRequest create = new IssueCreateRequest(title, c.path("body").asText(null),
                        c.path("issueKind").asText(), c.path("assigneeId").asText(null),
                        c.path("dueDate").asText(null), links, true, c.path("draftId").asText());
                out.put("result", recorded(userId, "/issues", "/issues", create,
                        () -> dataOf(issues.create(create))));
            }
            case ISSUE_EDIT -> {
                if (!"apply".equals(picked)) {
                    return cancelled(out);
                }
                out.put("result", editIssue(c, userId));
            }
            case VOC -> {
                if (vocs == null) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "VOC registration is not available here — nothing written");
                }
                String workflowId = c.path("workflowId").asText();
                Map<String, Object> body = Map.of("workflowId", workflowId);
                String title = text == null ? "" : text.strip();
                String detail = content.path(DETAIL).asText("").strip();
                String written = detail.isEmpty() ? title : title.isEmpty() ? detail : title + "\n\n" + detail;
                ChatVocDto voc = recorded(userId, "/chat/voc", "/chat/voc", body, () -> vocs.register(userId,
                        MaskingViewer.currentIsOperator(), workflowId, written));
                out.put("result", "Registered. Operators will read it and answer on the web screen; the user finds it under "
                        + "their own VOCs and can withdraw it until an operator answers.");
                out.put("vocIssueId", voc.issueId());
                vocs.audit(userId, workflowId, "registered", null);
            }
        }
        return out;
    }

    // 버전 화면의 손잡이가 부르는 경로 그대로 — 누가 할 수 있는지와 막는 것은 그 경로가 이 사람으로 다시 잰다.
    private Object applyBranch(ObjectNode c, String act, String text, String userId, DecisionBranch branchOf) {
        long id = c.path("versionId").asLong();
        String version = "/semantic-layer/versions/";
        String at = version + id;
        String branch = c.path("branchName").asText();
        return switch (act) {
            case "open-pr" -> {
                // 지운 제목은 카드의 제목으로 되돌아가지 않는다 — 화면도 제목 없는 Pull Request 는 보내지 않는다.
                String title = blankToNull(text != null ? text : c.path("title").asText(null));
                if (title == null) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "a Pull Request needs a title — nothing written");
                }
                OpenPullRequestRequest open = new OpenPullRequestRequest();
                open.setTitle(title.strip());
                open.setDescription(c.path("description").asText(null));
                open.setSelectedEntries(texts(c.path("entries")));
                yield recorded(userId, version + "{id}/pr", at + "/pr", open,
                        () -> dataOf(versions.openPullRequest(id, open)));
            }
            case "withdraw-pr" -> recorded(userId, version + "{id}/pr/delete", at + "/pr/delete", null,
                    () -> dataOf(versions.cancelPullRequest(id)));
            case "close" -> {
                recorded(userId, version + "{id}/close", at + "/close", null, () -> dataOf(versions.closeBranch(id)));
                yield "Branch " + branch + " is closed.";
            }
            case "reopen" -> recorded(userId, version + "{id}/reopen", at + "/reopen", null,
                    () -> dataOf(versions.reopenBranch(id)));
            case "merge" -> switch (c.path("mode").asText()) {
                case "first-import" -> recorded(userId, version + "{id}/first-import-merge",
                        at + "/first-import-merge", null, () -> dataOf(versions.mergeFirstImport(id)));
                case "partial" -> {
                    PartialMergeRequest partial = new PartialMergeRequest();
                    partial.setSelectedEntries(texts(c.path("entries")));
                    yield recorded(userId, version + "{id}/partial-merge", at + "/partial-merge", partial,
                            () -> dataOf(versions.partialMerge(id, partial)));
                }
                default -> recorded(userId, version + "{id}/merge", at + "/merge", null,
                        () -> dataOf(versions.mergeBranch(id)));
            };
            case "edit" -> {
                String name = blankToNull(text != null ? text : c.path("newBranchName").asText(null));
                if (name == null) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                            "a Branch needs a name — nothing written");
                }
                UpdateBranchRequest update = new UpdateBranchRequest();
                update.setBranchName(name.strip());
                // 저장은 message 도 덮어쓴다 — 빠지면 지금 message 로 채워야 이름만 바꾼 것이 message 를 지우지 않는다.
                update.setMessage(c.has("message") ? c.path("message").asText(null)
                        : c.path("currentMessage").asText(null));
                yield recorded(userId, version + "{id}", at, update, () -> dataOf(versions.updateBranch(id, update)));
            }
            case "discard" -> {
                DiscardChangesRequest discard = new DiscardChangesRequest();
                discard.setEntryKeys(texts(c.path("entries")));
                yield recorded(userId, version + "{id}/discard-changes", at + "/discard-changes", discard,
                        () -> dataOf(versions.discardBranchChanges(id, discard)));
            }
            case "rebase" -> {
                RebaseRequest rebase = new RebaseRequest();
                if (c.path("resolutions").isArray()) {
                    rebase.setResolutions(MAPPER.convertValue(c.path("resolutions"),
                            new TypeReference<List<RebaseRequest.Resolution>>() { }));
                }
                yield recorded(userId, version + "{id}/rebase", at + "/rebase", rebase,
                        () -> dataOf(versions.rebaseBranch(id, rebase)));
            }
            case "revert" -> recorded(userId, version + "{id}/revert", at + "/revert", null,
                    () -> dataOf(versions.revertMain(id)));
            case "delete" -> {
                recorded(userId, version + "{id}/delete", at + "/delete", null,
                        () -> dataOf(versions.deleteVersion(id)));
                yield "Version " + branch + " (versionId " + id + ") is deleted.";
            }
            case "create-version" -> {
                long universeId = c.path("universeId").asLong();
                Map<String, String> body = new LinkedHashMap<>();
                body.put("message", blankToNull(text != null ? text : c.path("message").asText(null)));
                yield recorded(userId, "/semantic-layer/versions", "/semantic-layer/versions?universeId=" + universeId,
                        body, () -> dataOf(versions.createVersion(universeId, body)));
            }
            case "switch" -> branchOf.switchTo(id);
            default -> throw notAppliedHere(act);
        };
    }

    // 콘솔 카드의 [Apply] 가 부르는 길 그대로 — 새 케이스는 큐 없는 카드의 등록, 고치기는 질문으로 다시 찾은 케이스의 부분 변경, 지우기는
    // 모두 아니면 아무것도. 케이스는 질문으로 다시 찾는다: 물은 사이 번호가 당겨졌거나 main 에서 Branch 를 새로 팠어도 같은 케이스다.
    private Object applyEvalCase(ObjectNode card, Long universeId, Long versionId, String userId) {
        if (!suggestions.mayJudge(userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "Eval Case 변경의 반영은 System Admin·Universe "
                    + "Admin·Semantic Layer Editor 가 합니다 — nothing written");
        }
        Map<String, Object> args = card.has("arguments")
                ? MAPPER.convertValue(card.get("arguments"), new TypeReference<Map<String, Object>>() { }) : Map.of();
        String kind = card.path("kind").asText();
        return switch (kind) {
            case "add" -> recorded(userId, "/suggestions/eval-cases", "/suggestions/eval-cases",
                    new SuggestionApplyRequest(versionId, args, false),
                    () -> suggestions.applyNewEvalCase(universeId, versionId, args, userId));
            case "edit" -> {
                String question = card.path("question").asText();
                Integer id = suggestions.evalCaseOn(versionId, question);
                yield recorded(userId, "/sql/eval-cases/{id}/partial", "/sql/eval-cases/" + id + "/partial", args,
                        () -> suggestions.applyEvalCaseEdit(universeId, versionId, id, question, args, userId));
            }
            case "delete" -> {
                List<String> questions = new ArrayList<>();
                card.path("cases").forEach(one -> questions.add(one.path("question").asText()));
                if (questions.isEmpty()) {
                    questions.add(card.path("question").asText());
                }
                List<Integer> ids = questions.stream().map(q -> suggestions.evalCaseOn(versionId, q)).toList();
                yield recorded(userId, "/sql/eval-cases/bulk/delete", "/sql/eval-cases/bulk/delete", Map.of("ids", ids),
                        () -> suggestions.deleteEvalCases(universeId, versionId, ids, userId));
            }
            default -> throw notAppliedHere(kind);
        };
    }

    // 한 물음으로 정한 여러 Suggestion — 하나씩 반영하거나 버린다. 각 Suggestion 은 따로 판정되는 단위라, 하나가 거절되어도 앞서 정한
    // 것을 되돌리지 않고 나머지를 이어 정한 뒤 무엇이 되고 무엇이 안 됐는지를 싣는다.
    private Object decideEach(ObjectNode c, String picked, String note, Long universeId, DecisionBranch branch,
                              String userId, Map<String, Object> out) {
        if (!"apply".equals(picked) && !"dismiss".equals(picked)) {
            out.put("result", "The Suggestions stay in the queue.");
            return out;
        }
        Long versionId = "apply".equals(picked) ? branch.get() : null;
        List<Map<String, Object>> each = new ArrayList<>();
        for (JsonNode node : c.path("suggestionIds")) {
            String id = node.asText();
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("id", id);
            try {
                one.put("result", "dismiss".equals(picked)
                        ? recorded(userId, "/suggestions/{id}/dismiss", "/suggestions/" + id + "/dismiss",
                                note == null ? null : Map.of("note", note),
                                () -> suggestions.dismiss(universeId, id, note, userId))
                        : recorded(userId, "/suggestions/{id}/apply", "/suggestions/" + id + "/apply",
                                new SuggestionApplyRequest(versionId, null, false),
                                () -> suggestions.apply(universeId, id, versionId, null, false, userId)));
            } catch (BusinessException e) {
                if (!McpToolSupport.isRefusal(e)) {
                    log.error("MCP 사람 결정 실패 [오류 ID: {}] (suggestion={}, userId={}, decision={})",
                            AgentExceptions.currentReferenceId(), id, userId, picked, e);
                }
                one.put("notDone", McpToolSupport.errorText(e));
            }
            each.add(one);
        }
        out.put("result", each);
        return out;
    }

    // 화면·콘솔 카드의 [반영]과 같은 두 걸음 — 편집 도구가 함께 바뀌는 것을 보이며 확인을 요구하면 쓰지 않고 그 목록으로 다시 묻는다.
    private Object applySuggestion(ObjectNode c, Long universeId, Long versionId, boolean confirm, String userId,
                                   Map<String, Object> out) {
        String id = c.path("suggestionId").asText();
        Map<String, Object> args = c.has("arguments")
                ? MAPPER.convertValue(c.get("arguments"), new TypeReference<Map<String, Object>>() { }) : null;
        SuggestionApplyService.Applied applied = recorded(userId, "/suggestions/{id}/apply",
                "/suggestions/" + id + "/apply", new SuggestionApplyRequest(versionId, args, confirm),
                () -> suggestions.apply(universeId, id, versionId, args, confirm, userId));
        if (!applied.confirmNeeded()) {
            out.put("result", applied);
            return out;
        }
        ObjectNode carry = MAPPER.createObjectNode().put("suggestionId", id);
        if (c.has("arguments")) {
            carry.set("arguments", c.get("arguments"));
        }
        if (versionId != null) {
            carry.put("versionId", versionId);
        }
        String tool = applied.suggestion().tool();
        Words w = wordsOf(userId);
        McpCard card = confirmCard(w, tool, MAPPER.valueToTree(applied.result())).warn(w.of("이 Suggestion 은 대상 말고도 "
                + "더 바꿉니다. 아직 아무것도 쓰지 않았고, 누르면 아래 함께 바뀌는 것까지 반영합니다.", "This Suggestion changes "
                + "more than its target. Nothing is written yet; applying it also makes the changes listed below."));
        return new Ask(Kind.SUGGESTION_CONFIRM, card, List.of("apply", "cancel"), null, null, carry);
    }

    // 카드의 [Apply] 가 하던 것 — 카드를 세운 뒤 다른 사람이 바꾼 칸이 있으면 아무것도 쓰지 않는다
    private Object editIssue(ObjectNode card, String userId) {
        Long id = card.path("issueId").asLong();
        IssueDto now = dataOf(issues.get(id));
        // dueDate 가 카드처럼 "yyyy-MM-dd" 로 나와야 카드의 current·suggested 와 견줄 수 있다
        JsonNode current = DATED.valueToTree(now);
        List<String> moved = new ArrayList<>();
        String title = null;
        String kind = null;
        String assignee = null;
        boolean clearAssignee = false;
        String due = null;
        boolean clearDue = false;
        String state = null;
        for (JsonNode change : card.path("changes")) {
            String field = change.path("field").asText();
            String was = change.path("current").isNull() ? null : change.path("current").asText(null);
            String to = change.path("suggested").isNull() ? null : change.path("suggested").asText(null);
            String is = current.path(field).isNull() ? null : current.path(field).asText(null);
            if (Objects.equals(is, to)) {
                continue;
            }
            if (!Objects.equals(is, was)) {
                moved.add(field);
                continue;
            }
            switch (field) {
                case "title" -> title = to;
                case "kind" -> kind = to;
                case "assigneeId" -> { if (to == null) clearAssignee = true; else assignee = to; }
                case "dueDate" -> { if (to == null) clearDue = true; else due = to; }
                case "state" -> state = to;
                default -> { }
            }
        }
        if (!moved.isEmpty()) {
            BusinessException refused = new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Issue #" + id + " changed after the proposal (" + String.join(", ", moved) + ") — nothing written");
            record(userId, "/issues/{id}", targetOf("/issues/" + id), null, false, refused.getMessage());
            throw refused;
        }
        // 다시 열고서 고치고, 고친 뒤에 닫는다 — 콘솔 카드와 같은 순서다.
        IssueCardPressRequest pressed = new IssueCardPressRequest(true);
        if ("OPEN".equals(state)) {
            recorded(userId, "/issues/{id}/reopen", "/issues/" + id + "/reopen", pressed,
                    () -> issues.reopen(id, pressed));
        }
        if (title != null || kind != null || assignee != null || clearAssignee || due != null || clearDue) {
            IssueUpdateRequest update = new IssueUpdateRequest(title, kind, assignee, clearAssignee ? true : null, due,
                    clearDue ? true : null, true);
            recorded(userId, "/issues/{id}", "/issues/" + id, update, () -> issues.update(id, update));
        }
        for (JsonNode l : card.path("links")) {
            IssueLinkRequest link = new IssueLinkRequest(l.path("type").asText(), l.path("refId").asText(),
                    l.path("label").asText(null), true);
            recorded(userId, "/issues/{id}/links", "/issues/" + id + "/links", link, () -> issues.link(id, link));
        }
        // 링크를 단 뒤에 다시 읽는다 — 같은 Pull Request 를 반대 쪽(닫기·참조)으로 달면 옛 링크는 그때 이미 빠진다.
        JsonNode afterLinks = card.path("links").isEmpty() ? current : DATED.valueToTree(dataOf(issues.get(id)));
        Set<Long> linked = new HashSet<>();
        for (JsonNode l : afterLinks.path("links")) {
            linked.add(l.path("id").asLong());
        }
        for (JsonNode l : card.path("unlinks")) {
            Long linkId = l.path("id").asLong();
            if (linked.contains(linkId)) {
                recorded(userId, "/issues/{id}/links/{linkId}/delete", "/issues/" + id + "/links/" + linkId + "/delete",
                        pressed, () -> issues.unlink(id, linkId, pressed));
            }
        }
        if ("CLOSED".equals(state)) {
            IssueCloseRequest close = new IssueCloseRequest(card.path("closeReason").asText(null), null, true);
            recorded(userId, "/issues/{id}/close", "/issues/" + id + "/close", close, () -> issues.close(id, close));
        }
        return dataOf(issues.get(id));
    }

    // 공통 입구는 /mcp/ 를 빼고 ToolDispatcher 는 이 호출을 보지 못한다 — 화면이 같은 쓰기를 보냈을 때 입구가 남겼을 줄
    // (method·경로 패턴, 대상, 본문)을 여기서 남긴다. 막힌 것도 같은 줄이 막힌 채로 남는다. 대상은 입구처럼 쓰기 전에 읽는다.
    private <T> T recorded(String userId, String pattern, String path, Object body, Supplier<T> write) {
        String target = targetOf(path);
        T done;
        try {
            done = write.get();
        } catch (RuntimeException e) {
            record(userId, pattern, target, body, false, e.getMessage());
            throw e;
        }
        record(userId, pattern, target, body, true, null);
        return done;
    }

    private void record(String userId, String pattern, String target, Object body, boolean allowed, String reason) {
        auditLogService.recordAs(userId, "POST " + pattern, target, allowed, reason, summaryOf(body));
    }

    // 입구는 이름 없는 대상을 getRequestURI(context-path 포함)로 남긴다 — 같은 꼴이어야 대상으로 거를 때 같이 걸린다.
    private String targetOf(String path) {
        String contextPath = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest().getContextPath() : "";
        return targetNamer.nameOf(path, null).orElseGet(() -> contextPath + path);
    }

    private static String summaryOf(Object body) {
        if (body == null) {
            return null;
        }
        try {
            return DATED.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    // 콘솔 카드처럼 사람이 칸에서 고른 답만 싣는다 — agent 의 제안은 미리 골라 둔 값이었을 뿐이다
    private static Map<String, Object> withPicks(Map<String, Object> arguments, JsonNode picks, JsonNode content) {
        List<Map<String, Object>> items = new ArrayList<>();
        // 한 turn 의 카드는 후보 모두에 답한다 — 기본값을 돌려주지 않는 client 에서도 그 칸에 보인 값이 사람의 답이다
        boolean turn = arguments != null && arguments.get("turn") instanceof String t && !t.isBlank();
        for (JsonNode pick : picks) {
            String answer = content.path(PICK + pick.path("id").asText()).asText("");
            if (answer.isBlank() && turn) {
                answer = pick.path("default").asText("");
            }
            if (!answer.isBlank()) {
                items.add(Map.of("id", pick.path("id").asLong(), "answer", answer));
            }
        }
        if (items.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "no answer was picked for any Training Example — nothing written");
        }
        Map<String, Object> args = new LinkedHashMap<>(arguments == null ? Map.of() : arguments);
        args.put("items", items);
        return args;
    }

    private static boolean dissolves(String tool, Map<String, Object> arguments) {
        return ToolName.EDIT_UNIVERSES.matches(tool) && arguments != null && arguments.get("op") instanceof String op
                && EditUniversesHandler.DISSOLVE.equalsIgnoreCase(op.strip());
    }

    // 콘솔 카드처럼 사람이 다시 친 이름만 싣는다 — agent 가 준 이름으로 돌면 다른 Universe 를 지우는 것을 막는 확인이 사라진다
    private static Map<String, Object> withTypedName(Map<String, Object> arguments, String typed) {
        String name = blankToNull(typed);
        if (name == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "dissolving a Universe needs its name typed by the person who confirms — nothing written");
        }
        Map<String, Object> args = new LinkedHashMap<>(arguments);
        args.put("name", name.strip());
        return args;
    }

    private static List<String> idsNotIn(Map<String, Object> arguments, JsonNode shown) {
        List<String> kept = texts(shown);
        return texts(MAPPER.valueToTree(arguments.get("ids"))).stream().distinct()
                .filter(id -> !kept.contains(id)).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> withCard(Map<String, Object> arguments, JsonNode card) {
        Map<String, Object> args = new LinkedHashMap<>(arguments);
        Map<String, Object> values = args.get("values") instanceof Map<?, ?> given
                ? new LinkedHashMap<>((Map<String, Object>) given) : new LinkedHashMap<>();
        values.put(SettingEdit.CARD, MAPPER.convertValue(card, Map.class));
        args.put("values", values);
        return args;
    }

    private static Map<String, Object> cancelled(Map<String, Object> out) {
        out.put("result", "Nothing was written.");
        return out;
    }

    // ── requestState ─────────────────────────────────────────────────────────

    static final class InvalidState extends Exception {
        InvalidState(String message) {
            super(message);
        }
    }

    // 언어(l)를 싣기 전에 낸 state 는 지금 그 사람의 언어를 쓴다
    private Words askedIn(ObjectNode state, String userId) {
        return UiLanguage.of(state.path("l").asText(null)).map(Words::new).orElseGet(() -> wordsOf(userId));
    }

    // 표식(j)은 물음 하나에 하나다 — 답이 없어 다시 묻는 state 는 앞의 것을 잇고, 실행이 다시 묻는 state 는 새로 받는다
    private static String newUse() {
        return UUID.randomUUID().toString();
    }

    String seal(Ask ask, Words w, String use, String userId, String tool, Map<String, Object> arguments) {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("j", use);
        body.put("u", userId);
        body.put("t", tool);
        body.put("a", digest(arguments));
        body.put("x", clock.millis() + TTL_MS);
        body.put("k", ask.kind().name());
        body.set("m", ask.card().json());
        body.put("l", w.language().name());
        ArrayNode choices = body.putArray("o");
        ask.choices().forEach(choices::add);
        if (ask.textTitle() != null) {
            body.put("tt", ask.textTitle());
        }
        if (ask.textDefault() != null) {
            body.put("td", ask.textDefault());
        }
        body.set("c", ask.carry());
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(
                McpToolSupport.serialize(MAPPER, body).getBytes(StandardCharsets.UTF_8));
        return STATE_PREFIX + envelope.seal(encoded);
    }

    ObjectNode open(String state, String userId, String tool, Map<String, Object> arguments) throws InvalidState {
        if (!state.startsWith(STATE_PREFIX)) {
            throw new InvalidState("This requestState is not one this server returned — send the value from the earlier "
                    + "input_required result as it is.");
        }
        String encoded = envelope.open(state.substring(STATE_PREFIX.length())).orElseThrow(() -> new InvalidState(
                "This requestState is not one this server returned — send the value from the earlier input_required result "
                        + "as it is."));
        ObjectNode body;
        try {
            body = (ObjectNode) MAPPER.readTree(Base64.getUrlDecoder().decode(encoded));
        } catch (Exception e) {
            throw new InvalidState("This requestState is not one this server returned.");
        }
        if (!body.path("u").asText("").equals(userId)) {
            throw new InvalidState("This requestState was issued to someone else.");
        }
        if (!body.path("t").asText("").equalsIgnoreCase(tool) || !body.path("a").asText("").equals(digest(arguments))) {
            throw new InvalidState("This requestState belongs to another call — retry the same tool with the same "
                    + "arguments.");
        }
        // 표식이 없는 것은 한 번만 쓰이게 하기 전에 낸 state 다 — 지금도 받으면 만료까지 되풀이해 실행된다
        if (body.path("x").asLong(0) < clock.millis() || body.path("j").asText("").isEmpty()) {
            throw new InvalidState("This requestState has expired — call the tool again to ask the person again.");
        }
        return body;
    }

    private static String digest(Map<String, Object> arguments) {
        try {
            String canonical = MAPPER.copy().configure(
                    SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                    .writeValueAsString(arguments == null ? Map.of() : arguments);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)), 0, 16);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private static JsonNode rawOf(JsonNode callToolResult) {
        for (JsonNode item : callToolResult.path("content")) {
            JsonNode parsed = parsedRaw(item);
            if (parsed != null) {
                return parsed;
            }
        }
        return null;
    }

    private static JsonNode parsedRaw(JsonNode item) {
        if (!"text".equals(item.path("type").asText())) {
            return null;
        }
        try {
            JsonNode parsed = MAPPER.readTree(item.path("text").asText());
            return parsed.isObject() && parsed.has("success") ? parsed : null;
        } catch (Exception e) {
            // 도구의 글이 JSON 이 아니면 카드가 아니다
            return null;
        }
    }

    // 사람이 먼저 읽는 것은 바깥 효과·권한·못 읽은 조각이다 — 문장마다 그 셋을 앞에, 그다음 동사·대상·조건·값·규모, 끝에 SQL.
    static McpCard writeCard(Words w, Map<String, Object> arguments, JsonNode data) {
        McpCard card = McpCard.of(w, w.of("읽기 전용이 아닌 SQL 문장을 본인 권한으로 지금 실행합니다.",
                        "Runs a SQL statement that is not read-only, now and as you."))
                .say(w.of("한 트랜잭션에서만 실행합니다.", "It runs in one transaction only."));
        return writeBody(w, card, data, arguments == null ? null : arguments.get("sql"));
    }

    // 문장을 승인하는 자리는 여기 하나다 — 승인한 뒤의 호출은 묻지 않고 돈다는 것을 사람이 승인하기 전에 안다.
    static McpCard endpointCreateCard(Words w, JsonNode data) {
        McpCard card = McpCard.of(w, w.of("읽기 전용이 아닌 SQL 을 Data Endpoint 로 저장합니다. 지금은 아무것도 실행하지 않습니다.",
                        "Saves a SQL statement that is not read-only as a Data Endpoint. Nothing runs now."))
                .warn(w.of("저장한 뒤로는 이 Data Endpoint 를 부를 수 있는 사람이 부를 때마다 다시 묻지 않고 그 값으로, 부른 사람의 "
                        + "권한으로 실행합니다.", "From then on, every call by someone who may call this Data Endpoint runs it "
                        + "with its values, as the caller, without asking again."))
                .line(w.of("이름", "Name"), data.path("question").asText(null));
        List<String> parameters = new ArrayList<>();
        data.path(McpDataEndpointCatalog.ARG_PARAMETERS).path("properties").fields()
                .forEachRemaining(e -> parameters.add(e.getKey() + " (" + e.getValue().path("type").asText() + ")"));
        card.list(w.of("부를 때 바꿀 수 있는 값", "Values a call may change"), parameters);
        JsonNode cap = data.path("resultRowCap");
        card.line(w.of("바꾸는 행 상한", "Rows it may change"), cap.isNumber()
                ? w.of(cap.asLong() + " — 넘으면 모두 되돌립니다", "at most " + cap.asLong() + " — over that, all of it rolls back")
                : w.of("없음", "no cap"));
        return writeBody(w, card, data, data.path("sql").asText(null));
    }

    private static McpCard writeBody(Words w, McpCard card, JsonNode data, Object sql) {
        JsonNode statements = data.path("writeBreakdown").path("statements");
        int n = 0;
        for (JsonNode s : statements) {
            n++;
            String at = statements.size() > 1 ? w.of("문장 " + n + " · ", "Statement " + n + " · ") : "";
            card.list(at + w.of("DB 밖에 미치는 영향", "Effects outside the DB"), texts(s.path("outside_effects")));
            card.list(at + w.of("권한 변경", "Permission changes"), texts(s.path("permission")));
            card.list(at + w.of("읽지 못한 부분", "Parts that could not be read"), texts(s.path("raw")));
            card.line(at + w.of("하는 일", "Does"), s.path("action").asText(w.of("읽지 못했습니다", "could not be read")));
            card.line(at + w.of("읽기 전용이 아닌 이유", "Why it is not read-only"), s.path("reason").asText(null));
            card.list(at + w.of("쓰는 곳", "Writes to"), texts(s.path("target")));
            if (s.path("every_row").asBoolean(false)) {
                card.warn(at + w.of("모든 행에 미칩니다 — 조건이 없습니다.", "Reaches every row — it has no condition."));
            }
            card.list(at + w.of("미치는 행", "Rows it reaches"), texts(s.path("filters")));
            card.list(at + w.of("설정하는 값", "Values set"), texts(s.path("values")));
            sourceQuery(w, card, at, s.path("insert_query"));
            if (s.path("scale").isNumber()) {
                card.line(at + w.of("예상 행 수", "Estimated rows"), s.path("scale").asText());
            }
        }
        return card.text("SQL", sql == null ? null : String.valueOf(sql));
    }

    // 질의 결과를 넣는 INSERT·CREATE … AS SELECT 가 가져오는 행 — 이것 없이는 무슨 행이 들어가는지 모른 채 승인한다.
    // coverage·deep 은 기계가 읽는 것이라 싣지 않는다.
    private static void sourceQuery(Words w, McpCard card, String at, JsonNode query) {
        if (!query.isObject()) {
            return;
        }
        List<String> items = new ArrayList<>();
        if (query.path("partial").asBoolean(false)) {
            items.add(w.of("이 쿼리는 일부만 풀어 보였습니다 — 정확한 범위는 아래 SQL 로 확인하세요.",
                    "Only part of this query is broken down — check the exact scope in the SQL below."));
        }
        BiConsumer<String, JsonNode> add = (label, item) -> items.add(label + ": "
                + (item.isValueNode() ? item.asText() : McpToolSupport.serialize(MAPPER, item)));
        query.path("metrics").forEach(x -> add.accept(w.of("조회 항목", "Columns"), x));
        query.path("filters").forEach(x -> add.accept(w.of("조건", "Conditions"), x));
        query.path("scoped_filters").forEach(x -> add.accept(w.of("부분 조건", "Partial conditions"), x));
        query.path("group_by").forEach(x -> add.accept(w.of("분류 기준", "Grouped by"), x));
        query.path("order_by").forEach(x -> add.accept(w.of("정렬 기준", "Sorted by"), x));
        if (query.path("limit").isNumber()) {
            add.accept(w.of("개수 제한", "Row limit"), query.path("limit"));
        }
        if (query.path("distinct").asBoolean(false)) {
            items.add(w.of("중복 행 제거", "Duplicate rows removed"));
        }
        if (query.path("set_operation").isObject()) {
            add.accept(w.of("합친 쿼리", "Combined queries"), query.path("set_operation"));
        }
        card.list(at + w.of("가져오는 행의 쿼리", "Query it takes its rows from"), items);
    }

    // 도구가 사람의 언어로 이미 쓴 문장과 표에, 함께 바뀌는 것과 남는 것을 더한다.
    private static McpCard confirmCard(Words w, String tool, JsonNode data) {
        McpCard card = McpCard.of(w, data.path("lead").asText(tool));
        data.path("says").forEach(s -> card.say(s.asText()));
        card.warn(data.path("warning").asText(null));
        data.path("changes").forEach(card::row);
        JsonNode impact = data.path("impact");
        List<String> leftOut = new ArrayList<>();
        data.path("leftOut").forEach(r -> leftOut.add("#" + r.path("id").asText() + (r.hasNonNull("status")
                ? " " + r.path("target").asText() + ": " + CardValue.code("status", r.path("status").asText())
                        .in(w.language()) + w.of(" — 이 작업이 받지 않는 상태", " — a state this action does not take")
                : w.of(": 이 Universe 의 Column Label 이 아님", ": not a Column Label of this Universe"))));
        card.list(w.of("바뀌지 않고 그대로 남는 것", "Left as they are"), leftOut);
        if (!data.path("newLabel").asText("").isBlank()) {
            List<String> labels = new ArrayList<>();
            impact.path("columnLabels").forEach(r -> labels.add(r.path("label").asText()));
            card.list(w.of("새 Label 이 우선하는 Label", "Labels the new one takes precedence over"), labels);
        }
        if (data.path("review").isObject()) {
            review(w, card, data.path("review"));
        }
        if (data.path("picks").isObject()) {
            picks(w, card, data.path("picks"));
        }
        for (JsonNode preview : data.path("previews")) {
            List<String> rows = new ArrayList<>();
            preview.path("rows").forEach(r -> rows.add(r.path("shown").path("name").asText() + ": "
                    + r.path("shown").path("from").asText() + " → " + r.path("shown").path("to").asText()));
            card.list(preview.path("title").asText(), rows);
        }
        card.list(w.of("함께 삭제되는 것", "Deleted with it"), groupItems(impact.path("deleted")));
        card.list(w.of("새 이름으로 다시 쓰이는 것", "Rewritten to the new name"), groupItems(impact.path("rewritten")));
        card.list(w.of("쓰인 그대로 남는 인용", "Citations left as written"), groupItems(impact.path("kept")));
        card.list(w.of("고치기 전까지 결함이 되는 Access Rule", "Access Rules that become defects until fixed"),
                texts(impact.path("accessRules")));
        card.list(w.of("분석하지 못해 건드리지 않은 것 — 직접 확인하세요",
                "Not analyzed, left untouched — check them yourself"), texts(impact.path("unanalyzed")));
        List<String> tests = new ArrayList<>();
        data.path("affectedTests").path("evalCaseIds").forEach(n -> tests.add("#" + n.asText()));
        return card.list(w.of("Gold SQL 이 이것을 쓰는 Eval Case — 그대로 두며, 결과가 달라지거나 실패할 수 있습니다",
                "Eval Cases whose Gold SQL uses it — left as they are; their results may change or fail"), tests);
    }

    private static void picks(Words w, McpCard card, JsonNode picks) {
        String node = picks.path("node").asText();
        if (picks.path("turn").asText("").isBlank()) {
            card.say(w.of(node + " 의 Training Example 마다 답을 고르세요. 고르지 않은 행은 바뀌지 않습니다.",
                    "Pick an answer for each Training Example of " + node + " below; a row left unpicked is not "
                            + "changed."));
        } else {
            String turn = picks.path("turn").asText();
            String first = picks.path("choices").path(0).asText();
            String second = picks.path("choices").path(1).asText();
            card.say(w.of(turn + " (" + node + ") 의 모든 후보에 한 번에 답합니다. " + first + " 로 둔 후보는 그 답을, 나머지 모든 "
                    + "후보는 " + second + " 를 받습니다.", "Answers every candidate of " + turn + " (" + node + ") at once: "
                    + "the ones set to " + first + " get it, every other candidate gets " + second + "."));
        }
        for (JsonNode row : picks.path("rows")) {
            List<String> facts = new ArrayList<>();
            BiConsumer<String, String> fact = (label, value) -> {
                if (value != null && !value.isBlank()) {
                    facts.add(label + ": " + value);
                }
            };
            fact.accept(w.of("지금 답", "Answer now"), row.path("current").asText(null));
            fact.accept(w.of("Turn 판정 (답이 아님)", "Turn verdict (not an answer)"), row.path("reference").asText(null));
            fact.accept(w.of("제안", "Proposed"), row.path("proposed").asText(null));
            if (!row.path("input").isMissingNode() && !row.path("input").isNull()) {
                fact.accept(w.of("판정 입력", "Decision input"),
                        capped(McpToolSupport.serialize(MAPPER, row.path("input"))));
            }
            if (facts.isEmpty()) {
                facts.add(w.of("지금 답 없음", "No answer now"));
            }
            String name = row.path("itemName").asText("");
            String source = row.path("source").asText("");
            card.list("#" + row.path("id").asText() + (name.isBlank() ? "" : " " + name)
                    + (source.isBlank() ? "" : " · " + source), facts);
        }
    }

    private static void review(Words w, McpCard card, JsonNode preview) {
        JsonNode review = preview.path("review");
        card.line("Turn", preview.path("workflowId").asText());
        card.line(w.of("질문", "Question"), preview.path("question").asText(null));
        card.line(w.of("이 답을 믿어도 되는가", "Can this answer be relied on"), review.path("overall").asText(null));
        List<String> points = new ArrayList<>();
        for (JsonNode p : review.path("points")) {
            points.add(p.path("reaction").asText() + " · " + p.path("spot").asText()
                    + (p.path("agentSaw").asText("").isBlank() ? "" : " — " + p.path("agentSaw").asText())
                    + (p.path("reason").asText("").isBlank() ? "" : " (" + p.path("reason").asText() + ")"));
        }
        card.list(w.of("짚은 곳", "Points"), points);
        List<String> wouldDo = new ArrayList<>();
        review.path("wouldDo").fields().forEachRemaining(e -> wouldDo.add(nameOf(e.getKey()).in(w.language()) + ": "
                + e.getValue().asText()));
        card.list(w.of("제가 하려는 일", "What I would do"), wouldDo);
        List<String> candidates = new ArrayList<>();
        review.path("candidates").forEach(c -> candidates.add(c.path("signal").asText() + " → "
                + c.path("action").asText()));
        card.list(w.of("Criterion 후보", "Criterion candidates"), candidates);
    }

    // 버전 화면의 merge 가 누르기 전에 보이는 것까지 — 들이는 항목, main 과의 충돌, 지워지는 정의를 참조하는 Eval Case.
    private static McpCard pullRequestCard(Words w, JsonNode card) {
        String act = card.path("act").asText();
        String title = card.path("title").asText();
        CardValue open = CardValue.word("value.pr.open");
        McpCard out = switch (act) {
            case "review" -> McpCard.of(w, w.of("Pull Request \"" + title + "\" 에 리뷰를 남깁니다.",
                            "Leaves a review on Pull Request \"" + title + "\"."))
                    .change("verdict", null, CardValue.code("verdict", card.path("verdict").asText(null)));
            case "decline" -> McpCard.of(w, w.of("Pull Request \"" + title + "\" 을 받지 않고 돌려보냅니다.",
                            "Declines Pull Request \"" + title + "\"."))
                    .change("pullRequest", open, CardValue.word("value.pr.declined"));
            default -> McpCard.of(w, w.of("Pull Request \"" + title + "\" 을 main 에 merge 합니다.",
                            "Merges Pull Request \"" + title + "\" into main."))
                    .change("pullRequest", open, CardValue.word("value.pr.merged"));
        };
        out.line("Branch", card.path("branchName").asText() + " → main");
        out.line(w.of("승인", "Approvals"), card.path("approvals").asText() + "/" + card.path("requiredApprovals").asText());
        if ("merge".equals(act)) {
            List<String> entries = texts(card.path("entries"));
            if (entries.isEmpty()) {
                out.say(w.of("Pull Request 가 담은 모든 변경을 merge 합니다.", "Merges every change the Pull Request carries."));
            }
            out.list(w.of("이 항목만 merge", "Merges only these entries"), entries);
            mergeRisks(w, out, card);
        }
        return out;
    }

    private static void mergeRisks(Words w, McpCard out, JsonNode card) {
        out.list(w.of("main 과 충돌하는 항목", "Entries in conflict with main"), texts(card.path("conflicts")));
        out.list(w.of("merge 가 지우는 정의를 Gold SQL 이 참조하는 Eval Case",
                "Eval Cases whose Gold SQL refers to definitions the merge deletes"), texts(card.path("affectedTests")));
        out.list(w.of("Branch 가 새로 가져오는, base 에는 없던 오류와 경고 (막지는 않음)",
                "Errors and warnings the Branch brings that its base did not have (not blocking)"),
                texts(card.path("validationIssues")));
    }

    // 버전 화면이 그 손잡이 앞에서 보이는 것 — 대상, 누르면 쓰일 값, merge·rebase 면 충돌과 영향받는 Eval Case.
    private static McpCard branchCard(Words w, JsonNode card) {
        String act = card.path("act").asText();
        String branch = card.path("branchName").asText();
        String id = card.path("versionId").asText();
        String title = card.path("title").asText();
        boolean toMain = LayerVersion.MAIN_BRANCH_NAME.equals(branch);
        McpCard out = switch (act) {
            case "open-pr" -> McpCard.of(w, w.of("Branch " + branch + " 에서 main 으로 Pull Request 를 엽니다.",
                            "Opens a Pull Request from Branch " + branch + " to main."))
                    .change("pullRequest", null, CardValue.word("value.pr.open"));
            case "withdraw-pr" -> McpCard.of(w, w.of("Branch " + branch + " 의 Pull Request \"" + title + "\" 을 철회합니다.",
                            "Withdraws the Pull Request \"" + title + "\" of Branch " + branch + "."))
                    .say(w.of("Branch 를 다시 편집할 수 있고, 이 열기에 대한 승인은 더 세지 않습니다.",
                            "The Branch becomes editable again; approvals of this opening stop counting."))
                    .change("pullRequest", CardValue.word("value.pr.open"), CardValue.word("value.pr.withdrawn"));
            case "close" -> McpCard.of(w, w.of("Branch " + branch + " 를 merge 하지 않고 닫습니다.",
                            "Closes Branch " + branch + " without merging."))
                    .say(w.of("변경은 남고 다시 열 수 있습니다.", "Its changes stay and it can be reopened."))
                    .change("branch", CardValue.word("value.branch.open"), CardValue.word("value.branch.closed"));
            case "reopen" -> McpCard.of(w, w.of("닫힌 Branch " + branch + " 를 다시 엽니다.",
                            "Reopens the closed Branch " + branch + "."))
                    .change("branch", CardValue.word("value.branch.closed"), CardValue.word("value.branch.open"));
            case "merge" -> McpCard.of(w, w.of("Branch " + branch + " 를 main 에 merge 합니다.",
                            "Merges Branch " + branch + " into main."))
                    .say(w.of("이 Universe 의 모든 사용자가 새 main 을 받으며, 되돌리려면 main 을 revert 해야 합니다.",
                            "Every user of this Universe gets the new main; undoing it takes a revert of main."))
                    .change("branch", CardValue.word("value.branch.open"), CardValue.word("value.branch.merged"));
            case "edit" -> branchEdit(McpCard.of(w, w.of("Branch " + branch + " 의 이름이나 메시지를 바꿉니다.",
                            "Changes the name or message of Branch " + branch + ".")), card, branch);
            case "discard" -> {
                McpCard c = McpCard.of(w, w.of("Branch " + branch + " 의 변경을 열었을 때 상태로 되돌립니다.",
                        "Puts changes of Branch " + branch + " back as they were where it was opened."));
                texts(card.path("entries")).forEach(e -> c.change(Said.data(e), CardValue.word("value.asChanged"),
                        CardValue.word("value.asOpened")));
                yield c;
            }
            case "rebase" -> McpCard.of(w, w.of("Branch " + branch + " 를 현재 main 위로 rebase 합니다.",
                            "Rebases Branch " + branch + " onto the current main."))
                    .change("branchBase", CardValue.word("value.base.opened"), CardValue.word("value.base.now"));
            case "revert" -> McpCard.of(w, w.of("main 을 예전 commit(versionId " + id + ") 의 내용으로 revert 합니다.",
                            "Reverts main to an earlier commit (versionId " + id + ")."))
                    .say(w.of("새 main commit 이 그것을 복사하고, 이 Universe 의 모든 사용자가 받습니다.",
                            "A new main commit copies it, and every user of this Universe gets it."))
                    .change(Said.data("main"), CardValue.word("value.main.now"),
                            CardValue.word("value.main.copy", "version", id));
            case "delete" -> McpCard.of(w, w.of("Version " + branch + " (versionId " + id + ") 을 정의와 함께 삭제합니다.",
                            "Deletes version " + branch + " (versionId " + id + ") with its definitions."))
                    .warn(w.of("되돌릴 수 없습니다.", "This cannot be undone."))
                    .change(Said.data(branch), CardValue.word("value.exists"), CardValue.word("value.deleted"));
            case "create-version" -> McpCard.of(w, w.of("이 Universe 의 첫 main 을 만듭니다.",
                            "Creates the first main of this Universe."))
                    .change(Said.data("main"), null, CardValue.word("value.created"));
            // 이 카드는 사람이 직접 한 호출만 세운다. 포인터는 그 사람의 MCP 연결 모두가 읽으니 그것도 말한다.
            case "switch" -> McpCard.of(w, toMain
                            ? w.of("main 으로 옮깁니다. main 은 읽기만 하고, 다음 편집이 새 Branch 를 엽니다.",
                                    "Moves to main. main is only read; the next edit opens a new Branch.")
                            : w.of("Branch " + branch + " 로 옮깁니다. 이후 편집은 그 Branch 에 남습니다.",
                                    "Moves to Branch " + branch + ". Edits from now on land there."))
                    .say(w.of("이 계정의 다른 MCP 연결도 다음 호출부터 같은 자리를 읽고 씁니다.",
                            "This account's other MCP connections read and write there from their next call."))
                    .change("workingBranch", CardValue.word("value.branch.current"), branch);
            default -> McpCard.of(w, act + " " + branch);
        };
        if (!"withdraw-pr".equals(act)) {
            out.line(w.of("제목", "Title"), title);
        }
        out.line(w.of("설명", "Description"), card.path("description").asText(null));
        if (!"edit".equals(act)) {
            out.line(w.of("메시지", "Message"), card.path("message").asText(null));
        }
        switch (card.path("mode").asText("")) {
            case "first-import" -> out.say(w.of("빈 main 으로의 첫 import 입니다. 승인 없이 Branch 전체가 들어갑니다.",
                    "First import into an empty main: the whole Branch goes in without approval."));
            case "direct" -> out.say(w.of("Branch 의 모든 변경을 merge 합니다.", "Merges every change of the Branch."));
            default -> { }
        }
        if (!"discard".equals(act)) {
            out.list("merge".equals(act) ? w.of("이 항목만 merge", "Merges only these entries")
                    : w.of("담는 항목", "Carries these entries"), texts(card.path("entries")));
        }
        List<String> resolutions = new ArrayList<>();
        card.path("resolutions").forEach(r -> resolutions.add(r.path("entryKey").asText() + " "
                + r.path("field").asText() + " → " + ("theirs".equals(r.path("choice").asText())
                ? w.of("main 의 값", "main's value") : w.of("Branch 의 값", "the Branch's value"))));
        out.list(w.of("해결한 충돌", "Conflicts resolved"), resolutions);
        if ("rebase".equals(act) && card.path("conflicts").size() > 0 && resolutions.isEmpty()) {
            out.warn(w.of("충돌을 해결하지 않으면 rebase 하지 않고 충돌 목록이 다시 돌아옵니다.",
                    "With conflicts left unresolved, nothing is rebased and the conflicts come back."));
        }
        mergeRisks(w, out, card);
        return out;
    }

    private static McpCard branchEdit(McpCard out, JsonNode card, String branch) {
        String name = card.path("newBranchName").asText(null);
        if (name != null) {
            out.change("name", branch, name);
        }
        return card.has("message") ? out.change("message", card.path("currentMessage").asText(null),
                card.path("message").asText(null)) : out;
    }

    // 제안 카드의 변경은 저장된 칸 이름과 값으로 온다 — Issue 와 Eval Case 모두 field·current·suggested 다.
    private static McpCard changes(McpCard card, Words w, JsonNode changes) {
        for (JsonNode c : changes) {
            String field = first(c, "field", "target", "label");
            if (c.path("shown").isObject()) {
                card.row(c);
            } else if (field == null) {
                card.line(w.of("변경", "Change"), McpToolSupport.serialize(MAPPER, c));
            } else {
                Said name = CardWords.has("item." + field) || !c.hasNonNull("label") ? nameOf(field)
                        : Said.data(c.path("label").asText());
                card.change(name, CardValue.code(field, first(c, "current", "from")),
                        c.path("resetToGlobal").asBoolean(false) ? CardValue.word("value.followsGlobal")
                                : CardValue.code(field, first(c, "suggested", "value", "to")));
            }
        }
        return card;
    }

    private static List<String> linkLines(JsonNode links) {
        List<String> out = new ArrayList<>();
        for (JsonNode l : links) {
            out.add(l.path("type").asText() + " " + l.path("refId").asText()
                    + (l.path("label").asText("").isBlank() ? "" : " (" + l.path("label").asText() + ")"));
        }
        return out;
    }

    private static List<String> groupItems(JsonNode group) {
        List<String> out = new ArrayList<>();
        for (String key : List.of("expressions", "joins", "descriptions")) {
            out.addAll(texts(group.path(key)));
        }
        return out;
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.isValueNode() ? n.asText() : McpToolSupport.serialize(MAPPER, n)));
        return out;
    }

    private static String first(JsonNode node, String... keys) {
        for (String key : keys) {
            if (node.has(key)) {
                JsonNode v = node.get(key);
                return v.isNull() ? null : v.isValueNode() ? v.asText() : McpToolSupport.serialize(MAPPER, v);
            }
        }
        return null;
    }

    private static String capped(String s) {
        return s.length() <= INPUT_CHARS ? s : s.substring(0, INPUT_CHARS) + "…";
    }

    private static List<String> readChoices(JsonNode node) {
        List<String> out = new ArrayList<>();
        node.forEach(n -> out.add(n.asText()));
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static <T> T dataOf(ResponseEntity<SuccessResponse<T>> response) {
        SuccessResponse<T> body = response.getBody();
        return body == null ? null : body.getData();
    }
}
