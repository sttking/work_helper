package com.daquv.quvi.service.mcp.server;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.dto.approval.ReleaseStatus;
import com.daquv.quvi.chat.service.ChatUiPolicyService;
import com.daquv.quvi.entity.ChatSurface;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.approval.ApprovalRequestService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * Masking Release 를 화면 도구로 — 신청자 쪽(한 결과의 지금 모습, 신청, 자기 신청 거두기)과 결정하는 사람 쪽(승인·거절·거두기).
 * 결과 옆의 둘(지금 모습·신청)은 화면이 부르고, 나머지 넷은 사람이 채팅에서 시켜 모델이 부른다({@link McpScreenToolCatalog#forModel}).
 * 자기 신청과 결정할 신청을 읽는 것은 {@link McpMyRecordTools} 다. 모두 quvi-data 의 {@code /chat/release-request} 가 부르는
 * {@link ApprovalRequestService} 를 같은 사람으로 부른다 — 자기가 질문한 결과에만 신청하고, 결정은 그 신청을 결정할 수 있는 사람만
 * 한다는 판정은 호출마다 그 서비스가 한다. 쓰기는 모두 사람에게 물은 뒤다. chat 하한선이 그 줄을 닫은 사람에게는 서지 않는다.
 *
 * <p>결과는 quvi-data 의 좌표({@code workflowId}·{@code index})로 가리킨다 — 그 결과를 질문한 사람이
 * 아니면 서비스가 거절한다.
 */
public final class McpReleaseRequestTools {

    public static final String FOR_RESULT = "GetReleaseForResult";
    public static final String REQUEST = "RequestRelease";
    public static final String CANCEL = "CancelReleaseRequest";
    public static final String APPROVE = "ApproveReleaseRequest";
    public static final String REJECT = "RejectReleaseRequest";
    public static final String REVOKE = "RevokeReleaseRequest";

    static final String ARG_WORKFLOW_ID = "workflowId";
    static final String ARG_INDEX = "index";
    static final String ARG_REASON = "reason";
    static final String ARG_DAYS = "days";
    static final String ARG_NOTE = "note";

    static final String FIELD_REQUESTER_ID = "requesterUserId";
    static final String FIELD_REQUESTER_NAME = "requesterNm";
    static final String FIELD_REQUESTED_BY = "requestedBy";

    private static final DateTimeFormatter ASKED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private McpReleaseRequestTools() {}

    static ObjectNode resultProperties(ObjectNode schema) {
        McpSavedSqlTools.textProperty(schema, ARG_WORKFLOW_ID, "The answer the result belongs to — its `workflowId`; "
                + "only the person who asked it may request.");
        ((ObjectNode) schema.get("properties")).putObject(ARG_INDEX).put("type", "integer").put("minimum", 0)
                .put("description", "Which result of that answer — its `index`.");
        return schema;
    }

    static int index(Map<String, Object> arguments) {
        Integer index = McpSavedSqlTools.optionalInt(arguments, ARG_INDEX);
        if (index == null || index < 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_INDEX + "' is required: a result index "
                    + "of 0 or more");
        }
        return index;
    }

    static ObjectNode noteProperty(ObjectNode schema) {
        return McpSavedSqlTools.textProperty(schema, ARG_NOTE, "A note to the person who asked; none when absent.");
    }

    static String note(Map<String, Object> arguments) {
        return Strings.blankToNull(McpToolSupport.stringArg(arguments, ARG_NOTE));
    }

    // 신청자는 보일 이름 한 칸으로 싣는다 — 사람의 id 칸은 payload 에 두지 않는다(신원은 token 에서만 온다).
    static ObjectNode view(ApprovalRequestView view) {
        ObjectNode node = JsonMappers.DATE_AS_STRING.valueToTree(view);
        node.remove(List.of(FIELD_REQUESTER_ID, FIELD_REQUESTER_NAME));
        node.put(FIELD_REQUESTED_BY, view.requesterNm() != null && !view.requesterNm().isBlank() ? view.requesterNm()
                : view.requesterUserId());
        return node;
    }

    static JsonNode status(ReleaseStatus status) {
        ObjectNode node = JsonMappers.DATE_AS_STRING.createObjectNode();
        node.put("releasable", status.releasable());
        node.put("refusal", status.refusal());
        node.set("request", status.request() == null ? node.nullNode() : view(status.request()));
        return node;
    }

    static String requestLine(ApprovalRequestView view, McpPersonDecision.Words w) {
        String who = view.requesterNm() != null && !view.requesterNm().isBlank() ? view.requesterNm()
                : view.requesterUserId();
        return w.of(who + " 님의 요청(" + view.requestedDays() + "일)", who + "'s request (" + view.requestedDays()
                + (view.requestedDays() == 1 ? " day)" : " days)"));
    }

    // 자기 신청은 신청자 이름으로 갈리지 않는다 — 자기 신청 목록이 보이는 신청 시각과 일수로 부른다.
    static String ownRequestLine(ApprovalRequestView view, McpPersonDecision.Words w) {
        String askedAt = view.createdAt().format(ASKED_AT);
        return w.of(askedAt + " 에 낸 요청(" + view.requestedDays() + "일)", "your request of " + askedAt + " ("
                + view.requestedDays() + (view.requestedDays() == 1 ? " day)" : " days)"));
    }

    private static String days(int days) {
        return days + (days == 1 ? " day" : " days");
    }

    private static McpCard decided(McpCard card, ApprovalRequestView view, String state) {
        return card.change("state", CardValue.code("releaseState", view.state()),
                CardValue.code("releaseState", state));
    }

    private static McpCard withNote(McpCard card, Map<String, Object> arguments, McpPersonDecision.Words w) {
        return card.line(w.of("요청한 사람에게 남길 메모", "Note to the person who asked"), note(arguments));
    }

    // ── 신청자 ──────────────────────────────────────────────────────────────

    /** 결과 표 옆의 줄 — 지금 새 신청이 받아들여지는가와 그 결과로 낸 가장 최근 신청. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ForResultTool implements McpScreenTool {

        private final ApprovalRequestService requests;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public boolean openTo(String userId) {
            return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.MY_RELEASE_REQUEST);
        }

        @Override
        public String name() {
            return FOR_RESULT;
        }

        @Override
        public String description() {
            return "Use it when the person asks about masked values of a result. For one result of an answer the person asked: whether a Masking Release "
                    + "request for it would be accepted now (`releasable`, else `refusal` names why) and the person's "
                    + "latest request for it (`request`, or null).";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.required(resultProperties(McpSavedSqlTools.schema()), ARG_WORKFLOW_ID, ARG_INDEX);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return status(requests.forResult(userId, McpSavedSqlTools.text(arguments, ARG_WORKFLOW_ID),
                    index(arguments)));
        }
    }

    /** 가려진 행을 기간 동안 보게 해 달라는 신청 — 그 결과를 질문한 사람만. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class RequestTool implements McpScreenTool {

        private final ApprovalRequestService requests;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public boolean openTo(String userId) {
            return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.MY_RELEASE_REQUEST);
        }

        @Override
        public String name() {
            return REQUEST;
        }

        @Override
        public String description() {
            return "For the web screen only. Asks, after the person approves it, that the person may see the masked "
                    + "values of one result of an answer they asked, for a number of days. The person deciding sees the "
                    + "reason; Hide from everyone columns stay masked whatever the decision.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = resultProperties(McpSavedSqlTools.schema());
            McpSavedSqlTools.textProperty(schema, ARG_REASON, "Why the person needs to see the values.");
            ((ObjectNode) schema.get("properties")).putObject(ARG_DAYS).put("type", "integer").put("minimum", 1)
                    .put("maximum", ApprovalRequestService.MAX_DAYS)
                    .put("description", "For how many days.");
            return McpSavedSqlTools.required(schema, ARG_WORKFLOW_ID, ARG_INDEX, ARG_REASON, ARG_DAYS);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            Integer days = McpSavedSqlTools.optionalInt(arguments, ARG_DAYS);
            String reason = McpToolSupport.stringArg(arguments, ARG_REASON);
            requests.checkRequest(userId, McpSavedSqlTools.text(arguments, ARG_WORKFLOW_ID), index(arguments), reason,
                    days);
            return McpCard.of(w, w.of("이 결과의 가려진 값을 " + days + "일 동안 보게 해 달라고 요청합니다.",
                            "Asks to see the masked values of this result for " + days(days) + "."))
                    .say(w.of("결정하는 사람이 요청 사유를 봅니다.", "The person deciding sees your reason."))
                    .line(w.of("필요한 까닭", "Why it is needed"), reason);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return view(requests.request(userId, McpSavedSqlTools.text(arguments, ARG_WORKFLOW_ID), index(arguments),
                    McpToolSupport.stringArg(arguments, ARG_REASON), McpSavedSqlTools.optionalInt(arguments, ARG_DAYS)));
        }
    }

    /** 결정 전의 자기 신청을 거둔다 — 같은 결과로 다시 신청할 수 있다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class CancelTool implements McpScreenTool {

        private final ApprovalRequestService requests;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public boolean openTo(String userId) {
            return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.MY_RELEASE_REQUEST);
        }

        @Override
        public String name() {
            return CANCEL;
        }

        @Override
        public String description() {
            return "Withdraws one of the person's own Masking Release requests that is still waiting for a decision, "
                    + "after the person approves it. Use it only when the person asks to take their request back. They "
                    + "may ask again for the same result. Returns the request as it now stands.";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.required(McpSavedSqlTools.idProperty(McpSavedSqlTools.schema(),
                    "The person's own pending request — an `id` from " + McpMyRecordTools.LIST_RELEASE_REQUESTS + "."),
                    McpSavedSqlTools.ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            ApprovalRequestView view = requests.checkCancel(McpSavedSqlTools.id(arguments), userId);
            return decided(McpCard.of(w, w.of(ownRequestLine(view, w) + "을 거둡니다.",
                            "Withdraws " + ownRequestLine(view, w) + ".")), view, "CANCELED")
                    .say(w.of("같은 결과로 다시 요청할 수 있습니다.", "You can ask again for the same result."));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return view(requests.cancel(McpSavedSqlTools.id(arguments), userId));
        }
    }

    // ── 결정하는 사람 ───────────────────────────────────────────────────────

    /** 승인 — Permit 의 길이는 신청한 일수, 정한 일수, Approval Rule 의 상한 가운데 가장 짧은 것이다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ApproveTool implements McpScreenTool {

        private final ApprovalRequestService requests;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public boolean openTo(String userId) {
            return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.RELEASE_DECISION);
        }

        @Override
        public String name() {
            return APPROVE;
        }

        @Override
        public String description() {
            return "Approves a Masking Release request the person may decide, after the person approves it: the person "
                    + "who asked then sees the masked values of that result for the period. Use it only when the person "
                    + "tells you to approve that request; show them the request (who, the reason, the days) first. The "
                    + "Permit lasts the shortest of the days asked, `days` when given, and the Approval Rule's limit. "
                    + "Returns the request as it now stands.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = McpSavedSqlTools.idProperty(McpSavedSqlTools.schema(),
                    "The request — an `id` from " + McpMyRecordTools.LIST_DECIDABLE + ".");
            ((ObjectNode) schema.get("properties")).putObject(ARG_DAYS).put("type", "integer").put("minimum", 1)
                    .put("maximum", ApprovalRequestService.MAX_DAYS)
                    .put("description", "For how many days at most; the days asked when absent.");
            return McpSavedSqlTools.required(noteProperty(schema), McpSavedSqlTools.ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            Integer days = McpSavedSqlTools.optionalInt(arguments, ARG_DAYS);
            ApprovalRequestView view = requests.checkApprove(McpSavedSqlTools.id(arguments), userId, days,
                    note(arguments));
            int most = days == null ? view.requestedDays() : Math.min(days, view.requestedDays());
            return withNote(decided(McpCard.of(w, w.of(requestLine(view, w) + "을 승인합니다.",
                            "Approves " + requestLine(view, w) + ".")), view, "APPROVED")
                    .say(w.of("승인하면 요청한 사람이 그 결과의 가려진 값을 기간 동안 봅니다.",
                            "The person who asked then sees the masked values of that result for the period."))
                    .line(w.of("볼 수 있는 기간", "Period"), w.of("최대 " + most + "일. Approval Rule 이 정한 최장 기간이 더 짧으면 "
                            + "그 기간입니다.", "At most " + days(most) + ", or the Approval Rule's longest Permit when that "
                            + "is shorter.")), arguments, w);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return view(requests.approve(McpSavedSqlTools.id(arguments), userId,
                    McpSavedSqlTools.optionalInt(arguments, ARG_DAYS), note(arguments)));
        }
    }

    /** 거절. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class RejectTool implements McpScreenTool {

        private final ApprovalRequestService requests;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public boolean openTo(String userId) {
            return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.RELEASE_DECISION);
        }

        @Override
        public String name() {
            return REJECT;
        }

        @Override
        public String description() {
            return "Rejects a Masking Release request the person may decide, after the person approves it. Use it only "
                    + "when the person tells you to reject that request. Returns the request as it now stands.";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.required(noteProperty(McpSavedSqlTools.idProperty(McpSavedSqlTools.schema(),
                    "The request — an `id` from " + McpMyRecordTools.LIST_DECIDABLE + ".")),
                    McpSavedSqlTools.ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            ApprovalRequestView view = requests.checkReject(McpSavedSqlTools.id(arguments), userId, note(arguments));
            return withNote(decided(McpCard.of(w, w.of(requestLine(view, w) + "을 거절합니다.",
                            "Rejects " + requestLine(view, w) + ".")), view, "REJECTED"), arguments, w);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return view(requests.reject(McpSavedSqlTools.id(arguments), userId, note(arguments)));
        }
    }

    /** 이미 준 Permit 을 거둔다 — 다음 읽기부터 원래대로 가려진다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class RevokeTool implements McpScreenTool {

        private final ApprovalRequestService requests;
        private final ObjectProvider<ChatUiPolicyService> uiPolicy;

        @Override
        public boolean openTo(String userId) {
            return McpMyRecordTools.floorOpen(uiPolicy, userId, ChatSurface.RELEASE_DECISION);
        }

        @Override
        public String name() {
            return REVOKE;
        }

        @Override
        public String description() {
            return "Ends now the Permit of an approved Masking Release request the person may decide, after the person "
                    + "approves it. Use it only when the person tells you to revoke it. The person who asked sees the rows "
                    + "masked again from the next read. Returns the request as it now stands.";
        }

        @Override
        public ObjectNode inputSchema() {
            return McpSavedSqlTools.required(noteProperty(McpSavedSqlTools.idProperty(McpSavedSqlTools.schema(),
                    "The approved request — an `id` from " + McpMyRecordTools.LIST_DECIDABLE + ".")),
                    McpSavedSqlTools.ARG_ID);
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            ApprovalRequestView view = requests.checkRevoke(McpSavedSqlTools.id(arguments), userId, note(arguments));
            return withNote(decided(McpCard.of(w, w.of(requestLine(view, w) + "으로 준 Permit 을 지금 거둡니다.",
                            "Ends the Permit of " + requestLine(view, w) + " now.")), view, "REVOKED")
                    .say(w.of("요청한 사람은 다음 읽기부터 행이 다시 가려진 채 보입니다.",
                            "The person sees the rows masked again from the next read.")), arguments, w);
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            return view(requests.revoke(McpSavedSqlTools.id(arguments), userId, note(arguments)));
        }
    }
}
