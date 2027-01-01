package com.daquv.quvi.service.mcp.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.daquv.quvi.chat.dto.NotificationReportRequest;
import com.daquv.quvi.chat.service.NotificationResponseService;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/**
 * 알림 메일의 응답 링크(/notification-response)가 여는 일 — 그 알림의 근거 표를 읽고 신고를 남기는 도구. chat 의
 * {@code /chat/notification-response} 가 부르는 서비스를 같은 사람으로 불러 그 REST 가 내는 DTO 를 그 직렬화 그대로 싣는다 — 링크의
 * 서명·만료와 그 Notification 의 Universe 사람인지의 판정도 그 서비스의 것이다. 모두 모델에게도 낸다
 * ({@link McpScreenToolCatalog#forModel}): 링크를 연 사람이 채팅에서 시키면 에이전트가 한다.
 *
 * <p>chat 을 끈 배포에는 이 서비스가 없다 — 그 배포에는 이 도구도 서지 않는다.
 */
public final class McpNotificationResponseTools {

    public static final String READ = "ReadNotificationResponse";
    public static final String REPORT = "ReportNotificationResponse";

    static final String ARG_TOKEN = "token";
    static final String ARG_REASON = "reason";
    static final String ARG_DETAIL = "detail";
    static final String ARG_ROWS = "rows";
    static final String ARG_MORE_ROWS = "moreRows";

    private static final ObjectMapper SCHEMA = JsonMappers.DEFAULT;

    private McpNotificationResponseTools() {}

    // ── 인자 ────────────────────────────────────────────────────────────────

    private static ObjectNode tokenSchema() {
        ObjectNode schema = SCHEMA.createObjectNode().put("type", "object");
        schema.putObject("properties").putObject(ARG_TOKEN).put("type", "string").put("minLength", 1)
                .put("description", "The Notification link's `t` — the part after `t=` in response link of the Notification "
                        + "(a link at /notification-response). Pass it exactly as the link carries it.");
        schema.putArray("required").add(ARG_TOKEN);
        schema.put("additionalProperties", false);
        return schema;
    }

    private static ObjectNode rowsProperties(ObjectNode schema) {
        ObjectNode properties = (ObjectNode) schema.get("properties");
        properties.putObject(ARG_ROWS).put("type", "array").putObject("items").put("type", "integer").put("minimum", 0);
        ((ObjectNode) properties.get(ARG_ROWS)).put("description",
                "Positions (0-based) of the evidence table's rows `" + READ + "` returned in `rows` that the person picked.");
        properties.putObject(ARG_MORE_ROWS).put("type", "array").putObject("items").put("type", "string");
        ((ObjectNode) properties.get(ARG_MORE_ROWS)).put("description",
                "Keys from `" + READ + "`'s `moreKeys` of the rows in `moreRows` that the person picked.");
        return schema;
    }

    static String token(Map<String, Object> arguments) {
        String token = McpToolSupport.stringArg(arguments, ARG_TOKEN);
        if (token == null || token.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + ARG_TOKEN + "' is required: the `t` of the Notification's link");
        }
        return token.strip();
    }

    static List<Integer> rows(Map<String, Object> arguments) {
        Object value = arguments.get(ARG_ROWS);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_ROWS + "' must be a list of integers");
        }
        List<Integer> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 0) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "'" + ARG_ROWS + "' must be a list of 0 or more integers");
            }
            out.add(n.intValue());
        }
        return out;
    }

    static List<String> moreRows(Map<String, Object> arguments) {
        Object value = arguments.get(ARG_MORE_ROWS);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_MORE_ROWS + "' must be a list of keys");
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof String s) || s.isBlank()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'" + ARG_MORE_ROWS + "' must be a list of keys");
            }
            out.add(s);
        }
        return out;
    }

    // moreKeys 는 「갈래:0부터 센 행 번호:지문」이다 — 사람에게는 근거 표의 행과 이어 세는 번호만 뜻이 있다.
    private static String rowNumber(String key) {
        String[] parts = key.split(":");
        return parts.length == 3 && parts[1].matches("[0-9]{1,9}")
                ? String.valueOf(Integer.parseInt(parts[1]) + 1) : key;
    }

    static NotificationReportRequest reportRequest(Map<String, Object> arguments) {
        return new NotificationReportRequest(token(arguments), McpToolSupport.stringArg(arguments, ARG_REASON),
                rows(arguments), moreRows(arguments), McpToolSupport.stringArg(arguments, ARG_DETAIL));
    }

    static NotificationResponseService serviceOf(ObjectProvider<NotificationResponseService> responses) {
        NotificationResponseService service = responses.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "Notification responses are not available in this deployment");
        }
        return service;
    }

    // ── 도구 ────────────────────────────────────────────────────────────────

    /** 근거 표 — {@code GET /chat/notification-response}. 아무것도 남기지 않는다. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ReadTool implements McpScreenTool {

        private final ObjectProvider<NotificationResponseService> responses;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return READ;
        }

        @Override
        public String description() {
            return "Reads, without changing anything, what a Notification's response link opens: the evidence table the "
                    + "Notification was sent with (`columns`, `rows`, `rowCount`), who it was sent to (`recipient`) and when "
                    + "(`sentAt`), and, when the person may see them, more rows (`moreRows`, each with a key in `moreKeys`). "
                    + "When `moreReread` is false, `moreRows` are the rows of the same result right after the evidence table. "
                    + "When `moreReread` is true, they are this person's own result, queried again just now and from its first "
                    + "row: they may repeat rows of the evidence table, and their values are the current ones, not those the "
                    + "Notification was sent with. Then show them apart from the evidence table, say at that boundary that they "
                    + "were queried again, and give the two counts separately: the rows in the Notification (`rows`, out of "
                    + "`rowCount`) and the rows queried again (`moreRows`) — `rowCount` is not the count of the second. "
                    + "`moreTruncated` true means `moreRows` stops at the read limit and more rows exist; say so. "
                    + "Use it when the person gives you a Notification link, or its `t`, and wants "
                    + "to look at it or report it. Only a person of the "
                    + "Notification's Universe may open it; a link that does not match or has expired is refused.";
        }

        @Override
        public ObjectNode inputSchema() {
            return tokenSchema();
        }

        @Override
        public boolean openTo(String userId) {
            return responses.getIfAvailable() != null;
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            String token = token(arguments);
            McpMyRecordTools.requireTheCallsPerson(userId);
            return objectMapper.valueToTree(serviceOf(responses).view(token));
        }
    }

    /** 이 알림의 근거가 틀렸다고 운영자에게 신고한다 — {@code POST /chat/notification-response/report}. */
    @Component
    @ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
    @RequiredArgsConstructor
    public static class ReportTool implements McpScreenTool {

        private final ObjectProvider<NotificationResponseService> responses;
        private final ObjectMapper objectMapper;

        @Override
        public String name() {
            return REPORT;
        }

        @Override
        public String description() {
            return "Reports a Notification to the operators as wrong, after the person approves the text: a reason, the rows "
                    + "of the evidence table they picked and/or a detail. It registers a VOC the operators answer and adds it "
                    + "to the Notification's QuFeed Issue. Use it when the person says what a Notification got wrong — read it "
                    + "with " + READ + " first. A reason is required, and either picked rows or a detail. Write what the person "
                    + "means in their own words; do not add your own. Nothing is written until the person approves it. "
                    + "Returns the VOC.";
        }

        @Override
        public ObjectNode inputSchema() {
            ObjectNode schema = rowsProperties(tokenSchema());
            ObjectNode properties = (ObjectNode) schema.get("properties");
            properties.putObject(ARG_REASON).put("type", "string").put("minLength", 1)
                    .put("description", "Why the Notification is wrong, in one line.");
            properties.putObject(ARG_DETAIL).put("type", "string").put("maxLength", 4000)
                    .put("description", "What is wrong, as the operators will read it.");
            ((ArrayNode) schema.get("required")).add(ARG_REASON);
            return schema;
        }

        @Override
        public boolean openTo(String userId) {
            return responses.getIfAvailable() != null;
        }

        @Override
        public boolean writes() {
            return true;
        }

        @Override
        public McpCard question(String userId, Map<String, Object> arguments, McpPersonDecision.Words w) {
            NotificationReportRequest request = reportRequest(arguments);
            McpMyRecordTools.requireTheCallsPerson(userId);
            serviceOf(responses).checkReport(request);
            return McpCard.of(w, w.of("이 알림이 잘못되었다고 운영자에게 신고합니다.",
                            "Reports this Notification to the operators as wrong."))
                    .say(w.of("운영자가 답하는 VOC 로 등록됩니다.", "It registers a VOC that the operators answer."))
                    .line(w.of("사유", "Reason"), request.reason().strip())
                    .text(w.of("상세", "Detail"), request.detail() == null ? null : request.detail().strip())
                    .line(w.of("근거 표에서 고른 행", "Rows picked in the evidence table"), String.join(", ",
                            rows(arguments).stream().map(n -> String.valueOf(n + 1)).toList()))
                    .line(w.of("근거 표 뒤에서 고른 행", "Rows picked after the evidence table"), String.join(", ",
                            moreRows(arguments).stream().map(McpNotificationResponseTools::rowNumber).toList()));
        }

        @Override
        public JsonNode call(String userId, Map<String, Object> arguments) {
            NotificationReportRequest request = reportRequest(arguments);
            McpMyRecordTools.requireTheCallsPerson(userId);
            return objectMapper.valueToTree(serviceOf(responses).report(request));
        }
    }
}
