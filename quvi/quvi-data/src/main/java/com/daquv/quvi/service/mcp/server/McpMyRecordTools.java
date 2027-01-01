package com.daquv.quvi.service.mcp.server;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.chat.dto.ChatVocPageDto;
import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.chat.service.ChatVocService;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.approval.ApprovalRequestPage;
import com.daquv.quvi.dto.approval.CapabilityView;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.approval.ApprovalCapabilityService;
import com.daquv.quvi.service.approval.ApprovalRequestService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 설정의 내 것 — 한 사람이 자기가 남긴 VOC 와 자기 Approval Request(Masking Release), 자기가 결정할 신청을 읽는 화면 도구와, 자기
 * VOC 에 이어 말하고 거두고 답을 읽었다고 적는 도구. chat 화면의 {@code /chat/voc/mine}·{@code /chat/release-request/*} 가 부르는
 * 서비스를 같은 사람으로 불러 그 REST 가 내는 DTO 를 그 직렬화 그대로 싣는다 — 남의 것을 거절하는 판정도 그 서비스의 것이다.
 * 모두 모델에게도 낸다({@link McpScreenToolCatalog#forModel}): 화면은 읽고, 쓰는 일은 사람이 채팅에서 시킨다.
 *
 * <p>chat 을 끈 배포에는 이 화면들이 없다(그 REST 도 없다). 켠 배포에서는 그 사람의 chat 하한선이 그 줄을 닫으면 도구도 그
 * 사람에게 서지 않는다.
 */
public final class McpMyRecordTools {

    public static final String LIST_VOCS = "ListMyVocs";
    public static final String GET_VOC = "GetMyVoc";
    public static final String MARK_VOC_SEEN = "MarkMyVocSeen";
    public static final String REPLY_VOC = "ReplyToMyVoc";
    public static final String WITHDRAW_VOC = "WithdrawMyVoc";
    public static final String LIST_RELEASE_REQUESTS = "ListMyReleaseRequests";
    public static final String GET_RELEASE_REQUEST = "GetMyReleaseRequest";
    public static final String LIST_DECIDABLE = "ListDecidableReleaseRequests";

    static final String ARG_PAGE = "page";
    static final String ARG_SIZE = "size";
    static final String ARG_ID = "id";
    static final String ARG_ANSWERED_AT = "answeredAt";
    static final String ARG_REPLY = "reply";
    // 운영자에게 가는 VOC 한 건과 같은 상한이다.
    static final int REPLY_MAX = McpVocCatalog.CONTENT_MAX;
    // REST 의 기본 쪽 크기와 같다. 상한은 화면 한 쪽이 그리는 만큼이다 — REST 는 200 까지 접지만 화면은 그만큼 그리지 않는다.
    static final int SIZE_DEFAULT = 20;
    static final int SIZE_MAX = 50;

    private static final ObjectMapper SCHEMA = JsonMappers.DEFAULT;

    private McpMyRecordTools() {}

    // ── 인자 ────────────────────────────────────────────────────────────────

    static ObjectNode pagedSchema() {
        ObjectNode schema = SCHEMA.createObjectNode().put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject(ARG_PAGE).put("type", "integer").put("minimum", 0).put("default", 0)
                .put("description", "The page to read, 0-based.");
        properties.putObject(ARG_SIZE).put("type", "integer").put("minimum", 1).put("maximum", SIZE_MAX)
                .put("default", SIZE_DEFAULT).put("description", "Rows per page.");
        schema.put("additionalProperties", false);
        return schema;
    }

    static ObjectNode idSchema(String provenance) {
        ObjectNode schema = SCHEMA.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject(ARG_ID).put("type", "integer").put("minimum", 1)
                .put("description", provenance);
        schema.putArray("required").add(ARG_ID);
        schema.put("additionalProperties", false);
        return schema;
    }

    record Paging(int page, int size) {}

    // REST 는 범위 밖 값을 접지만 여기는 거절한다 — 스키마가 범위를 밝힌 도구가 다른 쪽을 조용히 읽으면 부른 쪽이 모른다.
    static Paging paging(Map<String, Object> arguments) {
        McpToolSupport.IntArg page = McpToolSupport.intArg(arguments, ARG_PAGE);
        McpToolSupport.IntArg size = McpToolSupport.intArg(arguments, ARG_SIZE);
        if (page.error() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, page.error());
        }
        if (size.error() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, size.error());
        }
        if (page.or(0) < 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_PAGE + "' must be 0 or more (0-based)");
        }
        int rows = size.or(SIZE_DEFAULT);
        if (rows < 1 || rows > SIZE_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + ARG_SIZE + "' must be from 1 to " + SIZE_MAX);
        }
        if (!PageBounds.fits(page.or(0), rows)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + ARG_PAGE + "' is past the last page that can be read");
        }
        return new Paging(page.or(0), rows);
    }

    // id 는 sequence 값이라 int 를 넘을 수 있다 — 정수만, 양수만 받는다(잘라 받으면 남의 행을 가리킨다).
    static long id(Map<String, Object> arguments, String from) {
        Long value = positiveOrNull(arguments.get(ARG_ID));
        if (value == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + ARG_ID + "' is required: a positive integer, an `id` from " + from);
        }
        return value;
    }

    /** @return 인자가 없으면 null — 있으면 {@link #id} 와 같은 양의 정수여야 한다 */
    static Long positive(Map<String, Object> arguments, String argument) {
        Object value = arguments.get(argument);
        if (value == null) {
            return null;
        }
        Long parsed = positiveOrNull(value);
        if (parsed == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + argument + "' must be a positive integer");
        }
        return parsed;
    }

    private static Long positiveOrNull(Object value) {
        if (value instanceof Number n && (n instanceof Long || n instanceof Integer || n instanceof Short)
                && n.longValue() > 0) {
            return n.longValue();
        }
        if (value instanceof String s && s.strip().matches("[1-9][0-9]{0,17}")) {
            return Long.parseLong(s.strip());
        }
        return null;
    }

    // 신고자에게 보여 준 답의 시각 — REST 가 실어 보낸 글 그대로다(ISO, 영역 없음). 읽지 못하는 글을 없는 것으로 접으면 그 뒤에 온
    // 답까지 읽은 것이 된다.
    static LocalDateTime answeredAt(Map<String, Object> arguments) {
        String value = Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_ANSWERED_AT));
        if (value == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_ANSWERED_AT + "' must be the "
                    + "`answeredAt` " + GET_VOC + " returned, such as 2026-01-31T09:30:00");
        }
    }

    static String reply(Map<String, Object> arguments) {
        String reply = McpToolSupport.stringArg(arguments, ARG_REPLY);
        if (reply != null && reply.length() > REPLY_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + ARG_REPLY + "' must be at most " + REPLY_MAX + " characters");
        }
        return reply;
    }

    // ── 사람 ────────────────────────────────────────────────────────────────

    // VOC 서비스는 사람을 인자가 아니라 요청 thread 의 신원에서 읽는다 — 그 신원이 이 호출의 사람이 아니면 누구의 것도 읽지 않는다.
    static void requireTheCallsPerson(String userId) {
        if (userId == null || !userId.equals(AuthContext.getCurrentUserIdOrNull())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHENTICATED,
                    "this call has no signed-in person of its own; nothing was read");
        }
    }

    // chat 을 끈 배포에는 하한선 서비스가 없다 — 그 배포에는 이 화면도 REST 도 없으니 열린 것으로 치지 않는다.
    static boolean floorOpen(ObjectProvider<ChatUiPolicyService> uiPolicy, String userId, ChatSurface row) {
        ChatUiPolicyService policy = uiPolicy.getIfAvailable();
        return policy != null
                && Boolean.TRUE.equals(policy.policyFor(userId, AuthContext.getCurrentRoles()).get(row.key()));
    }

    static ChatVocService vocsOf(ObjectProvider<ChatVocService> vocs) {
        ChatVocService service = vocs.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "VOCs are not available in this deployment");
        }
        return service;
    }

    // ── VOC ─────────────────────────────────────────────────────────────────

    /** 내 VOC 목록 — {@code /chat/voc/mine} 의 쪽과 {@code /chat/voc/mine/awaiting-count} 의 수. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListVocsTool implements McpScreenTool {

        private final ObjectProvider<ChatVocService> vocs;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        // REST 가 쓰는 Spring 의 mapper — 날짜·enum 이 REST 와 같은 글로 실린다.
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return LIST_VOCS;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the VOCs the person left on answers (their objections, which the "
                    + "operators answer on the web screen), newest first, one page at a time, and how many of all their VOCs have "
                    + "an answer they have not read. Use it when the person asks about their VOCs or whether the operators "
                    + "answered. Returns {content, totalElements, awaitingCount}; each VOC has its id, content, status, "
                    + "closed, answerUnread, registeredAt and answeredAt, and no Conversation (" + GET_VOC + " has it).";
        }

        @Override
        public ObjectNode inputSchema() {
            return pagedSchema();
        }

        @Override
        public boolean openTo(String userId) {
            return vocs.getIfAvailable() != null && floorOpen(uiPolicy, userId, ChatSurface.MY_VOC_LIST);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            Paging paging = paging(arguments);
            requireTheCallsPerson(userId);
            ChatVocService service = vocsOf(vocs);
            ChatVocPageDto page = service.myVocs(paging.page(), paging.size());
            ObjectNode data = objectMapper.createObjectNode();
            data.set("content", objectMapper.valueToTree(page.content()));
            data.put("totalElements", page.total());
            data.put("awaitingCount", service.countMyAwaiting());
            return data;
        }
    }

    /** 내 VOC 하나 — {@code /chat/voc/mine/{id}}. 남의 VOC 는 그 REST 와 같은 거절이다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class GetVocTool implements McpScreenTool {

        private final ObjectProvider<ChatVocService> vocs;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return GET_VOC;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, one VOC the person left, with its Conversation with the operators "
                    + "(`thread`, oldest first; operators are not named). It does not mark the answer as read: after you "
                    + "showed the person an operator's answer, call " + MARK_VOC_SEEN + ". A VOC of another person is "
                    + "refused.";
        }

        @Override
        public ObjectNode inputSchema() {
            return idSchema("The VOC to read — an `id` from " + LIST_VOCS + ".");
        }

        @Override
        public boolean openTo(String userId) {
            return vocs.getIfAvailable() != null && floorOpen(uiPolicy, userId, ChatSurface.MY_VOC_LIST);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = id(arguments, LIST_VOCS);
            requireTheCallsPerson(userId);
            return objectMapper.valueToTree(vocsOf(vocs).myVoc(id));
        }
    }

    /**
     * 보여 준 답까지 새 답 표시를 내린다 — {@code /chat/voc/mine/{id}/seen}. 사람에게 묻지 않는다: 그 사람의 VOC 하나에 그 사람이
     * 읽었다는 표시일 뿐이고, web_quvi 의 화면도 연 순간 묻지 않고 내린다. 그래서 조작이 아니라 조회 줄에 둔다.
     */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class MarkVocSeenTool implements McpScreenTool {

        private final ObjectProvider<ChatVocService> vocs;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public String name() {
            return MARK_VOC_SEEN;
        }

        @Override
        public String description() {
            return "Marks the operators' answer on one of the person's VOCs as read by them, so it no longer counts as new. "
                    + "Call it once you have shown the person that answer (from " + GET_VOC + "), with the `answeredAt` "
                    + "you read there: an answer that came after it stays new. It changes nothing else and does not ask "
                    + "the person. A VOC of another person is refused. Returns {marked: true}.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = idSchema("The VOC whose answer the person was shown — an `id` from " + LIST_VOCS + ".");
            ((ObjectNode) schema.get("properties")).putObject(ARG_ANSWERED_AT).put("type", "string")
                    .put("description", "The `answeredAt` of that VOC as " + GET_VOC + " returned it. When absent, every "
                            + "answer so far is marked read.");
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return vocs.getIfAvailable() != null && floorOpen(uiPolicy, userId, ChatSurface.MY_VOC_LIST);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = id(arguments, LIST_VOCS);
            LocalDateTime answeredAt = answeredAt(arguments);
            requireTheCallsPerson(userId);
            vocsOf(vocs).markSeen(id, answeredAt);
            return SCHEMA.createObjectNode().put("marked", true);
        }
    }

    /** 자기 VOC 에 이어 말한다 — {@code /chat/voc/mine/{id}/reply}. 운영자가 닫은 VOC 면 다시 열린다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ReplyVocTool implements McpScreenTool {

        private final ObjectProvider<ChatVocService> vocs;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public String name() {
            return REPLY_VOC;
        }

        @Override
        public String description() {
            return "Adds the person's reply to the Conversation of one of their VOCs, after the person approves the text. "
                    + "Use it when the person wants to answer the operators or add to their VOC — for example the answer "
                    + "did not settle it. The operators see it as the person's words; a VOC the operators closed opens "
                    + "again. Write what the person means in their own words and language; do not add your own. Nothing "
                    + "is written until the person approves it. A VOC of another person is refused. Returns {replied: true}.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = idSchema("The person's VOC — an `id` from " + LIST_VOCS + ".");
            ((ObjectNode) schema.get("properties")).putObject(ARG_REPLY).put("type", "string").put("minLength", 1)
                    .put("maxLength", REPLY_MAX).put("description", "The reply, as the operators will read it.");
            ((ArrayNode) schema.get("required")).add(ARG_REPLY);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return vocs.getIfAvailable() != null && floorOpen(uiPolicy, userId, ChatSurface.MY_VOC_LIST);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            long id = id(arguments, LIST_VOCS);
            String reply = reply(arguments);
            requireTheCallsPerson(userId);
            String title = McpSavedSqlTools.quoted(vocsOf(vocs).checkReply(id, reply));
            return McpCard.of(w, w.of("VOC " + title + " 에 답글을 남깁니다.", "Leaves a reply on your VOC " + title + "."))
                    .say(w.of("운영자가 읽습니다. 운영자가 닫은 VOC 면 다시 열립니다.",
                            "The operators read it. A VOC the operators closed opens again."))
                    .text(w.of("답글", "Reply"), reply);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = id(arguments, LIST_VOCS);
            String reply = reply(arguments);
            requireTheCallsPerson(userId);
            vocsOf(vocs).reply(id, reply);
            return SCHEMA.createObjectNode().put("replied", true);
        }
    }

    /** 운영자가 답하기 전의 자기 VOC 를 거둔다 — {@code /chat/voc/mine/{id}/delete}. 그 Issue 도 함께 지워진다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class WithdrawVocTool implements McpScreenTool {

        private final ObjectProvider<ChatVocService> vocs;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public String name() {
            return WITHDRAW_VOC;
        }

        @Override
        public String description() {
            return "Withdraws one of the person's VOCs that the operators have not answered yet, after the person approves "
                    + "it: the VOC and what the operators would have seen of it are deleted. Use it only when the person "
                    + "asks to take their VOC back. An answered VOC cannot be withdrawn, and a VOC of another person is "
                    + "refused. Returns {withdrawn: true}.";
        }

        @Override
        public ObjectNode inputSchema() {
            return idSchema("The person's unanswered VOC — an `id` from " + LIST_VOCS + ".");
        }

        @Override
        public boolean openTo(String userId) {
            return vocs.getIfAvailable() != null && floorOpen(uiPolicy, userId, ChatSurface.MY_VOC_LIST);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            long id = id(arguments, LIST_VOCS);
            requireTheCallsPerson(userId);
            String title = McpSavedSqlTools.quoted(vocsOf(vocs).checkWithdraw(id));
            return McpCard.of(w, w.of("VOC " + title + " 를 거둡니다.", "Withdraws your VOC " + title + "."))
                    .warn(w.of("운영자에게서도 지워집니다.", "It is deleted for the operators too."));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = id(arguments, LIST_VOCS);
            requireTheCallsPerson(userId);
            vocsOf(vocs).withdraw(id);
            return SCHEMA.createObjectNode().put("withdrawn", true);
        }
    }

    // ── Approval Request (Masking Release) ──────────────────────────────────

    /** 내 신청 목록 — {@code /chat/release-request/mine} 의 쪽과 {@code /chat/release-request/capability}. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListReleaseRequestsTool implements McpScreenTool {

        private final ApprovalRequestService approvals;
        private final ApprovalCapabilityService capability;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return LIST_RELEASE_REQUESTS;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the Approval Requests for Masking Release the person made, newest "
                    + "first, one page at a time. Use it when the person asks about their requests to see masked values. "
                    + "Returns {content, totalElements, capability}: "
                    + "each request has its id, state, displayState (the state with expiry applied, the one to show), "
                    + "reason, requestedDays, decisionNote and permitUntil; capability says whether the person's Universe "
                    + "takes requests (canRequest), whether they have made any (hasRequested) and whether they decide "
                    + "others' requests (canDecide).";
        }

        @Override
        public ObjectNode inputSchema() {
            return pagedSchema();
        }

        @Override
        public boolean openTo(String userId) {
            return floorOpen(uiPolicy, userId, ChatSurface.MY_RELEASE_REQUEST);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            Paging paging = paging(arguments);
            requireTheCallsPerson(userId);
            ApprovalRequestPage page = approvals.mine(userId, paging.page(), paging.size());
            ObjectNode data = objectMapper.createObjectNode();
            data.set("content", objectMapper.valueToTree(page.content()));
            data.put("totalElements", page.total());
            data.set("capability", objectMapper.valueToTree(new CapabilityView(capability.canDecide(userId),
                    approvals.takesRequests(userId), approvals.hasRequested(userId))));
            return data;
        }
    }

    /** 내 신청 하나 — {@code /chat/release-request/mine/{id}}. 남의 신청은 없는 신청과 같은 거절이다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class GetReleaseRequestTool implements McpScreenTool {

        private final ApprovalRequestService approvals;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return GET_RELEASE_REQUEST;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, one Approval Request for Masking Release the person made. A request "
                    + "of another person is refused as one that does not exist.";
        }

        @Override
        public ObjectNode inputSchema() {
            return idSchema("The Approval Request to read — an `id` from " + LIST_RELEASE_REQUESTS + ".");
        }

        @Override
        public boolean openTo(String userId) {
            return floorOpen(uiPolicy, userId, ChatSurface.MY_RELEASE_REQUEST);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            long id = id(arguments, LIST_RELEASE_REQUESTS);
            requireTheCallsPerson(userId);
            return objectMapper.valueToTree(approvals.mineOne(userId, id));
        }
    }

    /**
     * 내가 결정할 신청 — {@code /chat/release-request/decidable} 의 쪽과 {@code /decidable/count}. 결정할 사람인지는 그 서비스가
     * 호출마다 저장소에서 다시 잰다: 아니면 빈 쪽이다.
     */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ListDecidableTool implements McpScreenTool {

        private final ApprovalRequestService approvals;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return LIST_DECIDABLE;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, the Approval Requests for Masking Release the person may decide "
                    + "under their Universe's Approval Rule, newest first, one page at a time: those waiting for a decision "
                    + "(state PENDING) and approved ones whose Permit can still be revoked (state APPROVED). Never the "
                    + "person's own. Empty for a person the rule does not name as a decider. Returns {content, "
                    + "totalElements, count}, where count is how many wait for a decision. Deciding is "
                    + McpReleaseRequestTools.APPROVE + ", " + McpReleaseRequestTools.REJECT + " and "
                    + McpReleaseRequestTools.REVOKE + ".";
        }

        @Override
        public ObjectNode inputSchema() {
            return pagedSchema();
        }

        @Override
        public boolean openTo(String userId) {
            return floorOpen(uiPolicy, userId, ChatSurface.RELEASE_DECISION);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            Paging paging = paging(arguments);
            requireTheCallsPerson(userId);
            ApprovalRequestPage page = approvals.decidable(userId, paging.page(), paging.size());
            ObjectNode data = objectMapper.createObjectNode();
            data.set("content", objectMapper.valueToTree(page.content()));
            data.put("totalElements", page.total());
            data.put("count", approvals.decidableCount(userId));
            return data;
        }
    }
}
